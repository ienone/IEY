use crate::PlaybackMode;
use iey_core::timeline::{Entry, Order};
use std::panic::catch_unwind;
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
// The JVM client sends a command on every drag step. Use scalar calls on the
// same Timeline to avoid allocating UniFFI object guards and records per step.
// Weak handles expire with the owning UniFFI object. No client supplies pointers.
use iey_core::timeline::Timeline;
use std::collections::HashMap;
use std::sync::{
    atomic::{AtomicI64, Ordering},
    Arc, LazyLock, Mutex, Weak,
};
static QUEUES: LazyLock<Mutex<HashMap<i64, Weak<PlaybackQueue>>>> = LazyLock::new(Mutex::default);
static NEXT: AtomicI64 = AtomicI64::new(1);
#[derive(uniffi::Object)]
pub struct PlaybackQueue(Mutex<Timeline>, i64);
impl Drop for PlaybackQueue {
    fn drop(&mut self) {
        if let Ok(mut queues) = QUEUES.lock() {
            queues.remove(&self.1);
        }
    }
}
fn find(id: i64) -> Option<Arc<PlaybackQueue>> {
    QUEUES.lock().ok()?.get(&id)?.upgrade()
}
// The two signed positions refer to the original pre-shuffle order. -1/-1
// means no original order. No valid source index can set the high bit alone.
#[no_mangle]
pub extern "C" fn iey_queue_move(id: i64, from: i32, to: i32) -> i64 {
    catch_unwind(|| {
        let queue = find(id)?;
        let plan = queue.0.lock().ok()?.move_pending(from, to)?;
        Some(((plan.original_from as i64) << 32) | i64::from(plan.original_to as u32))
    })
    .ok()
    .flatten()
    .unwrap_or(i64::MIN)
}
#[uniffi::export]
impl PlaybackQueue {
    #[uniffi::constructor]
    pub fn new() -> Result<Arc<Self>, crate::BridgeError> {
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        let queue = Arc::new(Self(Mutex::default(), id));
        crate::state(&QUEUES)?.insert(id, Arc::downgrade(&queue));
        Ok(queue)
    }
    pub fn handle(&self) -> i64 {
        self.1
    }
    pub fn replace(
        &self,
        rows: Vec<Entry>,
        slot: i32,
        mode: PlaybackMode,
        radio: bool,
        original: Option<Vec<i32>>,
        manual: Vec<u64>,
    ) -> Result<Order, crate::BridgeError> {
        Ok(crate::state(&self.0)?.replace(rows, slot, mode, radio, original, manual))
    }
    pub fn change_mode(&self, mode: PlaybackMode) -> Result<Order, crate::BridgeError> {
        Ok(crate::state(&self.0)?.change_mode(mode))
    }
    pub fn select(&self, slot: i32) -> Result<bool, crate::BridgeError> {
        Ok(crate::state(&self.0)?.select(slot))
    }
    pub fn step(&self, delta: i32) -> Result<i32, crate::BridgeError> {
        Ok(crate::state(&self.0)?.step(delta))
    }
    pub fn append(&self, batch: Vec<Entry>) -> Result<Order, crate::BridgeError> {
        Ok(crate::state(&self.0)?.append(batch))
    }
    pub fn enqueue(
        &self,
        entry: Entry,
        next: bool,
        detached: Option<Entry>,
    ) -> Result<Option<Order>, crate::BridgeError> {
        Ok(crate::state(&self.0)?.enqueue(entry, next, detached))
    }
    pub fn clear_pending(
        &self,
        detached: Option<Entry>,
    ) -> Result<Option<Order>, crate::BridgeError> {
        Ok(crate::state(&self.0)?.clear_pending(detached))
    }
    pub fn remove(&self, at: i32) -> Result<Option<Order>, crate::BridgeError> {
        Ok(crate::state(&self.0)?.remove(at))
    }
    pub fn undo(&self, key: i64) -> Result<Option<Order>, crate::BridgeError> {
        Ok(crate::state(&self.0)?.undo(key))
    }
}
