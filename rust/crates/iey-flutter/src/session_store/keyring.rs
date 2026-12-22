//! A keyring-backed file contains only a random reference. A fresh item for each
//! candidate prevents a cancelled scan from replacing the active login.
use std::io::{self, Write};

pub const MARKER_BYTES: u64 = (PREFIX.len() + 32) as u64;
const PREFIX: &str = "iey-keychain-v1:";

pub fn account(marker: &str) -> Option<&str> {
    let id = marker.strip_prefix(PREFIX)?;
    (id.len() == 32 && id.bytes().all(|b| b.is_ascii_hexdigit())).then_some(id)
}

pub fn stage(file: &mut impl Write, data: &str) -> io::Result<super::Retired> {
    let mut bytes = [0; 16];
    getrandom::fill(&mut bytes).map_err(|_| io::Error::other("session identifier"))?;
    let id = format!("{:032x}", u128::from_le_bytes(bytes));
    let marker = format!("{PREFIX}{id}");
    backend::set(&id, data)?;
    let candidate = super::Retired {
        marker: Some(marker.clone()),
    };
    file.write_all(marker.as_bytes())?;
    Ok(candidate)
}

pub use backend::{get, remove};

#[cfg(target_os = "macos")]
use super::macos as backend;
#[cfg(target_os = "linux")]
use super::secret_service as backend;
