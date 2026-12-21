use crate::PlaybackMode;
use iey_core::timeline::{Entry, Order, RowMove};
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
#[uniffi::remote(Record)]
struct RowMove {
    start: i32,
    original_from: i32,
    original_to: i32,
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
#[no_mangle]
pub extern "C" fn iey_queue_select(id: i64, slot: i32) -> i32 {
    catch_unwind(|| i32::from(find(id).is_some_and(|q| q.select(slot)))).unwrap_or(0)
}
#[no_mangle]
pub extern "C" fn iey_queue_step(id: i64, delta: i32) -> i32 {
    catch_unwind(|| find(id).map_or(-1, |q| q.step(delta))).unwrap_or(-1)
}
// The two signed positions refer to the original pre-shuffle order. -1/-1
// means no original order. No valid source index can set the high bit alone.
#[no_mangle]
pub extern "C" fn iey_queue_move(id: i64, from: i32, to: i32) -> i64 {
    catch_unwind(|| {
        let plan = find(id)?.move_pending(from, to)?;
        Some(((plan.original_from as i64) << 32) | i64::from(plan.original_to as u32))
    })
    .ok()
    .flatten()
    .unwrap_or(i64::MIN)
}
#[uniffi::export]
impl PlaybackQueue {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        let queue = Arc::new(Self(Mutex::default(), id));
        QUEUES.lock().unwrap().insert(id, Arc::downgrade(&queue));
        queue
    }
    pub fn handle(&self) -> i64 {
        self.1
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

#[test]
fn scalar_commands_share_the_queue_and_expire_with_its_owner() {
    let q = PlaybackQueue::new();
    let id = q.handle();
    q.replace(
        (0..4)
            .map(|key| Entry {
                key,
                song: key as u64 + 2,
            })
            .collect(),
        0,
        PlaybackMode::Shuffle,
        false,
        Some(vec![0, 1, 2, 3]),
        vec![],
    );
    assert_eq!(iey_queue_select(id, 1), 1);
    assert_eq!(iey_queue_step(id, -1), 0);
    let result = iey_queue_move(id, 0, 2);
    assert_eq!((result >> 32, result as i32), (1, 3));
    assert_eq!(q.order().keys, vec![0, 2, 3, 1]);
    drop(q);
    assert_eq!(iey_queue_step(id, 1), -1);
    assert_eq!(iey_queue_move(id, 0, 2), i64::MIN);
}

#[test]
fn a_poisoned_queue_returns_the_same_sentinels_as_an_expired_handle() {
    let queue = PlaybackQueue::new();
    let id = queue.handle();
    let _ = catch_unwind(|| {
        let _state = queue.0.lock().unwrap();
        panic!("interrupted update");
    });
    assert_eq!(iey_queue_select(id, 0), 0);
    assert_eq!(iey_queue_step(id, 1), -1);
    assert_eq!(iey_queue_move(id, 0, 1), i64::MIN);
}
