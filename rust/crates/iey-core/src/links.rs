//! Music links embedded in share text, inbox messages and search queries.
use regex_lite::Regex;
use serde::Serialize;
use std::sync::LazyLock;

#[derive(Clone, Copy, Debug, Eq, PartialEq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum MusicLinkKind {
    Song,
    Album,
    Artist,
    Playlist,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq, Serialize)]
pub struct SharedMusic {
    pub kind: MusicLinkKind,
    pub id: u64,
}

pub fn shared_music(text: &str) -> Option<SharedMusic> {
    static LINK: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(
        r"(?i)https?://(?:y\.)?music\.163\.com/(?:#/)?(?:m/)?(song|playlist|album|artist)(?:/([0-9]+)(?:$|[^a-z0-9_.%-])|/?\?([^\s#]+))"
    ).unwrap()
    });
    static ID: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?:^|&)id=([0-9]+)(?:$|[^a-zA-Z0-9_.%-])").unwrap());
    let found = LINK.captures(text)?;
    let kind = match found[1].to_ascii_lowercase().as_str() {
        "album" => MusicLinkKind::Album,
        "artist" => MusicLinkKind::Artist,
        "playlist" => MusicLinkKind::Playlist,
        "song" => MusicLinkKind::Song,
        _ => return None,
    };
    let raw = match found.get(2) {
        Some(id) => id.as_str(),
        None => ID.captures(found.get(3)?.as_str())?.get(1)?.as_str(),
    };
    let id = raw.parse().ok()?;
    // IDs in the device namespace are never online song IDs.
    (id > 0 && id < crate::library::DEVICE_BASE).then_some(SharedMusic { kind, id })
}
