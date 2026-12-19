//! macOS Flutter client. One session and one lazily opened audio device
//! per process. Isolates never own native handles or exchange stream URLs.
#![cfg(unix)]
mod account;
mod library;
mod pair;
type JsonResult = Result<Value, &'static str>;

use iey_audio::{DesktopAudioEngine, PlaybackState};
use iey_core::{Availability, IeyCore, Quality, TrackSummary};
use serde::Deserialize;
use serde_json::{json, Value};
use std::ffi::{c_char, CStr, CString};
use std::sync::{LazyLock, OnceLock};
use tokio::runtime::{Builder, Runtime};

static CORE: LazyLock<IeyCore> = LazyLock::new(IeyCore::new);
static RUNTIME: LazyLock<Runtime> = LazyLock::new(|| {
    Builder::new_multi_thread()
        .worker_threads(2)
        .enable_all()
        .build()
        .unwrap()
});
static PLAYER: OnceLock<DesktopAudioEngine> = OnceLock::new();

#[derive(Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
enum Request {
    Account { action: account::Account },
    Library { action: library::Library },
    Pair { owner: u64, action: pair::Pair },
    Eq { bands: Vec<i8>, balance: i8 },
    Shuffle { size: i32, current: i32 },
    Charts,
    Songs,
    Search { query: String },
    Playlist { id: u64 },
    Load { id: u64, quality: Option<Quality> },
    File { path: String },
    Play,
    Pause,
    Seek { ms: u64 },
    Volume { level: f32 },
    Snapshot,
}

fn tracks(rows: Vec<TrackSummary>) -> Value {
    Value::Array(
        rows.into_iter()
            .map(|t| {
                json!({
                    "id": t.id, "title": t.name, "artist": t.artists.join(" / "),
                    "album": t.album,"albumId":t.album_id, "artistId":t.artist_refs.first().map(|a|a.id), "cover": t.cover_url, "duration": t.duration_ms
                })
            })
            .collect(),
    )
}

fn player() -> Result<&'static DesktopAudioEngine, &'static str> {
    if let Some(engine) = PLAYER.get() {
        return Ok(engine);
    }
    let engine = DesktopAudioEngine::new().map_err(|_| "无法打开音频设备")?;
    let _ = PLAYER.set(engine);
    Ok(PLAYER.get().unwrap())
}

fn dispatch(request: Request) -> Result<Value, &'static str> {
    use Request::*;
    const NETWORK: &str = "无法获取音乐，请检查网络后重试";
    const UNAVAILABLE: &str = "当前歌曲暂不可播放，请换一首";
    const AUDIO: &str = "音频操作失败，请重新播放";
    match request {
        Account { action } => account::execute(action),
        Library { action } => RUNTIME.block_on(library::execute(action)),
        Pair { owner, action } => RUNTIME.block_on(pair::execute(owner, action)),
        Eq { bands, balance } => player()?
            .set_equalizer(bands, balance)
            .map(|_| Value::Null)
            .map_err(|_| AUDIO),
        Shuffle { size, current } => Ok(json!(iey_core::queue::shuffled_slots(size, current))),
        Charts => {
            let rows = RUNTIME.block_on(CORE.toplists()).map_err(|_| NETWORK)?;
            Ok(Value::Array(
                rows.into_iter()
                    .take(12)
                    .map(|p| json!({"id":p.id, "title":p.name, "cover":p.cover_url}))
                    .collect(),
            ))
        }
        Songs => Ok(tracks(
            RUNTIME
                .block_on(CORE.personalized_new_songs(30))
                .map_err(|_| NETWORK)?,
        )),
        Search { query } => Ok(tracks(
            RUNTIME
                .block_on(CORE.search_tracks(&query, 0, 50))
                .map_err(|_| NETWORK)?,
        )),
        Playlist { id } => Ok(tracks(
            RUNTIME
                .block_on(CORE.playlist_detail(id, 0, 100))
                .map_err(|_| NETWORK)?
                .tracks,
        )),
        Load { id, quality } => {
            let source = RUNTIME
                .block_on(CORE.playback_stream(id, quality.unwrap_or(Quality::Standard)))
                .map_err(|_| NETWORK)?;
            match source.availability {
                Availability::Playable => (),
                Availability::TrialOnly => return Err("这首歌仅支持试听，请换一首"),
                _ => return Err(UNAVAILABLE),
            }
            player()?
                .load_url(source.url.as_deref().ok_or(UNAVAILABLE)?)
                .map_err(|_| AUDIO)?;
            Ok(Value::Null)
        }
        File { path } => player()?
            .load_file(&path)
            .map(|_| Value::Null)
            .map_err(|_| "无法读取这个音频文件"),
        Play => player()?.play().map(|_| Value::Null).map_err(|_| AUDIO),
        Pause => player()?.pause().map(|_| Value::Null).map_err(|_| AUDIO),
        Seek { ms } => player()?
            .seek_ms(ms)
            .map(|_| Value::Null)
            .map_err(|_| "无法跳转到这个位置"),
        Volume { level } => player()?
            .set_volume(level)
            .map(|_| Value::Null)
            .map_err(|_| AUDIO),
        Snapshot => {
            let Some(player) = PLAYER.get() else {
                return Ok(Value::Null);
            };
            let s = player.snapshot();
            Ok(json!({
                "position": s.position_ms, "duration": s.duration_ms,
                "playing": s.state == PlaybackState::Playing,
                "ended": s.state == PlaybackState::Ended,
                "failed": matches!(s.state, PlaybackState::Failed { .. }),
            }))
        }
    }
}

/// # Safety
/// Input must point to a live NUL-terminated UTF-8 request for the duration of the call.
#[no_mangle]
pub unsafe extern "C" fn iey_call(input: *const c_char) -> *mut c_char {
    let result = std::panic::catch_unwind(|| {
        let request =
            serde_json::from_slice(CStr::from_ptr(input).to_bytes()).map_err(|_| "请求格式错误")?;
        dispatch(request)
    })
    .unwrap_or(Err("音乐服务异常"));
    let reply = match result {
        Ok(data) => json!({"data":data}),
        Err(message) => json!({"error":message}),
    };
    CString::new(reply.to_string()).unwrap().into_raw()
}

/// # Safety
/// Pass exactly one unfreed pointer returned by iey_call.
#[no_mangle]
pub unsafe extern "C" fn iey_free(reply: *mut c_char) {
    drop(CString::from_raw(reply));
}

#[no_mangle]
pub extern "C" fn iey_skip_slot(size: i32, current: i32, delta: i32) -> i32 {
    iey_core::queue::skip_slot(size, current, delta, false, false)
}
