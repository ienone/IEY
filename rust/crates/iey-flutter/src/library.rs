use super::{account::current, tracks, JsonResult, CORE};
use iey_core::{CatalogEntry, CatalogKind, IeyError, PlaylistSummary};
use serde::Deserialize;
use serde_json::{json, Value};

#[derive(Deserialize)]
#[serde(tag = "section", rename_all = "snake_case")]
pub enum Library {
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
    Listener {
        id: u64,
    },
    ListenerLists {
        id: u64,
    },
    Counts,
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
    Dislike {
        owner: u64,
        id: u64,
    },
    Trash {
        owner: u64,
        id: u64,
        seconds: u32,
    },
    Report {
        owner: u64,
        id: u64,
        seconds: u32,
        source: Option<u64>,
    },
    EditTracks {
        owner: u64,
        id: u64,
        operation: String,
        ids: Vec<u64>,
    },
    Profile,
    Saved {
        kind: String,
        id: u64,
    },
    Lists,
    Likes,
    Daily,
    Dates,
    Past {
        date: String,
    },
    Recent,
    Cloud,
    CloudLyrics {
        id: u64,
    },
    RadioMore {
        mode: String,
        played: Vec<u64>,
        discarded: Vec<u64>,
        current_id: Option<u64>,
        fallback: bool,
    },
    Record {
        week: bool,
    },
    Fm {
        mode: Option<String>,
    },
    Smart {
        playlist: u64,
        song: u64,
    },
    RemoveCloud {
        owner: u64,
        song: u64,
    },
    MatchCloud {
        owner: u64,
        song: u64,
        target: u64,
    },
    Message {
        owner: u64,
        peer: u64,
        content: String,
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
    Comments {
        id: u64,
        latest: bool,
        page: u32,
        cursor: String,
        parent: Option<u64>,
    },
    Similar {
        id: u64,
    },
    Info {
        id: u64,
    },
    Inbox {
        kind: String,
        peer: u64,
        cursor: i64,
    },
    Heart {
        owner: u64,
        id: u64,
        liked: bool,
    },
    Save {
        owner: u64,
        kind: String,
        id: u64,
        saved: bool,
    },
    Add {
        owner: u64,
        id: u64,
        song: u64,
    },
    Remove {
        owner: u64,
        id: u64,
        song: u64,
    },
    Create {
        owner: u64,
        name: String,
        private: bool,
        draft: String,
    },
    Delete {
        owner: u64,
        id: u64,
    },
    Edit {
        owner: u64,
        id: u64,
        name: String,
        description: String,
    },
    Comment {
        owner: u64,
        id: u64,
        comment: Option<u64>,
        action: String,
        content: String,
    },
}

fn lyrics(doc: iey_core::LyricDocument) -> Value {
    Value::Array(doc.lines
                .into_iter()
                .map(|l| {
                    json!({
                        "ms": l.start_ms,
                        "text": l.text,
                        "translation": l.translation,
                        "romanization": l.romanization,
                        "words": l.words.iter().map(|w|json!([w.start_ms,w.duration_ms,w.text])).collect::<Vec<_>>()
                    })
                })
                .collect(),
        )
}
fn list(p: PlaylistSummary) -> Value {
    json!({
        "id": p.id,
        "title": p.name,
        "cover": p.cover_url,
        "size": p.track_count,
        "owner": p.creator_id,
        "by": p.creator_name,
        "favorites": p.special_type==5,
        "saved": p.subscribed
    })
}
fn lists(rows: Vec<PlaylistSummary>) -> Value {
    Value::Array(rows.into_iter().map(list).collect())
}
fn entries(rows: Vec<CatalogEntry>) -> Value {
    Value::Array(
        rows.into_iter()
            .map(|e| {
                json!({
                    "id": e.id,
                    "title": e.name,
                    "cover": e.cover_url,
                    "by": e.artists.join(" / "),
                    "artists": e.artists, "published": e.published_ms,
                    "size": e.track_count
                })
            })
            .collect(),
    )
}
fn owner(id: u64) -> Result<(), &'static str> {
    if current()? == id {
        Ok(())
    } else {
        Err("账号已切换")
    }
}
pub fn failure(e: IeyError) -> &'static str {
    match e {
        IeyError::LoginRequired | IeyError::InvalidCredentials | IeyError::Upstream(301) => {
            "请重新登录"
        }
        IeyError::StaleSession => "账号或收藏状态已更新，请刷新",
        IeyError::Upstream(403) => "暂无访问权限",
        IeyError::Transport(_) => "请检查网络后重试",
        _ => "暂时无法完成操作，请稍后重试",
    }
}
fn saved_page(page: iey_core::SavedCatalogPage) -> Value {
    json!({"items": entries(page.items), "total": page.total, "more": page.more})
}

fn facts(d: iey_core::ListenerDetails) -> Value {
    json!({
        "signature": d.signature,
        "background": d.background_url,
        "level": d.level,
        "songs": d.listen_songs,
        "follows": d.follows,
        "fans": d.followeds
    })
}

fn edition(selection: iey_core::DailySelection) -> Value {
    json!({ "tracks": tracks(selection.tracks), "reasons": selection.reasons })
}

pub async fn execute(request: Library) -> JsonResult {
    use Library::*;
    let api = &*CORE;
    let result = match request {
        Saved { kind, id } => {
            let kind = if kind == "artist" {
                CatalogKind::Artist
            } else {
                CatalogKind::Album
            };
            Value::Bool(api.catalog_saved(kind, id).await.map_err(failure)?)
        }
        Profile => facts(api.listener_details(current()?).await.map_err(failure)?),
        Lists => lists(api.user_playlists(current()?).await.map_err(failure)?),
        Likes => {
            let fav = api.favorites(current()?).await.map_err(failure)?;
            json!({
                "ids": fav.ids,
                "tracks": tracks(fav.tracks)
            })
        }
        Daily => edition(api.today_selection().await.map_err(failure)?),
        Dates => json!(api.recommendation_dates().await.map_err(failure)?),
        Past { date } => edition(api.past_selection(&date).await.map_err(failure)?),
        Recent => {
            let history = api.recent_history(100).await.map_err(failure)?;
            Value::Array(
                history
                    .into_iter()
                    .map(|entry| {
                        let mut item = super::track(entry.track);
                        item["at"] = json!(entry.played_at_ms);
                        item
                    })
                    .collect(),
            )
        }
        CloudLyrics { id } => {
            if let Ok(doc) = api.cloud_lyrics(current()?, id).await {
                if !doc.lines.is_empty() {
                    return Ok(lyrics(doc));
                }
            }
            lyrics(api.lyrics(id).await.map_err(failure)?)
        }
        RadioMore {
            mode,
            played,
            discarded,
            current_id,
            fallback,
        } => {
            let batch = if mode == "default" {
                api.personal_fm().await
            } else {
                api.radio_mode(current()?, mode).await
            }
            .map_err(failure)?;
            let slots = iey_core::playback::radio_candidates(
                batch.iter().map(|t| t.id).collect(),
                discarded,
                current_id,
                played,
                fallback,
            );
            let mut rows: Vec<_> = batch.into_iter().map(Some).collect();
            tracks(
                slots
                    .into_iter()
                    .filter_map(|i| rows[i as usize].take())
                    .collect(),
            )
        }
        Cloud => {
            let (rows, used, total) = api.cloud_tracks(current()?).await.map_err(failure)?;
            json!({
                "tracks": tracks(rows),
                "used": used,
                "total": total
            })
        }
        Record { week } => {
            let records = api
                .user_play_record(current()?, week)
                .await
                .map_err(failure)?;
            let counts: Vec<_> = records.iter().map(|it| it.play_count).collect();
            json!({
                "tracks": tracks(records.into_iter().map(|it|it.track).collect()),
                "counts": counts
            })
        }
        Fm { mode } => match mode.as_deref() {
            None | Some("default") => tracks(api.personal_fm().await.map_err(failure)?),
            Some(m) => tracks(
                api.radio_mode(current()?, m.to_owned())
                    .await
                    .map_err(failure)?,
            ),
        },
        Smart { playlist, song } => tracks(
            api.heart_tracks(current()?, playlist, song)
                .await
                .map_err(failure)?,
        ),
        RemoveCloud { owner, song } => {
            api.delete_cloud_song(owner, song).await.map_err(failure)?;
            Value::Null
        }
        MatchCloud {
            owner,
            song,
            target,
        } => {
            api.match_cloud_song(owner, song, target)
                .await
                .map_err(failure)?;
            Value::Null
        }
        Message {
            owner,
            peer,
            content,
        } => {
            api.inbox(owner, "send".into(), peer, 0, content)
                .await
                .map_err(failure)?;
            Value::Null
        }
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
        Counts => json!(
            api.inbox(current()?, "counts".into(), 0, -1, String::new())
                .await
                .map_err(failure)?
                .counts
        ),
        Listener { id } => {
            let user = api.public_profile(id).await.map_err(failure)?;
            let mut data = facts(user.details);
            data["name"] = json!(user.contact.name);
            data["avatar"] = json!(user.contact.avatar);
            data
        }
        ListenerLists { id } => lists(api.user_playlists(id).await.map_err(failure)?),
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
        Dislike { owner, id } => {
            api.dislike_daily(owner, id).await.map_err(failure)?;
            Value::Null
        }
        Trash {
            owner: uid,
            id,
            seconds,
        } => {
            owner(uid)?;
            api.discard_fm_track(id, seconds).await.map_err(failure)?;
            Value::Null
        }
        Report {
            owner,
            id,
            seconds,
            source,
        } => {
            api.report_listen(owner, id, source, seconds)
                .await
                .map_err(failure)?;
            Value::Null
        }
        EditTracks {
            owner,
            id,
            operation,
            ids,
        } => {
            api.change_playlist_tracks(owner, id, operation, ids)
                .await
                .map_err(failure)?;
            Value::Null
        }
        Similar { id } => tracks(api.similar_tracks(id).await.map_err(failure)?),
        Comments {
            id,
            latest,
            page,
            cursor,
            parent,
        } => {
            let p = match parent {
                Some(parent) => {
                    api.comment_replies(id, parent, cursor.parse::<i64>().ok().filter(|n| *n > 0))
                        .await
                }
                None => api.song_comments(id, latest, page, &cursor).await,
            }
            .map_err(failure)?;
            let items: Vec<_> = p
                .comments
                .into_iter()
                .map(|c| {
                    json!({
                        "id": c.id,
                        "name": c.author,
                        "avatar": c.avatar_url,
                        "text": c.content,
                        "liked": c.liked,
                        "likes": c.likes,
                    "time": c.time_ms,
                    "replies": c.reply_count,
                        "quote": c.quote,
                        "author": c.author_id
                    })
                })
                .collect();
            json!({
                "total": p.total_count,
                "more": p.has_more,
                "cursor": p.cursor,
                "items": items
            })
        }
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
        Inbox { kind, peer, cursor } => {
            if !matches!(
                kind.as_str(),
                "notices" | "comments" | "mentions" | "private" | "history"
            ) {
                return Err("无效的消息类型");
            }
            let page = api
                .inbox(current()?, kind, peer, cursor, String::new())
                .await
                .map_err(failure)?;
            let items: Vec<_> = page
                .messages
                .into_iter()
                .map(|m| {
                    json!({
                        "text": m.text,
                        "time": m.time,
                        "name": m.sender.as_ref().map(|s|&s.name),
                        "avatar": m.sender.as_ref().map(|s|&s.avatar),
                        "id": m.sender.map(|s|s.id),
                        "unread": m.unread,
                        "messageId": m.message_id,
                    "link": m.link,
                    "attachment": m.shared.map(|a|json!({"title":a.title,"caption":a.caption,"image":a.image}))
                    })
                })
                .collect();
            json!({
                "items": items,
                "more": page.more
            })
        }
        Heart {
            owner: id_owner,
            id,
            liked,
        } => {
            owner(id_owner)?;
            api.like_track(id, liked).await.map_err(failure)?;
            Value::Null
        }
        Save {
            owner: uid,
            kind,
            id,
            saved,
        } => {
            owner(uid)?;
            match kind.as_str() {
                "artist" => api
                    .set_catalog_saved(uid, CatalogKind::Artist, id, saved)
                    .await
                    .map_err(failure)?,
                "album" => api
                    .set_catalog_saved(uid, CatalogKind::Album, id, saved)
                    .await
                    .map_err(failure)?,
                "playlist" => api.set_playlist_saved(id, saved).await.map_err(failure)?,
                _ => return Err("收藏类型错误"),
            }
            Value::Null
        }
        Add { owner, id, song } => json!(
            api.add_playlist_song(owner, id, song)
                .await
                .map_err(failure)?
                .already_present
        ),
        Remove { owner, id, song } => {
            api.change_playlist_tracks(owner, id, "del".into(), vec![song])
                .await
                .map_err(failure)?;
            Value::Null
        }
        Create {
            owner,
            name,
            private,
            draft,
        } => list(
            api.create_playlist(owner, &name, private, draft)
                .await
                .map_err(failure)?,
        ),
        Edit {
            owner,
            id,
            name,
            description,
        } => {
            api.edit_playlist_info(owner, id, name, description)
                .await
                .map_err(failure)?;
            Value::Null
        }
        Delete { owner, id } => {
            api.delete_playlist(owner, id).await.map_err(failure)?;
            Value::Null
        }
        Comment {
            owner,
            id,
            comment,
            action,
            content,
        } => {
            api.change_song_comment(owner, id, comment, action, content)
                .await
                .map_err(failure)?;
            Value::Null
        }
    };
    Ok(result)
}
