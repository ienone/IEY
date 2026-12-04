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

    pub async fn discard_fm_track(&self, song_id: u64, listened_seconds: u32) -> Result<()> {
        let (epoch, query) = self.authenticated_snapshot()?;
        let query = query
            .param("id", &song_id.to_string())
            .param("time", &listened_seconds.to_string());
        self.response(epoch, self.client.fm_trash(&query).await)?;
        Ok(())
    }

    pub async fn like_track(&self, song_id: u64, like: bool) -> Result<()> {
        let (epoch, query) = self.authenticated_snapshot()?;
        let query = query
            .param("id", &song_id.to_string())
            .param("like", if like { "true" } else { "false" });
        self.response(epoch, self.client.like(&query).await)?;
        Ok(())
    }

    pub async fn set_playlist_saved(&self, playlist_id: u64, saved: bool) -> Result<()> {
        let (epoch, query) = self.authenticated_snapshot()?;
        let query = query
            .param("id", &playlist_id.to_string())
            .param("t", if saved { "1" } else { "2" });
        self.response(epoch, self.client.playlist_subscribe(&query).await)?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn song(id: u64) -> Value {
        json!({"id": id, "name": "Song", "ar": [{"name": "Artist"}], "al": {"name": "Album"}, "dt": 9000})
    }

    #[test]
    fn recent_tracks_read_nested_songs_in_playback_order() {
        let body = json!({"data":{"list":[{"data":song(9),"playTime":1796042400000i64}, {"data":song(3)}]}});
        let rows = recent_entries(body.clone(), 10).unwrap();
        assert_eq!(rows.iter().map(|t| t.track.id).collect::<Vec<_>>(), [9, 3]);
        assert_eq!(rows[0].played_at_ms, Some(1796042400000));
        assert_eq!(rows[1].played_at_ms, None);
        assert_eq!(recent_entries(body, 1).unwrap(), rows[..1]);
        assert!(recent_entries(json!({"data":{"list":[]}}), 5)
            .unwrap()
            .is_empty());
        for bad in [
            json!({"data":[]}),
            json!({"data":{}}),
            json!({"data":{"list":[{}]}}),
        ] {
            assert!(matches!(
                recent_entries(bad, 5),
                Err(IeyError::InvalidResponse(_))
            ));
        }
    }

    #[test]
    fn records_require_the_requested_period_and_both_statistics() {
        let weekly = json!({"song":song(9),"playCount":10,"score":91});
        let overall = json!({"song":song(3),"playCount":24,"score":100});
        let body = json!({"weekData":[weekly],"allData":[overall]});
        for (week, expected) in [(true, (9, 10, 91)), (false, (3, 24, 100))] {
            let rows = play_records(body.clone(), week).unwrap();
            assert_eq!(rows.len(), 1);
            assert_eq!(
                (rows[0].track.id, rows[0].play_count, rows[0].score),
                expected
            );
        }
        assert!(play_records(json!({"weekData":[]}), true)
            .unwrap()
            .is_empty());
        assert!(play_records(json!({"allData":[]}), true).is_err());
        for field in ["playCount", "score"] {
            let mut incomplete = body.clone();
            incomplete["allData"][0]
                .as_object_mut()
                .unwrap()
                .remove(field);
            assert!(play_records(incomplete, false).is_err());
        }
    }

    #[tokio::test]
    async fn account_history_and_feedback_writes_require_login() {
        let core = IeyCore::new();
        assert!(matches!(
            core.recent_songs(5).await,
            Err(IeyError::LoginRequired)
        ));
        for like in [false, true] {
            assert!(matches!(
                core.like_track(1, like).await,
                Err(IeyError::LoginRequired)
            ));
            assert!(matches!(
                core.set_playlist_saved(1, like).await,
                Err(IeyError::LoginRequired)
            ));
        }
        assert!(matches!(
            core.discard_fm_track(1, 0).await,
            Err(IeyError::LoginRequired)
        ));
    }
}
