use crate::{decode, invalid, IeyCore, Result};
use ncm_api_rs::{CryptoType, RequestOption};
use serde::Deserialize;
use serde_json::{json, Value};

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TogetherRoom {
    pub room_id: String,
    #[serde(default)]
    pub room_users: Vec<TogetherMember>,
}
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TogetherMember {
    pub user_id: u64,
    #[serde(default)]
    pub nickname: Option<String>,
}
#[derive(Debug, Clone)]
pub struct TogetherPlay {
    pub song: u64,
    pub user: u64,
    pub playing: bool,
    pub progress: u64,
    pub sequence: u64,
}

#[derive(Debug, Clone)]
pub struct RoomSnapshot {
    pub play: Option<TogetherPlay>,
    pub order: Vec<u64>,
}

fn playlist(ids: &[u64], song: u64) -> Value {
    let anchor = ids
        .iter()
        .position(|&id| id == song)
        .map_or(-1, |i| i as i64);
    json!({"anchorPosition":anchor,"anchorSongId":song.to_string(),"clientSeq":0,
        "displayList":ids.iter().map(u64::to_string).collect::<Vec<_>>(),"playMode":"ORDER_LOOP"})
}

fn number(value: &Value) -> Option<u64> {
    value.as_u64().or_else(|| value.as_str()?.parse().ok())
}

fn play(data: &Value) -> Result<Option<TogetherPlay>> {
    let cmd = &data["playCommand"];
    if cmd.is_null() {
        return Ok(None);
    }
    let Some(song) = number(&cmd["targetSongId"]).filter(|s| *s > 0) else {
        return Ok(None);
    };
    let playing = match cmd["playStatus"].as_str() {
        Some("PLAY") => true,
        Some("PAUSE") => false,
        _ => return Err(invalid("unknown room playback state")),
    };
    Ok(Some(TogetherPlay {
        song,
        playing,
        user: number(&cmd["userId"]).unwrap_or_default(),
        progress: number(&cmd["progress"]).ok_or_else(|| invalid("missing room position"))?,
        sequence: number(&cmd["serverSeq"]).ok_or_else(|| invalid("missing room sequence"))?,
    }))
}

impl IeyCore {
    async fn together(&self, owner: u64, operation: &str, data: Value) -> Result<Value> {
        let (epoch, q) = self.owned_snapshot(owner)?;
        let options = RequestOption {
            crypto: CryptoType::Eapi,
            cookie: q.cookie,
            timeout: Some(9000),
            ..Default::default()
        };
        let response = self
            .client
            .request(&format!("/api/listen/together/{operation}"), data, options)
            .await;
        let mut body = self.response(epoch, response)?;
        let data = body["data"].take();
        if data["result"] == false {
            return Err(invalid(
                data["hintText"].as_str().unwrap_or("room request declined"),
            ));
        }
        Ok(data)
    }

    pub async fn together_status(&self, owner: u64) -> Result<Option<TogetherRoom>> {
        let mut data = self.together(owner, "status/get", json!({})).await?;
        match data["inRoom"].as_bool() {
            Some(false) => Ok(None),
            Some(true) => decode(data["roomInfo"].take()).map(Some),
            None => Err(invalid("missing room status")),
        }
    }

    pub async fn together_create(&self, owner: u64) -> Result<TogetherRoom> {
        let mut data = self
            .together(
                owner,
                "room/create",
                json!({"refer":"songplay_more","inviteUid":""}),
            )
            .await?;
        decode(data["roomInfo"].take())
    }

    pub async fn together_join(
        &self,
        owner: u64,
        room: &str,
        inviter: u64,
    ) -> Result<TogetherRoom> {
        let mut data = self
            .together(
                owner,
                "play/invitation/accept",
                json!({
                    "roomId":room,"inviterId":inviter.to_string(),"refer":"inbox_invite"
                }),
            )
            .await?;
        let joined: TogetherRoom = decode(data["roomInfo"].take())?;
        if joined.room_id != room {
            return Err(invalid("invitation room mismatch"));
        }
        Ok(joined)
    }

    pub async fn together_leave(&self, owner: u64, room: &str) -> Result<()> {
        self.together(
            owner,
            "end/v2",
            json!({"roomId":room,"shareInfo":"null","needRecord":"false",
            "scene":"","exitType":"NORMAL_END","exitReason":"null"}),
        )
        .await?;
        Ok(())
    }

    async fn room_list(&self, owner: u64, room: &str, list: &Value) -> Result<Value> {
        self.together(
            owner,
            "sync/playlist/get",
            json!({"roomId":room,"playlistParam":list.to_string()}),
        )
        .await
    }

    pub async fn together_poll(
        &self,
        owner: u64,
        room: &str,
        song: u64,
        ids: Vec<u64>,
    ) -> Result<RoomSnapshot> {
        let data = self.room_list(owner, room, &playlist(&ids, song)).await?;
        let display = &data["playlist"]["displayList"]["result"];
        let order = display
            .as_array()
            .into_iter()
            .flatten()
            .take(1000)
            .filter_map(number)
            .collect();
        Ok(RoomSnapshot {
            play: play(&data)?,
            order,
        })
    }

    pub async fn together_queue(
        &self,
        owner: u64,
        room: &str,
        song: u64,
        ids: Vec<u64>,
        sequence: u64,
    ) -> Result<()> {
        if ids.is_empty() || ids.len() > 1000 {
            return Err(invalid("invalid room queue length"));
        }
        let mut list = playlist(&ids, song);
        let data = self.room_list(owner, room, &list).await?;
        let mut versions = data["playlist"]["version"]
            .as_array()
            .cloned()
            .unwrap_or_default();
        if let Some(mine) = versions
            .iter_mut()
            .find(|v| number(&v["userId"]) == Some(owner))
        {
            mine["version"] = json!(number(&mine["version"]).unwrap_or(0).saturating_add(1));
        } else {
            versions.push(json!({"userId":owner,"version":0}));
        }
        list["clientSeq"] = json!(sequence);
        list["commandType"] = json!("REPLACE");
        list["version"] = json!(versions);
        self.together(
            owner,
            "sync/list/command/report",
            json!({"roomId":room,
            "playlistParam":list.to_string(),"clientSeq":sequence.to_string()}),
        )
        .await?;
        Ok(())
    }

    pub async fn together_beat(
        &self,
        owner: u64,
        room: &str,
        song: u64,
        playing: bool,
        progress: u64,
    ) -> Result<()> {
        self.together(owner, "heartbeat", json!({"roomId":room,"songId":song.to_string(),
            "playStatus":if playing {"PLAY"} else {"PAUSE"},"progress":progress.to_string(),"playlistVersion":"[]"})).await?;
        Ok(())
    }

    #[allow(clippy::too_many_arguments)]
    pub async fn together_report(
        &self,
        owner: u64,
        room: &str,
        former: u64,
        song: u64,
        action: &str,
        playing: bool,
        progress: u64,
        sequence: u64,
    ) -> Result<()> {
        if !matches!(action, "PLAY" | "PAUSE" | "GOTO" | "PROGRESS") {
            return Err(invalid("unknown playback command"));
        }
        let cmd = json!({"clientSeq":sequence,"commandType":action,"formerSongId":former.to_string(),
            "targetSongId":song.to_string(),"playStatus":if playing {"PLAY"} else {"PAUSE"},"progress":progress,
            "serverSeq":0,"userId":0,"triggerType":"MANUAL"});
        self.together(
            owner,
            "play/command/report",
            json!({"roomId":room,"commandInfo":cmd.to_string()}),
        )
        .await?;
        Ok(())
    }
}
pub struct PairConnection {
    pub room: TogetherRoom,
    pub created: bool,
    pub conflict: bool,
}
impl IeyCore {
    /// Reconcile the listener's other devices before creating a second room.
    pub async fn connect_pair(
        &self,
        owner: u64,
        room: Option<String>,
        inviter: Option<u64>,
    ) -> Result<PairConnection> {
        let epoch = self.session_epoch()?;
        if let Some(existing) = self.together_status(owner).await? {
            drop(self.current(epoch)?);
            let conflict = room.is_some_and(|target| existing.room_id != target);
            return Ok(PairConnection {
                room: existing,
                created: false,
                conflict,
            });
        }
        drop(self.current(epoch)?);
        let (room, created) = match (room, inviter) {
            (Some(id), Some(inviter)) => (self.together_join(owner, &id, inviter).await?, false),
            (None, None) => (self.together_create(owner).await?, true),
            _ => return Err(invalid("incomplete room invitation")),
        };
        drop(self.current(epoch)?);
        Ok(PairConnection {
            room,
            created,
            conflict: false,
        })
    }
}

pub struct PairPoll {
    pub room: String,
    pub song: u64,
    pub ids: Vec<u64>,
    pub known: Vec<u64>,
    pub beat: bool,
    pub playing: bool,
    pub progress: u64,
}

impl IeyCore {
    /// A missing room on a heartbeat ends the session. Only fetch missing tracks.
    pub async fn poll_pair(
        &self,
        owner: u64,
        poll: PairPoll,
    ) -> Result<Option<(RoomSnapshot, Vec<crate::TrackSummary>)>> {
        let PairPoll {
            room,
            song,
            ids,
            known,
            beat,
            playing,
            progress,
        } = poll;
        if beat {
            if !self
                .together_status(owner)
                .await?
                .is_some_and(|r| r.room_id == room)
            {
                return Ok(None);
            }
        }
        if beat && song != 0 {
            self.together_beat(owner, &room, song, playing, progress)
                .await?;
        }
        let snapshot = self.together_poll(owner, &room, song, ids).await?;

        let known: std::collections::HashSet<_> = known.into_iter().collect();
        let mut needed = snapshot
            .order
            .iter()
            .copied()
            .chain(snapshot.play.as_ref().map(|p| p.song))
            .filter(|id| !known.contains(id))
            .collect::<Vec<_>>();
        needed.sort_unstable();
        needed.dedup();
        let mut added = Vec::new();
        for part in needed.chunks(100) {
            added.extend(self.together_tracks(owner, part.to_vec()).await?);
        }
        Ok(Some((snapshot, added)))
    }
}
