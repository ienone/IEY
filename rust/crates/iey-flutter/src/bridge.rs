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
enum Reply<T> {
    Data(T),
    Error(BridgeError),
}

fn decode<T: DeserializeOwned>(input: &[u8]) -> Result<T, BridgeError> {
    rmp_serde::from_slice(input).map_err(|_| BridgeError::from("请求格式错误"))
}

fn internal_error(kind: &'static str) -> Vec<u8> {
    // No request fields, paths or credentials in logs. Even a failed codec
    // must give the caller an error distinguishable from a closed port.
    use std::io::Write;
    let _ = writeln!(std::io::stderr(), "IEY bridge: {kind}");
    rmp_serde::to_vec_named(&Reply::<()>::Error(BridgeError::internal(kind))).unwrap_or_else(
        |error| {
            let _ = writeln!(
                std::io::stderr(),
                "IEY bridge: cannot encode error reply: {error}"
            );
            Vec::new()
        },
    )
}

pub(super) type Response = Result<Vec<u8>, BridgeError>;

// Serialize typed results at the point where their concrete type is known.
// The transport only needs the encoded envelope, not a second object tree.
pub(super) fn data(value: impl Serialize) -> Response {
    rmp_serde::to_vec_named(&Reply::Data(value)).map_err(|_| BridgeError::internal("encode"))
}

fn complete(response: Response) -> Vec<u8> {
    response.unwrap_or_else(|error| {
        rmp_serde::to_vec_named(&Reply::<()>::Error(error))
            .unwrap_or_else(|_| internal_error("encode"))
    })
}

async fn invoke(input: &[u8]) -> Vec<u8> {
    complete(match decode(input) {
        Ok(request) => dispatch(request).await,
        Err(error) => Err(error),
    })
}

async fn post_reply(port: i64, bytes: Vec<u8>) -> bool {
    let reply = AssertUnwindSafe(invoke(&bytes))
        .catch_unwind()
        .await
        .unwrap_or_else(|_| internal_error("panic"));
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
    let reply = catch_unwind(|| complete(decode(bytes).and_then(dispatch_sync).and_then(data)))
        .unwrap_or_else(|_| internal_error("panic"))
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
