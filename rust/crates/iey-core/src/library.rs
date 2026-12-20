//! A local track has the same ID in the library, playback queue and listening history.
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    collections::{HashMap, HashSet},
    fs, io,
    path::Path,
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

/// Artwork belongs to the indexed track, never to the source audio file.
/// The revision changes when the embedded cover changes on reimport.
pub fn save_cover(dir: &Path, id: u64, bytes: &[u8]) -> io::Result<String> {
    let revision = Sha256::digest(bytes);
    crate::storage::atomic_bytes(&dir.join(format!("{id}.cover")), bytes)?;
    Ok(format!(
        "{:016x}",
        u64::from_be_bytes(revision[..8].try_into().unwrap())
    ))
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
    entries.retain(|e| Some(e.song.id) != remove);
    let mut stale_covers: Vec<_> = remove.into_iter().collect();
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
            if entries[slot].song.cover_url.is_some() && entry.song.cover_url.is_none() {
                stale_covers.push(id);
            }
            entries[slot] = entry;
        } else {
            slots.insert(id, entries.len());
            entries.push(entry);
        }
    }
    crate::storage::atomic(&dir.join("library.json"), &entries)?;
    for id in stale_covers {
        let _ = fs::remove_file(dir.join(format!("{id}.cover")));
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
    let file = dir.join(format!("{id}.cover"));
    let revision = save_cover(&dir, id, b"old").unwrap();
    assert_ne!(save_cover(&dir, id, b"new").unwrap(), revision);
    assert_eq!(fs::read(&file).unwrap(), b"new");
    let mut entry = LocalEntry {
        location: "song".into(),
        song: LocalSong {
            id,
            name: "title".into(),
            artists: vec![],
            album: String::new(),
            duration_ms: 123,
            cover_url: Some("art".into()),
            artist_refs: vec![],
            album_id: None,
        },
    };
    edit(&dir, vec![entry.clone()], None).unwrap();
    entry.song.cover_url = None;
    edit(&dir, vec![entry], None).unwrap();
    assert!(!file.exists());
    save_cover(&dir, id, b"again").unwrap();
    edit(&dir, vec![], Some(id)).unwrap();
    assert!(!file.exists());
    fs::remove_dir_all(dir).unwrap();
}
