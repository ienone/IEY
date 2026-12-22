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
    pub fn attach(
        &self,
        owner: Option<u64>,
        room: Option<String>,
    ) -> Result<bool, crate::BridgeError> {
        Ok(crate::state(&self.0)?.attach(owner, room))
    }
    pub fn begin(&self) -> Result<u64, crate::BridgeError> {
        Ok(crate::state(&self.0)?.begin())
    }
    pub fn finish(&self) -> Result<(), crate::BridgeError> {
        crate::state(&self.0)?.finish();
        Ok(())
    }
    pub fn ticket(&self) -> Result<u64, crate::BridgeError> {
        Ok(crate::state(&self.0)?.ticket())
    }
    pub fn pending(&self) -> Result<u32, crate::BridgeError> {
        Ok(crate::state(&self.0)?.pending())
    }
    pub fn applicable(&self, ticket: u64) -> Result<bool, crate::BridgeError> {
        Ok(crate::state(&self.0)?.applicable(ticket))
    }
    pub fn sequence(&self, now: u64) -> Result<u64, crate::BridgeError> {
        Ok(crate::state(&self.0)?.sequence(now))
    }
    pub fn outgoing(
        &self,
        song: u64,
        order: Vec<u64>,
        now: u64,
    ) -> Result<Outgoing, crate::BridgeError> {
        Ok(crate::state(&self.0)?.outgoing(song, order, now))
    }
    pub fn publish(&self, ids: Vec<u64>) -> Result<(), crate::BridgeError> {
        crate::state(&self.0)?.publish(ids);
        Ok(())
    }
    pub fn order(&self) -> Result<Vec<u64>, crate::BridgeError> {
        Ok(crate::state(&self.0)?.order())
    }
    pub fn poll(
        &self,
        ticket: u64,
        ids: Vec<u64>,
        sender: u64,
        sequence: u64,
    ) -> Result<Option<PollPlan>, crate::BridgeError> {
        Ok(crate::state(&self.0)?.poll(ticket, ids, sender, sequence))
    }
    pub fn acknowledge(&self, ticket: u64, sequence: u64) -> Result<(), crate::BridgeError> {
        crate::state(&self.0)?.acknowledge(ticket, sequence);
        Ok(())
    }
    pub fn ended(&self, entry: String, solo_preview: bool) -> Result<(), crate::BridgeError> {
        crate::state(&self.0)?.ended(entry, solo_preview);
        Ok(())
    }
    pub fn awaiting(&self) -> Result<bool, crate::BridgeError> {
        Ok(crate::state(&self.0)?.awaiting())
    }
    pub fn pause(&self, value: bool) -> Result<(), crate::BridgeError> {
        crate::state(&self.0)?.pause(value);
        Ok(())
    }
    pub fn paused(&self) -> Result<bool, crate::BridgeError> {
        Ok(crate::state(&self.0)?.paused())
    }
    pub fn aligned(&self) -> Result<(), crate::BridgeError> {
        crate::state(&self.0)?.aligned();
        Ok(())
    }
    pub fn confirm_preview(&self, entry: String) -> Result<bool, crate::BridgeError> {
        Ok(crate::state(&self.0)?.confirm_preview(entry))
    }
    pub fn sample(&self, data: MultiSample) -> Result<Option<MultiPlan>, crate::BridgeError> {
        Ok(crate::state(&self.0)?.sample(data))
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
    pub fn reset_chat(&self) -> Result<(), crate::BridgeError> {
        crate::state(&self.0)?.reset_chat();
        Ok(())
    }
    pub fn revoke_message(&self, id: String) -> Result<(), crate::BridgeError> {
        crate::state(&self.0)?.revoke_message(id);
        Ok(())
    }
    pub fn merge_messages(&self, page: ChatPage) -> Result<ChatUpdate, crate::BridgeError> {
        Ok(crate::state(&self.0)?.merge_messages(page))
    }
}
