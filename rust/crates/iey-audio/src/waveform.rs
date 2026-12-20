//! One FFT window produces one simultaneous set of frequency bands, from bass to treble.
#[cfg(feature = "playback")]
use crate::playback::RATE;
use rustfft::{num_complex::Complex32, Fft, FftPlanner};
use std::{cell::RefCell, f32::consts::TAU, sync::Arc};

pub const BINS: usize = 64;
const WINDOW: usize = 2048;

struct Analyzer {
    rate: u32,
    fft: Arc<dyn Fft<f32>>,
    buffer: Vec<Complex32>,
    scratch: Vec<Complex32>,
    hann: Vec<f32>,
    edges: [usize; BINS + 1],
}

impl Analyzer {
    fn new(rate: u32) -> Self {
        let fft = FftPlanner::new().plan_fft_forward(WINDOW);
        let scratch = vec![Complex32::default(); fft.get_inplace_scratch_len()];
        let hann = (0..WINDOW)
            .map(|i| 0.5 - 0.5 * (TAU * i as f32 / WINDOW as f32).cos())
            .collect();
        let bin_hz = rate as f32 / WINDOW as f32;
        let last = (16_000.0 / bin_hz)
            .round()
            .clamp(BINS as f32, (WINDOW / 2) as f32) as usize;
        let mut edges = [1; BINS + 1];
        // Mel spacing gives more space to bass and midrange. Every band has at least one FFT bin.
        let mel_span = (1.0 + last as f32 * bin_hz / 700.0).ln();
        for i in 1..BINS {
            let hz = 700.0 * (mel_span * i as f32 / BINS as f32).exp_m1();
            edges[i] =
                ((hz / bin_hz).round() as usize).clamp(edges[i - 1] + 1, last + 1 - (BINS - i));
        }
        edges[BINS] = last + 1;
        Self {
            rate,
            fft,
            buffer: vec![Complex32::default(); WINDOW],
            scratch,
            hann,
            edges,
        }
    }

    fn write(&mut self, index: usize, left: f32, right: f32) {
        self.buffer[index] = Complex32::new(left, right) * self.hann[index];
    }

    fn bands(&mut self) -> [u8; BINS] {
        self.fft
            .process_with_scratch(&mut self.buffer, &mut self.scratch);
        let normalization = 4.0 / (WINDOW * WINDOW) as f32;
        std::array::from_fn(|band| {
            // A complex stereo FFT contains both real spectra. Combine their powers so
            // opposite-phase channels stay visible, including recordings with a silent channel.
            let mut peak = 0.0_f32;
            for k in self.edges[band]..self.edges[band + 1] {
                peak = peak.max(self.buffer[k].norm_sqr() + self.buffer[WINDOW - k].norm_sqr());
            }
            let db = 10.0 * (peak * normalization).max(1.0e-7).log10();
            (((db + 60.0) / 57.0).clamp(0.0, 1.0) * 255.0).round() as u8
        })
    }
}

// Android's Media3 tap supplies the latest complete stereo window on demand.
// The caller's thread reuses the FFT plan across reads and songs at the same sample rate.
pub fn spectrum_from_pcm16(rate: u32, pcm: &[u8]) -> Vec<u8> {
    if rate == 0 || pcm.len() != WINDOW * 4 {
        return Vec::new();
    }
    thread_local! { static ANALYZER: RefCell<Option<Analyzer>> = const { RefCell::new(None) }; }
    ANALYZER.with_borrow_mut(|slot| {
        if slot.as_ref().is_none_or(|a| a.rate != rate) {
            *slot = Some(Analyzer::new(rate));
        }
        let a = slot.as_mut().unwrap();
        for (i, frame) in pcm.as_chunks::<4>().0.iter().enumerate() {
            let left = i16::from_le_bytes([frame[0], frame[1]]) as f32 / 32768.0;
            let right = i16::from_le_bytes([frame[2], frame[3]]) as f32 / 32768.0;
            a.write(i, left, right);
        }
        a.bands().to_vec()
    })
}

#[cfg(feature = "playback")]
pub(super) struct SpectrumTap {
    pub levels: [u8; BINS],
    analyzer: Analyzer,
    epoch: u64,
    frames: usize,
    capture_left: usize,
}

#[cfg(feature = "playback")]
impl Default for SpectrumTap {
    fn default() -> Self {
        Self {
            levels: [0; BINS],
            analyzer: Analyzer::new(RATE),
            epoch: 0,
            frames: 0,
            capture_left: 0,
        }
    }
}

#[cfg(feature = "playback")]
impl SpectrumTap {
    // A read keeps capture alive briefly. Plans and buffers are allocated before playback.
    pub fn begin(&mut self, epoch: u64, requested: bool, frames: usize) -> bool {
        if self.epoch != epoch || (requested && self.capture_left == 0) {
            self.epoch = epoch;
            self.frames = 0;
            self.levels.fill(0);
            self.capture_left = 0;
        }
        if requested {
            self.capture_left = RATE as usize / 4;
        }
        let active = self.capture_left > 0;
        self.capture_left = self.capture_left.saturating_sub(frames);
        active
    }

    pub fn push(&mut self, samples: &[[f32; 2]]) {
        for &[left, right] in samples {
            self.analyzer.write(self.frames, left, right);
            self.frames += 1;
            if self.frames == WINDOW {
                self.levels = self.analyzer.bands();
                self.frames = 0;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn media3_requires_a_full_stereo_window_and_a_sample_rate() {
        let silence = vec![0; WINDOW * 4];
        assert!(spectrum_from_pcm16(0, &silence).is_empty());
        assert!(spectrum_from_pcm16(44_100, &silence[1..]).is_empty());
        assert_eq!(spectrum_from_pcm16(44_100, &silence), [0; BINS]);
    }

    #[test]
    fn opposite_channels_survive_rate_and_song_changes() {
        for rate in [48_000, 44_100, 48_000] {
            let mut pcm = Vec::with_capacity(WINDOW * 4);
            for i in 0..WINDOW {
                let value = (16_384. * (TAU * i as f32 * 440. / rate as f32).sin()) as i16;
                pcm.extend(value.to_le_bytes());
                pcm.extend((-value).to_le_bytes());
            }
            let bands = spectrum_from_pcm16(rate, &pcm);
            assert_eq!(bands.len(), BINS);
            assert!(bands.iter().max().unwrap() > &200);
            pcm.fill(0);
            assert_eq!(spectrum_from_pcm16(rate, &pcm), [0; BINS]);
        }
    }
}
