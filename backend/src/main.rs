mod admin;
mod store;

use axum::{
    extract::{
        ws::{Message, WebSocket, WebSocketUpgrade},
        Query, State,
    },
    http::{HeaderMap, StatusCode},
    response::{Html, IntoResponse},
    routing::{get, post},
    Json, Router,
};
use futures_util::{SinkExt, StreamExt};
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{Arc, RwLock};
use tokio::sync::mpsc;

use crate::admin::{admin_delete_user, admin_list_users, admin_rotate_key, resolve_master, store_err_resp, verify_master};
use crate::store::{Store, UserRecord};

const PORTAL_HTML: &str = include_str!("portal.html");

type HubMap = Arc<RwLock<HashMap<String, Vec<mpsc::UnboundedSender<String>>>>>;

#[derive(Clone)]
pub struct AppState {
    pub store: Store,
    pub master_password: String,
    pub hub: HubMap,
}

impl AppState {
    pub fn push_ws(&self, user_id: &str, payload: &Value) -> usize {
        let text = payload.to_string();
        let Ok(mut guard) = self.hub.write() else {
            return 0;
        };
        let Some(senders) = guard.get_mut(user_id) else {
            return 0;
        };
        senders.retain(|tx| tx.send(text.clone()).is_ok());
        senders.len()
    }

    pub fn is_online(&self, user_id: &str) -> bool {
        let Ok(guard) = self.hub.read() else {
            return false;
        };
        guard
            .get(user_id)
            .map(|v| v.iter().any(|tx| !tx.is_closed()))
            .unwrap_or(false)
    }
}

#[derive(Deserialize)]
struct NewAccountReq {
    username: String,
    #[serde(default)]
    master_password: String,
    #[serde(rename = "master password", default)]
    master_password_space: String,
}

#[derive(Deserialize)]
struct LinkReqBody {
    #[serde(default)]
    api_key: String,
    #[serde(default)]
    api_key1: String,
    #[serde(default)]
    username: String,
    #[serde(default)]
    user_name: String,
}

#[derive(Deserialize)]
struct LinkRespondBody {
    #[serde(default)]
    api_key: String,
    #[serde(default)]
    api_key1: String,
    req_id: String,
    #[serde(default)]
    decision: String,
    #[serde(default)]
    action: String,
}

#[derive(Deserialize)]
struct SendMessageBody {
    #[serde(default)]
    api_key: String,
    #[serde(default)]
    api_key1: String,
    #[serde(default)]
    target_id: String,
    #[serde(default)]
    username: String,
    #[serde(default)]
    message_content: String,
    #[serde(default)]
    text: String,
}

#[derive(Deserialize)]
struct AckBody {
    #[serde(default)]
    api_key: String,
    #[serde(default)]
    seq: i64,
    #[serde(default)]
    up_to_seq: i64,
}

#[derive(Deserialize)]
struct KeyQuery {
    #[serde(default)]
    api_key: String,
}

#[derive(Deserialize)]
struct HistoryQuery {
    peer_id: String,
    #[serde(default)]
    after_seq: i64,
    #[serde(default = "default_limit")]
    limit: i64,
    #[serde(default)]
    api_key: String,
}

fn default_limit() -> i64 {
    50
}

fn first_non_empty<'a>(items: &[&'a str]) -> &'a str {
    for &s in items {
        let t = s.trim();
        if !t.is_empty() {
            return t;
        }
    }
    ""
}

fn extract_bearer_or_key(
    headers: &HeaderMap,
    query_key: &str,
    body_key1: &str,
    body_key2: &str,
) -> String {
    if let Some(auth) = headers.get(axum::http::header::AUTHORIZATION) {
        if let Ok(s) = auth.to_str() {
            let trimmed = s.trim();
            if let Some(rest) = trimmed.strip_prefix("Bearer ") {
                if !rest.trim().is_empty() {
                    return rest.trim().to_string();
                }
            } else if let Some(rest) = trimmed.strip_prefix("bearer ") {
                if !rest.trim().is_empty() {
                    return rest.trim().to_string();
                }
            }
        }
    }
    first_non_empty(&[query_key, body_key1, body_key2]).to_string()
}

async fn authenticate_user(
    state: &AppState,
    headers: &HeaderMap,
    query_key: &str,
    body_key1: &str,
    body_key2: &str,
) -> Result<UserRecord, (StatusCode, Json<Value>)> {
    let key = extract_bearer_or_key(headers, query_key, body_key1, body_key2);
    if key.is_empty() {
        return Err((
            StatusCode::UNAUTHORIZED,
            Json(json!({"ok": false, "error": "missing_api_key"})),
        ));
    }
    let user = state
        .store
        .auth_by_key(&key)
        .await
        .map_err(store_err_resp)?
        .ok_or((
            StatusCode::UNAUTHORIZED,
            Json(json!({"ok": false, "error": "invalid_api_key"})),
        ))?;
    Ok(user)
}

async fn portal_index() -> Html<&'static str> {
    Html(PORTAL_HTML)
}

async fn healthz(State(state): State<AppState>) -> (StatusCode, Json<Value>) {
    let ok = state.store.health_check().await;
    let code = if ok {
        StatusCode::OK
    } else {
        StatusCode::SERVICE_UNAVAILABLE
    };
    let is_pg = state.store.is_postgres();
    (
        code,
        Json(json!({
            "ok": ok,
            "backend": state.store.backend_name(),
            "postgres": is_pg && ok,
            "sqlite": !is_pg && ok
        })),
    )
}

async fn new_account(
    State(state): State<AppState>,
    Json(req): Json<NewAccountReq>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let mp = resolve_master(&req.master_password, &req.master_password_space);
    verify_master(&state, &mp)?;
    let (user, api_key) = state
        .store
        .create_user(&req.username)
        .await
        .map_err(store_err_resp)?;
    Ok((
        StatusCode::CREATED,
        Json(json!({
            "ok": true,
            "user_id": user.user_id,
            "username": user.username,
            "api_key": api_key
        })),
    ))
}

async fn link_request(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<KeyQuery>,
    Json(req): Json<LinkReqBody>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let caller = authenticate_user(&state, &headers, &q.api_key, &req.api_key, &req.api_key1).await?;
    let target = first_non_empty(&[&req.username, &req.user_name]);
    if target.is_empty() {
        return Err((
            StatusCode::BAD_REQUEST,
            Json(json!({"ok": false, "error": "missing_username"})),
        ));
    }
    let (rec, created_new) = state
        .store
        .request_link(&caller, target)
        .await
        .map_err(store_err_resp)?;

    if created_new {
        let evt = json!({
            "type": "link_request",
            "req_id": rec.req_id,
            "from_id": rec.from_id,
            "from_username": rec.from_username
        });
        state.push_ws(&rec.to_id, &evt);
    }

    let status_code = if rec.status == "accepted" {
        StatusCode::OK
    } else {
        StatusCode::ACCEPTED
    };
    let peer_id = if rec.from_id == caller.user_id {
        &rec.to_id
    } else {
        &rec.from_id
    };
    let peer_username = if rec.from_id == caller.user_id {
        &rec.to_username
    } else {
        &rec.from_username
    };

    Ok((
        status_code,
        Json(json!({
            "ok": true,
            "status": rec.status,
            "req_id": rec.req_id,
            "target_id": peer_id,
            "username": peer_username
        })),
    ))
}

async fn link_pending(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<KeyQuery>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let caller = authenticate_user(&state, &headers, &q.api_key, "", "").await?;
    let requests = state
        .store
        .pending_links(&caller.user_id)
        .await
        .map_err(store_err_resp)?;
    Ok((StatusCode::OK, Json(json!({"ok": true, "requests": requests}))))
}

async fn link_respond(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<KeyQuery>,
    Json(req): Json<LinkRespondBody>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let caller = authenticate_user(&state, &headers, &q.api_key, &req.api_key, &req.api_key1).await?;
    let dec = first_non_empty(&[&req.decision, &req.action]).to_ascii_lowercase();
    let accept = match dec.as_str() {
        "accept" | "accepted" | "allow" | "yes" => true,
        "deny" | "denied" | "reject" | "no" => false,
        _ => {
            return Err((
                StatusCode::BAD_REQUEST,
                Json(json!({"ok": false, "error": "invalid_decision"})),
            ));
        }
    };

    let rec = state
        .store
        .respond_link(&caller, &req.req_id, accept)
        .await
        .map_err(store_err_resp)?;

    let evt = json!({
        "type": "link_updated",
        "req_id": rec.req_id,
        "status": rec.status,
        "target_id": caller.user_id,
        "username": caller.username
    });
    state.push_ws(&rec.from_id, &evt);

    Ok((
        StatusCode::OK,
        Json(json!({
            "ok": true,
            "req_id": rec.req_id,
            "status": rec.status,
            "target_id": rec.from_id,
            "username": rec.from_username
        })),
    ))
}

async fn list_contacts(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<KeyQuery>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let caller = authenticate_user(&state, &headers, &q.api_key, "", "").await?;
    let peers = state
        .store
        .list_contacts(&caller.user_id)
        .await
        .map_err(store_err_resp)?;
    let contacts: Vec<Value> = peers
        .into_iter()
        .map(|u| {
            let online = state.is_online(&u.user_id);
            json!({
                "user_id": u.user_id,
                "username": u.username,
                "online": online
            })
        })
        .collect();
    Ok((StatusCode::OK, Json(json!({"ok": true, "contacts": contacts}))))
}

async fn send_message(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<KeyQuery>,
    Json(req): Json<SendMessageBody>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let caller = authenticate_user(&state, &headers, &q.api_key, &req.api_key, &req.api_key1).await?;
    let target = first_non_empty(&[&req.target_id, &req.username]);
    let content = first_non_empty(&[&req.message_content, &req.text]);
    if target.is_empty() {
        return Err((
            StatusCode::BAD_REQUEST,
            Json(json!({"ok": false, "error": "missing_target_id"})),
        ));
    }

    let msg = state
        .store
        .insert_message(&caller, target, content)
        .await
        .map_err(store_err_resp)?;

    let evt = json!({
        "type": "message",
        "seq": msg.seq,
        "from_id": msg.from_id,
        "from_username": msg.from_username,
        "to_id": msg.to_id,
        "text": msg.text,
        "ts": msg.ts
    });

    let ws_delivered = state.push_ws(&msg.to_id, &evt) > 0;
    if ws_delivered {
        let store = state.store.clone();
        let to_id = msg.to_id.clone();
        let seq = msg.seq;
        tokio::spawn(async move {
            let _ = store.mark_delivered_one(&to_id, seq).await;
        });
    }

    Ok((
        StatusCode::OK,
        Json(json!({
            "ok": true,
            "seq": msg.seq,
            "to_id": msg.to_id,
            "ts": msg.ts,
            "delivered_ws": ws_delivered
        })),
    ))
}

async fn drain_pending(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<KeyQuery>,
    body: Option<Json<Value>>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let (bk1, bk2) = match &body {
        Some(Json(v)) => (
            v.get("api_key").and_then(|x| x.as_str()).unwrap_or("").to_string(),
            v.get("api_key1").and_then(|x| x.as_str()).unwrap_or("").to_string(),
        ),
        None => (String::new(), String::new()),
    };
    let caller = authenticate_user(&state, &headers, &q.api_key, &bk1, &bk2).await?;
    let messages = state
        .store
        .drain_pending_messages(&caller.user_id)
        .await
        .map_err(store_err_resp)?;
    Ok((StatusCode::OK, Json(json!({"ok": true, "messages": messages}))))
}

async fn get_history(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<HistoryQuery>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let caller = authenticate_user(&state, &headers, &q.api_key, "", "").await?;
    let messages = state
        .store
        .list_history(&caller.user_id, &q.peer_id, q.after_seq, q.limit)
        .await
        .map_err(store_err_resp)?;
    Ok((StatusCode::OK, Json(json!({"ok": true, "messages": messages}))))
}

async fn ack_messages(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<KeyQuery>,
    Json(req): Json<AckBody>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let caller = authenticate_user(&state, &headers, &q.api_key, &req.api_key, "").await?;
    let seq = if req.up_to_seq > 0 { req.up_to_seq } else { req.seq };
    let updated = state
        .store
        .mark_delivered(&caller.user_id, seq)
        .await
        .map_err(store_err_resp)?;
    Ok((StatusCode::OK, Json(json!({"ok": true, "acked": updated}))))
}

async fn ws_upgrade(
    ws: WebSocketUpgrade,
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(q): Query<KeyQuery>,
) -> Result<impl IntoResponse, (StatusCode, Json<Value>)> {
    let user = authenticate_user(&state, &headers, &q.api_key, "", "").await?;
    Ok(ws.on_upgrade(move |socket| handle_ws(socket, state, user)))
}

async fn handle_ws(socket: WebSocket, state: AppState, user: UserRecord) {
    let (mut ws_tx, mut ws_rx) = socket.split();
    let (tx, mut rx) = mpsc::unbounded_channel::<String>();

    {
        if let Ok(mut guard) = state.hub.write() {
            guard.entry(user.user_id.clone()).or_default().push(tx.clone());
        }
    }

    let pending_links = state
        .store
        .pending_links(&user.user_id)
        .await
        .map(|v| v.len())
        .unwrap_or(0);
    let unread_messages = state
        .store
        .count_pending_messages(&user.user_id)
        .await
        .unwrap_or(0);

    let hello = json!({
        "type": "hello",
        "user_id": user.user_id,
        "username": user.username,
        "pending_links": pending_links,
        "unread_messages": unread_messages
    });
    let _ = tx.send(hello.to_string());

    let writer = tokio::spawn(async move {
        while let Some(msg_text) = rx.recv().await {
            if ws_tx.send(Message::Text(msg_text)).await.is_err() {
                break;
            }
        }
    });

    while let Some(Ok(frame)) = ws_rx.next().await {
        match frame {
            Message::Text(txt) => {
                if let Ok(v) = serde_json::from_str::<Value>(&txt) {
                    let kind = v.get("type").and_then(|x| x.as_str()).unwrap_or("");
                    if kind == "ping" {
                        let _ = tx.send(json!({"type": "pong"}).to_string());
                    } else if kind == "message" {
                        let target = v
                            .get("target_id")
                            .or_else(|| v.get("username"))
                            .and_then(|x| x.as_str())
                            .unwrap_or("");
                        let content = v
                            .get("message_content")
                            .or_else(|| v.get("text"))
                            .and_then(|x| x.as_str())
                            .unwrap_or("");
                        match state.store.insert_message(&user, target, content).await {
                            Ok(msg) => {
                                let evt = json!({
                                    "type": "message",
                                    "seq": msg.seq,
                                    "from_id": msg.from_id,
                                    "from_username": msg.from_username,
                                    "to_id": msg.to_id,
                                    "text": msg.text,
                                    "ts": msg.ts
                                });
                                let delivered = state.push_ws(&msg.to_id, &evt) > 0;
                                if delivered {
                                    let store = state.store.clone();
                                    let to_id = msg.to_id.clone();
                                    let seq = msg.seq;
                                    tokio::spawn(async move {
                                        let _ = store.mark_delivered_one(&to_id, seq).await;
                                    });
                                }
                                let _ = tx.send(
                                    json!({"type": "ack", "seq": msg.seq, "to_id": msg.to_id})
                                        .to_string(),
                                );
                            }
                            Err(e) => {
                                let (_, Json(err_json)) = store_err_resp(e);
                                let _ = tx.send(
                                    json!({"type": "error", "error": err_json["error"]}).to_string(),
                                );
                            }
                        }
                    }
                }
            }
            Message::Ping(p) => {
                let _ = p;
            }
            Message::Close(_) => break,
            _ => {}
        }
    }

    if let Ok(mut guard) = state.hub.write() {
        if let Some(list) = guard.get_mut(&user.user_id) {
            list.retain(|s| !s.is_closed());
            if list.is_empty() {
                guard.remove(&user.user_id);
            }
        }
    }
    drop(tx);
    let _ = writer.await;
}

pub fn build_router(state: AppState) -> Router {
    Router::new()
        .route("/", get(portal_index))
        .route("/healthz", get(healthz))
        .route("/api/new_account", post(new_account))
        .route("/api/link/request", post(link_request))
        .route("/api/link", post(link_request))
        .route("/api/link/pending", get(link_pending))
        .route("/api/link/respond", post(link_respond))
        .route("/api/link_request_accept_or_deny", post(link_respond))
        .route("/api/contacts", get(list_contacts))
        .route("/api/message", post(send_message))
        .route("/api/messages/pending", get(drain_pending).post(drain_pending))
        .route("/api/recieve_message", get(drain_pending).post(drain_pending))
        .route("/api/receive_message", get(drain_pending).post(drain_pending))
        .route("/api/messages", get(get_history))
        .route("/api/messages/ack", post(ack_messages))
        .route("/api/admin/users", post(admin_list_users))
        .route("/api/admin/rotate_key", post(admin_rotate_key))
        .route("/api/admin/delete_user", post(admin_delete_user))
        .route("/ws", get(ws_upgrade))
        .with_state(state)
}

fn load_env_file(path: &str) {
    let Ok(contents) = std::fs::read_to_string(path) else {
        return;
    };
    for line in contents.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') {
            continue;
        }
        if let Some((k, v)) = trimmed.split_once('=') {
            let key = k.trim();
            let mut val = v.trim();
            if (val.starts_with('"') && val.ends_with('"') && val.len() >= 2)
                || (val.starts_with('\'') && val.ends_with('\'') && val.len() >= 2)
            {
                val = &val[1..val.len() - 1];
            }
            if !key.is_empty() && std::env::var_os(key).is_none() {
                std::env::set_var(key, val);
            }
        }
    }
}

fn load_dotenv_if_present() {
    load_env_file(".env");
    load_env_file(".env.neon");
}

fn read_database_url() -> Option<String> {
    for key in ["DATABASE_URL", "POSTGRES_URL", "NEON_DATABASE_URL", "postgress"] {
        if let Ok(val) = std::env::var(key) {
            let trimmed = val.trim();
            if !trimmed.is_empty() {
                return Some(trimmed.to_string());
            }
        }
    }
    None
}

#[tokio::main]
async fn main() {
    load_dotenv_if_present();

    let master_password = std::env::var("MASTER_PASSWORD")
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .expect("MASTER_PASSWORD must be set in environment or .env");

    let bind_addr = std::env::var("BIND_ADDR")
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "0.0.0.0:8080".to_string());

    let (store, db_label) = if let Some(database_url) = read_database_url() {
        let store = Store::open_postgres(&database_url)
            .await
            .expect("failed to initialize PostgreSQL database");
        (store, "postgres".to_string())
    } else {
        let db_path = std::env::var("DB_PATH")
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "./data/chat.db".to_string());
        let store = Store::open(&db_path).expect("failed to initialize SQLite database");
        (store, format!("sqlite:{db_path}"))
    };

    let state = AppState {
        store,
        master_password,
        hub: Arc::new(RwLock::new(HashMap::new())),
    };

    let listener = tokio::net::TcpListener::bind(&bind_addr)
        .await
        .expect("failed to bind TCP listener");
    eprintln!("alienwave-chat-backend listening on {bind_addr} (db: {db_label})");

    axum::serve(listener, build_router(state))
        .await
        .expect("server error");
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};

    async fn http_call(addr: &str, method: &str, path: &str, token: Option<&str>, body: Option<&str>) -> (u16, String) {
        let mut sock = tokio::net::TcpStream::connect(addr).await.unwrap();
        let body_str = body.unwrap_or("");
        let auth_hdr = match token {
            Some(t) => format!("Authorization: Bearer {t}\r\n"),
            None => String::new(),
        };
        let req = format!(
            "{method} {path} HTTP/1.1\r\nHost: {addr}\r\n{auth_hdr}Content-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body_str}",
            body_str.len()
        );
        sock.write_all(req.as_bytes()).await.unwrap();
        let mut resp = String::new();
        sock.read_to_string(&mut resp).await.unwrap();
        let (head, payload) = resp.split_once("\r\n\r\n").unwrap_or((&resp, ""));
        let code: u16 = head
            .lines()
            .next()
            .unwrap()
            .split_whitespace()
            .nth(1)
            .unwrap()
            .parse()
            .unwrap();
        (code, payload.to_string())
    }

    #[tokio::test]
    async fn full_http_contract_smoke_test() {
        let state = AppState {
            store: Store::open_in_memory().unwrap(),
            master_password: "secret-master".to_string(),
            hub: Arc::new(RwLock::new(HashMap::new())),
        };
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap().to_string();
        tokio::spawn(async move {
            axum::serve(listener, build_router(state)).await.unwrap();
        });

        let (code, body) = http_call(&addr, "GET", "/healthz", None, None).await;
        assert_eq!(code, 200);
        assert!(body.contains("\"ok\":true"));

        let (code, _) = http_call(
            &addr,
            "POST",
            "/api/new_account",
            None,
            Some("{\"username\":\"alice\",\"master_password\":\"wrong\"}"),
        )
        .await;
        assert_eq!(code, 403);

        let (code, a_json) = http_call(
            &addr,
            "POST",
            "/api/new_account",
            None,
            Some("{\"username\":\"alice\",\"master_password\":\"secret-master\"}"),
        )
        .await;
        assert_eq!(code, 201);
        let a_val: Value = serde_json::from_str(&a_json).unwrap();
        let key_a = a_val["api_key"].as_str().unwrap().to_string();

        let (code, b_json) = http_call(
            &addr,
            "POST",
            "/api/new_account",
            None,
            Some("{\"username\":\"edge-ai\",\"master password\":\"secret-master\"}"),
        )
        .await;
        assert_eq!(code, 201);
        let b_val: Value = serde_json::from_str(&b_json).unwrap();
        let key_b = b_val["api_key"].as_str().unwrap().to_string();

        let (code, link_json) = http_call(
            &addr,
            "POST",
            "/api/link/request",
            Some(&key_a),
            Some("{\"username\":\"edge-ai\"}"),
        )
        .await;
        assert_eq!(code, 202);
        let req_id = serde_json::from_str::<Value>(&link_json).unwrap()["req_id"]
            .as_str()
            .unwrap()
            .to_string();

        let (code, _) = http_call(
            &addr,
            "POST",
            "/api/link/respond",
            Some(&key_b),
            Some(&format!("{{\"req_id\":\"{req_id}\",\"decision\":\"accept\"}}")),
        )
        .await;
        assert_eq!(code, 200);

        let (code, _) = http_call(
            &addr,
            "POST",
            "/api/message",
            Some(&key_a),
            Some("{\"target_id\":\"edge-ai\",\"message_content\":\"ping via ci\"}"),
        )
        .await;
        assert_eq!(code, 200);

        // Verify compat alias /api/recieve_message works
        let (code, recv_json) = http_call(&addr, "GET", "/api/recieve_message", Some(&key_b), None).await;
        assert_eq!(code, 200);
        assert!(recv_json.contains("ping via ci"));
    }
}
