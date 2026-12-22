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
