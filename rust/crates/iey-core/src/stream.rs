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

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    #[test]
    fn catalog_levels_ignore_missing_versions_and_validate_identity() {
        let data = json!({"songId":7,"l":{},"hr":null,"sks":[{}],"vis":[],"jm":{}});
        assert_eq!(
            renditions(&data, 7).unwrap(),
            vec![Quality::Standard, Quality::Sky, Quality::Jymaster]
        );
        assert!(renditions(&data, 8).is_err());
    }

    fn row() -> Value {
        json!({"id":7,"code":200,"url":"https://example.org/song","level":"higher","expi":2})
    }
    fn map(row: Value, elapsed: u64) -> Result<StreamResolution> {
        resolve(json!({"data":[row]}), 7, 10000, elapsed)
    }
    #[test]
    fn stream_format_preserves_reported_units_and_omits_unknown_fields() {
        let mut data = row();
        data["type"] = json!("mp4");
        data["encodeType"] = json!("aac");
        data["sr"] = json!(44100);
        data["br"] = json!(256002);
        data["size"] = json!(5_600_000);
        let fmt = map(data.clone(), 0).unwrap().format;
        assert_eq!(fmt.codec.as_deref(), Some("AAC"));
        assert_eq!(
            (fmt.sample_rate_hz, fmt.bitrate_bps, fmt.size_bytes),
            (Some(44100), Some(256002), Some(5_600_000))
        );
        data["type"] = json!("flac");
        data["encodeType"] = json!("mp3");
        assert_eq!(
            map(data.clone(), 0).unwrap().format.codec.as_deref(),
            Some("FLAC")
        );
        data["type"] = json!("mp4");
        data["encodeType"] = json!("");
        data["sr"] = json!(0);
        data["br"] = json!(-1);
        let fmt = map(data, 0).unwrap().format;
        assert_eq!(fmt.codec.as_deref(), Some("MP4"));
        assert_eq!((fmt.sample_rate_hz, fmt.bitrate_bps), (None, None));
    }
    #[test]
    fn playable_uses_actual_level_and_subtracts_latency() {
        let r = map(row(), 375).unwrap();
        assert_eq!(
            (r.availability, r.actual_quality, r.expires_at_epoch_ms),
            (Availability::Playable, Some(Quality::Higher), Some(11625))
        );
        assert!(r.url.is_some());
    }
    #[test]
    fn preview_seconds_to_milliseconds() {
        let mut row = row();
        row["freeTrialInfo"] = json!({"start":1.25,"end":30});
        let r = map(row, 0).unwrap();
        assert_eq!(
            r.trial_range,
            Some(TrialRange {
                start_ms: 1250,
                end_ms: 30000
            })
        );
        assert_eq!(r.availability, Availability::TrialOnly);
    }
    #[test]
    fn null_url_and_denied_row_are_unavailable() {
        for row in [
            json!({"id":7,"code":200,"url":null}),
            json!({"id":7,"code":404}),
        ] {
            let r = map(row, 0).unwrap();
            assert_eq!(r.availability, Availability::Unavailable);
            assert!(r.url.is_none());
        }
    }
    #[test]
    fn expired_even_for_preview() {
        let mut row = row();
        row["freeTrialInfo"] = json!({"start":0,"end":30});
        for elapsed in [2000, 2300] {
            let r = map(row.clone(), elapsed).unwrap();
            assert_eq!(r.availability, Availability::Expired);
            assert!(r.url.is_none());
            assert_eq!(r.expires_at_epoch_ms, Some(12000 - elapsed));
        }
    }
    #[test]
    fn malformed_response_is_an_error() {
        for (key, value) in [
            ("id", json!(99)),
            ("url", json!(true)),
            ("expi", json!(-1)),
            ("freeTrialInfo", json!({"start":4,"end":2})),
        ] {
            let mut r = row();
            r[key] = value;
            assert!(matches!(map(r, 0), Err(IeyError::InvalidResponse(_))));
        }
    }
}
