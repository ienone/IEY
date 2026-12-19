//! A headless playback session. Clients provide track metadata on insertion, then
//! operate on occurrence keys. No rendering, audio device, or network is required.
use crate::{
    intent::Command,
    library::LocalSong,
    playback::{Completion, PlaybackMode, TrackEnd, TransportAction},
    queue::{restore_queue, resume_point},
    storage::{Checkpoint, Cursor, QueueData},
    timeline::{Entry, Timeline},
    transport::{Transport, TransportEvent},
};
use std::collections::HashMap;

#[derive(Default)]
pub struct Player {
    timeline: Timeline,
    transport: Transport,
    entries: HashMap<i64, (LocalSong, i32)>,
    next: i64,
    removed: Option<i64>,
    source: Option<String>,
    fetched: i32,
    manual: Vec<u64>,
    remaining: Option<Vec<u64>>,
    position: i64,
    mode: Option<PlaybackMode>,
    ended: bool,
    stopped_by_timer: bool,
    generation: u64,
}
impl Player {
    pub fn start(
        &mut self,
        tracks: Vec<LocalSong>,
        slot: i32,
        source: Option<String>,
        mode: PlaybackMode,
        playlist_order: Option<Vec<u64>>,
    ) -> Option<TransportEvent> {
        let id = tracks.get(slot as usize)?.id;
        let head = Cursor {
            song_id: id,
            position_ms: 0,
            queue_index: slot,
        };
        let queue = QueueData {
            fetched: tracks.len() as i32,
            tracks,
            original_ids: None,
            original_slots: None,
            source_positions: None,
            manual_ids: vec![],
            source,
            playlist_order,
        };
        self.load(Checkpoint { queue, head }, mode)?;
        self.command(Command::Play, None, false)
    }
    pub fn generation(&self) -> u64 {
        self.generation
    }
    pub fn select(&mut self, slot: i32) -> Option<TransportEvent> {
        if !self.timeline.select(slot) {
            return None;
        }
        self.command(Command::Play, None, false)
    }
    pub fn stop(&mut self) -> TransportEvent {
        self.transport.stop()
    }
    pub fn load(&mut self, checkpoint: Checkpoint, mode: PlaybackMode) -> Option<TransportEvent> {
        let Checkpoint { queue, head } = checkpoint;
        let radio = queue.source.as_deref() == Some("fm");
        let restore = restore_queue(
            queue.tracks.iter().map(|s| s.id).collect(),
            head.song_id,
            head.queue_index,
            radio,
            queue.original_slots,
            queue.original_ids,
        )?;
        let at = resume_point(
            head.position_ms,
            queue.tracks[restore.slot as usize].duration_ms,
        );
        let len = queue.tracks.len();
        let mut positions = vec![0; len];
        let source_positions = queue.source_positions.filter(|v| v.len() == len);
        for i in 0..len {
            let key = restore.originals.as_ref().map_or(i, |v| v[i] as usize);
            positions[key] = source_positions.as_ref().map_or(i as i32, |p| p[i]);
        }
        self.generation = self.generation.wrapping_add(1);
        self.ended = at.ended;
        self.stopped_by_timer = false;
        self.entries.clear();
        self.removed = None;
        let rows = queue
            .tracks
            .into_iter()
            .zip(positions)
            .map(|(song, source)| self.entry(song, source))
            .collect();
        self.timeline.replace(
            rows,
            restore.slot,
            mode,
            radio,
            restore.originals,
            queue.manual_ids.clone(),
        );
        self.mode = Some(mode);
        self.fetched = queue.fetched;
        self.remaining = queue.playlist_order;
        self.manual = queue.manual_ids;
        self.source = queue.source.map(|id| {
            if id == "profile-week" {
                "stats/week".into()
            } else {
                id
            }
        });
        self.position = at.position;
        // A restore is always paused, including a queue that had reached its end.
        Some(self.transport.adopt(
            Some(crate::intent::Intent {
                song: head.song_id,
                playing: false,
                seek_ms: Some(self.position),
                seek_version: 0,
            }),
            true,
        ))
    }
    fn entry(&mut self, song: LocalSong, source: i32) -> Entry {
        let entry = Entry {
            key: self.next,
            song: song.id,
        };
        self.next += 1;
        self.entries.insert(entry.key, (song, source));
        entry
    }
    pub fn order(&self) -> crate::timeline::Order {
        self.timeline.order()
    }
    fn forget_removed(&mut self) {
        if let Some(key) = self.removed.take() {
            self.entries.remove(&key);
        }
    }
    pub fn change_mode(&mut self, mode: PlaybackMode) {
        if self.mode != Some(mode) {
            self.forget_removed();
        }
        self.mode = Some(mode);
        self.timeline.change_mode(mode);
    }
    pub fn enqueue(&mut self, song: LocalSong, next: bool) -> bool {
        let entry = self.entry(song, -1);
        let was_empty = self.timeline.current().is_none();
        let Some(order) = self.timeline.enqueue(entry, next, None) else {
            self.entries.remove(&entry.key);
            return false;
        };
        if self.source.as_deref() == Some("fm") {
            self.source = None;
        }
        if !order.keys.contains(&entry.key) {
            self.entries.remove(&entry.key);
        } else if self
            .source
            .as_deref()
            .is_some_and(|s| s.starts_with("playlist/"))
        {
            self.manual.push(entry.song)
        }
        self.forget_removed();
        if was_empty {
            self.position = 0
        }
        true
    }
    pub fn move_pending(&mut self, from: i32, to: i32) -> bool {
        let moved = self.timeline.move_pending(from, to).is_some();
        if moved {
            self.forget_removed()
        }
        moved
    }
    pub fn remove(&mut self, at: i32) -> Option<i64> {
        let key = self.timeline.pending_entry(at)?.key;
        self.timeline.remove(at)?;
        self.forget_removed();
        self.removed = Some(key);
        Some(key)
    }
    pub fn undo(&mut self, key: i64) -> bool {
        if self.removed != Some(key) || self.timeline.undo(key).is_none() {
            return false;
        }
        self.removed = None;
        true
    }
    pub fn clear_pending(&mut self) -> bool {
        let Some(order) = self.timeline.clear_pending(None) else {
            return false;
        };
        let keep: std::collections::HashSet<_> = order.keys.into_iter().collect();
        self.entries.retain(|k, _| keep.contains(k));
        self.removed = None;
        self.source = None;
        self.remaining = None;
        self.fetched = 0;
        self.manual.clear();
        self.generation = self.generation.wrapping_add(1);
        true
    }
    pub fn append(
        &mut self,
        generation: u64,
        offset: i32,
        batch: Vec<LocalSong>,
        remaining: Option<Vec<u64>>,
    ) -> bool {
        if self.generation != generation
            || offset != self.fetched
            || batch.is_empty()
            || !self
                .source
                .as_deref()
                .is_some_and(|id| id.starts_with("playlist/"))
        {
            return false;
        }
        let Some(next) = offset.checked_add(batch.len() as i32) else {
            return false;
        };
        let mut entries = Vec::new();
        for (i, song) in batch.into_iter().enumerate() {
            if !self.manual.contains(&song.id) {
                entries.push(self.entry(song, offset + i as i32));
            }
        }
        self.timeline.append(entries);
        self.fetched = next;
        self.remaining = remaining;
        true
    }
    pub fn current(&self) -> Option<&LocalSong> {
        self.entries
            .get(&self.timeline.current()?.key)
            .map(|e| &e.0)
    }
    pub fn step(&mut self, delta: i32) -> Option<TransportEvent> {
        if self.timeline.step(delta) < 0 {
            return None;
        }
        self.command(Command::Play, Some(0), false)
    }
    pub fn command(
        &mut self,
        command: Command,
        seek: Option<i64>,
        room_playing: bool,
    ) -> Option<TransportEvent> {
        if self.ended && command == Command::Toggle {
            match crate::playback::restart(
                self.stopped_by_timer,
                self.timeline.has_next(),
                self.source.as_deref() == Some("fm"),
                self.mode.unwrap_or(PlaybackMode::ListLoop),
            ) {
                TransportAction::Next => return self.step(1),
                TransportAction::Replay => return self.command(Command::Play, Some(0), false),
                _ => return None,
            }
        }
        if matches!(command, Command::Play | Command::Seek | Command::FollowRoom) {
            self.ended = false;
            self.stopped_by_timer = false;
        }
        let song = self.current()?;
        let id = song.id;
        let target = seek.map(|v| resume_point(v, song.duration_ms).position);
        if let Some(at) = target {
            self.position = at
        }
        if command == Command::Play && target.is_none() {
            self.position = 0
        }
        Some(self.transport.send(command, id, target, room_playing))
    }
    pub fn sample(&mut self, selection: u64, position: i64) -> bool {
        if !self.transport.accepts(selection) {
            return false;
        }
        let Some(song) = self.current() else {
            return false;
        };
        self.position = resume_point(position, song.duration_ms).position;
        true
    }
    pub fn finish(&mut self, selection: u64, mut end: TrackEnd) -> Option<Completion> {
        if !self.transport.accepts(selection) || self.current()?.id != end.song {
            return None;
        }
        end.source = self.source.clone();
        end.mode = self.mode.unwrap_or(PlaybackMode::ListLoop);
        end.radio = self.source.as_deref() == Some("fm");
        end.has_next = self.timeline.has_next();
        let result = end.complete();
        match result.action {
            TransportAction::Next => {
                self.step(1)?;
            }
            TransportAction::Replay => {
                self.command(Command::Play, Some(0), false)?;
            }
            _ => {
                self.ended = result.action != TransportAction::FollowRoom;
                self.stopped_by_timer = result.action == TransportAction::StopTimer;
                if self.ended && !end.trial {
                    self.position = self.current()?.duration_ms.max(0);
                }
                self.transport.stop();
            }
        }
        Some(result)
    }
    pub fn event(&self) -> TransportEvent {
        self.transport.event()
    }
    pub fn checkpoint(&self) -> Option<Checkpoint> {
        let order = self.timeline.order();
        let by_key: HashMap<_, _> = order
            .keys
            .iter()
            .enumerate()
            .map(|(i, k)| (*k, i as i32))
            .collect();
        let original_slots = order
            .original
            .as_ref()
            .map(|o| o.iter().map(|k| by_key[k]).collect());
        let positions: Vec<_> = order
            .original
            .as_ref()
            .unwrap_or(&order.keys)
            .iter()
            .map(|k| self.entries[k].1)
            .collect();
        let source_positions =
            (!positions.iter().copied().eq(0..positions.len() as i32)).then_some(positions);
        let head = Cursor {
            song_id: self.current()?.id,
            queue_index: order.slot,
            position_ms: self.position,
        };
        let tracks = order
            .keys
            .iter()
            .map(|k| self.entries[k].0.clone())
            .collect();
        Some(Checkpoint {
            head,
            queue: QueueData {
                tracks,
                original_slots,
                source_positions,
                source: self.source.clone(),
                fetched: self.fetched,
                manual_ids: self.manual.clone(),
                playlist_order: self.remaining.clone(),
                original_ids: None,
            },
        })
    }
}
