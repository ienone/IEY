//! Pure transport decisions. Clocks, decoder callbacks and UI messages live in adapters.
use crate::{Availability, Quality};
use std::collections::HashSet;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PlaybackMode {
    ListLoop,
    InOrder,
    RepeatTrack,
    Shuffle,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub enum TransportAction {
    StopTimer,
    FollowRoom,
    Replay,
    Stop,
    RefillRadio,
    Next,
}
pub struct TrackEnd {
    pub song: u64,
    pub owner: Option<u64>,
    pub seconds: u32,
    pub sync: bool,
    pub trial: bool,
    pub source: Option<String>,
    pub timer_song: Option<u64>,
    pub remaining_ns: Option<i64>,
    pub room: bool,
    pub radio: bool,
    pub mode: PlaybackMode,
    pub has_next: bool,
}
#[derive(serde::Serialize)]
pub struct Completion {
    pub action: TransportAction,
    pub report: Option<Report>,
}
#[derive(serde::Serialize)]
pub struct Report {
    pub owner: u64,
    pub song: u64,
    pub source: Option<u64>,
    pub seconds: u32,
}

impl TrackEnd {
    fn report(&self) -> Option<Report> {
        if !self.sync || self.trial || self.seconds == 0 || crate::library::is_device(self.song) {
            return None;
        }
        let source = self.source.as_deref().and_then(|source| {
            let mut parts = source.split('/');
            match parts.next()? {
                "playlist" | "playlist-view" | "album" => parts.next()?.parse().ok(),
                _ => None,
            }
        });
        Some(Report {
            owner: self.owner?,
            song: self.song,
            source,
            seconds: self.seconds,
        })
    }
    pub fn complete(&self) -> Completion {
        use TransportAction::*;
        let action =
            if self.timer_song == Some(self.song) || self.remaining_ns.is_some_and(|ns| ns <= 0) {
                StopTimer
            } else if self.room {
                FollowRoom
            } else if !self.radio && self.mode == PlaybackMode::RepeatTrack {
                Replay
            } else if !self.has_next && self.radio {
                RefillRadio
            } else if !self.has_next && self.mode == PlaybackMode::InOrder {
                Stop
            } else {
                Next
            };
        Completion {
            action,
            report: self.report(),
        }
    }
}

pub fn restart(
    after_song: bool,
    has_next: bool,
    radio: bool,
    mode: PlaybackMode,
) -> TransportAction {
    if after_song && has_next && (radio || mode != PlaybackMode::RepeatTrack) {
        TransportAction::Next
    } else if radio {
        TransportAction::RefillRadio
    } else {
        TransportAction::Replay
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum QualityDecision {
    Switch,
    Unavailable,
    KeepFull,
    KeepQuality,
}
impl crate::StreamResolution {
    pub fn quality_decision(
        &self,
        trial: Option<bool>,
        previous: Option<Quality>,
        requested: Quality,
    ) -> QualityDecision {
        let old = trial.map(|trial| {
            if trial {
                Availability::TrialOnly
            } else {
                Availability::Playable
            }
        });
        change_quality(
            old,
            previous,
            self.availability,
            self.actual_quality,
            requested,
            self.url.is_some(),
        )
    }
}

pub fn change_quality(
    old: Option<Availability>,
    previous: Option<Quality>,
    next: Availability,
    actual: Option<Quality>,
    requested: Quality,
    usable: bool,
) -> QualityDecision {
    use Availability::{Playable, TrialOnly};
    use QualityDecision::*;
    if !usable || !matches!(next, Playable | TrialOnly) {
        QualityDecision::Unavailable
    } else if old == Some(Playable) && next == TrialOnly {
        KeepFull
    } else if previous.is_some()
        && actual != Some(requested)
        && (old == Some(Playable) || old == Some(next))
    {
        KeepQuality
    } else {
        Switch
    }
}

pub fn excerpt(start: i64, end: i64, duration: Option<i64>) -> bool {
    duration
        .is_some_and(|d| d >= 0 && d < end && d <= end.saturating_sub(start).saturating_add(1000))
}

// Exhausted stations may repeat an earlier song only after the user reaches the tail.
// A speculative refill never replays old songs.
pub fn radio_candidates(
    batch: Vec<u64>,
    discarded: Vec<u64>,
    current: Option<u64>,
    played: Vec<u64>,
    fallback: bool,
) -> Vec<u32> {
    let mut seen: HashSet<_> = discarded.into_iter().chain(current).collect();
    let history: HashSet<_> = played.into_iter().collect();
    let mut fresh = Vec::new();
    let mut repeats = Vec::new();
    for (index, id) in batch.into_iter().enumerate() {
        if seen.insert(id) {
            if !history.contains(&id) {
                fresh.push(index as u32)
            } else if fallback {
                repeats.push(index as u32)
            }
        }
    }
    if fresh.is_empty() {
        repeats
    } else {
        fresh
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn end_priority_report_and_timer() {
        use TransportAction::*;
        let mut e = TrackEnd {
            song: 12,
            owner: Some(9),
            seconds: 12,
            sync: true,
            trial: false,
            source: Some("playlist-view/471/sort".into()),
            timer_song: Some(12),
            remaining_ns: None,
            room: true,
            radio: false,
            mode: PlaybackMode::RepeatTrack,
            has_next: false,
        };
        assert_eq!(e.complete().action, StopTimer);
        assert_eq!(e.complete().report.unwrap().source, Some(471));
        e.timer_song = None;
        e.trial = true;
        assert!(e.complete().report.is_none());
        assert_eq!(e.complete().action, FollowRoom);
        e.room = false;
        assert_eq!(e.complete().action, Replay);
        e.radio = true;
        assert_eq!(e.complete().action, RefillRadio);
        e.radio = false;
        e.mode = PlaybackMode::InOrder;
        assert_eq!(e.complete().action, Stop);
        e.has_next = true;
        assert_eq!(e.complete().action, Next);
        e.trial = false;
        e.song = 1 << 62;
        assert!(e.complete().report.is_none());
        assert_eq!(restart(true, true, false, PlaybackMode::InOrder), Next);
    }
    #[test]
    fn quality_and_trials() {
        use Availability::*;
        use Quality::*;
        assert_eq!(
            change_quality(
                Some(Playable),
                Some(Standard),
                TrialOnly,
                Some(Hires),
                Hires,
                true
            ),
            QualityDecision::KeepFull
        );
        assert_eq!(
            change_quality(
                Some(Playable),
                Some(Standard),
                Playable,
                Some(Standard),
                Hires,
                true
            ),
            QualityDecision::KeepQuality
        );
        assert_eq!(
            change_quality(
                Some(TrialOnly),
                Some(Hires),
                Playable,
                Some(Standard),
                Hires,
                true
            ),
            QualityDecision::Switch
        );
        assert!(excerpt(10000, 40000, Some(30000)));
        assert!(!excerpt(10000, 40000, Some(120000)));
    }
    #[test]
    fn radio_never_repeats_current_or_discarded() {
        let pick = |batch, fallback| radio_candidates(batch, vec![3], Some(2), vec![1], fallback);
        assert_eq!(pick(vec![1, 2, 3, 4, 4], true), [3]);
        assert_eq!(pick(vec![1, 2, 3], true), [0]);
        assert!(pick(vec![1, 2, 3], false).is_empty());
    }
}
