//! Reduce a user command against the most recent decoder request. A new selection
//! invalidates pending work even when the two songs have the same catalog ID.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Command {
    Play,
    Pause,
    Toggle,
    Seek,
    FollowRoom,
}
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Intent {
    pub song: u64,
    pub playing: bool,
    pub seek_ms: Option<i64>,
    pub seek_version: i64,
}
pub struct RequestPlan {
    pub intent: Intent,
    pub new_selection: bool,
    pub advance_clock: bool,
}
pub fn dispatch(
    old: Option<Intent>,
    command: Command,
    song: u64,
    seek_ms: Option<i64>,
    room_playing: bool,
) -> RequestPlan {
    let prior = old.filter(|r| r.song == song);
    let mut intent = prior.unwrap_or(Intent {
        song,
        playing: false,
        seek_ms: None,
        seek_version: 0,
    });
    match command {
        Command::Play => {
            intent = Intent {
                song,
                playing: true,
                seek_ms,
                seek_version: 0,
            }
        }
        Command::Pause => intent.playing = false,
        Command::Toggle => intent.playing = !intent.playing,
        Command::Seek | Command::FollowRoom => {
            intent.seek_ms = seek_ms;
            intent.seek_version = prior.map_or(i64::from(command == Command::Seek), |r| {
                r.seek_version.wrapping_add(1)
            });
            if command == Command::FollowRoom {
                intent.playing = room_playing;
            }
        }
    }
    RequestPlan {
        intent,
        new_selection: prior.is_none() || command == Command::Play,
        advance_clock: command == Command::FollowRoom && intent.playing,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn pausing_during_load_preserves_target_but_reselect_resets_it() {
        let start = dispatch(None, Command::Play, 14, Some(1300), false);
        let paused = dispatch(Some(start.intent), Command::Pause, 14, None, false);
        assert!(!paused.new_selection && !paused.intent.playing);
        assert_eq!(paused.intent.seek_ms, Some(1300));
        let seek = dispatch(Some(paused.intent), Command::Seek, 14, Some(500), false);
        assert_eq!(seek.intent.seek_version, 1);
        assert!(!seek.intent.playing);
        let replay = dispatch(Some(seek.intent), Command::Play, 14, None, false);
        assert!(replay.new_selection && replay.intent.playing);
        assert_eq!(replay.intent.seek_ms, None);
    }
    #[test]
    fn room_clock_only_advances_on_live_room_commands() {
        let start = dispatch(None, Command::FollowRoom, 4, Some(3000), true);
        assert!(start.advance_clock);
        let local = dispatch(Some(start.intent), Command::Toggle, 4, None, false);
        assert!(!local.advance_clock);
        let remote = dispatch(Some(local.intent), Command::FollowRoom, 4, Some(0), false);
        assert!(!remote.intent.playing);
        assert_eq!(remote.intent.seek_version, 1);
        assert!(!remote.new_selection);
    }
}
