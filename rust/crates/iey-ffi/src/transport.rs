use crate::{Command, Intent};
use iey_core::transport::TransportEvent;
#[uniffi::remote(Record)]
struct TransportEvent {
    revision: u64,
    selection: u64,
    intent: Option<Intent>,
    advance_clock: bool,
}
#[derive(Default, uniffi::Object)]
pub struct PlaybackTransport(std::sync::Mutex<iey_core::transport::Transport>);
#[uniffi::export]
impl PlaybackTransport {
    #[uniffi::constructor]
    pub fn new() -> std::sync::Arc<Self> {
        Default::default()
    }
    pub fn event(&self) -> TransportEvent {
        self.0.lock().unwrap().event()
    }
    pub fn send(
        &self,
        command: Command,
        song: u64,
        seek: Option<i64>,
        room_playing: bool,
    ) -> TransportEvent {
        self.0
            .lock()
            .unwrap()
            .send(command, song, seek, room_playing)
    }
    pub fn stop(&self) -> TransportEvent {
        self.0.lock().unwrap().stop()
    }
    pub fn adopt(&self, intent: Option<Intent>, replace: bool) -> TransportEvent {
        self.0.lock().unwrap().adopt(intent, replace)
    }
    pub fn accepts(&self, selection: u64) -> bool {
        self.0.lock().unwrap().accepts(selection)
    }
    pub fn switch_stream(
        &self,
        selection: u64,
        seek_version: i64,
        position: i64,
    ) -> Option<TransportEvent> {
        self.0
            .lock()
            .unwrap()
            .switch_stream(selection, seek_version, position)
    }
}
