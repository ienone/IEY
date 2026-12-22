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

pub(super) async fn execute(request: Request) -> Response {
    use Request::*;
    let api = &*CORE;
    match request {
        Charts => data(api.official_charts().await?),
        Songs => data(api.personalized_new_songs(18).await?),
        Recommended => data(api.personalized_playlists(24).await?),
        Categories => data(api.playlist_categories().await?),
        Discover {
            category,
            offset,
            featured,
            before,
        } => data(
            api.browse_playlists(&category, featured, offset, before, 24)
                .await?,
        ),
        New { region } => data(
            api.new_releases(region)
                .await?
                .into_iter()
                .map(|e| e.song)
                .collect::<Vec<_>>(),
        ),
        Albums { offset } => data(api.saved_catalog(CatalogKind::Album, offset, 24).await?),
        Artists { offset } => data(api.saved_catalog(CatalogKind::Artist, offset, 24).await?),
        Album { id } => data(api.album_detail(id).await?),
        Portrait { id } => {
            let d = api.artist_top_songs(id).await?;
            data(d.portrait_url.or(d.cover_url))
        }
        Artist { id } => data(api.artist_top_songs(id).await?),
        ArtistAlbums { id, offset } => data(api.artist_albums(id, offset, 24).await?),
        Search {
            kind,
            query,
            offset,
            limit,
        } => match kind.as_str() {
            "lyrics" => data(api.lyric_search(&query, offset, 24).await?),
            "artist" => data(api.search_artists(&query, offset, 24).await?),
            "album" => data(api.search_albums(&query, offset, 24).await?),
            "playlist" => data(api.search_playlists(&query, offset, 24).await?),
            _ => data(
                api.search_tracks(&query, offset, limit.unwrap_or(24))
                    .await?,
            ),
        },
        PlaylistSongs { ids } => data(api.playlist_songs(ids).await?),
        Playlist { id, offset, limit } => data(
            api.playlist_detail(id, offset, limit.unwrap_or(100))
                .await?,
        ),
        Lyrics { id } => data(api.lyrics(id).await?.lines),
        Terms { query } => data(api.search_terms(query).await?),
        Single { id } => data([api.track_detail(id).await?]),
        ArtistSongs { id, offset } => data(api.artist_songs(id, offset, 24).await?),
        Hearts { id } => data(api.song_hearts(id).await?),
        Qualities { id } => data(api.song_qualities(id).await?),
        CommentCount { id } => data(api.song_comment_count(id).await?),
        // A playlist's own artwork can return 403 even for its owner.
        TrackCover { id } => {
            let page = api.playlist_detail(id, 0, 1).await?;
            data(page.tracks.into_iter().find_map(|song| song.cover_url))
        }
        Context { id } => data(api.song_context(id, "playlists".into()).await?.playlists),
        Metadata { id } => {
            let d = api.song_context(id, "metadata".into()).await?;
            #[derive(Serialize)]
            struct Metadata {
                aliases: Vec<String>,
                published: Option<i64>,
            }
            data(Metadata {
                aliases: d.aliases,
                published: d.published_ms,
            })
        }
        Similar { id } => data(api.similar_tracks(id).await?),
        Info { id } => data(api.song_context(id, "credits".into()).await?.credits),
    }
}
