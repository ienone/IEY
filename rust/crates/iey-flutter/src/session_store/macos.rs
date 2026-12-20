use security_framework::passwords::{
    delete_generic_password, generic_password, set_generic_password, PasswordOptions,
};
use security_framework_sys::base::errSecItemNotFound;
use std::io;

const SERVICE: &str = "studio.iey.music.session";

pub fn get(id: &str) -> io::Result<Option<String>> {
    let options = PasswordOptions::new_generic_password(SERVICE, id);
    match generic_password(options) {
        Ok(bytes) => String::from_utf8(bytes)
            .map(Some)
            .map_err(|_| io::ErrorKind::InvalidData.into()),
        Err(e) if e.code() == errSecItemNotFound => Ok(None),
        Err(e) => Err(io::Error::from_raw_os_error(e.code())),
    }
}

pub fn set(id: &str, data: &str) -> io::Result<()> {
    set_generic_password(SERVICE, id, data.as_bytes())
        .map_err(|e| io::Error::from_raw_os_error(e.code()))
}

pub fn remove(id: &str) {
    if let Err(e) = delete_generic_password(SERVICE, id) {
        if e.code() != errSecItemNotFound {
            eprintln!("IEY: unable to remove retired keychain item ({})", e.code());
        }
    }
}
