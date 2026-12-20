use super::*;

#[derive(Deserialize)]
#[serde(tag = "section", rename_all = "snake_case")]
pub enum Request {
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
}

pub(super) async fn execute(request: Request) -> Result<Value, BridgeError> {
    use Request::*;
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
                        let mut item = crate::track(entry.track);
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
    };
    Ok(result)
}
