//! Decode sidecar files here. The same Rust parser handles all lyric sources.
use crate::{library, BridgeError};
use encoding_rs::{Encoding, GB18030, UTF_16BE, UTF_16LE};
use serde_json::Value;
use std::{borrow::Cow, fs, path::Path};

fn decode(bytes: &[u8]) -> Option<Cow<'_, str>> {
    let (encoding, start) = if let Some(bom) = Encoding::for_bom(bytes) {
        bom
    } else if bytes.starts_with(b"[\0") {
        (UTF_16LE, 0)
    } else if bytes.starts_with(b"\0[") {
        (UTF_16BE, 0)
    } else if let Ok(text) = std::str::from_utf8(bytes) {
        return Some(Cow::Borrowed(text));
    } else {
        // Legacy Chinese LRC files often use GBK, a subset of GB18030.
        (GB18030, 0)
    };
    encoding.decode_without_bom_handling_and_without_replacement(&bytes[start..])
}

pub fn read(path: &Path) -> Result<Value, BridgeError> {
    let bytes = fs::read(path).map_err(|e| BridgeError::io(&e, "无法读取歌词文件"))?;
    let text = decode(&bytes).ok_or("无法识别歌词文件编码")?;
    Ok(library::lyrics(iey_core::local_lyrics(&text)))
}

#[test]
fn recognizes_legacy_and_unicode_sidecars_without_replacement_characters() {
    let line = "[00:01.00]中文";
    let mut utf8 = vec![0xef, 0xbb, 0xbf];
    utf8.extend_from_slice(line.as_bytes());
    for bytes in [
        line.as_bytes().to_vec(),
        utf8,
        b"[00:01.00]\xd6\xd0\xce\xc4".to_vec(),
        line.encode_utf16().flat_map(u16::to_le_bytes).collect(),
        line.encode_utf16().flat_map(u16::to_be_bytes).collect(),
        format!("\u{feff}{line}")
            .encode_utf16()
            .flat_map(u16::to_le_bytes)
            .collect(),
        format!("\u{feff}{line}")
            .encode_utf16()
            .flat_map(u16::to_be_bytes)
            .collect(),
    ] {
        assert_eq!(decode(&bytes).as_deref(), Some(line));
    }
    assert_eq!(decode(b"\xff\xfe["), None);
    assert_eq!(decode(b"\x81"), None);
}
