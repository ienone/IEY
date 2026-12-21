//! The queue payload belongs to Flutter. Store owns atomic replacement,
//! revision matching and recovery for both desktop and Android.
use crate::BridgeError;
use iey_core::storage::Store;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{io, path::PathBuf};

#[derive(Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Action {
    Read,
    Replace { queue: Vec<Value>, head: Head },
    Move { revision: String, head: Head },
    Forget,
}

#[derive(Deserialize, Serialize)]
pub struct Head {
    index: u32,
    position: u64,
    mode: u8,
    fetched: Option<u32>,
    source: Option<Value>,
}

fn apply(mut store: Store, owner: &str, action: Action) -> io::Result<Value> {
    match action {
        Action::Read => {
            Ok(store
                .load_snapshot::<Vec<Value>, Head>(owner)?
                .map_or(Value::Null, |snapshot| {
                    json!({
                        "revision": snapshot.revision,
                        "queue": snapshot.queue,
                        "head": snapshot.head,
                    })
                }))
        }
        Action::Replace { queue, head } => {
            Ok(Value::String(store.replace_queue(owner, queue, head)?))
        }
        Action::Move { revision, head } => {
            store.save_cursor(owner, &revision, head)?;
            Ok(Value::Null)
        }
        Action::Forget => {
            store.clear(owner)?;
            Ok(Value::Null)
        }
    }
}

pub fn execute(directory: PathBuf, owner: &str, action: Action) -> Result<Value, BridgeError> {
    static CHECKPOINT: std::sync::Mutex<()> = std::sync::Mutex::new(());
    let _guard = CHECKPOINT.lock().unwrap_or_else(|e| e.into_inner());
    apply(Store::new(directory.join("playback")), owner, action)
        .map_err(|e| BridgeError::io(&e, "无法读写播放记录"))
}
