use super::*;

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize)]
pub struct DailySelection {
    pub tracks: Vec<TrackSummary>,
    pub reasons: HashMap<u64, String>,
}

fn selection(mut data: Value, key: &str) -> Result<DailySelection> {
    let mut reasons = HashMap::new();
    if let Some(entries) = data["recommendReasons"].as_array() {
        for entry in entries {
            if let (Some(id), Some(text)) = (entry["songId"].as_u64(), entry["reason"].as_str()) {
                if !text.trim().is_empty() {
                    reasons.insert(id, text.trim().to_owned());
                }
            }
        }
    }
    if let Some(songs) = data[key].as_array() {
        for song in songs {
            if let (Some(id), Some(text)) = (song["id"].as_u64(), song["reason"].as_str()) {
                if !text.trim().is_empty() {
                    reasons.entry(id).or_insert_with(|| text.trim().to_owned());
                }
            }
        }
    }
    let tracks = decode(data[key].take())?;
    Ok(DailySelection { tracks, reasons })
}

impl IeyCore {
    pub async fn today_selection(&self) -> Result<DailySelection> {
        let (epoch, query) = self.authenticated_snapshot()?;
        let mut body = self.response(epoch, self.client.recommend_songs(&query).await)?;
        selection(body["data"].take(), "dailySongs")
    }

    pub async fn daily_recommend_songs(&self) -> Result<Vec<TrackSummary>> {
        Ok(self.today_selection().await?.tracks)
    }

    pub async fn recommendation_dates(&self) -> Result<Vec<String>> {
        let (epoch, query) = self.authenticated_snapshot()?;
        let mut body = self.response(epoch, self.client.history_recommend_songs(&query).await)?;
        decode(body["data"]["dates"].take())
    }

    pub async fn past_selection(&self, date: &str) -> Result<DailySelection> {
        let (epoch, query) = self.authenticated_snapshot()?;
        let mut body = self.response(
            epoch,
            self.client
                .history_recommend_songs_detail(&query.param("date", date))
                .await,
        )?;
        selection(body["data"].take(), "songs")
    }
}
