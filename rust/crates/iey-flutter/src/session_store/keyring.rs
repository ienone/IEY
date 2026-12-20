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

#[cfg(all(target_os = "macos", not(test)))]
use super::macos as backend;
#[cfg(all(target_os = "linux", not(test)))]
use super::secret_service as backend;

#[cfg(test)]
mod backend {
    use std::{
        cell::{Cell, RefCell},
        collections::HashMap,
        io,
    };

    thread_local! {
        static ITEMS: RefCell<HashMap<String, String>> = RefCell::default();
        #[cfg(target_os = "linux")]
        pub(super) static UNAVAILABLE: Cell<bool> = const { Cell::new(false) };
        pub(super) static LOCKED: Cell<bool> = const { Cell::new(false) };
    }

    fn accessible() -> io::Result<()> {
        #[cfg(target_os = "linux")]
        if UNAVAILABLE.get() {
            return Err(io::ErrorKind::Unsupported.into());
        }
        if LOCKED.get() {
            return Err(io::Error::from_raw_os_error(-25308));
        }
        Ok(())
    }

    pub(super) fn count() -> usize {
        ITEMS.with(|items| items.borrow().len())
    }

    pub fn get(id: &str) -> io::Result<Option<String>> {
        accessible()?;
        Ok(ITEMS.with(|items| items.borrow().get(id).cloned()))
    }

    pub fn set(id: &str, data: &str) -> io::Result<()> {
        accessible()?;
        ITEMS.with(|items| items.borrow_mut().insert(id.to_owned(), data.to_owned()));
        Ok(())
    }

    pub fn remove(id: &str) {
        ITEMS.with(|items| items.borrow_mut().remove(id));
    }
}

#[cfg(test)]
mod tests {
    use super::{account, backend};
    use crate::session_store::{read, remove, stage};
    use std::{fs, io};

    #[test]
    fn publish_retains_only_the_current_login_and_never_stages_plaintext() {
        let tmp = tempfile::tempdir().unwrap();
        let dir = tmp.path();
        let path = dir.join("session");
        let mut first = stage(dir, "fixture first").unwrap();
        let marker = fs::read_to_string(first.file.as_ref().unwrap().path()).unwrap();
        assert!(account(&marker).is_some());
        assert!(!marker.contains("fixture"));
        first.publish(dir).unwrap();
        drop(first);
        assert_eq!(fs::read_to_string(&path).unwrap(), marker);
        let candidate = stage(dir, "fixture cancelled").unwrap();
        assert_eq!(backend::count(), 2);
        drop(candidate);
        assert_eq!(backend::count(), 1);
        assert_eq!(read(dir).unwrap().as_deref(), Some("fixture first"));

        let mut next = stage(dir, "fixture second").unwrap();
        next.publish(dir).unwrap();
        assert_eq!(backend::count(), 2); // no keychain access in publish
        drop(next);
        assert_eq!(backend::count(), 1);
        assert_eq!(read(dir).unwrap().as_deref(), Some("fixture second"));
        let retired = remove(dir).unwrap();
        assert!(!path.exists());
        assert_eq!(backend::count(), 1);
        drop(retired);
        assert_eq!(backend::count(), 0);
    }

    #[test]
    fn locked_keychain_and_failed_commit_leave_old_login_retryable() {
        let tmp = tempfile::tempdir().unwrap();
        let dir = tmp.path();
        stage(dir, "first").unwrap().publish(dir).unwrap();
        backend::LOCKED.set(true);
        assert_eq!(read(dir).unwrap_err().raw_os_error(), Some(-25308));
        assert!(stage(dir, "blocked").is_err());
        backend::LOCKED.set(false);
        let mut next = stage(dir, "failed").unwrap();
        fs::remove_file(next.file.as_ref().unwrap().path()).unwrap();
        assert!(next.publish(dir).is_err());
        drop(next);
        assert_eq!(backend::count(), 1);
        assert_eq!(read(dir).unwrap().as_deref(), Some("first"));
        drop(remove(dir).unwrap());
    }

    #[cfg(target_os = "linux")]
    #[test]
    fn absent_service_keeps_the_file_store_but_cannot_replace_a_keyring_login() {
        use std::os::unix::fs::PermissionsExt;
        let tmp = tempfile::tempdir().unwrap();
        let dir = tmp.path();
        let path = dir.join("session");
        backend::UNAVAILABLE.set(true);
        let raw = r#"{"fixture":true}"#;
        stage(dir, raw).unwrap().publish(dir).unwrap();
        assert_eq!(read(dir).unwrap().as_deref(), Some(raw));
        assert_eq!(
            fs::metadata(&path).unwrap().permissions().mode() & 0o777,
            0o600
        );
        let mut late = stage(dir, raw).unwrap();
        backend::UNAVAILABLE.set(false);
        stage(dir, "protected").unwrap().publish(dir).unwrap();
        assert!(late.publish(dir).is_err());
        backend::UNAVAILABLE.set(true);
        assert!(read(dir).is_err());
        assert!(stage(dir, raw).is_err());
        backend::UNAVAILABLE.set(false);
        assert_eq!(read(dir).unwrap().as_deref(), Some("protected"));
        drop(remove(dir).unwrap());
    }

    #[test]
    fn invalid_local_data_is_never_used_as_a_password_or_item_name() {
        let tmp = tempfile::tempdir().unwrap();
        let dir = tmp.path();
        let raw = tempfile::NamedTempFile::new_in(dir).unwrap();
        fs::write(raw.path(), "fixture credentials").unwrap();
        raw.persist(dir.join("session")).unwrap();
        assert_eq!(read(dir).unwrap_err().kind(), io::ErrorKind::InvalidData);
        assert!(account("iey-keychain-v1:bad").is_none());
        assert!(account(&format!("iey-keychain-v1:{}", "x".repeat(32))).is_none());
        stage(dir, "replacement").unwrap().publish(dir).unwrap();
        assert_eq!(read(dir).unwrap().as_deref(), Some("replacement"));
        drop(remove(dir).unwrap());
    }
}
