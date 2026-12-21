use super::{AudioError, Result};
use std::{
    fs::File,
    future::Future,
    io::{self, Read, Seek, SeekFrom, Write},
    sync::Arc,
    time::Duration,
};
use symphonia::core::io::MediaSource;
use tokio::{runtime::Runtime, sync::watch};

const CACHE_LIMIT: u64 = 1024 * 1024 * 1024;

/// One selection spans URL resolution, opening the stream and all range reads.
/// A cancellation sent before the next read is retained by the watch channel.
#[derive(Clone)]
pub struct AudioRequest(watch::Sender<bool>);

impl Default for AudioRequest {
    fn default() -> Self {
        Self(watch::channel(false).0)
    }
}
impl AudioRequest {
    pub fn cancel(&self) {
        self.0.send_replace(true);
    }
    pub fn is_cancelled(&self) -> bool {
        *self.0.borrow()
    }
    pub(super) fn same_selection(&self, other: &Self) -> bool {
        self.0.same_channel(&other.0)
    }
    pub async fn cancelled(&self) {
        let mut signal = self.0.subscribe();
        let _ = signal.wait_for(|&cancelled| cancelled).await;
    }
    fn wait<T>(
        &self,
        runtime: &Runtime,
        future: impl Future<Output = reqwest::Result<T>>,
    ) -> io::Result<T> {
        runtime.block_on(async {
            tokio::select! {
                biased;
                () = self.cancelled() => Err(io::Error::other(AudioError::Cancelled)),
                value = future => value.map_err(|e| io::Error::other(e.without_url())),
            }
        })
    }
}

pub(super) struct HttpClient {
    agent: reqwest::Client,
    runtime: Runtime,
}

impl HttpClient {
    pub fn new() -> Result<Self> {
        // The synchronous decoder drives its own I/O on its worker thread.
        // Dropping the losing future interrupts a blocked connect or body read.
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()?;
        let tls = rustls::ClientConfig::builder_with_provider(Arc::new(
            rustls::crypto::ring::default_provider(),
        ))
        .with_safe_default_protocol_versions()
        .map_err(io::Error::other)?
        .with_root_certificates(rustls::RootCertStore {
            roots: webpki_roots::TLS_SERVER_ROOTS.to_vec(),
        })
        .with_no_client_auth();
        let timeout = Duration::from_secs(10);
        let agent = reqwest::Client::builder()
            .tls_backend_preconfigured(tls)
            .connect_timeout(timeout)
            .read_timeout(timeout)
            .build()
            .map_err(io::Error::other)?;
        Ok(Self { agent, runtime })
    }
}

pub(super) struct HttpSource {
    body: reqwest::Response,
    client: Arc<HttpClient>,
    url: reqwest::Url,
    request: AudioRequest,
    validator: Option<String>,
    reconnects: u8,
    cache: File,
    cached: u64,
    position: u64,
    size: Option<u64>,
    eof: bool,
}

impl HttpSource {
    pub fn open(client: Arc<HttpClient>, url: &str, request: AudioRequest) -> Result<Self> {
        let url = reqwest::Url::parse(url).map_err(|_| AudioError::InvalidUrl)?;
        if !matches!(url.scheme(), "http" | "https") || !url.has_host() {
            return Err(AudioError::InvalidUrl);
        }
        let response = request.wait(&client.runtime, async {
            client
                .agent
                .get(url.clone())
                .header("Accept-Encoding", "identity")
                .send()
                .await
        })?;
        if response.status().as_u16() != 200 {
            return Err(AudioError::Http(response.status().as_u16()));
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
            client,
            url,
            validator,
            reconnects: 0,
            body: response,
            cache: tempfile::tempfile()?,
            cached: 0,
            position: 0,
            size,
            eof: false,
            request,
        })
    }

    fn reconnect(&mut self) -> io::Result<()> {
        let mut request = self
            .client
            .agent
            .get(self.url.as_str())
            .header("Accept-Encoding", "identity")
            .header("Range", format!("bytes={}-", self.cached));
        if let Some(tag) = &self.validator {
            request = request.header("If-Range", tag);
        }
        let response = self
            .request
            .wait(&self.client.runtime, async { request.send().await })?;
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
        self.body = response;
        Ok(())
    }

    fn fill(&mut self, until: u64) -> io::Result<()> {
        self.cache.seek(SeekFrom::Start(self.cached))?;
        while self.cached < until && !self.eof {
            if self.size == Some(self.cached) {
                self.eof = true;
                break;
            }
            let read = self.request.wait(&self.client.runtime, self.body.chunk());
            let chunk = match read {
                Ok(None) if self.size.is_some_and(|n| self.cached < n) => Err(io::Error::new(
                    io::ErrorKind::UnexpectedEof,
                    "truncated HTTP audio",
                )),
                other => other,
            };
            let chunk = match chunk {
                Err(_) if self.reconnects < 3 && !self.request.is_cancelled() => {
                    self.reconnects += 1;
                    self.reconnect()?;
                    continue;
                }
                result => result?,
            };
            let Some(bytes) = chunk else {
                self.eof = true;
                self.size = Some(self.cached);
                break;
            };
            if self.cached + bytes.len() as u64 > CACHE_LIMIT {
                return Err(io::Error::other("audio exceeds 1 GiB cache limit"));
            }
            self.cache.write_all(&bytes)?;
            self.cached += bytes.len() as u64;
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
