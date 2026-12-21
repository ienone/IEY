use super::*;
use std::collections::HashMap;
use std::ops::Range;

mod collections;
mod daily;
mod details;
mod discovery;
mod listening;
mod playlist_edit;

pub use daily::DailySelection;
pub use details::{AlbumDetail, ArtistDetail, CatalogEntry, CatalogKind, SavedCatalogPage};
pub use discovery::{NewRelease, PlaylistCategory, PlaylistPage};
pub use listening::{PlayRecordEntry, RecentPlay};
pub use playlist_edit::PlaylistAddition;

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize)]
pub struct ArtistRef {
    pub id: u64,
    pub name: String,
}

fn artist_refs(artists: &[Named]) -> Vec<ArtistRef> {
    artists
        .iter()
        .filter_map(|artist| {
            artist.id.filter(|id| *id > 0).map(|id| ArtistRef {
                id,
                name: artist.name.clone(),
            })
        })
        .collect()
}

#[derive(Clone, Debug, Deserialize, PartialEq, Eq, serde::Serialize)]
#[serde(from = "Track")]
pub struct TrackSummary {
    pub id: u64,
    #[serde(rename = "title")]
    pub name: String,
    pub artists: Vec<String>,
    pub album: String,
    #[serde(rename = "cover")]
    pub cover_url: Option<String>,
    #[serde(rename = "duration")]
    pub duration_ms: u64,
    #[serde(rename = "artistRefs")]
    pub artist_refs: Vec<ArtistRef>,
    #[serde(rename = "albumId")]
    pub album_id: Option<u64>,
}

#[derive(Deserialize)]
struct Track {
    id: u64,
    name: String,
    #[serde(alias = "artists")]
    ar: Vec<Named>,
    #[serde(alias = "album")]
    al: Album,
    #[serde(alias = "duration")]
    dt: u64,
}
#[derive(Deserialize)]
struct Album {
    id: Option<u64>,
    name: String,
    #[serde(rename = "picUrl")]
    cover_url: Option<String>,
    #[serde(rename = "publishTime")]
    published_ms: Option<i64>,
}
impl From<Track> for TrackSummary {
    fn from(t: Track) -> Self {
        Self {
            id: t.id,
            name: t.name,
            artist_refs: artist_refs(&t.ar),
            album_id: t.al.id.filter(|id| *id > 0),
            artists: t.ar.into_iter().map(|a| a.name).collect(),
            album: t.al.name,
            cover_url: t.al.cover_url,
            duration_ms: t.dt,
        }
    }
}

#[derive(Clone, Debug, Deserialize, PartialEq, Eq, serde::Serialize)]
#[serde(from = "PlaylistFields")]
pub struct PlaylistSummary {
    pub id: u64,
    #[serde(rename = "title")]
    pub name: String,
    #[serde(rename = "favorites", serialize_with = "serialize_favorites")]
    pub special_type: u32,
    #[serde(rename = "size")]
    pub track_count: u64,
    #[serde(rename = "cover")]
    pub cover_url: Option<String>,
    #[serde(rename = "owner")]
    pub creator_id: Option<u64>,
    #[serde(rename = "by")]
    pub creator_name: Option<String>,
    #[serde(rename = "saved")]
    pub subscribed: Option<bool>,
}

fn serialize_favorites<S: serde::Serializer>(
    kind: &u32,
    serializer: S,
) -> std::result::Result<S::Ok, S::Error> {
    serializer.serialize_bool(*kind == 5)
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct PlaylistFields {
    id: u64,
    name: String,
    #[serde(default)]
    special_type: u32,
    track_count: u64,
    #[serde(alias = "picUrl")]
    cover_img_url: Option<String>,
    user_id: Option<u64>,
    creator: Option<PlaylistCreator>,
    subscribed: Option<bool>,
}

#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct PlaylistCreator {
    user_id: Option<u64>,
    nickname: Option<String>,
}

impl From<PlaylistFields> for PlaylistSummary {
    fn from(list: PlaylistFields) -> Self {
        let creator = list.creator.unwrap_or_default();
        Self {
            id: list.id,
            name: list.name,
            special_type: list.special_type,
            track_count: list.track_count,
            cover_url: list.cover_img_url,
            creator_id: list.user_id.filter(|id| *id > 0).or(creator.user_id),
            creator_name: creator.nickname,
            subscribed: list.subscribed,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize)]
pub struct PlaylistDetail {
    pub summary: PlaylistSummary,
    #[serde(rename = "cover")]
    pub cover_url: Option<String>,
    #[serde(rename = "total")]
    pub total_tracks: usize,
    #[serde(skip_serializing)]
    pub offset: usize,
    pub tracks: Vec<TrackSummary>,
    #[serde(rename = "by")]
    pub creator_name: Option<String>,
    pub description: Option<String>,
    #[serde(rename = "ids")]
    pub track_ids: Option<Vec<u64>>,
}

fn page(len: usize, offset: usize, limit: usize) -> Range<usize> {
    let start = offset.min(len);
    start..start.saturating_add(limit).min(len)
}

fn search_rows<T: DeserializeOwned>(body: &Value, rows: &str, count: &str) -> Result<Vec<T>> {
    let result = &body["result"];
    match result.get(rows) {
        Some(v) => decode(v.clone()),
        None if result[count].as_u64() == Some(0) => Ok(vec![]),
        None => Err(invalid(format!("search result missing {rows}"))),
    }
}

impl IeyCore {
    pub async fn toplists(&self) -> Result<Vec<PlaylistSummary>> {
        let (epoch, query) = self.snapshot()?;
        let mut body = self.response(epoch, self.client.toplist(&query).await)?;
        decode(body["list"].take())
    }

    pub async fn official_charts(&self) -> Result<Vec<PlaylistSummary>> {
        let mut charts: HashMap<_, _> = self
            .toplists()
            .await?
            .into_iter()
            .map(|row| (row.id, row))
            .collect();
        Ok([19723756, 3779629, 3778678, 2884035]
            .into_iter()
            .filter_map(|id| charts.remove(&id))
            .collect())
    }

    async fn search(&self, keywords: &str, kind: &str, offset: u32, limit: u32) -> Result<Value> {
        let (epoch, q) = self.snapshot()?;
        let q = q
            .param("keywords", keywords)
            .param("type", kind)
            .param("offset", &offset.to_string())
            .param("limit", &limit.to_string());
        self.response(epoch, self.client.cloudsearch(&q).await)
    }
    pub async fn search_tracks(
        &self,
        keywords: &str,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<TrackSummary>> {
        let body = self.search(keywords, "1", offset, limit).await?;
        search_rows(&body, "songs", "songCount")
    }
    pub async fn search_playlists(
        &self,
        keywords: &str,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<PlaylistSummary>> {
        let body = self.search(keywords, "1000", offset, limit).await?;
        search_rows(&body, "playlists", "playlistCount")
    }
    pub async fn playlist_detail(
        &self,
        id: u64,
        offset: usize,
        limit: usize,
    ) -> Result<PlaylistDetail> {
        #[derive(Deserialize)]
        struct TrackId {
            id: u64,
        }
        #[derive(Deserialize)]
        struct Details {
            #[serde(flatten)]
            summary: PlaylistSummary,
            #[serde(rename = "trackIds")]
            ids: Vec<TrackId>,
            description: Option<String>,
        }
        let (epoch, q) = self.snapshot()?;
        let revision = {
            let state = self.current(epoch)?;
            if offset == 0 && limit > 0 {
                if let Some(page) = state.collections.page(id, limit) {
                    return Ok(page);
                }
            }
            state.collections.revision
        };
        let mut body = self.response(
            epoch,
            self.client
                .playlist_detail(&q.clone().param("id", &id.to_string()))
                .await,
        )?;
        let details: Details = decode(body["playlist"].take())?;
        if details.summary.id != id {
            return Err(invalid("playlist ID mismatch"));
        }
        let ids: Vec<_> = details.ids.into_iter().map(|track| track.id).collect();
        let range = page(ids.len(), offset, limit);
        let tracks = self.ordered_tracks(epoch, q, &ids[range.clone()]).await?;
        let page = PlaylistDetail {
            cover_url: details.summary.cover_url.clone(),
            creator_name: details.summary.creator_name.clone(),
            summary: details.summary,
            total_tracks: ids.len(),
            offset: range.start,
            tracks,
            description: details.description,
            track_ids: (range.end < ids.len()).then_some(ids),
        };
        let mut state = self.current(epoch)?;
        if revision == state.collections.revision {
            state.collections.remember(&page, limit)
        }
        Ok(page)
    }

    pub async fn playlist_songs(&self, ids: Vec<u64>) -> Result<Vec<TrackSummary>> {
        let (epoch, q) = self.snapshot()?;
        self.ordered_tracks(epoch, q, &ids).await
    }

    async fn song_batch(&self, epoch: u64, q: Query, ids: &[u64]) -> Result<Vec<TrackSummary>> {
        let ids = ids.iter().map(u64::to_string).collect::<Vec<_>>().join(",");
        let mut body =
            self.response(epoch, self.client.song_detail(&q.param("ids", &ids)).await)?;
        decode(body["songs"].take())
    }

    pub async fn together_tracks(&self, owner: u64, ids: Vec<u64>) -> Result<Vec<TrackSummary>> {
        let (epoch, q) = self.owned_snapshot(owner)?;
        let mut tracks = Vec::with_capacity(ids.len());
        for chunk in ids.chunks(500) {
            tracks.extend(self.song_batch(epoch, q.clone(), chunk).await?);
        }
        Ok(tracks)
    }

    async fn ordered_tracks(&self, epoch: u64, q: Query, ids: &[u64]) -> Result<Vec<TrackSummary>> {
        let mut tracks = Vec::with_capacity(ids.len());
        for chunk in ids.chunks(500) {
            let songs = self.song_batch(epoch, q.clone(), chunk).await?;
            if songs.iter().map(|song| song.id).eq(chunk.iter().copied()) {
                tracks.extend(songs);
                continue;
            }
            let by_id: HashMap<_, _> = songs.into_iter().map(|track| (track.id, track)).collect();
            for expected in chunk {
                let song = by_id
                    .get(expected)
                    .ok_or_else(|| invalid(format!("song_detail missing ID {expected}")))?;
                tracks.push(song.clone());
            }
        }
        Ok(tracks)
    }
}

#[derive(Deserialize)]
struct NewSong {
    song: TrackSummary,
    #[serde(rename = "picUrl")]
    cover_url: Option<String>,
}

impl IeyCore {
    pub async fn personalized_playlists(&self, limit: usize) -> Result<Vec<PlaylistSummary>> {
        let (epoch, query) = self.snapshot()?;
        let mut body = self.response(
            epoch,
            self.client
                .personalized(&query.param("limit", &limit.to_string()))
                .await,
        )?;
        let mut playlists: Vec<PlaylistSummary> = decode(body["result"].take())?;
        playlists.truncate(limit);
        Ok(playlists)
    }

    pub async fn personalized_new_songs(&self, limit: usize) -> Result<Vec<TrackSummary>> {
        let (epoch, query) = self.snapshot()?;
        let mut body = self.response(
            epoch,
            self.client
                .personalized_newsong(&query.param("limit", &limit.to_string()))
                .await,
        )?;
        let songs: Vec<NewSong> = decode(body["result"].take())?;
        Ok(songs
            .into_iter()
            .take(limit)
            .map(|row| {
                let mut track = row.song;
                track.cover_url = track.cover_url.or(row.cover_url);
                track
            })
            .collect())
    }

    pub async fn user_playlists(&self, user_id: u64) -> Result<Vec<PlaylistSummary>> {
        #[derive(Deserialize)]
        struct Page {
            playlist: Vec<PlaylistSummary>,
            more: bool,
        }
        let (epoch, query) = self.snapshot()?;
        let query = query
            .param("uid", &user_id.to_string())
            .param("limit", "100");
        let mut playlists = Vec::new();
        let mut seen = std::collections::HashSet::new();
        let mut offset = 0;
        loop {
            let page: Page = decode(
                self.response(
                    epoch,
                    self.client
                        .user_playlist(&query.clone().param("offset", &offset.to_string()))
                        .await,
                )?,
            )?;
            offset += page.playlist.len();
            let before = playlists.len();
            playlists.extend(page.playlist.into_iter().filter(|p| seen.insert(p.id)));
            if !page.more {
                return Ok(playlists);
            }
            if before == playlists.len() {
                return Err(invalid("user playlist page made no progress"));
            }
        }
    }

    pub async fn lyric_search(
        &self,
        keywords: &str,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<TrackSummary>> {
        let body = self.search(keywords, "1006", offset, limit).await?;
        search_rows(&body, "songs", "songCount")
    }

    pub async fn radio_mode(&self, owner: u64, mode: String) -> Result<Vec<TrackSummary>> {
        let (epoch, q) = self.owned_snapshot(owner)?;
        let (mode, scene) = match mode.as_str() {
            "FAMILIAR" | "EXPLORE" => (mode.as_str(), ""),
            "EXERCISE" | "FOCUS" | "NIGHT_EMO" => ("SCENE_RCMD", mode.as_str()),
            _ => return Err(invalid("unknown radio mode")),
        };
        let q = q.param("mode", mode).param("submode", scene);
        let mut body = self.response(epoch, self.client.personal_fm_mode(&q).await)?;
        decode(body["data"].take())
    }

    pub async fn dislike_daily(&self, owner: u64, song: u64) -> Result<()> {
        let (epoch, q) = self.owned_snapshot(owner)?;
        self.response(
            epoch,
            self.client
                .recommend_songs_dislike(&q.param("id", &song.to_string()))
                .await,
        )?;
        Ok(())
    }

    pub async fn personal_fm(&self) -> Result<Vec<TrackSummary>> {
        let (epoch, query) = self.snapshot()?;
        let mut body = self.response(epoch, self.client.personal_fm(&query).await)?;
        decode(body["data"].take())
    }
}

// Each search, collection or comment feed owns an independent cursor.
#[derive(Default)]
pub struct PageIndex(std::collections::HashSet<u64>);
impl PageIndex {
    pub fn accept(&mut self, ids: Vec<u64>) -> Vec<u32> {
        ids.into_iter()
            .enumerate()
            .filter_map(|(i, id)| self.0.insert(id).then_some(i as u32))
            .collect()
    }
}
#[test]
fn paging_deduplicates_within_and_between_pages() {
    let mut index = PageIndex::default();
    assert_eq!(index.accept(vec![2, 2, 7]), [0, 2]);
    assert_eq!(index.accept(vec![7, 9]), [1]);
    assert!(index.accept(vec![7, 9]).is_empty());
}
pub(crate) use playlist_edit::Creation;

pub fn search_history(terms: Vec<String>, query: Option<String>) -> Vec<String> {
    let mut result = vec![];
    let mut seen = std::collections::HashSet::new();
    for value in query.into_iter().chain(terms.into_iter().take(12)) {
        let term = value.split_whitespace().collect::<Vec<_>>().join(" ");
        if term.is_empty() || term.encode_utf16().count() > 160 || !seen.insert(term.to_lowercase())
        {
            continue;
        }
        result.push(term);
        if result.len() == 12 {
            break;
        }
    }
    result
}
#[test]
fn recent_searches_promote_without_duplicates() {
    let terms = vec!["Artist".into(), "  B \t C ".into()];
    assert_eq!(
        search_history(terms, Some(" artist  ".into())),
        ["artist", "B C"]
    );
}
