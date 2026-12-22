use super::*;
use std::collections::BTreeMap;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct WordTiming {
    pub start_ms: u64,
    pub duration_ms: u64,
    pub text: String,
}
// Word timings form a compact [start, duration, text] triplet in the client protocol.
impl serde::Serialize for WordTiming {
    fn serialize<S: serde::Serializer>(
        &self,
        serializer: S,
    ) -> std::result::Result<S::Ok, S::Error> {
        serde::Serialize::serialize(&(self.start_ms, self.duration_ms, &self.text), serializer)
    }
}

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize)]
pub struct LyricLine {
    #[serde(rename = "ms")]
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

impl LyricDocument {
    // Preserve the original timestamps for the room caption, including short
    // silences. Only the first blank timestamp in a run can mark a pause.
    // A trailing pause is open-ended until the decoder knows the track length.
    fn from_lines(mut lines: Vec<LyricLine>) -> Self {
        use icu_properties::{props::GeneralCategory, CodePointMapData};
        let categories = CodePointMapData::<GeneralCategory>::new();
        let visible = |text: &str| {
            text.chars().any(|ch| {
                !ch.is_whitespace()
                    && !matches!(ch, '\u{2800}' | '\u{3164}')
                    && categories.get(ch) != GeneralCategory::Format
            })
        };
        lines.sort_by_key(|line| line.start_ms);
        let mut pending: Option<usize> = None;
        let mut last_text = None;
        for i in 0..lines.len() {
            let line = &mut lines[i];
            if !visible(&line.text) {
                line.text.clear();
                line.words.clear();
            }
            line.translation = line.translation.take().filter(|text| visible(text));
            line.romanization = line.romanization.take().filter(|text| visible(text));
            let start = line.start_ms;
            if line.text.is_empty() && line.translation.is_none() && line.romanization.is_none() {
                line.duration_ms = Some(0);
                if last_text != Some(start) && pending.is_none() {
                    pending = Some(i);
                }
            } else {
                if let Some(index) = pending.take() {
                    let pause = &mut lines[index];
                    pause.duration_ms = Some(start - pause.start_ms);
                }
                last_text = Some(start);
            }
        }
        if let Some(index) = pending {
            lines[index].duration_ms = None;
        }
        Self { lines }
    }
}

fn number(s: &str) -> Result<u64> {
    s.parse().map_err(|_| invalid("invalid lyric timestamp"))
}
fn lrc_stamp(tag: &str) -> Result<u64> {
    let (m, s) = tag
        .split_once(':')
        .ok_or_else(|| invalid("invalid LRC time"))?;
    let (s, frac) = s.split_once(['.', ':']).unwrap_or((s, ""));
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
    lyric: Option<String>,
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
    section
        .and_then(|s| s.lyric.as_deref())
        .map(str::trim)
        .filter(|s| !s.is_empty())
}
// Preserve the global offset even when one row or a credit is malformed.
fn readable_lrc(text: &str) -> Option<Vec<LyricLine>> {
    let lines = lrc(text)
        .or_else(|_| {
            let filtered = content(text)
                .filter(|line| lrc(line).is_ok())
                .collect::<Vec<_>>()
                .join("\n");
            lrc(&filtered)
        })
        .ok()?;
    (!lines.is_empty()).then_some(lines)
}

fn document(body: Value) -> Result<LyricDocument> {
    let p: Payload = decode(body)?;
    let y = nonempty(p.yrc.as_ref());
    let original = nonempty(p.lrc.as_ref());
    let timed = y
        .and_then(|text| yrc(text).ok())
        .filter(|rows| !rows.is_empty());
    let word_timed = timed.is_some();
    let Some(mut lines) = timed.or_else(|| original.and_then(readable_lrc)) else {
        if p.nolyric || p.uncollected || (p.lrc.is_some() && original.is_none() && y.is_none()) {
            return Ok(LyricDocument { lines: vec![] });
        }
        return Err(invalid("missing or malformed original lyrics"));
    };
    let auxiliary = |words: Option<&Section>, plain: Option<&Section>| {
        nonempty(words.filter(|_| word_timed))
            .and_then(readable_lrc)
            .or_else(|| nonempty(plain).and_then(readable_lrc))
            .unwrap_or_default()
            .into_iter()
            .map(|l| (l.start_ms, l.text))
            .collect::<BTreeMap<_, _>>()
    };
    let translation = auxiliary(p.ytlrc.as_ref(), p.tlyric.as_ref());
    let romanized = auxiliary(p.yromalrc.as_ref(), p.romalrc.as_ref());
    for line in &mut lines {
        line.translation = translation.get(&line.start_ms).cloned();
        line.romanization = romanized
            .get(&line.start_ms)
            .filter(|r| r.trim() != line.text.trim())
            .cloned();
    }
    Ok(LyricDocument::from_lines(lines))
}
impl IeyCore {
    pub async fn cloud_lyrics(&self, owner: u64, id: u64) -> Result<LyricDocument> {
        let (epoch, q) = self.owned_snapshot(owner)?;
        let q = q
            .param("uid", &owner.to_string())
            .param("sid", &id.to_string());
        // A cloud upload can have no private lyrics. Keep both public
        // fallbacks bound to the session which requested the original song.
        match self
            .response(epoch, self.client.cloud_lyric_get(&q).await)
            .and_then(document)
        {
            Ok(doc) if !doc.lines.is_empty() => Ok(doc),
            Err(error @ (IeyError::StaleSession | IeyError::StateUnavailable)) => Err(error),
            _ => {
                let (_, query) = self.current(epoch)?.snapshot();
                self.public_lyrics(id, epoch, query).await
            }
        }
    }
    pub async fn lyrics(&self, id: u64) -> Result<LyricDocument> {
        let (epoch, query) = self.snapshot()?;
        self.public_lyrics(id, epoch, query).await
    }
    async fn public_lyrics(&self, id: u64, epoch: u64, q: Query) -> Result<LyricDocument> {
        let q = q.param("id", &id.to_string());
        match self
            .response(epoch, self.client.lyric_new(&q).await)
            .and_then(document)
        {
            Ok(doc) => Ok(doc),
            Err(_) => {
                drop(self.current(epoch)?);
                document(self.response(epoch, self.client.lyric(&q).await)?)
            }
        }
    }
}

mod sidecar;
pub use sidecar::local_lyrics;
