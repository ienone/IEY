use super::*;

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize)]
pub struct AlbumDetail {
    pub id: u64,
    #[serde(rename = "title")]
    pub name: String,
    pub artists: Vec<String>,
    #[serde(rename = "artistRefs")]
    pub artist_refs: Vec<ArtistRef>,
    #[serde(rename = "published")]
    pub published_ms: Option<i64>,
    #[serde(rename = "cover")]
    pub cover_url: Option<String>,
    pub tracks: Vec<TrackSummary>,
}

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize)]
pub struct ArtistDetail {
    #[serde(rename = "description")]
    pub biography: Option<String>,
    pub id: u64,
    #[serde(rename = "title")]
    pub name: String,
    #[serde(rename = "cover")]
    pub cover_url: Option<String>,
    #[serde(rename = "portrait")]
    pub portrait_url: Option<String>,
    pub tracks: Vec<TrackSummary>,
}

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize)]
pub struct CatalogEntry {
    #[serde(rename = "published")]
    pub published_ms: Option<i64>,
    #[serde(rename = "size")]
    pub track_count: Option<u32>,
    pub id: u64,
    #[serde(rename = "title")]
    pub name: String,
    #[serde(rename = "cover")]
    pub cover_url: Option<String>,
    pub artists: Vec<String>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum CatalogKind {
    Album,
    Artist,
}

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize)]
pub struct SavedCatalogPage {
    pub items: Vec<CatalogEntry>,
    pub total: Option<u32>,
    pub more: bool,
}

#[derive(Deserialize)]
struct AlbumInfo {
    #[serde(rename = "publishTime")]
    published_ms: Option<i64>,
    #[serde(rename = "size")]
    track_count: Option<u32>,
    id: u64,
    name: String,
    artists: Vec<Named>,
    #[serde(rename = "picUrl")]
    cover_url: Option<String>,
}

#[derive(Deserialize)]
struct ArtistInfo {
    #[serde(rename = "briefDesc")]
    biography: Option<String>,
    id: u64,
    name: String,
    #[serde(rename = "picUrl")]
    cover_url: Option<String>,
    #[serde(rename = "img1v1Url")]
    portrait_url: Option<String>,
}

impl From<AlbumInfo> for CatalogEntry {
    fn from(album: AlbumInfo) -> Self {
        Self {
            published_ms: album.published_ms.filter(|time| *time != 0),
            track_count: album.track_count,
            id: album.id,
            name: album.name,
            cover_url: album.cover_url,
            artists: album
                .artists
                .into_iter()
                .map(|artist| artist.name)
                .collect(),
        }
    }
}

impl From<ArtistInfo> for CatalogEntry {
    fn from(artist: ArtistInfo) -> Self {
        Self {
            id: artist.id,
            name: artist.name,
            cover_url: artist
                .portrait_url
                .filter(|url| !url.trim().is_empty())
                .or(artist.cover_url),
            published_ms: None,
            track_count: None,
            artists: vec![],
        }
    }
}

fn saved_page<T: DeserializeOwned + Into<CatalogEntry>>(
    mut body: Value,
    offset: u32,
    limit: u32,
) -> Result<SavedCatalogPage> {
    let rows: Vec<T> = decode(body["data"].take())?;
    let total = body["count"]
        .as_u64()
        .or_else(|| body["total"].as_u64())
        .and_then(|count| u32::try_from(count).ok());
    let loaded = rows.len() as u32;
    let more = loaded > 0
        && body["hasMore"]
            .as_bool()
            .or_else(|| body["more"].as_bool())
            .unwrap_or_else(|| {
                total.map_or(loaded == limit, |n| offset.saturating_add(loaded) < n)
            });
    Ok(SavedCatalogPage {
        items: rows.into_iter().map(Into::into).collect(),
        total,
        more,
    })
}

impl IeyCore {
    pub async fn catalog_saved(&self, kind: CatalogKind, id: u64) -> Result<bool> {
        let (epoch, query) = self.authenticated_snapshot()?;
        let revision = {
            let state = self.current(epoch)?;
            if let Some((when, v)) = state.collections.saved.get(&(kind, id)) {
                if when.elapsed() < std::time::Duration::from_secs(30) {
                    return Ok(*v);
                }
            }
            state.collections.revision
        };
        let query = query.param("id", &id.to_string());
        let body = self.response(
            epoch,
            match kind {
                CatalogKind::Album => self.client.album_detail_dynamic(&query).await,
                CatalogKind::Artist => self.client.artist_detail_dynamic(&query).await,
            },
        )?;
        let data = body.get("data").filter(|v| v.is_object()).unwrap_or(&body);
        let result = data["isSub"]
            .as_bool()
            .or_else(|| data["followed"].as_bool())
            .ok_or_else(|| invalid("missing collection state"))?;
        let mut state = self.current(epoch)?;
        if state.collections.revision == revision {
            if state.collections.saved.len() >= 256 {
                state.collections.saved.clear()
            }
            state
                .collections
                .saved
                .insert((kind, id), (std::time::Instant::now(), result));
        }
        Ok(result)
    }

    pub async fn set_catalog_saved(
        &self,
        owner: u64,
        kind: CatalogKind,
        id: u64,
        saved: bool,
    ) -> Result<()> {
        let (epoch, query) = self.owned_snapshot(owner)?;
        let query = query
            .param("id", &id.to_string())
            .param("t", if saved { "1" } else { "2" });
        let response = match kind {
            CatalogKind::Album => self.client.album_sub(&query).await,
            CatalogKind::Artist => self.client.artist_sub(&query).await,
        };
        let result = self.response(epoch, response);
        let mut state = self.current(epoch)?;
        state.collections.invalidate();
        state.collections.saved.remove(&(kind, id));
        result?;
        state
            .collections
            .saved
            .insert((kind, id), (std::time::Instant::now(), saved));
        Ok(())
    }

    pub async fn saved_catalog(
        &self,
        kind: CatalogKind,
        offset: u32,
        limit: u32,
    ) -> Result<SavedCatalogPage> {
        let (epoch, query) = self.authenticated_snapshot()?;
        let query = query
            .param("offset", &offset.to_string())
            .param("limit", &limit.to_string());
        match kind {
            CatalogKind::Album => saved_page::<AlbumInfo>(
                self.response(epoch, self.client.album_sublist(&query).await)?,
                offset,
                limit,
            ),
            CatalogKind::Artist => saved_page::<ArtistInfo>(
                self.response(epoch, self.client.artist_sublist(&query).await)?,
                offset,
                limit,
            ),
        }
    }

    pub async fn artist_albums(
        &self,
        id: u64,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<CatalogEntry>> {
        let (epoch, query) = self.snapshot()?;
        let query = query
            .param("id", &id.to_string())
            .param("offset", &offset.to_string())
            .param("limit", &limit.to_string());
        let mut body = self.response(epoch, self.client.artist_album(&query).await)?;
        let albums: Vec<AlbumInfo> = decode(body["hotAlbums"].take())?;
        Ok(albums.into_iter().map(CatalogEntry::from).collect())
    }

    pub async fn search_albums(
        &self,
        keywords: &str,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<CatalogEntry>> {
        let body = self.search(keywords, "10", offset, limit).await?;
        let albums: Vec<AlbumInfo> = search_rows(&body, "albums", "albumCount")?;
        Ok(albums.into_iter().map(CatalogEntry::from).collect())
    }

    pub async fn search_artists(
        &self,
        keywords: &str,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<CatalogEntry>> {
        let body = self.search(keywords, "100", offset, limit).await?;
        let artists: Vec<ArtistInfo> = search_rows(&body, "artists", "artistCount")?;
        Ok(artists.into_iter().map(CatalogEntry::from).collect())
    }

    pub async fn album_detail(&self, album_id: u64) -> Result<AlbumDetail> {
        #[derive(Deserialize)]
        struct Response {
            album: AlbumInfo,
            songs: Vec<TrackSummary>,
        }
        let (epoch, query) = self.snapshot()?;
        let query = query.param("id", &album_id.to_string());
        let Response { album, songs } =
            decode(self.response(epoch, self.client.album(&query).await)?)?;
        if album.id != album_id {
            return Err(invalid("album ID mismatch"));
        }
        Ok(AlbumDetail {
            id: album.id,
            name: album.name,
            artist_refs: artist_refs(&album.artists),
            published_ms: album.published_ms.filter(|time| *time != 0),
            artists: album
                .artists
                .into_iter()
                .map(|artist| artist.name)
                .collect(),
            cover_url: album.cover_url,
            tracks: songs,
        })
    }

    pub async fn artist_songs(
        &self,
        id: u64,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<TrackSummary>> {
        let (epoch, query) = self.snapshot()?;
        let query = query
            .param("id", &id.to_string())
            .param("order", "time")
            .param("offset", &offset.to_string())
            .param("limit", &limit.to_string());
        let mut body = self.response(epoch, self.client.artist_songs(&query).await)?;
        decode(body["songs"].take())
    }

    pub async fn artist_top_songs(&self, artist_id: u64) -> Result<ArtistDetail> {
        #[derive(Deserialize)]
        struct Response {
            artist: ArtistInfo,
            #[serde(rename = "hotSongs")]
            tracks: Vec<TrackSummary>,
        }
        let (epoch, query) = self.snapshot()?;
        let query = query.param("id", &artist_id.to_string());
        let Response { artist, tracks } =
            decode(self.response(epoch, self.client.artists(&query).await)?)?;
        if artist.id != artist_id {
            return Err(invalid("artist ID mismatch"));
        }
        let portrait = artist.portrait_url.filter(|url| !url.trim().is_empty());
        Ok(ArtistDetail {
            biography: artist.biography,
            id: artist.id,
            name: artist.name,
            cover_url: artist
                .cover_url
                .filter(|url| !url.trim().is_empty())
                .or_else(|| portrait.clone()),
            portrait_url: portrait,
            tracks,
        })
    }
}
