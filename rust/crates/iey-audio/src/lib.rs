//! Desktop PCM playback pipeline.
mod decoder;
mod equalizer;
mod local;
pub use local::{local_tags, LocalTags};
mod native;
mod render;
mod source;
#[cfg(test)]
mod tests;
mod waveform;
pub use waveform::{spectrum_from_pcm16, BINS};
mod worker;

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

const RATE: u32 = 48_000;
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
    transport: Mutex<Transport>,
    signals: Arc<Signals>,
    stop: Arc<AtomicBool>,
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
enum Command {
    Load(String, Reply),
    File(String, Reply),
    Seek(u64, Reply),
}

pub struct DesktopAudioEngine {
    shared: Arc<Shared>,
    commands: Option<SyncSender<Command>>,
    worker: Option<JoinHandle<()>>,
    _device: Option<native::Device>,
}
impl DesktopAudioEngine {
    pub fn new() -> Result<Self> {
        let (mut engine, renderer) = Self::pipeline()?;
        engine._device = Some(native::Device::new(renderer)?);
        Ok(engine)
    }
    fn pipeline() -> Result<(Self, Renderer)> {
        let signals = Arc::new(Signals::default());
        let shared = Arc::new(Shared {
            transport: Mutex::new(Transport {
                epoch: 0,
                state: PlaybackState::Idle,
                base: 0,
                duration: None,
            }),
            signals: signals.clone(),
            stop: Arc::default(),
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
                _device: None,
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
    pub fn load_file(&self, path: &str) -> Result<()> {
        self.request(|reply| Command::File(path.into(), reply))
    }
    pub fn load_url(&self, url: &str) -> Result<()> {
        self.request(|reply| Command::Load(url.into(), reply))
    }
    pub fn seek_ms(&self, ms: u64) -> Result<()> {
        self.request(|reply| Command::Seek(ms, reply))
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
        self.shared.set(&mut t, PlaybackState::Playing);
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
        self.commands.take();
        if let Some(worker) = self.worker.take() {
            let _ = worker.join();
        }
    }
}
