use super::{BridgeError, CORE};
pub use iey_core::multi::Multi;
use iey_core::{multi::MultiReply, IeyError};
use serde_json::Value;

pub async fn execute(owner: u64, action: Multi) -> Result<Value, BridgeError> {
    let result = CORE.multi_room(owner, action).await.map_err(|error| {
        let message = match &error {
            IeyError::StaleSession => "账号已切换",
            IeyError::LoginRequired => "请先登录",
            _ => error
                .room_hint()
                .unwrap_or("房间请求未成功，请检查网络和房间状态"),
        };
        BridgeError::core(&error, message)
    })?;
    Ok(match result {
        MultiReply::Status { data } => serde_json::json!(data),
        MultiReply::Beat { data } => serde_json::json!(data),
        MultiReply::Queue { songs } => serde_json::json!(songs),
        MultiReply::Members { users } => serde_json::json!(users),
        MultiReply::Detail { data } => serde_json::json!(data),
        MultiReply::History { data } => serde_json::json!(data),
        MultiReply::Pair { info } => serde_json::json!(info.map(|v| v.members)),
        MultiReply::Track { song } => serde_json::json!([song]),
        MultiReply::Done => Value::Null,
        MultiReply::Access { .. } => return Err("不支持此操作".into()),
    })
}
