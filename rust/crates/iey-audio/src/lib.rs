//! Spectrum analysis is shared by Media3 and the desktop decoder.
mod waveform;
pub use waveform::{spectrum_from_pcm16, BINS};

#[cfg(feature = "playback")]
mod playback;
#[cfg(feature = "playback")]
pub use playback::{
    local_tags, AudioError, DesktopAudioEngine, LocalTags, PlaybackSnapshot, PlaybackState,
};
