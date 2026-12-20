use super::{tracks, BridgeError, CORE};
pub use iey_core::multi::Multi;
use iey_core::{multi::Reply, IeyError};
use serde_json::Value;

pub async fn execute(owner: u64, action: Multi) -> Result<Value, BridgeError> {
    let joining = matches!(action, Multi::Join { .. });
    let result = CORE.multi_room(owner, action).await.map_err(|error| {
        let message = match &error {
            IeyError::RoomRejected { hint, .. } if joining && hint == "暂时无法使用一起听功能" => {
                "网易云暂未允许加入该房间，请稍后重试"
            }
            IeyError::RoomRejected { hint, .. } => hint,
            IeyError::StaleSession => "账号已切换",
            IeyError::LoginRequired => "请先登录",
            _ => "房间请求未成功，请检查网络和房间状态",
        };
        BridgeError::core(&error, message)
    })?;
    Ok(match result {
        Reply::Data(data) => data,
        Reply::Track(song) => tracks(vec![song]),
    })
}
