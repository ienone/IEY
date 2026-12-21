//! Normalize the several generations of NetEase inbox payloads before crossing FFI.
use crate::{invalid, ListenerDetails, Result};
use serde_json::Value;
use std::borrow::Cow;

#[derive(serde::Serialize)]
pub struct Contact {
    pub id: u64,
    pub name: String,
    pub avatar: Option<String>,
}
#[derive(serde::Serialize)]
pub struct PublicProfile {
    #[serde(flatten)]
    pub contact: Contact,
    #[serde(flatten)]
    pub details: ListenerDetails,
}
#[derive(serde::Serialize)]
pub struct Attachment {
    pub title: String,
    pub caption: Option<String>,
    pub image: Option<String>,
}
#[derive(serde::Serialize)]
pub struct Message {
    #[serde(flatten)]
    pub sender: Option<Contact>,
    pub text: String,
    pub time: i64,
    pub unread: i32,
    pub link: Option<String>,
    #[serde(rename = "messageId")]
    pub message_id: Option<String>,
    #[serde(rename = "attachment")]
    pub shared: Option<Attachment>,
}
#[derive(serde::Serialize)]
pub struct InboxPage {
    #[serde(rename = "items")]
    pub messages: Vec<Message>,
    pub more: bool,
    #[serde(skip_serializing)]
    pub counts: std::collections::HashMap<String, i32>,
}

pub(crate) fn object(value: &Value) -> Cow<'_, Value> {
    if let Some(s) = value.as_str() {
        if let Ok(v @ Value::Object(_)) = serde_json::from_str(s) {
            return Cow::Owned(v);
        }
    }
    Cow::Borrowed(value)
}
pub(crate) fn text(v: &Value, keys: &[&str]) -> Option<String> {
    keys.iter().find_map(|k| match &v[*k] {
        Value::String(s) if !s.trim().is_empty() => Some(s.clone()),
        Value::Number(n) => Some(n.to_string()),
        Value::Bool(b) => Some(b.to_string()),
        _ => None,
    })
}
fn number<T: std::str::FromStr>(v: &Value, keys: &[&str]) -> Option<T> {
    text(v, keys)?.parse().ok()
}
pub(crate) fn secure(url: String) -> String {
    match url.strip_prefix("http://") {
        Some(rest) => format!("https://{rest}"),
        None => url,
    }
}
pub(crate) fn art(v: &Value) -> Option<String> {
    text(
        v,
        &["coverImgUrl", "picUrl", "coverUrl", "imgUrl", "avatarUrl"],
    )
    .map(secure)
}
pub(crate) fn contact(v: &Value) -> Option<Contact> {
    let id = number::<u64>(v, &["userId", "uid", "sendUid", "id"]).filter(|n| *n > 0)?;
    Some(Contact {
        id,
        name: text(v, &["nickname", "nickName", "name"]).unwrap_or_else(|| id.to_string()),
        avatar: text(v, &["avatarUrl", "avatar"]).map(secure),
    })
}
pub fn profile(body: &Value, user: u64) -> Result<PublicProfile> {
    let v = object(&body["profile"]);
    let contact = contact(&v)
        .filter(|c| c.id == user)
        .ok_or_else(|| invalid("profile mismatch"))?;
    let details = ListenerDetails {
        background_url: text(&v, &["backgroundUrl"]).map(secure),
        signature: text(&v, &["signature"]),
        follows: number(&v, &["follows"]),
        followeds: number(&v, &["followeds"]),
        level: number(body, &["level"]),
        listen_songs: number(body, &["listenSongs"]),
    };
    Ok(PublicProfile { contact, details })
}
fn resource(payload: &Value) -> Option<(String, Attachment)> {
    for kind in ["song", "playlist", "album", "artist"] {
        let v = object(&payload[kind]);
        let Some(id) = number::<u64>(&v, &["id"]).filter(|n| *n > 0) else {
            continue;
        };
        let artists = v["artists"]
            .as_array()
            .filter(|a| !a.is_empty())
            .or_else(|| v["ar"].as_array());
        let names = artists
            .into_iter()
            .flatten()
            .filter_map(|a| text(a, &["name"]))
            .collect::<Vec<_>>()
            .join(" / ");
        let caption = if names.is_empty() {
            text(&object(&v["artist"]), &["name"])
                .or_else(|| text(&object(&v["creator"]), &["nickname"]))
                .or_else(|| text(&v, &["artistName"]))
        } else {
            Some(names)
        };
        let image = art(&v)
            .or_else(|| art(&object(&v["album"])))
            .or_else(|| art(&object(&v["al"])));
        return Some((
            format!("https://music.163.com/{kind}?id={id}"),
            Attachment {
                title: text(&v, &["name", "title"]).unwrap_or_default(),
                caption,
                image,
            },
        ));
    }
    None
}
fn message(row: &Value, owner: u64, contacts: bool) -> Message {
    let payload = ["lastMsg", "msg", "notice", "json"]
        .iter()
        .map(|k| object(&row[*k]))
        .find(|v| v.as_object().is_some_and(|o| !o.is_empty()))
        .unwrap_or(Cow::Borrowed(row));
    let mut sender = contact(&object(&row["fromUser"]))
        .or_else(|| contact(&object(&row["user"])))
        .or_else(|| contact(&object(&payload["user"])));
    if contacts && sender.as_ref().is_some_and(|c| c.id == owner) {
        sender = contact(&object(&row["toUser"])).or(sender);
    }
    let (music, shared) = resource(&payload)
        .map(|(link, res)| (Some(link), Some(res)))
        .unwrap_or_default();
    let body = text(
        &payload,
        &["msg", "content", "text", "message", "title", "description"],
    )
    .or_else(|| text(&object(&payload["comment"]), &["content"]))
    .or_else(|| text(row, &["content", "title", "msg"]).filter(|s| !s.starts_with('{')))
    .or_else(|| {
        shared
            .as_ref()
            .map(|a| a.title.clone())
            .filter(|s| !s.is_empty())
    })
    .unwrap_or_else(|| "收到一条消息".into());
    let link = music
        .or_else(|| text(&payload, &["url", "nativeUrl", "shareUrl"]))
        .or_else(|| body.contains("music.163.com").then(|| body.clone()));
    Message {
        sender,
        text: body,
        time: number(row, &["time", "lastMsgTime", "sendTime", "createTime"]).unwrap_or(0),
        unread: number(row, &["newMsgCount", "unreadCount"]).unwrap_or(0),
        link,
        message_id: text(row, &["id", "msgId"]),
        shared,
    }
}
pub fn page(root: &Value, owner: u64, section: &str) -> InboxPage {
    let field = match section {
        "private" | "history" => "msgs",
        "comments" => "comments",
        "mentions" => "forwards",
        "notices" => "notices",
        _ => "",
    };
    let messages: Vec<_> = root[field]
        .as_array()
        .into_iter()
        .flatten()
        .filter(|v| v.is_object())
        .map(|v| message(v, owner, section == "private"))
        .collect();
    let more = !messages.is_empty()
        && text(root, &["more", "hasMore"])
            .map_or(messages.len() >= 30, |v| v.eq_ignore_ascii_case("true"));
    let mut counts = std::collections::HashMap::new();
    if section == "counts" {
        let data = object(&root["data"]);
        let source = if data.as_object().is_some_and(|m| !m.is_empty()) {
            &*data
        } else {
            root
        };
        for (section, names) in [
            (
                "private",
                &["privatemsg", "privateMsg", "msg", "newMsgCount"][..],
            ),
            ("comments", &["comment", "comments"][..]),
            ("mentions", &["forward", "forwards", "at"][..]),
            ("notices", &["notice", "notices"][..]),
        ] {
            if let Some(n) = number::<i32>(source, names) {
                counts.insert(section.to_owned(), n.max(0));
            }
        }
    }
    InboxPage {
        messages,
        more,
        counts,
    }
}

#[test]
fn reads_encoded_messages_and_preserves_count_absence() {
    let p = page(
        &serde_json::json!({"msgs":[{"fromUser":{"userId":"8"},"toUser":{"userId":3},"lastMsg":r#"{"msg":"x","song":{"id":19,"ar":[{"name":"a"}]}}"#}],"more":true}),
        8,
        "private",
    );
    let msg = &p.messages[0];
    assert_eq!(msg.sender.as_ref().unwrap().id, 3);
    assert_eq!(msg.shared.as_ref().unwrap().caption.as_deref(), Some("a"));
    assert_eq!(msg.text, "x");
    assert!(p.more);
    let p = page(
        &serde_json::json!({"data":{"comments":-1,"at":"3"}}),
        8,
        "counts",
    );
    assert_eq!(p.counts["mentions"], 3);
    assert_eq!(p.counts["comments"], 0);
    assert!(!p.counts.contains_key("private"));
    assert!(profile(&serde_json::json!({"profile":{"userId":7}}), 8).is_err());
}

#[test]
fn shared_songs_keep_artwork_and_recipient_links() {
    let card = message(
        &serde_json::json!({
            "time":120, "msg":{"msg":"晚安","song":{"id":13,"name":"月光",
            "ar":[{"name":"甲"},{"name":"乙"}],"al":{"picUrl":"http://p2.music.126.net/b.jpg"}}}
        }),
        1,
        false,
    );
    assert_eq!(card.text, "晚安");
    let song = card.shared.unwrap();
    assert_eq!(song.title, "月光");
    assert_eq!(song.caption.as_deref(), Some("甲 / 乙"));
    assert_eq!(
        song.image.as_deref(),
        Some("https://p2.music.126.net/b.jpg")
    );
    assert_eq!(
        card.link.as_deref(),
        Some("https://music.163.com/song?id=13")
    );
    let contact = message(
        &serde_json::json!({
            "fromUser":{"userId":8},"toUser":{"userId":91,"nickname":"小叶"},
            "lastMsg":{"msg":"试试","song":{"id":23,"name":"雨"}},"newMsgCount":1
        }),
        8,
        true,
    );
    assert_eq!(contact.sender.unwrap().id, 91);
    assert_eq!(contact.unread, 1);
    assert_eq!(
        contact.link.as_deref(),
        Some("https://music.163.com/song?id=23")
    );
}
