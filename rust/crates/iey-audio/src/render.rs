use rtrb::Consumer;
use std::sync::{
    atomic::{
        AtomicU32, AtomicU64,
        Ordering::{Relaxed, SeqCst},
    },
    Arc,
};

pub(crate) const BLOCK: usize = 256;
pub(crate) struct Packet {
    pub epoch: u64,
    pub first: u64,
    pub len: usize,
    pub pcm: [[f32; 2]; BLOCK],
}

pub(crate) struct Signals {
    pub gate: AtomicU64,
    pub volume: AtomicU32,
    pub ended: AtomicU64,
    sequence: AtomicU64,
    clock_epoch: AtomicU64,
    clock_frame: AtomicU64,
}
impl Default for Signals {
    fn default() -> Self {
        Self {
            gate: 0.into(),
            volume: 1f32.to_bits().into(),
            ended: 0.into(),
            sequence: 0.into(),
            clock_epoch: 0.into(),
            clock_frame: 0.into(),
        }
    }
}
impl Signals {
    fn publish(&self, epoch: u64, frame: u64) {
        self.sequence.fetch_add(1, SeqCst);
        self.clock_frame.store(frame, SeqCst);
        self.clock_epoch.store(epoch, SeqCst);
        self.sequence.fetch_add(1, SeqCst);
    }
    pub fn position(&self, epoch: u64, fallback: u64) -> u64 {
        loop {
            let before = self.sequence.load(SeqCst);
            let generation = self.clock_epoch.load(SeqCst);
            let frame = self.clock_frame.load(SeqCst);
            if before & 1 == 0 && self.sequence.load(SeqCst) == before {
                return if generation == epoch { frame } else { fallback };
            }
        }
    }
}

pub(crate) struct Renderer {
    signals: Arc<Signals>,
    consumer: Consumer<Packet>,
    current: Option<Packet>,
    offset: usize,
    gain: f32,
}
impl Renderer {
    pub fn new(signals: Arc<Signals>, consumer: Consumer<Packet>) -> Self {
        Self {
            signals,
            consumer,
            current: None,
            offset: 0,
            gain: 1.0,
        }
    }
    pub fn render(&mut self, output: &mut [[f32; 2]]) {
        output.fill([0.; 2]);
        let gate = self.signals.gate.load(SeqCst);
        let epoch = gate >> 1;
        if self.current.as_ref().is_some_and(|p| p.epoch < epoch) {
            self.current = None;
        }
        let target = f32::from_bits(self.signals.volume.load(Relaxed));
        let mut slots = self.consumer.slots();
        let mut written = 0;
        let mut position = None;
        let mut ended = false;
        while written < output.len() {
            if self.current.is_none() {
                if slots == 0 {
                    break;
                }
                let Ok(next) = self.consumer.peek() else {
                    break;
                };
                if next.epoch > epoch || (next.epoch == epoch && gate & 1 == 0) {
                    break;
                }
                let Ok(next) = self.consumer.pop() else {
                    break;
                };
                slots -= 1;
                if next.epoch < epoch {
                    continue;
                }
                if next.len == 0 {
                    ended = true;
                    break;
                }
                self.current = Some(next);
                self.offset = 0;
            }
            if gate & 1 == 0 {
                break;
            }
            let Some(packet) = &self.current else {
                break;
            };
            let count = (packet.len - self.offset).min(output.len() - written);
            for (out, source) in output[written..written + count]
                .iter_mut()
                .zip(&packet.pcm[self.offset..self.offset + count])
            {
                self.gain += (target - self.gain).clamp(-1.0 / 240.0, 1.0 / 240.0);
                *out = [source[0] * self.gain, source[1] * self.gain];
            }
            written += count;
            self.offset += count;
            position = Some(packet.first + self.offset as u64);
            if self.offset == packet.len {
                self.current = None;
            }
        }
        if let Some(frame) = position {
            self.signals.publish(epoch, frame);
        }
        if ended {
            self.signals.ended.store(epoch, SeqCst);
        }
    }
}
