//! One FFT window produces one simultaneous set of frequency bands, from bass to treble.
use crate::RATE;
use rustfft::{num_complex::Complex32, Fft, FftPlanner};
use std::{cell::RefCell, f32::consts::TAU, sync::Arc};

pub(super) const BINS: usize = 64;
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
        for (i, frame) in pcm.chunks_exact(4).enumerate() {
            let left = i16::from_le_bytes([frame[0], frame[1]]) as f32 / 32768.0;
            let right = i16::from_le_bytes([frame[2], frame[3]]) as f32 / 32768.0;
            a.write(i, left, right);
        }
        a.bands().to_vec()
    })
}

pub(super) struct SpectrumTap {
    pub levels: [u8; BINS],
    analyzer: Analyzer,
    epoch: u64,
    frames: usize,
    capture_left: usize,
}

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

    fn tone(hz: f32, i: usize, rate: u32) -> f32 {
        (TAU * hz * i as f32 / rate as f32).sin() * 0.5
    }
    fn strongest(bands: &[u8]) -> usize {
        (0..bands.len()).max_by_key(|&i| bands[i]).unwrap()
    }

    #[test]
    fn frequency_peaks_stay_in_place_and_simultaneous_tones_survive_opposite_phase() {
        let mut tap = SpectrumTap::default();
        assert!(tap.begin(7, true, WINDOW));
        let bands = |hz: f32, offset: usize| {
            let mut pcm = Vec::new();
            for i in offset..offset + WINDOW {
                let sample = (tone(hz, i, RATE) * 32767.0) as i16;
                pcm.extend(sample.to_le_bytes());
                pcm.extend((-sample).to_le_bytes());
            }
            spectrum_from_pcm16(RATE, &pcm)
        };
        let bass = strongest(&bands(94.0, 0));
        let treble = strongest(&bands(6000.0, 0));
        assert!(bass < BINS / 4 && treble > BINS / 2);
        assert_eq!(strongest(&bands(94.0, 577)), bass);
        let chord: Vec<_> = (0..WINDOW)
            .map(|i| {
                let v = tone(94.0, i, RATE) + tone(6000.0, i, RATE);
                [v, -v]
            })
            .collect();
        for chunk in chord.chunks(137) {
            tap.push(chunk);
        }
        assert!(tap.levels[bass] > 210 && tap.levels[treble] > 210);
        assert!(tap.levels[(bass + treble) / 2] < 10);
        tap.push(&vec![[0.0; 2]; WINDOW]);
        assert_eq!(tap.levels, [0; BINS]);
        assert!(!tap.begin(8, false, WINDOW));
    }

    #[test]
    fn mobile_pcm_uses_its_actual_sample_rate() {
        let mut peaks = vec![];
        for rate in [44_100, 48_000, 96_000] {
            let pcm: Vec<_> = (0..WINDOW)
                .flat_map(|i| {
                    let s = (tone(3000.0, i, rate) * 32767.0) as i16;
                    [s.to_le_bytes(), 0i16.to_le_bytes()].concat()
                })
                .collect();
            let levels = spectrum_from_pcm16(rate, &pcm);
            assert!(levels.iter().max().unwrap() > &180);
            peaks.push(strongest(&levels));
        }
        assert!(peaks.iter().max().unwrap() - peaks.iter().min().unwrap() <= 1);
    }
}
