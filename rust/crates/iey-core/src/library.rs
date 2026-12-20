//! A local track has the same ID in the library, playback queue and listening history.
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    collections::{HashMap, HashSet},
    fs, io,
    path::{Path, PathBuf},
};
pub const DEVICE_BASE: u64 = 1 << 62;
pub fn is_device(id: u64) -> bool {
    (DEVICE_BASE..DEVICE_BASE * 2).contains(&id)
}

pub struct ImportSlot {
    pub location: String,
    pub id: u64,
}
pub fn device_id(location: &str) -> u64 {
    let bytes = Sha256::digest(location.as_bytes());
    DEVICE_BASE | (u64::from_be_bytes(bytes[..8].try_into().unwrap()) & (DEVICE_BASE - 1))
}

pub fn import_slots(locations: Vec<String>) -> Vec<ImportSlot> {
    let mut seen = HashSet::new();
    locations
        .into_iter()
        .filter(|s| seen.insert(s.clone()))
        .map(|location| ImportSlot {
            id: device_id(&location),
            location,
        })
        .collect()
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct LocalSong {
    pub id: u64,
    pub name: String,
    pub artists: Vec<String>,
    pub album: String,
    pub duration_ms: i64,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub cover_url: Option<String>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub artist_refs: Vec<LocalArtist>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub album_id: Option<u64>,
}
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct LocalArtist {
    pub id: u64,
    pub name: String,
}
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct LocalEntry {
    pub location: String,
    pub song: LocalSong,
}

// A replacement cover gets its own revision. Keep the old bytes readable
// until the index is committed, and roll back newly created files on error.
pub struct CoverImport<'a> {
    dir: &'a Path,
    pending: Vec<PathBuf>,
}

impl<'a> CoverImport<'a> {
    pub fn new(dir: &'a Path) -> Self {
        Self {
            dir,
            pending: Vec::new(),
        }
    }
    pub fn add(&mut self, id: u64, bytes: &[u8]) -> io::Result<String> {
        let digest = Sha256::digest(bytes);
        let revision = u64::from_be_bytes(digest[..8].try_into().unwrap());
        let uri = format!("iey-cover:{id}?v={revision:016x}");
        let path = cover_path(self.dir, id, &uri);
        if !path.is_file() {
            crate::storage::atomic_bytes(&path, bytes)?;
            self.pending.push(path);
        }
        Ok(uri)
    }
    pub fn commit(mut self, songs: Vec<LocalEntry>) -> io::Result<Vec<LocalEntry>> {
        let entries = edit(self.dir, songs, None)?;
        self.pending.clear();
        Ok(entries)
    }
}

impl Drop for CoverImport<'_> {
    fn drop(&mut self) {
        for path in &self.pending {
            let _ = fs::remove_file(path);
        }
    }
}

fn cover_path(dir: &Path, id: u64, uri: &str) -> PathBuf {
    if let Some(revision) = uri
        .strip_prefix(&format!("iey-cover:{id}?v="))
        .filter(|v| v.len() == 16 && v.bytes().all(|b| b.is_ascii_hexdigit()))
    {
        dir.join(format!("{id}-{revision}.cover"))
    } else {
        // Android writes its own embedded thumbnail under the device ID.
        dir.join(format!("{id}.cover"))
    }
}

pub fn read(dir: &Path) -> io::Result<Vec<LocalEntry>> {
    let index = dir.join("library.json");
    let bytes = match fs::read(&index) {
        Ok(bytes) => bytes,
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(vec![]),
        Err(e) => return Err(e),
    };
    match serde_json::from_slice(&bytes) {
        Ok(entries) => Ok(entries),
        Err(_) => {
            let stamp = std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap_or_default()
                .as_nanos();
            fs::rename(index, dir.join(format!("library-{stamp}.broken")))?;
            Ok(vec![])
        }
    }
}

pub fn edit(
    dir: &Path,
    additions: Vec<LocalEntry>,
    remove: Option<u64>,
) -> io::Result<Vec<LocalEntry>> {
    fs::create_dir_all(dir)?;
    let mut entries = read(dir)?;
    let mut stale_covers = Vec::new();
    entries.retain(|entry| {
        let song = &entry.song;
        if Some(song.id) != remove {
            return true;
        }
        if let Some(url) = &song.cover_url {
            stale_covers.push(cover_path(dir, song.id, url));
        }
        false
    });
    let mut slots: HashMap<_, _> = entries
        .iter()
        .enumerate()
        .map(|(i, e)| (e.song.id, i))
        .collect();
    for entry in additions {
        let id = entry.song.id;
        if let Some(&slot) = slots.get(&id) {
            if entries[slot].location != entry.location {
                return Err(io::Error::new(
                    io::ErrorKind::InvalidData,
                    "conflicting local song IDs",
                ));
            }
            if let Some(previous) = &entries[slot].song.cover_url {
                let old = cover_path(dir, id, previous);
                if entry
                    .song
                    .cover_url
                    .as_deref()
                    .is_none_or(|url| old != cover_path(dir, id, url))
                {
                    stale_covers.push(old);
                }
            }
            entries[slot] = entry;
        } else {
            slots.insert(id, entries.len());
            entries.push(entry);
        }
    }
    crate::storage::atomic(&dir.join("library.json"), &entries)?;
    for path in stale_covers {
        let _ = fs::remove_file(path);
    }
    Ok(entries)
}

#[test]
fn keeps_existing_ids_and_order_across_reimport() {
    let slots = import_slots(vec!["song-0".into(), "song-0".into()]);
    assert_eq!(slots.len(), 1);
    assert_eq!(slots[0].id, 8462414634449410534);
    let dir = std::env::temp_dir().join(format!("iey-{}", fastrand::u64(..)));
    fs::create_dir(&dir).unwrap();
    fs::write(dir.join("library.json"),r#"[{"location":"song-0","song":{"id":8462414634449410534,"name":"A","artists":[],"album":"","durationMs":0}}]"#).unwrap();
    let mut original = read(&dir).unwrap();
    original[0].song.name = "B".into();
    assert_eq!(edit(&dir, original.clone(), None).unwrap(), original);
    assert_eq!(read(&dir).unwrap(), original);
    assert!(edit(&dir, vec![], Some(slots[0].id)).unwrap().is_empty());
    fs::remove_dir_all(dir).unwrap();
}

#[test]
fn cover_replacement_and_removal_follow_the_library_entry() {
    let dir = std::env::temp_dir().join(format!("iey-{}", fastrand::u64(..)));
    let id = device_id("song");
    let mut batch = CoverImport::new(&dir);
    let uri = batch.add(id, b"old").unwrap();
    let original = cover_path(&dir, id, &uri);
    let mut entry = LocalEntry {
        location: "song".into(),
        song: LocalSong {
            id,
            name: "title".into(),
            artists: vec![],
            album: String::new(),
            duration_ms: 123,
            cover_url: Some(uri.clone()),
            artist_refs: vec![],
            album_id: None,
        },
    };
    batch.commit(vec![entry.clone()]).unwrap();
    let replacement = {
        let mut cancelled = CoverImport::new(&dir);
        let next = cancelled.add(id, b"new").unwrap();
        assert_ne!(next, uri);
        assert_eq!(cancelled.add(id, b"old").unwrap(), uri);
        cover_path(&dir, id, &next)
    };
    assert!(!replacement.exists());
    assert_eq!(fs::read(&original).unwrap(), b"old");
    let mut batch = CoverImport::new(&dir);
    entry.song.cover_url = Some(batch.add(id, b"new").unwrap());
    batch.commit(vec![entry.clone()]).unwrap();
    assert_eq!(fs::read(&replacement).unwrap(), b"new");
    assert!(!original.exists());
    entry.song.cover_url = None;
    edit(&dir, vec![entry.clone()], None).unwrap();
    assert!(!replacement.exists());
    let mut batch = CoverImport::new(&dir);
    entry.song.cover_url = Some(batch.add(id, b"new").unwrap());
    batch.commit(vec![entry]).unwrap();
    edit(&dir, vec![], Some(id)).unwrap();
    assert!(!replacement.exists());
    fs::remove_dir_all(dir).unwrap();
}
