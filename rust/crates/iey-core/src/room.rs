//! Listening-room policy. The client supplies monotonic elapsed times and executes
//! the decisions on its platform player. No wall clock or UI lifecycle in here.
use crate::inbox::{object, text};
use serde_json::Value;
use std::collections::HashSet;

#[derive(Debug, PartialEq)]
pub struct Invitation {
    pub room: String,
    pub inviter: u64,
    pub multi: bool,
}

impl Invitation {
    pub fn link(&self) -> String {
        let room = &self.room;
        let inviter = self.inviter;
        if self.multi {
            format!("https://st.music.163.com/listen-together/multishare/index.html?roomId={room}&inviterUid={inviter}&isFLT=false")
        } else {
            format!("https://st.music.163.com/listen-together/share/index.html?roomId={room}&inviterId={inviter}")
        }
    }
    pub fn parse(input: &str) -> Option<Self> {
        let raw = input
            .chars()
            .take(4096)
            .collect::<String>()
            .replace("\\&", "&");
        let url = raw.match_indices("http").find_map(|(i, _)| {
            let url = raw[i..]
                .strip_prefix("https://")
                .or_else(|| raw[i..].strip_prefix("http://"))?
                .strip_prefix("st.music.163.com/listen-together/")?;
            Some(url)
        })?;
        let (prefix, query) = url.split_once("/index.html?")?;
        let multi = match prefix {
            "share" => false,
            "multishare" => true,
            _ => return None,
        };
        let query = query
            .split(|c: char| !(c.is_ascii_alphanumeric() || "_%=&.-".contains(c)))
            .next()?;
        let param = |name: &str| {
            query
                .split('&')
                .rev()
                .filter_map(|p| p.split_once('='))
                .find(|(k, _)| *k == name)
                .map(|(_, v)| v)
        };
        let room = param("roomId")?;
        if !(1..=160).contains(&room.len())
            || !room
                .bytes()
                .all(|c| c.is_ascii_alphanumeric() || c == b'_' || c == b'-')
        {
            return None;
        }
        let inviter = param(if multi { "inviterUid" } else { "inviterId" })?
            .parse()
            .ok()
            .filter(|n| *n > 0)?;
        Some(Self {
            room: room.to_owned(),
            inviter,
            multi,
        })
    }
}

pub struct Heartbeat {
    pub delay_ms: i64,
    pub retries: u32,
    pub checking: bool,
}
pub fn heartbeat(
    interval: i64,
    remaining: Option<i64>,
    awaiting: bool,
    mut retries: u32,
) -> Heartbeat {
    const DELAYS: [i64; 10] = [250, 400, 500, 600, 750, 900, 1200, 2000, 4000, 8000];
    let delay_ms = match remaining {
        Some(ms) if ms > 0 => interval.min(ms.max(80)),
        None if !awaiting => interval,
        _ => {
            let delay = DELAYS.get(retries as usize).copied().unwrap_or(interval);
            retries = retries.saturating_add(1);
            interval.min(delay)
        }
    };
    Heartbeat {
        delay_ms,
        retries,
        checking: (1..=7).contains(&retries),
    }
}

/// Indices into [preview..., self, roster...]. Keep the winning occurrence
/// so a stale roster cannot override the identity shown in a full preview.
pub fn participant_slots(ids: Vec<u64>, self_slot: u32, count: i32, reported: bool) -> Vec<u32> {
    let end = ids.len() as u32;
    if self_slot >= end {
        return vec![];
    }
    let mut seen = HashSet::new();
    let mut unique = |slot: &u32| seen.insert(ids[*slot as usize]);
    let preview: Vec<_> = (0..=self_slot).filter(&mut unique).collect();
    let limit = count.max(0) as usize;
    if reported && preview.len() >= limit {
        return preview;
    }
    seen.clear();
    let mut roster: Vec<_> = (self_slot + 1..end)
        .filter(|&slot| seen.insert(ids[slot as usize]))
        .collect();
    if !reported && !roster.is_empty() {
        if seen.insert(ids[self_slot as usize]) {
            roster.push(self_slot);
        }
        return roster;
    }
    roster.extend(
        preview
            .iter()
            .copied()
            .filter(|&slot| seen.insert(ids[slot as usize])),
    );
    if roster.len() <= limit {
        roster
    } else {
        preview
    }
}

pub struct RoomSample {
    pub time: i64,
    pub elapsed: i64,
    pub duration: Option<i64>,
    pub position: i64,
    pub ended: bool,
    pub preview_with_others: bool,
    pub paused: bool,
    pub playing: bool,
    pub changed: bool,
    pub force: bool,
}
pub struct Alignment {
    pub end_after_ms: Option<i64>,
    pub align: bool,
}
impl RoomSample {
    pub fn alignment(&self) -> Alignment {
        let mid = self.elapsed / 2;
        let end_after_ms = self
            .duration
            .filter(|d| *d > 0 && (!self.ended || self.preview_with_others))
            .map(|d| {
                d.saturating_sub(self.time)
                    .saturating_add(mid)
                    .saturating_add(80)
            });
        let drift = self.position.abs_diff(self.time.saturating_add(mid));
        let align = !self.ended
            && !self.paused
            && (self.changed || self.force || self.playing && self.elapsed < 1000 && drift > 1000);
        Alignment {
            end_after_ms,
            align,
        }
    }
}
pub fn accept_command(seq: u64, last: u64, sender: u64, me: u64, has_input: bool) -> bool {
    seq > last && (sender != me || last == 0 && !has_input)
}
pub fn solo_skip(
    reported: bool,
    count: i32,
    users: Vec<u64>,
    me: u64,
    same_song: bool,
    paused: bool,
    busy: bool,
) -> bool {
    reported && count == 1 && users.iter().all(|u| *u == me) && same_song && !paused && !busy
}

pub struct PairEnvelope {
    pub room: String,
    pub chat: String,
    pub created_ms: Option<i64>,
    pub sender: u64,
    pub channel: Option<String>,
    pub id: Option<String>,
    pub text: String,
    pub time: i64,
    pub extension: Option<String>,
    pub history: bool,
}
pub struct PairLine {
    pub id: Option<String>,
    pub text: String,
    pub time: i64,
}
impl PairEnvelope {
    pub fn checked(self) -> Option<PairLine> {
        if self.channel.as_deref() != Some(&self.chat)
            || self.time <= 0
            || self.text.trim().is_empty()
            || self.created_ms.is_some_and(|t| self.time < t)
        {
            return None;
        }
        let ext: Value = match self.extension.as_deref().filter(|s| !s.trim().is_empty()) {
            Some(raw) => serde_json::from_str(raw).ok()?,
            None => serde_json::json!({}),
        };
        if !ext.is_object() {
            return None;
        }
        let client = object(&ext["clientExt"]);
        if text(&client, &["bizType"]).is_some_and(|s| s != "listenTogether")
            || text(&client, &["ltType"]).is_some_and(|s| s != "FRIEND")
        {
            return None;
        }
        let origin = text(&client, &["roomId"]).or_else(|| text(&ext, &["roomId"]));
        if origin.as_ref().is_some_and(|s| s != &self.room) {
            return None;
        }
        let user = |v: &Value| {
            text(v, &["userId"])
                .and_then(|s| s.parse::<u64>().ok())
                .filter(|i| *i > 0)
        };
        let remote = user(&object(&ext["serverExt"])).or_else(|| user(&ext));
        if remote.is_some_and(|id| id != self.sender)
            || self.history && origin.is_none() && (self.created_ms.is_none() || remote.is_none())
        {
            return None;
        }
        Some(PairLine {
            id: self
                .id
                .filter(|s| !s.trim().is_empty())
                .or_else(|| text(&client, &["clientMsgId"])),
            text: self.text,
            time: self.time,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn links_and_heartbeat() {
        for multi in [true, false] {
            let i = Invitation {
                room: "room_1".into(),
                inviter: 7,
                multi,
            };
            assert_eq!(Invitation::parse(&format!("邀请 {}。", i.link())), Some(i));
        }
        assert_eq!(heartbeat(30000, Some(1), false, 0).delay_ms, 80);
        assert_eq!(heartbeat(30000, None, true, 0).delay_ms, 250);
        assert_eq!(heartbeat(30000, None, true, 10).delay_ms, 30000);
        assert_eq!(participant_slots(vec![2, 1, 2, 3], 1, 2, true), [0, 1]);
        assert_eq!(participant_slots(vec![2, 1, 2, 3], 1, 3, true), [2, 3, 1]);
        assert_eq!(participant_slots(vec![2, 1, 3], 1, 2, false), [2, 1]);
    }
    #[test]
    fn ignores_echoes_and_waits_for_others() {
        assert!(!accept_command(2, 1, 4, 4, true));
        assert!(accept_command(1, 0, 4, 4, false));
        assert!(!solo_skip(true, 1, vec![1, 2], 1, true, false, false));
        let sample = RoomSample {
            time: 1000,
            elapsed: 90,
            duration: Some(5000),
            position: 0,
            ended: true,
            preview_with_others: true,
            paused: false,
            playing: true,
            changed: true,
            force: true,
        };
        let plan = sample.alignment();
        assert_eq!(plan.end_after_ms, Some(4125));
        assert!(!plan.align);
    }
}
