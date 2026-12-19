//! Memory probe only: the queue belongs to this process, not to the client.
#[cfg(unix)]
fn main() -> Result<(), Box<dyn std::error::Error>> {
    use iey_audio::{DesktopAudioEngine, PlaybackState};
    use std::io::{Read, Write};
    use std::os::unix::net::UnixListener;
    use std::time::Duration;

    let mut args = std::env::args().skip(1);
    let listener = UnixListener::bind(args.next().ok_or("missing socket path")?)?;
    listener.set_nonblocking(true)?;
    let engine = DesktopAudioEngine::new()?;
    engine.set_volume(0.0)?;
    let mut tracks = args.enumerate();
    let mut advance = || -> Result<_, Box<dyn std::error::Error>> {
        let Some((index, path)) = tracks.next() else {
            return Ok(None);
        };
        if path.starts_with("http://127.0.0.1:") {
            engine.load_url(&path)?;
        } else {
            engine.load_file(&path)?;
        }
        engine.play()?;
        Ok(Some(index))
    };
    let mut current = advance()?.ok_or("missing tracks")?;
    println!("ready");
    loop {
        match engine.snapshot().state {
            PlaybackState::Ended => match advance()? {
                Some(next) => current = next,
                None => break,
            },
            PlaybackState::Failed { message } => return Err(message.into()),
            _ => {}
        }
        let mut client = match listener.accept() {
            Ok((stream, _)) => stream,
            Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                std::thread::sleep(Duration::from_millis(20));
                continue;
            }
            Err(e) => return Err(e.into()),
        };
        // macOS inherits the listener's nonblocking flag even before the client writes.
        client.set_nonblocking(false)?;
        client.set_read_timeout(Some(Duration::from_secs(1)))?;
        let mut command = [0];
        if client.read_exact(&mut command).is_err() {
            continue;
        }
        match command[0] {
            b'?' => (),
            b'p' => engine.pause()?,
            b'r' => engine.play()?,
            b'q' => break,
            _ => continue,
        }
        let snapshot = engine.snapshot();
        // Losing the UI while sending a reply must not stop playback.
        let _ = writeln!(
            client,
            "{current} {:?} {}",
            snapshot.state, snapshot.position_ms
        );
    }
    Ok(())
}

#[cfg(not(unix))]
fn main() {
    eprintln!("This probe requires Unix domain sockets.");
}
