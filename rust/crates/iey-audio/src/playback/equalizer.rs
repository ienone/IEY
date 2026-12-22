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

#[derive(Clone, Copy, Default)]
struct Filters {
    settings: u64,
    peaks: [Peak; 5],
    gains: [f32; 2],
}

impl Filters {
    fn tune(&mut self, settings: u64) {
        self.settings = settings;
        if settings == 0 {
            *self = Self::default();
            return;
        }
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
    fn apply(&mut self, mut frame: [f32; 2]) -> [f32; 2] {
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

// Five milliseconds at the output rate. The audio callback needs no heap
// allocations or locks, even while dragging multiple controls.
const FADE: u32 = super::RATE / 200;

#[derive(Default)]
pub(crate) struct Equalizer {
    epoch: u64,
    current: Filters,
    previous: Filters,
    remaining: u32,
}

impl Equalizer {
    pub fn update(&mut self, settings: u64, epoch: u64) {
        if self.epoch != epoch {
            self.epoch = epoch;
            self.remaining = 0;
            self.current = Filters::default();
            self.current.tune(settings);
        } else if self.current.settings != settings && self.remaining == 0 {
            self.previous = self.current;
            self.current.tune(settings);
            self.remaining = FADE;
        }
    }

    pub fn apply(&mut self, frame: [f32; 2]) -> [f32; 2] {
        let next = self.current.apply(frame);
        if self.remaining == 0 {
            return next;
        }
        let previous = self.previous.apply(frame);
        let weight = self.remaining as f32 / FADE as f32;
        self.remaining -= 1;
        std::array::from_fn(|ch| previous[ch] * weight + next[ch] * (1. - weight))
    }
}
