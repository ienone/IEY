use iey_core::receipts::Receipts;
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::HashMap;

#[derive(Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Action {
    Update {
        raw: HashMap<String, i32>,
    },
    Contact {
        id: u64,
        through: i64,
        hide: bool,
        last_time: Option<i64>,
        last_count: i32,
    },
    Tab {
        tab: String,
    },
    All {
        now: i64,
    },
}

#[derive(Deserialize)]
pub struct Snapshot {
    marks: HashMap<String, i64>,
    counts: HashMap<String, i32>,
    action: Action,
}

// Identical tab keys and read-through semantics to the UniFFI client. This
// dispatch is entirely in-memory, so successive taps never race an async write.
pub fn apply(snapshot: Snapshot) -> Value {
    let mut state = Receipts {
        marks: snapshot.marks,
        counts: snapshot.counts,
    };
    match snapshot.action {
        Action::Update { raw } => state.update(raw),
        Action::Contact {
            id,
            through,
            hide,
            last_time,
            last_count,
        } => state.read_contact(id, through, hide, last_time, last_count),
        Action::Tab { tab } => state.read_tab(tab),
        Action::All { now } => state.read_all(
            now,
            ["Private", "Comments", "Mentions", "Notices"]
                .into_iter()
                .map(String::from)
                .collect(),
        ),
    }
    json!({"marks":state.marks,"counts":state.counts})
}
