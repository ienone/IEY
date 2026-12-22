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

// Compare the marker (or protected file) before adopting an asynchronously
// verified account. Another instance may have signed out during verification.
#[cfg(unix)]
type Stored = String;
#[cfg(windows)]
type Stored = Vec<u8>;

#[derive(PartialEq)]
pub struct Snapshot(Stored);

impl Snapshot {
    fn read(directory: &Path) -> io::Result<Option<Self>> {
        #[cfg(unix)]
        let raw = read_file(directory, cfg!(target_os = "macos"))?;
        #[cfg(windows)]
        let raw = read_file(directory)?;
        Ok(raw.map(Self))
    }

    fn credentials(&self) -> io::Result<Option<iey_core::Credentials>> {
        self.decode()?
            .map(|data| {
                iey_core::Credentials::deserialize(&data)
                    .map_err(|_| io::Error::from(io::ErrorKind::InvalidData))
            })
            .transpose()
    }

    #[cfg(unix)]
    fn decode(&self) -> io::Result<Option<String>> {
        #[cfg(target_os = "linux")]
        if self.0.starts_with('{') {
            return Ok(Some(self.0.clone()));
        }
        let account = keyring::account(&self.0).ok_or(io::ErrorKind::InvalidData)?;
        keyring::get(account)
    }

    #[cfg(windows)]
    fn decode(&self) -> io::Result<Option<String>> {
        String::from_utf8(protect(&self.0, false)?)
            .map(Some)
            .map_err(|_| io::ErrorKind::InvalidData.into())
    }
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

// Lock a stable file: publishing replaces the session file itself. Acquire
// this lock before AUTH so waiting on another process never blocks QR cancel.
pub struct Publication<'a> {
    directory: &'a Path,
    _lock: fs::File,
}

pub fn lock(directory: &Path) -> io::Result<Publication<'_>> {
    prepare(directory)?;
    let file = fs::OpenOptions::new()
        .create(true)
        .truncate(false)
        .write(true)
        .open(directory.join("session.lock"))?;
    file.lock()?;
    Ok(Publication {
        directory,
        _lock: file,
    })
}

pub fn credentials(directory: &Path) -> io::Result<Option<(iey_core::Credentials, Snapshot)>> {
    let Some(snapshot) = Snapshot::read(directory)? else {
        return Ok(None);
    };
    Ok(snapshot
        .credentials()?
        .map(|credentials| (credentials, snapshot)))
}

// A retry or a new login may have won while the error banner was visible.
// Never wait for a keyring prompt under the publication lock.
pub fn discard_corrupt(directory: &Path) -> io::Result<()> {
    let invalid = match Snapshot::read(directory) {
        Ok(Some(snapshot)) => match snapshot.credentials() {
            Ok(_) => return Ok(()),
            Err(e) if e.kind() == io::ErrorKind::InvalidData => Some(snapshot),
            Err(e) => return Err(e),
        },
        Ok(None) => return Ok(()),
        Err(e) if e.kind() == io::ErrorKind::InvalidData => None,
        Err(e) => return Err(e),
    };
    let publication = lock(directory)?;
    let unchanged = match invalid {
        Some(snapshot) => publication.unchanged(&snapshot)?,
        // Even the marker was malformed. Only recheck the file, never IPC.
        None => match Snapshot::read(directory) {
            Err(e) if e.kind() == io::ErrorKind::InvalidData => true,
            Err(e) => return Err(e),
            Ok(_) => false,
        },
    };
    if unchanged {
        let retired = publication.remove()?;
        drop(publication);
        drop(retired);
    }
    Ok(())
}

impl Publication<'_> {
    pub fn unchanged(&self, snapshot: &Snapshot) -> io::Result<bool> {
        Ok(Snapshot::read(self.directory)?.as_ref() == Some(snapshot))
    }

    pub fn publish(&self, pending: &mut Pending) -> io::Result<()> {
        let directory = self.directory;
        #[cfg(unix)]
        let previous = previous_marker(directory)?;
        // Do not downgrade an existing keyring session even if another
        // instance installed a marker while our login was in progress.
        #[cfg(target_os = "linux")]
        if previous.is_some() && pending.retired.marker.is_none() {
            return Err(io::ErrorKind::Unsupported.into());
        }
        pending
            .file
            .take()
            .ok_or(io::ErrorKind::InvalidInput)?
            .persist(directory.join("session"))
            .map_err(|e| e.error)?;
        #[cfg(unix)]
        {
            pending.retired.marker = previous;
        }
        Ok(())
    }

    pub fn remove(&self) -> io::Result<Retired> {
        let directory = self.directory;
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
}

#[cfg(windows)]
fn read_file(directory: &Path) -> io::Result<Option<Vec<u8>>> {
    use std::{
        io::Read,
        os::windows::fs::{MetadataExt, OpenOptionsExt},
    };
    use windows_sys::Win32::Storage::FileSystem::{
        FILE_ATTRIBUTE_REPARSE_POINT, FILE_FLAG_OPEN_REPARSE_POINT,
    };

    let mut file = match fs::OpenOptions::new()
        .read(true)
        .custom_flags(FILE_FLAG_OPEN_REPARSE_POINT)
        .open(directory.join("session"))
    {
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
        other => other?,
    };
    let meta = file.metadata()?;
    if !meta.is_file() || meta.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT != 0 {
        return Err(io::ErrorKind::PermissionDenied.into());
    }
    let mut bytes = Vec::new();
    file.read_to_end(&mut bytes)?;
    Ok(Some(bytes))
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
