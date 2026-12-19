use super::*;
use std::time::{Instant, SystemTime, UNIX_EPOCH};
use url::Url;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, serde::Serialize)]
#[serde(rename_all = "lowercase")]
pub enum Quality {
    Standard,
    Higher,
    Exhigh,
    Lossless,
    Hires,
    Jyeffect,
    Sky,
    Vivid,
    Jymaster,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Availability {
    Playable,
    TrialOnly,
    Unavailable,
    Expired,
}
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TrialRange {
    pub start_ms: u64,
    pub end_ms: u64,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct StreamResolution {
    pub song_id: u64,
    pub url: Option<String>,
    pub actual_quality: Option<Quality>,
    pub expires_at_epoch_ms: Option<u64>,
    pub trial_range: Option<TrialRange>,
    pub availability: Availability,
    pub format: StreamFormat,
}

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct StreamFormat {
    pub codec: Option<String>,
    pub sample_rate_hz: Option<u32>,
    pub bitrate_bps: Option<u32>,
    pub size_bytes: Option<u64>,
}

impl StreamFormat {
    fn from_row(row: &Value) -> Self {
        let positive = |key: &str| row[key].as_u64().filter(|n| *n > 0);
        // FLAC identifies both the container and the codec. Some responses
        // retain an MP3 encodeType even for the lossless file.
        let fields = if row["type"]
            .as_str()
            .is_some_and(|v| v.eq_ignore_ascii_case("flac"))
        {
            ["type", "encodeType"]
        } else {
            ["encodeType", "type"]
        };
        let codec = fields.into_iter().find_map(|key| {
            row[key]
                .as_str()
                .map(str::trim)
                .filter(|name| !name.is_empty())
        });
        Self {
            codec: codec.map(str::to_ascii_uppercase),
            sample_rate_hz: positive("sr").and_then(|n| n.try_into().ok()),
            bitrate_bps: positive("br").and_then(|n| n.try_into().ok()),
            size_bytes: positive("size"),
        }
    }
}

#[derive(Deserialize)]
struct Trial {
    start: f64,
    end: f64,
}
fn seconds_ms(s: f64) -> Result<u64> {
    let ms = (s * 1000.0).round();
    if !(0.0..u64::MAX as f64).contains(&ms) {
        return Err(invalid("invalid trial time"));
    }
    Ok(ms as u64)
}

fn resolve(body: Value, id: u64, now: u64, elapsed: u64) -> Result<StreamResolution> {
    #[derive(Deserialize)]
    struct Envelope {
        data: [Value; 1],
    }
    let [row] = decode::<Envelope>(body)?.data;
    if row["id"].as_u64() != Some(id) {
        return Err(invalid("stream song ID mismatch"));
    }
    let mut result = StreamResolution {
        song_id: id,
        url: None,
        actual_quality: None,
        expires_at_epoch_ms: None,
        trial_range: None,
        availability: Availability::Unavailable,
        format: StreamFormat::default(),
    };
    if code(&row)? != 200 {
        return Ok(result);
    }
    match row.get("url") {
        Some(Value::Null) => return Ok(result),
        Some(Value::String(s)) if s.is_empty() => return Ok(result),
        Some(Value::String(s))
            if Url::parse(s)
                .is_ok_and(|u| matches!(u.scheme(), "http" | "https") && u.host().is_some()) =>
        {
            result.url = Some(s.clone())
        }
        _ => return Err(invalid("invalid stream URL")),
    }
    result.actual_quality = Some(decode(row["level"].clone())?);
    result.format = StreamFormat::from_row(&row);
    let ttl = row["expi"]
        .as_u64()
        .and_then(|s| s.checked_mul(1000))
        .ok_or_else(|| invalid("invalid stream TTL"))?;
    let expiry = if ttl >= elapsed {
        now.checked_add(ttl - elapsed).ok_or(IeyError::Clock)?
    } else {
        now.saturating_sub(elapsed - ttl)
    };
    result.expires_at_epoch_ms = Some(expiry);
    if let Some(trial) = decode::<Option<Trial>>(row["freeTrialInfo"].clone())? {
        let start_ms = seconds_ms(trial.start)?;
        let end_ms = seconds_ms(trial.end)?;
        if end_ms <= start_ms {
            return Err(invalid("invalid trial range"));
        }
        result.trial_range = Some(TrialRange { start_ms, end_ms });
    }
    result.availability = if ttl <= elapsed {
        result.url = None;
        Availability::Expired
    } else if result.trial_range.is_some() {
        Availability::TrialOnly
    } else {
        Availability::Playable
    };
    Ok(result)
}

// Catalog renditions describe the recording, not the listener's entitlement.
fn renditions(data: &Value, id: u64) -> Result<Vec<Quality>> {
    if data["songId"].as_u64() != Some(id) {
        return Err(invalid("quality song ID mismatch"));
    }
    let levels = [
        ("l", Quality::Standard),
        ("m", Quality::Higher),
        ("h", Quality::Exhigh),
        ("sq", Quality::Lossless),
        ("hr", Quality::Hires),
        ("je", Quality::Jyeffect),
        ("sk", Quality::Sky),
        ("vi", Quality::Vivid),
        ("jm", Quality::Jymaster),
    ];
    Ok(levels
        .into_iter()
        .filter_map(|(key, quality)| {
            let alternate = matches!(key, "sk" | "vi")
                && data[format!("{key}s")]
                    .as_array()
                    .is_some_and(|v| v.iter().any(Value::is_object));
            (data[key].is_object() || alternate).then_some(quality)
        })
        .collect())
}

impl IeyCore {
    pub async fn song_qualities(&self, id: u64) -> Result<Vec<Quality>> {
        let (epoch, q) = self.snapshot()?;
        let q = q.param("id", &id.to_string());
        let body = self.response(epoch, self.client.song_music_detail(&q).await)?;
        renditions(&body["data"], id)
    }

    pub async fn resolve_stream(&self, id: u64, quality: Quality) -> Result<StreamResolution> {
        let (epoch, q) = self.snapshot()?;
        let level = serde_json::to_value(quality).map_err(|e| invalid(e.to_string()))?;
        let q = q
            .param("id", &id.to_string())
            .param("level", level.as_str().ok_or_else(|| invalid("quality"))?);
        let start = Instant::now();
        let body = self.response(epoch, self.client.song_url_v1(&q).await)?;
        let now = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map_err(|_| IeyError::Clock)?
            .as_millis();
        resolve(
            body,
            id,
            now.try_into().map_err(|_| IeyError::Clock)?,
            start
                .elapsed()
                .as_millis()
                .try_into()
                .map_err(|_| IeyError::Clock)?,
        )
    }
}

impl Session {
    fn take_prepared(&mut self, id: u64, quality: Quality, now: u64) -> Option<StreamResolution> {
        if self.prepared.as_ref()?.1.song_id != id {
            return None;
        }
        let (requested, stream) = self.prepared.take()?;
        (requested == quality && stream.expires_at_epoch_ms? > now.saturating_add(30_000))
            .then_some(stream)
    }
}

impl IeyCore {
    pub async fn prepare_stream(&self, id: u64, quality: Quality) -> Result<()> {
        let epoch = self.session_epoch()?;
        let stream = self.resolve_stream(id, quality).await?;
        if stream.availability == Availability::Playable
            && stream.url.is_some()
            && stream.expires_at_epoch_ms.is_some()
        {
            self.current(epoch)?.prepared = Some((quality, stream));
        }
        Ok(())
    }

    pub async fn playback_stream(&self, id: u64, quality: Quality) -> Result<StreamResolution> {
        let now = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map_err(|_| IeyError::Clock)?
            .as_millis() as u64;
        let cached = self.state()?.take_prepared(id, quality, now);
        if let Some(stream) = cached {
            return Ok(stream);
        }
        self.resolve_stream(id, quality).await
    }
}

#[test]
fn prefetch_is_one_shot_and_scoped_to_account_and_quality() {
    let stream = StreamResolution {
        song_id: 1,
        url: Some("example".into()),
        actual_quality: Some(Quality::Standard),
        expires_at_epoch_ms: Some(50_000),
        trial_range: None,
        availability: Availability::Playable,
        format: Default::default(),
    };
    let mut session = Session::default();
    let quality = Quality::Standard;
    session.prepared = Some((quality, stream.clone()));
    assert!(session.take_prepared(2, quality, 10).is_none());
    assert!(session.take_prepared(1, quality, 10).is_some());
    assert!(session.take_prepared(1, quality, 10).is_none());
    session.prepared = Some((quality, stream.clone()));
    assert!(session.take_prepared(1, quality, 20_000).is_none());
    session.prepared = Some((quality, stream.clone()));
    assert!(session.take_prepared(1, Quality::Lossless, 10).is_none());
    session.prepared = Some((quality, stream));
    session.advance().unwrap();
    assert!(session.take_prepared(1, quality, 10).is_none());
}
