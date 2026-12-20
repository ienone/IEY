use super::*;

#[derive(Deserialize)]
#[serde(tag = "section", rename_all = "snake_case")]
pub enum Request {
    Listener {
        id: u64,
    },
    ListenerLists {
        id: u64,
    },
    Counts,
    Message {
        owner: u64,
        peer: u64,
        content: String,
    },
    Comments {
        id: u64,
        latest: bool,
        page: u32,
        cursor: String,
        parent: Option<u64>,
    },
    Inbox {
        kind: String,
        peer: u64,
        cursor: i64,
    },
    Comment {
        owner: u64,
        id: u64,
        comment: Option<u64>,
        action: String,
        content: String,
    },
}

pub(super) async fn execute(request: Request) -> Result<Value, BridgeError> {
    use Request::*;
    let api = &*CORE;
    let result = match request {
        Message {
            owner,
            peer,
            content,
        } => {
            api.inbox(owner, "send".into(), peer, 0, content)
                .await
                .map_err(failure)?;
            Value::Null
        }
        Counts => json!(
            api.inbox(current()?, "counts".into(), 0, -1, String::new())
                .await
                .map_err(failure)?
                .counts
        ),
        Listener { id } => {
            let user = api.public_profile(id).await.map_err(failure)?;
            let mut data = facts(user.details);
            data["name"] = json!(user.contact.name);
            data["avatar"] = json!(user.contact.avatar);
            data
        }
        ListenerLists { id } => lists(api.user_playlists(id).await.map_err(failure)?),
        Comments {
            id,
            latest,
            page,
            cursor,
            parent,
        } => {
            let p = match parent {
                Some(parent) => {
                    api.comment_replies(id, parent, cursor.parse::<i64>().ok().filter(|n| *n > 0))
                        .await
                }
                None => api.song_comments(id, latest, page, &cursor).await,
            }
            .map_err(failure)?;
            let items: Vec<_> = p
                .comments
                .into_iter()
                .map(|c| {
                    json!({
                        "id": c.id,
                        "name": c.author,
                        "avatar": c.avatar_url,
                        "text": c.content,
                        "liked": c.liked,
                        "likes": c.likes,
                    "time": c.time_ms,
                    "replies": c.reply_count,
                        "quote": c.quote,
                        "author": c.author_id
                    })
                })
                .collect();
            json!({
                "total": p.total_count,
                "more": p.has_more,
                "cursor": p.cursor,
                "items": items
            })
        }
        Inbox { kind, peer, cursor } => {
            if !matches!(
                kind.as_str(),
                "notices" | "comments" | "mentions" | "private" | "history"
            ) {
                return Err("无效的消息类型".into());
            }
            let page = api
                .inbox(current()?, kind, peer, cursor, String::new())
                .await
                .map_err(failure)?;
            let items: Vec<_> = page
                .messages
                .into_iter()
                .map(|m| {
                    json!({
                        "text": m.text,
                        "time": m.time,
                        "name": m.sender.as_ref().map(|s|&s.name),
                        "avatar": m.sender.as_ref().map(|s|&s.avatar),
                        "id": m.sender.map(|s|s.id),
                        "unread": m.unread,
                        "messageId": m.message_id,
                    "link": m.link,
                    "attachment": m.shared.map(|a|json!({"title":a.title,"caption":a.caption,"image":a.image}))
                    })
                })
                .collect();
            json!({
                "items": items,
                "more": page.more
            })
        }
        Comment {
            owner,
            id,
            comment,
            action,
            content,
        } => {
            api.change_song_comment(owner, id, comment, action, content)
                .await
                .map_err(failure)?;
            Value::Null
        }
    };
    Ok(result)
}
