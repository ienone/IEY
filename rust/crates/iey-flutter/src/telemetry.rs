use crate::PLAYER;
use iey_audio::{PlaybackState, BINS};

// Slider events update atomics on the existing device. Never open a device
// here: these two entry points run on the Flutter UI isolate.
#[no_mangle]
pub extern "C" fn iey_set_volume(level: f32) -> bool {
    PLAYER.get().is_some_and(|p| p.set_volume(level).is_ok())
}

#[no_mangle]
pub extern "C" fn iey_set_eq(
    low: i8,
    bass: i8,
    mid: i8,
    high: i8,
    treble: i8,
    balance: i8,
) -> bool {
    PLAYER.get().is_some_and(|p| {
        p.set_equalizer([low, bass, mid, high, treble], balance)
            .is_ok()
    })
}

/// # Safety
/// A non-null output must be writable for capacity bytes. Never retained.
#[no_mangle]
pub unsafe extern "C" fn iey_spectrum(out: *mut u8, capacity: usize) -> usize {
    if out.is_null() || capacity < BINS {
        return 0;
    }
    let Some(frame) = PLAYER.get().and_then(|p| p.waveform_frame()) else {
        return 0;
    };
    out.copy_from_nonoverlapping(frame.as_ptr(), BINS);
    BINS
}

// Passed by value. Zero state means no engine, negative duration means unknown.
#[derive(Default)]
#[repr(C)]
pub struct Clock {
    position: u64,
    duration: i64,
    state: u64,
}

#[no_mangle]
pub extern "C" fn iey_clock() -> Clock {
    std::panic::catch_unwind(|| {
        let Some(player) = PLAYER.get() else {
            return Clock::default();
        };
        let s = player.snapshot();
        Clock {
            position: s.position_ms,
            duration: s.duration_ms.map_or(-1, |v| v as i64),
            state: match s.state {
                PlaybackState::Playing => 2,
                PlaybackState::Ended => 3,
                PlaybackState::Failed { .. } => 4,
                _ => 1,
            },
        }
    })
    .unwrap_or_default()
}

#[test]
fn invalid_buffers_are_ignored() {
    let mut bytes = [9; BINS - 1];
    unsafe {
        assert_eq!(iey_spectrum(std::ptr::null_mut(), BINS), 0);
        assert_eq!(iey_spectrum(bytes.as_mut_ptr(), bytes.len()), 0);
    }
    assert_eq!(bytes, [9; BINS - 1]);
    assert_eq!(std::mem::size_of::<Clock>(), 24);
}
