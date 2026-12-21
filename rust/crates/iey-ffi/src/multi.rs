use crate::{Contact, TrackSummary};
pub use iey_core::multi::*;
#[uniffi::remote(Record)]
struct RoomSong {
    id: u64,
    entry: String,
    title: Option<String>,
    artist: String,
    cover: Option<String>,
    by: Option<String>,
    mine: bool,
    author: Option<u64>,
    likes: Option<u64>,
    up: Option<u64>,
    liked: bool,
    voted: bool,
}
#[uniffi::remote(Record)]
struct RoomBeat {
    track: Option<RoomSong>,
    specified: bool,
    liked: bool,
    likes: Option<u64>,
    position: Option<u64>,
    duration: Option<u64>,
    force: bool,
    version: Option<String>,
    interval: u64,
}
#[uniffi::remote(Record)]
struct RoomStatus {
    room: Option<String>,
    link: Option<String>,
    status: Option<String>,
    wait: u64,
    chat: Option<String>,
    members: Vec<Contact>,
    count: Option<u64>,
    play: RoomBeat,
}
#[uniffi::remote(Record)]
struct RoomLine {
    time: u64,
    sender: Option<Contact>,
    text: String,
    key: Option<String>,
    song: Option<u64>,
    title: Option<String>,
    artist: String,
    cover: Option<String>,
}
#[uniffi::remote(Record)]
struct RoomHistory {
    items: Vec<RoomLine>,
    next: Option<String>,
}
#[uniffi::remote(Record)]
struct RoomVotes {
    entry: String,
    likes: Option<u64>,
    liked: bool,
}
#[uniffi::remote(Record)]
struct PairInfo {
    chat: Option<String>,
    created: Option<u64>,
    members: Vec<Contact>,
}
#[uniffi::remote(Enum)]
enum Multi {
    Detail {
        room: String,
        entry: String,
    },
    Status,
    Create {
        song: u64,
        public: bool,
    },
    Join {
        room: String,
        inviter: u64,
    },
    Match {
        song: u64,
    },
    Cancel,
    Exit {
        room: String,
    },
    Beat {
        room: String,
    },
    Members {
        room: String,
    },
    Queue {
        room: String,
        played: bool,
    },
    Vote {
        room: String,
        entry: String,
        song: u64,
        operation: u8,
    },
    History {
        room: String,
        cursor: Option<String>,
    },
    Send {
        room: String,
        chat: String,
        text: String,
    },
    Track {
        song: u64,
    },
    PairAccess,
    PairMembers {
        room: String,
    },
}

#[uniffi::remote(Enum)]
enum MultiReply {
    Status { data: RoomStatus },
    Beat { data: RoomBeat },
    Members { users: Vec<Contact> },
    Queue { songs: Vec<RoomSong> },
    Detail { data: RoomVotes },
    History { data: RoomHistory },
    Pair { info: Option<PairInfo> },
    Access { account: String, token: String },
    Track { song: TrackSummary },
    Done,
}
