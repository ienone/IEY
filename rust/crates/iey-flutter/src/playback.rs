use crate::{player, BridgeError, CORE};
use iey_core::{playback::QualityDecision, Quality};
use serde_json::{json, Value};

pub async fn load(
    id: u64,
    requested: Quality,
    previous: Option<Quality>,
    trial: Option<bool>,
) -> Result<Value, BridgeError> {
    const NETWORK: &str = "无法获取音乐，请检查网络后重试";
    const UNAVAILABLE: &str = "当前歌曲暂不可播放，请换一首";
    const AUDIO: &str = "音频操作失败，请重新播放";
    let source = match CORE.playback_stream(id, requested).await {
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
