use super::*;
use std::{
    io::{BufRead, BufReader, Write},
    net::{TcpListener, TcpStream},
    time::{Duration, Instant},
};

fn wav(frames: u32) -> Vec<u8> {
    let data_size = frames * 2;
    let mut bytes = Vec::new();
    bytes.extend(b"RIFF");
    bytes.extend((36 + data_size).to_le_bytes());
    bytes.extend(b"WAVEfmt ");
    bytes.extend(16u32.to_le_bytes());
    bytes.extend(1u16.to_le_bytes());
    bytes.extend(1u16.to_le_bytes());
    bytes.extend(RATE.to_le_bytes());
    bytes.extend((RATE * 2).to_le_bytes());
    bytes.extend(2u16.to_le_bytes());
    bytes.extend(16u16.to_le_bytes());
    bytes.extend(b"data");
    bytes.extend(data_size.to_le_bytes());
    for index in 0..frames {
        bytes.extend(
            (if index < frames / 2 {
                16384i16
            } else {
                -16384i16
            })
            .to_le_bytes(),
        );
    }
    bytes
}

fn read_headers(stream: &TcpStream) {
    let mut request = BufReader::new(stream);
    let mut line = String::new();
    loop {
        line.clear();
        assert_ne!(request.read_line(&mut line).unwrap(), 0);
        if line == "\r\n" {
            return;
        }
    }
}

fn server(serve: impl FnOnce(TcpStream) + Send + 'static) -> (String, JoinHandle<()>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}/audio", listener.local_addr().unwrap());
    (
        url,
        thread::spawn(move || {
            let (stream, _) = listener.accept().unwrap();
            read_headers(&stream);
            serve(stream);
        }),
    )
}

#[test]
fn streaming_load_play_pause_seek_replay_and_failure_without_device() {
    let data = wav(RATE * 2);
    let (release, wait) = mpsc::channel();
    let (url, server) = server(move |mut stream| {
        write!(
            stream,
            "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
            data.len()
        )
        .unwrap();
        stream.write_all(&data[..65536]).unwrap();
        wait.recv_timeout(Duration::from_secs(4))
            .expect("load_url waited for entire file");
        stream.write_all(&data[65536..]).unwrap();
    });
    let (engine, mut renderer) = DesktopAudioEngine::pipeline().unwrap();
    assert_eq!(engine.snapshot().state, PlaybackState::Idle);
    assert!(engine.play().is_err());
    assert!(engine.set_volume(f32::NAN).is_err());
    engine.load_url(&url).unwrap();
    release.send(()).unwrap();
    assert_eq!(
        engine.snapshot(),
        PlaybackSnapshot {
            state: PlaybackState::Ready,
            position_ms: 0,
            duration_ms: Some(2000)
        }
    );
    engine.play().unwrap();
    let mut out = [[0.; 2]; 480];
    let deadline = Instant::now() + Duration::from_secs(3);
    while engine.snapshot().position_ms < 10 {
        assert!(Instant::now() < deadline);
        renderer.render(&mut out);
        thread::yield_now();
    }
    assert!(out.iter().any(|frame| frame[0] > 0.));
    engine.pause().unwrap();
    let paused = engine.snapshot();
    renderer.render(&mut out);
    assert_eq!(out, [[0.; 2]; 480]);
    assert_eq!(engine.snapshot(), paused);
    assert!(engine.seek_ms(2001).is_err());
    assert_eq!(engine.snapshot(), paused);
    engine.seek_ms(1500).unwrap();
    assert_eq!(engine.snapshot().position_ms, 1500);
    assert_eq!(engine.snapshot().state, PlaybackState::Paused);
    engine.play().unwrap();
    while engine.snapshot().state != PlaybackState::Ended {
        assert!(Instant::now() < deadline);
        renderer.render(&mut out);
        assert!(out.iter().all(|frame| frame[0] <= 0.));
        thread::yield_now();
    }
    assert_eq!(engine.snapshot().position_ms, 2000);
    engine.seek_ms(0).unwrap();
    engine.play().unwrap();
    while engine.snapshot().position_ms == 0 {
        assert!(Instant::now() < deadline);
        renderer.render(&mut out);
        thread::yield_now();
    }
    assert!(out.iter().any(|frame| frame[0] > 0.));
    assert!(engine.load_url("file:///invalid").is_err());
    assert!(matches!(
        engine.snapshot().state,
        PlaybackState::Failed { .. }
    ));
    assert!(engine.play().is_err());
    server.join().unwrap();
}

#[test]
fn http_failure_does_not_become_successful_eof() {
    let (url, server) = server(|mut stream| {
        stream
            .write_all(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n")
            .unwrap();
    });
    let (engine, _renderer) = DesktopAudioEngine::pipeline().unwrap();
    assert!(engine
        .load_url(&url)
        .unwrap_err()
        .to_string()
        .contains("403"));
    server.join().unwrap();
}

#[test]
fn interrupted_response_resumes_from_cached_byte() {
    use std::io::Read;
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}/song", listener.local_addr().unwrap());
    let serving = thread::spawn(move || {
        for part in 0..2 {
            let (mut socket, _) = listener.accept().unwrap();
            let headers: Vec<_> = BufReader::new(&socket)
                .lines()
                .map(|line| line.unwrap())
                .take_while(|line| !line.is_empty())
                .collect();
            if part == 0 {
                socket
                    .write_all(
                        b"HTTP/1.1 200 OK\r\nContent-Length: 12\r\nConnection: close\r\n\r\nhello ",
                    )
                    .unwrap();
            } else {
                assert!(headers
                    .iter()
                    .any(|h| h.to_lowercase() == "range: bytes=6-"));
                socket.write_all(b"HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 6-11/12\r\nContent-Length: 6\r\n\r\nworld!").unwrap();
            }
        }
    });
    let mut source = source::HttpSource::open(
        Arc::new(source::HttpClient::new().unwrap()),
        &url,
        AudioRequest::default(),
    )
    .unwrap();
    let mut bytes = Vec::new();
    source.read_to_end(&mut bytes).unwrap();
    assert_eq!(bytes, b"hello world!");
    serving.join().unwrap();
}

#[test]
fn local_file_metadata_decode_and_seek_are_independent_of_http() {
    let mut file = tempfile::NamedTempFile::new().unwrap();
    file.write_all(&wav(RATE * 2)).unwrap();
    let path = file.path().to_str().unwrap();
    assert_eq!(local_tags(path).unwrap().duration_ms, 2000);
    let (engine, _renderer) = DesktopAudioEngine::pipeline().unwrap();
    assert!(engine.load_url(path).is_err());
    engine.load_file(path).unwrap();
    assert_eq!(engine.snapshot().duration_ms, Some(2000));
    engine.seek_ms(500).unwrap();
    engine.play().unwrap();
}

#[test]
fn selecting_a_file_interrupts_a_pending_http_response_or_body() {
    let dir = tempfile::tempdir().unwrap();
    let file = dir.path().join("selected.wav");
    std::fs::write(&file, wav(RATE * 2)).unwrap();
    for send_headers in [false, true] {
        let (started, ready) = mpsc::channel();
        let (finish, release) = mpsc::channel();
        let (url, server) = server(move |mut socket| {
            if send_headers {
                socket
                    .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 8192\r\n\r\nRIFF")
                    .unwrap();
            }
            started.send(()).unwrap();
            // Keep the request open until the replacement is already ready.
            release
                .recv_timeout(Duration::from_secs(4))
                .expect("old request blocked next selection");
        });
        let (engine, _renderer) = DesktopAudioEngine::pipeline().unwrap();
        let engine = Arc::new(engine);
        let pending = engine.clone();
        let first = thread::spawn(move || pending.load_url(&url));
        ready.recv_timeout(Duration::from_secs(4)).unwrap();
        engine.load_file(file.to_str().unwrap()).unwrap();
        assert_eq!(engine.snapshot().state, PlaybackState::Ready);
        assert_eq!(engine.snapshot().duration_ms, Some(2000));
        assert!(matches!(first.join().unwrap(), Err(AudioError::Cancelled)));
        finish.send(()).unwrap();
        server.join().unwrap();
    }
}

#[test]
fn an_already_cancelled_stream_cannot_reset_the_current_track() {
    let (engine, _renderer) = DesktopAudioEngine::pipeline().unwrap();
    let token = AudioRequest::default();
    token.cancel();
    let before = engine.snapshot();
    assert!(matches!(
        engine.load_stream("invalid", token),
        Err(AudioError::Cancelled)
    ));
    assert_eq!(engine.snapshot(), before);
}

#[test]
fn stale_file_and_seek_commands_leave_the_new_selection_playing() {
    let mut file = tempfile::NamedTempFile::new().unwrap();
    file.write_all(&wav(RATE * 2)).unwrap();
    let (engine, _renderer) = DesktopAudioEngine::pipeline().unwrap();
    let old = AudioRequest::default();
    let current = AudioRequest::default();
    let path = file.path().to_str().unwrap();
    engine.load_file_with_request(path, old.clone()).unwrap();
    engine
        .load_file_with_request(path, current.clone())
        .unwrap();
    engine.play().unwrap();
    let before = engine.snapshot();
    assert!(matches!(
        engine.load_file_with_request("missing", old.clone()),
        Err(AudioError::Cancelled)
    ));
    // Simulate a sender preempted between replace_request and channel send.
    assert!(matches!(
        engine.request(|reply| Command::Load(Input::File("missing".into()), old.clone(), reply)),
        Err(AudioError::Cancelled)
    ));
    assert!(matches!(
        engine.seek_with_request(500, old),
        Err(AudioError::Cancelled)
    ));
    assert!(!current.is_cancelled());
    assert_eq!(engine.snapshot(), before);
    engine.seek_with_request(500, current).unwrap();
    assert_eq!(engine.snapshot().position_ms, 500);
}

#[test]
fn cancelling_a_stalled_stream_does_not_publish_failure() {
    let (started, ready) = mpsc::channel();
    let (finish, release) = mpsc::channel();
    let (url, serving) = server(move |_socket| {
        started.send(()).unwrap();
        release.recv_timeout(Duration::from_secs(4)).unwrap();
    });
    let (engine, _renderer) = DesktopAudioEngine::pipeline().unwrap();
    let request = AudioRequest::default();
    thread::scope(|scope| {
        let pending = scope.spawn(|| engine.load_stream(&url, request.clone()));
        ready.recv_timeout(Duration::from_secs(4)).unwrap();
        request.cancel();
        assert!(matches!(
            pending.join().unwrap(),
            Err(AudioError::Cancelled)
        ));
        assert_eq!(engine.snapshot().state, PlaybackState::Idle);
    });
    finish.send(()).unwrap();
    serving.join().unwrap();
}

#[test]
fn consecutive_streams_reuse_a_keep_alive_connection() {
    let (url, serving) = server(move |mut socket| {
        socket
            .set_read_timeout(Some(Duration::from_secs(4)))
            .unwrap();
        for ms in [40, 60] {
            if ms == 60 {
                read_headers(&socket);
            }
            let bytes = wav(RATE * ms / 1000);
            write!(
                socket,
                "HTTP/1.1 200 OK\r\nContent-Length: {}\r\n\r\n",
                bytes.len()
            )
            .unwrap();
            socket.write_all(&bytes).unwrap();
        }
    });
    let (engine, _renderer) = DesktopAudioEngine::pipeline().unwrap();
    for duration in [40, 60] {
        engine.load_url(&url).unwrap();
        assert_eq!(engine.snapshot().duration_ms, Some(duration));
    }
    serving.join().unwrap();
}
