// Five peaking filters at the engine's fixed sample rate. All state lives in the
// renderer. The control thread publishes one packed setting per update.
#[derive(Clone, Copy, Default)]
struct Peak {
    b: [f32; 3],
    a: [f32; 2],
    z: [[f32; 2]; 2],
}

impl Peak {
    fn tune(&mut self, hz: f32, db: i8) {
        let w = std::f32::consts::TAU * hz / super::RATE as f32;
        let a = 10f32.powf(db as f32 / 40.);
        let alpha = w.sin() / 1.8;
        let norm = 1. / (1. + alpha / a);
        self.b = [
            (1. + alpha * a) * norm,
            -2. * w.cos() * norm,
            (1. - alpha * a) * norm,
        ];
        self.a = [self.b[1], (1. - alpha / a) * norm];
    }
    fn sample(&mut self, x: f32, ch: usize) -> f32 {
        let z = &mut self.z[ch];
        let y = self.b[0] * x + z[0];
        z[0] = self.b[1] * x - self.a[0] * y + z[1];
        z[1] = self.b[2] * x - self.a[1] * y;
        y
    }
}

#[derive(Default)]
pub(crate) struct Equalizer {
    settings: u64,
    epoch: u64,
    peaks: [Peak; 5],
    gains: [f32; 2],
}

impl Equalizer {
    pub fn update(&mut self, settings: u64, epoch: u64) {
        if self.epoch != epoch || self.settings != settings {
            self.epoch = epoch;
            self.settings = settings;
            self.peaks = Default::default();
            let bytes = settings.to_le_bytes();
            let mut boost = 0;
            for (i, hz) in [60., 250., 1000., 4000., 12000.].into_iter().enumerate() {
                let db = bytes[i] as i8;
                boost = boost.max(db);
                self.peaks[i].tune(hz, db);
            }
            let balance = bytes[5] as i8 as f32 / 100.;
            let headroom = 10f32.powf(-(boost as f32) / 20.);
            self.gains = [
                headroom * (1. - balance.max(0.)),
                headroom * (1. + balance.min(0.)),
            ];
        }
    }
    pub fn apply(&mut self, mut frame: [f32; 2]) -> [f32; 2] {
        if self.settings == 0 {
            return frame;
        }
        for (ch, value) in frame.iter_mut().enumerate() {
            for peak in &mut self.peaks {
                *value = peak.sample(*value, ch);
            }
            *value = (*value * self.gains[ch]).clamp(-1., 1.);
        }
        frame
    }
}

#[test]
fn equalizer_preserves_flat_output_and_controls_bands_and_balance() {
    let mut eq = Equalizer::default();
    assert_eq!(eq.apply([0.5, -0.2]), [0.5, -0.2]);
    eq.update(u64::from_le_bytes([0, 0, 0, 0, 0, 100, 0, 0]), 1);
    assert_eq!(eq.apply([0.5, 0.5]), [0., 0.5]);
    fn energy(hz: f32) -> f32 {
        let mut eq = Equalizer::default();
        eq.update(u64::from_le_bytes([0, 0, 9, 0, 0, 0, 0, 0]), 1);
        (0..4800)
            .map(|i| {
                let x = (std::f32::consts::TAU * hz * i as f32 / 48000.).sin() * 0.25;
                eq.apply([x, x])[0].powi(2)
            })
            .sum()
    }
    assert!(energy(1000.) > 4. * energy(60.));
}
