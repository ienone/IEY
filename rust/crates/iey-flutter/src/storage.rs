use std::{
    env, fs, io,
    path::{Path, PathBuf},
};

const APP_DIRECTORY: &str = "studio.iey.music";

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
