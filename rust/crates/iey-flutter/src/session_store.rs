//! Credential storage is staged before account publication. The only
//! operation inside AUTH is swapping (or removing) the local session file.
use crate::storage::prepare;
#[cfg(not(target_os = "macos"))]
use std::io::Write;
use std::{fs, io, path::Path};
use tempfile::NamedTempFile;

#[cfg(unix)]
mod keyring;
#[cfg(target_os = "macos")]
#[cfg_attr(test, allow(dead_code))] // Compile the real backend, use isolated credentials in tests.
mod macos;
#[cfg(target_os = "linux")]
mod secret_service;

#[cfg(unix)]
fn read_file(directory: &Path, marker_only: bool) -> io::Result<Option<String>> {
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
    if marker_only && meta.len() != keyring::MARKER_BYTES {
        return Err(io::ErrorKind::InvalidData.into());
    }
    let mut bytes = String::new();
    file.read_to_string(&mut bytes)?;
    Ok(Some(bytes))
}

#[cfg(unix)]
pub fn read(directory: &Path) -> io::Result<Option<String>> {
    let Some(marker) = read_file(directory, cfg!(target_os = "macos"))? else {
        return Ok(None);
    };
    #[cfg(target_os = "linux")]
    if marker.starts_with('{') {
        return Ok(Some(marker));
    }
    let account = keyring::account(&marker).ok_or(io::ErrorKind::InvalidData)?;
    keyring::get(account)
}

// Drop outside AUTH even when the challenge expires or commit fails. A
// cancelled login owns its candidate. After commit it owns the old item.
#[derive(Default)]
pub struct Retired {
    #[cfg(unix)]
    marker: Option<String>,
}

impl Drop for Retired {
    fn drop(&mut self) {
        #[cfg(unix)]
        if let Some(id) = self.marker.as_deref().and_then(keyring::account) {
            keyring::remove(id);
        }
    }
}

pub struct Pending {
    file: Option<NamedTempFile>,
    #[cfg(unix)]
    retired: Retired,
}

pub fn stage(directory: &Path, data: &str) -> io::Result<Pending> {
    prepare(directory)?;
    let mut pending = NamedTempFile::new_in(directory)?;
    #[cfg(unix)]
    let retired = match keyring::stage(&mut pending, data) {
        // Only retain private-file storage on Linux desktops where D-Bus
        // reports no Secret Service. Denials and timeouts must fail.
        #[cfg(target_os = "linux")]
        Err(error)
            if error.kind() == io::ErrorKind::Unsupported
                && previous_marker(directory)?.is_none() =>
        {
            pending.write_all(data.as_bytes())?;
            Retired::default()
        }
        other => other?,
    };
    #[cfg(windows)]
    pending.write_all(&protect(data.as_bytes(), true)?)?;
    pending.as_file().sync_all()?;
    Ok(Pending {
        file: Some(pending),
        #[cfg(unix)]
        retired,
    })
}

// An explicit login can replace an unreadable marker. Never use malformed
// local data as a keychain account, including when retiring an old entry.
#[cfg(unix)]
fn previous_marker(directory: &Path) -> io::Result<Option<String>> {
    match read_file(directory, true) {
        Ok(marker) => Ok(marker.filter(|m| keyring::account(m).is_some())),
        Err(error) if error.kind() == io::ErrorKind::InvalidData => Ok(None),
        result => result,
    }
}

// Serialize publication with a different process dismissing an old error.
// Lock a stable file, since publication replaces the session file itself.
fn publication_lock(directory: &Path) -> io::Result<fs::File> {
    let file = fs::OpenOptions::new()
        .create(true)
        .truncate(false)
        .write(true)
        .open(directory.join("session.lock"))?;
    file.try_lock()?;
    Ok(file)
}

pub fn credentials(directory: &Path) -> io::Result<Option<iey_core::Credentials>> {
    read(directory)?
        .map(|data| {
            iey_core::Credentials::deserialize(&data)
                .map_err(|_| io::Error::from(io::ErrorKind::InvalidData))
        })
        .transpose()
}

// A retry or a new login may have won while the error banner was visible.
// Revalidate locally, never clear a parseable session or depend on the network.
pub fn discard_corrupt(directory: &Path) -> io::Result<()> {
    let _lock = publication_lock(directory)?;
    match credentials(directory) {
        Err(e) if e.kind() == io::ErrorKind::InvalidData => {
            let retired = remove(directory)?;
            drop(_lock);
            drop(retired);
            Ok(())
        }
        Err(e) => Err(e),
        Ok(_) => Ok(()),
    }
}

impl Pending {
    pub fn publish(&mut self, directory: &Path) -> io::Result<()> {
        let _lock = publication_lock(directory)?;
        #[cfg(unix)]
        let previous = previous_marker(directory)?;
        // Do not downgrade an existing keyring session even if another
        // instance installed a marker while our login was in progress.
        #[cfg(target_os = "linux")]
        if previous.is_some() && self.retired.marker.is_none() {
            return Err(io::ErrorKind::Unsupported.into());
        }
        self.file
            .take()
            .ok_or(io::ErrorKind::InvalidInput)?
            .persist(directory.join("session"))
            .map_err(|e| e.error)?;
        #[cfg(unix)]
        {
            self.retired.marker = previous;
        }
        Ok(())
    }
}

pub fn remove(directory: &Path) -> io::Result<Retired> {
    #[cfg(unix)]
    let marker = previous_marker(directory)?;
    match fs::remove_file(directory.join("session")) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
        _ => {}
    }
    Ok(Retired {
        #[cfg(unix)]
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
        Foundation::{
            LocalFree, CRYPT_E_BAD_ENCODE, ERROR_INVALID_DATA, ERROR_INVALID_PARAMETER,
            NTE_BAD_DATA, NTE_BAD_LEN,
        },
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
            let error = io::Error::last_os_error();
            // DPAPI reports short, truncated blobs as ERROR_INVALID_PARAMETER.
            if !encrypt
                && error.raw_os_error().is_some_and(|code| {
                    code == ERROR_INVALID_DATA as i32
                        || code == ERROR_INVALID_PARAMETER as i32
                        || matches!(code, NTE_BAD_DATA | NTE_BAD_LEN | CRYPT_E_BAD_ENCODE)
                })
            {
                return Err(io::Error::new(io::ErrorKind::InvalidData, error));
            }
            return Err(error);
        }
        if out.pbData.is_null() {
            return Err(io::ErrorKind::InvalidData.into());
        }
        let bytes = std::slice::from_raw_parts(out.pbData, out.cbData as usize).to_vec();
        LocalFree(out.pbData.cast());
        Ok(bytes)
    }
}

#[cfg(test)]
#[test]
fn dismissal_rechecks_the_current_session() {
    let temp = tempfile::tempdir().unwrap();
    let dir = temp.path();
    stage(dir, "invalid").unwrap().publish(dir).unwrap();
    assert!(matches!(credentials(dir), Err(e) if e.kind() == io::ErrorKind::InvalidData));
    let valid = r#"{"cookie":"MUSIC_U=fixture"}"#;
    stage(dir, valid).unwrap().publish(dir).unwrap();
    discard_corrupt(dir).unwrap();
    assert_eq!(read(dir).unwrap().as_deref(), Some(valid));
    stage(dir, "invalid").unwrap().publish(dir).unwrap();
    discard_corrupt(dir).unwrap();
    assert!(read(dir).unwrap().is_none());
}

#[cfg(all(test, windows))]
#[test]
fn corrupted_dpapi_session_requires_login() {
    let dir = tempfile::tempdir().unwrap();
    let mut pending = stage(dir.path(), "fixture").unwrap();
    pending.publish(dir.path()).unwrap();
    assert_eq!(read(dir.path()).unwrap().as_deref(), Some("fixture"));
    let path = dir.path().join("session");
    let saved = fs::read(&path).unwrap();
    for invalid in [b"broken".as_slice(), &[], &saved[..saved.len() - 1]] {
        fs::write(&path, invalid).unwrap();
        assert_eq!(
            read(dir.path()).unwrap_err().kind(),
            io::ErrorKind::InvalidData,
            "session length {}",
            invalid.len()
        );
        discard_corrupt(dir.path()).unwrap();
        assert!(!path.exists());
    }
}
