//! Each player owns one core timeline. Only occurrence keys and song IDs cross
//! this boundary. In particular, a drag returns a move, not a new playlist.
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
        rows: Vec<(i64, i64)>,
        slot: i32,
        mode: i32,
        radio: bool,
        original: Option<Vec<i32>>,
        manual: Vec<i64>,
    },
    Mode {
        mode: i32,
    },
    Append {
        rows: Vec<(i64, i64)>,
    },
    Enqueue {
        row: (i64, i64),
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

fn song_id(id: i64) -> u64 {
    if id < 0 {
        iey_core::library::DEVICE_BASE + id.unsigned_abs() - 1
    } else {
        id as u64
    }
}

fn entry((key, song): (i64, i64)) -> Entry {
    // Negative IDs are local files, keyed by path in this playback session.
    Entry {
        key,
        song: song_id(song),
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
            manual.into_iter().map(song_id).collect(),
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
    use iey_core::library::is_device;
    assert!(is_device(entry((1, -1)).song));
    assert_ne!(entry((1, -1)).song, entry((2, -2)).song);
    assert_eq!(entry((1, 123)).song, 123);
    execute(
        1,
        Action::Replace {
            rows: vec![(1, 123), (2, -1)],
            slot: 0,
            mode: 0,
            radio: false,
            original: None,
            manual: vec![-1],
        },
    )
    .unwrap();
    let result = execute(
        1,
        Action::Append {
            rows: vec![(3, -1), (4, -2)],
        },
    )
    .unwrap();
    assert_eq!(result["keys"], json!([1, 2, 4]));
    execute(1, Action::Dispose).unwrap();
}
