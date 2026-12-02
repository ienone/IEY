use crate::{AudioError, Result};
use std::{
    fs::File,
    io::{self, Read, Seek, SeekFrom, Write},
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc,
    },
    time::Duration,
};
use symphonia::core::io::MediaSource;

const CACHE_LIMIT: u64 = 1024 * 1024 * 1024;

pub(crate) struct HttpSource {
    body: ureq::BodyReader<'static>,
    agent: ureq::Agent,
    url: url::Url,
    validator: Option<String>,
    reconnects: u8,
    cache: File,
    cached: u64,
    position: u64,
    size: Option<u64>,
    eof: bool,
    stop: Arc<AtomicBool>,
}

impl HttpSource {
    pub fn open(url: &str, stop: Arc<AtomicBool>) -> Result<Self> {
        let url = url::Url::parse(url).map_err(|_| AudioError::InvalidUrl)?;
        if !matches!(url.scheme(), "http" | "https") || !url.has_host() {
            return Err(AudioError::InvalidUrl);
        }
        let timeout = Some(Duration::from_secs(10));
        let agent = ureq::Agent::new_with_config(
            ureq::Agent::config_builder()
                .timeout_connect(timeout)
                .timeout_resolve(timeout)
                .timeout_recv_response(timeout)
                .timeout_per_read(timeout)
                .timeout_per_write(timeout)
                .build(),
        );
        let response = agent
            .get(url.as_str())
            .header("Accept-Encoding", "identity")
            .call()
            .map_err(|e| AudioError::Media(e.to_string()))?;
        if response.status().as_u16() != 200 {
            return Err(AudioError::Media(format!(
                "audio HTTP {}",
                response.status()
            )));
        }
        let size = response
            .headers()
            .get("content-length")
            .map(|v| {
                v.to_str()
                    .ok()
                    .and_then(|s| s.parse::<u64>().ok())
                    .ok_or_else(|| AudioError::Media("invalid Content-Length".into()))
            })
            .transpose()?;
        if size.is_some_and(|len| len > CACHE_LIMIT) {
            return Err(AudioError::Media("audio exceeds 1 GiB cache limit".into()));
        }
        let validator = response
            .headers()
            .get("etag")
            .and_then(|v| v.to_str().ok())
            .filter(|v| !v.starts_with("W/"))
            .or_else(|| {
                response
                    .headers()
                    .get("last-modified")
                    .and_then(|v| v.to_str().ok())
            })
            .map(str::to_owned);
        Ok(Self {
            agent,
            url,
            validator,
            reconnects: 0,
            body: response.into_body().into_reader(),
            cache: tempfile::tempfile()?,
            cached: 0,
            position: 0,
            size,
            eof: false,
            stop,
        })
    }

    fn reconnect(&mut self) -> io::Result<()> {
        let mut request = self
            .agent
            .get(self.url.as_str())
            .header("Accept-Encoding", "identity")
            .header("Range", format!("bytes={}-", self.cached));
        if let Some(tag) = &self.validator {
            request = request.header("If-Range", tag);
        }
        let response = request.call().map_err(io::Error::other)?;
        let range = response
            .headers()
            .get("content-range")
            .and_then(|v| v.to_str().ok())
            .and_then(|v| v.strip_prefix("bytes "))
            .and_then(|v| v.split_once('/'));
        let valid = range.is_some_and(|(span, total)| {
            let bounds = span.split_once('-').and_then(|(start, end)| {
                Some((start.parse::<u64>().ok()?, end.parse::<u64>().ok()?))
            });
            let total = total.parse::<u64>().ok();
            bounds.is_some_and(|(start, end)| {
                start == self.cached
                    && end >= start
                    && total.is_some_and(|n| end < n && n <= CACHE_LIMIT)
            }) && self.size.is_none_or(|size| Some(size) == total)
        });
        if response.status().as_u16() != 206 || !valid {
            return Err(io::Error::other("cannot resume HTTP audio range"));
        }
        self.body = response.into_body().into_reader();
        Ok(())
    }

    fn fill(&mut self, until: u64) -> io::Result<()> {
        self.cache.seek(SeekFrom::Start(self.cached))?;
        let mut block = [0; 32768];
        while self.cached < until && !self.eof {
            if self.size == Some(self.cached) {
                self.eof = true;
                break;
            }
            if self.stop.load(Ordering::Relaxed) {
                return Err(io::Error::other("playback closed"));
            }
            let requested = (until - self.cached).min(block.len() as u64) as usize;
            let read = self.body.read(&mut block[..requested]);
            let count = match read {
                Ok(0) if self.size.is_some_and(|n| self.cached < n) => Err(io::Error::new(
                    io::ErrorKind::UnexpectedEof,
                    "truncated HTTP audio",
                )),
                other => other,
            };
            let count = match count {
                Err(_) if self.reconnects < 3 && !self.stop.load(Ordering::Relaxed) => {
                    self.reconnects += 1;
                    self.reconnect()?;
                    continue;
                }
                result => result?,
            };
            if count == 0 {
                self.eof = true;
                self.size = Some(self.cached);
                break;
            }
            if self.cached + count as u64 > CACHE_LIMIT {
                return Err(io::Error::other("audio exceeds 1 GiB cache limit"));
            }
            self.cache.write_all(&block[..count])?;
            self.cached += count as u64;
        }
        Ok(())
    }
}

impl Read for HttpSource {
    fn read(&mut self, output: &mut [u8]) -> io::Result<usize> {
        if output.is_empty() || self.size.is_some_and(|size| self.position >= size) {
            return Ok(0);
        }
        if self.cached <= self.position {
            self.fill(self.position.saturating_add(output.len().min(32768) as u64))?;
        }
        self.cache.seek(SeekFrom::Start(self.position))?;
        let count = self.cache.read(output)?;
        self.position += count as u64;
        Ok(count)
    }
}
impl Seek for HttpSource {
    fn seek(&mut self, from: SeekFrom) -> io::Result<u64> {
        let target = match from {
            SeekFrom::Start(pos) => Some(pos),
            SeekFrom::Current(delta) => self.position.checked_add_signed(delta),
            SeekFrom::End(delta) => self
                .size
                .ok_or_else(|| io::Error::new(io::ErrorKind::Unsupported, "unknown stream length"))?
                .checked_add_signed(delta),
        };
        self.position = target
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "invalid audio offset"))?;
        Ok(self.position)
    }
}
impl MediaSource for HttpSource {
    fn is_seekable(&self) -> bool {
        true
    }
    fn byte_len(&self) -> Option<u64> {
        self.size
    }
}
