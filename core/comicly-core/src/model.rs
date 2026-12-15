//! Records and enums shared with the native apps.

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FolderKind {
    /// Mirrors a status on the preferred tracker. Cannot be renamed or deleted.
    TrackerStatus,
    /// Created by the user.
    Custom,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Folder {
    pub id: i64,
    pub name: String,
    pub kind: FolderKind,
    /// Comicly status key for tracker folders: reading, planning, completed, on_hold, dropped, rereading.
    pub status_key: Option<String>,
    pub title_count: u32,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct LibraryItem {
    pub title_id: i64,
    pub name: String,
    pub cover_url: Option<String>,
    pub source_id: String,
    pub unread_count: u32,
    pub downloaded_count: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Theme {
    System,
    Light,
    Dark,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct AppSettings {
    pub theme: Theme,
    /// Pure black backgrounds in dark mode (OLED).
    pub true_black: bool,
    /// Library grid columns on phones in portrait (2–5).
    pub grid_columns_portrait: u8,
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            theme: Theme::System,
            true_black: false,
            grid_columns_portrait: 3,
        }
    }
}

#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum CoreEvent {
    FoldersChanged,
    LibraryChanged,
    SettingsChanged,
}
