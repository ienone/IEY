#[cfg(target_os = "macos")]
mod mac_media;

// HotSpot checks the archived class path before main(). Keep the jar names
// relative to Contents/app so moving a signed .app does not invalidate CDS.
#[cfg(target_os = "macos")]
#[no_mangle]
unsafe extern "C" fn Agent_OnLoad(
    _vm: *mut libc::c_void,
    app_dir: *const libc::c_char,
    _reserved: *mut libc::c_void,
) -> libc::c_int {
    if app_dir.is_null() {
        return -1;
    }
    unsafe { libc::chdir(app_dir) }
}

uniffi::setup_scaffolding!();
#[uniffi::export]
pub fn spectrum_from_pcm16(sample_rate: u32, pcm: Vec<u8>) -> Vec<u8> {
    iey_audio::spectrum_from_pcm16(sample_rate, &pcm)
}
#[derive(uniffi::Record)]
pub struct LocalAudioTags {
    pub title: String,
    pub artist: String,
    pub album: String,
    pub duration_ms: u64,
    pub artwork: Option<Vec<u8>>,
}
#[uniffi::export]
pub fn read_local_audio(path: String) -> Result<LocalAudioTags, BridgeError> {
    let t = iey_audio::local_tags(&path)?;
    Ok(LocalAudioTags {
        title: t.title,
        artist: t.artist,
        album: t.album,
        duration_ms: t.duration_ms,
        artwork: t.artwork,
    })
}
#[derive(uniffi::Record)]
pub struct CloudLibrary {
    pub tracks: Vec<TrackSummary>,
    pub used: Option<u64>,
    pub capacity: Option<u64>,
}
mod models;
pub use models::*;
use std::sync::Arc;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum BridgeError {
    #[error("storage: {reason}")]
    Storage { reason: String },
    #[error("login required")]
    LoginRequired,
    #[error("invalid credentials")]
    InvalidCredentials,
    #[error("session changed")]
    StaleSession,
    #[error("no active challenge")]
    NoChallenge,
    #[error("transport: {reason}")]
    Transport { reason: String },
    #[error("upstream status {code}")]
    Upstream { code: i64 },
    #[error("catalog: {reason}")]
    Catalog { reason: String },
    #[error("{hint}")]
    RoomRejected { hint: String },
    #[error("audio: {reason}")]
    Audio { reason: String },
}
impl From<iey_core::IeyError> for BridgeError {
    fn from(value: iey_core::IeyError) -> Self {
        use iey_core::IeyError::*;
        match value {
            LoginRequired => Self::LoginRequired,
            InvalidCredentials => Self::InvalidCredentials,
            StaleSession => Self::StaleSession,
            NoChallenge => Self::NoChallenge,
            Transport(reason) => Self::Transport { reason },
            Upstream(code) => Self::Upstream { code },
            RoomRejected { hint, .. } => Self::RoomRejected { hint },
            other => Self::Catalog {
                reason: other.to_string(),
            },
        }
    }
}
impl From<iey_audio::AudioError> for BridgeError {
    fn from(value: iey_audio::AudioError) -> Self {
        Self::Audio {
            reason: value.to_string(),
        }
    }
}

#[derive(uniffi::Object)]
pub struct IeyCore {
    inner: iey_core::IeyCore,
}
#[uniffi::export]
impl IeyCore {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            inner: iey_core::IeyCore::new(),
        })
    }
    pub fn liked(&self, id: u64) -> Result<Option<bool>, BridgeError> {
        Ok(self.inner.liked(id)?)
    }
    pub fn session_epoch(&self) -> Result<u64, BridgeError> {
        Ok(self.inner.session_epoch()?)
    }
    pub fn profile(&self) -> Result<Option<UserProfile>, BridgeError> {
        Ok(self.inner.profile()?)
    }
    pub fn export_credentials(&self) -> Result<Option<String>, BridgeError> {
        Ok(self
            .inner
            .credentials()?
            .map(|c| c.serialize())
            .transpose()?)
    }
    pub fn logout(&self) -> Result<(), BridgeError> {
        Ok(self.inner.logout()?)
    }
}

// Only identical signatures belong here. Methods that borrow, convert or
// validate arguments stay explicit below.
macro_rules! forward_core {
    ($(fn $name:ident($($arg:ident: $ty:ty),*) -> $result:ty;)*) => {
        #[uniffi::export(async_runtime = "tokio")]
        impl IeyCore {
            $(
                pub async fn $name(&self, $($arg: $ty),*) -> Result<$result, BridgeError> {
                    Ok(self.inner.$name($($arg),*).await?)
                }
            )*
        }
    };
}

forward_core! {
    fn favorites(owner:u64) -> Favorites;
    fn add_playlist_song(owner: u64, playlist: u64, song: u64) -> PlaylistAddition;
    fn album_detail(album_id: u64) -> AlbumDetail;
    fn artist_albums(id: u64, offset: u32, limit: u32) -> Vec<CatalogEntry>;
    fn artist_songs(id: u64, offset: u32, limit: u32) -> Vec<TrackSummary>;
    fn artist_top_songs(artist_id: u64) -> ArtistDetail;
    fn catalog_saved(kind: CatalogKind, id: u64) -> bool;
    fn change_playlist_tracks(owner: u64, id: u64, operation: String, ids: Vec<u64>) -> ();
    fn change_song_comment(owner: u64, song: u64, comment: Option<u64>, action: String, content: String) -> ();
    fn cloud_lyrics(owner: u64, id: u64) -> LyricDocument;
    fn comment_replies(id: u64, parent: u64, after_ms: Option<i64>) -> SongComments;
    fn daily_recommend_songs() -> Vec<TrackSummary>;
    fn delete_cloud_song(owner: u64, song: u64) -> ();
    fn delete_playlist(owner: u64, id: u64) -> ();
    fn dialing_regions() -> Vec<DialingRegion>;
    fn discard_fm_track(song_id: u64, listened_seconds: u32) -> ();
    fn dislike_daily(owner: u64, song: u64) -> ();
    fn edit_playlist_info(owner: u64, id: u64, name: String, description: String) -> ();
    fn heart_tracks(owner: u64, playlist: u64, song: u64) -> Vec<TrackSummary>;
    fn like_track(song_id: u64, like: bool) -> ();
    fn likelist(user_id: u64) -> Vec<u64>;
    fn listener_details(owner: u64) -> ListenerDetails;
    fn lyrics(id: u64) -> LyricDocument;
    fn match_cloud_song(owner: u64, song: u64, target: u64) -> ();
    fn new_releases(region: u32) -> Vec<NewRelease>;
    fn personal_fm() -> Vec<TrackSummary>;
    fn playlist_categories() -> Vec<PlaylistCategory>;
    fn playlist_songs(ids: Vec<u64>) -> Vec<TrackSummary>;
    fn radio_mode(owner: u64, mode: String) -> Vec<TrackSummary>;
    fn recommendation_dates() -> Vec<String>;
    fn report_listen(owner: u64, song: u64, source: Option<u64>, seconds: u32) -> ();
    fn prepare_stream(id: u64, quality: Quality) -> ();
    fn playback_stream(id: u64, quality: Quality) -> StreamResolution;
    fn resolve_stream(id: u64, quality: Quality) -> StreamResolution;
    fn saved_catalog(kind: CatalogKind, offset: u32, limit: u32) -> SavedCatalogPage;
    fn search_terms(keywords: String) -> Vec<String>;
    fn set_catalog_saved(owner: u64, kind: CatalogKind, id: u64, saved: bool) -> ();
    fn set_playlist_saved(playlist_id: u64, saved: bool) -> ();
    fn similar_tracks(song: u64) -> Vec<TrackSummary>;
    fn song_hearts(id: u64) -> u64;
    fn song_comment_count(id: u64) -> u64;
    fn song_qualities(id: u64) -> Vec<Quality>;
    fn today_selection() -> DailySelection;
    fn connect_pair(owner:u64, room:Option<String>,inviter:Option<u64>)->PairConnection;
    fn together_create(owner: u64) -> TogetherRoom;
    fn together_status(owner: u64) -> Option<TogetherRoom>;
    fn room_action(owner: u64, action: String, payload: String) -> String;
    fn inbox(owner: u64, section: String, peer: u64, cursor: i64, message: String) -> InboxPage;
    fn public_profile(user: u64) -> PublicProfile;
    fn song_context(song: u64, section: String) -> SongInfo;
    fn together_tracks(owner: u64, ids: Vec<u64>) -> Vec<TrackSummary>;
    fn toplists() -> Vec<PlaylistSummary>;
    fn track_detail(song: u64) -> TrackSummary;
    fn user_play_record(user_id: u64, week: bool) -> Vec<PlayRecordEntry>;
    fn user_playlists(user_id: u64) -> Vec<PlaylistSummary>;
}

#[uniffi::export(async_runtime = "tokio")]
impl IeyCore {
    pub async fn together_join(
        &self,
        owner: u64,
        room: String,
        inviter: u64,
    ) -> Result<TogetherRoom, BridgeError> {
        Ok(self.inner.together_join(owner, &room, inviter).await?)
    }
    pub async fn together_leave(&self, owner: u64, room: String) -> Result<(), BridgeError> {
        Ok(self.inner.together_leave(owner, &room).await?)
    }
    pub async fn together_poll(
        &self,
        owner: u64,
        room: String,
        song: u64,
        ids: Vec<u64>,
    ) -> Result<RoomSnapshot, BridgeError> {
        Ok(self.inner.together_poll(owner, &room, song, ids).await?)
    }
    pub async fn together_queue(
        &self,
        owner: u64,
        room: String,
        song: u64,
        ids: Vec<u64>,
        sequence: u64,
    ) -> Result<(), BridgeError> {
        Ok(self
            .inner
            .together_queue(owner, &room, song, ids, sequence)
            .await?)
    }
    pub async fn together_beat(
        &self,
        owner: u64,
        room: String,
        song: u64,
        playing: bool,
        progress: u64,
    ) -> Result<(), BridgeError> {
        Ok(self
            .inner
            .together_beat(owner, &room, song, playing, progress)
            .await?)
    }
    #[allow(clippy::too_many_arguments)]
    pub async fn together_report(
        &self,
        owner: u64,
        room: String,
        former: u64,
        song: u64,
        action: String,
        playing: bool,
        progress: u64,
        sequence: u64,
    ) -> Result<(), BridgeError> {
        Ok(self
            .inner
            .together_report(
                owner, &room, former, song, &action, playing, progress, sequence,
            )
            .await?)
    }
    pub async fn restore(&self, stored: String) -> Result<UserProfile, BridgeError> {
        Ok(self
            .inner
            .restore(iey_core::Credentials::deserialize(&stored)?)
            .await?)
    }
    pub async fn send_login_code(&self, phone: String, country: String) -> Result<(), BridgeError> {
        Ok(self.inner.send_login_code(&phone, &country).await?)
    }
    pub async fn login_phone_code(
        &self,
        phone: String,
        country: String,
        captcha: String,
    ) -> Result<UserProfile, BridgeError> {
        Ok(self
            .inner
            .login_phone_code(&phone, &country, &captcha)
            .await?)
    }
    pub async fn login_phone_password(
        &self,
        phone: String,
        country: String,
        password: String,
    ) -> Result<UserProfile, BridgeError> {
        Ok(self
            .inner
            .login_phone_password(&phone, &country, &password)
            .await?)
    }
    pub async fn login_email(
        &self,
        email: String,
        password: String,
    ) -> Result<UserProfile, BridgeError> {
        Ok(self.inner.login_email(&email, &password).await?)
    }
    pub async fn start_qr_login(&self) -> Result<Arc<QrChallenge>, BridgeError> {
        Ok(Arc::new(QrChallenge {
            inner: self.inner.start_qr_login().await?,
        }))
    }
    pub async fn poll_qr_login(
        &self,
        challenge: Arc<QrChallenge>,
    ) -> Result<QrLoginState, BridgeError> {
        Ok(self.inner.poll_qr_login(&challenge.inner).await?.into())
    }
    pub async fn cloud_tracks(&self, owner: u64) -> Result<CloudLibrary, BridgeError> {
        let (tracks, used, capacity) = self.inner.cloud_tracks(owner).await?;
        Ok(CloudLibrary {
            tracks,
            used,
            capacity,
        })
    }
    pub async fn search_tracks(
        &self,
        keywords: String,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<TrackSummary>, BridgeError> {
        Ok(self.inner.search_tracks(&keywords, offset, limit).await?)
    }
    pub async fn search_playlists(
        &self,
        keywords: String,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<PlaylistSummary>, BridgeError> {
        Ok(self
            .inner
            .search_playlists(&keywords, offset, limit)
            .await?)
    }
    pub async fn search_artists(
        &self,
        keywords: String,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<CatalogEntry>, BridgeError> {
        Ok(self.inner.search_artists(&keywords, offset, limit).await?)
    }
    pub async fn search_albums(
        &self,
        keywords: String,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<CatalogEntry>, BridgeError> {
        Ok(self.inner.search_albums(&keywords, offset, limit).await?)
    }
    pub async fn playlist_detail(
        &self,
        id: u64,
        offset: u32,
        limit: u32,
    ) -> Result<PlaylistDetail, BridgeError> {
        Ok(self
            .inner
            .playlist_detail(id, offset as usize, limit as usize)
            .await?
            .into())
    }
    pub async fn personalized_playlists(
        &self,
        limit: u32,
    ) -> Result<Vec<PlaylistSummary>, BridgeError> {
        Ok(self.inner.personalized_playlists(limit as usize).await?)
    }
    pub async fn personalized_new_songs(
        &self,
        limit: u32,
    ) -> Result<Vec<TrackSummary>, BridgeError> {
        Ok(self.inner.personalized_new_songs(limit as usize).await?)
    }
    pub async fn create_playlist(
        &self,
        owner: u64,
        name: String,
        private: bool,
        draft: String,
    ) -> Result<PlaylistSummary, BridgeError> {
        Ok(self
            .inner
            .create_playlist(owner, &name, private, draft)
            .await?)
    }
    pub async fn past_selection(&self, date: String) -> Result<DailySelection, BridgeError> {
        Ok(self.inner.past_selection(&date).await?)
    }
    pub async fn lyric_search(
        &self,
        keywords: String,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<TrackSummary>, BridgeError> {
        Ok(self.inner.lyric_search(&keywords, offset, limit).await?)
    }
    pub async fn browse_playlists(
        &self,
        category: String,
        featured: bool,
        offset: u32,
        before: u64,
        limit: u32,
    ) -> Result<PlaylistPage, BridgeError> {
        Ok(self
            .inner
            .browse_playlists(&category, featured, offset, before, limit)
            .await?)
    }
    pub async fn recent_songs(&self, limit: u32) -> Result<Vec<TrackSummary>, BridgeError> {
        Ok(self.inner.recent_songs(limit as usize).await?)
    }
    pub async fn recent_history(&self, limit: u32) -> Result<Vec<RecentPlay>, BridgeError> {
        Ok(self.inner.recent_history(limit as usize).await?)
    }
    pub async fn song_comments(
        &self,
        id: u64,
        latest: bool,
        page: u32,
        cursor: String,
    ) -> Result<SongComments, BridgeError> {
        Ok(self.inner.song_comments(id, latest, page, &cursor).await?)
    }
}

#[derive(uniffi::Object)]
pub struct DesktopAudioEngine {
    inner: iey_audio::DesktopAudioEngine,
}
#[uniffi::export]
impl DesktopAudioEngine {
    #[uniffi::constructor]
    pub fn new() -> Result<Arc<Self>, BridgeError> {
        Ok(Arc::new(Self {
            inner: iey_audio::DesktopAudioEngine::new()?,
        }))
    }
    pub fn load_file(&self, path: String) -> Result<(), BridgeError> {
        Ok(self.inner.load_file(&path)?)
    }
    pub fn load_url(&self, url: String) -> Result<(), BridgeError> {
        Ok(self.inner.load_url(&url)?)
    }
    pub fn play(&self) -> Result<(), BridgeError> {
        Ok(self.inner.play()?)
    }
    pub fn pause(&self) -> Result<(), BridgeError> {
        Ok(self.inner.pause()?)
    }
    pub fn seek_ms(&self, ms: u64) -> Result<(), BridgeError> {
        Ok(self.inner.seek_ms(ms)?)
    }
    pub fn set_equalizer(&self, bands: Vec<i8>, balance: i8) -> Result<(), BridgeError> {
        Ok(self.inner.set_equalizer(bands, balance)?)
    }
    pub fn set_volume(&self, volume: f32) -> Result<(), BridgeError> {
        Ok(self.inner.set_volume(volume)?)
    }
    pub fn waveform(&self) -> Vec<u8> {
        self.inner.waveform()
    }
    pub fn snapshot(&self) -> PlaybackSnapshot {
        self.inner.snapshot()
    }
}

#[uniffi::export]
pub fn local_lyrics(source: String) -> LyricDocument {
    iey_core::local_lyrics(&source)
}
#[uniffi::export]
pub fn recent_order(ids: Vec<u64>, times: Vec<i64>) -> RecentOrder {
    iey_core::history::recent_order(&ids, &times)
}
#[derive(uniffi::Object, Default)]
pub struct ListenClock(std::sync::Mutex<iey_core::history::HeardTime>);
#[uniffi::export]
impl ListenClock {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::default()
    }
    pub fn discontinuity(&self) {
        self.0.lock().unwrap().discontinuity()
    }
    pub fn reset(&self) {
        *self.0.lock().unwrap() = Default::default()
    }
    pub fn sample(&self, selection: i32, owner: Option<u64>, position: i64, playing: bool) {
        self.0
            .lock()
            .unwrap()
            .sample(selection, owner, position, playing)
    }
    pub fn finish(&self, selection: i32, owner: Option<u64>) -> u32 {
        self.0.lock().unwrap().finish(selection, owner)
    }
}

mod playback;
mod queue;

#[derive(Default, uniffi::Object)]
pub struct PageIndex(std::sync::Mutex<iey_core::PageIndex>);
#[uniffi::export]
impl PageIndex {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::default()
    }
    pub fn accept(&self, ids: Vec<u64>) -> Vec<u32> {
        self.0.lock().unwrap().accept(ids)
    }
}

#[uniffi::export]
pub fn parse_message(row: String, owner: u64, contacts: bool) -> Result<Message, BridgeError> {
    Ok(iey_core::inbox::parse_message(&row, owner, contacts)?)
}
mod library;
mod receipts;
mod room;

#[uniffi::export]
pub fn search_history(terms: Vec<String>, query: Option<String>) -> Vec<String> {
    iey_core::search_history(terms, query)
}
mod player;
mod storage;
mod sync;
mod timeline;
mod transport;
