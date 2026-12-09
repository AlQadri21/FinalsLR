use axum::{
    body::Body,
    extract::{Path as AxumPath, Request, State},
    http::{header, HeaderMap, HeaderValue, StatusCode},
    middleware::{self, Next},
    response::{IntoResponse, Json, Response},
    routing::get,
    Router,
};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    env,
    fs::{self, File},
    io::{self, Read},
    net::SocketAddr,
    path::{Path, PathBuf},
    sync::Arc,
};
use tokio::net::TcpListener;
use tokio_util::io::ReaderStream;

const MAX_TEMPLATE_BYTES: u64 = 4 * 1024 * 1024;
const STREAM_CHUNK_BYTES: usize = 64 * 1024;

#[derive(Clone)]
struct AppState {
    releases_dir: PathBuf,
    bearer_token: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ReleaseMetadata {
    #[serde(default = "default_pack_version")]
    pack_version: i32,
    #[serde(default = "default_apk_version_code")]
    apk_version_code: i64,
    #[serde(default = "default_apk_version_name")]
    apk_version_name: String,
    #[serde(default)]
    release_notes: String,
}

fn default_pack_version() -> i32 {
    1
}

fn default_apk_version_code() -> i64 {
    1
}

fn default_apk_version_name() -> String {
    "0.1.0".to_string()
}

impl Default for ReleaseMetadata {
    fn default() -> Self {
        Self {
            pack_version: default_pack_version(),
            apk_version_code: default_apk_version_code(),
            apk_version_name: default_apk_version_name(),
            release_notes: String::new(),
        }
    }
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct RemoteFileArtifact {
    path: String,
    sha256: String,
    size_bytes: u64,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct RemoteTemplateArtifact {
    id: String,
    display_profile: String,
    path: String,
    sha256: String,
    size_bytes: u64,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct RemoteApkArtifact {
    version_code: i64,
    version_name: String,
    path: String,
    sha256: String,
    size_bytes: u64,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct UpdateManifest {
    pack_version: i32,
    release_notes: String,
    bot_config: Option<RemoteFileArtifact>,
    templates: Vec<RemoteTemplateArtifact>,
    apk: Option<RemoteApkArtifact>,
}

#[derive(Debug, Serialize)]
struct HealthResponse {
    status: &'static str,
}

#[tokio::main]
async fn main() {
    let bind_addr = env::var("FINALS_UPDATE_BIND").unwrap_or_else(|_| "0.0.0.0:8787".to_string());
    let releases_dir = resolve_releases_dir();
    let bearer_token = env::var("FINALS_UPDATE_TOKEN")
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());

    let state = Arc::new(AppState {
        releases_dir: releases_dir.clone(),
        bearer_token: bearer_token.clone(),
    });

    let app = build_router(state);
    let addr: SocketAddr = bind_addr
        .parse()
        .unwrap_or_else(|err| panic!("Invalid FINALS_UPDATE_BIND '{bind_addr}': {err}"));
    let listener = TcpListener::bind(addr)
        .await
        .unwrap_or_else(|err| panic!("Failed to bind {addr}: {err}"));

    println!(
        "FinalsLR update server listening on http://{addr} (releases: {}, auth: {})",
        releases_dir.display(),
        if bearer_token.is_some() {
            "bearer-token"
        } else {
            "open-lan"
        }
    );

    axum::serve(listener, app)
        .with_graceful_shutdown(shutdown_signal())
        .await
        .expect("server error");
}

fn resolve_releases_dir() -> PathBuf {
    if let Ok(explicit) = env::var("FINALS_RELEASES_DIR") {
        return PathBuf::from(explicit);
    }
    let local = PathBuf::from("releases");
    if local.is_dir() {
        return local;
    }
    let nested = PathBuf::from("server").join("releases");
    if nested.is_dir() {
        return nested;
    }
    local
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
}

fn build_router(state: Arc<AppState>) -> Router {
    let protected = Router::new()
        .route("/manifest.json", get(get_manifest))
        .route("/bot-config.json", get(get_bot_config))
        .route(
            "/templates/{display_profile}/{file_name}",
            get(get_template),
        )
        .route("/apk/latest.apk", get(get_latest_apk))
        .route_layer(middleware::from_fn_with_state(
            state.clone(),
            require_bearer_auth,
        ));

    Router::new()
        .route("/health", get(get_health))
        .merge(protected)
        .with_state(state)
}

async fn require_bearer_auth(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    request: Request,
    next: Next,
) -> Response {
    if let Some(expected) = state.bearer_token.as_deref() {
        let provided = headers
            .get(header::AUTHORIZATION)
            .and_then(|v| v.to_str().ok())
            .and_then(|s| s.strip_prefix("Bearer "));
        let authorized = match provided {
            Some(token) => constant_time_eq(token.as_bytes(), expected.as_bytes()),
            None => false,
        };
        if !authorized {
            return (StatusCode::UNAUTHORIZED, "Unauthorized").into_response();
        }
    }
    next.run(request).await
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (&x, &y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

async fn get_health() -> Json<HealthResponse> {
    Json(HealthResponse { status: "ok" })
}

async fn get_manifest(State(state): State<Arc<AppState>>) -> Response {
    let releases_dir = state.releases_dir.clone();
    match tokio::task::spawn_blocking(move || build_manifest(&releases_dir)).await {
        Ok(Ok(manifest)) => Json(manifest).into_response(),
        Ok(Err(err)) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Failed to build manifest: {err}"),
        )
            .into_response(),
        Err(err) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Manifest task failed: {err}"),
        )
            .into_response(),
    }
}

fn build_manifest(releases_dir: &Path) -> io::Result<UpdateManifest> {
    let release_meta_path = releases_dir.join("release.json");
    let meta: ReleaseMetadata = if release_meta_path.is_file() {
        let raw = fs::read_to_string(&release_meta_path)?;
        serde_json::from_str(&raw).map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?
    } else {
        ReleaseMetadata::default()
    };

    let bot_config_path = releases_dir.join("bot-config.json");
    let bot_config = if bot_config_path.is_file() {
        let (sha256, size_bytes) = sha256_file(&bot_config_path)?;
        Some(RemoteFileArtifact {
            path: "/bot-config.json".to_string(),
            sha256,
            size_bytes,
        })
    } else {
        None
    };

    let mut templates = Vec::new();
    let templates_root = releases_dir.join("templates");
    if templates_root.is_dir() {
        for profile_entry in fs::read_dir(&templates_root)? {
            let profile_entry = profile_entry?;
            let profile_path = profile_entry.path();
            if !profile_path.is_dir() {
                continue;
            }
            let Some(display_profile) = profile_entry.file_name().to_str().map(str::to_string)
            else {
                continue;
            };
            if !is_valid_display_profile(&display_profile) {
                continue;
            }
            for file_entry in fs::read_dir(&profile_path)? {
                let file_entry = file_entry?;
                let file_path = file_entry.path();
                if !file_path.is_file() {
                    continue;
                }
                let Some(file_name) = file_entry.file_name().to_str().map(str::to_string) else {
                    continue;
                };
                if !is_valid_template_filename(&file_name) {
                    continue;
                }
                let (sha256, size_bytes) = sha256_file(&file_path)?;
                if size_bytes == 0 || size_bytes > MAX_TEMPLATE_BYTES {
                    continue;
                }
                let id = file_name.trim_end_matches(".png").to_string();
                templates.push(RemoteTemplateArtifact {
                    id: id.clone(),
                    display_profile: display_profile.clone(),
                    path: format!("/templates/{display_profile}/{file_name}"),
                    sha256,
                    size_bytes,
                });
            }
        }
    }
    templates.sort_by(|a, b| {
        a.display_profile
            .cmp(&b.display_profile)
            .then_with(|| a.id.cmp(&b.id))
    });

    let apk = if let Some(apk_path) = resolve_apk_path(releases_dir) {
        let (sha256, size_bytes) = sha256_file(&apk_path)?;
        if size_bytes > 0 {
            Some(RemoteApkArtifact {
                version_code: meta.apk_version_code,
                version_name: meta.apk_version_name,
                path: "/apk/latest.apk".to_string(),
                sha256,
                size_bytes,
            })
        } else {
            None
        }
    } else {
        None
    };

    Ok(UpdateManifest {
        pack_version: meta.pack_version,
        release_notes: meta.release_notes,
        bot_config,
        templates,
        apk,
    })
}

async fn get_bot_config(State(state): State<Arc<AppState>>) -> Response {
    let path = state.releases_dir.join("bot-config.json");
    if !path.is_file() {
        return (StatusCode::NOT_FOUND, "bot-config.json not found").into_response();
    }
    match tokio::fs::read(&path).await {
        Ok(bytes) => (
            StatusCode::OK,
            [(header::CONTENT_TYPE, "application/json; charset=utf-8")],
            bytes,
        )
            .into_response(),
        Err(_) => (StatusCode::INTERNAL_SERVER_ERROR, "Failed to read bot config").into_response(),
    }
}

async fn get_template(
    State(state): State<Arc<AppState>>,
    AxumPath((display_profile, file_name)): AxumPath<(String, String)>,
) -> Response {
    if !is_valid_display_profile(&display_profile) || !is_valid_template_filename(&file_name) {
        return (StatusCode::BAD_REQUEST, "Invalid template path").into_response();
    }
    let path = state
        .releases_dir
        .join("templates")
        .join(&display_profile)
        .join(&file_name);
    if !path.is_file() {
        return (StatusCode::NOT_FOUND, "Template not found").into_response();
    }
    match tokio::fs::read(&path).await {
        Ok(bytes) => {
            if bytes.len() as u64 > MAX_TEMPLATE_BYTES {
                return (StatusCode::PAYLOAD_TOO_LARGE, "Template too large").into_response();
            }
            (StatusCode::OK, [(header::CONTENT_TYPE, "image/png")], bytes).into_response()
        }
        Err(_) => (StatusCode::INTERNAL_SERVER_ERROR, "Failed to read template").into_response(),
    }
}

fn resolve_apk_path(releases_dir: &Path) -> Option<PathBuf> {
    let apk_dir = releases_dir.join("apk");
    let canonical = apk_dir.join("FinalsLR.apk");
    if canonical.is_file() {
        return Some(canonical);
    }
    let legacy = apk_dir.join("latest.apk");
    if legacy.is_file() {
        return Some(legacy);
    }
    None
}

async fn get_latest_apk(State(state): State<Arc<AppState>>) -> Response {
    let Some(path) = resolve_apk_path(&state.releases_dir) else {
        return (StatusCode::NOT_FOUND, "No APK published").into_response();
    };
    let file = match tokio::fs::File::open(&path).await {
        Ok(f) => f,
        Err(err) if err.kind() == io::ErrorKind::NotFound => {
            return (StatusCode::NOT_FOUND, "No APK published").into_response();
        }
        Err(_) => return (StatusCode::INTERNAL_SERVER_ERROR, "Failed to open APK").into_response(),
    };
    let len = match file.metadata().await {
        Ok(meta) if meta.is_file() => meta.len(),
        _ => return (StatusCode::NOT_FOUND, "No APK published").into_response(),
    };

    let stream = ReaderStream::with_capacity(file, STREAM_CHUNK_BYTES);
    let mut response = Response::new(Body::from_stream(stream));
    *response.status_mut() = StatusCode::OK;
    response.headers_mut().insert(
        header::CONTENT_TYPE,
        HeaderValue::from_static("application/vnd.android.package-archive"),
    );
    if let Ok(len_val) = HeaderValue::from_str(&len.to_string()) {
        response.headers_mut().insert(header::CONTENT_LENGTH, len_val);
    }
    response
}

fn sha256_file(path: &Path) -> io::Result<(String, u64)> {
    let mut file = File::open(path)?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; STREAM_CHUNK_BYTES];
    let mut total = 0u64;
    loop {
        let count = file.read(&mut buf)?;
        if count == 0 {
            break;
        }
        hasher.update(&buf[..count]);
        total += count as u64;
    }
    Ok((to_hex(&hasher.finalize()), total))
}

fn to_hex(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for byte in bytes {
        use std::fmt::Write as _;
        let _ = write!(&mut out, "{byte:02x}");
    }
    out
}

fn is_valid_display_profile(value: &str) -> bool {
    if value.contains("..") || value.contains('/') || value.contains('\\') || value.contains('\0') {
        return false;
    }
    let Some((w, h)) = value.split_once('x') else {
        return false;
    };
    (2..=5).contains(&w.len())
        && (2..=5).contains(&h.len())
        && w.bytes().all(|b| b.is_ascii_digit())
        && h.bytes().all(|b| b.is_ascii_digit())
}

fn is_valid_template_id(value: &str) -> bool {
    if value.is_empty()
        || value.len() > 80
        || value.contains("..")
        || value.contains('/')
        || value.contains('\\')
        || value.contains('\0')
    {
        return false;
    }
    let bytes = value.as_bytes();
    bytes[0].is_ascii_alphanumeric()
        && bytes
            .iter()
            .all(|&b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'_' | b'-'))
}

fn is_valid_template_filename(value: &str) -> bool {
    let Some(stem) = value.strip_suffix(".png") else {
        return false;
    };
    is_valid_template_id(stem)
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::http::Method;
    use http_body_util::BodyExt;
    use std::time::{SystemTime, UNIX_EPOCH};
    use tower::ServiceExt;

    fn make_temp_releases(prefix: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = env::temp_dir().join(format!("finalslr-{prefix}-{nanos}"));
        fs::create_dir_all(dir.join("templates").join("2340x1080")).unwrap();
        fs::create_dir_all(dir.join("apk")).unwrap();
        fs::write(
            dir.join("release.json"),
            r#"{"packVersion":7,"apkVersionCode":3,"apkVersionName":"0.3.0","releaseNotes":"Event test"}"#,
        )
        .unwrap();
        fs::write(dir.join("bot-config.json"), r#"{"pollIntervalMs":150}"#).unwrap();
        fs::write(
            dir.join("templates").join("2340x1080").join("sample-btn.png"),
            b"PNG_DUMMY_BYTES",
        )
        .unwrap();
        dir
    }

    #[tokio::test]
    async fn manifest_computes_live_sha256_for_config_templates_and_optional_apk() {
        let dir = make_temp_releases("manifest");
        let app = build_router(Arc::new(AppState {
            releases_dir: dir.clone(),
            bearer_token: None,
        }));

        let resp = app
            .clone()
            .oneshot(Request::get("/manifest.json").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::OK);
        let body = resp.into_body().collect().await.unwrap().to_bytes();
        let manifest: UpdateManifest = serde_json::from_slice(&body).unwrap();

        assert_eq!(manifest.pack_version, 7);
        assert_eq!(manifest.release_notes, "Event test");
        assert!(manifest.apk.is_none());
        let expected_cfg_hash = sha256_file(&dir.join("bot-config.json")).unwrap().0;
        assert_eq!(manifest.bot_config.unwrap().sha256, expected_cfg_hash);
        assert_eq!(manifest.templates.len(), 1);
        assert_eq!(manifest.templates[0].id, "sample-btn");
        assert_eq!(
            manifest.templates[0].sha256,
            sha256_file(&dir.join("templates/2340x1080/sample-btn.png"))
                .unwrap()
                .0
        );

        fs::write(dir.join("apk").join("FinalsLR.apk"), b"FAKE_APK_PAYLOAD").unwrap();
        let resp2 = app
            .oneshot(Request::get("/manifest.json").body(Body::empty()).unwrap())
            .await
            .unwrap();
        let body2 = resp2.into_body().collect().await.unwrap().to_bytes();
        let manifest2: UpdateManifest = serde_json::from_slice(&body2).unwrap();
        let apk = manifest2.apk.expect("apk should be present");
        assert_eq!(apk.version_code, 3);
        assert_eq!(apk.version_name, "0.3.0");
        assert_eq!(apk.size_bytes, 16);

        let _ = fs::remove_dir_all(dir);
    }

    #[tokio::test]
    async fn rejects_path_traversal_and_invalid_template_names() {
        let dir = make_temp_releases("traversal");
        let app = build_router(Arc::new(AppState {
            releases_dir: dir.clone(),
            bearer_token: None,
        }));

        for bad_uri in [
            "/templates/1080x2340/notpng.txt",
            "/templates/abc/sample-btn.png",
            "/templates/2340x1080/..%2F..%2Fsecret.png",
            "/templates/2340x1080/a..b.png",
        ] {
            let resp = app
                .clone()
                .oneshot(
                    Request::builder()
                        .method(Method::GET)
                        .uri(bad_uri)
                        .body(Body::empty())
                        .unwrap(),
                )
                .await
                .unwrap();
            assert_eq!(resp.status(), StatusCode::BAD_REQUEST, "uri={bad_uri}");
        }

        let _ = fs::remove_dir_all(dir);
    }

    #[tokio::test]
    async fn enforces_bearer_token_when_configured_while_keeping_health_open() {
        let dir = make_temp_releases("auth");
        let app = build_router(Arc::new(AppState {
            releases_dir: dir.clone(),
            bearer_token: Some("secret-token-123".to_string()),
        }));

        let health = app
            .clone()
            .oneshot(Request::get("/health").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(health.status(), StatusCode::OK);

        let missing = app
            .clone()
            .oneshot(Request::get("/manifest.json").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(missing.status(), StatusCode::UNAUTHORIZED);

        let wrong = app
            .clone()
            .oneshot(
                Request::get("/manifest.json")
                    .header(header::AUTHORIZATION, "Bearer wrong")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(wrong.status(), StatusCode::UNAUTHORIZED);

        let valid = app
            .oneshot(
                Request::get("/manifest.json")
                    .header(header::AUTHORIZATION, "Bearer secret-token-123")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(valid.status(), StatusCode::OK);

        let _ = fs::remove_dir_all(dir);
    }

    #[tokio::test]
    async fn apk_endpoint_returns_404_when_absent_and_streams_exact_bytes_when_present() {
        let dir = make_temp_releases("apk");
        let app = build_router(Arc::new(AppState {
            releases_dir: dir.clone(),
            bearer_token: None,
        }));

        let absent = app
            .clone()
            .oneshot(Request::get("/apk/latest.apk").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(absent.status(), StatusCode::NOT_FOUND);

        let payload = b"APK_BINARY_STREAM_TEST_12345";
        fs::write(dir.join("apk").join("FinalsLR.apk"), payload).unwrap();
        let present = app
            .oneshot(Request::get("/apk/latest.apk").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(present.status(), StatusCode::OK);
        assert_eq!(
            present.headers().get(header::CONTENT_TYPE).unwrap(),
            "application/vnd.android.package-archive"
        );
        let bytes = present.into_body().collect().await.unwrap().to_bytes();
        assert_eq!(bytes.as_ref(), payload);

        let _ = fs::remove_dir_all(dir);
    }

    #[tokio::test]
    async fn apk_endpoint_and_manifest_fall_back_to_latest_apk_when_canonical_absent() {
        let dir = make_temp_releases("apk-fallback");
        let app = build_router(Arc::new(AppState {
            releases_dir: dir.clone(),
            bearer_token: None,
        }));

        let legacy_payload = b"LEGACY_LATEST_APK_BYTES";
        fs::write(dir.join("apk").join("latest.apk"), legacy_payload).unwrap();

        let manifest_resp = app
            .clone()
            .oneshot(Request::get("/manifest.json").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(manifest_resp.status(), StatusCode::OK);
        let manifest_body = manifest_resp.into_body().collect().await.unwrap().to_bytes();
        let manifest: UpdateManifest = serde_json::from_slice(&manifest_body).unwrap();
        let apk = manifest.apk.expect("legacy latest.apk should appear in manifest");
        assert_eq!(apk.size_bytes, legacy_payload.len() as u64);

        let apk_resp = app
            .clone()
            .oneshot(Request::get("/apk/latest.apk").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(apk_resp.status(), StatusCode::OK);
        let apk_bytes = apk_resp.into_body().collect().await.unwrap().to_bytes();
        assert_eq!(apk_bytes.as_ref(), legacy_payload);

        // Canonical FinalsLR.apk takes precedence when present.
        let canonical_payload = b"CANONICAL_FINALSLR_APK";
        fs::write(dir.join("apk").join("FinalsLR.apk"), canonical_payload).unwrap();
        let canonical_resp = app
            .oneshot(Request::get("/apk/latest.apk").body(Body::empty()).unwrap())
            .await
            .unwrap();
        let canonical_bytes = canonical_resp.into_body().collect().await.unwrap().to_bytes();
        assert_eq!(canonical_bytes.as_ref(), canonical_payload);

        let _ = fs::remove_dir_all(dir);
    }
}
