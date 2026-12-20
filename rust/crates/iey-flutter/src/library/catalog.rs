use super::*;

#[derive(Deserialize)]
#[serde(tag = "section", rename_all = "snake_case")]
pub enum Request {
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
    Lrc {
        source: String,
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
        Recommended => lists(api.personalized_playlists(24).await.map_err(failure)?),
        Categories => json!(api
            .playlist_categories()
            .await
            .map_err(failure)?
            .into_iter()
            .map(|c| json!({"name":c.name,"group":c.group,"hot":c.hot,"featured":c.featured}))
            .collect::<Vec<_>>()),
        Discover {
            category,
            offset,
            featured,
            before,
        } => {
            let page = api
                .browse_playlists(&category, featured, offset, before, 24)
                .await
                .map_err(failure)?;
            json!({"items":lists(page.items),"more":page.more,"before":page.before})
        }
        New { region } => tracks(
            api.new_releases(region)
                .await
                .map_err(failure)?
                .into_iter()
                .map(|e| e.song)
                .collect(),
        ),
        Albums { offset } => saved_page(
            api.saved_catalog(CatalogKind::Album, offset, 24)
                .await
                .map_err(failure)?,
        ),
        Artists { offset } => saved_page(
            api.saved_catalog(CatalogKind::Artist, offset, 24)
                .await
                .map_err(failure)?,
        ),
        Album { id } => {
            let d = api.album_detail(id).await.map_err(failure)?;
            json!({
                "title":d.name, "cover":d.cover_url, "artists":d.artists,
                "artistRefs":d.artist_refs.iter().map(|a| json!({"id":a.id,"name":a.name})).collect::<Vec<_>>(),
                "published":d.published_ms, "tracks":tracks(d.tracks)
            })
        }
        Portrait { id } => {
            let d = api.artist_top_songs(id).await.map_err(failure)?;
            json!(d.portrait_url.or(d.cover_url))
        }
        Artist { id } => {
            let d = api.artist_top_songs(id).await.map_err(failure)?;
            json!({
                "title": d.name, "cover": d.cover_url, "portrait": d.portrait_url,
                "description": d.biography, "tracks": tracks(d.tracks)
            })
        }
        ArtistAlbums { id, offset } => {
            entries(api.artist_albums(id, offset, 24).await.map_err(failure)?)
        }
        Search {
            kind,
            query,
            offset,
        } => match kind.as_str() {
            "lyrics" => tracks(
                api.lyric_search(&query, offset, 24)
                    .await
                    .map_err(failure)?,
            ),
            "artist" => entries(
                api.search_artists(&query, offset, 24)
                    .await
                    .map_err(failure)?,
            ),
            "album" => entries(
                api.search_albums(&query, offset, 24)
                    .await
                    .map_err(failure)?,
            ),
            "playlist" => lists(
                api.search_playlists(&query, offset, 24)
                    .await
                    .map_err(failure)?,
            ),
            _ => tracks(
                api.search_tracks(&query, offset, 24)
                    .await
                    .map_err(failure)?,
            ),
        },
        PlaylistSongs { ids } => tracks(api.playlist_songs(ids).await.map_err(failure)?),
        Playlist { id, offset, limit } => {
            let p = api
                .playlist_detail(id, offset, limit.unwrap_or(100))
                .await
                .map_err(failure)?;
            json!({
                "tracks": tracks(p.tracks),
                "total": p.total_tracks,
                "ids": p.track_ids,
                "description": p.description,
                "cover": p.cover_url, "by": p.creator_name,
                "summary": list(p.summary)
            })
        }
        Lyrics { id } => lyrics(api.lyrics(id).await.map_err(failure)?),
        Lrc { source } => lyrics(iey_core::local_lyrics(&source)),
        Terms { query } => json!(api.search_terms(query).await.map_err(failure)?),
        Single { id } => tracks(vec![api.track_detail(id).await.map_err(failure)?]),
        ArtistSongs { id, offset } => {
            tracks(api.artist_songs(id, offset, 24).await.map_err(failure)?)
        }
        Hearts { id } => json!(api.song_hearts(id).await.map_err(failure)?),
        Qualities { id } => json!(api.song_qualities(id).await.map_err(failure)?),
        CommentCount { id } => json!(api.song_comment_count(id).await.map_err(failure)?),
        // A playlist's own artwork can return 403 even for its owner.
        TrackCover { id } => {
            let page = api.playlist_detail(id, 0, 1).await.map_err(failure)?;
            json!(page.tracks.into_iter().find_map(|song| song.cover_url))
        }
        Context { id } => lists(
            api.song_context(id, "playlists".into())
                .await
                .map_err(failure)?
                .playlists,
        ),
        Metadata { id } => {
            let d = api
                .song_context(id, "metadata".into())
                .await
                .map_err(failure)?;
            json!({"aliases":d.aliases,"published":d.published_ms})
        }
        Similar { id } => tracks(api.similar_tracks(id).await.map_err(failure)?),
        Info { id } => {
            let info = api
                .song_context(id, "credits".to_string())
                .await
                .map_err(failure)?;
            json!(info
                .credits
                .into_iter()
                .map(|f| json!({
                    "title": f.title,
                    "values": f.values
                }))
                .collect::<Vec<_>>())
        }
    };
    Ok(result)
}
