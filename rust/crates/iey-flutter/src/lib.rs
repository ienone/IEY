//! Desktop Flutter client. One session and one lazily opened audio device
//! per process. Dart sends commands and receives replies on native ports.
mod account;
mod bridge;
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
use iey_core::IeyCore;
use once_cell::sync::OnceCell;
use serde::Deserialize;
use serde_json::{json, Value};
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
    Playback {
        selection: u64,
        action: playback::Action,
    },
}

// Only in-memory operations may run synchronously on the Flutter thread.
#[derive(Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
enum SyncRequest {
    History {
        action: history::Action,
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

fn dispatch_sync(request: SyncRequest) -> Result<Value, BridgeError> {
    use SyncRequest::*;
    let result: JsonResult = match request {
        History { action } => Ok(history::execute(action)),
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
    };
    result.map_err(BridgeError::from)
}

fn desktop_info() -> Result<Value, BridgeError> {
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

async fn blocking(
    job: impl FnOnce() -> Result<Value, BridgeError> + Send + 'static,
) -> Result<Value, BridgeError> {
    tokio::task::spawn_blocking(job)
        .await
        .map_err(|_| BridgeError::from("音乐服务异常"))?
}

async fn dispatch(request: Request) -> Result<Value, BridgeError> {
    use Request::*;
    match request {
        DesktopInfo => blocking(desktop_info).await,
        Checkpoint {
            directory,
            owner,
            action,
        } => blocking(move || checkpoint::execute(directory, &owner, action)).await,
        LocalLyrics { path } => blocking(move || local_lyrics::read(&path)).await,
        DeviceLibrary { directory, action } => {
            blocking(move || device::execute(&directory, action)).await
        }
        Account { action } => blocking(move || account::execute(action)).await,
        Playback { selection, action } => {
            blocking(move || playback::execute(selection, action)).await
        }
        Multi { owner, action } => multi::execute(owner, action).await,
        Library { action } => library::execute(action).await,
        Pair { owner, action } => pair::execute(owner, action).await,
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
        let error = RUNTIME.block_on(dispatch(request)).unwrap_err();
        let data = serde_json::to_value(error).unwrap();
        assert_eq!(data["kind"], "login");
        assert_eq!(data["message"], "请先登录");
    }
}
