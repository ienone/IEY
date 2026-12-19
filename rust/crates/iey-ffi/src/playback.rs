use crate::{
    Availability, Completion, PlaybackMode, Quality, QualityDecision, TrackEnd, TransportAction,
};
use iey_core::playback;
#[uniffi::export]
pub fn finish_track(event: TrackEnd) -> Completion {
    event.complete()
}
#[uniffi::export]
pub fn restart(
    after_song: bool,
    has_next: bool,
    radio: bool,
    mode: PlaybackMode,
) -> TransportAction {
    playback::restart(after_song, has_next, radio, mode)
}
#[uniffi::export]
pub fn change_quality(
    old: Option<Availability>,
    previous: Option<Quality>,
    next: Availability,
    actual: Option<Quality>,
    requested: Quality,
    usable: bool,
) -> QualityDecision {
    playback::change_quality(old, previous, next, actual, requested, usable)
}
#[uniffi::export]
pub fn is_excerpt(start: i64, end: i64, duration: Option<i64>) -> bool {
    playback::excerpt(start, end, duration)
}
#[uniffi::export]
pub fn radio_candidates(
    batch: Vec<u64>,
    discarded: Vec<u64>,
    current: Option<u64>,
    played: Vec<u64>,
    fallback: bool,
) -> Vec<u32> {
    playback::radio_candidates(batch, discarded, current, played, fallback)
}

use crate::{Command, Intent, RequestPlan};
#[uniffi::export]
pub fn dispatch(
    old: Option<Intent>,
    command: Command,
    song: u64,
    seek_ms: Option<i64>,
    room_playing: bool,
) -> RequestPlan {
    iey_core::intent::dispatch(old, command, song, seek_ms, room_playing)
}
