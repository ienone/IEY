use crate::PlaybackMode;
use iey_core::timeline::{Entry, Order, RowMove};
#[uniffi::remote(Record)]
struct Entry {
    key: i64,
    song: u64,
}
#[uniffi::remote(Record)]
struct Order {
    keys: Vec<i64>,
    original: Option<Vec<i64>>,
    slot: i32,
}
#[uniffi::remote(Record)]
struct RowMove {
    start: i32,
    original_from: i32,
    original_to: i32,
}
#[derive(Default, uniffi::Object)]
pub struct PlaybackQueue(std::sync::Mutex<iey_core::timeline::Timeline>);
#[uniffi::export]
impl PlaybackQueue {
    #[uniffi::constructor]
    pub fn new() -> std::sync::Arc<Self> {
        Default::default()
    }
    pub fn order(&self) -> Order {
        self.0.lock().unwrap().order()
    }
    pub fn replace(
        &self,
        rows: Vec<Entry>,
        slot: i32,
        mode: PlaybackMode,
        radio: bool,
        original: Option<Vec<i32>>,
        manual: Vec<u64>,
    ) -> Order {
        self.0
            .lock()
            .unwrap()
            .replace(rows, slot, mode, radio, original, manual)
    }
    pub fn change_mode(&self, mode: PlaybackMode) -> Order {
        self.0.lock().unwrap().change_mode(mode)
    }
    pub fn select(&self, slot: i32) -> bool {
        self.0.lock().unwrap().select(slot)
    }
    pub fn step(&self, delta: i32) -> i32 {
        self.0.lock().unwrap().step(delta)
    }
    pub fn append(&self, batch: Vec<Entry>) -> Order {
        self.0.lock().unwrap().append(batch)
    }
    pub fn enqueue(&self, entry: Entry, next: bool, detached: Option<Entry>) -> Option<Order> {
        self.0.lock().unwrap().enqueue(entry, next, detached)
    }
    pub fn clear_pending(&self, detached: Option<Entry>) -> Option<Order> {
        self.0.lock().unwrap().clear_pending(detached)
    }
    pub fn remove(&self, at: i32) -> Option<Order> {
        self.0.lock().unwrap().remove(at)
    }
    pub fn undo(&self, key: i64) -> Option<Order> {
        self.0.lock().unwrap().undo(key)
    }
    pub fn move_pending(&self, from: i32, to: i32) -> Option<RowMove> {
        self.0.lock().unwrap().move_pending(from, to)
    }
}
