use super::*;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct AlbumDetail {
    pub id: u64,
    pub name: String,
    pub artists: Vec<String>,
    pub artist_refs: Vec<ArtistRef>,
    pub published_ms: Option<i64>,
    pub cover_url: Option<String>,
    pub tracks: Vec<TrackSummary>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ArtistDetail {
    pub biography: Option<String>,
    pub id: u64,
    pub name: String,
    pub cover_url: Option<String>,
    pub portrait_url: Option<String>,
    pub tracks: Vec<TrackSummary>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CatalogEntry {
    pub published_ms: Option<i64>,
    pub track_count: Option<u32>,
    pub id: u64,
    pub name: String,
    pub cover_url: Option<String>,
    pub artists: Vec<String>,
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

impl IeyCore {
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
        Ok(artists
            .into_iter()
            .map(|artist| CatalogEntry {
                published_ms: None,
                track_count: None,
                id: artist.id,
                name: artist.name,
                cover_url: artist.cover_url.or(artist.portrait_url),
                artists: vec![],
            })
            .collect())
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
