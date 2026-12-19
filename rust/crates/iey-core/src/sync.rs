//! Listening-room state. The host schedules I/O. Each asynchronous response is
//! checked against the room and local input that were current when it started.
use crate::{
    library::is_device,
    room::{accept_command, RoomSample},
};
#[derive(Default)]
pub struct RoomSync {
    chat: crate::chat::Chat,
    owner: Option<u64>,
    room: Option<String>,
    input: u64,
    local_input: bool,
    pending: u32,
    sent: u64,
    received: u64,
    shared: Vec<u64>,
    paused: bool,
    realign: bool,
    ended: Option<String>,
    preview: bool,
    entry: Option<String>,
    version: Option<String>,
}
pub struct Outgoing {
    pub queue: Option<Vec<u64>>,
    pub sequence: u64,
}
pub struct PollPlan {
    pub changed: bool,
    pub play: bool,
}
pub struct MultiSample {
    pub entry: Option<String>,
    pub version: Option<String>,
    pub time: i64,
    pub elapsed: i64,
    pub duration: Option<i64>,
    pub position: i64,
    pub preview_with_others: bool,
    pub playing: bool,
    pub different_song: bool,
    pub force: bool,
}
pub struct MultiPlan {
    pub changed: bool,
    pub new_entry: bool,
    pub new_version: bool,
    pub end_after_ms: Option<i64>,
    pub align: bool,
    pub check_preview: bool,
    pub realign: bool,
}
impl RoomSync {
    pub fn attach(&mut self, owner: Option<u64>, room: Option<String>) -> bool {
        if (self.owner, self.room.as_ref()) == (owner, room.as_ref()) {
            return false;
        }
        *self = Self {
            owner,
            room,
            input: self.input.wrapping_add(1),
            sent: self.sent,
            ..Default::default()
        };
        true
    }
    pub fn begin(&mut self) -> u64 {
        self.input = self.input.wrapping_add(1);
        self.local_input = true;
        self.pending = self.pending.saturating_add(1);
        self.input
    }
    pub fn finish(&mut self) {
        self.pending = self.pending.saturating_sub(1)
    }
    pub fn ticket(&self) -> u64 {
        self.input
    }
    pub fn pending(&self) -> u32 {
        self.pending
    }
    pub fn applicable(&self, ticket: u64) -> bool {
        self.room.is_some() && self.input == ticket && self.pending == 0
    }
    pub fn sequence(&mut self, now: u64) -> u64 {
        self.sent = now.max(self.sent.saturating_add(1));
        self.sent
    }
    pub fn outgoing(&mut self, song: u64, order: Vec<u64>, now: u64) -> Outgoing {
        let mut ids: Vec<_> = order
            .into_iter()
            .filter(|&id| !is_device(id))
            .take(1000)
            .collect();
        if !ids.contains(&song) {
            ids.truncate(999);
            ids.push(song)
        }
        let queue = (ids != self.shared).then_some(ids);
        let mut sequence = self.sequence(now);
        if queue.is_some() {
            sequence = self.sequence(sequence)
        }
        Outgoing { queue, sequence }
    }
    pub fn publish(&mut self, ids: Vec<u64>) {
        self.shared = ids
    }
    pub fn order(&self) -> Vec<u64> {
        self.shared.clone()
    }
    pub fn poll(&self, ticket: u64, ids: Vec<u64>, sender: u64, sequence: u64) -> Option<PollPlan> {
        if !self.applicable(ticket) {
            return None;
        }
        Some(PollPlan {
            changed: !ids.is_empty() && ids != self.shared,
            play: accept_command(
                sequence,
                self.received,
                sender,
                self.owner?,
                self.local_input,
            ),
        })
    }
    pub fn acknowledge(&mut self, ticket: u64, sequence: u64) {
        if self.applicable(ticket) {
            self.received = self.received.max(sequence)
        }
    }
    pub fn ended(&mut self, entry: String, solo_preview: bool) {
        if self.ended.as_ref() != Some(&entry) {
            self.ended = Some(entry);
            self.preview = solo_preview && !self.paused
        }
    }
    pub fn awaiting(&self) -> bool {
        self.ended.is_some()
    }
    pub fn pause(&mut self, value: bool) {
        self.paused = value;
        if !value {
            self.realign = true
        }
    }
    pub fn paused(&self) -> bool {
        self.paused
    }
    pub fn aligned(&mut self) {
        self.realign = false
    }
    pub fn confirm_preview(&mut self, entry: String) -> bool {
        if !self.preview || self.ended.as_ref() != Some(&entry) {
            return false;
        }
        self.preview = false;
        !self.paused
    }
    pub fn sample(&mut self, data: MultiSample) -> Option<MultiPlan> {
        let number = |v: &Option<String>| v.as_deref().and_then(|s| s.parse::<i64>().ok());
        if number(&data.version).unwrap_or(i64::MAX) < number(&self.version).unwrap_or(0) {
            return None;
        }
        let changed = self.entry != data.entry;
        let new_entry = changed && data.entry.is_some() && data.entry != self.ended;
        if new_entry {
            self.ended = None;
            self.preview = false;
        }
        let new_version = data.version != self.version;
        self.entry = data.entry;
        self.version = data.version;
        let alignment = RoomSample {
            time: data.time,
            elapsed: data.elapsed,
            duration: data.duration,
            position: data.position,
            ended: self.ended == self.entry,
            preview_with_others: data.preview_with_others,
            paused: self.paused,
            playing: data.playing,
            changed: changed || data.different_song,
            force: data.force || self.realign,
        }
        .alignment();
        Some(MultiPlan {
            changed,
            new_entry,
            new_version,
            align: self.entry.is_some() && alignment.align,
            end_after_ms: alignment.end_after_ms.filter(|_| self.entry.is_some()),
            check_preview: self.preview && self.ended == self.entry,
            realign: self.realign,
        })
    }
}
pub fn remote_position(
    sequence: u64,
    position: i64,
    now: i64,
    playing: bool,
    duration: i64,
) -> i64 {
    let limit = duration.max(0);
    let elapsed = if playing {
        now.saturating_sub(i64::try_from(sequence).unwrap_or(i64::MAX))
            .clamp(0, limit)
    } else {
        0
    };
    position.saturating_add(elapsed).clamp(0, limit)
}
#[test]
fn input_and_rejoin_discard_stale_poll_and_echo() {
    let mut r = RoomSync::default();
    r.attach(Some(5), Some("a".into()));
    let old = r.ticket();
    assert!(r.poll(old, vec![6], 5, 44).unwrap().play);
    let local = r.begin();
    assert!(!r.applicable(local));
    let out = r.outgoing(2, vec![1, crate::library::DEVICE_BASE], 7);
    assert_eq!(out.queue.unwrap(), [1, 2]);
    r.finish();
    assert!(r.poll(old, vec![5], 6, 45).is_none());
    assert!(!r.poll(local, vec![], 5, 47).unwrap().play);
    r.acknowledge(local, 48);
    assert!(!r.poll(local, vec![], 6, 48).unwrap().play);
    r.attach(None, None);
    r.attach(Some(5), Some("a".into()));
    assert!(!r.applicable(local));
}

impl RoomSync {
    pub fn reset_chat(&mut self) {
        self.chat = Default::default()
    }
    pub fn revoke_message(&mut self, id: String) {
        self.chat.revoke(id)
    }
    pub fn merge_messages(&mut self, page: crate::chat::ChatPage) -> crate::chat::ChatUpdate {
        self.chat.merge(self.owner, page)
    }
}
