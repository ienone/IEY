use crate::{invalid, IeyCore, IeyError, Result};
use ncm_api_rs::{ApiResponse, CryptoType, NcmError, RequestOption};
use serde_json::Value;

fn room_reply(result: ncm_api_rs::error::Result<ApiResponse>) -> Result<Value> {
    // The SDK maps out-of-range business codes to HTTP 400. The original
    // rejection and user-facing hint are still in the room response body.
    let response = match result {
        Err(NcmError::Response { response, .. }) => *response,
        other => other.map_err(crate::sdk_error)?,
    };
    let body = response.body;
    let code = body["code"]
        .as_i64()
        .or_else(|| body["code"].as_str()?.parse().ok());
    let data = &body["data"];
    let failed = data["failedCode"]
        .as_i64()
        .or_else(|| data["failedCode"].as_str()?.parse().ok())
        .filter(|&v| v != 0);
    if response.status != 200
        || code.is_some_and(|v| v != 200)
        || *data == false
        || data["success"] == false
        || data["result"] == false
        || failed.is_some()
    {
        let hint = [data, &body].into_iter().find_map(|obj| {
            ["failedMessage", "failedMsg", "hintText", "message", "msg"]
                .into_iter()
                .filter_map(|key| obj[key].as_str())
                .map(str::trim)
                .find(|s| !s.is_empty() && !s.eq_ignore_ascii_case("unknown error"))
        });
        let reason = failed
            .or(code.filter(|&v| v != 200))
            .unwrap_or(response.status);
        return Err(IeyError::RoomRejected {
            code: reason,
            hint: match hint {
                Some(text) => text.to_owned(),
                None if reason != 200 => format!("房间请求被拒绝（{reason}）"),
                None => "房间请求被拒绝".to_owned(),
            },
        });
    }
    code.ok_or_else(|| invalid("missing room response code"))?;
    Ok(body)
}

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

    pub async fn room_action(&self, owner: u64, action: String, payload: String) -> Result<String> {
        let data = serde_json::from_str(&payload).map_err(|_| invalid("bad room request"))?;
        Ok(self.room_request(owner, &action, data).await?.to_string())
    }

    pub(crate) async fn room_request(
        &self,
        owner: u64,
        action: &str,
        mut data: Value,
    ) -> Result<Value> {
        let (epoch, query) = self.owned_snapshot(owner)?;
        if !data.is_object() {
            return Err(invalid("expected room parameters"));
        }
        if action == "pairAccess" {
            let options = RequestOption {
                crypto: CryptoType::Eapi,
                cookie: query.cookie,
                timeout: Some(9000),
                ..Default::default()
            };
            let result = self
                .client
                .request(
                    "/api/middle/im/token/get",
                    serde_json::json!({"bizName": "music_listenTogether"}),
                    options,
                )
                .await;
            let body = self.response(epoch, result)?;
            let access = &body["data"];
            if access["accId"].as_str().is_none_or(str::is_empty)
                || access["token"].as_str().is_none_or(str::is_empty)
            {
                return Err(invalid("聊天室授权不可用"));
            }
            return Ok(serde_json::json!({
                "accId": access["accId"],
                "token": access["token"],
            }));
        }
        let path = match action {
            "create" => "multi/room/create",
            "join" => "multi/match/ack",
            "match" => "multi/match",
            "cancel" => "multi/match/cancel",
            "exit" => "multi/match/exit",
            "status" => "multi/match/status/get",
            "heartbeat" => "multi/match/heartbeat",
            "members" => "multi/match/room/user/list",
            "operate" => "multi/match/song/operate",
            "played" => "multi/match/played/song/list",
            "songInfo" => "multi/played/song/info",
            "waiting" => "multi/match/wait/song/list",
            "history" => "multi/match/msg/history",
            "pairStatus" => "status/get",
            "send" => "send",
            _ => return Err(invalid("unknown room action")),
        };
        if matches!(action, "create" | "join" | "match" | "operate") {
            let token = self.response(epoch, self.client.register_checktoken_v3(&query).await)?;
            data["checkToken"] = token["token"].clone();
        }
        let endpoint = if path == "send" {
            "/api/middle/im/chatroom/send".to_owned()
        } else {
            format!("/api/listen/together/{path}")
        };
        let options = RequestOption {
            crypto: CryptoType::Eapi,
            cookie: query.cookie,
            timeout: Some(9000),
            ..Default::default()
        };
        let data_op = data["operate"].as_u64();
        let result = self.client.request(&endpoint, data, options).await;
        let body = {
            let _state = self.current(epoch)?;
            room_reply(result)?
        };
        let data = &body["data"];
        if matches!(action, "create" | "join" | "match" | "exit") && data["success"] != true {
            return Err(invalid("房间操作未确认"));
        }
        if action == "operate"
            && data["failedCode"] != 0
            && (matches!(data_op, Some(1 | 4 | 5)) || data["result"] != true)
        {
            return Err(invalid("房间歌曲操作未确认"));
        }
        Ok(data.clone())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn reply(status: i64, body: Value) -> Result<Value> {
        let response = ApiResponse {
            status,
            body,
            cookie: vec![],
        };
        room_reply(if status == 200 {
            Ok(response)
        } else {
            Err(NcmError::Response {
                msg: "Unknown error".into(),
                response: Box::new(response),
            })
        })
    }

    #[test]
    fn preserves_room_rejections_when_sdk_normalizes_status() {
        let ended = reply(
            200,
            json!({"code":200,"data":{"failedCode":"488","hintText":"已关闭"}}),
        );
        assert!(matches!(
            ended,
            Err(IeyError::RoomRejected { code: 488, .. })
        ));
        let err = reply(400, json!({"code": 10001, "msg": "邀请已过期"})).unwrap_err();
        assert_eq!(err.to_string(), "邀请已过期");
        let err = reply(400, json!({"code": "10002"})).unwrap_err();
        assert_eq!(err.to_string(), "房间请求被拒绝（10002）");
        let err = reply(
            200,
            json!({"code": 200, "data": {
                "failedCode": 1, "failedMessage": " ", "hintText": "请稍后点歌"
            }}),
        )
        .unwrap_err();
        assert_eq!(err.to_string(), "请稍后点歌");
        assert!(reply(200, json!({"data": {"success": true}})).is_err());
        let ok = json!({"code": 200, "data": {"success": true}});
        assert_eq!(reply(200, ok.clone()).unwrap(), ok);
    }
}
