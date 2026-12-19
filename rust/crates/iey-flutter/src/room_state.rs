//! Synchronous policy used by Kotlin's RoomPolicy.jvm as well. Network requests
//! run separately, so a local playback command can invalidate a pending poll.
use crate::JsonResult;
use iey_core::{
    chat::{ChatPage, ChatRow},
    room::{heartbeat, participant_slots, solo_skip},
    sync::{remote_position, MultiSample, RoomSync},
};
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{LazyLock, Mutex};

#[derive(Default)]
struct Room {
    sync: RoomSync,
    retries: u32,
}

static ROOMS: LazyLock<Mutex<HashMap<u64, Room>>> = LazyLock::new(Default::default);

#[derive(Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Action {
    Attach {
        owner: u64,
        room: String,
    },
    Dispose,
    Begin,
    Finish,
    Pending,
    Ticket,
    Applicable {
        ticket: u64,
    },
    Sequence {
        now: u64,
    },
    Outgoing {
        song: u64,
        order: Vec<u64>,
        now: u64,
    },
    Publish {
        ids: Vec<u64>,
    },
    Order,
    Poll {
        ticket: u64,
        ids: Vec<u64>,
        sender: u64,
        sequence: u64,
    },
    Acknowledge {
        ticket: u64,
        sequence: u64,
    },
    Position {
        sequence: u64,
        progress: i64,
        now: i64,
        playing: bool,
        duration: i64,
    },
    Merge {
        rows: Vec<(String, i64, Option<u64>, bool)>,
        history: bool,
        reading: bool,
        cursor: Option<String>,
    },
    Participants {
        ids: Vec<u64>,
        me: u32,
        count: i32,
        reported: bool,
    },
    Ended {
        entry: String,
        solo: bool,
    },
    Pause {
        value: bool,
    },
    Aligned,
    Sample {
        entry: Option<String>,
        version: Option<String>,
        time: i64,
        elapsed: i64,
        duration: Option<i64>,
        position: i64,
        preview: bool,
        playing: bool,
        different: bool,
        force: bool,
    },
    Delay {
        interval: i64,
        remaining: Option<i64>,
        empty: bool,
    },
    ConfirmPreview {
        entry: String,
        reported: bool,
        count: i32,
        users: Vec<u64>,
        me: u64,
        same: bool,
        busy: bool,
    },
}

pub fn execute(session: u64, action: Action) -> JsonResult {
    use Action::*;
    let mut rooms = ROOMS.lock().map_err(|_| "房间会话不可用")?;
    match action {
        Dispose => {
            rooms.remove(&session);
            return Ok(Value::Null);
        }
        Attach { owner, room } => {
            let mut state = Room::default();
            state.sync.attach(Some(owner), Some(room));
            rooms.insert(session, state);
            return Ok(Value::Null);
        }
        _ => {}
    }
    let state = rooms.get_mut(&session).ok_or("房间已关闭")?;
    let s = &mut state.sync;
    let result = match action {
        Attach { .. } | Dispose => unreachable!(),
        Begin => json!(s.begin()),
        Finish => json!(s.finish()),
        Pending => json!(s.pending()),
        Ticket => json!(s.ticket()),
        Applicable { ticket } => json!(s.applicable(ticket)),
        Sequence { now } => json!(s.sequence(now)),
        Outgoing { song, order, now } => {
            let r = s.outgoing(song, order, now);
            json!({"queue":r.queue,"sequence":r.sequence})
        }
        Publish { ids } => json!(s.publish(ids)),
        Order => json!(s.order()),
        Poll {
            ticket,
            ids,
            sender,
            sequence,
        } => s
            .poll(ticket, ids, sender, sequence)
            .map(|r| json!({"changed":r.changed,"play":r.play}))
            .unwrap_or(Value::Null),
        Acknowledge { ticket, sequence } => json!(s.acknowledge(ticket, sequence)),
        Position {
            sequence,
            progress,
            now,
            playing,
            duration,
        } => json!(remote_position(sequence, progress, now, playing, duration)),
        Merge {
            rows,
            history,
            reading,
            cursor,
        } => {
            let r = s.merge_messages(ChatPage {
                rows: rows
                    .into_iter()
                    .map(|(key, time, sender, recommendation)| ChatRow {
                        key,
                        time,
                        sender,
                        recommendation,
                    })
                    .collect(),
                history,
                reading,
                pair: false,
                more: cursor.is_some(),
                cursor,
            });
            json!({"slots":r.slots,"unread":r.unread,"cursor":r.cursor})
        }
        Participants {
            ids,
            me,
            count,
            reported,
        } => json!(participant_slots(ids, me, count, reported)),
        Ended { entry, solo } => json!(s.ended(entry, solo)),
        Pause { value } => json!(s.pause(value)),
        Aligned => json!(s.aligned()),
        Sample {
            entry,
            version,
            time,
            elapsed,
            duration,
            position,
            preview,
            playing,
            different,
            force,
        } => {
            let Some(r) = s.sample(MultiSample {
                entry,
                version,
                time,
                elapsed,
                duration,
                position,
                preview_with_others: preview,
                playing,
                different_song: different,
                force,
            }) else {
                return Ok(Value::Null);
            };
            if r.new_entry {
                state.retries = 0;
            }
            json!({"changed":r.changed,"entry":r.new_entry,"version":r.new_version,"end":r.end_after_ms,
                "align":r.align,"check":r.check_preview,"realign":r.realign})
        }
        Delay {
            interval,
            remaining,
            empty,
        } => {
            let r = heartbeat(interval, remaining, empty || s.awaiting(), state.retries);
            state.retries = r.retries;
            json!({"delay":r.delay_ms,"checking":r.checking})
        }
        ConfirmPreview {
            entry,
            reported,
            count,
            users,
            me,
            same,
            busy,
        } => json!(
            s.confirm_preview(entry)
                && solo_skip(reported, count, users, me, same, s.paused(), busy)
        ),
    };
    Ok(result)
}
