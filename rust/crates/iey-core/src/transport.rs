//! Monotonic selection IDs let asynchronous decoders reject results after a
//! re-selection, even when two occurrences point at the same song.
use crate::intent::{dispatch, Command, Intent};
#[derive(Clone, Debug)]
pub struct TransportEvent {
    pub revision: u64,
    pub selection: u64,
    pub intent: Option<Intent>,
    pub advance_clock: bool,
}
#[derive(Default)]
pub struct Transport {
    revision: u64,
    selection: u64,
    current: Option<Intent>,
    advancing: bool,
}
impl Transport {
    pub fn event(&self) -> TransportEvent {
        TransportEvent {
            revision: self.revision,
            selection: self.selection,
            intent: self.current,
            advance_clock: self.advancing,
        }
    }
    fn publish(&mut self, next: Option<Intent>, replaced: bool, advancing: bool) -> TransportEvent {
        self.revision = self.revision.wrapping_add(1);
        if replaced {
            self.selection = self.selection.wrapping_add(1)
        }
        self.current = next;
        self.advancing = advancing;
        self.event()
    }
    pub fn send(
        &mut self,
        command: Command,
        song: u64,
        seek: Option<i64>,
        room_playing: bool,
    ) -> TransportEvent {
        let plan = dispatch(self.current, command, song, seek, room_playing);
        self.publish(Some(plan.intent), plan.new_selection, plan.advance_clock)
    }
    pub fn stop(&mut self) -> TransportEvent {
        self.publish(None, true, false)
    }
    // Media keys and device replacement can update the platform request before
    // the next user command. Preserve the identity on a simple pause.
    pub fn adopt(&mut self, intent: Option<Intent>, replace: bool) -> TransportEvent {
        self.publish(
            intent,
            replace || self.current.map(|v| v.song) != intent.map(|v| v.song),
            false,
        )
    }
    pub fn accepts(&self, selection: u64) -> bool {
        self.selection == selection && self.current.is_some()
    }
    pub fn switch_stream(
        &mut self,
        selection: u64,
        seek_version: i64,
        position: i64,
    ) -> Option<TransportEvent> {
        if !self.accepts(selection) {
            return None;
        }
        let old = self.current?;
        let seek = if old.seek_version != seek_version {
            old.seek_ms.unwrap_or(position)
        } else {
            position
        };
        Some(self.publish(
            Some(Intent {
                seek_ms: Some(seek),
                seek_version: 0,
                ..old
            }),
            true,
            false,
        ))
    }
}
#[test]
fn late_quality_change_respects_seek_pause_and_replay() {
    let mut p = Transport::default();
    let first = p.send(Command::Play, 7, None, false);
    p.send(Command::Seek, 7, Some(9200), false);
    p.send(Command::Pause, 7, None, false);
    let stream = p.switch_stream(first.selection, 0, 300).unwrap();
    let intent = stream.intent.unwrap();
    assert_eq!(intent.seek_ms, Some(9200));
    assert!(!intent.playing);
    assert!(!p.accepts(first.selection));
    p.send(Command::Play, 7, None, false);
    assert!(p.switch_stream(stream.selection, 0, 300).is_none());
    assert!(p.stop().intent.is_none());
}
