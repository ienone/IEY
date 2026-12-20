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

pub(super) async fn execute(request: Request) -> Result<Value, BridgeError> {
    use Request::*;
    let api = &*CORE;
    let result = match request {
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
                _ => return Err("收藏类型错误".into()),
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
    };
    Ok(result)
}
