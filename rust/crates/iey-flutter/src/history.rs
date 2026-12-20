//! History policy is shared with Android. Only timestamps, track IDs and
//! the active row's counts cross the bridge. No paths or catalog metadata.
use iey_core::{history::recent_order, search_history, storage::PlayStats};
use serde::Deserialize;
use serde_json::{json, Value};

#[derive(Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Action {
    Search {
        terms: Vec<String>,
        query: Option<String>,
    },
    Order {
        ids: Vec<u64>,
        times: Vec<i64>,
    },
    Record {
        at: i64,
        resumed: bool,
        previous: Option<PlayStats>,
    },
}

pub fn execute(action: Action) -> Value {
    match action {
        Action::Search { terms, query } => json!(search_history(terms, query)),
        Action::Order { ids, times } => json!(recent_order(&ids, &times)),
        Action::Record {
            at,
            resumed,
            previous,
        } => json!(PlayStats::after_play(previous, at, resumed)),
    }
}
