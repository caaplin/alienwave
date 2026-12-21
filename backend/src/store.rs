use rand::RngCore;
use rusqlite::{params, Connection, OptionalExtension};
use serde::Serialize;
use sha2::{Digest, Sha256};
use sqlx::postgres::PgPoolOptions;
use sqlx::{PgPool, Row};
use std::collections::HashMap;
use std::path::Path;
use std::sync::{Arc, Mutex, RwLock};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const MAX_AUTH_CACHE_ENTRIES: usize = 10_000;

#[derive(Clone)]
pub struct Store {
    backend: StoreBackend,
    auth_cache: Arc<RwLock<HashMap<String, UserRecord>>>,
}

#[derive(Clone)]
enum StoreBackend {
    Sqlite(Arc<Mutex<Connection>>),
    Postgres(PgPool),
}

#[derive(Debug, Clone, Serialize)]
pub struct UserRecord {
    pub user_id: String,
    pub username: String,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize)]
pub struct LinkRecord {
    pub req_id: String,
    pub from_id: String,
    pub from_username: String,
    pub to_id: String,
    pub to_username: String,
    pub status: String,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Serialize)]
pub struct MessageRecord {
    pub seq: i64,
    pub from_id: String,
    pub from_username: String,
    pub to_id: String,
    pub text: String,
    pub ts: i64,
    pub delivered: bool,
}

#[derive(Debug)]
pub enum StoreError {
    UsernameInvalid,
    UsernameExists,
    NotFound(&'static str),
    Forbidden(&'static str),
    BadRequest(&'static str),
    Db(String),
}

impl From<rusqlite::Error> for StoreError {
    fn from(e: rusqlite::Error) -> Self {
        StoreError::Db(e.to_string())
    }
}

impl From<sqlx::Error> for StoreError {
    fn from(e: sqlx::Error) -> Self {
        StoreError::Db(e.to_string())
    }
}

pub fn now_unix() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

pub fn hash_api_key(key: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(key.as_bytes());
    let digest = hasher.finalize();
    hex_encode(&digest)
}

pub fn random_token(prefix: &str, byte_len: usize) -> String {
    let mut buf = vec![0u8; byte_len];
    rand::thread_rng().fill_bytes(&mut buf);
    format!("{}{}", prefix, hex_encode(&buf))
}

fn hex_encode(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

pub fn constant_time_eq(a: &str, b: &str) -> bool {
    let ab = a.as_bytes();
    let bb = b.as_bytes();
    let max_len = ab.len().max(bb.len());
    let mut diff: u8 = if ab.len() == bb.len() { 0 } else { 1 };
    for i in 0..max_len {
        let x = *ab.get(i).unwrap_or(&0);
        let y = *bb.get(i).unwrap_or(&0);
        diff |= x ^ y;
    }
    diff == 0
}

pub fn valid_username(name: &str) -> bool {
    let len = name.len();
    if !(2..=32).contains(&len) {
        return false;
    }
    name.bytes()
        .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'_' | b'-' | b'.'))
}

/// Strips `channel_binding` from Postgres URLs because sqlx's `tls-rustls-ring-webpki`
/// backend uses `ring`, which does not implement SCRAM-SHA-256-PLUS channel binding.
/// TLS encryption (`sslmode=require`) and standard SCRAM-SHA-256 auth remain active.
pub fn normalize_pg_url(raw: &str) -> String {
    let trimmed = raw.trim();
    let Some((base, query)) = trimmed.split_once('?') else {
        return trimmed.to_string();
    };
    let (query_part, fragment) = match query.split_once('#') {
        Some((q, f)) => (q, Some(f)),
        None => (query, None),
    };
    let kept: Vec<&str> = query_part
        .split('&')
        .filter(|pair| {
            let p = pair.trim();
            if p.is_empty() {
                return false;
            }
            let key = p.split_once('=').map(|(k, _)| k).unwrap_or(p);
            !key.eq_ignore_ascii_case("channel_binding")
        })
        .collect();
    let mut out = if kept.is_empty() {
        base.to_string()
    } else {
        format!("{}?{}", base, kept.join("&"))
    };
    if let Some(f) = fragment {
        out.push('#');
        out.push_str(f);
    }
    out
}

impl Store {
    pub fn open<P: AsRef<Path>>(path: P) -> Result<Self, StoreError> {
        if let Some(parent) = path.as_ref().parent() {
            if !parent.as_os_str().is_empty() {
                std::fs::create_dir_all(parent)
                    .map_err(|e| StoreError::Db(format!("mkdir failed: {e}")))?;
            }
        }
        let conn = Connection::open(path)?;
        Self::init_sqlite(conn)
    }

    pub fn open_in_memory() -> Result<Self, StoreError> {
        let conn = Connection::open_in_memory()?;
        Self::init_sqlite(conn)
    }

    pub async fn open_postgres(database_url: &str) -> Result<Self, StoreError> {
        let url = normalize_pg_url(database_url);
        let pool = PgPoolOptions::new()
            .max_connections(5)
            .acquire_timeout(Duration::from_secs(15))
            .connect(&url)
            .await
            .map_err(|e| StoreError::Db(format!("postgres connect failed: {e}")))?;
        Self::init_postgres(&pool).await?;
        Ok(Self::from_backend(StoreBackend::Postgres(pool)))
    }

    fn from_backend(backend: StoreBackend) -> Self {
        Self {
            backend,
            auth_cache: Arc::new(RwLock::new(HashMap::new())),
        }
    }

    fn cache_insert(&self, key_hash: String, user: UserRecord) {
        if let Ok(mut guard) = self.auth_cache.write() {
            if guard.len() >= MAX_AUTH_CACHE_ENTRIES {
                guard.clear();
            }
            guard.insert(key_hash, user);
        }
    }

    fn cache_evict_user(&self, user_id: &str) {
        if let Ok(mut guard) = self.auth_cache.write() {
            guard.retain(|_, u| u.user_id != user_id);
        }
    }

    pub fn is_postgres(&self) -> bool {
        matches!(self.backend, StoreBackend::Postgres(_))
    }

    pub fn backend_name(&self) -> &'static str {
        match self.backend {
            StoreBackend::Sqlite(_) => "sqlite",
            StoreBackend::Postgres(_) => "postgres",
        }
    }

    fn init_sqlite(conn: Connection) -> Result<Self, StoreError> {
        conn.execute_batch(
            "PRAGMA journal_mode = WAL;
             PRAGMA foreign_keys = ON;
             CREATE TABLE IF NOT EXISTS users (
                 user_id TEXT PRIMARY KEY,
                 username TEXT NOT NULL UNIQUE COLLATE NOCASE,
                 api_key_hash TEXT NOT NULL UNIQUE,
                 created_at INTEGER NOT NULL
             );
             CREATE TABLE IF NOT EXISTS links (
                 req_id TEXT PRIMARY KEY,
                 from_user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
                 to_user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
                 status TEXT NOT NULL,
                 created_at INTEGER NOT NULL,
                 updated_at INTEGER NOT NULL
             );
             CREATE INDEX IF NOT EXISTS idx_links_pair ON links(from_user_id, to_user_id);
             CREATE TABLE IF NOT EXISTS messages (
                 seq INTEGER PRIMARY KEY AUTOINCREMENT,
                 from_user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
                 to_user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
                 content TEXT NOT NULL,
                 delivered INTEGER NOT NULL DEFAULT 0,
                 created_at INTEGER NOT NULL
             );
             CREATE INDEX IF NOT EXISTS idx_messages_to_deliv ON messages(to_user_id, delivered, seq);",
        )?;
        Ok(Self::from_backend(StoreBackend::Sqlite(Arc::new(Mutex::new(conn)))))
    }

    async fn init_postgres(pool: &PgPool) -> Result<(), StoreError> {
        let stmts = [
            "CREATE TABLE IF NOT EXISTS users (
                 user_id TEXT PRIMARY KEY,
                 username TEXT NOT NULL UNIQUE,
                 api_key_hash TEXT NOT NULL UNIQUE,
                 created_at BIGINT NOT NULL
             )",
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_users_username_lower ON users (LOWER(username))",
            "CREATE TABLE IF NOT EXISTS links (
                 req_id TEXT PRIMARY KEY,
                 from_user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
                 to_user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
                 status TEXT NOT NULL,
                 created_at BIGINT NOT NULL,
                 updated_at BIGINT NOT NULL
             )",
            "CREATE INDEX IF NOT EXISTS idx_links_pair ON links (from_user_id, to_user_id)",
            "CREATE TABLE IF NOT EXISTS messages (
                 seq BIGSERIAL PRIMARY KEY,
                 from_user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
                 to_user_id TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
                 content TEXT NOT NULL,
                 delivered INTEGER NOT NULL DEFAULT 0,
                 created_at BIGINT NOT NULL
             )",
            "CREATE INDEX IF NOT EXISTS idx_messages_to_deliv ON messages (to_user_id, delivered, seq)",
        ];
        for sql in stmts {
            sqlx::query(sql).execute(pool).await?;
        }
        Ok(())
    }

    pub async fn health_check(&self) -> bool {
        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let Ok(guard) = conn.lock() else {
                    return false;
                };
                guard.query_row("SELECT 1", [], |r| r.get::<_, i64>(0)).is_ok()
            }
            StoreBackend::Postgres(pool) => sqlx::query("SELECT 1").execute(pool).await.is_ok(),
        }
    }

    pub async fn create_user(&self, raw_username: &str) -> Result<(UserRecord, String), StoreError> {
        let username = raw_username.trim();
        if !valid_username(username) {
            return Err(StoreError::UsernameInvalid);
        }
        let user_id = random_token("uid_", 4);
        let api_key = random_token("ak_", 16);
        let key_hash = hash_api_key(&api_key);
        let ts = now_unix();

        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let exists: Option<String> = conn
                    .query_row(
                        "SELECT user_id FROM users WHERE username = ?1",
                        params![username],
                        |r| r.get(0),
                    )
                    .optional()?;
                if exists.is_some() {
                    return Err(StoreError::UsernameExists);
                }
                conn.execute(
                    "INSERT INTO users(user_id, username, api_key_hash, created_at) VALUES(?1, ?2, ?3, ?4)",
                    params![user_id, username, key_hash, ts],
                )?;
            }
            StoreBackend::Postgres(pool) => {
                let exists = sqlx::query("SELECT user_id FROM users WHERE LOWER(username) = LOWER($1)")
                    .bind(username)
                    .fetch_optional(pool)
                    .await?;
                if exists.is_some() {
                    return Err(StoreError::UsernameExists);
                }
                let res = sqlx::query(
                    "INSERT INTO users(user_id, username, api_key_hash, created_at) VALUES($1, $2, $3, $4)",
                )
                .bind(&user_id)
                .bind(username)
                .bind(&key_hash)
                .bind(ts)
                .execute(pool)
                .await;
                if let Err(err) = res {
                    if let sqlx::Error::Database(ref db_err) = err {
                        if db_err.code().as_deref() == Some("23505") {
                            return Err(StoreError::UsernameExists);
                        }
                    }
                    return Err(StoreError::from(err));
                }
            }
        }

        let user = UserRecord {
            user_id,
            username: username.to_string(),
            created_at: ts,
        };
        self.cache_insert(key_hash, user.clone());
        Ok((user, api_key))
    }

    pub async fn auth_by_key(&self, api_key: &str) -> Result<Option<UserRecord>, StoreError> {
        let key = api_key.trim();
        if key.is_empty() {
            return Ok(None);
        }
        let hash = hash_api_key(key);

        if let Ok(guard) = self.auth_cache.read() {
            if let Some(user) = guard.get(&hash) {
                return Ok(Some(user.clone()));
            }
        }

        let user = match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                conn.query_row(
                    "SELECT user_id, username, created_at FROM users WHERE api_key_hash = ?1",
                    params![hash],
                    |r| {
                        Ok(UserRecord {
                            user_id: r.get(0)?,
                            username: r.get(1)?,
                            created_at: r.get(2)?,
                        })
                    },
                )
                .optional()
                .map_err(StoreError::from)?
            }
            StoreBackend::Postgres(pool) => {
                let row = sqlx::query(
                    "SELECT user_id, username, created_at FROM users WHERE api_key_hash = $1",
                )
                .bind(&hash)
                .fetch_optional(pool)
                .await?;
                row.map(|r| UserRecord {
                    user_id: r.get::<String, _>(0),
                    username: r.get::<String, _>(1),
                    created_at: r.get::<i64, _>(2),
                })
            }
        };

        if let Some(ref u) = user {
            self.cache_insert(hash, u.clone());
        }
        Ok(user)
    }

    pub async fn list_users(&self) -> Result<Vec<UserRecord>, StoreError> {
        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let mut stmt = conn.prepare(
                    "SELECT user_id, username, created_at FROM users ORDER BY created_at ASC, username ASC",
                )?;
                let rows = stmt.query_map([], |r| {
                    Ok(UserRecord {
                        user_id: r.get(0)?,
                        username: r.get(1)?,
                        created_at: r.get(2)?,
                    })
                })?;
                let mut out = Vec::new();
                for row in rows {
                    out.push(row?);
                }
                Ok(out)
            }
            StoreBackend::Postgres(pool) => {
                let rows = sqlx::query(
                    "SELECT user_id, username, created_at FROM users ORDER BY created_at ASC, username ASC",
                )
                .fetch_all(pool)
                .await?;
                Ok(rows
                    .into_iter()
                    .map(|r| UserRecord {
                        user_id: r.get::<String, _>(0),
                        username: r.get::<String, _>(1),
                        created_at: r.get::<i64, _>(2),
                    })
                    .collect())
            }
        }
    }

    pub async fn rotate_user_key(&self, user_id: &str) -> Result<(UserRecord, String), StoreError> {
        let new_key = random_token("ak_", 16);
        let new_hash = hash_api_key(&new_key);

        let user = match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let user: Option<UserRecord> = conn
                    .query_row(
                        "SELECT user_id, username, created_at FROM users WHERE user_id = ?1",
                        params![user_id],
                        |r| {
                            Ok(UserRecord {
                                user_id: r.get(0)?,
                                username: r.get(1)?,
                                created_at: r.get(2)?,
                            })
                        },
                    )
                    .optional()?;
                let user = user.ok_or(StoreError::NotFound("user_not_found"))?;
                conn.execute(
                    "UPDATE users SET api_key_hash = ?1 WHERE user_id = ?2",
                    params![new_hash, user_id],
                )?;
                user
            }
            StoreBackend::Postgres(pool) => {
                let row = sqlx::query(
                    "SELECT user_id, username, created_at FROM users WHERE user_id = $1",
                )
                .bind(user_id)
                .fetch_optional(pool)
                .await?;
                let row = row.ok_or(StoreError::NotFound("user_not_found"))?;
                let user = UserRecord {
                    user_id: row.get::<String, _>(0),
                    username: row.get::<String, _>(1),
                    created_at: row.get::<i64, _>(2),
                };
                sqlx::query("UPDATE users SET api_key_hash = $1 WHERE user_id = $2")
                    .bind(&new_hash)
                    .bind(user_id)
                    .execute(pool)
                    .await?;
                user
            }
        };

        self.cache_evict_user(&user.user_id);
        self.cache_insert(new_hash, user.clone());
        Ok((user, new_key))
    }

    pub async fn delete_user(&self, user_id: &str) -> Result<bool, StoreError> {
        let deleted = match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let n = conn.execute("DELETE FROM users WHERE user_id = ?1", params![user_id])?;
                n > 0
            }
            StoreBackend::Postgres(pool) => {
                let res = sqlx::query("DELETE FROM users WHERE user_id = $1")
                    .bind(user_id)
                    .execute(pool)
                    .await?;
                res.rows_affected() > 0
            }
        };
        if deleted {
            self.cache_evict_user(user_id);
        }
        Ok(deleted)
    }

    pub async fn request_link(
        &self,
        caller: &UserRecord,
        target_username: &str,
    ) -> Result<(LinkRecord, bool), StoreError> {
        let target_name = target_username.trim();
        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let target: Option<UserRecord> = conn
                    .query_row(
                        "SELECT user_id, username, created_at FROM users WHERE username = ?1 OR user_id = ?1",
                        params![target_name],
                        |r| {
                            Ok(UserRecord {
                                user_id: r.get(0)?,
                                username: r.get(1)?,
                                created_at: r.get(2)?,
                            })
                        },
                    )
                    .optional()?;
                let target = target.ok_or(StoreError::NotFound("target_user_not_found"))?;
                if target.user_id == caller.user_id {
                    return Err(StoreError::BadRequest("cannot_link_self"));
                }

                let existing: Option<(String, String, String, String, i64)> = conn
                    .query_row(
                        "SELECT req_id, from_user_id, to_user_id, status, updated_at
                         FROM links
                         WHERE (from_user_id = ?1 AND to_user_id = ?2)
                            OR (from_user_id = ?2 AND to_user_id = ?1)
                         ORDER BY updated_at DESC LIMIT 1",
                        params![caller.user_id, target.user_id],
                        |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?)),
                    )
                    .optional()?;

                if let Some((req_id, from_id, to_id, status, updated_at)) = existing {
                    if status == "accepted" || (status == "pending" && from_id == caller.user_id) {
                        let (from_u, to_u) = if from_id == caller.user_id {
                            (caller.username.clone(), target.username.clone())
                        } else {
                            (target.username.clone(), caller.username.clone())
                        };
                        return Ok((
                            LinkRecord {
                                req_id,
                                from_id,
                                from_username: from_u,
                                to_id,
                                to_username: to_u,
                                status,
                                updated_at,
                            },
                            false,
                        ));
                    }
                }

                let req_id = random_token("req_", 4);
                let ts = now_unix();
                conn.execute(
                    "INSERT INTO links(req_id, from_user_id, to_user_id, status, created_at, updated_at)
                     VALUES(?1, ?2, ?3, 'pending', ?4, ?4)",
                    params![req_id, caller.user_id, target.user_id, ts],
                )?;

                Ok((
                    LinkRecord {
                        req_id,
                        from_id: caller.user_id.clone(),
                        from_username: caller.username.clone(),
                        to_id: target.user_id,
                        to_username: target.username,
                        status: "pending".to_string(),
                        updated_at: ts,
                    },
                    true,
                ))
            }
            StoreBackend::Postgres(pool) => {
                let row = sqlx::query(
                    "SELECT user_id, username, created_at FROM users WHERE LOWER(username) = LOWER($1) OR user_id = $1",
                )
                .bind(target_name)
                .fetch_optional(pool)
                .await?;
                let row = row.ok_or(StoreError::NotFound("target_user_not_found"))?;
                let target = UserRecord {
                    user_id: row.get::<String, _>(0),
                    username: row.get::<String, _>(1),
                    created_at: row.get::<i64, _>(2),
                };
                if target.user_id == caller.user_id {
                    return Err(StoreError::BadRequest("cannot_link_self"));
                }

                let existing = sqlx::query(
                    "SELECT req_id, from_user_id, to_user_id, status, updated_at
                     FROM links
                     WHERE (from_user_id = $1 AND to_user_id = $2)
                        OR (from_user_id = $2 AND to_user_id = $1)
                     ORDER BY updated_at DESC LIMIT 1",
                )
                .bind(&caller.user_id)
                .bind(&target.user_id)
                .fetch_optional(pool)
                .await?;

                if let Some(er) = existing {
                    let req_id = er.get::<String, _>(0);
                    let from_id = er.get::<String, _>(1);
                    let to_id = er.get::<String, _>(2);
                    let status = er.get::<String, _>(3);
                    let updated_at = er.get::<i64, _>(4);
                    if status == "accepted" || (status == "pending" && from_id == caller.user_id) {
                        let (from_u, to_u) = if from_id == caller.user_id {
                            (caller.username.clone(), target.username.clone())
                        } else {
                            (target.username.clone(), caller.username.clone())
                        };
                        return Ok((
                            LinkRecord {
                                req_id,
                                from_id,
                                from_username: from_u,
                                to_id,
                                to_username: to_u,
                                status,
                                updated_at,
                            },
                            false,
                        ));
                    }
                }

                let req_id = random_token("req_", 4);
                let ts = now_unix();
                sqlx::query(
                    "INSERT INTO links(req_id, from_user_id, to_user_id, status, created_at, updated_at)
                     VALUES($1, $2, $3, 'pending', $4, $4)",
                )
                .bind(&req_id)
                .bind(&caller.user_id)
                .bind(&target.user_id)
                .bind(ts)
                .execute(pool)
                .await?;

                Ok((
                    LinkRecord {
                        req_id,
                        from_id: caller.user_id.clone(),
                        from_username: caller.username.clone(),
                        to_id: target.user_id,
                        to_username: target.username,
                        status: "pending".to_string(),
                        updated_at: ts,
                    },
                    true,
                ))
            }
        }
    }

    pub async fn respond_link(
        &self,
        caller: &UserRecord,
        req_id: &str,
        accept: bool,
    ) -> Result<LinkRecord, StoreError> {
        let req_id = req_id.trim();
        let new_status = if accept { "accepted" } else { "denied" };
        let ts = now_unix();

        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let row: Option<(String, String, String, String, String)> = conn
                    .query_row(
                        "SELECT l.from_user_id, fu.username, l.to_user_id, tu.username, l.status
                         FROM links l
                         JOIN users fu ON fu.user_id = l.from_user_id
                         JOIN users tu ON tu.user_id = l.to_user_id
                         WHERE l.req_id = ?1",
                        params![req_id],
                        |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?)),
                    )
                    .optional()?;
                let (from_id, from_username, to_id, to_username, _old_status) =
                    row.ok_or(StoreError::NotFound("link_request_not_found"))?;

                if to_id != caller.user_id {
                    return Err(StoreError::Forbidden("only_recipient_can_respond"));
                }

                conn.execute(
                    "UPDATE links SET status = ?1, updated_at = ?2 WHERE req_id = ?3",
                    params![new_status, ts, req_id],
                )?;

                Ok(LinkRecord {
                    req_id: req_id.to_string(),
                    from_id,
                    from_username,
                    to_id,
                    to_username,
                    status: new_status.to_string(),
                    updated_at: ts,
                })
            }
            StoreBackend::Postgres(pool) => {
                let row = sqlx::query(
                    "SELECT l.from_user_id, fu.username, l.to_user_id, tu.username, l.status
                     FROM links l
                     JOIN users fu ON fu.user_id = l.from_user_id
                     JOIN users tu ON tu.user_id = l.to_user_id
                     WHERE l.req_id = $1",
                )
                .bind(req_id)
                .fetch_optional(pool)
                .await?;
                let row = row.ok_or(StoreError::NotFound("link_request_not_found"))?;
                let from_id = row.get::<String, _>(0);
                let from_username = row.get::<String, _>(1);
                let to_id = row.get::<String, _>(2);
                let to_username = row.get::<String, _>(3);

                if to_id != caller.user_id {
                    return Err(StoreError::Forbidden("only_recipient_can_respond"));
                }

                sqlx::query("UPDATE links SET status = $1, updated_at = $2 WHERE req_id = $3")
                    .bind(new_status)
                    .bind(ts)
                    .bind(req_id)
                    .execute(pool)
                    .await?;

                Ok(LinkRecord {
                    req_id: req_id.to_string(),
                    from_id,
                    from_username,
                    to_id,
                    to_username,
                    status: new_status.to_string(),
                    updated_at: ts,
                })
            }
        }
    }

    pub async fn pending_links(&self, caller_id: &str) -> Result<Vec<LinkRecord>, StoreError> {
        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let mut stmt = conn.prepare(
                    "SELECT l.req_id, l.from_user_id, fu.username, l.to_user_id, tu.username, l.status, l.updated_at
                     FROM links l
                     JOIN users fu ON fu.user_id = l.from_user_id
                     JOIN users tu ON tu.user_id = l.to_user_id
                     WHERE l.status = 'pending' AND (l.to_user_id = ?1 OR l.from_user_id = ?1)
                     ORDER BY l.updated_at DESC",
                )?;
                let rows = stmt.query_map(params![caller_id], |r| {
                    Ok(LinkRecord {
                        req_id: r.get(0)?,
                        from_id: r.get(1)?,
                        from_username: r.get(2)?,
                        to_id: r.get(3)?,
                        to_username: r.get(4)?,
                        status: r.get(5)?,
                        updated_at: r.get(6)?,
                    })
                })?;
                let mut out = Vec::new();
                for r in rows {
                    out.push(r?);
                }
                Ok(out)
            }
            StoreBackend::Postgres(pool) => {
                let rows = sqlx::query(
                    "SELECT l.req_id, l.from_user_id, fu.username, l.to_user_id, tu.username, l.status, l.updated_at
                     FROM links l
                     JOIN users fu ON fu.user_id = l.from_user_id
                     JOIN users tu ON tu.user_id = l.to_user_id
                     WHERE l.status = 'pending' AND (l.to_user_id = $1 OR l.from_user_id = $1)
                     ORDER BY l.updated_at DESC",
                )
                .bind(caller_id)
                .fetch_all(pool)
                .await?;
                Ok(rows
                    .into_iter()
                    .map(|r| LinkRecord {
                        req_id: r.get::<String, _>(0),
                        from_id: r.get::<String, _>(1),
                        from_username: r.get::<String, _>(2),
                        to_id: r.get::<String, _>(3),
                        to_username: r.get::<String, _>(4),
                        status: r.get::<String, _>(5),
                        updated_at: r.get::<i64, _>(6),
                    })
                    .collect())
            }
        }
    }

    pub async fn list_contacts(&self, caller_id: &str) -> Result<Vec<UserRecord>, StoreError> {
        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let mut stmt = conn.prepare(
                    "SELECT DISTINCT u.user_id, u.username, u.created_at
                     FROM links l
                     JOIN users u ON u.user_id = CASE WHEN l.from_user_id = ?1 THEN l.to_user_id ELSE l.from_user_id END
                     WHERE l.status = 'accepted' AND (l.from_user_id = ?1 OR l.to_user_id = ?1)
                     ORDER BY u.username ASC",
                )?;
                let rows = stmt.query_map(params![caller_id], |r| {
                    Ok(UserRecord {
                        user_id: r.get(0)?,
                        username: r.get(1)?,
                        created_at: r.get(2)?,
                    })
                })?;
                let mut out = Vec::new();
                for r in rows {
                    out.push(r?);
                }
                Ok(out)
            }
            StoreBackend::Postgres(pool) => {
                let rows = sqlx::query(
                    "SELECT DISTINCT u.user_id, u.username, u.created_at
                     FROM links l
                     JOIN users u ON u.user_id = CASE WHEN l.from_user_id = $1 THEN l.to_user_id ELSE l.from_user_id END
                     WHERE l.status = 'accepted' AND (l.from_user_id = $1 OR l.to_user_id = $1)
                     ORDER BY u.username ASC",
                )
                .bind(caller_id)
                .fetch_all(pool)
                .await?;
                Ok(rows
                    .into_iter()
                    .map(|r| UserRecord {
                        user_id: r.get::<String, _>(0),
                        username: r.get::<String, _>(1),
                        created_at: r.get::<i64, _>(2),
                    })
                    .collect())
            }
        }
    }

    async fn resolve_linked_target(
        &self,
        caller_id: &str,
        target_id_or_name: &str,
    ) -> Result<UserRecord, StoreError> {
        let key = target_id_or_name.trim();
        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let target: Option<UserRecord> = conn
                    .query_row(
                        "SELECT user_id, username, created_at FROM users WHERE user_id = ?1 OR username = ?1",
                        params![key],
                        |r| {
                            Ok(UserRecord {
                                user_id: r.get(0)?,
                                username: r.get(1)?,
                                created_at: r.get(2)?,
                            })
                        },
                    )
                    .optional()?;
                let target = target.ok_or(StoreError::NotFound("target_user_not_found"))?;
                let linked: Option<String> = conn
                    .query_row(
                        "SELECT req_id FROM links
                         WHERE status = 'accepted'
                           AND ((from_user_id = ?1 AND to_user_id = ?2) OR (from_user_id = ?2 AND to_user_id = ?1))
                         LIMIT 1",
                        params![caller_id, target.user_id],
                        |r| r.get(0),
                    )
                    .optional()?;
                if linked.is_none() {
                    return Err(StoreError::Forbidden("users_not_linked"));
                }
                Ok(target)
            }
            StoreBackend::Postgres(pool) => {
                let row = sqlx::query(
                    "SELECT user_id, username, created_at FROM users WHERE user_id = $1 OR LOWER(username) = LOWER($1)",
                )
                .bind(key)
                .fetch_optional(pool)
                .await?;
                let row = row.ok_or(StoreError::NotFound("target_user_not_found"))?;
                let target = UserRecord {
                    user_id: row.get::<String, _>(0),
                    username: row.get::<String, _>(1),
                    created_at: row.get::<i64, _>(2),
                };
                let linked = sqlx::query(
                    "SELECT req_id FROM links
                     WHERE status = 'accepted'
                       AND ((from_user_id = $1 AND to_user_id = $2) OR (from_user_id = $2 AND to_user_id = $1))
                     LIMIT 1",
                )
                .bind(caller_id)
                .bind(&target.user_id)
                .fetch_optional(pool)
                .await?;
                if linked.is_none() {
                    return Err(StoreError::Forbidden("users_not_linked"));
                }
                Ok(target)
            }
        }
    }

    pub async fn insert_message(
        &self,
        caller: &UserRecord,
        target_id_or_name: &str,
        content: &str,
    ) -> Result<MessageRecord, StoreError> {
        let text = content.trim();
        if text.is_empty() {
            return Err(StoreError::BadRequest("empty_message"));
        }
        let target_key = target_id_or_name.trim();
        let ts = now_unix();

        let (seq, to_id) = match &self.backend {
            StoreBackend::Sqlite(_) => {
                let target = self
                    .resolve_linked_target(&caller.user_id, target_key)
                    .await?;
                let StoreBackend::Sqlite(conn) = &self.backend else {
                    unreachable!()
                };
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                conn.execute(
                    "INSERT INTO messages(from_user_id, to_user_id, content, delivered, created_at)
                     VALUES(?1, ?2, ?3, 0, ?4)",
                    params![caller.user_id, target.user_id, text, ts],
                )?;
                (conn.last_insert_rowid(), target.user_id)
            }
            StoreBackend::Postgres(pool) => {
                // Single round trip: resolve target, verify accepted link, and insert message.
                let row = sqlx::query(
                    "WITH target AS (
                         SELECT user_id
                         FROM users
                         WHERE user_id = $2 OR LOWER(username) = LOWER($2)
                         LIMIT 1
                     ),
                     linked AS (
                         SELECT t.user_id
                         FROM target t
                         WHERE EXISTS (
                             SELECT 1 FROM links l
                             WHERE l.status = 'accepted'
                               AND (
                                   (l.from_user_id = $1 AND l.to_user_id = t.user_id)
                                   OR (l.from_user_id = t.user_id AND l.to_user_id = $1)
                               )
                         )
                     ),
                     ins AS (
                         INSERT INTO messages(from_user_id, to_user_id, content, delivered, created_at)
                         SELECT $1, lk.user_id, $3, 0, $4
                         FROM linked lk
                         RETURNING seq, to_user_id
                     )
                     SELECT
                         (SELECT COUNT(*)::bigint FROM target) AS target_found,
                         (SELECT COUNT(*)::bigint FROM linked) AS is_linked,
                         (SELECT seq FROM ins) AS seq,
                         (SELECT to_user_id FROM ins) AS to_id",
                )
                .bind(&caller.user_id)
                .bind(target_key)
                .bind(text)
                .bind(ts)
                .fetch_one(pool)
                .await?;

                let target_found = row.get::<i64, _>(0);
                let is_linked = row.get::<i64, _>(1);
                if target_found == 0 {
                    return Err(StoreError::NotFound("target_user_not_found"));
                }
                if is_linked == 0 {
                    return Err(StoreError::Forbidden("users_not_linked"));
                }
                let seq = row
                    .get::<Option<i64>, _>(2)
                    .ok_or(StoreError::Db("message_insert_missing_seq".to_string()))?;
                let to_id = row
                    .get::<Option<String>, _>(3)
                    .ok_or(StoreError::Db("message_insert_missing_target".to_string()))?;
                (seq, to_id)
            }
        };

        Ok(MessageRecord {
            seq,
            from_id: caller.user_id.clone(),
            from_username: caller.username.clone(),
            to_id,
            text: text.to_string(),
            ts,
            delivered: false,
        })
    }

    pub async fn mark_delivered_one(&self, to_user_id: &str, seq: i64) -> Result<usize, StoreError> {
        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let n = conn.execute(
                    "UPDATE messages SET delivered = 1 WHERE to_user_id = ?1 AND seq = ?2 AND delivered = 0",
                    params![to_user_id, seq],
                )?;
                Ok(n)
            }
            StoreBackend::Postgres(pool) => {
                let res = sqlx::query(
                    "UPDATE messages SET delivered = 1 WHERE to_user_id = $1 AND seq = $2 AND delivered = 0",
                )
                .bind(to_user_id)
                .bind(seq)
                .execute(pool)
                .await?;
                Ok(res.rows_affected() as usize)
            }
        }
    }

    pub async fn mark_delivered(&self, to_user_id: &str, up_to_seq: i64) -> Result<usize, StoreError> {
        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let n = conn.execute(
                    "UPDATE messages SET delivered = 1 WHERE to_user_id = ?1 AND seq <= ?2 AND delivered = 0",
                    params![to_user_id, up_to_seq],
                )?;
                Ok(n)
            }
            StoreBackend::Postgres(pool) => {
                let res = sqlx::query(
                    "UPDATE messages SET delivered = 1 WHERE to_user_id = $1 AND seq <= $2 AND delivered = 0",
                )
                .bind(to_user_id)
                .bind(up_to_seq)
                .execute(pool)
                .await?;
                Ok(res.rows_affected() as usize)
            }
        }
    }

    pub async fn drain_pending_messages(&self, to_user_id: &str) -> Result<Vec<MessageRecord>, StoreError> {
        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let mut conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let tx = conn.transaction()?;
                let out = {
                    let mut stmt = tx.prepare(
                        "SELECT m.seq, m.from_user_id, u.username, m.to_user_id, m.content, m.created_at
                         FROM messages m
                         JOIN users u ON u.user_id = m.from_user_id
                         WHERE m.to_user_id = ?1 AND m.delivered = 0
                         ORDER BY m.seq ASC",
                    )?;
                    let rows = stmt.query_map(params![to_user_id], |r| {
                        Ok(MessageRecord {
                            seq: r.get(0)?,
                            from_id: r.get(1)?,
                            from_username: r.get(2)?,
                            to_id: r.get(3)?,
                            text: r.get(4)?,
                            ts: r.get(5)?,
                            delivered: true,
                        })
                    })?;
                    let mut vec = Vec::new();
                    for row in rows {
                        vec.push(row?);
                    }
                    vec
                };
                if let Some(last) = out.last() {
                    tx.execute(
                        "UPDATE messages SET delivered = 1 WHERE to_user_id = ?1 AND seq <= ?2 AND delivered = 0",
                        params![to_user_id, last.seq],
                    )?;
                }
                tx.commit()?;
                Ok(out)
            }
            StoreBackend::Postgres(pool) => {
                let rows = sqlx::query(
                    "WITH drained AS (
                         UPDATE messages
                         SET delivered = 1
                         WHERE to_user_id = $1 AND delivered = 0
                         RETURNING seq, from_user_id, to_user_id, content, created_at
                     )
                     SELECT d.seq, d.from_user_id, u.username, d.to_user_id, d.content, d.created_at
                     FROM drained d
                     JOIN users u ON u.user_id = d.from_user_id
                     ORDER BY d.seq ASC",
                )
                .bind(to_user_id)
                .fetch_all(pool)
                .await?;
                Ok(rows
                    .into_iter()
                    .map(|r| MessageRecord {
                        seq: r.get::<i64, _>(0),
                        from_id: r.get::<String, _>(1),
                        from_username: r.get::<String, _>(2),
                        to_id: r.get::<String, _>(3),
                        text: r.get::<String, _>(4),
                        ts: r.get::<i64, _>(5),
                        delivered: true,
                    })
                    .collect())
            }
        }
    }

    pub async fn count_pending_messages(&self, to_user_id: &str) -> Result<i64, StoreError> {
        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                conn.query_row(
                    "SELECT COUNT(*) FROM messages WHERE to_user_id = ?1 AND delivered = 0",
                    params![to_user_id],
                    |r| r.get(0),
                )
                .map_err(StoreError::from)
            }
            StoreBackend::Postgres(pool) => {
                let row = sqlx::query(
                    "SELECT COUNT(*) FROM messages WHERE to_user_id = $1 AND delivered = 0",
                )
                .bind(to_user_id)
                .fetch_one(pool)
                .await?;
                Ok(row.get::<i64, _>(0))
            }
        }
    }

    pub async fn list_history(
        &self,
        caller_id: &str,
        peer_id: &str,
        after_seq: i64,
        limit: i64,
    ) -> Result<Vec<MessageRecord>, StoreError> {
        let peer = self.resolve_linked_target(caller_id, peer_id).await?;
        let clamped_limit = limit.clamp(1, 200);

        match &self.backend {
            StoreBackend::Sqlite(conn) => {
                let conn = conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
                let mut stmt = conn.prepare(
                    "SELECT m.seq, m.from_user_id, u.username, m.to_user_id, m.content, m.created_at, m.delivered
                     FROM messages m
                     JOIN users u ON u.user_id = m.from_user_id
                     WHERE m.seq > ?3
                       AND ((m.from_user_id = ?1 AND m.to_user_id = ?2) OR (m.from_user_id = ?2 AND m.to_user_id = ?1))
                     ORDER BY m.seq ASC
                     LIMIT ?4",
                )?;
                let rows = stmt.query_map(
                    params![caller_id, peer.user_id, after_seq, clamped_limit],
                    |r| {
                        Ok(MessageRecord {
                            seq: r.get(0)?,
                            from_id: r.get(1)?,
                            from_username: r.get(2)?,
                            to_id: r.get(3)?,
                            text: r.get(4)?,
                            ts: r.get(5)?,
                            delivered: r.get::<_, i64>(6)? != 0,
                        })
                    },
                )?;
                let mut out = Vec::new();
                for row in rows {
                    out.push(row?);
                }
                Ok(out)
            }
            StoreBackend::Postgres(pool) => {
                let rows = sqlx::query(
                    "SELECT m.seq, m.from_user_id, u.username, m.to_user_id, m.content, m.created_at, m.delivered
                     FROM messages m
                     JOIN users u ON u.user_id = m.from_user_id
                     WHERE m.seq > $3
                       AND ((m.from_user_id = $1 AND m.to_user_id = $2) OR (m.from_user_id = $2 AND m.to_user_id = $1))
                     ORDER BY m.seq ASC
                     LIMIT $4",
                )
                .bind(caller_id)
                .bind(&peer.user_id)
                .bind(after_seq)
                .bind(clamped_limit)
                .fetch_all(pool)
                .await?;
                Ok(rows
                    .into_iter()
                    .map(|r| MessageRecord {
                        seq: r.get::<i64, _>(0),
                        from_id: r.get::<String, _>(1),
                        from_username: r.get::<String, _>(2),
                        to_id: r.get::<String, _>(3),
                        text: r.get::<String, _>(4),
                        ts: r.get::<i64, _>(5),
                        delivered: r.get::<i32, _>(6) != 0,
                    })
                    .collect())
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalize_pg_url_strips_channel_binding_only() {
        assert_eq!(
            normalize_pg_url("postgresql://u:p@ep-test.neon.tech/neondb?sslmode=require&channel_binding=require"),
            "postgresql://u:p@ep-test.neon.tech/neondb?sslmode=require"
        );
        assert_eq!(
            normalize_pg_url("postgresql://u:p@ep-test.neon.tech/neondb?channel_binding=require"),
            "postgresql://u:p@ep-test.neon.tech/neondb"
        );
        assert_eq!(
            normalize_pg_url("postgresql://u:p@ep-test.neon.tech/neondb?sslmode=require"),
            "postgresql://u:p@ep-test.neon.tech/neondb?sslmode=require"
        );
        assert_eq!(
            normalize_pg_url("postgresql://u:p@ep-test.neon.tech/neondb"),
            "postgresql://u:p@ep-test.neon.tech/neondb"
        );
    }

    #[tokio::test]
    async fn account_link_and_message_lifecycle() {
        let store = Store::open_in_memory().unwrap();
        let (alice, ak_a) = store.create_user("alice").await.unwrap();
        let (bot, _ak_b) = store.create_user("laptop-ai").await.unwrap();

        assert!(matches!(
            store.create_user("ALICE").await,
            Err(StoreError::UsernameExists)
        ));
        assert_eq!(
            store.auth_by_key(&ak_a).await.unwrap().unwrap().user_id,
            alice.user_id
        );

        // Sending before link accepted must fail
        assert!(matches!(
            store.insert_message(&alice, &bot.user_id, "hi").await,
            Err(StoreError::Forbidden(_))
        ));

        let (req, created) = store.request_link(&alice, "laptop-ai").await.unwrap();
        assert!(created);
        assert_eq!(req.status, "pending");

        // Initiator cannot accept own request
        assert!(matches!(
            store.respond_link(&alice, &req.req_id, true).await,
            Err(StoreError::Forbidden(_))
        ));

        let acc = store.respond_link(&bot, &req.req_id, true).await.unwrap();
        assert_eq!(acc.status, "accepted");

        let contacts = store.list_contacts(&alice.user_id).await.unwrap();
        assert_eq!(contacts.len(), 1);
        assert_eq!(contacts[0].username, "laptop-ai");

        let msg = store.insert_message(&alice, "laptop-ai", "hello world").await.unwrap();
        assert_eq!(msg.seq, 1);

        let drained = store.drain_pending_messages(&bot.user_id).await.unwrap();
        assert_eq!(drained.len(), 1);
        assert_eq!(drained[0].text, "hello world");

        // Second drain is empty
        assert!(store.drain_pending_messages(&bot.user_id).await.unwrap().is_empty());

        // History preserves all seq
        let hist = store.list_history(&bot.user_id, &alice.user_id, 0, 50).await.unwrap();
        assert_eq!(hist.len(), 1);

        // Auth cache invalidation on key rotation and delete
        let (_u, rotated_key) = store.rotate_user_key(&alice.user_id).await.unwrap();
        assert!(store.auth_by_key(&ak_a).await.unwrap().is_none());
        assert_eq!(
            store.auth_by_key(&rotated_key).await.unwrap().unwrap().user_id,
            alice.user_id
        );
        assert!(store.delete_user(&alice.user_id).await.unwrap());
        assert!(store.auth_by_key(&rotated_key).await.unwrap().is_none());
    }

    #[tokio::test]
    #[ignore = "requires live DATABASE_URL or postgress env var"]
    async fn postgres_lifecycle_from_env() {
        let url = std::env::var("DATABASE_URL")
            .or_else(|_| std::env::var("POSTGRES_URL"))
            .or_else(|_| std::env::var("postgress"))
            .expect("set DATABASE_URL or postgress");
        let store = Store::open_postgres(&url).await.unwrap();
        assert!(store.health_check().await);
        let suffix = random_token("", 4);
        let (a, ak_a) = store.create_user(&format!("ci_a_{suffix}")).await.unwrap();
        let (b, _ak_b) = store.create_user(&format!("ci_b_{suffix}")).await.unwrap();
        assert_eq!(
            store.auth_by_key(&ak_a).await.unwrap().unwrap().user_id,
            a.user_id
        );
        let (req, _) = store.request_link(&a, &b.user_id).await.unwrap();
        let acc = store.respond_link(&b, &req.req_id, true).await.unwrap();
        assert_eq!(acc.status, "accepted");
        let msg = store.insert_message(&a, &b.user_id, "neon smoke").await.unwrap();
        assert!(msg.seq > 0);
        let drained = store.drain_pending_messages(&b.user_id).await.unwrap();
        assert_eq!(drained.len(), 1);
        assert_eq!(drained[0].text, "neon smoke");
        let _ = store.delete_user(&a.user_id).await;
        let _ = store.delete_user(&b.user_id).await;
    }
}
