use super::*;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PlaylistAddition {
    pub already_present: bool,
    pub track_count: u64,
}

impl IeyCore {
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
