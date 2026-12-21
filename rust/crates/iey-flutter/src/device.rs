//! Local files stay in the user-selected location. Only metadata and embedded
//! artwork go in the app's device index.
use crate::BridgeError;
use iey_core::library::{self, ImportSlot, LocalEntry, LocalSong};
use serde::Deserialize;
use serde_json::{json, Value};
use std::{io, path::Path};

#[derive(Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Action {
    Read,
    Import { paths: Vec<String> },
    Forget { path: String },
}

fn entry(
    batch: &mut library::CoverImport<'_>,
    slot: ImportSlot,
    tags: iey_audio::LocalTags,
) -> LocalEntry {
    let ImportSlot { location, id } = slot;
    let title = tags.title.trim();
    let name = if title.is_empty() {
        Path::new(&location)
            .file_stem()
            .and_then(|s| s.to_str())
            .unwrap_or(&location)
    } else {
        title
    }
    .to_owned();
    // Artwork is optional. A failed thumbnail write must not discard
    // the track or the other valid files from the same folder.
    let cover_url = tags
        .artwork
        .filter(|bytes| !bytes.is_empty())
        .and_then(|bytes| batch.add(id, &bytes).ok());
    let artist = tags.artist.trim();
    let song = LocalSong {
        id,
        name,
        cover_url,
        artists: if artist.is_empty() {
            vec![]
        } else {
            vec![artist.to_owned()]
        },
        album: tags.album.trim().to_owned(),
        duration_ms: tags.duration_ms as i64,
        artist_refs: Vec::new(),
        album_id: None,
    };
    LocalEntry { location, song }
}

fn index(dir: &Path, action: Action, skipped: &mut Vec<String>) -> io::Result<Vec<LocalEntry>> {
    // Cover staging, index replacement and cleanup belong to one transaction.
    static INDEX: std::sync::Mutex<()> = std::sync::Mutex::new(());
    let _guard = INDEX.lock().unwrap_or_else(|e| e.into_inner());
    match action {
        Action::Read => library::read(dir),
        Action::Forget { path } => library::edit(dir, vec![], Some(library::device_id(&path))),
        Action::Import { paths } => {
            let mut batch = library::CoverImport::new(dir);
            let mut songs = Vec::new();
            for slot in library::import_slots(paths) {
                match iey_audio::local_tags(&slot.location) {
                    Ok(tags) => songs.push(entry(&mut batch, slot, tags)),
                    // A damaged or inaccessible file must not hide its playable
                    // siblings or overwrite a good entry from a previous scan.
                    Err(_) => skipped.push(slot.location),
                }
            }
            if songs.is_empty() {
                library::read(dir)
            } else {
                batch.commit(songs)
            }
        }
    }
}

pub fn execute(dir: &Path, action: Action) -> Result<Value, BridgeError> {
    let mut skipped = Vec::new();
    let rows =
        index(dir, action, &mut skipped).map_err(|e| BridgeError::io(&e, "无法读写本地音乐库"))?;
    let tracks: Vec<_> = rows
        .into_iter()
        .map(|entry| {
            let song = entry.song;
            // Keep the web song ID empty so local files never become service requests.
            json!({
                "deviceId": song.id,
                "path": entry.location,
                "title": song.name,
                "artist": song.artists.first(),
                "album": song.album,
                "duration": song.duration_ms,
                "cover": song.cover_url,
            })
        })
        .collect();
    Ok(json!({"tracks": tracks, "skipped": skipped}))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn wav() -> Vec<u8> {
        // One second of 8-bit mono audio at 8 kHz.
        let mut wav = b"RIFF".to_vec();
        wav.extend(8036u32.to_le_bytes());
        wav.extend(b"WAVEfmt ");
        wav.extend(16u32.to_le_bytes());
        wav.extend([1, 0, 1, 0]);
        wav.extend(8000u32.to_le_bytes().repeat(2));
        wav.extend([1, 0, 8, 0]);
        wav.extend(b"data");
        wav.extend(8000u32.to_le_bytes());
        wav.resize(8044, 128);
        wav
    }

    #[test]
    fn simultaneous_imports_preserve_both_batches() {
        let temp = tempfile::tempdir().unwrap();
        let dir = temp.path().join("music");
        let start = std::sync::Barrier::new(4);
        std::thread::scope(|scope| {
            for n in 0..4 {
                let file = temp.path().join(format!("{n}.wav"));
                std::fs::write(&file, wav()).unwrap();
                let paths = vec![file.to_str().unwrap().to_owned()];
                scope.spawn(|| {
                    start.wait();
                    execute(&dir, Action::Import { paths }).unwrap();
                });
            }
        });
        assert_eq!(library::read(&dir).unwrap().len(), 4);
    }

    #[test]
    fn file_identity_and_metadata_survive_reopen_and_removal_leaves_source() {
        let temp = tempfile::tempdir().unwrap();
        let dir = temp.path().join("music");
        let path = temp.path().join("唱片 01.wav");
        let wav = wav();
        std::fs::write(&path, &wav).unwrap();
        let location = path.to_str().unwrap().to_owned();
        let broken = temp.path().join("bad.mp3");
        std::fs::write(&broken, b"damaged").unwrap();
        let broken = broken.to_str().unwrap().to_owned();
        let result = execute(
            &dir,
            Action::Import {
                paths: vec![location.clone(), broken.clone(), location.clone()],
            },
        )
        .unwrap();
        assert_eq!(result["skipped"], json!([broken]));
        let songs = &result["tracks"];
        assert_eq!(songs.as_array().unwrap().len(), 1);
        assert_eq!(songs[0]["title"], "唱片 01");
        assert_eq!(songs[0]["duration"], 1000);
        assert_eq!(songs, &execute(&dir, Action::Read).unwrap()["tracks"]);
        let id = library::device_id(&location);
        assert_eq!(songs[0]["deviceId"], id);
        assert_eq!(library::read(&dir).unwrap()[0].song.id, id);
        assert_eq!(
            execute(&dir, Action::Forget { path: location }).unwrap()["tracks"],
            json!([])
        );
        assert_eq!(std::fs::read(path).unwrap(), wav);
    }
}
