//! Versioned queue checkpoints shared by Android and the Flutter desktop clients.
//! A power loss between replacing the queue and replacing the cursor must never
//! apply the previous position to an unrelated track.
use crate::library::LocalSong;
use serde::{de::DeserializeOwned, Deserialize, Serialize};
use std::{
    collections::HashMap,
    fs,
    io::{self, Write},
    path::{Path, PathBuf},
};

fn missing_slot() -> i32 {
    -1
}
fn enabled() -> bool {
    true
}
#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Cursor {
    pub song_id: u64,
    pub position_ms: i64,
    #[serde(default = "missing_slot")]
    pub queue_index: i32,
}
#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct QueueData {
    pub tracks: Vec<LocalSong>,
    pub original_ids: Option<Vec<u64>>,
    pub source: Option<String>,
    #[serde(default)]
    pub fetched: i32,
    #[serde(default)]
    pub manual_ids: Vec<u64>,
    pub playlist_order: Option<Vec<u64>>,
    pub original_slots: Option<Vec<i32>>,
    pub source_positions: Option<Vec<i32>>,
}
#[derive(Serialize, Deserialize)]
pub struct QueueSnapshot<Q, C> {
    pub revision: String,
    pub queue: Q,
    #[serde(rename = "initial")]
    pub head: C,
}
#[derive(Serialize, Deserialize)]
struct PositionFile<C> {
    revision: String,
    head: C,
}
pub struct Checkpoint {
    pub queue: QueueData,
    pub head: Cursor,
}
#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct PlayStats {
    pub first_local_play_ms: i64,
    pub local_plays: i32,
    pub heard_seconds: i64,
}
impl PlayStats {
    /// Resuming a known selection keeps its count. The first local play is
    /// always credited, including a track restored from another source.
    pub fn after_play(previous: Option<Self>, at: i64, resumed: bool) -> Self {
        match previous {
            Some(mut stats) => {
                stats.local_plays = stats.local_plays.saturating_add(i32::from(!resumed));
                stats
            }
            None => Self {
                first_local_play_ms: at,
                local_plays: 1,
                heard_seconds: 0,
            },
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct PlayEvent {
    pub track: LocalSong,
    pub played_at_ms: Option<i64>,
    pub first_local_play_ms: Option<i64>,
    #[serde(default)]
    pub local_plays: i32,
    #[serde(default)]
    pub heard_seconds: i64,
}
#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
pub struct Journal {
    #[serde(default = "enabled")]
    pub enabled: bool,
    #[serde(default)]
    pub plays: Vec<PlayEvent>,
    #[serde(default)]
    pub older: HashMap<u64, PlayStats>,
}
impl Default for Journal {
    fn default() -> Self {
        Self {
            enabled: true,
            plays: vec![],
            older: HashMap::new(),
        }
    }
}
impl PlayEvent {
    fn stats(&self) -> Option<PlayStats> {
        Some(PlayStats {
            first_local_play_ms: self.first_local_play_ms?,
            local_plays: self.local_plays,
            heard_seconds: self.heard_seconds,
        })
    }
}
// A single play changes at most one recent row and evicts at most one other.
// Do not serialize the entire archive across the native boundary for a play.
pub struct HistoryChange {
    pub recent: Vec<u64>,
    pub updated: Option<PlayEvent>,
    pub archived_id: Option<u64>,
    pub archived: Option<PlayStats>,
}
impl Journal {
    pub fn record_change(&mut self, track: LocalSong, at: i64, resumed: bool) -> HistoryChange {
        let id = track.id;
        let tail = self.plays.last().map(|p| p.track.id);
        self.record(track, at, resumed);
        let updated = self.plays.iter().find(|p| p.track.id == id).cloned();
        let archived_id = if updated.is_none() {
            Some(id)
        } else {
            tail.filter(|old| !self.plays.iter().any(|p| p.track.id == *old))
        };
        HistoryChange {
            recent: self.plays.iter().map(|p| p.track.id).collect(),
            updated,
            archived_id,
            archived: archived_id.and_then(|k| self.older.get(&k).cloned()),
        }
    }

    pub fn stats(&self, id: u64) -> Option<PlayStats> {
        self.older
            .get(&id)
            .cloned()
            .or_else(|| self.plays.iter().find(|p| p.track.id == id)?.stats())
    }
    pub fn merge(&mut self, mut events: Vec<PlayEvent>, restore: bool) {
        if !self.enabled || events.is_empty() {
            return;
        }
        if restore {
            for e in &mut events {
                if let Some(old) = self.stats(e.track.id) {
                    e.first_local_play_ms = Some(old.first_local_play_ms);
                    e.local_plays = e.local_plays.saturating_add(old.local_plays);
                    e.heard_seconds = e.heard_seconds.saturating_add(old.heard_seconds);
                }
            }
        }
        events.append(&mut self.plays);
        events.sort_by_key(|p| std::cmp::Reverse(p.played_at_ms));
        let mut seen = std::collections::HashSet::new();
        for p in events {
            if !seen.insert(p.track.id) {
                continue;
            }
            if self.plays.len() < crate::history::RECENT_LIMIT {
                self.older.remove(&p.track.id);
                self.plays.push(p);
            } else if let Some(stats) = p.stats() {
                self.older.insert(p.track.id, stats);
            }
        }
    }
    pub fn record(&mut self, track: LocalSong, at: i64, resumed: bool) {
        if !self.enabled {
            return;
        }
        let stats = PlayStats::after_play(self.stats(track.id), at, resumed);
        let event = PlayEvent {
            played_at_ms: Some(at),
            first_local_play_ms: Some(stats.first_local_play_ms),
            local_plays: stats.local_plays,
            heard_seconds: stats.heard_seconds,
            track,
        };
        self.merge(vec![event], false);
    }
    pub fn credit(&mut self, song: u64, seconds: i32) -> Option<i64> {
        if !self.enabled || seconds <= 0 {
            return None;
        }
        let p = self.plays.iter_mut().find(|p| p.track.id == song)?;
        p.heard_seconds = p.heard_seconds.saturating_add(seconds.into());
        Some(p.heard_seconds)
    }
}

fn read<T: DeserializeOwned>(path: &Path) -> io::Result<Option<T>> {
    let data = match fs::read(path) {
        Ok(data) => data,
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
        Err(e) => return Err(e),
    };
    Ok(serde_json::from_slice(&data).ok())
}
pub(crate) fn atomic<T: Serialize>(path: &Path, data: &T) -> io::Result<()> {
    write_atomic(path, |writer| {
        serde_json::to_writer(writer, data)?;
        Ok(())
    })
}
pub(crate) fn atomic_bytes(path: &Path, bytes: &[u8]) -> io::Result<()> {
    write_atomic(path, |writer| writer.write_all(bytes))
}
fn write_atomic(
    path: &Path,
    write: impl FnOnce(&mut dyn Write) -> io::Result<()>,
) -> io::Result<()> {
    let dir = path.parent().unwrap_or(Path::new("."));
    fs::create_dir_all(dir)?;
    let temp = path.with_extension(format!("{:032x}.tmp", fastrand::u128(..)));
    let file = fs::File::create_new(&temp)?;
    let result = (|| {
        let mut w = io::BufWriter::new(file);
        write(&mut w)?;
        w.flush()?;
        drop(w);
        fs::rename(&temp, path)
    })();
    if result.is_err() {
        let _ = fs::remove_file(temp);
    }
    result
}
pub struct Store {
    dir: PathBuf,
    current: Option<(String, String)>,
}
impl Store {
    pub fn new(dir: PathBuf) -> Self {
        Self { dir, current: None }
    }
    fn path(&self, owner: &str, kind: &str) -> io::Result<PathBuf> {
        if owner.is_empty()
            || owner.contains(['/', '\\', '\0', ':'])
            || owner == ".."
            || owner == "."
        {
            return Err(io::ErrorKind::InvalidInput.into());
        }
        Ok(self.dir.join(format!("{owner}.{kind}")))
    }
    /// Flutter keeps file paths and occurrence metadata on queue entries.
    /// Both adapters use this same protocol for ordering writes and recovery.
    pub fn load_snapshot<Q: DeserializeOwned, C: DeserializeOwned>(
        &self,
        owner: &str,
    ) -> io::Result<Option<QueueSnapshot<Q, C>>> {
        let Some(mut file) = read::<QueueSnapshot<Q, C>>(&self.path(owner, "queue")?)? else {
            return Ok(None);
        };
        if let Some(cursor) = read::<PositionFile<C>>(&self.path(owner, "position")?)
            .ok()
            .flatten()
            .filter(|v| v.revision == file.revision)
        {
            file.head = cursor.head;
        }
        Ok(Some(file))
    }
    pub fn replace_queue<Q: Serialize, C: Serialize>(
        &self,
        owner: &str,
        queue: Q,
        head: C,
    ) -> io::Result<String> {
        let snapshot = QueueSnapshot {
            revision: format!("{:032x}", fastrand::u128(..)),
            queue,
            head,
        };
        atomic(&self.path(owner, "queue")?, &snapshot)?;
        Ok(snapshot.revision)
    }
    pub fn save_cursor<C: Serialize>(
        &self,
        owner: &str,
        revision: &str,
        head: C,
    ) -> io::Result<()> {
        let queue = self.path(owner, "queue")?;
        let position = self.path(owner, "position")?;
        if !queue.try_exists()? {
            return Err(io::ErrorKind::NotFound.into());
        }
        // A late writer must not overwrite the newer queue's saved position.
        // Only inspect the large queue file when two revisions compete.
        #[derive(Deserialize)]
        struct Revision {
            revision: String,
        }
        if read::<Revision>(&position)?.is_some_and(|old| old.revision != revision)
            && !read::<Revision>(&queue)?.is_some_and(|current| current.revision == revision)
        {
            return Ok(());
        }
        atomic(
            &position,
            &PositionFile {
                revision: revision.to_owned(),
                head,
            },
        )
    }
    pub fn load(&mut self, owner: &str) -> io::Result<Option<Checkpoint>> {
        self.current = None;
        let Some(snapshot) = self.load_snapshot(owner)? else {
            return Ok(None);
        };
        self.current = Some((owner.into(), snapshot.revision));
        Ok(Some(Checkpoint {
            queue: snapshot.queue,
            head: snapshot.head,
        }))
    }
    pub fn save(&mut self, owner: &str, queue: Option<QueueData>, head: Cursor) -> io::Result<()> {
        if let Some(queue) = queue {
            let revision = self.replace_queue(owner, queue, head)?;
            self.current = Some((owner.into(), revision));
            Ok(())
        } else {
            let (_, revision) = self
                .current
                .as_ref()
                .filter(|(id, _)| id == owner)
                .ok_or(io::ErrorKind::InvalidInput)?;
            self.save_cursor(owner, revision, head)
        }
    }
    pub fn clear(&mut self, owner: &str) -> io::Result<()> {
        if self.current.as_ref().is_some_and(|(id, _)| id == owner) {
            self.current = None
        }
        for kind in ["queue", "position"] {
            if let Err(e) = fs::remove_file(self.path(owner, kind)?) {
                if e.kind() != io::ErrorKind::NotFound {
                    return Err(e);
                }
            }
        }
        Ok(())
    }
    pub fn history(&self, owner: &str) -> io::Result<Journal> {
        Ok(read(&self.path(owner, "history")?)?.unwrap_or_default())
    }
    pub fn save_history(&self, owner: &str, data: Journal) -> io::Result<()> {
        atomic(&self.path(owner, "history")?, &data)
    }
    pub fn receipts(&self, owner: &str) -> io::Result<HashMap<String, i64>> {
        Ok(read(&self.path(owner, "receipts")?)?.unwrap_or_default())
    }
    pub fn save_receipts(&self, owner: &str, data: HashMap<String, i64>) -> io::Result<()> {
        atomic(&self.path(owner, "receipts")?, &data)
    }
}
