use crate::{player, BridgeError, CORE, PLAYER, RUNTIME};
use iey_audio::{AudioError, AudioRequest};
use iey_core::{playback::QualityDecision, Quality};
use serde::Deserialize;
use serde_json::{json, Value};
use std::sync::{LazyLock, Mutex, MutexGuard};

const AUDIO: &str = "音频操作失败，请重新播放";

#[derive(Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Action {
    Load {
        id: u64,
        quality: Quality,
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
}

#[derive(Default)]
struct Selection {
    ticket: u64,
    current: AudioRequest,
}

fn selection() -> MutexGuard<'static, Selection> {
    static SELECTION: LazyLock<Mutex<Selection>> = LazyLock::new(Default::default);
    SELECTION.lock().unwrap_or_else(|e| e.into_inner())
}

impl Selection {
    fn request(&self, ticket: u64) -> Result<AudioRequest, BridgeError> {
        if ticket != self.ticket || ticket == 0 || self.current.is_cancelled() {
            return Err(BridgeError::audio(&AudioError::Cancelled, "已切换歌曲"));
        }
        Ok(self.current.clone())
    }
    fn cancel(&self) {
        if let Some(output) = PLAYER.get() {
            let _ = output.pause();
        }
        self.current.cancel();
    }
    fn begin(&mut self) -> u64 {
        self.cancel();
        self.ticket = self.ticket.wrapping_add(1).max(1);
        self.current = AudioRequest::default();
        self.ticket
    }
}

// These notifications must cut ahead of an isolate waiting for network I/O.
// Neither path opens an audio device or waits on a worker command.
#[no_mangle]
pub extern "C" fn iey_select_track() -> u64 {
    std::panic::catch_unwind(|| selection().begin()).unwrap_or(0)
}

#[no_mangle]
pub extern "C" fn iey_cancel_track(ticket: u64) {
    let _ = std::panic::catch_unwind(|| {
        let state = selection();
        if state.ticket == ticket {
            state.cancel();
        }
    });
}

pub fn execute(ticket: u64, action: Action) -> Result<Value, BridgeError> {
    let request = selection().request(ticket)?;
    match action {
        Action::Load {
            id,
            quality,
            previous,
            trial,
        } => return load(ticket, request, id, quality, previous, trial),
        Action::File { path } => player()?
            .load_file_with_request(&path, request)
            .map_err(|e| BridgeError::audio(&e, "无法读取这个音频文件"))?,
        Action::Seek { ms } => player()?
            .seek_with_request(ms, request)
            .map_err(|e| BridgeError::audio(&e, "无法跳转到这个位置"))?,
        Action::Play | Action::Pause => {
            let output = player()?;
            // A superseded play command must never unpause an old selection.
            let state = selection();
            state.request(ticket)?;
            if matches!(action, Action::Play) {
                output.play()
            } else {
                output.pause()
            }
            .map_err(|e| BridgeError::audio(&e, AUDIO))?;
        }
    }
    Ok(Value::Null)
}

fn load(
    ticket: u64,
    request: AudioRequest,
    id: u64,
    requested: Quality,
    previous: Option<Quality>,
    trial: Option<bool>,
) -> Result<Value, BridgeError> {
    const NETWORK: &str = "无法获取音乐，请检查网络后重试";
    const UNAVAILABLE: &str = "当前歌曲暂不可播放，请换一首";
    let stream = RUNTIME
        .block_on(async {
            tokio::select! {
                biased;
                () = request.cancelled() => Err(AudioError::Cancelled),
                result = CORE.playback_stream(id, requested) => Ok(result),
            }
        })
        .map_err(|e| BridgeError::audio(&e, "已切换歌曲"))?;
    let source = match stream {
        Ok(s) => s,
        Err(_) if trial.is_some() => return Ok(json!({"kept":"network"})),
        Err(e) => return Err(BridgeError::core(&e, NETWORK)),
    };
    match source.quality_decision(trial, previous, requested) {
        QualityDecision::Switch => (),
        QualityDecision::KeepFull => return Ok(json!({"kept":"full"})),
        _ if trial.is_some() => return Ok(json!({"kept":"quality"})),
        _ => return Err(UNAVAILABLE.into()),
    }
    // Only interrupt the old stream after the replacement was accepted.
    // An unavailable quality must keep the existing track running.
    let request = if trial.is_some() {
        let mut state = selection();
        state.request(ticket)?;
        std::mem::take(&mut state.current).cancel();
        state.current.clone()
    } else {
        request
    };
    let output = player()?;
    output
        .load_stream(source.url.as_deref().ok_or(UNAVAILABLE)?, request)
        .map_err(|e| BridgeError::audio(&e, AUDIO))?;
    let mut origin = 0;
    if let Some(t) = &source.trial_range {
        let duration = output.snapshot().duration_ms;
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

#[test]
fn only_the_current_selection_can_publish_or_cancel_playback() {
    let first = iey_select_track();
    let earlier = selection().request(first).unwrap();
    let second = iey_select_track();
    let active = selection().request(second).unwrap();
    assert!(earlier.is_cancelled());
    iey_cancel_track(first);
    assert!(!active.is_cancelled());
    let error = execute(first, Action::Play).unwrap_err();
    assert_eq!(json!(error)["kind"], "cancelled");
    iey_cancel_track(second);
    assert!(active.is_cancelled());
    assert!(selection().request(second).is_err());
}
