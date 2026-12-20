use super::{native::Converter, AudioError, Result};
use symphonia::core::{
    audio::SampleBuffer,
    codecs::Decoder,
    errors::Error,
    formats::{FormatReader, SeekMode, SeekTo, Track as AudioTrack},
    io::{MediaSource, MediaSourceStream},
    probe::Hint,
    units::TimeBase,
};

pub(crate) struct Track {
    format: Box<dyn FormatReader>,
    decoder: Box<dyn Decoder>,
    id: u32,
    clock: TimeBase,
    start: u64,
    skip_to: u64,
    converter: Option<Converter>,
    pub duration_ms: Option<u64>,
}

// Containers may list a video stream first. Use the same playable audio
// track and time base for the library index and the decoder.
pub(super) fn audio_track(
    format: &dyn FormatReader,
) -> Result<(&AudioTrack, TimeBase, Option<u64>)> {
    let codecs = symphonia::default::get_codecs();
    let supported = |t: &&AudioTrack| codecs.get_codec(t.codec_params.codec).is_some();
    let track = format
        .default_track()
        .filter(supported)
        .or_else(|| format.tracks().iter().find(supported))
        .ok_or_else(|| AudioError::Media("no audio track".into()))?;
    let params = &track.codec_params;
    let clock = params
        .time_base
        .or_else(|| {
            params
                .sample_rate
                .filter(|rate| *rate != 0)
                .map(|rate| TimeBase::new(1, rate))
        })
        .ok_or_else(|| AudioError::Media("missing track time base".into()))?;
    if clock.numer == 0 || clock.denom == 0 {
        return Err(AudioError::Media("invalid track time base".into()));
    }
    let duration_ms = params.n_frames.map(|ts| {
        (u128::from(ts) * u128::from(clock.numer) * 1000 / u128::from(clock.denom))
            .min(u64::MAX.into()) as u64
    });
    Ok((track, clock, duration_ms))
}

impl Track {
    pub fn open(source: Box<dyn MediaSource>) -> Result<Self> {
        let stream = MediaSourceStream::new(source, Default::default());
        let format = symphonia::default::get_probe()
            .format(
                &Hint::new(),
                stream,
                &Default::default(),
                &Default::default(),
            )?
            .format;
        let (track, clock, duration_ms) = audio_track(format.as_ref())?;
        let params = &track.codec_params;
        let decoder = symphonia::default::get_codecs().make(params, &Default::default())?;
        Ok(Self {
            id: track.id,
            start: params.start_ts,
            skip_to: 0,
            clock,
            duration_ms,
            decoder,
            format,
            converter: None,
        })
    }

    pub fn seek(&mut self, ms: u64) -> Result<()> {
        let ts = (u128::from(ms) * u128::from(self.clock.denom)
            / (1000 * u128::from(self.clock.numer)))
        .try_into()
        .ok()
        .and_then(|ts| self.start.checked_add(ts))
        .ok_or(AudioError::InvalidSeek)?;
        self.format.seek(
            SeekMode::Accurate,
            SeekTo::TimeStamp {
                ts,
                track_id: self.id,
            },
        )?;
        self.decoder.reset();
        self.converter = None;
        self.skip_to = ts;
        Ok(())
    }

    pub fn next_pcm(&mut self) -> Result<Option<Vec<[f32; 2]>>> {
        loop {
            let packet = match self.format.next_packet() {
                Err(Error::IoError(e)) if e.kind() == std::io::ErrorKind::UnexpectedEof => {
                    return Ok(None)
                }
                result => result?,
            };
            if packet.track_id() != self.id {
                continue;
            }
            let audio = self.decoder.decode(&packet)?;
            let spec = *audio.spec();
            if self.converter.as_ref().is_none_or(|c| c.spec != spec) {
                self.converter = Some(Converter::new(spec)?);
            }
            let skip = (u128::from(self.skip_to.saturating_sub(packet.ts()))
                * u128::from(self.clock.numer)
                * u128::from(spec.rate))
            .div_ceil(self.clock.denom.into());
            if skip >= audio.frames() as u128 {
                continue;
            }
            let mut samples = SampleBuffer::<f32>::new(audio.capacity() as u64, spec);
            samples.copy_interleaved_ref(audio);
            let pcm = self
                .converter
                .as_mut()
                .unwrap()
                .convert(&samples.samples()[skip as usize * spec.channels.count()..])?;
            if pcm.is_empty() {
                continue;
            }
            return Ok(Some(pcm));
        }
    }
}
