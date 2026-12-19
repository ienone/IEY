// The JVM owns playback. The MediaPlayer bridge runs in the same application process.
use std::ffi::c_char;
type Command = extern "C" fn(i32, f64);
extern "C" {
    fn iey_mp_listen(command: Command);
    fn iey_mp_update(
        title: *const c_char,
        artist: *const c_char,
        album: *const c_char,
        cover: *const c_char,
        duration: f64,
        position: f64,
        playing: bool,
    );
    fn iey_mp_clear();
    fn iey_toggle_key_window_fullscreen();
    fn iey_configure_window_buffers(handle: usize, release: i32);
    fn iey_flush_layer_transaction();
    fn iey_trim_host_drawables(handle: usize);
    fn iey_trim_free_pages();
}
#[no_mangle]
pub extern "C" fn iey_media_listen(command: Command) {
    unsafe { iey_mp_listen(command) }
}
#[no_mangle]
pub unsafe extern "C" fn iey_media_update(
    title: *const c_char,
    artist: *const c_char,
    album: *const c_char,
    cover: *const c_char,
    duration: f64,
    position: f64,
    playing: i32,
) {
    iey_mp_update(
        title,
        artist,
        album,
        cover,
        duration,
        position,
        playing != 0,
    );
}
#[no_mangle]
pub extern "C" fn iey_media_clear() {
    unsafe { iey_mp_clear() }
}

#[no_mangle]
pub extern "C" fn iey_window_toggle_fullscreen() {
    unsafe { iey_toggle_key_window_fullscreen() }
}

#[no_mangle]
pub extern "C" fn iey_window_buffers(handle: usize, release: i32) {
    unsafe { iey_configure_window_buffers(handle, release) }
}

#[no_mangle]
pub extern "C" fn iey_window_flush() {
    unsafe { iey_flush_layer_transaction() }
}

#[no_mangle]
pub extern "C" fn iey_window_trim_host(handle: usize) {
    unsafe { iey_trim_host_drawables(handle) }
}

#[no_mangle]
pub extern "C" fn iey_trim_allocations() {
    unsafe { iey_trim_free_pages() }
}
