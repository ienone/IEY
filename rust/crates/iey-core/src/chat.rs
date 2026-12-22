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
