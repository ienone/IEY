use crate::{Alignment, Heartbeat, Invitation, PairEnvelope, PairLine, RoomSample};
use iey_core::room;
#[uniffi::export]
pub fn invitation_link(invite: Invitation) -> String {
    invite.link()
}
#[uniffi::export]
pub fn parse_invitation(raw: String) -> Option<Invitation> {
    Invitation::parse(&raw)
}
#[uniffi::export]
pub fn heartbeat(interval: i64, remaining: Option<i64>, awaiting: bool, retries: u32) -> Heartbeat {
    room::heartbeat(interval, remaining, awaiting, retries)
}
#[uniffi::export]
pub fn participants(
    preview: Vec<u64>,
    roster: Vec<u64>,
    me: u64,
    count: i32,
    reported: bool,
) -> Vec<u64> {
    room::participants(preview, roster, me, count, reported)
}
#[uniffi::export]
pub fn alignment(sample: RoomSample) -> Alignment {
    sample.alignment()
}
#[uniffi::export]
pub fn accept_command(seq: u64, last: u64, sender: u64, me: u64, has_input: bool) -> bool {
    room::accept_command(seq, last, sender, me, has_input)
}
#[uniffi::export]
pub fn solo_skip(
    reported: bool,
    count: i32,
    users: Vec<u64>,
    me: u64,
    same_song: bool,
    paused: bool,
    busy: bool,
) -> bool {
    room::solo_skip(reported, count, users, me, same_song, paused, busy)
}
#[uniffi::export]
pub fn checked_pair_line(envelope: PairEnvelope) -> Option<PairLine> {
    envelope.checked()
}
