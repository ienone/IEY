use super::*;
use std::collections::BTreeMap;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct WordTiming {
    pub start_ms: u64,
    pub duration_ms: u64,
    pub text: String,
}
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LyricLine {
    pub start_ms: u64,
    pub duration_ms: Option<u64>,
    pub text: String,
    pub words: Vec<WordTiming>,
    pub translation: Option<String>,
    pub romanization: Option<String>,
}
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LyricDocument {
    pub lines: Vec<LyricLine>,
}

fn number(s: &str) -> Result<u64> {
    s.parse().map_err(|_| invalid("invalid lyric timestamp"))
}
fn lrc_stamp(tag: &str) -> Result<u64> {
    let (m, s) = tag
        .split_once(':')
        .ok_or_else(|| invalid("invalid LRC time"))?;
    let (s, frac) = s.split_once('.').unwrap_or((s, ""));
    if frac.len() > 3 || !frac.bytes().all(|b| b.is_ascii_digit()) {
        return Err(invalid("invalid LRC fraction"));
    }
    let seconds = number(s)?;
    if seconds >= 60 {
        return Err(invalid("invalid LRC seconds"));
    }
    let millis = frac.bytes().fold(0, |n, b| n * 10 + u64::from(b - b'0'))
        * 10_u64.pow(3 - frac.len() as u32);
    number(m)?
        .checked_mul(60000)
        .and_then(|v| v.checked_add(seconds * 1000 + millis))
        .ok_or_else(|| invalid("LRC time overflow"))
}
fn timed_line(start_ms: u64, text: &str) -> LyricLine {
    LyricLine {
        start_ms,
        duration_ms: None,
        text: text.into(),
        words: vec![],
        translation: None,
        romanization: None,
    }
}
// lyric_new also sends JSON metadata lines (credits, not timed lyrics).
fn content(s: &str) -> impl Iterator<Item = &str> {
    s.trim_start_matches('\u{feff}')
        .lines()
        .map(str::trim)
        .filter(|s| !s.is_empty() && !s.starts_with('{'))
}
fn lrc(s: &str) -> Result<Vec<LyricLine>> {
    let mut lines = vec![];
    let mut offset = 0i64;
    for line in content(s) {
        if let Some(value) = line
            .strip_prefix("[offset:")
            .and_then(|v| v.strip_suffix(']'))
        {
            offset = value
                .trim()
                .parse()
                .map_err(|_| invalid("invalid LRC offset"))?;
            continue;
        }
        let mut rest = line;
        let mut times = vec![];
        while rest
            .strip_prefix('[')
            .is_some_and(|v| v.starts_with(|c: char| c.is_ascii_digit()))
        {
            let (tag, tail) = rest[1..]
                .split_once(']')
                .ok_or_else(|| invalid("unclosed LRC timestamp"))?;
            times.push(lrc_stamp(tag)?);
            rest = tail;
        }
        if times.is_empty() {
            if line.starts_with('[') && line.ends_with(']') && line.contains(':') {
                continue;
            }
            return Err(invalid("untimed LRC line"));
        }
        lines.extend(times.into_iter().map(|t| timed_line(t, rest)));
    }
    for line in &mut lines {
        // Positive LRC offset advances display.
        line.start_ms = if offset >= 0 {
            line.start_ms.saturating_sub(offset as u64)
        } else {
            line.start_ms
                .checked_add(offset.unsigned_abs())
                .ok_or_else(|| invalid("LRC offset overflow"))?
        };
    }
    Ok(lines)
}

fn yrc(s: &str) -> Result<Vec<LyricLine>> {
    let mut lines = vec![];
    for line in content(s) {
        let (header, mut rest) = line
            .strip_prefix('[')
            .and_then(|v| v.split_once(']'))
            .ok_or_else(|| invalid("invalid YRC header"))?;
        let (start, duration) = header
            .split_once(',')
            .ok_or_else(|| invalid("invalid YRC line timing"))?;
        let mut line = timed_line(number(start)?, "");
        line.duration_ms = Some(number(duration)?);
        while !rest.is_empty() {
            let (stamp, tail) = rest
                .strip_prefix('(')
                .and_then(|v| v.split_once(')'))
                .ok_or_else(|| invalid("invalid YRC word marker"))?;
            let mut fields = stamp.split(',');
            let (Some(start), Some(duration), Some(flag), None) =
                (fields.next(), fields.next(), fields.next(), fields.next())
            else {
                return Err(invalid("invalid YRC word timing"));
            };
            number(flag)?;
            let end = tail
                .match_indices('(')
                .find(|(i, _)| {
                    tail[i + 1..].starts_with(|c: char| c.is_ascii_digit())
                        && tail[i + 1..]
                            .split_once(')')
                            .is_some_and(|(v, _)| v.contains(','))
                })
                .map_or(tail.len(), |(i, _)| i);
            let text = &tail[..end];
            line.words.push(WordTiming {
                start_ms: number(start)?,
                duration_ms: number(duration)?,
                text: text.into(),
            });
            line.text.push_str(text);
            rest = &tail[end..];
        }
        lines.push(line);
    }
    Ok(lines)
}

#[derive(Deserialize)]
struct Section {
    lyric: String,
}
#[derive(Deserialize)]
struct Payload {
    lrc: Option<Section>,
    yrc: Option<Section>,
    tlyric: Option<Section>,
    ytlrc: Option<Section>,
    romalrc: Option<Section>,
    yromalrc: Option<Section>,
    #[serde(default)]
    nolyric: bool,
    #[serde(default)]
    uncollected: bool,
}
fn nonempty(section: Option<&Section>) -> Option<&str> {
    section.map(|s| s.lyric.trim()).filter(|s| !s.is_empty())
}
fn document(body: Value) -> Result<LyricDocument> {
    let p: Payload = decode(body)?;
    let (mut lines, translation) = if let Some(y) = nonempty(p.yrc.as_ref()) {
        (
            yrc(y)?,
            nonempty(p.ytlrc.as_ref()).or(nonempty(p.tlyric.as_ref())),
        )
    } else if let Some(l) = nonempty(p.lrc.as_ref()) {
        (lrc(l)?, nonempty(p.tlyric.as_ref()))
    } else if p.nolyric || p.uncollected || p.lrc.is_some() {
        return Ok(LyricDocument { lines: vec![] });
    } else {
        return Err(invalid("missing original lyrics"));
    };
    if let Some(t) = translation {
        let by_time: BTreeMap<_, _> = lrc(t)?.into_iter().map(|l| (l.start_ms, l.text)).collect();
        for line in &mut lines {
            line.translation = by_time.get(&line.start_ms).cloned();
        }
    }
    let romanized = if nonempty(p.yrc.as_ref()).is_some() {
        nonempty(p.yromalrc.as_ref()).or(nonempty(p.romalrc.as_ref()))
    } else {
        nonempty(p.romalrc.as_ref())
    };
    if let Some(rows) = romanized.and_then(|text| lrc(text).ok()) {
        let by_time: BTreeMap<_, _> = rows
            .into_iter()
            .map(|line| (line.start_ms, line.text))
            .collect();
        for line in &mut lines {
            line.romanization = by_time
                .get(&line.start_ms)
                .filter(|r| r.trim() != line.text.trim())
                .cloned();
        }
    }
    lines.sort_by_key(|l| l.start_ms);
    Ok(LyricDocument { lines })
}
impl IeyCore {
    pub async fn cloud_lyrics(&self, owner: u64, id: u64) -> Result<LyricDocument> {
        let (epoch, q) = self.owned_snapshot(owner)?;
        let q = q
            .param("uid", &owner.to_string())
            .param("sid", &id.to_string());
        document(self.response(epoch, self.client.cloud_lyric_get(&q).await)?)
    }
    pub async fn lyrics(&self, id: u64) -> Result<LyricDocument> {
        let (epoch, q) = self.snapshot()?;
        document(self.response(
            epoch,
            self.client.lyric_new(&q.param("id", &id.to_string())).await,
        )?)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    #[test]
    fn lrc_fraction_repeat_offset_and_translation() {
        let doc=document(json!({"lrc":{"lyric":"[ar:Artist]\n[offset:100]\n[00:03.08][00:01.2]同一句"},"tlyric":{"lyric":"[00:02.980]second\n[00:01.100]first"}})).unwrap();
        assert_eq!(
            doc.lines.iter().map(|l| l.start_ms).collect::<Vec<_>>(),
            vec![1100, 2980]
        );
        assert_eq!(doc.lines[0].translation.as_deref(), Some("first"));
        assert_eq!(doc.lines[1].translation.as_deref(), Some("second"));
        assert!(doc.lines[0].words.is_empty());
    }
    #[test]
    fn romanization_keeps_timestamp_and_does_not_duplicate_the_original() {
        let doc = document(json!({"lrc":{"lyric":"[00:01.00]光\n[00:04.00]hello"},
            "romalrc":{"lyric":"[00:01.00]hikari\n[00:04.00]hello"}}))
        .unwrap();
        assert_eq!(doc.lines[0].romanization.as_deref(), Some("hikari"));
        assert_eq!(doc.lines[1].romanization, None);
    }

    #[test]
    fn yrc_word_timing_and_exact_translation() {
        let doc=document(json!({"yrc":{"lyric":"{\"t\":0}\n[1000,800](1000,300,0)海(1300,500,0)阔\n[3000,500](3000,500,0)天"},"lrc":{"lyric":"[00:00]fallback"},"ytlrc":{"lyric":"[00:01.000]Sea\n[00:03.010]Late"}})).unwrap();
        let l = &doc.lines[0];
        assert_eq!(
            (
                l.start_ms,
                l.duration_ms,
                l.text.as_str(),
                l.translation.as_deref()
            ),
            (1000, Some(800), "海阔", Some("Sea"))
        );
        assert_eq!(
            l.words[1],
            WordTiming {
                start_ms: 1300,
                duration_ms: 500,
                text: "阔".into()
            }
        );
        assert_eq!(doc.lines[1].translation, None);
    }
    #[test]
    fn malformed_timeline_is_an_error() {
        assert!(yrc("[10,40](10,no,0)x").is_err());
        assert!(lrc("[00:01.xyz]x").is_err());
        assert!(document(json!({})).is_err());
        assert!(document(json!({"nolyric":true})).unwrap().lines.is_empty());
    }
}
