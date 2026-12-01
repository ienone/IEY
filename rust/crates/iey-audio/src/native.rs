use crate::{render::Renderer, AudioError, Result, RATE};
use std::{ffi::c_void, ptr, slice};
use symphonia::core::audio::SignalSpec;

extern "C" {
    fn iey_output_open(
        out: *mut *mut c_void,
        user: *mut c_void,
        render: extern "C" fn(*mut c_void, *mut f32, u32),
        rate: u32,
    ) -> i32;
    fn iey_output_close(out: *mut c_void);
    fn iey_converter_open(out: *mut *mut c_void, mask: u32, from: u32, to: u32) -> i32;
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

pub(crate) struct Device {
    handle: *mut c_void,
    renderer: ptr::NonNull<Renderer>,
}
unsafe impl Send for Device {}
unsafe impl Sync for Device {}

extern "C" fn render(user: *mut c_void, output: *mut f32, frames: u32) {
    if frames == 0 {
        return;
    }
    unsafe {
        (&mut *user.cast::<Renderer>()).render(slice::from_raw_parts_mut(
            output.cast::<[f32; 2]>(),
            frames as usize,
        ));
    }
}

impl Device {
    pub fn new(renderer: Renderer) -> Result<Self> {
        let renderer = ptr::NonNull::from(Box::leak(Box::new(renderer)));
        let mut handle = ptr::null_mut();
        let result =
            unsafe { iey_output_open(&mut handle, renderer.as_ptr().cast(), render, RATE) };
        if let Err(error) = check(result) {
            unsafe {
                drop(Box::from_raw(renderer.as_ptr()));
            }
            return Err(error);
        }
        Ok(Self { handle, renderer })
    }
}

impl Drop for Device {
    fn drop(&mut self) {
        unsafe {
            iey_output_close(self.handle);
            drop(Box::from_raw(self.renderer.as_ptr()));
        }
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
        let mut capacity = (count * u64::from(RATE)).div_ceil(self.spec.rate.into()) + 8;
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
