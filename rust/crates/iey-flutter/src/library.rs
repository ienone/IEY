use super::{account::current, BridgeError, CORE};
use iey_core::{CatalogKind, IeyError};
use serde::Deserialize;
use serde_json::{json, Value};

mod catalog;
mod edit;
mod personal;
mod social;

// Retain the flat "section" wire format while keeping each domain exhaustive.
#[derive(Deserialize)]
#[serde(untagged)]
pub enum Library {
    Catalog(catalog::Request),
    Personal(personal::Request),
    Social(social::Request),
    Edit(edit::Request),
}

pub(crate) fn lyrics(doc: iey_core::LyricDocument) -> Value {
    json!(doc.lines)
}

fn failure(e: IeyError) -> BridgeError {
    let message = match e {
        IeyError::LoginRequired => "请先登录",
        IeyError::InvalidCredentials | IeyError::Upstream(301) => "请重新登录",
        IeyError::StaleSession => "账号或收藏状态已更新，请刷新",
        IeyError::Upstream(403) => "暂无访问权限",
        IeyError::Transport(_) => "请检查网络后重试",
        _ => "暂时无法完成操作，请稍后重试",
    };
    BridgeError::core(&e, message)
}

pub async fn execute(request: Library) -> Result<Value, BridgeError> {
    match request {
        Library::Catalog(action) => catalog::execute(action).await,
        Library::Personal(action) => personal::execute(action).await,
        Library::Social(action) => social::execute(action).await,
        Library::Edit(action) => edit::execute(action).await,
    }
}

#[test]
fn sections_keep_their_domain_and_fields() {
    for payload in [
        json!({"section":"charts"}),
        json!({"section":"songs"}),
        json!({"section":"search","query":"test","kind":"song","offset":0,"limit":50}),
        json!({"section":"playlist","id":9,"offset":0}),
        json!({"section":"likes"}),
        json!({"section":"counts"}),
        json!({"section":"delete","id":1,"owner":2}),
    ] {
        assert!(
            serde_json::from_value::<Library>(payload.clone()).is_ok(),
            "{payload}"
        );
    }
}

#[test]
fn upstream_pages_keep_their_client_field_names() {
    let page: iey_core::PlaylistPage = serde_json::from_value(json!({
        "playlists": [{"id": 1, "name": "收藏", "specialType": 5, "trackCount": 3,
            "creator": {"userId": 7, "nickname": "听众"}, "subscribed": false}],
        "more": true, "lasttime": 42,
    }))
    .unwrap();
    assert_eq!(
        json!(page),
        json!({
            "items": [{"id": 1, "title": "收藏", "favorites": true, "size": 3,
                "owner": 7, "by": "听众", "saved": false, "cover": null}],
            "more": true, "before": 42,
        })
    );

    let comments: iey_core::SongComments = serde_json::from_value(json!({
        "comments": [{"commentId": 9, "user": {"nickname": "听众", "userId": 7},
            "content": "好听", "likedCount": 5, "time": 42}],
        "totalCount": 1, "hasMore": false,
    }))
    .unwrap();
    let response = json!(comments);
    assert_eq!(response["items"][0]["author"], 7);
    assert_eq!(response["items"][0]["name"], "听众");
    assert_eq!(response["total"], 1);
    assert_eq!(response["more"], false);
}
