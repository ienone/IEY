use super::*;
use std::collections::HashSet;

impl IeyCore {
    pub async fn search_terms(&self, keywords: String) -> Result<Vec<String>> {
        let (epoch, q) = self.snapshot()?;
        let (body, path, field) = if keywords.trim().is_empty() {
            (
                self.response(epoch, self.client.search_hot_detail(&q).await)?,
                "/data",
                "searchWord",
            )
        } else {
            let q = q.param("keywords", keywords.trim()).param("type", "mobile");
            (
                self.response(epoch, self.client.search_suggest(&q).await)?,
                "/result/allMatch",
                "keyword",
            )
        };
        Ok(body
            .pointer(path)
            .and_then(Value::as_array)
            .into_iter()
            .flatten()
            .filter_map(|item| item[field].as_str())
            .filter(|s| !s.is_empty())
            .take(10)
            .map(str::to_owned)
            .collect())
    }

    pub async fn report_listen(
        &self,
        owner: u64,
        song: u64,
        source: Option<u64>,
        seconds: u32,
    ) -> Result<()> {
        if seconds == 0 || song == 0 {
            return Err(invalid("missing listening time or song"));
        }
        let (epoch, q) = self.owned_snapshot(owner)?;
        let q = q
            .param("id", &song.to_string())
            .param("time", &seconds.to_string())
            .param(
                "sourceid",
                &source.map(|s| s.to_string()).unwrap_or_default(),
            );
        let body = self.response(epoch, self.client.scrobble(&q).await)?;
        for key in ["startplay", "play"] {
            let status = code(&body["details"][key])?;
            if status != 200 {
                return Err(IeyError::Upstream(status));
            }
        }
        Ok(())
    }

    pub async fn heart_tracks(
        &self,
        owner: u64,
        playlist: u64,
        song: u64,
    ) -> Result<Vec<TrackSummary>> {
        let (epoch, q) = self.owned_snapshot(owner)?;
        let q = q
            .param("id", &song.to_string())
            .param("pid", &playlist.to_string())
            .param("count", "30");
        let body = self.response(epoch, self.client.playmode_intelligence_list(&q).await)?;
        let mut seen = HashSet::new();
        body["data"]
            .as_array()
            .ok_or_else(|| invalid("missing heart recommendations"))?
            .iter()
            .filter_map(|row| row.get("songInfo").filter(|s| !s.is_null()))
            .map(|song| decode::<TrackSummary>(song.clone()))
            .filter(|result| result.as_ref().map_or(true, |song| seen.insert(song.id)))
            .collect()
    }

    pub async fn track_detail(&self, song: u64) -> Result<TrackSummary> {
        let (epoch, q) = self.snapshot()?;
        let q = q.param("ids", &song.to_string());
        let mut body = self.response(epoch, self.client.song_detail(&q).await)?;
        let tracks: Vec<TrackSummary> = decode(body["songs"].take())?;
        tracks
            .into_iter()
            .find(|t| t.id == song)
            .ok_or_else(|| invalid("song unavailable"))
    }

    pub async fn similar_tracks(&self, song: u64) -> Result<Vec<TrackSummary>> {
        let (epoch, q) = self.snapshot()?;
        let q = q.param("id", &song.to_string());
        let mut body = self.response(epoch, self.client.simi_song(&q).await)?;
        let mut tracks: Vec<TrackSummary> = decode(body["songs"].take())?;
        let mut seen = HashSet::from([song]);
        tracks.retain(|s| seen.insert(s.id));
        Ok(tracks)
    }

    pub async fn delete_cloud_song(&self, owner: u64, song: u64) -> Result<()> {
        let (epoch, q) = self.owned_snapshot(owner)?;
        if song == 0 {
            return Err(invalid("missing cloud song"));
        }
        self.response(
            epoch,
            self.client
                .user_cloud_del(&q.param("id", &song.to_string()))
                .await,
        )?;
        Ok(())
    }

    pub async fn match_cloud_song(&self, owner: u64, song: u64, target: u64) -> Result<()> {
        let (epoch, q) = self.owned_snapshot(owner)?;
        if song == 0 || target == 0 {
            return Err(invalid("missing cloud match"));
        }
        let q = q
            .param("uid", &owner.to_string())
            .param("sid", &song.to_string())
            .param("asid", &target.to_string());
        self.response(epoch, self.client.cloud_match(&q).await)?;
        Ok(())
    }

    pub async fn cloud_tracks(
        &self,
        owner: u64,
    ) -> Result<(Vec<TrackSummary>, Option<u64>, Option<u64>)> {
        let (epoch, base) = self.owned_snapshot(owner)?;
        let mut offset = 0;
        let mut seen = HashSet::new();
        let mut tracks = Vec::new();
        loop {
            let q = base
                .clone()
                .param("offset", &offset.to_string())
                .param("limit", "100");
            let body = self.response(epoch, self.client.user_cloud(&q).await)?;
            let rows = body["data"]
                .as_array()
                .ok_or_else(|| invalid("missing cloud songs"))?;
            let before = tracks.len();
            for row in rows {
                let track = cloud_track(row)?;
                if seen.insert(track.id) {
                    tracks.push(track);
                }
            }
            offset += rows.len();
            if !body["hasMore"]
                .as_bool()
                .unwrap_or_else(|| body["count"].as_u64().is_some_and(|n| n > offset as u64))
            {
                let bytes = |v: &Value| v.as_u64().or_else(|| v.as_str()?.parse().ok());
                return Ok((tracks, bytes(&body["size"]), bytes(&body["maxSize"])));
            }
            if tracks.len() == before {
                return Err(invalid("cloud pagination did not advance"));
            }
        }
    }
}

// Unmatched uploads may only have file tags. Keep the owner's song ID for playback.
fn cloud_track(row: &Value) -> Result<TrackSummary> {
    let simple = &row["simpleSong"];
    let id = row["songId"]
        .as_u64()
        .filter(|v| *v != 0)
        .or_else(|| simple["id"].as_u64().filter(|v| *v != 0))
        .ok_or_else(|| invalid("missing cloud song id"))?;
    let mut track =
        serde_json::from_value::<TrackSummary>(simple.clone()).unwrap_or_else(|_| TrackSummary {
            id,
            name: simple["name"].as_str().unwrap_or_default().into(),
            artists: vec![],
            artist_refs: vec![],
            album: String::new(),
            album_id: None,
            cover_url: simple["al"]["picUrl"].as_str().map(str::to_owned),
            duration_ms: simple["dt"].as_u64().unwrap_or_default(),
        });
    track.id = id;
    let tag = |key: &str| row[key].as_str().map(str::trim).filter(|v| !v.is_empty());
    if track.name.trim().is_empty() {
        track.name = tag("song")
            .or_else(|| tag("fileName"))
            .unwrap_or("未命名歌曲")
            .into();
    }
    if track.artists.iter().all(|a| a.trim().is_empty()) {
        track.artists = tag("artist").map(String::from).into_iter().collect();
    }
    if track.album.trim().is_empty() {
        track.album = tag("album").unwrap_or_default().into();
    }
    Ok(track)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    #[test]
    fn uploads_keep_private_id_and_fall_back_to_tags() {
        let track = cloud_track(&json!({"songId":77,"song":"曲名","artist":"歌手","album":"专辑","simpleSong":{"id":42,"name":"","ar":[],"al":{"name":""},"dt":9000}})).unwrap();
        assert_eq!(track.id, 77);
        assert_eq!(track.duration_ms, 9000);
        assert_eq!(track.name, "曲名");
        assert_eq!(track.artists, ["歌手"]);
        assert_eq!(track.album, "专辑");
        assert_eq!(
            cloud_track(&json!({"songId":9,"fileName":"demo.flac"}))
                .unwrap()
                .name,
            "demo.flac"
        );
        assert!(cloud_track(&json!({"songId":0})).is_err());
    }
}
