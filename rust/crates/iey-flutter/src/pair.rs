use super::{account::current, tracks, JsonResult, CORE};
use iey_core::room::{accept_command, Invitation};
use serde::Deserialize;
use serde_json::{json, Value};

#[derive(Deserialize)]
#[serde(tag = "method", rename_all = "snake_case")]
pub enum Pair {
    Connect {
        link: Option<String>,
    },
    Leave {
        room: String,
    },
    Send {
        room: String,
        former: u64,
        song: u64,
        action: String,
        playing: bool,
        progress: u64,
        sequence: u64,
        ids: Option<Vec<u64>>,
    },
    Poll {
        room: String,
        song: u64,
        ids: Vec<u64>,
        last: u64,
        local: bool,
        beat: bool,
        playing: bool,
        progress: u64,
    },
}

pub async fn execute(owner: u64, action: Pair) -> JsonResult {
    if current()? != owner {
        return Err("账号已切换");
    }
    const ERR: &str = "房间同步失败，请检查网络或重新连接";
    match action {
        Pair::Connect { link } => {
            let (room, inviter) = match link {
                None => (None, None),
                Some(raw) => {
                    let invitation = Invitation::parse(&raw).ok_or("请粘贴有效的一起听邀请链接")?;
                    if invitation.multi {
                        return Err("请使用双人房间邀请链接");
                    }
                    (Some(invitation.room), Some(invitation.inviter))
                }
            };
            let result = CORE
                .connect_pair(owner, room, inviter)
                .await
                .map_err(|_| "连接房间失败")?;
            if result.conflict {
                return Err("请先退出当前的一起听房间");
            }
            let room = result.room.room_id;
            let link = Invitation {
                room: room.clone(),
                inviter: owner,
                multi: false,
            }
            .link();
            Ok(json!({"room":room,"link":link,"created":result.created}))
        }
        Pair::Leave { room } => {
            CORE.together_leave(owner, &room)
                .await
                .map_err(|_| "退出房间失败")?;
            Ok(Value::Null)
        }
        Pair::Send {
            room,
            former,
            song,
            action,
            playing,
            progress,
            sequence,
            ids,
        } => {
            if let Some(ids) = ids {
                CORE.together_queue(owner, &room, song, ids, sequence.saturating_sub(1))
                    .await
                    .map_err(|_| ERR)?;
            }
            CORE.together_report(
                owner, &room, former, song, &action, playing, progress, sequence,
            )
            .await
            .map_err(|_| ERR)?;
            Ok(Value::Null)
        }
        Pair::Poll {
            room,
            song,
            ids,
            last,
            local,
            beat,
            playing,
            progress,
        } => {
            if beat {
                CORE.together_beat(owner, &room, song, playing, progress)
                    .await
                    .map_err(|_| ERR)?;
            }
            let snapshot = CORE
                .together_poll(owner, &room, song, ids.clone())
                .await
                .map_err(|_| ERR)?;
            let changed = !snapshot.order.is_empty() && snapshot.order != ids;
            let play = snapshot
                .play
                .filter(|p| accept_command(p.sequence, last, p.user, owner, local));
            let mut needed = if changed {
                snapshot.order.clone()
            } else {
                vec![]
            };
            if let Some(p) = &play {
                if !ids.contains(&p.song) {
                    needed.push(p.song);
                }
            }
            needed.retain(|id| !ids.contains(id));
            needed.sort_unstable();
            needed.dedup();
            let mut added = Vec::new();
            for part in needed.chunks(100) {
                added.extend(
                    CORE.together_tracks(owner, part.to_vec())
                        .await
                        .map_err(|_| ERR)?,
                );
            }
            let command=play.map(|p|json!({"sequence":p.sequence,"song":p.song,"playing":p.playing,"progress":p.progress}));
            Ok(
                json!({"order":if changed {snapshot.order}else{vec![]},"tracks":tracks(added),"play":command}),
            )
        }
    }
}
