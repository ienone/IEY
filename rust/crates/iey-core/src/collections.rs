//! Session-local collection state. Epoch protects the account, revision protects
//! reads that race an edit in the same account. Never hold a lock during I/O.
use crate::{CatalogKind, IeyCore, IeyError, PlaylistDetail, Result, TrackSummary};
use std::{
    collections::{HashMap, HashSet, VecDeque},
    time::{Duration, Instant},
};
#[derive(Default)]
pub(crate) struct Collections {
    pub revision: u64,
    pub likes: Option<HashSet<u64>>,
    pub saved: HashMap<(CatalogKind, u64), (Instant, bool)>,
    pages: VecDeque<(Instant, usize, PlaylistDetail)>,
}
impl Collections {
    pub fn invalidate(&mut self) {
        self.revision = self.revision.wrapping_add(1);
        self.pages.clear();
    }
    pub fn remember(&mut self, page: &PlaylistDetail, limit: usize) {
        if page.offset != 0 || limit == 0 || limit > 100 || page.total_tracks > 10_000 {
            return;
        }
        self.pages
            .retain(|(_, _, p)| p.summary.id != page.summary.id);
        self.pages.push_front((Instant::now(), limit, page.clone()));
        self.pages.truncate(8);
    }
    pub fn page(&self, id: u64, limit: usize) -> Option<PlaylistDetail> {
        self.pages
            .iter()
            .find(|(when, n, p)| {
                p.summary.id == id && *n == limit && when.elapsed() < Duration::from_secs(30)
            })
            .map(|(_, _, p)| p.clone())
    }
    pub fn liked(&mut self, id: u64, value: bool) {
        self.invalidate();
        if let Some(likes) = &mut self.likes {
            if value {
                likes.insert(id);
            } else {
                likes.remove(&id);
            }
        }
    }
}
#[derive(serde::Serialize)]
pub struct Favorites {
    pub ids: Vec<u64>,
    pub tracks: Vec<TrackSummary>,
}
impl Favorites {
    fn ordered(ids: Vec<u64>, tracks: Vec<TrackSummary>) -> Self {
        let mut by_id: HashMap<_, _> = tracks.into_iter().map(|t| (t.id, t)).collect();
        let tracks = ids.iter().filter_map(|id| by_id.remove(id)).collect();
        Self { ids, tracks }
    }
}
impl IeyCore {
    pub async fn favorites(&self, owner: u64) -> Result<Favorites> {
        let (epoch, _) = self.owned_snapshot(owner)?;
        let revision = self.current(epoch)?.collections.revision;
        let ids = self.likelist(owner).await?;
        drop(self.current(epoch)?);
        let songs = self.together_tracks(owner, ids.clone()).await?;
        let mut state = self.current(epoch)?;
        if revision != state.collections.revision {
            return Err(IeyError::StaleSession);
        }
        state.collections.likes = Some(ids.iter().copied().collect());
        Ok(Favorites::ordered(ids, songs))
    }
    pub fn liked(&self, id: u64) -> Result<Option<bool>> {
        Ok(self
            .state()?
            .collections
            .likes
            .as_ref()
            .map(|ids| ids.contains(&id)))
    }
}
#[test]
fn listener_change_forgets_all_collection_data() {
    let mut s = crate::Session::default();
    s.collections.likes = Some([1, 2].into());
    s.collections.liked(1, false);
    assert_eq!(s.collections.likes, Some([2].into()));
    s.collections
        .saved
        .insert((CatalogKind::Artist, 5), (Instant::now(), true));
    s.advance().unwrap();
    assert!(s.collections.likes.is_none() && s.collections.saved.is_empty());
}
