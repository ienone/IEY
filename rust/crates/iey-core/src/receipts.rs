//! Receipt keys are part of the existing on-disk format. A new arrival after
//! a local read or hide must become visible even if the service is still stale.
use std::collections::HashMap;
#[derive(Default)]
pub struct Receipts {
    pub marks: HashMap<String, i64>,
    pub counts: HashMap<String, i32>,
}
impl Receipts {
    pub fn update(&mut self, raw: HashMap<String, i32>) {
        for (tab, n) in raw {
            let key = format!("count/{tab}");
            let baseline = self.marks.get(&key).copied().unwrap_or(0);
            let n = if i64::from(n) < baseline {
                self.marks.remove(&key);
                n
            } else {
                n.saturating_sub(baseline as i32)
            };
            self.counts.insert(tab, n);
        }
    }
    pub fn read_tab(&mut self, tab: String) {
        let count = self.counts.insert(tab.clone(), 0).unwrap_or(0);
        if count > 0 {
            *self.marks.entry(format!("count/{tab}")).or_default() += i64::from(count)
        }
    }
    pub fn read_all(&mut self, now: i64, tabs: Vec<String>) {
        self.marks.retain(|k, _| !k.starts_with("read/"));
        self.marks.insert("all".into(), now);
        for tab in tabs {
            self.read_tab(tab)
        }
    }
    pub fn read_contact(
        &mut self,
        id: u64,
        through: i64,
        hide: bool,
        last_time: Option<i64>,
        last_count: i32,
    ) {
        let key = format!("read/{id}");
        let prior = self.marks.get(&key).copied().unwrap_or(-1);
        let seen = prior.max(self.marks.get("all").copied().unwrap_or(-1));
        let time = through.max(prior);
        self.marks.insert(key, time);
        if hide {
            self.marks.insert(format!("hidden/{id}"), time);
        }
        if last_time.is_some_and(|t| t > seen && t <= time) && last_count > 0 {
            let n = self.counts.entry("Private".into()).or_default();
            *n = n.saturating_sub(last_count).max(0);
        }
    }
}
#[test]
fn acknowledgements_and_new_letters() {
    let mut state = Receipts::default();
    let tab = "Private".to_string();
    state.update([(tab.clone(), 3)].into());
    state.read_contact(5, 200, true, Some(180), 2);
    state.read_contact(5, 180, true, Some(180), 2);
    assert_eq!(state.counts[&tab], 1);
    assert_eq!(state.marks["hidden/5"], 200);
    state.read_all(210, vec![tab.clone()]);
    state.update([(tab.clone(), 1)].into());
    assert_eq!(state.counts[&tab], 0);
    state.update([(tab.clone(), 0)].into());
    state.update([(tab.clone(), 2)].into());
    assert_eq!(state.counts[&tab], 2);
}
