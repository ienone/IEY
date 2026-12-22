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
