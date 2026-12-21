use crate::{QueueRestore, ResumePoint};
use iey_core::queue;

#[uniffi::export]
pub fn skip_slot(size: i32, current: i32, delta: i32, radio: bool, in_order: bool) -> i32 {
    queue::skip_slot(size, current, delta, radio, in_order)
}
#[uniffi::export]
pub fn restore_queue(
    ids: Vec<u64>,
    song: u64,
    hint: i32,
    radio: bool,
    slots: Option<Vec<i32>>,
    legacy: Option<Vec<u64>>,
) -> Option<QueueRestore> {
    queue::restore_queue(ids, song, hint, radio, slots, legacy)
}
#[uniffi::export]
pub fn resume_point(position: i64, duration: i64) -> ResumePoint {
    queue::resume_point(position, duration)
}
