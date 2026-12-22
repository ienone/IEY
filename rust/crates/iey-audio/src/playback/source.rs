use super::{AudioError, Result};
use std::{
    fs::File,
    future::Future,
    io::{self, Read, Seek, SeekFrom, Write},
    ops::Range,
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
    runtime: Arc<Runtime>,
}

impl HttpClient {
    pub fn new(runtime: Arc<Runtime>) -> Result<Self> {
        // Use the application's I/O driver, but keep range requests and
        // their timeouts independent from the authenticated API client.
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
    validator: Option<(&'static str, String)>,
    reconnects: u8,
    cache: File,
    // A seek can leave holes in the temporary file. Only spans actually
    // received from this resource may be read back by the decoder.
    spans: Vec<Range<u64>>,
    cursor: u64,
    response_end: Option<u64>,
    seek_threshold: u64,
    position: u64,
    size: Option<u64>,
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
            .filter(|v| v.len() >= 2 && v.starts_with('"') && v.ends_with('"'))
            .map(|v| ("etag", v.to_owned()))
            .or_else(|| {
                response
                    .headers()
                    .get("last-modified")
                    .and_then(|v| v.to_str().ok())
                    .map(|v| ("last-modified", v.to_owned()))
            });
        let seek_threshold = match response
            .headers()
            .get("accept-ranges")
            .map(|v| v.as_bytes())
        {
            Some(b"none") => u64::MAX,
            // Container parsers routinely skip small headers or metadata.
            Some(b"bytes") => 64 * 1024,
            _ => 256 * 1024,
        };
        Ok(Self {
            client,
            url,
            validator,
            reconnects: 0,
            body: response,
            cache: tempfile::tempfile()?,
            spans: Vec::new(),
            cursor: 0,
            response_end: size,
            seek_threshold,
            position: 0,
            size,
            request,
        })
    }

    fn range(&mut self, offset: u64) -> io::Result<()> {
        let mut request = self
            .client
            .agent
            .get(self.url.clone())
            .header("Accept-Encoding", "identity")
            .header("Range", format!("bytes={offset}-"));
        if let Some((_, tag)) = &self.validator {
            request = request.header("If-Range", tag);
        }
        let response = self
            .request
            .wait(&self.client.runtime, async { request.send().await })?;
        if response.status() == 200 {
            return self.fallback_to_full(offset, response);
        }
        let (start, end, total) =
            content_range(&response).ok_or_else(|| io::Error::other("invalid HTTP audio range"))?;
        if response.status() != 206
            || start != offset
            || end < start
            || end >= total
            || total > CACHE_LIMIT
            || self.size.is_some_and(|n| n != total)
            || response
                .content_length()
                .is_some_and(|n| n != end - start + 1)
            || self.validator.as_ref().is_some_and(|(name, tag)| {
                response
                    .headers()
                    .get(*name)
                    .is_some_and(|value| value != tag)
            })
        {
            return Err(io::Error::other("inconsistent HTTP audio range"));
        }
        self.cursor = start;
        self.response_end = Some(end + 1);
        self.size = Some(total);
        self.body = response;
        Ok(())
    }

    fn fallback_to_full(&mut self, offset: u64, response: reqwest::Response) -> io::Result<()> {
        // Keep the original stream only when it can still reach the target.
        // A reconnect at the current cursor means that stream already failed.
        if offset > self.cursor && self.response_end.is_none_or(|end| offset < end) {
            self.seek_threshold = u64::MAX;
            return Ok(());
        }

        // A 200 in response to If-Range may indicate a different recording.
        let size = response.content_length().or(self.size);
        if size.is_some_and(|n| n > CACHE_LIMIT)
            || self.size.is_some() && size != self.size
            || self.validator.as_ref().is_some_and(|(name, tag)| {
                response
                    .headers()
                    .get(*name)
                    .is_none_or(|value| value != tag)
            })
        {
            return Err(io::Error::other("inconsistent full audio response"));
        }
        // A full response starts at byte zero, even after a partial 206.
        // Invalidate sparse spans so reads cannot mix the two responses.
        self.spans.clear();
        self.cursor = 0;
        self.size = size;
        self.response_end = size;
        self.seek_threshold = u64::MAX;
        self.body = response;
        Ok(())
    }

    fn cache_chunk(&mut self, bytes: &[u8]) -> io::Result<()> {
        let end = self.cursor + bytes.len() as u64;
        if end > self.response_end.unwrap_or(CACHE_LIMIT) {
            return Err(io::Error::other("audio exceeds response bounds"));
        }
        self.cache.seek(SeekFrom::Start(self.cursor))?;
        self.cache.write_all(bytes)?;
        let i = self.spans.partition_point(|s| s.end < self.cursor);
        let j = self.spans.partition_point(|s| s.start <= end);
        if i == j {
            self.spans.insert(i, self.cursor..end);
        } else {
            self.spans[i] = self.spans[i].start.min(self.cursor)..self.spans[j - 1].end.max(end);
            self.spans.drain(i + 1..j);
        }
        self.cursor = end;
        // Replaying the same prefix after a 200 must not renew the retry budget.
        if self.cursor > self.position {
            self.reconnects = 0;
        }
        Ok(())
    }

    fn fill(&mut self) -> io::Result<()> {
        if self.position < self.cursor || self.position - self.cursor > self.seek_threshold {
            self.range(self.position)?;
        }
        while self.cursor <= self.position && self.size.is_none_or(|n| self.cursor < n) {
            if self.response_end == Some(self.cursor) {
                self.range(self.cursor)?;
            }
            let chunk = self.request.wait(&self.client.runtime, self.body.chunk());
            let error = match chunk {
                Ok(Some(bytes)) => {
                    self.cache_chunk(&bytes)?;
                    continue;
                }
                Ok(None) if self.response_end.is_none() => {
                    self.size = Some(self.cursor);
                    break;
                }
                Ok(None) => io::Error::new(io::ErrorKind::UnexpectedEof, "truncated HTTP audio"),
                Err(error) => error,
            };
            self.resume(error)?;
        }
        Ok(())
    }

    fn resume(&mut self, mut error: io::Error) -> io::Result<()> {
        // A socket may fail before any response headers arrive. Count these
        // failures against the same budget as truncated bodies, until progress.
        while self.reconnects < 3 && !self.request.is_cancelled() {
            self.reconnects += 1;
            match self.range(self.cursor) {
                Ok(()) => return Ok(()),
                Err(e) if e.get_ref().is_some_and(|e| e.is::<reqwest::Error>()) => error = e,
                Err(e) => return Err(e),
            }
        }
        Err(error)
    }

    fn available(&self) -> usize {
        let i = self.spans.partition_point(|s| s.end <= self.position);
        self.spans
            .get(i)
            .filter(|s| s.contains(&self.position))
            .map_or(0, |s| (s.end - self.position) as usize)
    }
}

fn content_range(response: &reqwest::Response) -> Option<(u64, u64, u64)> {
    let value = response.headers().get("content-range")?.to_str().ok()?;
    let (span, total) = value.strip_prefix("bytes ")?.split_once('/')?;
    let (start, end) = span.split_once('-')?;
    Some((start.parse().ok()?, end.parse().ok()?, total.parse().ok()?))
}

impl Read for HttpSource {
    fn read(&mut self, output: &mut [u8]) -> io::Result<usize> {
        if output.is_empty() || self.size.is_some_and(|size| self.position >= size) {
            return Ok(0);
        }
        let mut available = self.available();
        if available == 0 {
            self.fill()?;
            available = self.available();
        }
        let count = output.len().min(available);
        self.cache.seek(SeekFrom::Start(self.position))?;
        self.cache.read_exact(&mut output[..count])?;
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
