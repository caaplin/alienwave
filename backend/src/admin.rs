use axum::{extract::State, http::StatusCode, Json};
use serde::Deserialize;
use serde_json::{json, Value};

use crate::store::{constant_time_eq, StoreError};
use crate::AppState;

#[derive(Deserialize)]
pub struct AdminAuthReq {
    #[serde(default)]
    pub master_password: String,
    #[serde(rename = "master password", default)]
    pub master_password_space: String,
}

#[derive(Deserialize)]
pub struct AdminUserTargetReq {
    #[serde(default)]
    pub master_password: String,
    #[serde(rename = "master password", default)]
    pub master_password_space: String,
    pub user_id: String,
}

pub fn resolve_master(primary: &str, alt: &str) -> String {
    if !primary.is_empty() {
        primary.to_string()
    } else {
        alt.to_string()
    }
}

pub fn verify_master(state: &AppState, provided: &str) -> Result<(), (StatusCode, Json<Value>)> {
    if provided.is_empty() || !constant_time_eq(provided, &state.master_password) {
        return Err((
            StatusCode::FORBIDDEN,
            Json(json!({"ok": false, "error": "invalid_master_password"})),
        ));
    }
    Ok(())
}

pub fn store_err_resp(err: StoreError) -> (StatusCode, Json<Value>) {
    match err {
        StoreError::UsernameInvalid => (
            StatusCode::BAD_REQUEST,
            Json(json!({"ok": false, "error": "invalid_username"})),
        ),
        StoreError::UsernameExists => (
            StatusCode::CONFLICT,
            Json(json!({"ok": false, "error": "username_exists"})),
        ),
        StoreError::NotFound(e) => (
            StatusCode::NOT_FOUND,
            Json(json!({"ok": false, "error": e})),
        ),
        StoreError::Forbidden(e) => (
            StatusCode::FORBIDDEN,
            Json(json!({"ok": false, "error": e})),
        ),
        StoreError::BadRequest(e) => (
            StatusCode::BAD_REQUEST,
            Json(json!({"ok": false, "error": e})),
        ),
        StoreError::Db(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({"ok": false, "error": e})),
        ),
    }
}

pub async fn admin_list_users(
    State(state): State<AppState>,
    Json(req): Json<AdminAuthReq>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let mp = resolve_master(&req.master_password, &req.master_password_space);
    verify_master(&state, &mp)?;
    let users = state.store.list_users().await.map_err(store_err_resp)?;
    Ok((StatusCode::OK, Json(json!({"ok": true, "users": users}))))
}

pub async fn admin_rotate_key(
    State(state): State<AppState>,
    Json(req): Json<AdminUserTargetReq>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let mp = resolve_master(&req.master_password, &req.master_password_space);
    verify_master(&state, &mp)?;
    let (user, api_key) = state
        .store
        .rotate_user_key(req.user_id.trim())
        .await
        .map_err(store_err_resp)?;
    Ok((
        StatusCode::OK,
        Json(json!({
            "ok": true,
            "user_id": user.user_id,
            "username": user.username,
            "api_key": api_key
        })),
    ))
}

pub async fn admin_delete_user(
    State(state): State<AppState>,
    Json(req): Json<AdminUserTargetReq>,
) -> Result<(StatusCode, Json<Value>), (StatusCode, Json<Value>)> {
    let mp = resolve_master(&req.master_password, &req.master_password_space);
    verify_master(&state, &mp)?;
    let deleted = state
        .store
        .delete_user(req.user_id.trim())
        .await
        .map_err(store_err_resp)?;
    if !deleted {
        return Err((
            StatusCode::NOT_FOUND,
            Json(json!({"ok": false, "error": "user_not_found"})),
        ));
    }
    Ok((StatusCode::OK, Json(json!({"ok": true, "deleted": true}))))
}
