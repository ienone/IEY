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

#[test]
fn desktop_completion_uses_the_core_clock_and_transport_policy() {
    const SESSION: i64 = 31;
    execute(
        SESSION,
        Action::Replace {
            rows: vec![(1, Song::Online(100)), (2, Song::File("/a".into()))],
            slot: 0,
            mode: 3,
            radio: false,
            original: None,
            manual: vec![],
        },
    )
    .unwrap();
    let finish = |selection, after_song| Action::Finish {
        selection,
        owner: Some(42),
        sync: true,
        trial: false,
        source: Some("album/7".into()),
        after_song,
        room: false,
    };
    assert_eq!(iey_heard(SESSION, 5, 42, 100, true, false), 0);
    assert_eq!(iey_heard(SESSION, 5, 42, 1300, true, true), 0);
    assert_eq!(iey_heard(SESSION, 5, 42, 2700, false, false), 1400);
    let first = execute(SESSION, finish(5, true)).unwrap();
    assert_eq!(first["action"], "stopTimer");
    assert_eq!(
        first["report"],
        json!({"song":100, "seconds":1, "owner":42, "source":7})
    );
    assert_eq!(
        execute(SESSION, Action::Restart { after_song: true }).unwrap(),
        "next"
    );
    execute(SESSION, Action::Step { delta: 1 }).unwrap();
    iey_heard(SESSION, 6, 42, 0, true, false);
    iey_heard(SESSION, 6, 42, 1500, false, false);
    let last = execute(SESSION, finish(6, false)).unwrap();
    assert_eq!(last["action"], "stop");
    assert!(last["report"].is_null());
    execute(SESSION, Action::Dispose).unwrap();
    assert_eq!(iey_heard(SESSION, 6, 42, 1800, false, false), 0);
}
