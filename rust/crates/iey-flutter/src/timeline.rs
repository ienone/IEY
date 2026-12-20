//! Each player owns one core timeline. Only occurrence keys and track identifiers
//! cross this boundary. A drag returns a single move.
use crate::JsonResult;
use iey_core::{
    playback::PlaybackMode,
    timeline::{Entry, Order, Timeline},
};
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{LazyLock, Mutex};

static SESSIONS: LazyLock<Mutex<HashMap<i64, Timeline>>> = LazyLock::new(Default::default);

#[derive(Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Action {
    Replace {
        rows: Vec<(i64, Song)>,
        slot: i32,
        mode: i32,
        radio: bool,
        original: Option<Vec<i32>>,
        manual: Vec<Song>,
    },
    Mode {
        mode: i32,
    },
    Append {
        rows: Vec<(i64, Song)>,
    },
    Enqueue {
        row: (i64, Song),
        next: bool,
    },
    Select {
        slot: i32,
    },
    Step {
        delta: i32,
    },
    Move {
        from: i32,
        to: i32,
    },
    Remove {
        at: i32,
    },
    Undo {
        key: i64,
    },
    Clear,
    Dispose,
}

fn mode(value: i32) -> Result<PlaybackMode, &'static str> {
    match value {
        0 => Ok(PlaybackMode::ListLoop),
        1 => Ok(PlaybackMode::RepeatTrack),
        2 => Ok(PlaybackMode::Shuffle),
        3 => Ok(PlaybackMode::InOrder),
        _ => Err("未知播放模式"),
    }
}

#[derive(Deserialize)]
#[serde(untagged)]
pub enum Song {
    Online(u64),
    File(String),
}
impl Song {
    fn id(self) -> u64 {
        match self {
            Self::Online(id) => id,
            Self::File(path) => iey_core::library::device_id(&path),
        }
    }
}

fn entry((key, song): (i64, Song)) -> Entry {
    Entry {
        key,
        song: song.id(),
    }
}
fn order(o: Order) -> Value {
    json!({"keys":o.keys, "original":o.original, "slot":o.slot})
}

pub fn execute(session: i64, action: Action) -> JsonResult {
    use Action::*;
    let mut sessions = SESSIONS.lock().map_err(|_| "播放队列不可用")?;
    if matches!(action, Dispose) {
        sessions.remove(&session);
        return Ok(Value::Null);
    }
    let q = sessions.entry(session).or_default();
    Ok(match action {
        Replace {
            rows,
            slot,
            mode: m,
            radio,
            original,
            manual,
        } => order(q.replace(
            rows.into_iter().map(entry).collect(),
            slot,
            mode(m)?,
            radio,
            original,
            manual.into_iter().map(Song::id).collect(),
        )),
        Mode { mode: m } => order(q.change_mode(mode(m)?)),
        Append { rows } => order(q.append(rows.into_iter().map(entry).collect())),
        Enqueue { row, next } => q.enqueue(entry(row), next, None).map_or(Value::Null, order),
        Select { slot } => json!(q.select(slot)),
        Step { delta } => json!(q.step(delta)),
        Move { from, to } => q.move_pending(from, to).map_or(Value::Null, |m| {
            json!([m.start, m.original_from, m.original_to])
        }),
        Remove { at } => q.remove(at).map_or(Value::Null, order),
        Undo { key } => q.undo(key).map_or(Value::Null, order),
        Clear => q.clear_pending(None).map_or(Value::Null, order),
        Dispose => unreachable!(),
    })
}

#[test]
fn local_ids_are_distinct_and_restored_manual_entries_stay_unique() {
    use iey_core::library::{import_slots, is_device};
    let path = "/music/第一首.flac";
    let file = || Song::File(path.into());
    let other = || Song::File("/music/第二首.mp3".into());
    let slot = import_slots(vec![path.into()]).pop().unwrap();
    assert!(is_device(slot.id));
    assert_eq!(entry((1, file())).song, slot.id);
    assert_ne!(entry((1, file())).song, entry((2, other())).song);
    assert_eq!(entry((1, Song::Online(123))).song, 123);
    execute(
        1,
        Action::Replace {
            rows: vec![(1, Song::Online(123)), (2, file())],
            slot: 0,
            mode: 0,
            radio: false,
            original: None,
            manual: vec![file()],
        },
    )
    .unwrap();
    let result = execute(
        1,
        Action::Append {
            rows: vec![(3, file()), (4, other())],
        },
    )
    .unwrap();
    assert_eq!(result["keys"], json!([1, 2, 4]));
    execute(1, Action::Dispose).unwrap();
}
