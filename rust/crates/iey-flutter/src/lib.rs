//! Desktop Flutter client. One session and one lazily opened audio device
//! per process. Isolates never own native handles or exchange stream URLs.
mod account;
mod checkpoint;
mod device;
mod error;
mod history;
mod library;
mod local_lyrics;
mod multi;
mod pair;
mod playback;
mod receipts;
mod room_state;
mod session_store;
mod storage;
mod telemetry;
mod timeline;
type JsonResult = Result<Value, &'static str>;

use error::BridgeError;
use iey_audio::DesktopAudioEngine;
use iey_core::{IeyCore, TrackSummary};
use once_cell::sync::OnceCell;
use serde::Deserialize;
use serde_json::{json, Value};
use std::ffi::{c_char, CStr, CString};
use std::sync::LazyLock;
use tokio::runtime::{Builder, Runtime};

static CORE: LazyLock<IeyCore> = LazyLock::new(IeyCore::new);
static RUNTIME: LazyLock<Runtime> = LazyLock::new(|| {
    Builder::new_multi_thread()
        .worker_threads(2)
        .enable_all()
        .build()
        .unwrap()
});
static PLAYER: OnceCell<DesktopAudioEngine> = OnceCell::new();

#[derive(Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
enum Request {
    DesktopInfo,
    History {
        action: history::Action,
    },
    LocalLyrics {
        path: std::path::PathBuf,
    },
    Checkpoint {
        directory: std::path::PathBuf,
        owner: String,
        action: checkpoint::Action,
    },
    DeviceLibrary {
        directory: std::path::PathBuf,
        action: device::Action,
    },
    Multi {
        owner: u64,
        action: multi::Multi,
    },
    Account {
        action: account::Account,
    },
    Library {
        action: library::Library,
    },
    Pair {
        owner: u64,
        action: pair::Pair,
    },
    RoomState {
        session: u64,
        action: room_state::Action,
    },
    Invitation {
        raw: String,
    },
    Receipts {
        snapshot: receipts::Snapshot,
    },
    Timeline {
        session: i64,
        action: timeline::Action,
    },
    Page {
        key: Option<u64>,
        ids: Option<Vec<u64>>,
    },
    Charts,
    Songs,
    Search {
        query: String,
    },
    Playlist {
        id: u64,
    },
    Playback {
        selection: u64,
        action: playback::Action,
    },
}

fn track(t: TrackSummary) -> Value {
    json!({
        "id": t.id, "title": t.name, "artist": t.artists.join(" / "),
        "album": t.album,"albumId":t.album_id, "artistId":t.artist_refs.first().map(|a|a.id),
        "artistRefs": t.artist_refs.iter().map(|a| json!({"id":a.id,"name":a.name})).collect::<Vec<_>>(),
        "cover": t.cover_url, "duration": t.duration_ms
    })
}

fn tracks(rows: Vec<TrackSummary>) -> Value {
    Value::Array(rows.into_iter().map(track).collect())
}

fn player() -> Result<&'static DesktopAudioEngine, BridgeError> {
    PLAYER.get_or_try_init(|| {
        DesktopAudioEngine::new().map_err(|e| BridgeError::audio(&e, "无法打开音频设备"))
    })
}

// CatalogPage requests send only the new IDs, never the preceding result set.
fn page_accept(key: Option<u64>, ids: Option<Vec<u64>>) -> JsonResult {
    use std::collections::HashMap;
    use std::sync::{
        atomic::{AtomicU64, Ordering},
        Mutex,
    };
    static NEXT: AtomicU64 = AtomicU64::new(1);
    static PAGES: LazyLock<Mutex<HashMap<u64, iey_core::PageIndex>>> =
        LazyLock::new(Default::default);
    let mut pages = PAGES.lock().map_err(|_| "分页状态不可用")?;
    let key = key.unwrap_or_else(|| NEXT.fetch_add(1, Ordering::Relaxed));
    if let Some(ids) = ids {
        let indices = pages.entry(key).or_default().accept(ids);
        Ok(json!({"key":key,"indices":indices}))
    } else {
        pages.remove(&key);
        Ok(Value::Null)
    }
}

fn dispatch(request: Request) -> Result<Value, BridgeError> {
    use Request::*;
    const NETWORK: &str = "无法获取音乐，请检查网络后重试";
    let result: JsonResult = match request {
        Checkpoint {
            directory,
            owner,
            action,
        } => return checkpoint::execute(directory, &owner, action),
        LocalLyrics { path } => return local_lyrics::read(&path),
        DeviceLibrary { directory, action } => return device::execute(&directory, action),
        History { action } => Ok(history::execute(action)),
        DesktopInfo => {
            let dir = storage::directory()?;
            storage::prepare(&dir).map_err(|e| BridgeError::io(&e, "无法创建应用数据目录"))?;
            let version = include_str!("../../../../version.properties")
                .lines()
                .find_map(|line| line.strip_prefix("ieyDevelopmentVersion="));
            Ok(json!({
                "directory": dir,
                "artwork": storage::artwork_directory(),
                "version": version,
            }))
        }
        Multi { owner, action } => return RUNTIME.block_on(multi::execute(owner, action)),
        Account { action } => return account::execute(action),
        Library { action } => return RUNTIME.block_on(library::execute(action)),
        Pair { owner, action } => return RUNTIME.block_on(pair::execute(owner, action)),
        RoomState { session, action } => room_state::execute(session, action),
        Invitation { raw } => Ok(iey_core::room::Invitation::parse(&raw)
            .map(|v| {
                json!({
                    "link": v.link(), "multi": v.multi,
                    "inviter": v.inviter, "room": v.room
                })
            })
            .unwrap_or(Value::Null)),
        Receipts { snapshot } => Ok(receipts::apply(snapshot)),
        Timeline { session, action } => timeline::execute(session, action),
        Page { key, ids } => page_accept(key, ids),
        Charts => {
            let rows = RUNTIME
                .block_on(CORE.toplists())
                .map_err(|e| BridgeError::core(&e, NETWORK))?;
            Ok(Value::Array(
                [19723756, 3779629, 3778678, 2884035]
                    .into_iter()
                    .filter_map(|id| rows.iter().find(|p| p.id == id))
                    .map(|p| json!({"id":p.id, "title":p.name, "cover":p.cover_url}))
                    .collect(),
            ))
        }
        Songs => Ok(tracks(
            RUNTIME
                .block_on(CORE.personalized_new_songs(18))
                .map_err(|e| BridgeError::core(&e, NETWORK))?,
        )),
        Search { query } => Ok(tracks(
            RUNTIME
                .block_on(CORE.search_tracks(&query, 0, 50))
                .map_err(|e| BridgeError::core(&e, NETWORK))?,
        )),
        Playlist { id } => Ok(tracks(
            RUNTIME
                .block_on(CORE.playlist_detail(id, 0, 100))
                .map_err(|e| BridgeError::core(&e, NETWORK))?
                .tracks,
        )),
        Playback { selection, action } => return playback::execute(selection, action),
    };
    result.map_err(BridgeError::from)
}

/// # Safety
/// Non-null inputs must be readable through the terminating NUL byte.
#[no_mangle]
pub unsafe extern "C" fn iey_call(input: *const c_char) -> *mut c_char {
    std::panic::catch_unwind(|| {
        let result = if input.is_null() {
            Err("请求格式错误".into())
        } else {
            serde_json::from_slice(CStr::from_ptr(input).to_bytes())
                .map_err(|_| "请求格式错误".into())
                .and_then(dispatch)
        };
        let reply = match result {
            Ok(data) => json!({"data":data}),
            Err(error) => json!({"error":error}),
        };
        CString::new(reply.to_string()).map_or(std::ptr::null_mut(), CString::into_raw)
    })
    .unwrap_or(std::ptr::null_mut())
}

/// # Safety
/// Pass null or exactly one unfreed pointer returned by iey_call.
#[no_mangle]
pub unsafe extern "C" fn iey_free(reply: *mut c_char) {
    if !reply.is_null() {
        drop(CString::from_raw(reply));
    }
}

#[test]
fn guest_actions_report_a_login_error_without_issuing_mutations() {
    for payload in [
        json!({"op":"library", "action":{"section":"heart", "owner":7, "id":3, "liked":true}}),
        json!({"op":"library", "action":{"section":"trash", "owner":7, "id":3, "seconds":4}}),
        json!({"op":"library", "action":{"section":"save", "owner":7, "kind":"playlist", "id":3, "saved":true}}),
        json!({"op":"pair", "owner":7, "action":{"method":"status"}}),
    ] {
        let request = serde_json::from_value(payload).unwrap();
        let error = dispatch(request).unwrap_err();
        let data = serde_json::to_value(error).unwrap();
        assert_eq!(data["kind"], "login");
        assert_eq!(data["message"], "请先登录");
    }
}

#[test]
fn invalid_requests_have_an_owned_error_reply() {
    unsafe {
        iey_free(std::ptr::null_mut());
        for input in [std::ptr::null(), c"{".as_ptr()] {
            let reply = iey_call(input);
            assert!(!reply.is_null());
            let data: Value = serde_json::from_slice(CStr::from_ptr(reply).to_bytes()).unwrap();
            iey_free(reply);
            assert!(data["error"]["message"].is_string());
        }
    }
}
