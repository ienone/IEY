use crate::{Command, Completion, LocalSong, PlaybackMode, TrackEnd};
use iey_core::{storage::Checkpoint, timeline::Order, transport::TransportEvent};
#[derive(Default, uniffi::Object)]
pub struct SessionPlayer(std::sync::Mutex<iey_core::player::Player>);
#[uniffi::export]
impl SessionPlayer {
    #[uniffi::constructor]
    pub fn new() -> std::sync::Arc<Self> {
        Default::default()
    }
    pub fn start(
        &self,
        tracks: Vec<LocalSong>,
        slot: i32,
        source: Option<String>,
        mode: PlaybackMode,
        playlist_order: Option<Vec<u64>>,
    ) -> Option<TransportEvent> {
        self.0
            .lock()
            .unwrap()
            .start(tracks, slot, source, mode, playlist_order)
    }
    pub fn select(&self, slot: i32) -> Option<TransportEvent> {
        self.0.lock().unwrap().select(slot)
    }
    pub fn stop(&self) -> TransportEvent {
        self.0.lock().unwrap().stop()
    }
    pub fn generation(&self) -> u64 {
        self.0.lock().unwrap().generation()
    }
    pub fn load(&self, checkpoint: Checkpoint, mode: PlaybackMode) -> Option<TransportEvent> {
        self.0.lock().unwrap().load(checkpoint, mode)
    }
    pub fn order(&self) -> Order {
        self.0.lock().unwrap().order()
    }
    pub fn change_mode(&self, mode: PlaybackMode) {
        self.0.lock().unwrap().change_mode(mode)
    }
    pub fn enqueue(&self, song: LocalSong, next: bool) -> bool {
        self.0.lock().unwrap().enqueue(song, next)
    }
    pub fn move_pending(&self, from: i32, to: i32) -> bool {
        self.0.lock().unwrap().move_pending(from, to)
    }
    pub fn remove(&self, at: i32) -> Option<i64> {
        self.0.lock().unwrap().remove(at)
    }
    pub fn undo(&self, key: i64) -> bool {
        self.0.lock().unwrap().undo(key)
    }
    pub fn clear_pending(&self) -> bool {
        self.0.lock().unwrap().clear_pending()
    }
    pub fn append(
        &self,
        generation: u64,
        offset: i32,
        batch: Vec<LocalSong>,
        remaining: Option<Vec<u64>>,
    ) -> bool {
        self.0
            .lock()
            .unwrap()
            .append(generation, offset, batch, remaining)
    }
    pub fn step(&self, delta: i32) -> Option<TransportEvent> {
        self.0.lock().unwrap().step(delta)
    }
    pub fn command(
        &self,
        command: Command,
        seek: Option<i64>,
        room_playing: bool,
    ) -> Option<TransportEvent> {
        self.0.lock().unwrap().command(command, seek, room_playing)
    }
    pub fn sample(&self, selection: u64, position: i64) -> bool {
        self.0.lock().unwrap().sample(selection, position)
    }
    pub fn finish(&self, selection: u64, end: TrackEnd) -> Option<Completion> {
        self.0.lock().unwrap().finish(selection, end)
    }
    pub fn event(&self) -> TransportEvent {
        self.0.lock().unwrap().event()
    }
    pub fn checkpoint(&self) -> Option<Checkpoint> {
        self.0.lock().unwrap().checkpoint()
    }
    pub fn current(&self) -> Option<LocalSong> {
        self.0.lock().unwrap().current().cloned()
    }
}
