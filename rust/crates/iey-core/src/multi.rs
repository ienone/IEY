//! Multi-listener operations shared by the desktop and Android clients.
mod decode;
mod transport;

use crate::inbox::{contact as member, text as field, Contact};
use crate::{IeyCore, IeyError, Result, TrackSummary};
use decode::*;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

#[derive(Deserialize)]
#[serde(tag = "method", rename_all = "snake_case")]
pub enum Multi {
    Detail {
        room: String,
        entry: String,
    },
    Status,
    Create {
        song: u64,
        public: bool,
    },
    Join {
        room: String,
        inviter: u64,
    },
    Match {
        song: u64,
    },
    Cancel,
    Exit {
        room: String,
    },
    Beat {
        room: String,
    },
    Members {
        room: String,
    },
    Queue {
        room: String,
        played: bool,
    },
    Vote {
        room: String,
        entry: String,
        song: u64,
        operation: u8,
    },
    History {
        room: String,
        cursor: Option<String>,
    },
    Send {
        room: String,
        chat: String,
        text: String,
    },
    Track {
        song: u64,
    },
    #[serde(skip)]
    PairAccess,
    PairMembers {
        room: String,
    },
}

#[derive(Serialize)]
pub struct RoomSong {
    pub id: u64,
    pub entry: String,
    pub title: Option<String>,
    pub artist: String,
    pub cover: Option<String>,
    pub by: Option<String>,
    pub mine: bool,
    pub author: Option<u64>,
    pub likes: Option<u64>,
    pub up: Option<u64>,
    pub liked: bool,
    pub voted: bool,
}

#[derive(Serialize)]
pub struct RoomBeat {
    pub track: Option<RoomSong>,
    pub specified: bool,
    pub liked: bool,
    pub likes: Option<u64>,
    pub position: Option<u64>,
    pub duration: Option<u64>,
    pub force: bool,
    pub version: Option<String>,
    pub interval: u64,
}

#[derive(Serialize)]
pub struct RoomStatus {
    pub room: Option<String>,
    pub link: Option<String>,
    pub status: Option<String>,
    pub wait: u64,
    pub chat: Option<String>,
    pub members: Vec<Contact>,
    pub count: Option<u64>,
    pub play: RoomBeat,
}

#[derive(Serialize)]
pub struct RoomLine {
    pub time: u64,
    pub sender: Option<Contact>,
    pub text: String,
    pub key: Option<String>,
    pub song: Option<u64>,
    pub title: Option<String>,
    pub artist: String,
    pub cover: Option<String>,
}

#[derive(Serialize)]
pub struct RoomHistory {
    pub items: Vec<RoomLine>,
    pub next: Option<String>,
}

#[derive(Serialize)]
pub struct RoomVotes {
    pub entry: String,
    pub likes: Option<u64>,
    pub liked: bool,
}

#[derive(Serialize)]
pub struct PairInfo {
    pub chat: Option<String>,
    pub created: Option<u64>,
    pub members: Vec<Contact>,
}

pub enum MultiReply {
    Status { data: RoomStatus },
    Beat { data: RoomBeat },
    Members { users: Vec<Contact> },
    Queue { songs: Vec<RoomSong> },
    Detail { data: RoomVotes },
    History { data: RoomHistory },
    Pair { info: Option<PairInfo> },
    Access { account: String, token: String },
    Track { song: TrackSummary },
    Done,
}

impl IeyCore {
    pub async fn multi_room(&self, owner: u64, action: Multi) -> Result<MultiReply> {
        use Multi::*;
        let request = |payload| self.room_request(owner, &action, payload);
        let status = |data| MultiReply::Status { data };
        Ok(match &action {
            Detail { room, entry } => {
                let data = request(json!({"roomId":room,"songBizId":entry})).await?;
                let s = object(&data, "songInfo");
                MultiReply::Detail {
                    data: RoomVotes {
                        entry: field(&s, &["bizId", "songBizId"]).unwrap_or_else(|| entry.clone()),
                        likes: number(&data, &["playingSongZanCnt"]).max(number(&s, &["zanCnt"])),
                        liked: yes(&s, "liked") || yes(&data, "liked"),
                    },
                }
            }
            Status => status(snapshot(&request(json!({})).await?, owner)),
            Create { song, public } => status(snapshot(
                &request(json!({
                    "songId": song.to_string(),
                    "type": if *public { 2 } else { 1 },
                    "inviteUids": "[]", "groupIds": "[]"
                }))
                .await?,
                owner,
            )),
            Join { room, inviter } => {
                let data = snapshot(
                    &request(json!({"roomId":room,"inviterUid":inviter.to_string(),"agree":true}))
                        .await?,
                    owner,
                );
                if data.room.as_ref() != Some(room) {
                    return Err(IeyError::RoomMismatch);
                }
                status(data)
            }
            Match { song } => status(snapshot(
                &request(json!({"songId":song.to_string()})).await?,
                owner,
            )),
            Cancel => {
                request(json!({})).await?;
                MultiReply::Done
            }
            Exit { room } => {
                request(json!({"roomId":room,"exitType":"NORMAL_END"})).await?;
                MultiReply::Done
            }
            Beat { room } => MultiReply::Beat {
                data: playback(&request(json!({"roomId":room})).await?),
            },
            Members { room } => {
                let data = request(json!({"roomId":room})).await?;
                let mut seen = std::collections::HashSet::new();
                MultiReply::Members {
                    users: rows(&data, "multiLtRoomUserDTOList")
                        .filter(|v| !yes(v, "leave"))
                        .filter_map(member)
                        .filter(|m| seen.insert(m.id))
                        .collect(),
                }
            }
            PairAccess => {
                let data = request(json!({"bizName":"music_listenTogether"})).await?;
                MultiReply::Access {
                    account: credential(&data, "accId")?,
                    token: credential(&data, "token")?,
                }
            }
            PairMembers { room } => {
                let info = object(&request(json!({})).await?, "roomInfo");
                MultiReply::Pair {
                    info: (field(&info, &["roomId"]).as_ref() == Some(room)).then(|| PairInfo {
                        members: rows(&info, "roomUsers").filter_map(member).collect(),
                        chat: field(&info, &["chatRoomId"]),
                        created: number(&info, &["roomCreateTime"]),
                    }),
                }
            }
            Queue { room, played } => {
                let mut cursor = String::new();
                let mut seen = std::collections::HashSet::new();
                let mut entries = Vec::new();
                let mut keys = std::collections::HashSet::new();
                while entries.len() < 1000 && seen.insert(cursor.clone()) {
                    let page = json!({"cursor":cursor,"size":50});
                    let mut payload = json!({"roomId":room,"page":page.to_string()});
                    if *played {
                        payload["sort"] = json!(2);
                    }
                    let data = request(payload).await?;
                    entries.extend(
                        rows(&data, "songLists")
                            .filter_map(song)
                            .filter(|item| keys.insert(item.entry.clone()))
                            .take(1000 - entries.len()),
                    );
                    let page = object(&data, "page");
                    if !yes(&page, "more") {
                        break;
                    }
                    let Some(next) = field(&page, &["cursor"]) else {
                        break;
                    };
                    cursor = next;
                }
                MultiReply::Queue { songs: entries }
            }
            Vote {
                room,
                entry,
                song,
                operation,
            } => {
                if !matches!(operation, 1 | 2 | 3 | 4 | 7) {
                    return Err(IeyError::RoomOperation);
                }
                request(json!({
                    "roomId": room,
                    "songId": song.to_string(),
                    "bizId": entry,
                    "operate": operation,
                }))
                .await?;
                MultiReply::Done
            }
            Track { song } => {
                let (epoch, _) = self.owned_snapshot(owner)?;
                let song = self.track_detail(*song).await?;
                drop(self.current(epoch)?);
                MultiReply::Track { song }
            }
            History { room, cursor } => {
                let mut page = json!({"size":50});
                if let Some(c) = cursor {
                    page["cursor"] = json!(c);
                }
                let data =
                    request(json!({"roomId":room,"direction":0,"page":page.to_string()})).await?;
                let page = object(&data, "page");
                let items: Vec<_> = data["records"]
                    .as_array()
                    .ok_or_else(|| crate::invalid("missing chat records"))?
                    .iter()
                    .filter_map(|v| line(v, room, owner))
                    .collect();
                MultiReply::History {
                    data: RoomHistory {
                        items,
                        next: if yes(&page, "more") {
                            field(&page, &["cursor"])
                        } else {
                            None
                        },
                    },
                }
            }
            Send { room, chat, text } => {
                request(message_payload(room, chat, text)?).await?;
                MultiReply::Done
            }
        })
    }
}

fn credential(data: &Value, key: &str) -> Result<String> {
    data[key]
        .as_str()
        .filter(|s| !s.trim().is_empty())
        .map(str::to_owned)
        .ok_or_else(|| crate::invalid("missing chat credentials"))
}

fn message_payload(room: &str, chat: &str, text: &str) -> Result<Value> {
    let text = text.trim();
    if text.is_empty() || text.encode_utf16().count() > 100 {
        return Err(IeyError::RoomMessageLength);
    }
    let context = json!({
        "bizType": "listenTogether",
        "ltType": "MULTI_MATCH_SONG",
        "roomId": room,
    });
    Ok(json!({
        "chatroomId": chat,
        "msgType": 0,
        "clientExt": context.to_string(),
        "msgBody": json!({"msg": text, "msgType": 0}).to_string(),
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn chat_payload_targets_the_channel_and_identifies_the_room() {
        let text = "🎵".repeat(50);
        let data = message_payload("room", "channel", &format!(" {text} ")).unwrap();
        assert_eq!(data["chatroomId"], "channel");
        assert_eq!(object(&data, "clientExt")["roomId"], "room");
        assert_eq!(object(&data, "msgBody")["msg"], text);
        for invalid in [" ".to_owned(), format!("{text}a")] {
            assert!(matches!(
                message_payload("room", "channel", &invalid),
                Err(IeyError::RoomMessageLength)
            ));
        }
    }
}
