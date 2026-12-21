#!/bin/sh
set -eu
cd "$(dirname "$0")"
case "$(uname -s)" in
  Darwin) library=libiey_ffi.dylib ;;
  Linux) library=libiey_ffi.so ;;
  MINGW*|MSYS*) library=iey_ffi.dll ;;
  *) echo 'Unsupported bindgen host' >&2; exit 1 ;;
esac
cargo build --locked --release -p iey-ffi
cargo run --locked --features bindgen -p iey-ffi --bin uniffi-bindgen -- generate --library "${CARGO_TARGET_DIR:-target}/release/$library" --language kotlin --out-dir "${CARGO_TARGET_DIR:-target}/generated/uniffi" --no-format
