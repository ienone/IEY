use super::{account::current, tracks, BridgeError, CORE};
use iey_core::{CatalogEntry, CatalogKind, IeyError, PlaylistSummary};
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
    Value::Array(doc.lines
                .into_iter()
                .map(|l| {
                    json!({
                        "ms": l.start_ms,
                        "text": l.text,
                        "translation": l.translation,
                        "romanization": l.romanization,
                        "words": l.words.iter().map(|w|json!([w.start_ms,w.duration_ms,w.text])).collect::<Vec<_>>()
                    })
                })
                .collect(),
        )
}
fn list(p: PlaylistSummary) -> Value {
    json!({
        "id": p.id,
        "title": p.name,
        "cover": p.cover_url,
        "size": p.track_count,
        "owner": p.creator_id,
        "by": p.creator_name,
        "favorites": p.special_type==5,
        "saved": p.subscribed
    })
}
fn lists(rows: Vec<PlaylistSummary>) -> Value {
    Value::Array(rows.into_iter().map(list).collect())
}
fn entries(rows: Vec<CatalogEntry>) -> Value {
    Value::Array(
        rows.into_iter()
            .map(|e| {
                json!({
                    "id": e.id,
                    "title": e.name,
                    "cover": e.cover_url,
                    "by": e.artists.join(" / "),
                    "artists": e.artists, "published": e.published_ms,
                    "size": e.track_count
                })
            })
            .collect(),
    )
}
fn owner(id: u64) -> Result<(), &'static str> {
    if current()? == id {
        Ok(())
    } else {
        Err("账号已切换")
    }
}
fn failure(e: IeyError) -> BridgeError {
    let message = match e {
        IeyError::LoginRequired | IeyError::InvalidCredentials | IeyError::Upstream(301) => {
            "请重新登录"
        }
        IeyError::StaleSession => "账号或收藏状态已更新，请刷新",
        IeyError::Upstream(403) => "暂无访问权限",
        IeyError::Transport(_) => "请检查网络后重试",
        _ => "暂时无法完成操作，请稍后重试",
    };
    BridgeError::core(&e, message)
}
fn saved_page(page: iey_core::SavedCatalogPage) -> Value {
    json!({"items": entries(page.items), "total": page.total, "more": page.more})
}

fn facts(d: iey_core::ListenerDetails) -> Value {
    json!({
        "signature": d.signature,
        "background": d.background_url,
        "level": d.level,
        "songs": d.listen_songs,
        "follows": d.follows,
        "fans": d.followeds
    })
}

fn edition(selection: iey_core::DailySelection) -> Value {
    json!({ "tracks": tracks(selection.tracks), "reasons": selection.reasons })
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
fn legacy_sections_keep_their_domain_and_fields() {
    for payload in [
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
