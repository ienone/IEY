// The IM channel and the listening room have different ids. Only project
// displayable messages belonging to this listener and the current room.
use super::{account::current, tracks, CORE};
use iey_core::room::Invitation;
use serde::Deserialize;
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
    PairMembers {
        room: String,
    },
}

fn field(v: &Value, keys: &[&str]) -> Option<String> {
    keys.iter().find_map(|k| match &v[k] {
        Value::Number(n) => Some(n.to_string()),
        Value::String(s) if !s.is_empty() => Some(s.clone()),
        _ => None,
    })
}
fn number(v: &Value, k: &[&str]) -> Option<u64> {
    field(v, k)?.parse().ok()
}
fn yes(v: &Value, k: &str) -> bool {
    v[k] == true || v[k] == "true"
}
fn object(v: &Value, k: &str) -> Value {
    match &v[k] {
        Value::String(s) => serde_json::from_str(s).unwrap_or_default(),
        o => o.clone(),
    }
}
fn artwork(v: &Value) -> Option<String> {
    field(
        v,
        &["coverImgUrl", "picUrl", "coverUrl", "imgUrl", "avatarUrl"],
    )
    .map(|s| s.replacen("http://", "https://", 1))
}
fn artist(v: &Value) -> String {
    let names = rows(v, "artistName")
        .filter_map(Value::as_str)
        .collect::<Vec<_>>()
        .join(" / ");
    if names.is_empty() {
        field(v, &["artistName", "artist", "singer"]).unwrap_or_default()
    } else {
        names
    }
}
fn member(v: &Value) -> Option<Value> {
    let id = number(v, &["userId", "uid", "sendUid", "id"]).filter(|i| *i > 0)?;
    Some(
        json!({"id":id,"name":field(v,&["nickname","nickName","name"]).unwrap_or_else(||id.to_string()),"avatar":field(v,&["avatarUrl","avatar"])}),
    )
}
fn rows<'a>(v: &'a Value, k: &str) -> impl Iterator<Item = &'a Value> {
    v[k].as_array().into_iter().flatten()
}
fn song(v: &Value) -> Option<Value> {
    let detail = object(v, "songInfo");
    let s = if detail.is_object() { &detail } else { v };
    let id = number(s, &["resourceId", "songId"])?;
    let entry = field(s, &["bizId", "songBizId"])?;
    Some(json!({
        "id":id,"entry":entry,"title":field(s,&["title","name"]).unwrap_or_else(||format!("歌曲 {id}")),
        "artist":artist(s),"cover":artwork(s),
        "by":field(v,&["nickname","rcmdNickname"]),"mine":yes(v,"selfRcmd"),
        "author":number(v,&["rcmdUid","songRcmdUid"]),"likes":number(s,&["zanCnt"]),
        "up":number(s,&["upCnt"]),"liked":yes(s,"liked")||yes(v,"liked"),"voted":yes(s,"uped")||yes(v,"uped")
    }))
}
fn playback(v: &Value) -> Value {
    let p = object(v, "roomPlaySongInfo");
    let mut track = song(&object(&p, "playSong"));
    if let Some(t) = &mut track {
        if yes(&p, "liked") {
            t["liked"] = json!(true);
        }
        if let Some(n) = number(&p, &["playingSongZanCnt"]) {
            t["likes"] = json!(n.max(t["likes"].as_u64().unwrap_or(0)));
        }
    }
    json!({"track":track,"specified":p.get("playSong").is_some(),"liked":yes(&p,"liked"),"likes":number(&p,&["playingSongZanCnt"]),"position":number(&p,&["playedTime"]),
        "duration":number(&p,&["songDuration"]),"force":yes(&p,"forceSync"),"version":field(&p,&["version"]),
        "interval":number(v,&["heartBeatDuration"]).unwrap_or(4).clamp(1,30)})
}
fn snapshot(v: &Value, owner: u64) -> Value {
    let obj = object(v, "multiLtRoomSnapshot");
    let data = if obj.is_object() { &obj } else { v };
    let info = object(data, "multiRoomInfoDTO");
    let alt = object(data, "roomInfo");
    let group = object(data, "multiLtRoomUserAgg");
    let names = object(data, "roomUserList");
    let room = field(data, &["roomId"]);
    let link = room.as_ref().map(|r| {
        Invitation {
            room: r.clone(),
            inviter: owner,
            multi: true,
        }
        .link()
    });
    let users = if group.as_object().is_some_and(|g| !g.is_empty()) {
        &group
    } else {
        &names
    };
    let online = number(users, &["onlineNums"]).filter(|n| *n > 0);
    let mut known = std::collections::HashSet::new();
    let mut people: Vec<_> = rows(users, "onlineUserInfos").collect();
    if people.is_empty() {
        people = rows(&info, "roomUsers")
            .chain(rows(&alt, "roomUsers"))
            .collect();
    }
    let members: Vec<_> = people
        .into_iter()
        .filter_map(member)
        .filter(|m| known.insert(m["id"].as_u64()))
        .collect();
    json!({"room":room,"link":link,"status":v["status"],"wait":number(v,&["maxWaitTimeMills"]).unwrap_or(60000).clamp(5000,120000),
        "chat":field(&info,&["chatRoomId"]).or_else(||field(&alt,&["chatRoomId"])),"members":members,"count":online,"play":playback(data)})
}
fn line(v: &Value, room: &str, owner: u64) -> Option<Value> {
    if field(v, &["roomId"]).is_some_and(|r| r != room) {
        return None;
    }
    if let Some(allowed) = v["onlyCanSeeUserIds"].as_array() {
        if !allowed.is_empty()
            && !allowed
                .iter()
                .any(|id| id == owner || id == &owner.to_string())
        {
            return None;
        }
    }
    let body = object(v, "imChatRoomMsgBody");
    let rich = object(&body, "msgRichText");
    let resource = object(v, "resourceInfo");
    let song = if resource.is_object() {
        resource
    } else {
        object(&body, "resourceInfo")
    };
    let parts = rows(&rich, "contentTextList")
        .filter_map(|t| field(t, &["text"]))
        .collect::<String>();
    let text = field(&body, &["text", "msg", "mainStateText"])
        .or_else(|| field(v, &["text", "msg"]))
        .or_else(|| (!parts.is_empty()).then_some(parts))
        .or_else(|| field(&song, &["title"]))
        .or_else(|| field(&object(v, "emoji"), &["emojiName"]))?;
    let sender=member(&object(v,"userInfo")).or_else(||member(&object(v,"fromUser"))).or_else(||number(v,&["sendUid","userId","uid"]).map(|id|json!({"id":id,"name":field(v,&["nickname","nickName","name"]).unwrap_or_else(||"听友".into())})));
    let time = number(v, &["sendTime", "time"])?;
    Some(
        json!({"time":time,"sender":sender,"text":text,"key":field(v,&["msgId","id"]),"song":number(&song,&["resourceId","songId"]),"title":field(&song,&["title","songName","name"]),"artist":artist(&song),"cover":artwork(&song)}),
    )
}
async fn request(owner: u64, op: &str, payload: Value) -> Result<Value, String> {
    let body = CORE
        .room_action(owner, op.into(), payload.to_string())
        .await
        .map_err(|e| match e {
            iey_core::IeyError::RoomRejected(hint)
                if op == "join" && hint == "暂时无法使用一起听功能" =>
            {
                "网易云暂未允许加入该房间，请稍后重试".to_owned()
            }
            iey_core::IeyError::RoomRejected(hint) => hint,
            _ => "房间请求未成功，请检查网络和房间状态".to_owned(),
        })?;
    serde_json::from_str(&body).map_err(|_| "无法读取房间信息".to_owned())
}
pub async fn execute(owner: u64, action: Multi) -> Result<Value, String> {
    use Multi::*;
    if current()? != owner {
        return Err("账号已切换".into());
    }
    let response = match action {
        Detail {room,entry}=>{
            let data=request(owner,"songInfo",json!({"roomId":room,"songBizId":entry})).await?;
            let s=object(&data,"songInfo");
            json!({"entry":field(&s,&["bizId","songBizId"]).unwrap_or(entry),
              "likes":number(&data,&["playingSongZanCnt"]).max(number(&s,&["zanCnt"])),
              "liked":yes(&s,"liked")||yes(&data,"liked")})
        }
        Status => snapshot(&request(owner, "status", json!({})).await?, owner),
        Create { song, public } => snapshot(
            &request(
                owner,
                "create",
                json!({"songId":song.to_string(),"type":if public{2}else{1},"inviteUids":"[]","groupIds":"[]"}),
            )
            .await?,
            owner,
        ),
        Join { room, inviter } => {
            let data = snapshot(
                &request(
                    owner,
                    "join",
                    json!({"roomId":room,"inviterUid":inviter.to_string(),"agree":true}),
                )
                .await?,
                owner,
            );
            if data["room"] != room {
                return Err("未能确认加入的房间".into());
            }
            data
        }
        Match { song } => snapshot(
            &request(owner, "match", json!({"songId":song.to_string()})).await?,
            owner,
        ),
        Cancel => {
            request(owner, "cancel", json!({})).await?;
            Value::Null
        }
        Exit { room } => {
            request(owner, "exit", json!({"roomId":room,"exitType":"NORMAL_END"})).await?;
            Value::Null
        }
        Beat { room } => playback(&request(owner, "heartbeat", json!({"roomId":room})).await?),
        Members { room } => {
            let data = request(owner, "members", json!({"roomId":room})).await?;
            Value::Array(
                rows(&data, "multiLtRoomUserDTOList")
                    .filter(|v| !yes(v, "leave"))
                    .filter_map(member)
                    .collect(),
            )
        }
        PairMembers { room } => {
            let info = object(&request(owner, "pairStatus", json!({})).await?, "roomInfo");
            if field(&info, &["roomId"]).as_deref() != Some(&room) {
                return Ok(Value::Null);
            }
            Value::Array(rows(&info, "roomUsers").filter_map(member).collect())
        }
        Queue { room, played } => {
            let mut cursor = String::new();
            let mut seen = std::collections::HashSet::new();
            let mut entries = Vec::new();
            while entries.len()<1000&&seen.insert(cursor.clone()) {
                let mut payload = json!({"roomId":room,"page":json!({"cursor":cursor,"size":50}).to_string()});
                if played {
                    payload["sort"] = json!(2);
                }
                let data = request(owner, if played { "played" } else { "waiting" }, payload).await?;
                entries.extend(rows(&data, "songLists").filter_map(song));
                let page = object(&data, "page");
                if !yes(&page, "more") {
                    break;
                }
                let Some(next) = field(&page, &["cursor"]) else { break };
                cursor = next;
            }
            let mut keys=std::collections::HashSet::new();
            entries.retain(|item|keys.insert(item["entry"].as_str().unwrap_or_default().to_owned()));
            Value::Array(entries)
        }
        Vote {
            room,
            entry,
            song,
            operation,
        } => {
            if !matches!(operation, 1 | 2 | 3 | 4 | 7) {
                return Err("未知的歌曲操作".into());
            }
            request(
                owner,
                "operate",
                json!({"roomId":room,"songId":song.to_string(),"bizId":entry,"operate":operation}),
            )
            .await?;
            Value::Null
        }
        Track { song } => tracks(vec![CORE.track_detail(song).await.map_err(|_| "无法读取房间歌曲")?]),
        History { room, cursor } => {
            let mut page = json!({"size":50});
            if let Some(c) = cursor {
                page["cursor"] = json!(c);
            }
            let data = request(
                owner,
                "history",
                json!({"roomId":room,"direction":0,"page":page.to_string()}),
            )
            .await?;
            let page = object(&data, "page");
            let items: Vec<_> = data["records"]
                .as_array()
                .ok_or("暂时无法读取聊天记录")?
                .iter()
                .filter_map(|v| line(v, &room, owner))
                .collect();
            json!({"items":items,"next":if yes(&page,"more"){field(&page,&["cursor"])}else{None}})
        }
        Send { room, chat, text } => {
            let text = text.trim();
            if text.is_empty() || text.encode_utf16().count() > 100 {
                return Err("请输入 1 至 100 个字符".into());
            }
            let ext = json!({"bizType":"listenTogether","ltType":"MULTI_MATCH_SONG","roomId":room});
            let response=request(owner,"send",json!({"chatroomId":chat,"msgType":0,"clientExt":ext.to_string(),"msgBody":json!({"msg":text,"msgType":0}).to_string()})).await?;
            if response == false || response["result"] == false {
                return Err("发送失败".into());
            }
            Value::Null
        }
    };
    Ok(response)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn messages_stay_in_their_room() {
        let v = json!({"roomId":"a","id":8,"time":"123","onlyCanSeeUserIds":["7"],"imChatRoomMsgBody":"{\"msg\":\"hi\"}"});
        assert!(line(&v, "a", 9).is_none());
        assert!(line(&v, "b", 7).is_none());
        let ok = line(&v, "a", 7).unwrap();
        assert_eq!(ok["text"], "hi");
        assert!(ok["sender"].is_null());
    }
    #[test]
    fn projection_keeps_entry_and_song_separate() {
        let v = json!({"multiLtRoomSnapshot":{"roomId":"a","multiRoomInfoDTO":{"chatRoomId":"b"},"roomPlaySongInfo":{"playedTime":"700","playSong":{"songInfo":{"bizId":"q","resourceId":"5","title":"song"}}}}});
        let data = snapshot(&v, 9);
        assert_eq!(data["room"], "a");
        assert_eq!(data["chat"], "b");
        assert_eq!(data["play"]["track"]["id"], 5);
        assert_eq!(data["play"]["track"]["entry"], "q");
    }
}
