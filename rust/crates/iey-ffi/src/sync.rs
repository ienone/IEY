use iey_core::sync::{MultiPlan, MultiSample, Outgoing, PollPlan};
#[uniffi::remote(Record)]
struct Outgoing {
    queue: Option<Vec<u64>>,
    sequence: u64,
}
#[uniffi::remote(Record)]
struct PollPlan {
    changed: bool,
    play: bool,
}
#[uniffi::remote(Record)]
struct MultiSample {
    entry: Option<String>,
    version: Option<String>,
    time: i64,
    elapsed: i64,
    duration: Option<i64>,
    position: i64,
    preview_with_others: bool,
    playing: bool,
    different_song: bool,
    force: bool,
}
#[uniffi::remote(Record)]
struct MultiPlan {
    changed: bool,
    new_entry: bool,
    new_version: bool,
    end_after_ms: Option<i64>,
    align: bool,
    check_preview: bool,
    realign: bool,
}
#[derive(Default, uniffi::Object)]
pub struct RoomSession(std::sync::Mutex<iey_core::sync::RoomSync>);
#[uniffi::export]
impl RoomSession {
    #[uniffi::constructor]
    pub fn new() -> std::sync::Arc<Self> {
        Default::default()
    }
    pub fn attach(&self, owner: Option<u64>, room: Option<String>) -> bool {
        self.0.lock().unwrap().attach(owner, room)
    }
    pub fn begin(&self) -> u64 {
        self.0.lock().unwrap().begin()
    }
    pub fn finish(&self) {
        self.0.lock().unwrap().finish()
    }
    pub fn ticket(&self) -> u64 {
        self.0.lock().unwrap().ticket()
    }
    pub fn pending(&self) -> u32 {
        self.0.lock().unwrap().pending()
    }
    pub fn applicable(&self, ticket: u64) -> bool {
        self.0.lock().unwrap().applicable(ticket)
    }
    pub fn sequence(&self, now: u64) -> u64 {
        self.0.lock().unwrap().sequence(now)
    }
    pub fn outgoing(&self, song: u64, order: Vec<u64>, now: u64) -> Outgoing {
        self.0.lock().unwrap().outgoing(song, order, now)
    }
    pub fn publish(&self, ids: Vec<u64>) {
        self.0.lock().unwrap().publish(ids)
    }
    pub fn order(&self) -> Vec<u64> {
        self.0.lock().unwrap().order()
    }
    pub fn poll(&self, ticket: u64, ids: Vec<u64>, sender: u64, sequence: u64) -> Option<PollPlan> {
        self.0.lock().unwrap().poll(ticket, ids, sender, sequence)
    }
    pub fn acknowledge(&self, ticket: u64, sequence: u64) {
        self.0.lock().unwrap().acknowledge(ticket, sequence)
    }
    pub fn ended(&self, entry: String, solo_preview: bool) {
        self.0.lock().unwrap().ended(entry, solo_preview)
    }
    pub fn awaiting(&self) -> bool {
        self.0.lock().unwrap().awaiting()
    }
    pub fn pause(&self, value: bool) {
        self.0.lock().unwrap().pause(value)
    }
    pub fn paused(&self) -> bool {
        self.0.lock().unwrap().paused()
    }
    pub fn aligned(&self) {
        self.0.lock().unwrap().aligned()
    }
    pub fn confirm_preview(&self, entry: String) -> bool {
        self.0.lock().unwrap().confirm_preview(entry)
    }
    pub fn sample(&self, data: MultiSample) -> Option<MultiPlan> {
        self.0.lock().unwrap().sample(data)
    }
}

#[uniffi::export]
pub fn remote_position(
    sequence: u64,
    position: i64,
    now: i64,
    playing: bool,
    duration: i64,
) -> i64 {
    iey_core::sync::remote_position(sequence, position, now, playing, duration)
}
use iey_core::chat::{ChatPage, ChatRow, ChatUpdate};
#[uniffi::remote(Record)]
struct ChatRow {
    key: String,
    time: i64,
    sender: Option<u64>,
    recommendation: bool,
}
#[uniffi::remote(Record)]
struct ChatUpdate {
    slots: Vec<u32>,
    unread: u32,
    cursor: Option<String>,
}
#[uniffi::remote(Record)]
struct ChatPage {
    rows: Vec<ChatRow>,
    history: bool,
    reading: bool,
    pair: bool,
    cursor: Option<String>,
    more: bool,
}

#[uniffi::export]
impl RoomSession {
    pub fn reset_chat(&self) {
        self.0.lock().unwrap().reset_chat()
    }
    pub fn revoke_message(&self, id: String) {
        self.0.lock().unwrap().revoke_message(id)
    }
    pub fn merge_messages(&self, page: ChatPage) -> ChatUpdate {
        self.0.lock().unwrap().merge_messages(page)
    }
}
