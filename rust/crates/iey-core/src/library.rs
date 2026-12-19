//! Device library index. Keep the original JVM file shape and location-derived IDs
//! so old playlists and histories survive switching clients.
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
pub fn import_slots(locations: Vec<String>) -> Vec<ImportSlot> {
    let mut seen = HashSet::new();
    locations
        .into_iter()
        .filter(|s| seen.insert(s.clone()))
        .map(|location| {
            let bytes = Sha256::digest(location.as_bytes());
            let id = DEVICE_BASE
                | (u64::from_be_bytes(bytes[..8].try_into().unwrap()) & (DEVICE_BASE - 1));
            ImportSlot { location, id }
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
            entries[slot] = entry;
        } else {
            slots.insert(id, entries.len());
            entries.push(entry);
        }
    }
    let temp = dir.join(format!("library-{}.tmp", fastrand::u64(..)));
    let mut output = fs::File::create_new(&temp)?;
    let write = || -> io::Result<()> {
        let mut buffer = io::BufWriter::new(&mut output);
        serde_json::to_writer(&mut buffer, &entries)?;
        io::Write::flush(&mut buffer)?;
        drop(buffer);
        drop(output);
        fs::rename(&temp, dir.join("library.json"))
    };
    if let Err(e) = write() {
        let _ = fs::remove_file(&temp);
        return Err(e);
    }
    if let Some(id) = remove {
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
