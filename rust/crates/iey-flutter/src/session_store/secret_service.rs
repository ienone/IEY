//! Synchronous libsecret calls run in the requesting worker isolate, outside AUTH.
use gio::{glib, Cancellable, DBusError};
use libsecret::{Schema, SchemaAttributeType, SchemaFlags};
use std::{collections::HashMap, io};

fn schema() -> Schema {
    Schema::new(
        "studio.iey.music.session",
        SchemaFlags::NONE,
        HashMap::from([("reference", SchemaAttributeType::String)]),
    )
}

fn error(e: glib::Error) -> io::Error {
    let kind = if e.matches(DBusError::ServiceUnknown) {
        io::ErrorKind::Unsupported
    } else {
        io::ErrorKind::PermissionDenied
    };
    io::Error::new(kind, e)
}

pub fn get(id: &str) -> io::Result<Option<String>> {
    libsecret::password_lookup_sync(
        Some(&schema()),
        HashMap::from([("reference", id)]),
        Cancellable::NONE,
    )
    .map(|value| value.map(String::from))
    .map_err(error)
}

pub fn set(id: &str, data: &str) -> io::Result<()> {
    libsecret::password_store_sync(
        Some(&schema()),
        HashMap::from([("reference", id)]),
        None,
        "IEY 登录凭据",
        data,
        Cancellable::NONE,
    )
    .map_err(error)
}

pub fn remove(id: &str) {
    if libsecret::password_clear_sync(
        Some(&schema()),
        HashMap::from([("reference", id)]),
        Cancellable::NONE,
    )
    .is_err()
    {
        eprintln!("IEY: unable to remove retired keyring item");
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    #[ignore = "run in a disposable D-Bus session with an isolated login keyring"]
    fn isolated_secret_service() {
        let mode = std::env::var("IEY_TEST_SECRET_SERVICE").expect("isolated test setup");
        let mut bytes = [0; 16];
        getrandom::fill(&mut bytes).unwrap();
        let id = format!("{:032x}", u128::from_le_bytes(bytes));
        if mode == "absent" {
            assert_eq!(
                set(&id, "fixture").unwrap_err().kind(),
                io::ErrorKind::Unsupported
            );
            return;
        }
        assert_eq!(mode, "unlocked");
        assert_eq!(get(&id).unwrap(), None);
        set(&id, "fixture").unwrap();
        let stored = get(&id);
        remove(&id);
        assert_eq!(stored.unwrap().as_deref(), Some("fixture"));
        assert_eq!(get(&id).unwrap(), None);
    }
}
