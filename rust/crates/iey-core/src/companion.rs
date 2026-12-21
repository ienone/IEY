use crate::{invalid, IeyCore, Result};

impl IeyCore {
    pub async fn public_profile(&self, user: u64) -> Result<crate::inbox::PublicProfile> {
        let (epoch, query) = self.snapshot()?;
        let response = self
            .client
            .user_detail(&query.param("uid", &user.to_string()))
            .await;
        crate::inbox::profile(&self.response(epoch, response)?, user)
    }

    pub async fn song_context(&self, song: u64, section: String) -> Result<crate::SongInfo> {
        let (epoch, base) = self.snapshot()?;
        let id = song.to_string();
        let query = base.param("id", &id).param("ids", &id).param("limit", "6");
        let response = match section.as_str() {
            "metadata" => self.client.song_detail(&query).await,
            "credits" => self.client.song_wiki_info(&query).await,
            "playlists" => self.client.simi_playlist(&query).await,
            _ => return Err(invalid("unknown song context")),
        };
        Ok(crate::song_info::parse(&self.response(epoch, response)?))
    }

    pub async fn inbox(
        &self,
        owner: u64,
        section: String,
        peer: u64,
        cursor: i64,
        message: String,
    ) -> Result<crate::inbox::InboxPage> {
        let (epoch, base) = self.owned_snapshot(owner)?;
        let offset = cursor.max(0).to_string();
        let query = base
            .param("limit", "30")
            .param("offset", &offset)
            .param("lasttime", &cursor.to_string());
        let response = match section.as_str() {
            "counts" => self.client.pl_count(&query).await,
            "private" => self.client.msg_private(&query).await,
            "comments" => {
                self.client
                    .msg_comments(
                        &query
                            .param("uid", &owner.to_string())
                            .param("before", &cursor.to_string()),
                    )
                    .await
            }
            "mentions" => self.client.msg_forwards(&query).await,
            "notices" => self.client.msg_notices(&query).await,
            "history" if peer != 0 => {
                self.client
                    .msg_private_history(
                        &query
                            .param("uid", &peer.to_string())
                            .param("before", &offset),
                    )
                    .await
            }
            "send" if peer != 0 && !message.trim().is_empty() => {
                self.client
                    .send_text(
                        &query
                            .param("user_ids", &peer.to_string())
                            .param("msg", &message),
                    )
                    .await
            }
            _ => return Err(invalid("invalid inbox request")),
        };
        Ok(crate::inbox::page(
            &self.response(epoch, response)?,
            owner,
            &section,
        ))
    }
}
