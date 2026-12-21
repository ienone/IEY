//! Rust owns the input copy. The VM takes ownership of a posted reply and
//! allo-isolate frees it if the destination port has already closed.
use super::{dispatch, dispatch_sync, BridgeError, RUNTIME};
use allo_isolate::{ffi::DartPostCObjectFnType, Isolate, ZeroCopyBuffer};
use futures_util::FutureExt;
use serde::{de::DeserializeOwned, Serialize};
use std::{
    panic::{catch_unwind, AssertUnwindSafe},
    ptr, slice,
};

#[derive(Serialize)]
#[serde(rename_all = "lowercase")]
enum Reply {
    Data(serde_json::Value),
    Error(BridgeError),
}

fn decode<T: DeserializeOwned>(input: &[u8]) -> Result<T, BridgeError> {
    rmp_serde::from_slice(input).map_err(|_| BridgeError::from("请求格式错误"))
}

fn encode(response: Result<serde_json::Value, BridgeError>) -> Vec<u8> {
    let reply = match response {
        Ok(value) => Reply::Data(value),
        Err(error) => Reply::Error(error),
    };
    rmp_serde::to_vec_named(&reply).unwrap_or_default()
}

async fn invoke(input: &[u8]) -> Vec<u8> {
    encode(match decode(input) {
        Ok(request) => dispatch(request).await,
        Err(error) => Err(error),
    })
}

async fn post_reply(port: i64, bytes: Vec<u8>) -> bool {
    let reply = AssertUnwindSafe(invoke(&bytes))
        .catch_unwind()
        .await
        .unwrap_or_default();
    // External typed data retains the owning Vec, including its allocation
    // capacity, through VM finalization or immediate rejection by the port.
    Isolate::new(port).post(ZeroCopyBuffer(reply))
}

/// # Safety
/// The caller supplies readable bytes for the duration of this call and the
/// Dart VM's process-wide NativeApi.postCObject function.
#[no_mangle]
pub unsafe extern "C" fn iey_send(
    input: *const u8,
    len: usize,
    port: i64,
    post: DartPostCObjectFnType,
) -> bool {
    if input.is_null() || len > isize::MAX as usize || port == 0 {
        return false;
    }
    catch_unwind(|| {
        static INIT: std::sync::Once = std::sync::Once::new();
        INIT.call_once(|| unsafe { allo_isolate::store_dart_post_cobject(post) });
        let bytes = unsafe { slice::from_raw_parts(input, len) }.to_vec();
        RUNTIME.spawn(post_reply(port, bytes));
    })
    .is_ok()
}

#[repr(C)]
pub struct Buffer {
    data: *mut u8,
    len: usize,
}

/// # Safety
/// The supplied byte range must remain readable until this call returns.
#[no_mangle]
pub unsafe extern "C" fn iey_invoke(input: *const u8, len: usize) -> Buffer {
    if input.is_null() || len > isize::MAX as usize {
        return Buffer {
            data: ptr::null_mut(),
            len: 0,
        };
    }
    let bytes = unsafe { slice::from_raw_parts(input, len) };
    let reply = catch_unwind(|| encode(decode(bytes).and_then(dispatch_sync)))
        .unwrap_or_default()
        .into_boxed_slice();
    let len = reply.len();
    Buffer {
        data: Box::into_raw(reply).cast(),
        len,
    }
}

/// # Safety
/// Pass an unmodified buffer returned by iey_invoke at most once.
#[no_mangle]
pub unsafe extern "C" fn iey_release(buffer: Buffer) {
    if !buffer.data.is_null() {
        drop(unsafe { Box::from_raw(ptr::slice_from_raw_parts_mut(buffer.data, buffer.len)) });
    }
}

#[test]
fn malformed_messages_return_owned_errors() {
    unsafe {
        iey_release(iey_invoke(ptr::null(), 0));
        let reply = iey_invoke([0xc1].as_ptr(), 1);
        let data: serde_json::Value =
            rmp_serde::from_slice(slice::from_raw_parts(reply.data, reply.len)).unwrap();
        iey_release(reply);
        assert!(data["error"]["message"].is_string());
    }
}

#[test]
fn closed_port_rejects_an_external_reply() {
    use allo_isolate::ffi::{DartCObject, DartCObjectType, DartTypedDataType};
    use std::sync::atomic::{AtomicBool, Ordering};

    static EXTERNAL: AtomicBool = AtomicBool::new(false);
    unsafe extern "C" fn reject(_port: i64, message: *mut DartCObject) -> bool {
        let message = unsafe { &*message };
        if message.ty == DartCObjectType::DartExternalTypedData {
            let data = unsafe { message.value.as_external_typed_data };
            EXTERNAL.store(
                data.ty == DartTypedDataType::Uint8 && data.length > 0 && !data.peer.is_null(),
                Ordering::Relaxed,
            );
        }
        false // allo-isolate must run the finalizer instead of leaving it to Dart.
    }

    unsafe { allo_isolate::store_dart_post_cobject(reject) };
    assert!(!RUNTIME.block_on(post_reply(42, vec![0xc1])));
    assert!(EXTERNAL.load(Ordering::Relaxed));
}
