use super::*;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct AlbumDetail {
    pub id: u64,
    pub name: String,
    pub artists: Vec<String>,
    pub cover_url: Option<String>,
    pub tracks: Vec<TrackSummary>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ArtistDetail {
    pub id: u64,
    pub name: String,
    pub cover_url: Option<String>,
    pub tracks: Vec<TrackSummary>,
}

#[derive(Deserialize)]
struct AlbumInfo {
    id: u64,
    name: String,
    artists: Vec<Named>,
    #[serde(rename = "picUrl")]
    cover_url: Option<String>,
}

#[derive(Deserialize)]
struct ArtistInfo {
    id: u64,
    name: String,
    #[serde(rename = "picUrl")]
    cover_url: Option<String>,
    #[serde(rename = "img1v1Url")]
    portrait_url: Option<String>,
}

impl IeyCore {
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
        Ok(ArtistDetail {
            id: artist.id,
            name: artist.name,
            cover_url: artist.cover_url.or(artist.portrait_url),
            tracks,
        })
    }
}
