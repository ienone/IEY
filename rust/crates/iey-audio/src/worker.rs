use super::*;
use decoder::Track;
use render::{Packet, BLOCK};
use std::{
    sync::mpsc::{Receiver, RecvTimeoutError, TryRecvError},
    time::Duration,
};

#[derive(Default)]
struct DecodeState {
    track: Option<Track>,
    pcm: Vec<[f32; 2]>,
    offset: usize,
    first: u64,
    epoch: u64,
    drained: bool,
}
impl DecodeState {
    fn reset(&mut self, shared: &Shared, base: u64, loading: bool) -> PlaybackState {
        let mut t = shared.lock();
        let previous = if shared.ended(&t) {
            PlaybackState::Ended
        } else {
            t.state.clone()
        };
        t.epoch += 1;
        t.base = base;
        if loading {
            t.duration = None;
        }
        self.epoch = t.epoch;
        self.first = base;
        self.pcm.clear();
        self.offset = 0;
        self.drained = false;
        shared.set(&mut t, PlaybackState::Loading);
        previous
    }
    fn fail(&mut self, shared: &Shared, error: &AudioError) {
        self.track = None;
        self.pcm.clear();
        shared.set(
            &mut shared.lock(),
            PlaybackState::Failed {
                message: error.to_string(),
            },
        );
    }
    fn load(&mut self, shared: &Shared, url: &str, local: bool) -> Result<()> {
        self.reset(shared, 0, true);
        self.track = None;
        let mut track = if local {
            Track::open(Box::new(std::fs::File::open(url)?))?
        } else {
            Track::open(Box::new(source::HttpSource::open(
                url,
                shared.stop.clone(),
            )?))?
        };
        self.pcm = track
            .next_pcm()?
            .ok_or_else(|| AudioError::Media("empty audio stream".into()))?;
        let mut t = shared.lock();
        t.duration = track.duration_ms;
        self.track = Some(track);
        shared.set(&mut t, PlaybackState::Ready);
        Ok(())
    }
    fn seek(&mut self, shared: &Shared, ms: u64) -> Result<()> {
        let duration = self
            .track
            .as_ref()
            .ok_or(AudioError::InvalidState)?
            .duration_ms;
        let base = ms
            .checked_mul(u64::from(RATE / 1000))
            .filter(|_| duration.is_none_or(|d| ms <= d))
            .ok_or(AudioError::InvalidSeek)?;
        let previous = self.reset(shared, base, false);
        if duration == Some(ms) {
            self.drained = true;
            shared.set(&mut shared.lock(), PlaybackState::Ended);
        } else {
            if let Err(error) = self.track.as_mut().unwrap().seek(ms) {
                self.fail(shared, &error);
                return Err(error);
            }
            let state = if previous == PlaybackState::Playing {
                previous
            } else {
                PlaybackState::Paused
            };
            shared.set(&mut shared.lock(), state);
        }
        Ok(())
    }
    fn command(&mut self, shared: &Shared, command: Command) {
        let local = matches!(command, Command::File(..));
        let (reply, result) = match command {
            Command::Load(url, reply) | Command::File(url, reply) => {
                let result = self.load(shared, &url, local);
                if let Err(error) = &result {
                    self.fail(shared, error);
                }
                (reply, result)
            }
            Command::Seek(ms, reply) => (reply, self.seek(shared, ms)),
        };
        let _ = reply.send(result);
    }
    fn pump(&mut self, producer: &mut Producer<Packet>) -> Result<()> {
        if self.offset == self.pcm.len() {
            let Some(pcm) = self
                .track
                .as_mut()
                .ok_or(AudioError::InvalidState)?
                .next_pcm()?
            else {
                producer
                    .push(Packet {
                        epoch: self.epoch,
                        len: 0,
                        first: self.first,
                        pcm: [[0.; 2]; BLOCK],
                    })
                    .map_err(|_| AudioError::Media("unexpected full PCM queue".into()))?;
                self.drained = true;
                return Ok(());
            };
            self.pcm = pcm;
            self.offset = 0;
        }
        let len = BLOCK.min(self.pcm.len() - self.offset);
        let mut packet = Packet {
            epoch: self.epoch,
            len,
            first: self.first,
            pcm: [[0.; 2]; BLOCK],
        };
        packet.pcm[..len].copy_from_slice(&self.pcm[self.offset..self.offset + len]);
        producer
            .push(packet)
            .map_err(|_| AudioError::Media("unexpected full PCM queue".into()))?;
        self.first += len as u64;
        self.offset += len;
        Ok(())
    }
}

pub(super) fn run(
    shared: Arc<Shared>,
    mut producer: Producer<Packet>,
    commands: Receiver<Command>,
) {
    let mut state = DecodeState::default();
    while !shared.stop.load(Ordering::Relaxed) {
        let command = if state.track.is_none() || state.drained {
            commands.recv().ok()
        } else if producer.slots() == 0 {
            match commands.recv_timeout(Duration::from_millis(3)) {
                Ok(command) => Some(command),
                Err(RecvTimeoutError::Timeout) => continue,
                Err(RecvTimeoutError::Disconnected) => None,
            }
        } else {
            match commands.try_recv() {
                Ok(command) => Some(command),
                Err(TryRecvError::Disconnected) => None,
                Err(TryRecvError::Empty) => {
                    if let Err(error) = state.pump(&mut producer) {
                        state.fail(&shared, &error);
                    }
                    continue;
                }
            }
        };
        match command {
            Some(command) => state.command(&shared, command),
            None => break,
        }
    }
}
