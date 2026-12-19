use crate::{BridgeError, LocalSong};
use iey_core::storage::Store;
use iey_core::storage::{Checkpoint, Cursor, Journal, PlayEvent, PlayStats, QueueData};
use std::collections::HashMap;
#[uniffi::remote(Record)]
struct Cursor {
    song_id: u64,
    position_ms: i64,
    queue_index: i32,
}
#[uniffi::remote(Record)]
struct QueueData {
    tracks: Vec<LocalSong>,
    original_ids: Option<Vec<u64>>,
    source: Option<String>,
    fetched: i32,
    manual_ids: Vec<u64>,
    playlist_order: Option<Vec<u64>>,
    original_slots: Option<Vec<i32>>,
    source_positions: Option<Vec<i32>>,
}
#[uniffi::remote(Record)]
struct Checkpoint {
    queue: QueueData,
    head: Cursor,
}
#[uniffi::remote(Record)]
struct PlayStats {
    first_local_play_ms: i64,
    local_plays: i32,
    heard_seconds: i64,
}
#[uniffi::remote(Record)]
struct PlayEvent {
    track: LocalSong,
    played_at_ms: Option<i64>,
    first_local_play_ms: Option<i64>,
    local_plays: i32,
    heard_seconds: i64,
}
#[uniffi::remote(Record)]
struct Journal {
    enabled: bool,
    plays: Vec<PlayEvent>,
    older: HashMap<u64, PlayStats>,
}

fn io(e: std::io::Error) -> BridgeError {
    BridgeError::Storage {
        reason: e.to_string(),
    }
}
#[derive(uniffi::Object)]
pub struct SessionFiles(std::sync::Mutex<Store>);
#[uniffi::export]
impl SessionFiles {
    #[uniffi::constructor]
    pub fn new(dir: String) -> std::sync::Arc<Self> {
        std::sync::Arc::new(Self(std::sync::Mutex::new(Store::new(dir.into()))))
    }
    pub fn load(&self, owner: String) -> Result<Option<Checkpoint>, BridgeError> {
        self.0.lock().unwrap().load(&owner).map_err(io)
    }
    pub fn save(
        &self,
        owner: String,
        queue: Option<QueueData>,
        head: Cursor,
    ) -> Result<(), BridgeError> {
        self.0.lock().unwrap().save(&owner, queue, head).map_err(io)
    }
    pub fn clear(&self, owner: String) -> Result<(), BridgeError> {
        self.0.lock().unwrap().clear(&owner).map_err(io)
    }
    pub fn history(&self, owner: String) -> Result<Journal, BridgeError> {
        self.0.lock().unwrap().history(&owner).map_err(io)
    }
    pub fn save_history(&self, owner: String, data: Journal) -> Result<(), BridgeError> {
        self.0
            .lock()
            .unwrap()
            .save_history(&owner, data)
            .map_err(io)
    }
    pub fn receipts(&self, owner: String) -> Result<HashMap<String, i64>, BridgeError> {
        self.0.lock().unwrap().receipts(&owner).map_err(io)
    }
    pub fn save_receipts(
        &self,
        owner: String,
        data: HashMap<String, i64>,
    ) -> Result<(), BridgeError> {
        self.0
            .lock()
            .unwrap()
            .save_receipts(&owner, data)
            .map_err(io)
    }
}

use iey_core::storage::HistoryChange;
#[uniffi::remote(Record)]
struct HistoryChange {
    recent: Vec<u64>,
    updated: Option<PlayEvent>,
    archived_id: Option<u64>,
    archived: Option<PlayStats>,
}
#[derive(Default, uniffi::Object)]
pub struct ListeningJournal(std::sync::Mutex<Journal>);
#[uniffi::export]
impl ListeningJournal {
    #[uniffi::constructor]
    pub fn new() -> std::sync::Arc<Self> {
        Default::default()
    }
    pub fn restore(&self, data: Journal, merge: bool) -> Journal {
        let mut j = self.0.lock().unwrap();
        let pending = std::mem::take(&mut j.plays);
        *j = data;
        if merge {
            j.merge(pending, true)
        }
        j.clone()
    }
    pub fn record(&self, track: LocalSong, at: i64, resumed: bool) -> HistoryChange {
        self.0.lock().unwrap().record_change(track, at, resumed)
    }
    pub fn credit(&self, id: u64, seconds: i32) -> Option<i64> {
        self.0.lock().unwrap().credit(id, seconds)
    }
    pub fn enable(&self, on: bool) {
        self.0.lock().unwrap().enabled = on
    }
    pub fn clear(&self) {
        let mut j = self.0.lock().unwrap();
        j.plays.clear();
        j.older.clear()
    }
}
