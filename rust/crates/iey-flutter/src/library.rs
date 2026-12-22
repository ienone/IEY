use super::{
    account::current,
    bridge::{data, Response},
    CORE,
};
use iey_core::CatalogKind;
use serde::{Deserialize, Serialize};
mod catalog;
mod edit;
mod personal;
mod social;

// Retain the flat "section" wire format while keeping each domain exhaustive.
#[derive(Deserialize)]
#[serde(untagged)]
pub enum Library {
    Catalog(catalog::Request),
    Personal(personal::Request),
    Social(social::Request),
    Edit(edit::Request),
}

pub async fn execute(request: Library) -> Response {
    match request {
        Library::Catalog(action) => catalog::execute(action).await,
        Library::Personal(action) => personal::execute(action).await,
        Library::Social(action) => social::execute(action).await,
        Library::Edit(action) => edit::execute(action).await,
    }
}
