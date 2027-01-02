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
    #[error("network error: {0}")]
    Network(String),
    #[error("source error: {0}")]
    Source(String),
    #[error("source not found: {0}")]
    SourceNotFound(String),
    #[error("source not installed: {0}")]
    SourceNotInstalled(String),
    #[error("invalid source list: {0}")]
    InvalidSourceList(String),
    #[error("source list already added")]
    DuplicateSourceList,
    #[error("invalid source package: {0}")]
    InvalidPackage(String),
    #[error("title not found")]
    TitleNotFound,
    /// A site answered with a browser challenge (Cloudflare and similar). The message is the URL
    /// to open in the in-app browser; afterwards pass its cookies to `set_web_session` and retry.
    #[error("{0}")]
    Challenge(String),
    /// A tracker call failed (the message says why, for the user).
    #[error("{0}")]
    Tracker(String),
    /// The tracker no longer accepts the token (expired or revoked). The message names the
    /// tracker; the app asks the user to sign in again (design 3.2 "Queue and ask").
    #[error("Sign in to {0} again")]
    TrackerSignedOut(String),
    /// A backup couldn't be written, read or imported (the message says why, for the user).
    #[error("{0}")]
    Backup(String),
    /// One of the reader's own files can't be read (the message says why, for the user).
    #[error("{0}")]
    File(String),
    /// A comic server can't be added, reached or read (the message says why, for the user).
    #[error("{0}")]
    Server(String),
    /// A comic server wants a sign-in, or no longer accepts the one it got. The message is the server's address.
    #[error("Sign in to {0} again")]
    ServerSignedOut(String),
}

impl From<rusqlite::Error> for CoreError {
    fn from(e: rusqlite::Error) -> Self {
        CoreError::Database(e.to_string())
    }
}
