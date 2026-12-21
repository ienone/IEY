use super::*;

#[derive(Deserialize)]
#[serde(tag = "section", rename_all = "snake_case")]
pub enum Request {
    Charts,
    Songs,
    Terms {
        query: String,
    },
    Single {
        id: u64,
    },
    Portrait {
        id: u64,
    },
    ArtistSongs {
        id: u64,
        offset: u32,
    },
    Hearts {
        id: u64,
    },
    Qualities {
        id: u64,
    },
    CommentCount {
        id: u64,
    },
    TrackCover {
        id: u64,
    },
    Context {
        id: u64,
    },
    Metadata {
        id: u64,
    },
    Recommended,
    Categories,
    Discover {
        category: String,
        offset: u32,
        featured: bool,
        before: u64,
    },
    New {
        region: u32,
    },
    Albums {
        offset: u32,
    },
    Artists {
        offset: u32,
    },
    Album {
        id: u64,
    },
    Artist {
        id: u64,
    },
    ArtistAlbums {
        id: u64,
        offset: u32,
    },
    Search {
        kind: String,
        query: String,
        offset: u32,
        limit: Option<u32>,
    },
    PlaylistSongs {
        ids: Vec<u64>,
    },
    Playlist {
        id: u64,
        offset: usize,
        #[serde(default)]
        limit: Option<usize>,
    },
    Lyrics {
        id: u64,
    },
    Similar {
        id: u64,
    },
    Info {
        id: u64,
    },
}

pub(super) async fn execute(request: Request) -> Result<Value, BridgeError> {
    use Request::*;
    let api = &*CORE;
    let result = match request {
        Charts => json!(api.official_charts().await.map_err(failure)?),
        Songs => json!(api.personalized_new_songs(18).await.map_err(failure)?),
        Recommended => json!(api.personalized_playlists(24).await.map_err(failure)?),
        Categories => json!(api.playlist_categories().await.map_err(failure)?),
        Discover {
            category,
            offset,
            featured,
            before,
        } => json!(api
            .browse_playlists(&category, featured, offset, before, 24)
            .await
            .map_err(failure)?),
        New { region } => json!(api
            .new_releases(region)
            .await
            .map_err(failure)?
            .into_iter()
            .map(|e| e.song)
            .collect::<Vec<_>>()),
        Albums { offset } => json!(api
            .saved_catalog(CatalogKind::Album, offset, 24)
            .await
            .map_err(failure)?),
        Artists { offset } => json!(api
            .saved_catalog(CatalogKind::Artist, offset, 24)
            .await
            .map_err(failure)?),
        Album { id } => json!(api.album_detail(id).await.map_err(failure)?),
        Portrait { id } => {
            let d = api.artist_top_songs(id).await.map_err(failure)?;
            json!(d.portrait_url.or(d.cover_url))
        }
        Artist { id } => json!(api.artist_top_songs(id).await.map_err(failure)?),
        ArtistAlbums { id, offset } => {
            json!(api.artist_albums(id, offset, 24).await.map_err(failure)?)
        }
        Search {
            kind,
            query,
            offset,
            limit,
        } => match kind.as_str() {
            "lyrics" => json!(api
                .lyric_search(&query, offset, 24)
                .await
                .map_err(failure)?),
            "artist" => json!(api
                .search_artists(&query, offset, 24)
                .await
                .map_err(failure)?),
            "album" => json!(api
                .search_albums(&query, offset, 24)
                .await
                .map_err(failure)?),
            "playlist" => json!(api
                .search_playlists(&query, offset, 24)
                .await
                .map_err(failure)?),
            _ => json!(api
                .search_tracks(&query, offset, limit.unwrap_or(24))
                .await
                .map_err(failure)?),
        },
        PlaylistSongs { ids } => json!(api.playlist_songs(ids).await.map_err(failure)?),
        Playlist { id, offset, limit } => json!(api
            .playlist_detail(id, offset, limit.unwrap_or(100))
            .await
            .map_err(failure)?),
        Lyrics { id } => lyrics(api.lyrics(id).await.map_err(failure)?),
        Terms { query } => json!(api.search_terms(query).await.map_err(failure)?),
        Single { id } => json!([api.track_detail(id).await.map_err(failure)?]),
        ArtistSongs { id, offset } => {
            json!(api.artist_songs(id, offset, 24).await.map_err(failure)?)
        }
        Hearts { id } => json!(api.song_hearts(id).await.map_err(failure)?),
        Qualities { id } => json!(api.song_qualities(id).await.map_err(failure)?),
        CommentCount { id } => json!(api.song_comment_count(id).await.map_err(failure)?),
        // A playlist's own artwork can return 403 even for its owner.
        TrackCover { id } => {
            let page = api.playlist_detail(id, 0, 1).await.map_err(failure)?;
            json!(page.tracks.into_iter().find_map(|song| song.cover_url))
        }
        Context { id } => json!(
            api.song_context(id, "playlists".into())
                .await
                .map_err(failure)?
                .playlists
        ),
        Metadata { id } => {
            let d = api
                .song_context(id, "metadata".into())
                .await
                .map_err(failure)?;
            json!({"aliases":d.aliases,"published":d.published_ms})
        }
        Similar { id } => json!(api.similar_tracks(id).await.map_err(failure)?),
        Info { id } => json!(
            api.song_context(id, "credits".into())
                .await
                .map_err(failure)?
                .credits
        ),
    };
    Ok(result)
}
