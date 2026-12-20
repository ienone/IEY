use std::{
    env, fs,
    io::{self, Write},
    path::{Path, PathBuf},
};

const APP_DIRECTORY: &str = "studio.iey.music.flutter";

pub fn artwork_directory() -> Option<PathBuf> {
    #[cfg(target_os = "macos")]
    let root = env::var_os("HOME").map(|home| PathBuf::from(home).join("Library/Caches"));
    #[cfg(target_os = "linux")]
    let root = env::var_os("XDG_CACHE_HOME")
        .map(PathBuf::from)
        .filter(|p| p.is_absolute())
        .or_else(|| env::var_os("HOME").map(|home| PathBuf::from(home).join(".cache")));
    #[cfg(windows)]
    let root = env::var_os("LOCALAPPDATA").map(PathBuf::from);
    root.filter(|path| path.is_absolute())
        .map(|path| path.join(APP_DIRECTORY).join("artwork"))
}

pub fn directory() -> Result<PathBuf, &'static str> {
    #[cfg(target_os = "macos")]
    let root =
        env::var_os("HOME").map(|home| PathBuf::from(home).join("Library/Application Support"));
    #[cfg(target_os = "linux")]
    let root = env::var_os("XDG_DATA_HOME")
        .map(PathBuf::from)
        .filter(|p| p.is_absolute())
        .or_else(|| env::var_os("HOME").map(|home| PathBuf::from(home).join(".local/share")));
    #[cfg(windows)]
    let root = env::var_os("LOCALAPPDATA").map(PathBuf::from);
    Ok(root
        .filter(|p| p.is_absolute())
        .ok_or("无法定位本机数据目录")?
        .join(APP_DIRECTORY))
}

#[cfg(unix)]
pub fn read(directory: &Path) -> io::Result<Option<String>> {
    use std::{
        io::Read,
        os::unix::fs::{MetadataExt, OpenOptionsExt},
    };
    let mut file = match fs::OpenOptions::new()
        .read(true)
        .custom_flags(libc::O_NOFOLLOW)
        .open(directory.join("session"))
    {
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
        other => other?,
    };
    let meta = file.metadata()?;
    if !meta.is_file() || meta.mode() & 0o777 != 0o600 || meta.uid() != unsafe { libc::geteuid() } {
        return Err(io::ErrorKind::PermissionDenied.into());
    }
    let mut bytes = String::new();
    file.read_to_string(&mut bytes)?;
    Ok(Some(bytes))
}

pub fn prepare(directory: &Path) -> io::Result<()> {
    #[cfg(unix)]
    {
        use std::os::unix::fs::DirBuilderExt;
        fs::DirBuilder::new()
            .recursive(true)
            .mode(0o700)
            .create(directory)?;
    }
    #[cfg(windows)]
    fs::create_dir_all(directory)?;
    Ok(())
}

pub fn stage(directory: &Path, data: &str) -> io::Result<tempfile::NamedTempFile> {
    prepare(directory)?;
    #[cfg(windows)]
    let encrypted = protect(data.as_bytes(), true)?;
    let mut pending = tempfile::NamedTempFile::new_in(directory)?;
    #[cfg(unix)]
    pending.write_all(data.as_bytes())?;
    #[cfg(windows)]
    pending.write_all(&encrypted)?;
    pending.as_file().sync_all()?;
    Ok(pending)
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
