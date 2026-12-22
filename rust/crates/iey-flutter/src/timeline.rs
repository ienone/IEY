//! Each player owns one core timeline. Only occurrence keys and track identifiers
//! cross this boundary. A drag returns a single move.
use crate::JsonResult;
use iey_core::{
    history::HeardTime,
    playback::{restart, PlaybackMode, TrackEnd},
    timeline::{Entry, Order, Timeline},
};
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{LazyLock, Mutex};

#[derive(Default)]
struct Session {
    queue: Timeline,
    heard: HeardTime,
}

static SESSIONS: LazyLock<Mutex<HashMap<i64, Session>>> = LazyLock::new(Default::default);

// Called alongside the decoder clock. Never allocate a queue for a stale tick.
#[no_mangle]
pub extern "C" fn iey_heard(
    session: i64,
    selection: i32,
    owner: u64,
    position: i64,
    playing: bool,
    jumped: bool,
) -> u32 {
    std::panic::catch_unwind(|| {
        let Ok(mut sessions) = SESSIONS.lock() else {
            return 0;
        };
        let Some(s) = sessions.get_mut(&session) else {
            return 0;
        };
        if jumped {
            s.heard.discontinuity();
        }
        s.heard
            .sample(selection, (owner > 0).then_some(owner), position, playing)
    })
    .unwrap_or(0)
}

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
    Finish {
        selection: i32,
        owner: Option<u64>,
        sync: bool,
        trial: bool,
        source: Option<String>,
        after_song: bool,
        room: bool,
    },
    Restart {
        after_song: bool,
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
    let Session { queue: q, heard } = sessions.entry(session).or_default();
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
        Finish {
            selection,
            owner,
            sync,
            trial,
            source,
            after_song,
            room,
        } => {
            let song = q.current().ok_or("播放队列为空")?.song;
            let end = TrackEnd {
                song,
                owner,
                seconds: heard.finish(selection, owner),
                sync,
                trial,
                source,
                timer_song: after_song.then_some(song),
                remaining_ns: None,
                room,
                radio: q.is_radio(),
                mode: q.mode(),
                has_next: q.has_next(),
            };
            json!(end.complete())
        }
        Restart { after_song } => json!(restart(after_song, q.has_next(), q.is_radio(), q.mode())),
        Clear => q.clear_pending(None).map_or(Value::Null, order),
        Dispose => unreachable!(),
    })
}
