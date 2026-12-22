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

pub(super) async fn execute(request: Request) -> Response {
    use Request::*;
    let api = &*CORE;
    match request {
        Saved { kind, id } => {
            let kind = if kind == "artist" {
                CatalogKind::Artist
            } else {
                CatalogKind::Album
            };
            data(api.catalog_saved(kind, id).await?)
        }
        Profile => data(api.listener_details(current()?).await?),
        Lists => data(api.user_playlists(current()?).await?),
        Likes => data(api.favorites(current()?).await?),
        Daily => daily(api.today_selection().await?),
        Dates => data(api.recommendation_dates().await?),
        Past { date } => daily(api.past_selection(&date).await?),
        Recent => {
            let history = api.recent_history(100).await?;
            #[derive(Serialize)]
            struct Play {
                #[serde(flatten)]
                track: iey_core::TrackSummary,
                at: Option<i64>,
            }
            data(
                history
                    .into_iter()
                    .map(|entry| Play {
                        track: entry.track,
                        at: entry.played_at_ms,
                    })
                    .collect::<Vec<_>>(),
            )
        }
        CloudLyrics { id } => data(api.cloud_lyrics(current()?, id).await?.lines),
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
            }?;
            let slots = iey_core::playback::radio_candidates(
                batch.iter().map(|t| t.id).collect(),
                discarded,
                current_id,
                played,
                fallback,
            );
            let mut rows: Vec<_> = batch.into_iter().map(Some).collect();
            data(
                slots
                    .into_iter()
                    .filter_map(|i| rows[i as usize].take())
                    .collect::<Vec<_>>(),
            )
        }
        Cloud => {
            let (rows, used, total) = api.cloud_tracks(current()?).await?;
            #[derive(Serialize)]
            struct Library {
                tracks: Vec<iey_core::TrackSummary>,
                used: Option<u64>,
                total: Option<u64>,
            }
            data(Library {
                tracks: rows,
                used,
                total,
            })
        }
        Record { week } => {
            #[derive(Serialize)]
            struct Records {
                tracks: Vec<iey_core::TrackSummary>,
                counts: Vec<u32>,
            }
            let records = api.user_play_record(current()?, week).await?;
            let (tracks, counts) = records.into_iter().map(|r| (r.track, r.play_count)).unzip();
            data(Records { tracks, counts })
        }
        Fm { mode } => match mode.as_deref() {
            None | Some("default") => data(api.personal_fm().await?),
            Some(m) => data(api.radio_mode(current()?, m.to_owned()).await?),
        },
        Smart { playlist, song } => data(api.heart_tracks(current()?, playlist, song).await?),
    }
}

// Dart's map contract is string-keyed. MessagePack otherwise preserves the
// integer keys used by the core and the Android bindings.
fn daily(selection: iey_core::DailySelection) -> Response {
    #[derive(Serialize)]
    struct Edition {
        tracks: Vec<iey_core::TrackSummary>,
        reasons: std::collections::HashMap<String, String>,
    }
    data(Edition {
        tracks: selection.tracks,
        reasons: selection
            .reasons
            .into_iter()
            .map(|(id, text)| (id.to_string(), text))
            .collect(),
    })
}
