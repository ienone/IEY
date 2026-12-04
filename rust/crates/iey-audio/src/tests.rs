use super::*;
use render::{Packet, BLOCK};
use std::{
    io::{BufRead, BufReader, Write},
    net::{TcpListener, TcpStream},
    time::{Duration, Instant},
};
use symphonia::core::audio::{Channels, SignalSpec};

fn packet(epoch: u64, first: u64, len: usize, value: f32) -> Packet {
    Packet {
        epoch,
        first,
        len,
        pcm: [[value, value]; BLOCK],
    }
}

#[test]
fn ring_discards_old_pcm_holds_paused_frames_and_silences_underrun() {
    let signals = Arc::new(Signals::default());
    let (mut producer, consumer) = RingBuffer::new(4);
    let mut renderer = Renderer::new(signals.clone(), consumer);
    producer.push(packet(1, 0, 10, 1.)).unwrap();
    signals.gate.store(3, Ordering::SeqCst);
    renderer.render(&mut [[0.; 2]; 3]);
    assert_eq!(signals.position(1, 0), 3);
    producer.push(packet(1, 10, 5, 1.)).unwrap();
    producer.push(packet(2, 48000, 3, -0.5)).unwrap();
    signals.gate.store(4, Ordering::SeqCst);
    let mut out = [[1.; 2]; 5];
    renderer.render(&mut out);
    assert_eq!(out, [[0.; 2]; 5]);
    signals.gate.store(5, Ordering::SeqCst);
    renderer.render(&mut out);
    assert_eq!(out, [[-0.5; 2], [-0.5; 2], [-0.5; 2], [0.; 2], [0.; 2]]);
    assert_eq!(signals.position(2, 0), 48003);
    producer.push(packet(2, 48003, 0, 0.)).unwrap();
    renderer.render(&mut out);
    assert_eq!(signals.ended.load(Ordering::SeqCst), 2);
}

#[test]
fn waveform_follows_consumed_pcm_before_mute_and_rejects_stale_epochs() {
    let signals = Arc::new(Signals::default());
    signals.gate.store(3, Ordering::SeqCst);
    signals.volume.store(0f32.to_bits(), Ordering::Relaxed);
    let (mut producer, consumer) = RingBuffer::new(8);
    let mut renderer = Renderer::new(signals.clone(), consumer);
    for block in 0..8 {
        let mut p = packet(1, (block * BLOCK) as u64, BLOCK, 0.);
        for (i, sample) in p.pcm.iter_mut().enumerate() {
            let value = (std::f32::consts::TAU * (block * BLOCK + i) as f32 / 8.).sin() * 0.5;
            *sample = [value, -value];
        }
        producer.push(p).unwrap();
    }
    assert!(signals.waveform().is_empty());
    let mut out = [[0.; 2]; 8 * BLOCK];
    renderer.render(&mut out);
    assert_eq!(out[959], [0.; 2]);
    let bands = signals.waveform();
    let peak = (0..bands.len()).max_by_key(|&i| bands[i]).unwrap();
    assert!(peak > bands.len() / 2 && bands[peak] > 210);
    signals.gate.store(5, Ordering::SeqCst);
    assert!(signals.waveform().is_empty());
    renderer.render(&mut out);
    assert!(signals.waveform().is_empty());
}

#[test]
fn volume_changes_ramp_to_target() {
    let signals = Arc::new(Signals::default());
    signals.gate.store(3, Ordering::SeqCst);
    signals.volume.store(0f32.to_bits(), Ordering::Relaxed);
    let (mut producer, consumer) = RingBuffer::new(1);
    producer.push(packet(1, 0, BLOCK, 1.)).unwrap();
    let mut out = [[0.; 2]; BLOCK];
    Renderer::new(signals, consumer).render(&mut out);
    assert!(out[0][0] > 0.99 && out[0][0] < 1.0);
    assert!(out.windows(2).all(|p| p[0][0] >= p[1][0]));
    assert_eq!(out[BLOCK - 1], [0.; 2]);
}

#[test]
fn resampling_preserves_rate_ratio_stereo_and_packet_continuity() {
    for rate in [22050, 44100, 48000, 96000] {
        let spec = SignalSpec::new(rate, Channels::FRONT_LEFT);
        let mono = (0..rate / 10)
            .map(|index| (index as f32 / 25.).sin() * 0.5)
            .collect::<Vec<_>>();
        let reference = native::Converter::new(spec)
            .unwrap()
            .convert(&mono)
            .unwrap();
        let mut converter = native::Converter::new(spec).unwrap();
        let split: Vec<_> = mono
            .chunks(37)
            .flat_map(|samples| converter.convert(samples).unwrap())
            .collect();
        assert!(reference.len().abs_diff(4800) <= 1);
        assert_eq!(reference, split);
        assert!(split.iter().all(|frame| frame[0] == frame[1]));
        assert!(split.iter().any(|frame| frame[0] > 0.45));
    }
}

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

fn server(serve: impl FnOnce(TcpStream) + Send + 'static) -> (String, JoinHandle<()>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}/audio", listener.local_addr().unwrap());
    (
        url,
        thread::spawn(move || {
            let (stream, _) = listener.accept().unwrap();
            let mut request = BufReader::new(&stream);
            loop {
                let mut line = String::new();
                assert!(request.read_line(&mut line).unwrap() > 0);
                if line == "\r\n" {
                    break;
                }
            }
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
    let mut source = source::HttpSource::open(&url, Arc::new(AtomicBool::new(false))).unwrap();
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
