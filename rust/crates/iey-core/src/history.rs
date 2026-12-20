//! Playback samples come from the decoder clock. Never count a seek or a listener switch.
#[derive(Default)]
pub struct HeardTime {
    key: (i32, Option<u64>),
    previous: Option<i64>,
    total_ms: u64,
}
impl HeardTime {
    pub fn discontinuity(&mut self) {
        self.previous = None;
    }
    /// The returned milliseconds are also used for per-day listening statistics.
    pub fn sample(
        &mut self,
        version: i32,
        owner: Option<u64>,
        position: i64,
        playing: bool,
    ) -> u32 {
        if self.key != (version, owner) {
            *self = Self {
                key: (version, owner),
                ..Self::default()
            };
        }
        let delta = self
            .previous
            .and_then(|last| position.checked_sub(last))
            .filter(|delta| (1..=2000).contains(delta))
            .unwrap_or_default();
        self.total_ms += delta as u64;
        self.previous = playing.then_some(position);
        delta as u32
    }
    pub fn finish(&mut self, version: i32, owner: Option<u64>) -> u32 {
        let old = std::mem::take(self);
        if old.key == (version, owner) {
            (old.total_ms / 1000) as u32
        } else {
            0
        }
    }
}

pub const RECENT_LIMIT: usize = 100;

#[derive(Debug, PartialEq, serde::Serialize)]
pub struct RecentOrder {
    pub current: Vec<u32>,
    pub archived: Vec<u32>,
}

// New rows precede existing ones, so stable sorting keeps the update on ties.
// Return indices only. Artwork and track metadata stay in the client's snapshot.
pub fn recent_order(ids: &[u64], times: &[i64]) -> RecentOrder {
    let mut order: Vec<_> = (0..ids.len().min(times.len()) as u32).collect();
    order.sort_by_key(|&i| std::cmp::Reverse(times[i as usize]));
    let mut seen = std::collections::HashSet::new();
    order.retain(|&i| seen.insert(ids[i as usize]));
    let archived = order.split_off(order.len().min(RECENT_LIMIT));
    RecentOrder {
        current: order,
        archived,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn excludes_seeks_pauses_and_old_sessions() {
        let mut clock = HeardTime::default();
        for (ms, on) in [
            (0, true),
            (500, false),
            (3000, true),
            (3500, true),
            (9000, true),
        ] {
            clock.sample(1, Some(2), ms, on);
        }
        clock.discontinuity();
        clock.sample(1, Some(2), 10000, true);
        assert_eq!(clock.finish(1, Some(2)), 1);
        assert_eq!(clock.finish(1, Some(2)), 0);
        clock.sample(2, Some(2), 0, true);
        clock.sample(2, Some(2), 1500, true);
        assert_eq!(clock.finish(2, Some(3)), 0);
    }
    #[test]
    fn history_keeps_latest_occurrence_and_archives_old_rows() {
        let ids: Vec<u64> = (0..101).chain([2]).collect();
        let result = recent_order(&ids, &(0..102).collect::<Vec<_>>());
        assert_eq!(result.current[0], 101);
        assert_eq!(result.archived, [0]);
        assert_eq!(recent_order(&[2, 2], &[10, 10]).current, [0]);
    }
}
