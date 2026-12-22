use super::{decoder::audio_track, Result};
use symphonia::core::{io::MediaSourceStream, meta::StandardTagKey, probe::Hint};

pub struct LocalTags {
    pub title: String,
    pub artist: String,
    pub album: String,
    pub duration_ms: u64,
    pub artwork: Option<Vec<u8>>,
}

pub fn local_tags(path: &str) -> Result<LocalTags> {
    let file = std::fs::File::open(path)?;
    let stream = MediaSourceStream::new(Box::new(file), Default::default());
    let mut probe = symphonia::default::get_probe().format(
        &Hint::new(),
        stream,
        &Default::default(),
        &Default::default(),
    )?;
    let (_, _, duration) = audio_track(probe.format.as_ref())?;
    let mut result = LocalTags {
        title: String::new(),
        artist: String::new(),
        album: String::new(),
        duration_ms: duration.unwrap_or_default(),
        artwork: None,
    };
    let mut read = |revision: &symphonia::core::meta::MetadataRevision| {
        for tag in revision.tags() {
            let dest = match tag.std_key {
                Some(StandardTagKey::TrackTitle) => &mut result.title,
                Some(StandardTagKey::Artist) => &mut result.artist,
                Some(StandardTagKey::Album) => &mut result.album,
                _ => continue,
            };
            if dest.is_empty() {
                *dest = tag.value.to_string();
            }
        }
        if result.artwork.is_none() {
            result.artwork = revision
                .visuals()
                .iter()
                .find(|v| v.data.len() <= 8 * 1024 * 1024)
                .map(|v| v.data.to_vec());
        }
    };
    if let Some(tags) = probe.metadata.get() {
        if let Some(revision) = tags.current() {
            read(revision);
        }
    }
    if let Some(revision) = probe.format.metadata().current() {
        read(revision);
    }
    Ok(result)
}
