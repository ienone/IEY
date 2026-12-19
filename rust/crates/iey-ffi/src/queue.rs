use crate::{QueueRestore, ResumePoint};
use iey_core::queue;

#[uniffi::export]
pub fn shuffled_slots(size: i32, current: i32) -> Vec<i32> {
    queue::shuffled_slots(size, current)
}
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
pub fn insertion_slot(size: i32, anchor: i32, next: bool, in_order: bool) -> i32 {
    queue::insertion_slot(size, anchor, next, in_order)
}
#[uniffi::export]
pub fn original_target(from: i32, target: i32, moving_forward: bool) -> i32 {
    queue::original_target(from, target, moving_forward)
}
#[uniffi::export]
pub fn resume_point(position: i64, duration: i64) -> ResumePoint {
    queue::resume_point(position, duration)
}
