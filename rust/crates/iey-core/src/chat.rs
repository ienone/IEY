//! Per-room chat index. Payloads remain on the client. Each result projects
//! [previous messages..., batch...] into a stable, chronological view.
use std::collections::HashSet;
#[derive(Default)]
pub struct Chat {
    rows: Vec<ChatRow>,
    cursor: Option<String>,
}
pub struct ChatRow {
    pub key: String,
    pub time: i64,
    pub sender: Option<u64>,
    pub recommendation: bool,
}
pub struct ChatPage {
    pub rows: Vec<ChatRow>,
    pub history: bool,
    pub reading: bool,
    pub pair: bool,
    pub cursor: Option<String>,
    pub more: bool,
}
pub struct ChatUpdate {
    pub slots: Vec<u32>,
    pub unread: u32,
    pub cursor: Option<String>,
}
impl Chat {
    pub fn revoke(&mut self, key: String) {
        self.rows.retain(|r| r.key != key);
    }
    pub fn merge(&mut self, owner: Option<u64>, page: ChatPage) -> ChatUpdate {
        let last = self.rows.last().map_or(0, |r| r.time);
        let count = self.rows.len();
        let mut unread = 0;
        let mut seen = HashSet::new();
        let mut rows: Vec<_> = self
            .rows
            .drain(..)
            .chain(page.rows)
            .enumerate()
            .filter(|(i, line)| {
                if !seen.insert(line.key.clone()) {
                    return false;
                }
                if *i >= count
                    && !page.history
                    && !page.reading
                    && line.sender != owner
                    && (page.pair
                        || (line.time > last && line.sender.is_some() && !line.recommendation))
                {
                    unread += 1;
                }
                true
            })
            .collect();
        rows.sort_by_key(|(_, line)| line.time);
        if page.history && !page.pair {
            self.cursor = page
                .cursor
                .filter(|c| page.more && Some(c) != self.cursor.as_ref());
        }
        let start = rows.len().saturating_sub(500);
        let mut slots = Vec::with_capacity(rows.len() - start);
        for (i, line) in rows.into_iter().skip(start) {
            slots.push(i as u32);
            self.rows.push(line);
        }
        if self.rows.len() == 500 {
            self.cursor = None
        }
        ChatUpdate {
            slots,
            unread,
            cursor: self.cursor.clone(),
        }
    }
}
#[test]
fn live_replay_and_history_dont_double_count() {
    let row = |id: i64| ChatRow {
        key: id.to_string(),
        time: id,
        sender: Some(4),
        recommendation: false,
    };
    let page = |history, rows| ChatPage {
        history,
        rows,
        reading: false,
        pair: false,
        cursor: Some("page-1".into()),
        more: true,
    };
    let mut c = Chat::default();
    let first = c.merge(Some(3), page(true, vec![row(7), row(5)]));
    assert_eq!(first.slots, [1, 0]);
    assert_eq!(first.unread, 0);
    let live = c.merge(Some(3), page(false, vec![row(7), row(9), row(9)]));
    assert_eq!(live.unread, 1);
    assert_eq!(live.slots, [0, 1, 3]);
    assert_eq!(live.cursor.as_deref(), Some("page-1"));
    let old = c.merge(Some(3), page(true, vec![row(1)]));
    assert_eq!(old.cursor, None);
    c.revoke("9".into());
    let merged = c.merge(Some(3), page(true, (1..=510).map(row).collect()));
    assert_eq!(merged.slots.len(), 500);
    assert_eq!(c.rows.first().unwrap().time, 11);
}
