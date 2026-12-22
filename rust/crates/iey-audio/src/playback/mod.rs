//! Desktop PCM playback pipeline.
mod decoder;
mod equalizer;
mod local;
mod native;
mod render;
mod source;
mod worker;

use crate::BINS;
pub use local::{local_tags, LocalTags};
pub use source::AudioRequest;

use render::{Renderer, Signals};
use rtrb::{Producer, RingBuffer};
use std::{
    sync::{
        atomic::{AtomicBool, Ordering},
        mpsc::{self, SyncSender},
        Arc, Mutex,
    },
    thread::{self, JoinHandle},
};
use tokio::runtime::Runtime;

pub(super) const RATE: u32 = 48_000;
type Result<T> = std::result::Result<T, AudioError>;

#[derive(Debug, thiserror::Error)]
pub enum AudioError {
    #[error("expected an HTTP(S) audio URL")]
    InvalidUrl,
    #[error("volume must be finite and between 0 and 1")]
    InvalidVolume,
    #[error("seek outside track")]
    InvalidSeek,
    #[error("operation invalid in current playback state")]
    InvalidState,
    #[error("audio HTTP {0}")]
    Http(u16),
    #[error("track selection cancelled")]
    Cancelled,
    #[error("audio worker stopped")]
    Closed,
    #[error("miniaudio error {0}")]
    Native(i32),
    #[error("media error: {0}")]
    Media(String),
    #[error(transparent)]
    Io(#[from] std::io::Error),
}
impl From<symphonia::core::errors::Error> for AudioError {
    fn from(error: symphonia::core::errors::Error) -> Self {
        Self::Media(error.to_string())
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum PlaybackState {
    Idle,
    Loading,
    Ready,
    Playing,
    Paused,
    Ended,
    Failed { message: String },
}
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PlaybackSnapshot {
    pub state: PlaybackState,
    pub position_ms: u64,
    pub duration_ms: Option<u64>,
}

struct Transport {
    epoch: u64,
    state: PlaybackState,
    base: u64,
    duration: Option<u64>,
}
struct Shared {
    runtime: Arc<Runtime>,
    transport: Mutex<Transport>,
    signals: Arc<Signals>,
    stop: AtomicBool,
}
impl Shared {
    fn lock(&self) -> std::sync::MutexGuard<'_, Transport> {
        self.transport.lock().expect("playback state poisoned")
    }
    fn set(&self, transport: &mut Transport, state: PlaybackState) {
        self.signals.gate.store(
            transport.epoch * 2 + u64::from(state == PlaybackState::Playing),
            Ordering::SeqCst,
        );
        transport.state = state;
    }
    fn ended(&self, t: &Transport) -> bool {
        t.epoch != 0 && self.signals.ended.load(Ordering::SeqCst) == t.epoch
    }
}

type Reply = SyncSender<Result<()>>;
enum Input {
    Stream(String),
    File(String),
}
enum Command {
    Wake,
    Open(Box<Renderer>, SyncSender<Command>, Reply),
    Load(Input, AudioRequest, Reply),
    Seek(u64, AudioRequest, Reply),
}

pub struct DesktopAudioEngine {
    shared: Arc<Shared>,
    commands: Option<SyncSender<Command>>,
    worker: Option<JoinHandle<()>>,
    active: Mutex<Option<AudioRequest>>,
}
impl DesktopAudioEngine {
    pub fn new(runtime: Arc<Runtime>) -> Result<Self> {
        let (engine, renderer) = Self::pipeline(runtime)?;
        let wake = engine.commands.as_ref().ok_or(AudioError::Closed)?.clone();
        engine.request(|reply| Command::Open(Box::new(renderer), wake, reply))?;
        Ok(engine)
    }
    fn pipeline(runtime: Arc<Runtime>) -> Result<(Self, Renderer)> {
        let signals = Arc::new(Signals::default());
        let shared = Arc::new(Shared {
            runtime,
            transport: Mutex::new(Transport {
                epoch: 0,
                state: PlaybackState::Idle,
                base: 0,
                duration: None,
            }),
            signals: signals.clone(),
            stop: AtomicBool::new(false),
        });
        let (producer, consumer): (Producer<render::Packet>, _) = RingBuffer::new(32);
        let (commands, receiver) = mpsc::sync_channel(8);
        let ctx = shared.clone();
        let worker = thread::Builder::new()
            .name("iey-decoder".into())
            .spawn(move || worker::run(ctx, producer, receiver))?;
        Ok((
            Self {
                shared,
                commands: Some(commands),
                worker: Some(worker),
                active: Mutex::default(),
            },
            Renderer::new(signals, consumer),
        ))
    }
    fn request(&self, command: impl FnOnce(Reply) -> Command) -> Result<()> {
        let (sender, receiver) = mpsc::sync_channel(1);
        self.commands
            .as_ref()
            .ok_or(AudioError::Closed)?
            .send(command(sender))
            .map_err(|_| AudioError::Closed)?;
        receiver.recv().map_err(|_| AudioError::Closed)?
    }
    fn replace_request(&self, next: Option<AudioRequest>) -> Result<()> {
        let mut active = self.active.lock().map_err(|_| AudioError::Closed)?;
        // A superseded caller may arrive after a newer selection was installed.
        if next.as_ref().is_some_and(AudioRequest::is_cancelled) {
            return Err(AudioError::Cancelled);
        }
        if let Some(previous) = active.as_ref() {
            if next
                .as_ref()
                .is_none_or(|new| !new.same_selection(previous))
            {
                previous.cancel();
            }
        }
        *active = next;
        Ok(())
    }
    pub fn load_file(&self, path: &str) -> Result<()> {
        self.load_file_with_request(path, AudioRequest::default())
    }
    pub fn load_file_with_request(&self, path: &str, request: AudioRequest) -> Result<()> {
        self.load(Input::File(path.into()), request)
    }
    pub fn load_url(&self, url: &str) -> Result<()> {
        self.load_stream(url, AudioRequest::default())
    }
    pub fn load_stream(&self, url: &str, request: AudioRequest) -> Result<()> {
        self.load(Input::Stream(url.into()), request)
    }
    fn load(&self, input: Input, request: AudioRequest) -> Result<()> {
        self.replace_request(Some(request.clone()))?;
        self.request(|reply| Command::Load(input, request, reply))
    }
    pub fn seek_ms(&self, ms: u64) -> Result<()> {
        let request = self
            .active
            .lock()
            .map_err(|_| AudioError::Closed)?
            .clone()
            .ok_or(AudioError::InvalidState)?;
        self.seek_with_request(ms, request)
    }
    pub fn seek_with_request(&self, ms: u64, request: AudioRequest) -> Result<()> {
        self.request(|reply| Command::Seek(ms, request, reply))
    }
    pub fn play(&self) -> Result<()> {
        let mut t = self.shared.lock();
        if self.shared.ended(&t)
            || !matches!(
                t.state,
                PlaybackState::Ready | PlaybackState::Paused | PlaybackState::Playing
            )
        {
            return Err(AudioError::InvalidState);
        }
        if t.state != PlaybackState::Playing {
            self.shared.set(&mut t, PlaybackState::Playing);
            // The worker sleeps indefinitely on a full, paused queue. A
            // full command channel already guarantees it will wake up.
            let commands = self.commands.as_ref().ok_or(AudioError::Closed)?;
            if let Err(mpsc::TrySendError::Disconnected(_)) = commands.try_send(Command::Wake) {
                return Err(AudioError::Closed);
            }
        }
        Ok(())
    }
    pub fn pause(&self) -> Result<()> {
        let mut t = self.shared.lock();
        if self.shared.ended(&t)
            || !matches!(
                t.state,
                PlaybackState::Playing | PlaybackState::Paused | PlaybackState::Ready
            )
        {
            return Err(AudioError::InvalidState);
        }
        self.shared.set(&mut t, PlaybackState::Paused);
        Ok(())
    }
    pub fn set_equalizer(&self, bands: impl AsRef<[i8]>, balance: i8) -> Result<()> {
        let bands = bands.as_ref();
        if bands.len() != 5
            || bands.iter().any(|n| !(-12..=12).contains(n))
            || !(-100..=100).contains(&balance)
        {
            return Err(AudioError::InvalidState);
        }
        let mut bytes = [0u8; 8];
        for (i, &gain) in bands.iter().enumerate() {
            bytes[i] = gain as u8;
        }
        bytes[5] = balance as u8;
        self.shared
            .signals
            .equalizer
            .store(u64::from_le_bytes(bytes), Ordering::Relaxed);
        Ok(())
    }
    pub fn set_volume(&self, volume: f32) -> Result<()> {
        if !(0.0..=1.0).contains(&volume) {
            return Err(AudioError::InvalidVolume);
        }
        self.shared
            .signals
            .volume
            .store(volume.to_bits(), Ordering::Relaxed);
        Ok(())
    }
    pub fn waveform(&self) -> Vec<u8> {
        self.waveform_frame().map(Vec::from).unwrap_or_default()
    }
    pub fn waveform_frame(&self) -> Option<[u8; BINS]> {
        self.shared.signals.waveform()
    }
    pub fn snapshot(&self) -> PlaybackSnapshot {
        let t = self.shared.lock();
        let state = if self.shared.ended(&t) {
            PlaybackState::Ended
        } else {
            t.state.clone()
        };
        let pos = self.shared.signals.position(t.epoch, t.base) / u64::from(RATE / 1000);
        PlaybackSnapshot {
            state,
            position_ms: t.duration.map_or(pos, |dur| dur.min(pos)),
            duration_ms: t.duration,
        }
    }
}
impl Drop for DesktopAudioEngine {
    fn drop(&mut self) {
        self.shared.stop.store(true, Ordering::Relaxed);
        let _ = self.replace_request(None);
        // The output also holds a sender so it can wake a sleeping decoder.
        if let Some(commands) = self.commands.take() {
            let _ = commands.try_send(Command::Wake);
        }
        if let Some(worker) = self.worker.take() {
            let _ = worker.join();
        }
    }
}
