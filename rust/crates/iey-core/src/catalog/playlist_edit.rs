use super::*;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PlaylistAddition {
    pub already_present: bool,
    pub track_count: u64,
}

impl IeyCore {
    pub async fn create_playlist(
        &self,
        owner: u64,
        name: &str,
        private: bool,
    ) -> Result<PlaylistSummary> {
        let (epoch, query) = self.owned_snapshot(owner)?;
        let name = name.trim();
        if name.is_empty() {
            return Err(invalid("empty playlist name"));
        }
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

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn creating_uses_only_a_confirmed_id_and_preserves_server_metadata() {
        let small = created_summary(&json!({"code":200,"id":17}), 4, "Jazz").unwrap();
        assert_eq!(
            (small.id, small.name.as_str(), small.track_count),
            (17, "Jazz", 0)
        );
        let full = created_summary(
            &json!({"playlist":{"id":33,"name":"Indie","userId":4,"coverImgUrl":"cover"}}),
            4,
            "Jazz",
        )
        .unwrap();
        assert_eq!(
            (
                full.creator_id,
                full.name.as_str(),
                full.cover_url.as_deref()
            ),
            (Some(4), "Indie", Some("cover"))
        );
        assert!(created_summary(&json!({"playlist":{"id":0}}), 4, "a").is_err());
        assert!(created_summary(&json!({"playlist":{"id":3,"userId":8}}), 4, "a").is_err());
    }
}
