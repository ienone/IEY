use crate::Receipts;
use std::collections::HashMap;
#[uniffi::export]
pub fn received(mut state: Receipts, raw: HashMap<String, i32>) -> Receipts {
    state.update(raw);
    state
}
#[uniffi::export]
pub fn read_through(
    mut state: Receipts,
    id: u64,
    through: i64,
    hide: bool,
    last_time: Option<i64>,
    last_count: i32,
) -> Receipts {
    state.read_contact(id, through, hide, last_time, last_count);
    state
}
#[uniffi::export]
pub fn acknowledged(
    mut state: Receipts,
    tab: Option<String>,
    all_at: Option<i64>,
    tabs: Vec<String>,
) -> Receipts {
    if let Some(time) = all_at {
        state.read_all(time, tabs)
    } else if let Some(key) = tab {
        state.read_tab(key)
    }
    state
}
