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
    /// The title's key in its source; pass it with `source_id` to `manga_details`/`chapters`.
    pub key: String,
    pub unread_count: u32,
    pub downloaded_count: u32,
    /// Linked to an entry on the preferred tracker list (badge "not on AniList" when false and
    /// signed in).
    pub tracked: bool,
    /// Its tracker entry was removed on the tracker (red flag badge, Sync center).
    pub tracker_removed: bool,
    /// Its source isn't installed: an imported title not found on another source yet, or one whose
    /// source was uninstalled. "Change source" gives it one.
    pub needs_source: bool,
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
    /// Show the library as a list instead of a cover grid.
    #[uniffi(default = false)]
    pub library_list_view: bool,
    /// Incognito: no history, no tracker sync. Honoured by the core from M2/M3.
    #[uniffi(default = false)]
    pub incognito: bool,
    // Reader defaults (T4, R3), 0.2.12. The enum fields have no binding default: uniffi-bindgen-cs
    // can't express one (like `tap_on_cover`); platforms copy the core's settings, never build them.
    /// Reading mode for titles set to "Default". None = automatic (see `effective_reading_mode`).
    #[uniffi(default = None)]
    pub reader_default_mode: Option<ReadingMode>,
    /// One or two pages side by side in the paged modes.
    pub reader_page_layout: PageLayout,
    pub reader_background: ReaderBackground,
    /// How a page fits the window in the paged modes.
    pub reader_scaling: PageScaling,
    /// What a click / tap on the page does.
    pub reader_tap_zones: TapZones,
    /// Swap the previous / next zones.
    #[uniffi(default = false)]
    pub reader_invert_tap_zones: bool,
    /// Pages loaded ahead of the one on screen (0–10).
    #[uniffi(default = 4)]
    pub reader_preload_pages: u8,
    /// Space between pages in the long strip.
    #[uniffi(default = false)]
    pub reader_strip_gaps: bool,
    /// Cut a page's empty margins (`page_crop`), except in the long strip.
    #[uniffi(default = false)]
    pub reader_crop_borders: bool,
    #[uniffi(default = true)]
    pub reader_keep_screen_on: bool,
    /// Hide the reader's bars while reading (scrolling or turning pages).
    #[uniffi(default = true)]
    pub reader_hide_bars: bool,
    /// Leaving the reader on the last page of the last chapter asks to mark the title completed.
    #[uniffi(default = true)]
    pub reader_ask_mark_completed: bool,
    /// The reader's own accent color, 0xRRGGBB; None is lime. See `accent_palette`.
    #[uniffi(default = None)]
    pub accent_color: Option<u32>,
    /// Look for a new Comicly by itself (`check_app_update`). Not part of backups.
    #[uniffi(default = true)]
    pub check_for_updates: bool,
}

/// Page layout in the paged modes (T4 "Page layout").
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, uniffi::Enum)]
pub enum PageLayout {
    /// Two pages on wide windows, one otherwise.
    #[default]
    Auto,
    Single,
    Double,
}

/// Reader background (T4 / R3 "Background").
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, uniffi::Enum)]
pub enum ReaderBackground {
    #[default]
    Black,
    Gray,
    White,
}

/// How a page fits in the paged modes (T4 / R3 "Scaling").
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, uniffi::Enum)]
pub enum PageScaling {
    #[default]
    FitScreen,
    FitWidth,
    FitHeight,
    /// The image's own size.
    Original,
}

/// What clicking the page does (T4 / R3 "Tap zones").
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, uniffi::Enum)]
pub enum TapZones {
    /// Left half previous, right half next (mirrored for right to left).
    #[default]
    Halves,
    /// Outer thirds turn pages, the middle shows the controls.
    Edges,
    /// Clicks don't turn pages.
    Off,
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
            library_list_view: false,
            incognito: false,
            reader_default_mode: None,
            reader_page_layout: PageLayout::Auto,
            reader_background: ReaderBackground::Black,
            reader_scaling: PageScaling::FitScreen,
            reader_tap_zones: TapZones::Halves,
            reader_invert_tap_zones: false,
            reader_preload_pages: 4,
            reader_strip_gaps: false,
            reader_crop_borders: false,
            reader_keep_screen_on: true,
            reader_hide_bars: true,
            reader_ask_mark_completed: true,
            accent_color: None,
            check_for_updates: true,
        }
    }
}

#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum CoreEvent {
    FoldersChanged,
    LibraryChanged,
    SettingsChanged,
    /// Installed sources, source lists or available sources changed.
    SourcesChanged,
    HistoryChanged,
    /// The download queue changed (added, removed, state, order).
    DownloadsChanged,
    /// Progress of the chapter downloading now (a few per second at most).
    DownloadProgress {
        id: i64,
        pages_done: u32,
        page_count: u32,
    },
    /// A chapter finished downloading.
    ChapterDownloaded {
        source_id: String,
        manga_key: String,
        chapter_key: String,
    },
    /// A tracker account was signed in or out, or its list or waiting changes changed (M3).
    TrackersChanged,
    /// The core refreshed a tracker's token (MyAnimeList): the platform replaces the one in its
    /// secure store with `token`.
    TrackerTokenChanged {
        tracker: crate::Tracker,
        token: String,
    },
    /// Finding sources for unlinked tracker titles (3.4): `done` of `total` searched, `linked`
    /// so far. Ends with done == total.
    TrackerMatching {
        done: u32,
        total: u32,
        linked: u32,
    },
    /// Moving library titles to another source (`migrate_titles`): `done` of `total`, `moved` so
    /// far. Ends with done == total.
    Migrating {
        done: u32,
        total: u32,
        moved: u32,
    },
    /// Searching sources for titles without one (`import_backup`, `find_missing_sources`): `done`
    /// of `total`, `found` so far. `total` 0 while the file itself is being imported.
    Importing {
        done: u32,
        total: u32,
        found: u32,
    },
}

// ---------------------------------------------------------------------------------------------
// M1: onboarding, sources, titles, history
// ---------------------------------------------------------------------------------------------

/// A step of the welcome setup. Later milestones append steps; existing users then see only
/// the new ones.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum OnboardingStep {
    /// O1 Welcome.
    Welcome,
    /// O4 "Add where to read from" (source lists and sources).
    Sources,
    /// O2/O3 "Pick your preferred tracker" (M3). Not shown while the preferred tracker is
    /// signed in already.
    Tracker,
    /// O6 "Sharper pages, if you want them" (M4). Existing users see it once after updating.
    Upscaling,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct OnboardingState {
    /// Steps still to show, in order. Empty = onboarding done.
    pub pending_steps: Vec<OnboardingStep>,
}

/// A source list (Settings › Source Lists).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SourceList {
    pub url: String,
    /// Name from the list itself, or the URL's host until it has been fetched.
    pub name: String,
    pub source_count: u32,
    /// Unix seconds of the last successful fetch; None = never fetched.
    pub last_refreshed: Option<i64>,
    /// Error from the last fetch attempt, if it failed.
    pub error: Option<String>,
}

/// How much adult content a source carries (Aidoku's source content rating).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum SourceContentRating {
    Safe,
    ContainsNsfw,
    PrimarilyNsfw,
}

/// A source, installed or available from a list.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SourceInfo {
    /// Aidoku source id, e.g. `en.example`.
    pub id: String,
    pub name: String,
    /// First language, or "multi" when there are several.
    pub lang: String,
    pub languages: Vec<String>,
    /// Installed version if installed, else the newest version in the lists.
    pub version: u32,
    pub icon_url: Option<String>,
    pub content_rating: SourceContentRating,
    pub base_url: Option<String>,
    pub installed: bool,
    /// A list offers a newer version than the installed one.
    pub update_available: bool,
    pub preferred: bool,
    /// Source list the source came from; None for sideloaded or built-in sources.
    pub list_url: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ListingKind {
    /// Cover grid.
    Default,
    /// Plain list.
    List,
}

/// A browse listing offered by a source (Popular, Latest, …).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Listing {
    pub id: String,
    pub name: String,
    pub kind: ListingKind,
}

/// Aidoku's filter model.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum FilterKind {
    Text {
        placeholder: Option<String>,
    },
    Sort {
        can_ascend: bool,
        options: Vec<String>,
        default_index: Option<i32>,
        default_ascending: bool,
    },
    Check {
        name: Option<String>,
        can_exclude: bool,
        default_value: Option<bool>,
    },
    Select {
        is_genre: bool,
        uses_tag_style: bool,
        options: Vec<String>,
        /// Values to send back; when None, send the option text.
        ids: Option<Vec<String>>,
        default_value: Option<String>,
    },
    MultiSelect {
        is_genre: bool,
        can_exclude: bool,
        uses_tag_style: bool,
        options: Vec<String>,
        ids: Option<Vec<String>>,
        default_included: Vec<String>,
        default_excluded: Vec<String>,
    },
    Note {
        content: String,
    },
    Range {
        min: Option<f32>,
        max: Option<f32>,
        decimal: bool,
    },
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Filter {
    pub id: String,
    pub title: Option<String>,
    pub hide_from_header: bool,
    pub kind: FilterKind,
}

/// A filter as set by the user. Select/MultiSelect values are the option's id (or its text
/// when the filter has no ids).
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum FilterValue {
    Text {
        id: String,
        value: String,
    },
    Sort {
        id: String,
        index: i32,
        ascending: bool,
    },
    /// value: 1 = included, 0 = excluded (only when can_exclude), absent = off.
    Check {
        id: String,
        value: i32,
    },
    Select {
        id: String,
        value: String,
    },
    MultiSelect {
        id: String,
        included: Vec<String>,
        excluded: Vec<String>,
    },
    Range {
        id: String,
        from: Option<f32>,
        to: Option<f32>,
    },
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct MangaSummary {
    pub source_id: String,
    pub key: String,
    pub title: String,
    pub cover_url: Option<String>,
    /// Library title id if this title is in the library.
    pub in_library: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct MangaPage {
    pub items: Vec<MangaSummary>,
    pub has_next: bool,
}

/// One source's part of a global search.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SourceResults {
    pub source_id: String,
    pub source_name: String,
    pub items: Vec<MangaSummary>,
    pub has_next: bool,
    /// Set when this source failed; the others still return results.
    pub error: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum MangaStatus {
    Unknown,
    Ongoing,
    Completed,
    Cancelled,
    Hiatus,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ContentRating {
    Unknown,
    Safe,
    Suggestive,
    Nsfw,
}

/// Reading mode the source suggests.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, uniffi::Enum)]
pub enum Viewer {
    #[default]
    Unknown,
    LeftToRight,
    RightToLeft,
    Vertical,
    Webtoon,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct MangaDetails {
    pub source_id: String,
    pub key: String,
    pub title: String,
    pub authors: Vec<String>,
    pub artists: Vec<String>,
    pub description: Option<String>,
    pub tags: Vec<String>,
    pub status: MangaStatus,
    pub content_rating: ContentRating,
    pub viewer: Viewer,
    pub cover_url: Option<String>,
    /// Web page of the title.
    pub url: Option<String>,
    /// Library title id if the title is in the library.
    pub in_library: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Chapter {
    pub key: String,
    pub title: Option<String>,
    pub number: Option<f32>,
    pub volume: Option<f32>,
    /// Unix seconds.
    pub date_uploaded: Option<i64>,
    pub scanlators: Vec<String>,
    pub lang: Option<String>,
    pub url: Option<String>,
    pub thumbnail: Option<String>,
    /// Needs a login or purchase on the site.
    pub locked: bool,
}

/// How to load an image (cover or page): the URL plus the headers the source needs.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ImageRequest {
    pub url: String,
    pub headers: std::collections::HashMap<String, String>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct HistoryEntry {
    pub id: i64,
    pub title_id: i64,
    pub title: String,
    pub source_id: String,
    pub key: String,
    pub cover_url: Option<String>,
    /// M2: last chapter read. None in M1 (opening a title page only).
    pub chapter_key: Option<String>,
    pub chapter_label: Option<String>,
    /// Unix seconds.
    pub last_read_at: i64,
}

/// One page of a chapter (M2). Exactly one of `url` (an image to load with `headers`) and `text`
/// (a text page, e.g. an author note in Markdown) is set.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Page {
    /// 0-based position in the chapter.
    pub index: u32,
    pub url: Option<String>,
    pub text: Option<String>,
    /// Headers to send when loading `url` (Referer, User-Agent, cookies the source set, …).
    pub headers: std::collections::HashMap<String, String>,
    pub thumbnail: Option<String>,
    /// Caption shown under the page, if the source provides one.
    pub description: Option<String>,
}

/// Cookies and User-Agent the in-app browser handed over for a host (B6).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct WebSession {
    /// Host without "www."; also covers its subdomains.
    pub host: String,
    /// Cookies as `Set-Cookie`-style strings ("name=value; Path=/; …").
    pub cookies: Vec<String>,
    pub user_agent: Option<String>,
    /// Unix seconds.
    pub updated_at: i64,
}

/// Reading progress of one chapter (M2).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ChapterProgress {
    pub chapter_key: String,
    pub read: bool,
    /// Last page shown, 0-based.
    pub page: u32,
    pub page_count: Option<u32>,
    /// Unix seconds.
    pub updated_at: i64,
}

/// Where "Resume" / "Start" opens the reader.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ResumePoint {
    pub chapter: Chapter,
    /// 0-based page to open.
    pub page: u32,
    /// False when nothing of the title was read yet ("Start" instead of "Resume").
    pub started: bool,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct AdjacentChapters {
    pub previous: Option<Chapter>,
    pub next: Option<Chapter>,
}

/// How the reader lays out pages.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ReadingMode {
    LeftToRight,
    RightToLeft,
    Vertical,
    Webtoon,
}

/// A title's reading mode choice (R3 "Reading mode · this title").
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum TitleReadingMode {
    /// Follow Settings › Reader › Reading mode.
    Default,
    /// What the title is: the source's reading direction, else its tags (manhwa, manhua, webtoon,
    /// long strip → long strip), else right to left.
    Automatic,
    LeftToRight,
    RightToLeft,
    Vertical,
    Webtoon,
}
