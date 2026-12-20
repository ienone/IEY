use super::*;

#[derive(Clone, Debug, Deserialize, PartialEq, Eq)]
pub struct PlayRecordEntry {
    #[serde(rename = "song")]
    pub track: TrackSummary,
    #[serde(rename = "playCount")]
    pub play_count: u32,
    pub score: u32,
}

#[derive(Clone, Debug, Deserialize, PartialEq, Eq)]
pub struct RecentPlay {
    #[serde(rename = "data")]
    pub track: TrackSummary,
    #[serde(rename = "playTime")]
    pub played_at_ms: Option<i64>,
}

fn recent_entries(body: Value, limit: usize) -> Result<Vec<RecentPlay>> {
    #[derive(Deserialize)]
    struct Page {
        list: Vec<RecentPlay>,
    }
    #[derive(Deserialize)]
    struct Response {
        data: Page,
    }
    let rows = decode::<Response>(body)?.data.list;
    Ok(rows.into_iter().take(limit).collect())
}

fn play_records(mut body: Value, week: bool) -> Result<Vec<PlayRecordEntry>> {
    let field = if week { "weekData" } else { "allData" };
    let rows = body
        .get_mut(field)
        .ok_or_else(|| invalid(format!("missing {field}")))?;
    decode(rows.take())
}

impl IeyCore {
    pub async fn recent_songs(&self, limit: usize) -> Result<Vec<TrackSummary>> {
        Ok(self
            .recent_history(limit)
            .await?
            .into_iter()
            .map(|row| row.track)
            .collect())
    }

    pub async fn recent_history(&self, limit: usize) -> Result<Vec<RecentPlay>> {
        let (epoch, query) = self.authenticated_snapshot()?;
        let upstream_limit = i64::try_from(limit).unwrap_or(i64::MAX);
        let query = query.param("limit", &upstream_limit.to_string());
        let body = self.response(epoch, self.client.record_recent_song(&query).await)?;
        recent_entries(body, limit)
    }

    pub async fn user_play_record(&self, user_id: u64, week: bool) -> Result<Vec<PlayRecordEntry>> {
        let (epoch, query) = self.snapshot()?;
        let query = query
            .param("uid", &user_id.to_string())
            .param("type", if week { "1" } else { "0" });
        let body = self.response(epoch, self.client.user_record(&query).await)?;
        play_records(body, week)
    }

    pub async fn likelist(&self, user_id: u64) -> Result<Vec<u64>> {
        let (epoch, query) = self.snapshot()?;
        let query = query.param("uid", &user_id.to_string());
        let mut body = self.response(epoch, self.client.likelist(&query).await)?;
        decode(body["ids"].take())
    }

    pub async fn discard_fm_track(
        &self,
        owner: u64,
        song_id: u64,
        listened_seconds: u32,
    ) -> Result<()> {
        let (epoch, query) = self.owned_snapshot(owner)?;
        let query = query
            .param("id", &song_id.to_string())
            .param("time", &listened_seconds.to_string());
        self.response(epoch, self.client.fm_trash(&query).await)?;
        Ok(())
    }

    pub async fn like_track(&self, owner: u64, song_id: u64, like: bool) -> Result<()> {
        let (epoch, query) = self.owned_snapshot(owner)?;
        let query = query
            .param("id", &song_id.to_string())
            .param("like", if like { "true" } else { "false" });
        let outcome = self.response(epoch, self.client.like(&query).await);
        let mut state = self.current(epoch)?;
        if outcome.is_err() {
            state.collections.likes = None
        }
        state.collections.liked(song_id, like);
        outcome?;
        Ok(())
    }

    pub async fn set_playlist_saved(
        &self,
        owner: u64,
        playlist_id: u64,
        saved: bool,
    ) -> Result<()> {
        let (epoch, query) = self.owned_snapshot(owner)?;
        let query = query
            .param("id", &playlist_id.to_string())
            .param("t", if saved { "1" } else { "2" });
        let result = self.response(epoch, self.client.playlist_subscribe(&query).await);
        self.current(epoch)?.collections.invalidate();
        result?;
        Ok(())
    }
}
