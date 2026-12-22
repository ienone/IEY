use super::{readable_lrc, LyricDocument};
use encoding_rs::{Encoding, GB18030, UTF_16BE, UTF_16LE};
use std::borrow::Cow;

fn decode(bytes: &[u8]) -> Option<Cow<'_, str>> {
    // BOM-less UTF-16 may begin with blank lines. Skip only complete
    // whitespace code units so an ordinary UTF-8 prefix stays untouched.
    let first = bytes
        .as_chunks::<2>()
        .0
        .iter()
        .find(|unit| !matches!(unit, [0, c] | [c, 0] if c.is_ascii_whitespace()));
    let (encoding, start) = if let Some(bom) = Encoding::for_bom(bytes) {
        bom
    } else if first == Some(b"[\0") {
        (UTF_16LE, 0)
    } else if first == Some(b"\0[") {
        (UTF_16BE, 0)
    } else if let Ok(text) = std::str::from_utf8(bytes) {
        return Some(Cow::Borrowed(text));
    } else {
        // Legacy Chinese LRC files often use GBK, a subset of GB18030.
        (GB18030, 0)
    };
    encoding.decode_without_bom_handling_and_without_replacement(&bytes[start..])
}

pub fn local_lyrics(bytes: &[u8]) -> Option<LyricDocument> {
    let source = decode(bytes)?;
    let mut lines = readable_lrc(&source).unwrap_or_default();
    lines.retain(|line| line.start_ms <= i64::MAX as u64);
    for line in &mut lines {
        line.text = line.text.trim().to_owned();
    }
    Some(LyricDocument::from_lines(lines))
}
