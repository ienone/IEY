use crate::PlaylistSummary;
use serde_json::Value;
use std::borrow::Cow;

pub struct SongFact {
    pub title: String,
    pub values: Vec<String>,
}
pub struct SongInfo {
    pub song_id: Option<u64>,
    pub published_ms: Option<i64>,
    pub aliases: Vec<String>,
    pub credits: Vec<SongFact>,
    pub playlists: Vec<PlaylistSummary>,
}

fn object(value: &Value) -> Cow<'_, Value> {
    if let Some(s) = value.as_str() {
        if let Ok(v) = serde_json::from_str(s) {
            return Cow::Owned(v);
        }
    }
    Cow::Borrowed(value)
}
fn text(v: &Value) -> Option<String> {
    match v {
        Value::String(s) if !s.trim().is_empty() => Some(s.clone()),
        Value::Number(n) => Some(n.to_string()),
        _ => None,
    }
}
fn rows(v: &Value) -> impl Iterator<Item = &Value> {
    v.as_array()
        .into_iter()
        .flatten()
        .filter(|row| row.is_object())
}
pub fn parse(root: &Value) -> SongInfo {
    let song = &root["songs"][0];
    let mut credits: Vec<SongFact> = vec![];
    let data = object(&root["data"]);
    if let Some(wiki) = rows(&data["blocks"]).find(|v| v["bizCode"] == "songDetailNewSongWiki") {
        let rn = object(&wiki["rnData"]);
        for block in rows(&rn["blocks"]) {
            if !matches!(
                block["blockCode"].as_str(),
                Some("wikiSubBlockSongInfoVo" | "wikiSubBlockBaseInfoVo")
            ) {
                continue;
            }
            let info = object(&block["blockInfo"]);
            for item in rows(&info["wikiSubElementVos"]) {
                let Some(title) = item["title"].as_str() else {
                    continue;
                };
                if !matches!(
                    title,
                    "作词"
                        | "作曲"
                        | "编曲"
                        | "制作人"
                        | "录音"
                        | "录音师"
                        | "混音"
                        | "混音师"
                        | "母带工程师"
                        | "和声"
                        | "曲风"
                        | "语种"
                        | "BPM"
                        | "发行时间"
                ) {
                    continue;
                }
                let mut parts: Vec<_> = rows(&item["wikiSubMetaVos"])
                    .filter_map(|v| text(&v["text"]))
                    .collect();
                if parts.is_empty() {
                    parts.extend(text(&item["content"]))
                }
                if parts.is_empty()
                    || title == "BPM"
                        && !parts[0]
                            .parse::<f64>()
                            .is_ok_and(|v| v.is_finite() && v > 0.)
                {
                    continue;
                }
                let index = credits
                    .iter()
                    .position(|f| f.title == title)
                    .unwrap_or_else(|| {
                        credits.push(SongFact {
                            title: title.to_owned(),
                            values: vec![],
                        });
                        credits.len() - 1
                    });
                let values = &mut credits[index].values;
                for value in parts {
                    if !values.contains(&value) {
                        values.push(value)
                    }
                }
            }
        }
    }
    SongInfo {
        song_id: text(&song["id"]).and_then(|s| s.parse().ok()),
        published_ms: text(&song["publishTime"])
            .and_then(|s| s.parse().ok())
            .filter(|ms| *ms > 0),
        aliases: song["alia"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(text)
            .collect(),
        credits,
        playlists: rows(&root["playlists"])
            .filter_map(|v| {
                let id = text(&v["id"])?.parse().ok().filter(|id| *id != 0)?;
                Some(PlaylistSummary {
                    id,
                    name: text(&v["name"])?,
                    special_type: 0,
                    track_count: text(&v["trackCount"])
                        .and_then(|s| s.parse().ok())
                        .unwrap_or(0),
                    cover_url: ["coverImgUrl", "picUrl", "coverUrl", "imgUrl", "avatarUrl"]
                        .iter()
                        .find_map(|k| text(&v[*k]))
                        .map(|s| s.replacen("http://", "https://", 1)),
                    creator_id: None,
                    creator_name: None,
                    subscribed: None,
                })
            })
            .collect(),
    }
}

#[test]
fn encoded_credits_and_artwork() {
    let info = parse(
        &serde_json::json!({"songs":[{"id":"9","publishTime":45,"alia":["A"]}],
        "playlists":[{"id":12,"name":"深夜","coverImgUrl":"http://p1.music.126.net/a.jpg"}],
        "data":{"blocks":[{"bizCode":"songDetailNewSongWiki","rnData":{"blocks":[{
            "blockCode":"wikiSubBlockBaseInfoVo","blockInfo":r#"{"wikiSubElementVos":[{"title":"BPM","content":0},{"title":"作曲","content":"甲"},{"title":"作曲","content":"甲"}]}"#
        }]}}]}}),
    );
    assert_eq!(info.song_id, Some(9));
    assert_eq!(info.credits.len(), 1);
    assert_eq!(info.credits[0].values, ["甲"]);
    assert_eq!(
        info.playlists[0].cover_url.as_deref(),
        Some("https://p1.music.126.net/a.jpg")
    );
}
