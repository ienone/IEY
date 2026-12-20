//! Credential storage is staged before account publication. The only
//! operation inside AUTH is swapping (or removing) the local session file.
use crate::storage::prepare;
#[cfg(not(target_os = "macos"))]
use std::io::Write;
use std::{fs, io, path::Path};
use tempfile::NamedTempFile;

#[cfg(target_os = "macos")]
mod keychain;

#[cfg(unix)]
fn read_file(directory: &Path) -> io::Result<Option<String>> {
    use std::{
        io::Read,
        os::unix::fs::{MetadataExt, OpenOptionsExt},
    };
    let mut file = match fs::OpenOptions::new()
        .read(true)
        .custom_flags(libc::O_NOFOLLOW | libc::O_NONBLOCK)
        .open(directory.join("session"))
    {
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
        other => other?,
    };
    let meta = file.metadata()?;
    if !meta.is_file() || meta.mode() & 0o777 != 0o600 || meta.uid() != unsafe { libc::geteuid() } {
        return Err(io::ErrorKind::PermissionDenied.into());
    }
    #[cfg(target_os = "macos")]
    if meta.len() != keychain::MARKER_BYTES {
        return Err(io::ErrorKind::InvalidData.into());
    }
    let mut bytes = String::new();
    file.read_to_string(&mut bytes)?;
    Ok(Some(bytes))
}

#[cfg(target_os = "linux")]
pub fn read(directory: &Path) -> io::Result<Option<String>> {
    read_file(directory)
}

#[cfg(target_os = "macos")]
pub fn read(directory: &Path) -> io::Result<Option<String>> {
    let Some(marker) = read_file(directory)? else {
        return Ok(None);
    };
    let account = keychain::account(&marker).ok_or(io::ErrorKind::InvalidData)?;
    keychain::get(account)
}

// Drop outside AUTH even when the challenge expires or commit fails. A
// cancelled login owns its candidate. After commit it owns the old item.
#[derive(Default)]
pub struct Retired {
    #[cfg(target_os = "macos")]
    marker: Option<String>,
}

impl Drop for Retired {
    fn drop(&mut self) {
        #[cfg(target_os = "macos")]
        if let Some(id) = self.marker.as_deref().and_then(keychain::account) {
            keychain::remove(id);
        }
    }
}

pub struct Pending {
    file: Option<NamedTempFile>,
    #[cfg(target_os = "macos")]
    retired: Retired,
}

pub fn stage(directory: &Path, data: &str) -> io::Result<Pending> {
    prepare(directory)?;
    let mut pending = NamedTempFile::new_in(directory)?;
    #[cfg(target_os = "macos")]
    let retired = keychain::stage(&mut pending, data)?;
    #[cfg(target_os = "linux")]
    pending.write_all(data.as_bytes())?;
    #[cfg(windows)]
    pending.write_all(&protect(data.as_bytes(), true)?)?;
    pending.as_file().sync_all()?;
    Ok(Pending {
        file: Some(pending),
        #[cfg(target_os = "macos")]
        retired,
    })
}

// An explicit login can replace an unreadable marker. Never use malformed
// local data as a keychain account, including when retiring an old entry.
#[cfg(target_os = "macos")]
fn previous_marker(directory: &Path) -> io::Result<Option<String>> {
    match read_file(directory) {
        Err(error) if error.kind() == io::ErrorKind::InvalidData => Ok(None),
        result => result,
    }
}

impl Pending {
    pub fn publish(&mut self, directory: &Path) -> io::Result<()> {
        #[cfg(target_os = "macos")]
        let previous = previous_marker(directory)?;
        self.file
            .take()
            .ok_or(io::ErrorKind::InvalidInput)?
            .persist(directory.join("session"))
            .map_err(|e| e.error)?;
        #[cfg(target_os = "macos")]
        {
            self.retired.marker = previous;
        }
        Ok(())
    }
}

pub fn remove(directory: &Path) -> io::Result<Retired> {
    #[cfg(target_os = "macos")]
    let marker = previous_marker(directory)?;
    match fs::remove_file(directory.join("session")) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
        _ => {}
    }
    Ok(Retired {
        #[cfg(target_os = "macos")]
        marker,
    })
}

#[cfg(windows)]
pub fn read(directory: &Path) -> io::Result<Option<String>> {
    let path = directory.join("session");
    let meta = match fs::symlink_metadata(&path) {
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
        other => other?,
    };
    if !meta.is_file() {
        return Err(io::ErrorKind::PermissionDenied.into());
    }
    let bytes = protect(&fs::read(path)?, false)?;
    String::from_utf8(bytes)
        .map(Some)
        .map_err(|_| io::ErrorKind::InvalidData.into())
}

// DPAPI binds stored credentials to the current Windows user.
#[cfg(windows)]
fn protect(input: &[u8], encrypt: bool) -> io::Result<Vec<u8>> {
    use std::ptr::{null, null_mut};
    use windows_sys::Win32::{
        Foundation::LocalFree,
        Security::Cryptography::{
            CryptProtectData, CryptUnprotectData, CRYPTPROTECT_UI_FORBIDDEN, CRYPT_INTEGER_BLOB,
        },
    };
    let blob = CRYPT_INTEGER_BLOB {
        cbData: input
            .len()
            .try_into()
            .map_err(|_| io::ErrorKind::InvalidInput)?,
        pbData: input.as_ptr().cast_mut(),
    };
    let mut out = CRYPT_INTEGER_BLOB::default();
    unsafe {
        let ok = if encrypt {
            CryptProtectData(
                &blob,
                null(),
                null(),
                null(),
                null(),
                CRYPTPROTECT_UI_FORBIDDEN,
                &mut out,
            )
        } else {
            CryptUnprotectData(
                &blob,
                null_mut(),
                null(),
                null(),
                null(),
                CRYPTPROTECT_UI_FORBIDDEN,
                &mut out,
            )
        };
        if ok == 0 {
            return Err(io::Error::last_os_error());
        }
        if out.pbData.is_null() {
            return Err(io::ErrorKind::InvalidData.into());
        }
        let bytes = std::slice::from_raw_parts(out.pbData, out.cbData as usize).to_vec();
        LocalFree(out.pbData.cast());
        Ok(bytes)
    }
}
