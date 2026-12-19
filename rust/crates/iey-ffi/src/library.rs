use crate::{BridgeError, ImportSlot, LocalEntry};
use iey_core::library;
use std::path::Path;
fn error(e: std::io::Error) -> BridgeError {
    BridgeError::Catalog {
        reason: e.to_string(),
    }
}
#[uniffi::export]
pub fn import_slots(locations: Vec<String>) -> Vec<ImportSlot> {
    library::import_slots(locations)
}
#[uniffi::export]
pub fn read_library(dir: String) -> Result<Vec<LocalEntry>, BridgeError> {
    library::read(Path::new(&dir)).map_err(error)
}
#[uniffi::export]
pub fn edit_library(
    dir: String,
    additions: Vec<LocalEntry>,
    remove: Option<u64>,
) -> Result<Vec<LocalEntry>, BridgeError> {
    library::edit(Path::new(&dir), additions, remove).map_err(error)
}
