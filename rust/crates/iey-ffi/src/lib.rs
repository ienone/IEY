#[cfg(target_os = "macos")]
mod mac_media;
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
#[uniffi::export(async_runtime = "tokio")]
impl IeyCore {
    pub async fn together_status(&self, owner: u64) -> Result<Option<TogetherRoom>, BridgeError> {
        Ok(self.inner.together_status(owner).await?)
    }
    pub async fn together_create(&self, owner: u64) -> Result<TogetherRoom, BridgeError> {
        Ok(self.inner.together_create(owner).await?)
    }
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
    pub async fn together_tracks(
        &self,
        owner: u64,
        ids: Vec<u64>,
    ) -> Result<Vec<TrackSummary>, BridgeError> {
        Ok(self.inner.together_tracks(owner, ids).await?)
    }
    pub async fn listener_details(&self, owner: u64) -> Result<ListenerDetails, BridgeError> {
        Ok(self.inner.listener_details(owner).await?)
    }
    pub async fn restore(&self, stored: String) -> Result<UserProfile, BridgeError> {
        Ok(self
            .inner
            .restore(iey_core::Credentials::deserialize(&stored)?)
            .await?)
    }
    pub async fn dialing_regions(&self) -> Result<Vec<DialingRegion>, BridgeError> {
        Ok(self.inner.dialing_regions().await?)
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
    pub async fn edit_playlist_info(
        &self,
        owner: u64,
        id: u64,
        name: String,
        description: String,
    ) -> Result<(), BridgeError> {
        Ok(self
            .inner
            .edit_playlist_info(owner, id, name, description)
            .await?)
    }
    pub async fn delete_playlist(&self, owner: u64, id: u64) -> Result<(), BridgeError> {
        Ok(self.inner.delete_playlist(owner, id).await?)
    }
    pub async fn change_playlist_tracks(
        &self,
        owner: u64,
        id: u64,
        operation: String,
        ids: Vec<u64>,
    ) -> Result<(), BridgeError> {
        Ok(self
            .inner
            .change_playlist_tracks(owner, id, operation, ids)
            .await?)
    }
    pub async fn change_song_comment(
        &self,
        owner: u64,
        song: u64,
        comment: Option<u64>,
        action: String,
        content: String,
    ) -> Result<(), BridgeError> {
        Ok(self
            .inner
            .change_song_comment(owner, song, comment, action, content)
            .await?)
    }
    pub async fn search_terms(&self, keywords: String) -> Result<Vec<String>, BridgeError> {
        Ok(self.inner.search_terms(keywords).await?)
    }
    pub async fn report_listen(
        &self,
        owner: u64,
        song: u64,
        source: Option<u64>,
        seconds: u32,
    ) -> Result<(), BridgeError> {
        Ok(self
            .inner
            .report_listen(owner, song, source, seconds)
            .await?)
    }
    pub async fn heart_tracks(
        &self,
        owner: u64,
        playlist: u64,
        song: u64,
    ) -> Result<Vec<TrackSummary>, BridgeError> {
        Ok(self.inner.heart_tracks(owner, playlist, song).await?)
    }
    pub async fn cloud_lyrics(&self, owner: u64, id: u64) -> Result<LyricDocument, BridgeError> {
        Ok(self.inner.cloud_lyrics(owner, id).await?)
    }
    pub async fn track_detail(&self, song: u64) -> Result<TrackSummary, BridgeError> {
        Ok(self.inner.track_detail(song).await?)
    }
    pub async fn similar_tracks(&self, song: u64) -> Result<Vec<TrackSummary>, BridgeError> {
        Ok(self.inner.similar_tracks(song).await?)
    }
    pub async fn delete_cloud_song(&self, owner: u64, song: u64) -> Result<(), BridgeError> {
        Ok(self.inner.delete_cloud_song(owner, song).await?)
    }
    pub async fn match_cloud_song(
        &self,
        owner: u64,
        song: u64,
        target: u64,
    ) -> Result<(), BridgeError> {
        Ok(self.inner.match_cloud_song(owner, song, target).await?)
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
    pub async fn saved_catalog(
        &self,
        kind: CatalogKind,
        offset: u32,
        limit: u32,
    ) -> Result<SavedCatalogPage, BridgeError> {
        Ok(self.inner.saved_catalog(kind, offset, limit).await?)
    }
    pub async fn catalog_saved(&self, kind: CatalogKind, id: u64) -> Result<bool, BridgeError> {
        Ok(self.inner.catalog_saved(kind, id).await?)
    }
    pub async fn set_catalog_saved(
        &self,
        owner: u64,
        kind: CatalogKind,
        id: u64,
        saved: bool,
    ) -> Result<(), BridgeError> {
        Ok(self.inner.set_catalog_saved(owner, kind, id, saved).await?)
    }
    pub async fn search_albums(
        &self,
        keywords: String,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<CatalogEntry>, BridgeError> {
        Ok(self.inner.search_albums(&keywords, offset, limit).await?)
    }
    pub async fn playlist_songs(&self, ids: Vec<u64>) -> Result<Vec<TrackSummary>, BridgeError> {
        Ok(self.inner.playlist_songs(ids).await?)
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
    pub async fn new_releases(&self, region: u32) -> Result<Vec<NewRelease>, BridgeError> {
        Ok(self.inner.new_releases(region).await?)
    }
    pub async fn user_playlists(&self, user_id: u64) -> Result<Vec<PlaylistSummary>, BridgeError> {
        Ok(self.inner.user_playlists(user_id).await?)
    }
    pub async fn create_playlist(
        &self,
        owner: u64,
        name: String,
        private: bool,
    ) -> Result<PlaylistSummary, BridgeError> {
        Ok(self.inner.create_playlist(owner, &name, private).await?)
    }
    pub async fn add_playlist_song(
        &self,
        owner: u64,
        playlist: u64,
        song: u64,
    ) -> Result<PlaylistAddition, BridgeError> {
        Ok(self.inner.add_playlist_song(owner, playlist, song).await?)
    }
    pub async fn daily_recommend_songs(&self) -> Result<Vec<TrackSummary>, BridgeError> {
        Ok(self.inner.daily_recommend_songs().await?)
    }
    pub async fn today_selection(&self) -> Result<DailySelection, BridgeError> {
        Ok(self.inner.today_selection().await?)
    }
    pub async fn recommendation_dates(&self) -> Result<Vec<String>, BridgeError> {
        Ok(self.inner.recommendation_dates().await?)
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
    pub async fn radio_mode(
        &self,
        owner: u64,
        mode: String,
    ) -> Result<Vec<TrackSummary>, BridgeError> {
        Ok(self.inner.radio_mode(owner, mode).await?)
    }
    pub async fn dislike_daily(&self, owner: u64, song: u64) -> Result<(), BridgeError> {
        Ok(self.inner.dislike_daily(owner, song).await?)
    }
    pub async fn personal_fm(&self) -> Result<Vec<TrackSummary>, BridgeError> {
        Ok(self.inner.personal_fm().await?)
    }
    pub async fn discard_fm_track(
        &self,
        song_id: u64,
        listened_seconds: u32,
    ) -> Result<(), BridgeError> {
        Ok(self
            .inner
            .discard_fm_track(song_id, listened_seconds)
            .await?)
    }
    pub async fn toplists(&self) -> Result<Vec<PlaylistSummary>, BridgeError> {
        Ok(self.inner.toplists().await?)
    }
    pub async fn playlist_categories(&self) -> Result<Vec<PlaylistCategory>, BridgeError> {
        Ok(self.inner.playlist_categories().await?)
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
    pub async fn user_play_record(
        &self,
        user_id: u64,
        week: bool,
    ) -> Result<Vec<PlayRecordEntry>, BridgeError> {
        Ok(self.inner.user_play_record(user_id, week).await?)
    }
    pub async fn likelist(&self, user_id: u64) -> Result<Vec<u64>, BridgeError> {
        Ok(self.inner.likelist(user_id).await?)
    }
    pub async fn like_track(&self, song_id: u64, like: bool) -> Result<(), BridgeError> {
        Ok(self.inner.like_track(song_id, like).await?)
    }
    pub async fn set_playlist_saved(
        &self,
        playlist_id: u64,
        saved: bool,
    ) -> Result<(), BridgeError> {
        Ok(self.inner.set_playlist_saved(playlist_id, saved).await?)
    }
    pub async fn artist_albums(
        &self,
        id: u64,
        offset: u32,
        limit: u32,
    ) -> Result<Vec<CatalogEntry>, BridgeError> {
        Ok(self.inner.artist_albums(id, offset, limit).await?)
    }
    pub async fn album_detail(&self, album_id: u64) -> Result<AlbumDetail, BridgeError> {
        Ok(self.inner.album_detail(album_id).await?)
    }
    pub async fn artist_top_songs(&self, artist_id: u64) -> Result<ArtistDetail, BridgeError> {
        Ok(self.inner.artist_top_songs(artist_id).await?)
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
    pub async fn comment_replies(
        &self,
        id: u64,
        parent: u64,
        after_ms: Option<i64>,
    ) -> Result<SongComments, BridgeError> {
        Ok(self.inner.comment_replies(id, parent, after_ms).await?)
    }
    pub async fn lyrics(&self, id: u64) -> Result<LyricDocument, BridgeError> {
        Ok(self.inner.lyrics(id).await?)
    }
    pub async fn resolve_stream(
        &self,
        id: u64,
        quality: Quality,
    ) -> Result<StreamResolution, BridgeError> {
        Ok(self.inner.resolve_stream(id, quality).await?)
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
