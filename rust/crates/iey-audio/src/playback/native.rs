use super::{render::Renderer, AudioError, Command, Result, SyncSender, RATE};
use std::{
    ffi::c_void,
    panic::{catch_unwind, AssertUnwindSafe},
    ptr, slice,
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc,
    },
};
use symphonia::core::audio::SignalSpec;

extern "C" {
    fn iey_output_open(
        out: *mut *mut c_void,
        user: *mut c_void,
        render: extern "C" fn(*mut c_void, *mut f32, u32),
        listener: *const c_void,
        stopped: extern "C" fn(*const c_void),
        rate: u32,
    ) -> i32;
    fn iey_output_close(out: *mut c_void);
    fn iey_converter_open(out: *mut *mut c_void, mask: u32, from: u32, to: u32) -> i32;
    fn iey_converter_output_frames(converter: *const c_void, input: u64, output: *mut u64) -> i32;
    fn iey_convert(
        converter: *mut c_void,
        input: *const f32,
        frames: *mut u64,
        out: *mut f32,
        count: *mut u64,
    ) -> i32;
    fn iey_converter_close(converter: *mut c_void);
}

fn check(code: i32) -> Result<()> {
    if code == 0 {
        Ok(())
    } else {
        Err(AudioError::Native(code))
    }
}

// Only the decoder owns a device. Its callbacks borrow separate, stable
// allocations, which remain live until ma_device_uninit joins the callbacks.
pub(super) struct Device {
    handle: *mut c_void,
    renderer: ptr::NonNull<Renderer>,
    listener: Arc<Listener>,
}

struct Listener {
    stopped: AtomicBool,
    commands: SyncSender<Command>,
}

extern "C" fn stopped(listener: *const c_void) {
    let _ = catch_unwind(|| {
        // Device retains the Arc until close has joined all callbacks.
        if let Some(listener) = unsafe { listener.cast::<Listener>().as_ref() } {
            listener.stopped.store(true, Ordering::Release);
            let _ = listener.commands.try_send(Command::Wake);
        }
    });
}

extern "C" fn render(user: *mut c_void, output: *mut f32, frames: u32) {
    if frames == 0 || output.is_null() {
        return;
    }
    let output = unsafe { slice::from_raw_parts_mut(output.cast::<[f32; 2]>(), frames as usize) };
    let Some(renderer) = (unsafe { user.cast::<Renderer>().as_mut() }) else {
        output.fill([0.; 2]);
        return;
    };
    render_or_silence(output, |buffer| renderer.render(buffer));
}

fn render_or_silence(output: &mut [[f32; 2]], write: impl FnOnce(&mut [[f32; 2]])) {
    if catch_unwind(AssertUnwindSafe(|| write(output))).is_err() {
        output.fill([0.; 2]);
    }
}

impl Device {
    pub(super) fn new(renderer: Box<Renderer>, commands: SyncSender<Command>) -> Result<Self> {
        let mut device = Self {
            handle: ptr::null_mut(),
            renderer: ptr::NonNull::from(Box::leak(renderer)),
            listener: Arc::new(Listener {
                stopped: AtomicBool::new(false),
                commands,
            }),
        };
        device.open()?;
        Ok(device)
    }

    fn open(&mut self) -> Result<()> {
        self.listener.stopped.store(false, Ordering::Release);
        unsafe {
            check(iey_output_open(
                &mut self.handle,
                self.renderer.as_ptr().cast(),
                render,
                Arc::as_ptr(&self.listener).cast(),
                stopped,
                RATE,
            ))
        }
    }

    fn close(&mut self) {
        if !self.handle.is_null() {
            unsafe { iey_output_close(self.handle) };
            self.handle = ptr::null_mut();
        }
    }

    // Automatic rerouting does not emit 'stopped'. A real stop is recovered
    // on the decoder thread without rebuilding the renderer or the queue.
    pub(super) fn ensure_running(&mut self) -> Result<()> {
        if self.handle.is_null() || self.listener.stopped.load(Ordering::Acquire) {
            self.close();
            self.open()?;
        }
        Ok(())
    }
}

impl Drop for Device {
    fn drop(&mut self) {
        self.close();
        unsafe { drop(Box::from_raw(self.renderer.as_ptr())) };
    }
}

pub(crate) struct Converter {
    handle: *mut c_void,
    pub spec: SignalSpec,
}
impl Converter {
    pub fn new(spec: SignalSpec) -> Result<Self> {
        if !(1000..=768000).contains(&spec.rate) || spec.channels.is_empty() {
            return Err(AudioError::Media("unsupported PCM layout or rate".into()));
        }
        let mut handle = ptr::null_mut();
        unsafe {
            check(iey_converter_open(
                &mut handle,
                spec.channels.bits(),
                spec.rate,
                RATE,
            ))?;
        }
        Ok(Self { handle, spec })
    }
    pub fn convert(&mut self, samples: &[f32]) -> Result<Vec<[f32; 2]>> {
        let count = (samples.len() / self.spec.channels.count()) as u64;
        let mut available = count;
        let mut capacity = 0;
        unsafe {
            check(iey_converter_output_frames(
                self.handle,
                count,
                &mut capacity,
            ))?
        };
        // Downsampling can leave input after the last complete output frame.
        // Let miniaudio consume that tail for the next packet before it stops.
        if self.spec.rate > RATE {
            capacity += 1;
        }
        let mut out = vec![[0.; 2]; capacity as usize];
        unsafe {
            check(iey_convert(
                self.handle,
                samples.as_ptr(),
                &mut available,
                out.as_mut_ptr().cast(),
                &mut capacity,
            ))?;
        }
        if available != count {
            return Err(AudioError::Media("incomplete PCM conversion".into()));
        }
        out.truncate(capacity as usize);
        Ok(out)
    }
}
impl Drop for Converter {
    fn drop(&mut self) {
        unsafe { iey_converter_close(self.handle) };
    }
}
