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

/// Where titles appear on library covers.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum CoverTitle {
    OnCover,
    Below,
    Hidden,
}

/// What tapping a library cover does.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum CoverTapAction {
    OpenDetails,
    ResumeReading,
}

/// App settings. New fields get defaults so callers using `copy`/`with` keep compiling.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct AppSettings {
    pub theme: Theme,
    /// Pure black backgrounds in dark mode (OLED).
    pub true_black: bool,
    /// Library grid columns on phones in portrait (2–5).
    pub grid_columns_portrait: u8,
    /// Library grid columns in landscape / tablets (2–10).
    #[uniffi(default = 5)]
    pub grid_columns_landscape: u8,
    pub cover_title: CoverTitle,
    #[uniffi(default = true)]
    pub badge_unread: bool,
    #[uniffi(default = true)]
    pub badge_downloaded: bool,
    #[uniffi(default = false)]
    pub badge_tracker_status: bool,
    #[uniffi(default = false)]
    pub badge_upscaled: bool,
    /// Folder new titles go to; None = ask each time. Reset to None if the folder is deleted.
    #[uniffi(default = None)]
    pub default_folder_id: Option<i64>,
    /// Show the "All" folder first in the folder row/sidebar.
    #[uniffi(default = true)]
    pub show_all_folder: bool,
    pub tap_on_cover: CoverTapAction,
    /// Show the resume (continue reading) button on covers.
    #[uniffi(default = true)]
    pub resume_button: bool,
    /// Library refresh skips completed titles.
    #[uniffi(default = true)]
    pub refresh_ongoing_only: bool,
    /// Library refresh only on Wi-Fi / unmetered networks.
    #[uniffi(default = false)]
    pub refresh_wifi_only: bool,
    /// Refresh the library when the app opens (tracker sync on open is separate and always on).
    #[uniffi(default = false)]
    pub refresh_on_app_open: bool,
    /// Skip titles with no chapter read yet during library refresh.
    #[uniffi(default = false)]
    pub refresh_skip_unstarted: bool,
    /// Notify about new chapters found by library refresh.
    #[uniffi(default = true)]
    pub notify_new_chapters: bool,
    /// Incognito: no history, no tracker sync. Honoured by the core from M2/M3.
    #[uniffi(default = false)]
    pub incognito: bool,
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            theme: Theme::System,
            true_black: false,
            grid_columns_portrait: 3,
            grid_columns_landscape: 5,
            cover_title: CoverTitle::OnCover,
            badge_unread: true,
            badge_downloaded: true,
            badge_tracker_status: false,
            badge_upscaled: false,
            default_folder_id: None,
            show_all_folder: true,
            tap_on_cover: CoverTapAction::OpenDetails,
            resume_button: true,
            refresh_ongoing_only: true,
            refresh_wifi_only: false,
            refresh_on_app_open: false,
            refresh_skip_unstarted: false,
            notify_new_chapters: true,
            incognito: false,
        }
    }
}

#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum CoreEvent {
    FoldersChanged,
    LibraryChanged,
    SettingsChanged,
}
