use super::*;

#[derive(Deserialize)]
#[serde(tag = "section", rename_all = "snake_case")]
pub enum Request {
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
    RemoveCloud {
        owner: u64,
        song: u64,
    },
    MatchCloud {
        owner: u64,
        song: u64,
        target: u64,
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
}

pub(super) async fn execute(request: Request) -> Response {
    use Request::*;
    let api = &*CORE;
    match request {
        RemoveCloud { owner, song } => {
            api.delete_cloud_song(owner, song).await?;
            data(())
        }
        MatchCloud {
            owner,
            song,
            target,
        } => {
            api.match_cloud_song(owner, song, target).await?;
            data(())
        }
        Dislike { owner, id } => {
            api.dislike_daily(owner, id).await?;
            data(())
        }
        Trash { owner, id, seconds } => {
            api.discard_fm_track(owner, id, seconds).await?;
            data(())
        }
        Report {
            owner,
            id,
            seconds,
            source,
        } => {
            api.report_listen(owner, id, source, seconds).await?;
            data(())
        }
        EditTracks {
            owner,
            id,
            operation,
            ids,
        } => {
            api.change_playlist_tracks(owner, id, operation, ids)
                .await?;
            data(())
        }
        Heart { owner, id, liked } => {
            api.like_track(owner, id, liked).await?;
            data(())
        }
        Save {
            owner,
            kind,
            id,
            saved,
        } => {
            match kind.as_str() {
                "artist" => {
                    api.set_catalog_saved(owner, CatalogKind::Artist, id, saved)
                        .await?
                }
                "album" => {
                    api.set_catalog_saved(owner, CatalogKind::Album, id, saved)
                        .await?
                }
                "playlist" => api.set_playlist_saved(owner, id, saved).await?,
                _ => return Err("收藏类型错误".into()),
            }
            data(())
        }
        Add { owner, id, song } => data(
            api.add_playlist_song(owner, id, song)
                .await?
                .already_present,
        ),
        Remove { owner, id, song } => {
            api.change_playlist_tracks(owner, id, "del".into(), vec![song])
                .await?;
            data(())
        }
        Create {
            owner,
            name,
            private,
            draft,
        } => data(api.create_playlist(owner, &name, private, draft).await?),
        Edit {
            owner,
            id,
            name,
            description,
        } => {
            api.edit_playlist_info(owner, id, name, description).await?;
            data(())
        }
        Delete { owner, id } => {
            api.delete_playlist(owner, id).await?;
            data(())
        }
    }
}
