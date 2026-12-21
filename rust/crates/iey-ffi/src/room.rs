use crate::{Heartbeat, Invitation, PairEnvelope, PairLine};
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
pub fn participant_slots(ids: Vec<u64>, self_slot: u32, count: i32, reported: bool) -> Vec<u32> {
    room::participant_slots(ids, self_slot, count, reported)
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
