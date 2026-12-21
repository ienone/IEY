use super::{RoomBeat, RoomLine, RoomSong, RoomStatus};
use crate::inbox::{art as artwork, contact as member, text as field, Contact};
use crate::room::Invitation;
use serde_json::Value;

pub(super) fn number(v: &Value, k: &[&str]) -> Option<u64> {
    field(v, k)?.parse().ok()
}
pub(super) fn yes(v: &Value, k: &str) -> bool {
    v[k] == true || v[k] == "true"
}
pub(super) fn object(v: &Value, k: &str) -> Value {
    match &v[k] {
        Value::String(s) => serde_json::from_str(s).unwrap_or_default(),
        o => o.clone(),
    }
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
pub(super) fn rows<'a>(v: &'a Value, k: &str) -> impl Iterator<Item = &'a Value> {
    v[k].as_array().into_iter().flatten()
}
pub(super) fn song(v: &Value) -> Option<RoomSong> {
    let detail = object(v, "songInfo");
    let s = if detail.as_object().is_some_and(|o| !o.is_empty()) {
        &detail
    } else {
        v
    };
    let id = number(s, &["resourceId", "songId"]).filter(|id| *id > 0)?;
    let entry = field(s, &["bizId", "songBizId"])?;
    Some(RoomSong {
        id,
        entry,
        title: field(s, &["title", "name"]),
        artist: artist(s),
        cover: artwork(s),
        by: field(v, &["nickname", "rcmdNickname"]),
        mine: yes(v, "selfRcmd"),
        author: number(v, &["rcmdUid", "songRcmdUid"]),
        likes: number(s, &["zanCnt"]),
        up: number(s, &["upCnt"]),
        liked: yes(s, "liked") || yes(v, "liked"),
        voted: yes(s, "uped") || yes(v, "uped"),
    })
}

pub(super) fn playback(v: &Value) -> RoomBeat {
    let p = object(v, "roomPlaySongInfo");
    let mut track = song(&object(&p, "playSong"));
    let liked = yes(&p, "liked");
    let likes = number(&p, &["playingSongZanCnt"]);
    if let Some(t) = &mut track {
        t.liked |= liked;
        t.likes = t.likes.max(likes);
    }
    RoomBeat {
        track,
        specified: p.get("playSong").is_some(),
        liked,
        likes,
        position: number(&p, &["playedTime"]),
        duration: number(&p, &["songDuration"]),
        force: yes(&p, "forceSync"),
        version: field(&p, &["version"]),
        interval: number(v, &["heartBeatDuration"]).unwrap_or(4).clamp(1, 30),
    }
}
pub(super) fn snapshot(v: &Value, owner: u64) -> RoomStatus {
    let obj = object(v, "multiLtRoomSnapshot");
    let data = if obj.as_object().is_some_and(|o| !o.is_empty()) {
        &obj
    } else {
        v
    };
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
        .filter(|m| known.insert(m.id))
        .collect();
    RoomStatus {
        room,
        link,
        status: field(v, &["status"]),
        wait: number(v, &["maxWaitTimeMills"])
            .unwrap_or(60000)
            .clamp(5000, 120000),
        chat: field(&info, &["chatRoomId"]).or_else(|| field(&alt, &["chatRoomId"])),
        members,
        count: online,
        play: playback(data),
    }
}
pub(super) fn line(v: &Value, room: &str, owner: u64) -> Option<RoomLine> {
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
    let song = if resource.as_object().is_some_and(|o| !o.is_empty()) {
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
    let sender = member(&object(v, "userInfo"))
        .or_else(|| member(&object(v, "fromUser")))
        .or_else(|| {
            // A top-level id identifies the event, never its author.
            let id = number(v, &["sendUid", "userId", "uid"]).filter(|id| *id > 0)?;
            Some(Contact {
                id,
                name: field(v, &["nickname", "nickName", "name"]).unwrap_or_else(|| id.to_string()),
                avatar: field(v, &["avatarUrl", "avatar"]).map(crate::inbox::secure),
            })
        });
    let time = number(v, &["sendTime", "time"])?;
    Some(RoomLine {
        time,
        sender,
        text,
        key: field(v, &["msgId", "id"]),
        song: number(&song, &["resourceId", "songId"]).filter(|id| *id > 0),
        title: field(&song, &["title", "songName", "name"]),
        artist: artist(&song),
        cover: artwork(&song),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn messages_stay_in_their_room() {
        let v = json!({"roomId":"a","id":8,"time":"123","onlyCanSeeUserIds":["7"],"imChatRoomMsgBody":"{\"msg\":\"hi\"}"});
        assert!(line(&v, "a", 9).is_none());
        assert!(line(&v, "b", 7).is_none());
        let ok = line(&v, "a", 7).unwrap();
        assert_eq!(ok.text, "hi");
        assert!(ok.sender.is_none());
        let shared = json!({"roomId":"a","onlyCanSeeUserIds":[7],"sendUid":42,"nickname":"明","sendTime":300,
            "imChatRoomMsgBody":{"text":"推歌"},"resourceInfo":{"resourceId":"243","title":"曲名","artistName":["甲","乙"]}});
        let card = line(&shared, "a", 7).unwrap();
        assert_eq!(card.sender.unwrap().name, "明");
        assert_eq!(card.song, Some(243));
        assert_eq!(card.title.as_deref(), Some("曲名"));
        assert_eq!(card.artist, "甲 / 乙");
        assert!(line(&shared, "a", 8).is_none());
    }
    #[test]
    fn projection_keeps_entry_and_song_separate() {
        let v = json!({"multiLtRoomSnapshot":{"roomId":"a","multiRoomInfoDTO":{"chatRoomId":"b"},"roomPlaySongInfo":{"playedTime":"700","playSong":{"songInfo":{"bizId":"q","resourceId":"5","title":"song"}}}}});
        let data = snapshot(&v, 9);
        assert_eq!(data.room.as_deref(), Some("a"));
        assert_eq!(data.chat.as_deref(), Some("b"));
        let track = data.play.track.unwrap();
        assert_eq!(track.id, 5);
        assert_eq!(track.entry, "q");
        let queued = song(
            &json!({"songInfo":{"resourceId":8,"bizId":"2","upCnt":"3","zanCnt":15},"uped":true}),
        )
        .unwrap();
        assert!(queued.voted);
        assert_eq!((queued.up, queued.likes), (Some(3), Some(15)));
        assert!(playback(&json!({"roomPlaySongInfo":{"playSong":null}})).specified);
        assert!(!playback(&json!({})).specified);
    }
}
