pub use iey_audio::{PlaybackSnapshot, PlaybackState};
pub use iey_core::{
    AlbumDetail, ArtistDetail, ArtistRef, Availability, CatalogEntry, CatalogKind, DailySelection,
    DialingRegion, ListenerDetails, LyricDocument, LyricLine, NewRelease, PlayRecordEntry,
    PlaylistAddition, PlaylistCategory, PlaylistPage, PlaylistSummary, Quality, RecentPlay,
    RoomSnapshot, SavedCatalogPage, StreamFormat, StreamResolution, TogetherMember, TogetherPlay,
    TogetherRoom, TrackSummary, TrialRange, UserProfile, WordTiming,
};

#[uniffi::remote(Record)]
struct DialingRegion {
    zh: String,
    en: String,
    code: String,
    locale: String,
}
#[uniffi::remote(Record)]
struct ArtistRef {
    id: u64,
    name: String,
}
#[uniffi::remote(Record)]
struct TrackSummary {
    id: u64,
    name: String,
    artists: Vec<String>,
    album: String,
    cover_url: Option<String>,
    duration_ms: u64,
    artist_refs: Vec<ArtistRef>,
    album_id: Option<u64>,
}
#[uniffi::remote(Record)]
struct NewRelease {
    song: TrackSummary,
    album_published_ms: Option<i64>,
}
#[uniffi::remote(Record)]
struct DailySelection {
    tracks: Vec<TrackSummary>,
    reasons: std::collections::HashMap<u64, String>,
}
#[uniffi::remote(Record)]
struct RecentPlay {
    track: TrackSummary,
    played_at_ms: Option<i64>,
}
#[uniffi::remote(Record)]
struct PlayRecordEntry {
    track: TrackSummary,
    play_count: u32,
    score: u32,
}
#[uniffi::remote(Record)]
struct CatalogEntry {
    published_ms: Option<i64>,
    track_count: Option<u32>,
    id: u64,
    name: String,
    cover_url: Option<String>,
    artists: Vec<String>,
}
#[uniffi::remote(Enum)]
enum CatalogKind {
    Album,
    Artist,
}
#[uniffi::remote(Record)]
struct SavedCatalogPage {
    items: Vec<CatalogEntry>,
    total: Option<u32>,
    more: bool,
}
#[uniffi::remote(Record)]
struct AlbumDetail {
    id: u64,
    name: String,
    artists: Vec<String>,
    artist_refs: Vec<ArtistRef>,
    published_ms: Option<i64>,
    cover_url: Option<String>,
    tracks: Vec<TrackSummary>,
}
#[uniffi::remote(Record)]
struct ArtistDetail {
    biography: Option<String>,
    id: u64,
    name: String,
    cover_url: Option<String>,
    portrait_url: Option<String>,
    tracks: Vec<TrackSummary>,
}
#[uniffi::remote(Record)]
struct PlaylistAddition {
    already_present: bool,
    track_count: u64,
}
#[uniffi::remote(Record)]
struct PlaylistCategory {
    group: String,
    name: String,
    hot: bool,
    featured: bool,
}
#[uniffi::remote(Record)]
struct PlaylistPage {
    items: Vec<PlaylistSummary>,
    more: bool,
    before: Option<u64>,
}
#[uniffi::remote(Record)]
struct PlaylistSummary {
    special_type: u32,
    id: u64,
    name: String,
    track_count: u64,
    cover_url: Option<String>,
    creator_id: Option<u64>,
    creator_name: Option<String>,
    subscribed: Option<bool>,
}
#[derive(uniffi::Record)]
pub struct PlaylistDetail {
    pub summary: PlaylistSummary,
    pub cover_url: Option<String>,
    pub total_tracks: u64,
    pub offset: u64,
    pub tracks: Vec<TrackSummary>,
    pub creator_name: Option<String>,
    pub description: Option<String>,
    pub track_ids: Option<Vec<u64>>,
}
impl From<iey_core::PlaylistDetail> for PlaylistDetail {
    fn from(value: iey_core::PlaylistDetail) -> Self {
        Self {
            summary: value.summary,
            cover_url: value.cover_url,
            total_tracks: value.total_tracks as u64,
            offset: value.offset as u64,
            tracks: value.tracks,
            creator_name: value.creator_name,
            description: value.description,
            track_ids: value.track_ids,
        }
    }
}

#[uniffi::remote(Record)]
struct ListenerDetails {
    background_url: Option<String>,
    signature: Option<String>,
    follows: Option<u32>,
    followeds: Option<u32>,
    level: Option<u32>,
    listen_songs: Option<u32>,
}

#[uniffi::remote(Record)]
struct UserProfile {
    user_id: u64,
    nickname: String,
    avatar_url: Option<String>,
}
#[derive(uniffi::Object)]
pub struct QrChallenge {
    pub(super) inner: iey_core::QrChallenge,
}
#[uniffi::export]
impl QrChallenge {
    pub fn url(&self) -> String {
        self.inner.url.clone()
    }
}
#[derive(uniffi::Enum)]
pub enum QrLoginState {
    WaitingScan,
    WaitingConfirm,
    Authorized { profile: UserProfile },
    Expired,
}
impl From<iey_core::QrLoginState> for QrLoginState {
    fn from(value: iey_core::QrLoginState) -> Self {
        match value {
            iey_core::QrLoginState::WaitingScan => Self::WaitingScan,
            iey_core::QrLoginState::WaitingConfirm => Self::WaitingConfirm,
            iey_core::QrLoginState::Expired => Self::Expired,
            iey_core::QrLoginState::Authorized(profile) => Self::Authorized { profile },
        }
    }
}

#[uniffi::remote(Enum)]
enum Quality {
    Standard,
    Higher,
    Exhigh,
    Lossless,
    Hires,
    Jyeffect,
    Sky,
    Vivid,
    Jymaster,
}
#[uniffi::remote(Enum)]
enum Availability {
    Playable,
    TrialOnly,
    Unavailable,
    Expired,
}
#[uniffi::remote(Record)]
struct TrialRange {
    start_ms: u64,
    end_ms: u64,
}
#[uniffi::remote(Record)]
struct StreamFormat {
    codec: Option<String>,
    sample_rate_hz: Option<u32>,
    bitrate_bps: Option<u32>,
    size_bytes: Option<u64>,
}
#[uniffi::remote(Record)]
struct StreamResolution {
    song_id: u64,
    url: Option<String>,
    actual_quality: Option<Quality>,
    expires_at_epoch_ms: Option<u64>,
    trial_range: Option<TrialRange>,
    availability: Availability,
    format: StreamFormat,
}
#[uniffi::remote(Record)]
struct WordTiming {
    start_ms: u64,
    duration_ms: u64,
    text: String,
}
#[uniffi::remote(Record)]
struct LyricLine {
    start_ms: u64,
    duration_ms: Option<u64>,
    text: String,
    words: Vec<WordTiming>,
    translation: Option<String>,
    romanization: Option<String>,
}
#[uniffi::remote(Record)]
struct LyricDocument {
    lines: Vec<LyricLine>,
}
#[uniffi::remote(Enum)]
enum PlaybackState {
    Idle,
    Loading,
    Ready,
    Playing,
    Paused,
    Ended,
    Failed { message: String },
}
#[uniffi::remote(Record)]
struct PlaybackSnapshot {
    state: PlaybackState,
    position_ms: u64,
    duration_ms: Option<u64>,
}

pub use iey_core::{SongComment, SongComments};

#[uniffi::remote(Record)]
struct SongComment {
    author_id: Option<u64>,
    liked: bool,
    id: u64,
    author: String,
    content: String,
    likes: u64,
    time_ms: u64,
    quote: Option<String>,
    avatar_url: Option<String>,
    reply_count: u64,
}

#[uniffi::remote(Record)]
struct SongComments {
    comments: Vec<SongComment>,
    total_count: u64,
    has_more: bool,
    cursor: Option<String>,
}

#[uniffi::remote(Record)]
struct TogetherMember {
    user_id: u64,
    nickname: Option<String>,
}
#[uniffi::remote(Record)]
struct TogetherRoom {
    room_id: String,
    room_users: Vec<TogetherMember>,
}
#[uniffi::remote(Record)]
struct TogetherPlay {
    song: u64,
    user: u64,
    playing: bool,
    progress: u64,
    sequence: u64,
}

#[uniffi::remote(Record)]
struct RoomSnapshot {
    play: Option<TogetherPlay>,
    order: Vec<u64>,
}

pub use iey_core::{history::RecentOrder, SongFact, SongInfo};
#[uniffi::remote(Record)]
struct SongFact {
    title: String,
    values: Vec<String>,
}
#[uniffi::remote(Record)]
struct SongInfo {
    song_id: Option<u64>,
    published_ms: Option<i64>,
    aliases: Vec<String>,
    credits: Vec<SongFact>,
    playlists: Vec<PlaylistSummary>,
}
#[uniffi::remote(Record)]
struct RecentOrder {
    current: Vec<u32>,
    archived: Vec<u32>,
}

pub use iey_core::queue::{QueueRestore, ResumePoint};
#[uniffi::remote(Record)]
struct QueueRestore {
    slot: i32,
    originals: Option<Vec<i32>>,
}
#[uniffi::remote(Record)]
struct ResumePoint {
    position: i64,
    ended: bool,
}

pub use iey_core::playback::{
    Completion, PlaybackMode, QualityDecision, Report, TrackEnd, TransportAction,
};
#[uniffi::remote(Enum)]
enum PlaybackMode {
    ListLoop,
    InOrder,
    RepeatTrack,
    Shuffle,
}
#[uniffi::remote(Enum)]
enum TransportAction {
    StopTimer,
    FollowRoom,
    Replay,
    Stop,
    RefillRadio,
    Next,
}
#[uniffi::remote(Enum)]
enum QualityDecision {
    Switch,
    Unavailable,
    KeepFull,
    KeepQuality,
}
#[uniffi::remote(Record)]
struct TrackEnd {
    song: u64,
    owner: Option<u64>,
    seconds: u32,
    sync: bool,
    trial: bool,
    source: Option<String>,
    timer_song: Option<u64>,
    remaining_ns: Option<i64>,
    room: bool,
    radio: bool,
    mode: PlaybackMode,
    has_next: bool,
}
#[uniffi::remote(Record)]
struct Completion {
    action: TransportAction,
    report: Option<Report>,
}
#[uniffi::remote(Record)]
struct Report {
    owner: u64,
    song: u64,
    source: Option<u64>,
    seconds: u32,
}

pub use iey_core::inbox::{Attachment, Contact, InboxPage, Message, PublicProfile};
#[uniffi::remote(Record)]
struct Contact {
    id: u64,
    name: String,
    avatar: Option<String>,
}
#[uniffi::remote(Record)]
struct PublicProfile {
    contact: Contact,
    details: ListenerDetails,
}
#[uniffi::remote(Record)]
struct Attachment {
    title: String,
    caption: Option<String>,
    image: Option<String>,
}
#[uniffi::remote(Record)]
struct Message {
    sender: Option<Contact>,
    text: String,
    time: i64,
    unread: i32,
    link: Option<String>,
    message_id: Option<String>,
    shared: Option<Attachment>,
}
#[uniffi::remote(Record)]
struct InboxPage {
    messages: Vec<Message>,
    more: bool,
    counts: std::collections::HashMap<String, i32>,
}

pub use iey_core::library::{ImportSlot, LocalArtist, LocalEntry, LocalSong};
#[uniffi::remote(Record)]
struct ImportSlot {
    location: String,
    id: u64,
}
#[uniffi::remote(Record)]
struct LocalArtist {
    id: u64,
    name: String,
}
#[uniffi::remote(Record)]
struct LocalSong {
    id: u64,
    name: String,
    artists: Vec<String>,
    album: String,
    duration_ms: i64,
    cover_url: Option<String>,
    artist_refs: Vec<LocalArtist>,
    album_id: Option<u64>,
}
#[uniffi::remote(Record)]
struct LocalEntry {
    location: String,
    song: LocalSong,
}
pub use iey_core::room::{Alignment, Heartbeat, Invitation, PairEnvelope, PairLine, RoomSample};
#[uniffi::remote(Record)]
struct Invitation {
    room: String,
    inviter: u64,
    multi: bool,
}
#[uniffi::remote(Record)]
struct Heartbeat {
    delay_ms: i64,
    retries: u32,
    checking: bool,
}
#[uniffi::remote(Record)]
struct RoomSample {
    time: i64,
    elapsed: i64,
    duration: Option<i64>,
    position: i64,
    ended: bool,
    preview_with_others: bool,
    paused: bool,
    playing: bool,
    changed: bool,
    force: bool,
}
#[uniffi::remote(Record)]
struct Alignment {
    end_after_ms: Option<i64>,
    align: bool,
}
#[uniffi::remote(Record)]
struct PairEnvelope {
    room: String,
    chat: String,
    created_ms: Option<i64>,
    sender: u64,
    channel: Option<String>,
    id: Option<String>,
    text: String,
    time: i64,
    extension: Option<String>,
    history: bool,
}
#[uniffi::remote(Record)]
struct PairLine {
    id: Option<String>,
    text: String,
    time: i64,
}

pub use iey_core::{
    intent::{Command, Intent, RequestPlan},
    receipts::Receipts,
};
#[uniffi::remote(Record)]
struct Receipts {
    marks: std::collections::HashMap<String, i64>,
    counts: std::collections::HashMap<String, i32>,
}
#[uniffi::remote(Enum)]
enum Command {
    Play,
    Pause,
    Toggle,
    Seek,
    FollowRoom,
}
#[uniffi::remote(Record)]
struct Intent {
    song: u64,
    playing: bool,
    seek_ms: Option<i64>,
    seek_version: i64,
}
#[uniffi::remote(Record)]
struct RequestPlan {
    intent: Intent,
    new_selection: bool,
    advance_clock: bool,
}

pub use iey_core::Favorites;
#[uniffi::remote(Record)]
struct Favorites {
    ids: Vec<u64>,
    tracks: Vec<TrackSummary>,
}

pub use iey_core::PairConnection;
#[uniffi::remote(Record)]
struct PairConnection {
    room: TogetherRoom,
    created: bool,
    conflict: bool,
}
