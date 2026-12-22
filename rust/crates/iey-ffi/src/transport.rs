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
    pub fn event(&self) -> Result<TransportEvent, crate::BridgeError> {
        Ok(crate::state(&self.0)?.event())
    }
    pub fn send(
        &self,
        command: Command,
        song: u64,
        seek: Option<i64>,
        room_playing: bool,
    ) -> Result<TransportEvent, crate::BridgeError> {
        Ok(crate::state(&self.0)?.send(command, song, seek, room_playing))
    }
    pub fn stop(&self) -> Result<TransportEvent, crate::BridgeError> {
        Ok(crate::state(&self.0)?.stop())
    }
    pub fn adopt(
        &self,
        intent: Option<Intent>,
        replace: bool,
    ) -> Result<TransportEvent, crate::BridgeError> {
        Ok(crate::state(&self.0)?.adopt(intent, replace))
    }
    pub fn accepts(&self, selection: u64) -> Result<bool, crate::BridgeError> {
        Ok(crate::state(&self.0)?.accepts(selection))
    }
    pub fn switch_stream(
        &self,
        selection: u64,
        seek_version: i64,
        position: i64,
    ) -> Result<Option<TransportEvent>, crate::BridgeError> {
        Ok(crate::state(&self.0)?.switch_stream(selection, seek_version, position))
    }
}
