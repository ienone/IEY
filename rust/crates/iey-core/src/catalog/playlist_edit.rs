use super::*;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PlaylistAddition {
    pub already_present: bool,
    pub track_count: u64,
}

// A timed-out write may already have committed. Compare by draft and
// account epoch so a new same-name draft is still an intentional creation.
#[derive(Clone)]
pub(crate) struct Creation {
    draft: String,
    title: String,
    private: bool,
    before: std::collections::HashSet<u64>,
}
impl Creation {
    fn matches(&self, owner: u64, list: &PlaylistSummary) -> bool {
        list.special_type != 5
            && list.name == self.title
            && (list.creator_id == Some(owner)
                || (list.creator_id.is_none() && list.subscribed == Some(false)))
    }
    fn recovered(&self, owner: u64, lists: &[PlaylistSummary]) -> Result<Option<PlaylistSummary>> {
        let mut new = lists
            .iter()
            .filter(|p| self.matches(owner, p) && !self.before.contains(&p.id));
        let found = new.next().cloned();
        if new.next().is_some() {
            return Err(invalid("ambiguous playlist creation"));
        }
        Ok(found)
    }
}

impl IeyCore {
    pub async fn create_playlist(
        &self,
        owner: u64,
        name: &str,
        private: bool,
        draft: String,
    ) -> Result<PlaylistSummary> {
        let (epoch, _) = self.owned_snapshot(owner)?;
        let title = name.trim().to_owned();
        if title.is_empty() {
            return Err(invalid("empty playlist name"));
        }
        let lists = self.user_playlists(owner).await?;
        let mut attempt = Creation {
            draft,
            title,
            private,
            before: Default::default(),
        };
        {
            let mut state = self.current(epoch)?;
            if let Some(prev) = &state.creation {
                if prev.draft == attempt.draft
                    && prev.title == attempt.title
                    && prev.private == private
                {
                    if let Some(found) = prev.recovered(owner, &lists)? {
                        return Ok(found);
                    }
                }
            }
            attempt.before = lists
                .iter()
                .filter(|p| attempt.matches(owner, p))
                .map(|p| p.id)
                .collect();
            state.creation = Some(attempt.clone());
        }
        match self.create_once(owner, name, private, epoch).await {
            Ok(result) => Ok(result),
            Err(error) => {
                drop(self.current(epoch)?);
                let lists = self.user_playlists(owner).await?;
                drop(self.current(epoch)?);
                attempt.recovered(owner, &lists)?.ok_or(error)
            }
        }
    }

    async fn create_once(
        &self,
        owner: u64,
        name: &str,
        private: bool,
        expected: u64,
    ) -> Result<PlaylistSummary> {
        let (epoch, query) = self.owned_snapshot(owner)?;
        if epoch != expected {
            return Err(IeyError::StaleSession);
        }
        let name = name.trim();
        let query = query
            .param("name", name)
            .param("privacy", if private { "10" } else { "0" });
        let body = self.response(epoch, self.client.playlist_create(&query).await)?;
        created_summary(&body, owner, name)
    }

    pub async fn add_playlist_song(
        &self,
        owner: u64,
        playlist: u64,
        song: u64,
    ) -> Result<PlaylistAddition> {
        let (epoch, query) = self.owned_snapshot(owner)?;
        let before = self.playlist_detail(playlist, 0, 0).await?;
        drop(self.current(epoch)?);
        if before.summary.creator_id != Some(owner) || before.summary.special_type == 5 {
            return Err(invalid("playlist is not editable by this listener"));
        }
        if contains(&before, song) {
            return Ok(PlaylistAddition {
                already_present: true,
                track_count: before.total_tracks as u64,
            });
        }
        let query = query
            .param("op", "add")
            .param("pid", &playlist.to_string())
            .param("tracks", &song.to_string());
        let write = self.response(epoch, self.client.playlist_tracks(&query).await);
        self.current(epoch)?.collections.invalidate();
        // Also reconcile a lost response. A retry must never append the song twice.
        let after = self.playlist_detail(playlist, 0, 0).await;
        drop(self.current(epoch)?);
        if let Ok(detail) = after {
            if contains(&detail, song) {
                return Ok(PlaylistAddition {
                    already_present: false,
                    track_count: detail.total_tracks as u64,
                });
            }
        }
        write?;
        Ok(PlaylistAddition {
            already_present: false,
            track_count: before.total_tracks as u64 + 1,
        })
    }
}

fn contains(detail: &PlaylistDetail, song: u64) -> bool {
    detail
        .track_ids
        .as_ref()
        .is_some_and(|ids| ids.contains(&song))
}

fn created_summary(body: &Value, owner: u64, name: &str) -> Result<PlaylistSummary> {
    let list = &body["playlist"];
    let id = list["id"]
        .as_u64()
        .or_else(|| body["id"].as_u64())
        .filter(|id| *id > 0)
        .ok_or_else(|| invalid("missing new playlist id"))?;
    if list["userId"].as_u64().is_some_and(|id| id != owner) {
        return Err(invalid("new playlist owner mismatch"));
    }
    Ok(PlaylistSummary {
        id,
        name: list["name"]
            .as_str()
            .filter(|s| !s.is_empty())
            .unwrap_or(name)
            .to_owned(),
        cover_url: list["coverImgUrl"].as_str().map(str::to_owned),
        track_count: list["trackCount"].as_u64().unwrap_or(0),
        creator_id: Some(owner),
        creator_name: list["creator"]["nickname"].as_str().map(str::to_owned),
        special_type: 0,
        subscribed: Some(false),
    })
}

impl IeyCore {
    async fn editable_list(&self, owner: u64, id: u64) -> Result<(u64, Query, PlaylistDetail)> {
        let (epoch, q) = self.owned_snapshot(owner)?;
        let list = self.playlist_detail(id, 0, 0).await?;
        drop(self.current(epoch)?);
        if list.summary.creator_id != Some(owner) || list.summary.special_type == 5 {
            return Err(invalid("playlist is not editable by this listener"));
        }
        Ok((
            epoch,
            q.param("id", &id.to_string()).param("pid", &id.to_string()),
            list,
        ))
    }

    pub async fn edit_playlist_info(
        &self,
        owner: u64,
        id: u64,
        name: String,
        description: String,
    ) -> Result<()> {
        let (epoch, q, before) = self.editable_list(owner, id).await?;
        let name = name.trim();
        if name.is_empty() {
            return Err(invalid("empty playlist name"));
        }
        if name != before.summary.name {
            self.response(
                epoch,
                self.client
                    .playlist_name_update(&q.clone().param("name", name))
                    .await,
            )?;
        }
        if description != before.description.unwrap_or_default() {
            self.response(
                epoch,
                self.client
                    .playlist_desc_update(&q.param("desc", &description))
                    .await,
            )?;
        }
        Ok(())
    }

    pub async fn delete_playlist(&self, owner: u64, id: u64) -> Result<()> {
        let (epoch, q, _) = self.editable_list(owner, id).await?;
        let result = self.response(epoch, self.client.playlist_delete(&q).await);
        self.current(epoch)?.collections.invalidate();
        result?;
        Ok(())
    }

    pub async fn change_playlist_tracks(
        &self,
        owner: u64,
        id: u64,
        operation: String,
        ids: Vec<u64>,
    ) -> Result<()> {
        let (epoch, q, before) = self.editable_list(owner, id).await?;
        let original = membership(before)?;
        let ids = checked_edit(&original, &operation, ids)?;
        if ids.is_empty() {
            return Ok(());
        }
        let result = if operation == "order" {
            let encoded = serde_json::to_string(&ids).map_err(|e| invalid(e.to_string()))?;
            self.client
                .song_order_update(&q.param("ids", &encoded))
                .await
        } else {
            let encoded = ids.iter().map(u64::to_string).collect::<Vec<_>>().join(",");
            self.client
                .playlist_tracks(&q.param("op", &operation).param("tracks", &encoded))
                .await
        };
        let write = self.response(epoch, result);
        self.current(epoch)?.collections.invalidate();
        let after = self.playlist_detail(id, 0, 0).await?;
        drop(self.current(epoch)?);
        let actual = membership(after)?;
        let members: std::collections::HashSet<_> = actual.iter().copied().collect();
        let confirmed = match operation.as_str() {
            "order" => actual == ids,
            "add" => ids.iter().all(|i| members.contains(i)),
            _ => ids.iter().all(|i| !members.contains(i)),
        };
        if !confirmed {
            write?;
            return Err(invalid("playlist update not confirmed"));
        }
        Ok(())
    }
}

fn membership(list: PlaylistDetail) -> Result<Vec<u64>> {
    match list.track_ids {
        Some(ids) => Ok(ids),
        None if list.total_tracks == list.tracks.len() => {
            Ok(list.tracks.into_iter().map(|t| t.id).collect())
        }
        None => Err(invalid("missing membership")),
    }
}

fn checked_edit(original: &[u64], operation: &str, ids: Vec<u64>) -> Result<Vec<u64>> {
    use std::collections::HashSet;
    let existing: HashSet<_> = original.iter().copied().collect();
    let requested: HashSet<_> = ids.iter().copied().collect();
    if requested.contains(&0) || ids.len() != requested.len() {
        return Err(invalid("invalid song selection"));
    }
    match operation {
        "order" if original.len() == ids.len() && requested == existing => Ok(ids),
        "add" => Ok(ids.into_iter().filter(|i| !existing.contains(i)).collect()),
        "del" => Ok(ids.into_iter().filter(|i| existing.contains(i)).collect()),
        _ => Err(invalid("invalid operation or playlist membership changed")),
    }
}

#[test]
fn recovery_excludes_old_and_ambiguous_playlists() {
    let draft = Creation {
        draft: "d".into(),
        title: "same".into(),
        private: true,
        before: [4].into(),
    };
    let list = |id| PlaylistSummary {
        id,
        name: "same".into(),
        creator_id: Some(2),
        creator_name: None,
        special_type: 0,
        track_count: 0,
        cover_url: None,
        subscribed: None,
    };
    assert_eq!(
        draft.recovered(2, &[list(4), list(9)]).unwrap().unwrap().id,
        9
    );
    assert!(draft.recovered(2, &[list(4), list(9), list(10)]).is_err());
    assert!(draft.recovered(3, &[list(9)]).unwrap().is_none());
}
