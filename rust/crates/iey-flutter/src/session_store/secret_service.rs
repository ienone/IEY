//! Synchronous libsecret calls run on a Rust blocking worker, outside AUTH.
use gio::{glib, Cancellable, DBusError, IOErrorEnum};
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
    // A missing session bus can also surface as a generic G_IO_ERROR_FAILED
    // when GLib cannot autolaunch D-Bus. Don't downgrade a provider failure.
    let absent = e.matches(DBusError::ServiceUnknown)
        || e.matches(DBusError::NameHasNoOwner)
        || e.matches(DBusError::NoServer)
        || e.matches(IOErrorEnum::NotFound)
        || e.matches(IOErrorEnum::ConnectionRefused)
        || (e.matches(IOErrorEnum::Failed)
            && gio::bus_get_sync(gio::BusType::Session, Cancellable::NONE)
                .is_err_and(|bus| bus.matches(IOErrorEnum::Failed)));
    let kind = if absent {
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
    fn only_an_absent_service_allows_private_file_storage() {
        for status in [
            DBusError::ServiceUnknown,
            DBusError::NameHasNoOwner,
            DBusError::NoServer,
        ] {
            assert_eq!(
                error(glib::Error::new(status, "absent")).kind(),
                io::ErrorKind::Unsupported
            );
        }
        for status in [
            DBusError::AccessDenied,
            DBusError::NoReply,
            DBusError::TimedOut,
        ] {
            assert_eq!(
                error(glib::Error::new(status, "denied")).kind(),
                io::ErrorKind::PermissionDenied
            );
        }
    }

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
