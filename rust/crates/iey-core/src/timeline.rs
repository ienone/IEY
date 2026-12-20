//! One queue per playback session. A key identifies an occurrence, not a song.
//! UI clients keep metadata indexed by key. Moving/selecting never sends all songs.
use crate::{
    playback::PlaybackMode,
    queue::{insertion_slot, original_target, shuffled_slots, skip_slot},
};
use std::collections::HashSet;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Entry {
    pub key: i64,
    pub song: u64,
}
#[derive(Debug)]
pub struct Order {
    pub keys: Vec<i64>,
    pub original: Option<Vec<i64>>,
    pub slot: i32,
}
pub struct RowMove {
    pub start: i32,
    pub original_from: i32,
    pub original_to: i32,
}
struct Removal {
    entry: Entry,
    index: usize,
    original: Option<usize>,
    length: usize,
}

pub struct Timeline {
    rows: Vec<Entry>,
    original: Option<Vec<Entry>>,
    slot: i32,
    mode: PlaybackMode,
    radio: bool,
    removed: Option<Removal>,
    manual: HashSet<u64>,
}
impl Default for Timeline {
    fn default() -> Self {
        Self {
            rows: vec![],
            original: None,
            slot: -1,
            mode: PlaybackMode::ListLoop,
            radio: false,
            removed: None,
            manual: HashSet::new(),
        }
    }
}
fn index(rows: &[Entry], key: i64) -> i32 {
    rows.iter()
        .position(|r| r.key == key)
        .map_or(-1, |i| i as i32)
}
fn keys(rows: &[Entry]) -> Vec<i64> {
    rows.iter().map(|r| r.key).collect()
}
fn shuffle(rows: &[Entry], slot: i32) -> Vec<Entry> {
    shuffled_slots(rows.len() as i32, slot)
        .into_iter()
        .map(|i| rows[i as usize])
        .collect()
}
impl Timeline {
    pub fn order(&self) -> Order {
        Order {
            keys: keys(&self.rows),
            original: self.original.as_deref().map(keys),
            slot: self.slot,
        }
    }
    pub fn current(&self) -> Option<Entry> {
        self.rows.get(self.slot as usize).copied()
    }
    pub fn replace(
        &mut self,
        rows: Vec<Entry>,
        slot: i32,
        mode: PlaybackMode,
        radio: bool,
        original: Option<Vec<i32>>,
        manual: Vec<u64>,
    ) -> Order {
        let selected = rows.get(slot as usize).copied();
        let mut seen = HashSet::new();
        let prior = original
            .filter(|s| {
                !radio
                    && s.len() == rows.len()
                    && s.iter()
                        .all(|&i| (i as usize) < rows.len() && seen.insert(i))
            })
            .map(|s| s.into_iter().map(|i| rows[i as usize]).collect());
        self.rows = rows;
        self.slot = if selected.is_some() { slot } else { -1 };
        self.radio = radio;
        self.original = prior;
        self.removed = None;
        self.manual = manual.into_iter().collect();
        self.change_mode(mode)
    }
    pub fn change_mode(&mut self, mode: PlaybackMode) -> Order {
        self.mode = mode;
        if self.radio {
            return self.order();
        }
        let selected = self.current();
        match (mode == PlaybackMode::Shuffle, self.original.is_some()) {
            (true, false) => {
                let prior = std::mem::take(&mut self.rows);
                self.rows = if self.slot < 0 {
                    prior.clone()
                } else {
                    shuffle(&prior, self.slot)
                };
                self.original = Some(prior);
            }
            (false, true) => self.rows = self.original.take().unwrap(),
            _ => return self.order(),
        }
        self.slot = selected.map_or(-1, |r| index(&self.rows, r.key));
        self.removed = None;
        self.order()
    }
    pub fn select(&mut self, slot: i32) -> bool {
        if self.rows.get(slot as usize).is_none() {
            return false;
        }
        self.slot = slot;
        true
    }
    pub fn step(&mut self, delta: i32) -> i32 {
        let target = skip_slot(
            self.rows.len() as i32,
            self.slot,
            delta,
            self.radio,
            self.mode == PlaybackMode::InOrder,
        );
        self.select(target);
        target
    }
    pub fn append(&mut self, mut batch: Vec<Entry>) -> Order {
        batch.retain(|r| !self.manual.contains(&r.song));
        if let Some(ref mut orig) = self.original {
            orig.extend_from_slice(&batch);
            fastrand::shuffle(&mut batch);
        }
        self.rows.extend(batch);
        self.order()
    }
    pub fn enqueue(&mut self, entry: Entry, next: bool, detached: Option<Entry>) -> Option<Order> {
        let current = self.current().or(detached);
        if current.is_some_and(|r| r.song == entry.song) {
            return None;
        }
        let existing = self.rows.iter().find(|r| r.song == entry.song).copied();
        if existing.is_some() && !next {
            return None;
        }
        let added = existing.unwrap_or(entry);
        if existing.is_none() {
            self.manual.insert(entry.song);
        }
        let insert = |order: &mut Vec<Entry>| {
            if let Some(row) = existing {
                order.retain(|r| r.key != row.key);
            }
            let anchor = current.map_or(-1, |r| {
                let pos = index(order, r.key);
                if pos >= 0 {
                    pos
                } else {
                    order.insert(0, r);
                    0
                }
            });
            let slot = insertion_slot(
                order.len() as i32,
                anchor,
                next,
                self.mode == PlaybackMode::InOrder,
            );
            order.insert(slot as usize, added);
        };
        insert(&mut self.rows);
        if let Some(orig) = &mut self.original {
            insert(orig)
        }
        self.slot = index(&self.rows, current.unwrap_or(added).key);
        self.removed = None;
        self.radio = false;
        Some(self.order())
    }
    pub fn mode(&self) -> PlaybackMode {
        self.mode
    }
    pub fn is_radio(&self) -> bool {
        self.radio
    }
    pub fn has_next(&self) -> bool {
        if self.radio || self.mode == PlaybackMode::InOrder {
            (self.slot + 1) < self.rows.len() as i32
        } else {
            self.rows.len() > usize::from(self.slot >= 0)
        }
    }
    pub fn pending_entry(&self, i: i32) -> Option<Entry> {
        self.pending(i).map(|n| self.rows[n])
    }
    fn pending(&self, i: i32) -> Option<usize> {
        let start = (self.slot + 1) as usize;
        let len = self.rows.len();
        let count = if self.mode == PlaybackMode::InOrder {
            len - start
        } else {
            len - usize::from(self.slot >= 0)
        };
        (!self.radio && (i as usize) < count).then(|| (start + i as usize) % len)
    }
    pub fn clear_pending(&mut self, detached: Option<Entry>) -> Option<Order> {
        self.pending(0)?;
        if self.mode == PlaybackMode::InOrder {
            self.rows.truncate((self.slot + 1) as usize)
        } else {
            self.rows = self.current().or(detached).into_iter().collect()
        }
        if self.original.is_some() {
            self.original = Some(self.rows.clone())
        }
        self.slot = self.rows.len() as i32 - 1;
        self.removed = None;
        self.manual.clear();
        Some(self.order())
    }
    pub fn remove(&mut self, at: i32) -> Option<Order> {
        let pos = self.pending(at)?;
        let entry = self.rows.remove(pos);
        let original = self.original.as_mut().map(|rows| {
            let i = index(rows, entry.key) as usize;
            rows.remove(i);
            i
        });
        self.removed = Some(Removal {
            entry,
            index: pos,
            original,
            length: self.rows.len(),
        });
        if (pos as i32) < self.slot {
            self.slot -= 1
        }
        Some(self.order())
    }
    pub fn undo(&mut self, key: i64) -> Option<Order> {
        let old = self.removed.as_ref()?;
        if old.entry.key != key
            || self.rows[old.length..]
                .iter()
                .any(|r| r.song == old.entry.song)
        {
            return None;
        }
        if let (Some(rows), Some(i)) = (&mut self.original, old.original) {
            rows.insert(i, old.entry)
        }
        self.rows.insert(old.index, old.entry);
        if old.index as i32 <= self.slot {
            self.slot += 1
        }
        self.removed = None;
        Some(self.order())
    }
    pub fn move_pending(&mut self, from: i32, to: i32) -> Option<RowMove> {
        if from == to || self.slot < 0 {
            return None;
        }
        let src = self.pending(from)?;
        let dst = self.pending(to)?;
        let start = self.slot + 1;
        let mut plan = RowMove {
            start,
            original_from: -1,
            original_to: -1,
        };
        if let Some(orig) = &mut self.original {
            let a = index(orig, self.rows[src].key);
            let b = original_target(a, index(orig, self.rows[dst].key), from < to);
            let entry = orig.remove(a as usize);
            orig.insert(b as usize, entry);
            plan.original_from = a;
            plan.original_to = b;
        }
        let n = self.rows.len();
        let item = self.rows[src];
        let step = (to - from).signum();
        let mut cur = from;
        while cur != to {
            let next = cur + step;
            self.rows[(start + cur) as usize % n] = self.rows[(start + next) as usize % n];
            cur = next;
        }
        self.rows[dst] = item;
        self.removed = None;
        Some(plan)
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    fn rows() -> Vec<Entry> {
        [3, 7, 3, 9, 11]
            .into_iter()
            .enumerate()
            .map(|(i, song)| Entry {
                key: i as i64,
                song,
            })
            .collect()
    }
    #[test]
    fn circular_moves_keep_anchor_and_undo_survives_appends() {
        let mut q = Timeline::default();
        q.replace(rows(), 2, PlaybackMode::ListLoop, false, None, vec![]);
        q.move_pending(0, 3).unwrap();
        assert_eq!(q.order().keys, [1, 3, 2, 4, 0]);
        q.remove(2).unwrap();
        q.append(vec![Entry { key: 5, song: 21 }]);
        assert!(q.undo(1).is_some());
        assert_eq!(q.order().keys, [1, 3, 2, 4, 0, 5]);
        assert_eq!(q.current().unwrap().key, 2);
        q.remove(0).unwrap();
        q.replace(rows(), 2, PlaybackMode::InOrder, false, None, vec![]);
        assert!(q.undo(4).is_none());
        assert_eq!(q.step(3), -1);
        assert_eq!(q.current().unwrap().key, 2);
    }
    #[test]
    fn edits_under_shuffle_restore_edited_source_and_skip_manual_duplicates() {
        let mut q = Timeline::default();
        q.replace(
            rows(),
            2,
            PlaybackMode::Shuffle,
            false,
            Some(vec![4, 3, 2, 1, 0]),
            vec![],
        );
        q.move_pending(0, 2).unwrap();
        q.enqueue(Entry { key: 8, song: 33 }, true, None).unwrap();
        q.append(vec![Entry { key: 9, song: 33 }]);
        assert_eq!(
            q.change_mode(PlaybackMode::ListLoop).keys,
            [4, 2, 8, 1, 0, 3]
        );
        assert_eq!(q.step(1), 2);
        assert_eq!(q.current().unwrap().song, 33);
    }
}
