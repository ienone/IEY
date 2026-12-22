use crate::BridgeError;
use std::{fs::File, io::Read, path::Path};

pub fn read(path: &Path) -> Result<Vec<iey_core::LyricLine>, BridgeError> {
    const MAX_BYTES: u64 = 2_000_000;
    let mut bytes = Vec::new();
    File::open(path)
        .and_then(|file| file.take(MAX_BYTES + 1).read_to_end(&mut bytes))
        .map_err(|e| BridgeError::io(&e, "无法读取歌词文件"))?;
    if bytes.len() as u64 > MAX_BYTES {
        return Err("请选择 2 MB 以内的歌词文件".into());
    }
    let doc = iey_core::local_lyrics(&bytes).ok_or("无法识别歌词文件编码")?;
    Ok(doc.lines)
}
