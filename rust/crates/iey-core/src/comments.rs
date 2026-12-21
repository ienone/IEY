use super::*;

#[derive(Clone, Debug, Deserialize, PartialEq, Eq, serde::Serialize)]
#[serde(from = "CommentRow")]
pub struct SongComment {
    pub id: u64,
    #[serde(rename = "name")]
    pub author: String,
    #[serde(rename = "author")]
    pub author_id: Option<u64>,
    pub liked: bool,
    #[serde(rename = "text")]
    pub content: String,
    pub likes: u64,
    #[serde(rename = "time")]
    pub time_ms: u64,
    pub quote: Option<String>,
    #[serde(rename = "avatar")]
    pub avatar_url: Option<String>,
    #[serde(rename = "replies")]
    pub reply_count: u64,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CommentRow {
    comment_id: u64,
    user: Author,
    content: String,
    liked_count: u64,
    #[serde(default)]
    liked: bool,
    time: u64,
    reply_count: Option<u64>,
    show_floor_comment: Option<FloorSummary>,
    #[serde(default)]
    be_replied: Option<Vec<Reply>>,
}

#[derive(Deserialize)]
struct Author {
    #[serde(rename = "userId")]
    id: Option<u64>,
    nickname: String,
    #[serde(rename = "avatarUrl")]
    avatar_url: Option<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct FloorSummary {
    reply_count: Option<u64>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Reply {
    be_replied_comment_id: Option<u64>,
    user: Option<Author>,
    content: Option<String>,
}

impl From<CommentRow> for SongComment {
    fn from(row: CommentRow) -> Self {
        let quote = row
            .be_replied
            .unwrap_or_default()
            .into_iter()
            .find_map(|reply| {
                let content = reply.content.filter(|s| !s.is_empty())?;
                Some(match reply.user {
                    Some(author) => format!("{}：{content}", author.nickname),
                    None => content,
                })
            });
        Self {
            id: row.comment_id,
            author: row.user.nickname,
            author_id: row.user.id,
            liked: row.liked,
            content: row.content,
            likes: row.liked_count,
            time_ms: row.time,
            quote,
            avatar_url: row.user.avatar_url,
            reply_count: row
                .reply_count
                .or_else(|| row.show_floor_comment.and_then(|floor| floor.reply_count))
                .unwrap_or(0),
        }
    }
}

#[derive(Debug, Deserialize, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SongComments {
    #[serde(rename(serialize = "items"))]
    pub comments: Vec<SongComment>,
    #[serde(rename(serialize = "total"))]
    pub total_count: u64,
    #[serde(rename(serialize = "more"))]
    pub has_more: bool,
    pub cursor: Option<String>,
}

impl IeyCore {
    pub async fn change_song_comment(
        &self,
        owner: u64,
        song: u64,
        comment: Option<u64>,
        action: String,
        content: String,
    ) -> Result<()> {
        let (epoch, q) = self.owned_snapshot(owner)?;
        let q = q
            .param("type", "0")
            .param("id", &song.to_string())
            .param("cid", &comment.unwrap_or_default().to_string())
            .param("content", content.trim());
        let response = match action.as_str() {
            "post" if !content.trim().is_empty() && comment.is_none() => {
                self.client.comment_add(&q).await
            }
            "post" if !content.trim().is_empty() => self.client.comment_reply(&q).await,
            "delete" if comment.is_some() => self.client.comment_delete(&q).await,
            "like" | "unlike" if comment.is_some() => {
                self.client
                    .comment_like(&q.param("t", if action == "like" { "1" } else { "0" }))
                    .await
            }
            _ => return Err(invalid("invalid comment action")),
        };
        self.response(epoch, response)?;
        Ok(())
    }

    pub async fn song_hearts(&self, id: u64) -> Result<u64> {
        let (epoch, query) = self.snapshot()?;
        let query = query.param("id", &id.to_string());
        let body = self.response(epoch, self.client.song_red_count(&query).await)?;
        decode(body["data"]["count"].clone())
    }

    pub async fn song_comment_count(&self, id: u64) -> Result<u64> {
        let (epoch, query) = self.snapshot()?;
        let query = query
            .param("type", "0")
            .param("id", &id.to_string())
            .param("sortType", "3")
            .param("pageNo", "1")
            .param("pageSize", "1")
            .param("cursor", "0");
        let body = self.response(epoch, self.client.comment_new(&query).await)?;
        decode(body["data"]["totalCount"].clone())
    }

    pub async fn song_comments(
        &self,
        id: u64,
        latest: bool,
        page: u32,
        cursor: &str,
    ) -> Result<SongComments> {
        let (epoch, query) = self.snapshot()?;
        let query = query
            .param("type", "0")
            .param("id", &id.to_string())
            .param("sortType", if latest { "3" } else { "2" })
            .param("pageNo", &page.max(1).to_string())
            .param("pageSize", "20")
            .param("cursor", cursor);
        let mut body = self.response(epoch, self.client.comment_new(&query).await)?;
        decode(body["data"].take())
    }

    pub async fn comment_replies(
        &self,
        id: u64,
        parent: u64,
        after_ms: Option<i64>,
    ) -> Result<SongComments> {
        #[derive(Deserialize)]
        #[serde(rename_all = "camelCase")]
        struct Floor {
            comments: Vec<CommentRow>,
            total_count: u64,
            has_more: bool,
            time: Option<i64>,
        }
        let (epoch, query) = self.snapshot()?;
        let query = query
            .param("type", "0")
            .param("id", &id.to_string())
            .param("parentCommentId", &parent.to_string())
            .param("time", &after_ms.unwrap_or(-1).to_string())
            .param("limit", "20");
        let mut body = self.response(epoch, self.client.comment_floor(&query).await)?;
        let floor: Floor = decode(body["data"].take())?;
        let next = floor.time.filter(|t| *t > 0 && Some(*t) != after_ms);
        Ok(SongComments {
            comments: floor
                .comments
                .into_iter()
                .map(|mut row| {
                    // The thread already displays its root above the replies.
                    if let Some(quotes) = &mut row.be_replied {
                        quotes.retain(|quote| quote.be_replied_comment_id != Some(parent));
                    }
                    SongComment::from(row)
                })
                .collect(),
            total_count: floor.total_count,
            has_more: floor.has_more && next.is_some(),
            cursor: next.map(|t| t.to_string()),
        })
    }
}
