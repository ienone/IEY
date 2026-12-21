use super::Multi;
use crate::{invalid, IeyCore, IeyError, Result};
use ncm_api_rs::{ApiResponse, CryptoType, NcmError, RequestOption};
use serde_json::Value;

fn response_code(value: &Value) -> Option<i64> {
    value.as_i64().or_else(|| value.as_str()?.parse().ok())
}

fn room_reply(result: ncm_api_rs::error::Result<ApiResponse>) -> Result<Value> {
    // The SDK maps out-of-range business codes to HTTP 400. The original
    // rejection and user-facing hint are still in the room response body.
    let response = match result {
        Err(NcmError::Response { response, .. }) => *response,
        other => other.map_err(crate::sdk_error)?,
    };
    let body = response.body;
    let code = response_code(&body["code"]);
    let data = &body["data"];
    let failed = response_code(&data["failedCode"]).filter(|&v| v != 0);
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
    pub(super) async fn room_request(
        &self,
        owner: u64,
        action: &Multi,
        mut data: Value,
    ) -> Result<Value> {
        use Multi::*;
        let (epoch, query) = self.owned_snapshot(owner)?;
        let path = match action {
            Create { .. } => "multi/room/create",
            Join { .. } => "multi/match/ack",
            Match { .. } => "multi/match",
            Cancel => "multi/match/cancel",
            Exit { .. } => "multi/match/exit",
            Status => "multi/match/status/get",
            Beat { .. } => "multi/match/heartbeat",
            Members { .. } => "multi/match/room/user/list",
            Vote { .. } => "multi/match/song/operate",
            Queue { played: true, .. } => "multi/match/played/song/list",
            Queue { played: false, .. } => "multi/match/wait/song/list",
            Detail { .. } => "multi/played/song/info",
            History { .. } => "multi/match/msg/history",
            PairMembers { .. } => "status/get",
            Send { .. } => "/api/middle/im/chatroom/send",
            PairAccess => "/api/middle/im/token/get",
            Track { .. } => return Err(invalid("track details use the catalog")),
        };
        if matches!(
            action,
            Create { .. } | Join { .. } | Match { .. } | Vote { .. }
        ) {
            let token = self.response(epoch, self.client.register_checktoken_v3(&query).await)?;
            data["checkToken"] = token["token"].clone();
        }
        let endpoint = if path.starts_with('/') {
            path.to_owned()
        } else {
            format!("/api/listen/together/{path}")
        };
        let options = RequestOption {
            crypto: CryptoType::Eapi,
            cookie: query.cookie,
            timeout: Some(9000),
            ..Default::default()
        };
        let result = self.client.request(&endpoint, data, options).await;
        if matches!(action, PairAccess) {
            return Ok(self.response(epoch, result)?["data"].take());
        }
        let mut body = {
            let _state = self.current(epoch)?;
            room_reply(result)?
        };
        let data = &body["data"];
        if matches!(
            action,
            Create { .. } | Join { .. } | Match { .. } | Exit { .. }
        ) && data["success"] != true
        {
            return Err(invalid("room action not confirmed"));
        }
        if let Vote { operation, .. } = action {
            if !operation_confirmed(data, *operation) {
                return Err(invalid("room song operation not confirmed"));
            }
        }
        Ok(body["data"].take())
    }
}

fn operation_confirmed(data: &Value, operation: u8) -> bool {
    response_code(&data["failedCode"]) == Some(0)
        || (!matches!(operation, 1 | 4) && data["result"] == true)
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
    fn explicit_room_confirmation_accepts_numeric_and_string_zero() {
        for zero in [json!(0), json!("0")] {
            let body = reply(200, json!({"code": "200", "data": {"failedCode":zero}})).unwrap();
            assert!(operation_confirmed(&body["data"], 4));
        }
        assert!(!operation_confirmed(&json!({"result":true}), 4));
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
