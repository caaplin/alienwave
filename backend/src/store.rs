use rand::RngCore;
use rusqlite::{params, Connection, OptionalExtension};
use serde::Serialize;
use sha2::{Digest, Sha256};
use std::path::Path;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

#[derive(Clone)]
pub struct Store {
    conn: Arc<Mutex<Connection>>,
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

impl Store {
    pub fn open<P: AsRef<Path>>(path: P) -> Result<Self, StoreError> {
        if let Some(parent) = path.as_ref().parent() {
            if !parent.as_os_str().is_empty() {
                std::fs::create_dir_all(parent)
                    .map_err(|e| StoreError::Db(format!("mkdir failed: {e}")))?;
            }
        }
        let conn = Connection::open(path)?;
        Self::init_conn(conn)
    }

    pub fn open_in_memory() -> Result<Self, StoreError> {
        let conn = Connection::open_in_memory()?;
        Self::init_conn(conn)
    }

    fn init_conn(conn: Connection) -> Result<Self, StoreError> {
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
        Ok(Self {
            conn: Arc::new(Mutex::new(conn)),
        })
    }

    pub fn health_check(&self) -> bool {
        let Ok(conn) = self.conn.lock() else {
            return false;
        };
        conn.query_row("SELECT 1", [], |r| r.get::<_, i64>(0)).is_ok()
    }

    pub fn create_user(&self, raw_username: &str) -> Result<(UserRecord, String), StoreError> {
        let username = raw_username.trim();
        if !valid_username(username) {
            return Err(StoreError::UsernameInvalid);
        }
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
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

        let user_id = random_token("uid_", 4);
        let api_key = random_token("ak_", 16);
        let key_hash = hash_api_key(&api_key);
        let ts = now_unix();

        conn.execute(
            "INSERT INTO users(user_id, username, api_key_hash, created_at) VALUES(?1, ?2, ?3, ?4)",
            params![user_id, username, key_hash, ts],
        )?;

        Ok((
            UserRecord {
                user_id,
                username: username.to_string(),
                created_at: ts,
            },
            api_key,
        ))
    }

    pub fn auth_by_key(&self, api_key: &str) -> Result<Option<UserRecord>, StoreError> {
        let key = api_key.trim();
        if key.is_empty() {
            return Ok(None);
        }
        let hash = hash_api_key(key);
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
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
        .map_err(StoreError::from)
    }

    pub fn list_users(&self) -> Result<Vec<UserRecord>, StoreError> {
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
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

    pub fn rotate_user_key(&self, user_id: &str) -> Result<(UserRecord, String), StoreError> {
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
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
        let new_key = random_token("ak_", 16);
        let new_hash = hash_api_key(&new_key);
        conn.execute(
            "UPDATE users SET api_key_hash = ?1 WHERE user_id = ?2",
            params![new_hash, user_id],
        )?;
        Ok((user, new_key))
    }

    pub fn delete_user(&self, user_id: &str) -> Result<bool, StoreError> {
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
        let n = conn.execute("DELETE FROM users WHERE user_id = ?1", params![user_id])?;
        Ok(n > 0)
    }

    pub fn request_link(
        &self,
        caller: &UserRecord,
        target_username: &str,
    ) -> Result<(LinkRecord, bool), StoreError> {
        let target_name = target_username.trim();
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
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

        // Check existing link in either direction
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

    pub fn respond_link(
        &self,
        caller: &UserRecord,
        req_id: &str,
        accept: bool,
    ) -> Result<LinkRecord, StoreError> {
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
        let row: Option<(String, String, String, String, String)> = conn
            .query_row(
                "SELECT l.from_user_id, fu.username, l.to_user_id, tu.username, l.status
                 FROM links l
                 JOIN users fu ON fu.user_id = l.from_user_id
                 JOIN users tu ON tu.user_id = l.to_user_id
                 WHERE l.req_id = ?1",
                params![req_id.trim()],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?)),
            )
            .optional()?;
        let (from_id, from_username, to_id, to_username, _old_status) =
            row.ok_or(StoreError::NotFound("link_request_not_found"))?;

        if to_id != caller.user_id {
            return Err(StoreError::Forbidden("only_recipient_can_respond"));
        }

        let new_status = if accept { "accepted" } else { "denied" };
        let ts = now_unix();
        conn.execute(
            "UPDATE links SET status = ?1, updated_at = ?2 WHERE req_id = ?3",
            params![new_status, ts, req_id.trim()],
        )?;

        Ok(LinkRecord {
            req_id: req_id.trim().to_string(),
            from_id,
            from_username,
            to_id,
            to_username,
            status: new_status.to_string(),
            updated_at: ts,
        })
    }

    pub fn pending_links(&self, caller_id: &str) -> Result<Vec<LinkRecord>, StoreError> {
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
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

    pub fn list_contacts(&self, caller_id: &str) -> Result<Vec<UserRecord>, StoreError> {
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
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

    pub fn resolve_linked_target(
        &self,
        caller_id: &str,
        target_id_or_name: &str,
    ) -> Result<UserRecord, StoreError> {
        let key = target_id_or_name.trim();
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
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

    pub fn insert_message(
        &self,
        caller: &UserRecord,
        target_id_or_name: &str,
        content: &str,
    ) -> Result<MessageRecord, StoreError> {
        let text = content.trim();
        if text.is_empty() {
            return Err(StoreError::BadRequest("empty_message"));
        }
        let target = self.resolve_linked_target(&caller.user_id, target_id_or_name)?;
        let ts = now_unix();
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
        conn.execute(
            "INSERT INTO messages(from_user_id, to_user_id, content, delivered, created_at)
             VALUES(?1, ?2, ?3, 0, ?4)",
            params![caller.user_id, target.user_id, text, ts],
        )?;
        let seq = conn.last_insert_rowid();
        Ok(MessageRecord {
            seq,
            from_id: caller.user_id.clone(),
            from_username: caller.username.clone(),
            to_id: target.user_id,
            text: text.to_string(),
            ts,
            delivered: false,
        })
    }

    pub fn mark_delivered(&self, to_user_id: &str, up_to_seq: i64) -> Result<usize, StoreError> {
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
        let n = conn.execute(
            "UPDATE messages SET delivered = 1 WHERE to_user_id = ?1 AND seq <= ?2 AND delivered = 0",
            params![to_user_id, up_to_seq],
        )?;
        Ok(n)
    }

    pub fn drain_pending_messages(&self, to_user_id: &str) -> Result<Vec<MessageRecord>, StoreError> {
        let mut conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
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

    pub fn count_pending_messages(&self, to_user_id: &str) -> Result<i64, StoreError> {
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
        conn.query_row(
            "SELECT COUNT(*) FROM messages WHERE to_user_id = ?1 AND delivered = 0",
            params![to_user_id],
            |r| r.get(0),
        )
        .map_err(StoreError::from)
    }

    pub fn list_history(
        &self,
        caller_id: &str,
        peer_id: &str,
        after_seq: i64,
        limit: i64,
    ) -> Result<Vec<MessageRecord>, StoreError> {
        let peer = self.resolve_linked_target(caller_id, peer_id)?;
        let conn = self.conn.lock().map_err(|e| StoreError::Db(e.to_string()))?;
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
            params![caller_id, peer.user_id, after_seq, limit.clamp(1, 200)],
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
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn account_link_and_message_lifecycle() {
        let store = Store::open_in_memory().unwrap();
        let (alice, ak_a) = store.create_user("alice").unwrap();
        let (bot, _ak_b) = store.create_user("laptop-ai").unwrap();

        assert!(matches!(
            store.create_user("ALICE"),
            Err(StoreError::UsernameExists)
        ));
        assert_eq!(
            store.auth_by_key(&ak_a).unwrap().unwrap().user_id,
            alice.user_id
        );

        // Sending before link accepted must fail
        assert!(matches!(
            store.insert_message(&alice, &bot.user_id, "hi"),
            Err(StoreError::Forbidden(_))
        ));

        let (req, created) = store.request_link(&alice, "laptop-ai").unwrap();
        assert!(created);
        assert_eq!(req.status, "pending");

        // Initiator cannot accept own request
        assert!(matches!(
            store.respond_link(&alice, &req.req_id, true),
            Err(StoreError::Forbidden(_))
        ));

        let acc = store.respond_link(&bot, &req.req_id, true).unwrap();
        assert_eq!(acc.status, "accepted");

        let contacts = store.list_contacts(&alice.user_id).unwrap();
        assert_eq!(contacts.len(), 1);
        assert_eq!(contacts[0].username, "laptop-ai");

        let msg = store.insert_message(&alice, "laptop-ai", "hello world").unwrap();
        assert_eq!(msg.seq, 1);

        let drained = store.drain_pending_messages(&bot.user_id).unwrap();
        assert_eq!(drained.len(), 1);
        assert_eq!(drained[0].text, "hello world");

        // Second drain is empty
        assert!(store.drain_pending_messages(&bot.user_id).unwrap().is_empty());

        // History preserves all seq
        let hist = store.list_history(&bot.user_id, &alice.user_id, 0, 50).unwrap();
        assert_eq!(hist.len(), 1);
    }
}
