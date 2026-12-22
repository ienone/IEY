use super::*;
use decoder::Track;
use render::{Packet, BLOCK};
use std::{
    sync::mpsc::{Receiver, RecvTimeoutError, TryRecvError},
    time::Duration,
};

#[derive(Default)]
struct DecodeState {
    device: Option<native::Device>,
    track: Option<Track>,
    request: Option<AudioRequest>,
    http: Option<Arc<source::HttpClient>>,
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
    fn fail(&mut self, shared: &Shared, error: AudioError) -> AudioError {
        self.track = None;
        self.pcm.clear();
        // Network and codec layers can wrap a cancellation in an I/O error.
        if self
            .request
            .as_ref()
            .is_some_and(AudioRequest::is_cancelled)
        {
            shared.set(&mut shared.lock(), PlaybackState::Idle);
            return AudioError::Cancelled;
        }
        shared.set(
            &mut shared.lock(),
            PlaybackState::Failed {
                message: error.to_string(),
            },
        );
        error
    }
    fn load(&mut self, shared: &Shared, input: Input, request: &AudioRequest) -> Result<()> {
        self.reset(shared, 0, true);
        self.track = None;
        self.request = Some(request.clone());
        let mut track = match input {
            Input::Stream(url) => {
                let client = match &self.http {
                    Some(client) => client,
                    None => self
                        .http
                        .insert(Arc::new(source::HttpClient::new(shared.runtime.clone())?)),
                };
                Track::open(Box::new(source::HttpSource::open(
                    client.clone(),
                    &url,
                    request.clone(),
                )?))?
            }
            Input::File(path) => Track::open(Box::new(std::fs::File::open(path)?))?,
        };
        self.pcm = track
            .next_pcm()?
            .ok_or_else(|| AudioError::Media("empty audio stream".into()))?;
        let mut t = shared.lock();
        if request.is_cancelled() {
            return Err(AudioError::Cancelled);
        }
        t.duration = track.duration_ms;
        self.track = Some(track);
        shared.set(&mut t, PlaybackState::Ready);
        Ok(())
    }
    fn seek(&mut self, shared: &Shared, ms: u64, request: &AudioRequest) -> Result<()> {
        if request.is_cancelled()
            || !self
                .request
                .as_ref()
                .is_some_and(|r| r.same_selection(request))
        {
            return Err(AudioError::Cancelled);
        }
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
            self.track
                .as_mut()
                .unwrap()
                .seek(ms)
                .map_err(|e| self.fail(shared, e))?;
            if request.is_cancelled() {
                return Err(self.fail(shared, AudioError::Cancelled));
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
        match command {
            Command::Wake => (),
            Command::Open(renderer, wake, reply) => {
                let result =
                    native::Device::new(renderer, wake).map(|device| self.device = Some(device));
                let _ = reply.send(result);
            }
            Command::Load(input, request, reply) => {
                // Check again after dequeue, before touching the current track.
                if request.is_cancelled() {
                    let _ = reply.send(Err(AudioError::Cancelled));
                    return;
                }
                let result = self
                    .load(shared, input, &request)
                    .map_err(|e| self.fail(shared, e));
                let _ = reply.send(result);
            }
            Command::Seek(ms, request, reply) => {
                let _ = reply.send(self.seek(shared, ms, &request));
            }
        }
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
        let full = producer.slots() == 0;
        // The renderer marks the last packet consumed without rewriting the gate.
        let gate = shared.signals.gate.load(Ordering::SeqCst);
        let playing = gate & 1 != 0 && shared.signals.ended.load(Ordering::SeqCst) != (gate >> 1);
        let disconnected = playing
            && state
                .device
                .as_mut()
                .is_some_and(|d| d.ensure_running().is_err());
        let command =
            if !disconnected && (state.track.is_none() || state.drained || (full && !playing)) {
                commands.recv().ok()
            } else if full || disconnected {
                // A full ring holds 170 ms. If hardware is unavailable, retain
                // buffered audio and retry only while playback is requested.
                let delay = if disconnected {
                    Duration::from_secs(1)
                } else {
                    Duration::from_millis(16)
                };
                match commands.recv_timeout(delay) {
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
                            state.fail(&shared, error);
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
