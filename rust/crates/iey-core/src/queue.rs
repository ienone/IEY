//! Queue slots identify occurrences, including repeated songs. The UI keeps the
//! song objects and applies these permutations only when order changes.
use std::collections::{HashMap, VecDeque};

pub fn shuffled_slots(size: i32, current: i32) -> Vec<i32> {
    let mut slots: Vec<_> = (0..size).collect();
    if (0..size).contains(&current) {
        slots.swap(0, current as usize);
        fastrand::shuffle(&mut slots[1..]);
    } else {
        fastrand::shuffle(&mut slots)
    }
    slots
}

pub fn skip_slot(size: i32, current: i32, delta: i32, radio: bool, in_order: bool) -> i32 {
    if size <= 0 {
        return -1;
    }
    let target = i64::from(current) + i64::from(delta);
    if (0..i64::from(size)).contains(&target) {
        target as i32
    } else if radio && target < 0 {
        0
    } else if radio || in_order {
        -1
    } else {
        target.rem_euclid(size.into()) as i32
    }
}

fn originals(ids: &[u64], slots: Option<Vec<i32>>, legacy: Option<Vec<u64>>) -> Option<Vec<i32>> {
    if let Some(order) = slots {
        if order.len() != ids.len() {
            return None;
        }
        let mut seen = vec![false; order.len()];
        for i in &order {
            if std::mem::replace(seen.get_mut(*i as usize)?, true) {
                return None;
            }
        }
        return Some(order);
    }
    let legacy = legacy.filter(|old| old.len() == ids.len())?;
    let mut occurrences = HashMap::<u64, VecDeque<i32>>::new();
    for (i, &id) in ids.iter().enumerate() {
        occurrences.entry(id).or_default().push_back(i as i32);
    }
    legacy
        .iter()
        .map(|id| occurrences.get_mut(id)?.pop_front())
        .collect()
}

pub struct QueueRestore {
    pub slot: i32,
    pub originals: Option<Vec<i32>>,
}
pub fn restore_queue(
    ids: Vec<u64>,
    song: u64,
    hint: i32,
    radio: bool,
    slots: Option<Vec<i32>>,
    legacy: Option<Vec<u64>>,
) -> Option<QueueRestore> {
    let slot = if ids.get(hint as usize) == Some(&song) {
        hint
    } else {
        ids.iter().position(|id| *id == song)? as i32
    };
    Some(QueueRestore {
        slot,
        originals: if radio {
            None
        } else {
            originals(&ids, slots, legacy)
        },
    })
}

// Where to insert relative to the anchor *after* removing an existing copy.
// A looping queue's tail is immediately before the current slot.
pub fn insertion_slot(size: i32, anchor: i32, next: bool, in_order: bool) -> i32 {
    if anchor < 0 {
        0
    } else if next {
        anchor + 1
    } else if in_order {
        size
    } else {
        anchor
    }
}
pub fn original_target(from: i32, target: i32, moving_forward: bool) -> i32 {
    target - i32::from(from < target) + i32::from(moving_forward)
}

#[derive(PartialEq, Debug)]
pub struct ResumePoint {
    pub position: i64,
    pub ended: bool,
}
pub fn resume_point(position: i64, duration: i64) -> ResumePoint {
    let position = position.clamp(0, duration.max(0));
    ResumePoint {
        position,
        ended: position > 0 && position == duration,
    }
}
