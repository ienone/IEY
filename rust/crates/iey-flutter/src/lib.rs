//! macOS Flutter client. One session and one lazily opened audio device
//! per process. Isolates never own native handles or exchange stream URLs.
#![cfg(unix)]
mod account;
mod library;
mod multi;
mod pair;
mod receipts;
mod room_state;
mod timeline;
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
    Eq {
        bands: Vec<i8>,
        balance: i8,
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
    Load {
        id: u64,
        quality: Option<Quality>,
        previous: Option<Quality>,
        trial: Option<bool>,
    },
    File {
        path: String,
    },
    Play,
    Pause,
    Seek {
        ms: u64,
    },
    Volume {
        level: f32,
    },
    Snapshot,
    Spectrum,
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

fn player() -> Result<&'static DesktopAudioEngine, &'static str> {
    if let Some(engine) = PLAYER.get() {
        return Ok(engine);
    }
    let engine = DesktopAudioEngine::new().map_err(|_| "无法打开音频设备")?;
    let _ = PLAYER.set(engine);
    Ok(PLAYER.get().unwrap())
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

fn dispatch(request: Request) -> Result<Value, String> {
    use Request::*;
    const NETWORK: &str = "无法获取音乐，请检查网络后重试";
    const UNAVAILABLE: &str = "当前歌曲暂不可播放，请换一首";
    const AUDIO: &str = "音频操作失败，请重新播放";
    let result: JsonResult = match request {
        Multi { owner, action } => return RUNTIME.block_on(multi::execute(owner, action)),
        Account { action } => account::execute(action),
        Library { action } => RUNTIME.block_on(library::execute(action)),
        Pair { owner, action } => RUNTIME.block_on(pair::execute(owner, action)),
        RoomState{session,action}=>room_state::execute(session,action),
        Invitation { raw } => Ok(iey_core::room::Invitation::parse(&raw)
            .map(|v| serde_json::json!({"link":v.link(),"multi":v.multi,"inviter": v.inviter,"room":v.room}))
            .unwrap_or(Value::Null)),
        Receipts { snapshot } => Ok(receipts::apply(snapshot)),
        Eq { bands, balance } => player()?
            .set_equalizer(bands, balance)
            .map(|_| Value::Null)
            .map_err(|_| AUDIO),
        Timeline { session, action } => timeline::execute(session, action),
        Page { key, ids } => page_accept(key, ids),
        Charts => {
            let rows = RUNTIME.block_on(CORE.toplists()).map_err(|_| NETWORK)?;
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
        Load {
            id,
            quality,
            previous,
            trial,
        } => {
            let source = match RUNTIME
                .block_on(CORE.playback_stream(id, quality.unwrap_or(Quality::Standard)))
            {
                Ok(s) => s,
                Err(_) if trial.is_some() => {
                    return Ok(json!({"kept":"切换音质失败，继续使用当前音质"}))
                }
                Err(_) => return Err(NETWORK.into()),
            };
            if let Some(was_trial) = trial {
                use iey_core::playback::{change_quality, QualityDecision};
                let old = if was_trial {
                    Availability::TrialOnly
                } else {
                    Availability::Playable
                };
                match change_quality(
                    Some(old),
                    previous,
                    source.availability,
                    source.actual_quality,
                    quality.unwrap_or(Quality::Standard),
                    source.url.is_some(),
                ) {
                    QualityDecision::Switch => (),
                    QualityDecision::KeepFull => {
                        return Ok(json!({"kept":"该音质仅支持试听，已保留完整版"}))
                    }
                    _ => return Ok(json!({"kept":"本曲暂不支持该音质，继续使用当前音质"})),
                }
            }
            match source.availability {
                Availability::Playable | Availability::TrialOnly => (),
                _ => return Err(UNAVAILABLE.into()),
            }
            player()?
                .load_url(source.url.as_deref().ok_or(UNAVAILABLE)?)
                .map_err(|_| AUDIO)?;
            let mut origin = 0;
            if let Some(t) = &source.trial_range {
                let duration = player()?.snapshot().duration_ms;
                if iey_core::playback::excerpt(
                    t.start_ms as i64,
                    t.end_ms as i64,
                    duration.map(|n| n as i64),
                ) {
                    origin = t.start_ms;
                }
            }
            Ok(
                json!({"quality":source.actual_quality, "codec":source.format.codec,
                "hz":source.format.sample_rate_hz, "bps":source.format.bitrate_bps,
                "bytes":source.format.size_bytes, "origin":origin,
                "start":source.trial_range.as_ref().map(|t|t.start_ms),
                "end":source.trial_range.as_ref().map(|t|t.end_ms)}),
            )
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
        Spectrum => Ok(json!(PLAYER
            .get()
            .map(|p| p.waveform())
            .unwrap_or_default())),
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
    };
    result.map_err(str::to_owned)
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
    .unwrap_or_else(|_| Err("音乐服务异常".into()));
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
