#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum CoreError {
    #[error("database error: {0}")]
    Database(String),
    #[error("folder not found")]
    FolderNotFound,
    #[error("tracker folders follow the preferred tracker and can't be changed")]
    FolderLocked,
    #[error("folder name can't be empty")]
    InvalidName,
    #[error("a folder with this name already exists")]
    DuplicateName,
}

impl From<rusqlite::Error> for CoreError {
    fn from(e: rusqlite::Error) -> Self {
        CoreError::Database(e.to_string())
    }
}
