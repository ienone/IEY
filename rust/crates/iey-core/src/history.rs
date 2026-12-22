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

// The native journal owns tracks. The desktop view owns presentation
// metadata and passes indices. Both use the same stable merge and cutoff.
pub(crate) fn partition_recent<T>(
    mut rows: Vec<T>,
    key: impl Fn(&T) -> (u64, Option<i64>),
) -> (Vec<T>, Vec<T>) {
    rows.sort_by_key(|row| std::cmp::Reverse(key(row).1));
    let mut seen = std::collections::HashSet::new();
    rows.retain(|row| seen.insert(key(row).0));
    let older = rows.split_off(rows.len().min(RECENT_LIMIT));
    (rows, older)
}

pub fn recent_order(ids: &[u64], times: &[i64]) -> RecentOrder {
    let slots = (0..ids.len().min(times.len()) as u32).collect();
    let (current, archived) =
        partition_recent(slots, |&i| (ids[i as usize], Some(times[i as usize])));
    RecentOrder { current, archived }
}
