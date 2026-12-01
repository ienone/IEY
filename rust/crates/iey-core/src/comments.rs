use super::*;

#[derive(Clone, Debug, Deserialize, PartialEq, Eq)]
#[serde(from = "CommentRow")]
pub struct SongComment {
    pub id: u64,
    pub author: String,
    pub content: String,
    pub likes: u64,
    pub time_ms: u64,
    pub quote: Option<String>,
    pub avatar_url: Option<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CommentRow {
    comment_id: u64,
    user: Author,
    content: String,
    liked_count: u64,
    time: u64,
    #[serde(default)]
    be_replied: Option<Vec<Reply>>,
}

#[derive(Deserialize)]
struct Author {
    nickname: String,
    #[serde(rename = "avatarUrl")]
    avatar_url: Option<String>,
}

#[derive(Deserialize)]
struct Reply {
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
                    Some(author) => format!("{} · {content}", author.nickname),
                    None => content,
                })
            });
        Self {
            id: row.comment_id,
            author: row.user.nickname,
            content: row.content,
            likes: row.liked_count,
            time_ms: row.time,
            quote,
            avatar_url: row.user.avatar_url,
        }
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SongComments {
    pub comments: Vec<SongComment>,
    pub total_count: u64,
    pub has_more: bool,
    pub cursor: Option<String>,
}

impl IeyCore {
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
}
