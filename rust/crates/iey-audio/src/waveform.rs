//! A rolling envelope of the stereo frames consumed by the output device, before user gain.
use crate::RATE;

pub(super) const BINS: usize = 64;
const BIN_FRAMES: usize = RATE as usize / 50;

pub(super) struct Envelope {
    pub levels: [u8; BINS],
    epoch: u64,
    frames: usize,
    energy: f32,
    capture_left: usize,
}

impl Default for Envelope {
    fn default() -> Self {
        Self {
            levels: [0; BINS],
            epoch: 0,
            frames: 0,
            energy: 0.0,
            capture_left: 0,
        }
    }
}

impl Envelope {
    // A read keeps the tap alive briefly. No registration, locks or allocation on the device thread.
    pub fn begin(&mut self, epoch: u64, requested: bool, frames: usize) -> bool {
        if self.epoch != epoch || (requested && self.capture_left == 0) {
            *self = Self {
                epoch,
                ..Self::default()
            };
        }
        if requested {
            self.capture_left = RATE as usize / 4;
        }
        let active = self.capture_left > 0;
        self.capture_left = self.capture_left.saturating_sub(frames);
        active
    }

    pub fn push(&mut self, mut samples: &[[f32; 2]]) {
        while !samples.is_empty() {
            let n = samples.len().min(BIN_FRAMES - self.frames);
            let (chunk, rest) = samples.split_at(n);
            for [left, right] in chunk {
                self.energy += left * left + right * right;
            }
            self.frames += n;
            if self.frames == BIN_FRAMES {
                let rms = (self.energy / (2 * BIN_FRAMES) as f32).sqrt();
                self.levels.copy_within(1.., 0);
                self.levels[BINS - 1] = (rms.clamp(0.0, 1.0) * 255.0).round() as u8;
                self.energy = 0.0;
                self.frames = 0;
            }
            samples = rest;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stereo_envelope_follows_rendered_energy_across_callbacks() {
        let mut env = Envelope::default();
        assert!(env.begin(1, true, BIN_FRAMES));
        // Opposite stereo phases must not cancel. Silence and half-volume tone stay distinct.
        env.push(&[[1.0, -1.0]; BIN_FRAMES / 2]);
        env.push(&[[1.0, -1.0]; BIN_FRAMES / 2]);
        env.push(&[[0.0; 2]; BIN_FRAMES]);
        env.push(&[[0.5; 2]; BIN_FRAMES]);
        assert_eq!(&env.levels[BINS - 3..], &[255, 0, 128]);
        assert!(!env.begin(2, false, BIN_FRAMES));
        assert_eq!(env.levels, [0; BINS]);
        assert!(env.begin(2, true, RATE as usize));
        assert!(!env.begin(2, false, BIN_FRAMES));
    }
}
