//! Shared account, catalog, playback and lyric operations for IEY clients.
mod catalog;
mod comments;
mod companion;
pub use comments::{SongComment, SongComments};
mod links;
pub use links::{shared_music, MusicLinkKind, SharedMusic};
mod lyrics;
mod session;
mod stream;
mod together;
pub use together::{RoomSnapshot, TogetherMember, TogetherPlay, TogetherRoom};

pub use catalog::{
    AlbumDetail, ArtistDetail, ArtistRef, CatalogEntry, CatalogKind, DailySelection, NewRelease,
    PlayRecordEntry, PlaylistAddition, PlaylistCategory, PlaylistDetail, PlaylistPage,
    PlaylistSummary, RecentPlay, SavedCatalogPage, TrackSummary,
};
pub use lyrics::{LyricDocument, LyricLine, WordTiming};
pub use session::{
    Credentials, DialingRegion, ListenerDetails, QrChallenge, QrLoginState, UserProfile,
};
pub use stream::{Availability, Quality, StreamFormat, StreamResolution, TrialRange};

use ncm_api_rs::{ApiClient, ApiResponse, NcmError, Query};
use serde::{de::DeserializeOwned, Deserialize};
use serde_json::Value;
use std::sync::{Mutex, MutexGuard};
use thiserror::Error;

#[derive(Debug, Error)]
pub enum IeyError {
    #[error("transport failure: {0}")]
    Transport(String),
    #[error("upstream rejected request ({0})")]
    Upstream(i64),
    #[error("SDK failure: {0}")]
    Sdk(String),
    #[error("invalid upstream response: {0}")]
    InvalidResponse(String),
    #[error("{hint}")]
    RoomRejected { code: i64, hint: String },
    #[error("joined room does not match invitation")]
    RoomMismatch,
    #[error("unknown room operation")]
    RoomOperation,
    #[error("invalid room message length")]
    RoomMessageLength,
    #[error("invalid stored credentials")]
    InvalidCredentials,
    #[error("login required")]
    LoginRequired,
    #[error("session changed during request")]
    StaleSession,
    #[error("no active QR challenge")]
    NoChallenge,
    #[error("session state unavailable")]
    StateUnavailable,
    #[error("session epoch exhausted")]
    EpochExhausted,
    #[error("clock outside supported range")]
    Clock,
}
impl IeyError {
    pub fn room_hint(&self) -> Option<&str> {
        match self {
            Self::RoomRejected { hint, .. } => Some(hint),
            Self::RoomMismatch => Some("未能确认加入的房间"),
            Self::RoomOperation => Some("未知的歌曲操作"),
            Self::RoomMessageLength => Some("请输入 1 至 100 个字符"),
            _ => None,
        }
    }
}

type Result<T> = std::result::Result<T, IeyError>;
fn invalid(s: impl Into<String>) -> IeyError {
    IeyError::InvalidResponse(s.into())
}
fn decode<T: DeserializeOwned>(body: Value) -> Result<T> {
    serde_json::from_value(body).map_err(|e| invalid(e.to_string()))
}
fn sdk_error(e: NcmError) -> IeyError {
    match e {
        NcmError::Http(_) | NcmError::Timeout(_) => IeyError::Transport(e.to_string()),
        _ => match e.status_code() {
            Some(code) => IeyError::Upstream(code),
            None => IeyError::Sdk(e.to_string()),
        },
    }
}
fn code(body: &Value) -> Result<i64> {
    body["code"]
        .as_i64()
        .ok_or_else(|| invalid("missing integer code"))
}
fn success(response: ApiResponse) -> Result<Value> {
    match code(&response.body)? {
        200 => Ok(response.body),
        other => Err(IeyError::Upstream(other)),
    }
}

#[derive(Deserialize)]
struct Named {
    id: Option<u64>,
    name: String,
}

#[derive(Default)]
struct Session {
    collections: collections::Collections,
    epoch: u64,
    account: Option<(Credentials, UserProfile)>,
    qr: Option<(String, QrLoginState)>,
    creation: Option<catalog::Creation>,
    prepared: Option<(Quality, StreamResolution)>,
}

impl Session {
    fn snapshot(&self) -> (u64, Query) {
        let mut query = Query::new();
        if let Some((credentials, _)) = &self.account {
            query = query.cookie(&credentials.cookie);
        }
        (self.epoch, query)
    }
}

/// Share this facade (e.g. via Arc) across consumers of the same session.
pub struct IeyCore {
    client: ApiClient,
    state: Mutex<Session>,
}
impl Default for IeyCore {
    fn default() -> Self {
        Self::new()
    }
}
impl IeyCore {
    pub fn new() -> Self {
        Self {
            client: ApiClient::new(None),
            state: Mutex::default(),
        }
    }
    fn state(&self) -> Result<MutexGuard<'_, Session>> {
        self.state.lock().map_err(|_| IeyError::StateUnavailable)
    }
    fn current(&self, epoch: u64) -> Result<MutexGuard<'_, Session>> {
        let state = self.state()?;
        if state.epoch != epoch {
            return Err(IeyError::StaleSession);
        }
        Ok(state)
    }
    fn snapshot(&self) -> Result<(u64, Query)> {
        Ok(self.state()?.snapshot())
    }
    fn authenticated_snapshot(&self) -> Result<(u64, Query)> {
        let (epoch, query) = self.snapshot()?;
        if query.cookie.is_none() {
            return Err(IeyError::LoginRequired);
        }
        Ok((epoch, query))
    }
    fn owned_snapshot(&self, owner: u64) -> Result<(u64, Query)> {
        let state = self.state()?;
        let (_, profile) = state.account.as_ref().ok_or(IeyError::LoginRequired)?;
        if profile.user_id != owner {
            return Err(IeyError::StaleSession);
        }
        Ok(state.snapshot())
    }
    fn response(&self, epoch: u64, res: ncm_api_rs::error::Result<ApiResponse>) -> Result<Value> {
        let _state = self.current(epoch)?;
        success(res.map_err(sdk_error)?)
    }
}

pub mod history;
mod song_info;
pub use lyrics::local_lyrics;
pub use song_info::{SongFact, SongInfo};
mod collections;
pub mod inbox;
pub mod intent;
pub mod library;
pub mod multi;
pub mod playback;
pub mod queue;
pub mod receipts;
pub mod room;
pub mod storage;
pub mod sync;
pub mod timeline;
pub use collections::Favorites;
pub mod chat;
pub mod transport;
pub use together::{PairConnection, PairPoll};
