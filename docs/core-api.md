# Core API (Rust + UniFFI)

The core lives in `core/` (crate `comicly-core`, uniffi **0.32.2**, pinned so uniffi-bindgen-cs
`v0.12.1+v0.32.2` can generate C#). Platform sessions never edit `core/`; ask in
`docs/CORE_REQUESTS.md`.

## Generated names
| Platform | Module / package | Native artifact |
|---|---|---|
| Swift | module `ComiclyCore`, FFI clang module `ComiclyCoreFFI` | `ios/Core/ComiclyCoreFFI.xcframework` (static) |
| Kotlin | package `app.comicly.core` (needs JNA `@aar`) | `android/core/src/main/jniLibs/<abi>/libcomicly_core.so` |
| C# | namespace `Comicly.Core` | `windows/Core/runtimes/win-<arch>/native/comicly_core.dll` |

Generated code and native libraries are **build outputs**: produce them in CI with the scripts
below, add their paths to your platform's `.gitignore`, never commit them.

## Build scripts
| Platform | Script | Runner needs |
|---|---|---|
| iOS | `core/scripts/build-apple.sh` | macOS, Xcode, rustup |
| Android | `core/scripts/build-android.sh` | `ANDROID_NDK_HOME`, `cargo install cargo-ndk`, rustup |
| Windows | `core/scripts/build-windows.ps1` | Windows, MSVC (VS Build Tools with ARM64), rustup |

`PROFILE=debug` builds faster for PR checks; release is the default. Cache `core/target` and
`~/.cargo` in CI (`Swatinem/rust-cache@v2` with `workspaces: core`).

## Surface (M0)
```
core_version() -> String

record CoreConfig { data_dir: String }            // app's private data directory
object Core {
  constructor new(config) throws CoreError        // opens <data_dir>/comicly.db, migrates
  constructor in_memory() throws CoreError        // previews and tests
  subscribe(listener: EventListener)              // callbacks may come from any thread
  folders() -> [Folder]                           // tracker folders first (fixed order), then custom in user order
  reorder_folders(ids: [i64])                     // every custom folder id once; else FolderNotFound/FolderLocked
  library_count() -> u32                          // count for the "All" folder
  create_folder(name) -> Folder
  rename_folder(id, name)                         // custom folders only
  delete_folder(id)                               // custom folders only; titles stay in library
  library(folder_id: i64?) -> [LibraryItem]       // null = All
  settings() -> AppSettings
  set_settings(AppSettings)
}
callback interface EventListener { on_event(event: CoreEvent) }

enum FolderKind { TrackerStatus, Custom }
record Folder { id: i64, name, kind, status_key: String?, title_count: u32 }
  // status_key ∈ reading, planning, completed, on_hold, dropped, rereading (tracker folders)
record LibraryItem { title_id: i64, name, cover_url: String?, source_id, unread_count: u32, downloaded_count: u32 }
enum Theme { System, Light, Dark }
record AppSettings {
  theme: Theme, true_black: bool,
  grid_columns_portrait: u8 = 3,        // clamped 2–5
  grid_columns_landscape: u8 = 5,       // clamped 2–10 (tablets, landscape, Windows)
  cover_title: CoverTitle,              // OnCover (default) | Below | Hidden
  badge_unread = true, badge_downloaded = true, badge_tracker_status = false, badge_upscaled = false,
  default_folder_id: i64? = null,       // null = ask; reads back null if that folder was deleted
  show_all_folder = true,
  tap_on_cover: CoverTapAction,         // OpenDetails (default) | ResumeReading
  resume_button = true,
  refresh_ongoing_only = true, refresh_wifi_only = false,
  refresh_on_app_open = false, refresh_skip_unstarted = false, notify_new_chapters = true,
  incognito = false,                    // stored now; history/sync honour it from M2/M3
}
// Fields after grid_columns_portrait have defaults in Kotlin/C#/Swift, except the two enums.
// Always start from settings() and copy/modify; don't build AppSettings from scratch.
enum CoreEvent { FoldersChanged, LibraryChanged, SettingsChanged }
error CoreError { Database, FolderNotFound, FolderLocked, InvalidName, DuplicateName }
```

Calls are synchronous and fast (local SQLite). Call them off the main thread anyway
(Swift `Task.detached`/actor, Kotlin `Dispatchers.IO`, C# `Task.Run`) — later milestones add
network calls behind the same pattern. Event callbacks arrive on the calling thread of the
mutating call; hop to the UI thread yourself.

## Changelog
- **0.1.1** (M0 core requests): extended `AppSettings`, `reorder_folders`, `library_count`,
  C# types are `public` (drop `InternalsVisibleTo`), `build-android.sh` works on Linux.

- **0.1.2**: `refresh_on_app_open`, `refresh_skip_unstarted`, `notify_new_chapters` (Android T3 rows).

## Roadmap
M1 sources (Aidoku WASM runtime, comix.st), M2 reader + downloads, M3 trackers + sync,
M4 upscaling scheduling, M5 backups import. The surface grows per milestone; breaking changes
are announced in this file.

## M1 draft (core 0.2.0) — subject to change until it's on main
All calls stay synchronous. Anything that touches the network blocks, so call it off the UI thread.
Network errors come back as `CoreError::Network(String)` and source errors as `CoreError::Source(String)`.
```
// Onboarding
onboarding_state() -> OnboardingState { pending_steps: [OnboardingStep] }   // Welcome, Sources (M3: Tracker, FirstSync; M4: Upscaling)
complete_onboarding_step(step)

// Source lists (Settings › Source Lists). "Comicly Official" is pre-added.
source_lists() -> [SourceList { url, name, source_count }]
add_source_list(url) -> SourceList            // fetches and validates
remove_source_list(url)
refresh_source_lists()

// Sources
available_sources() -> [SourceInfo]           // from every list: id, name, lang, version, icon_url, content_rating, installed, update_available
installed_sources() -> [SourceInfo]           // preferred first, then user order
install_source(id) / update_source(id) / uninstall_source(id)
set_preferred_source(id) / reorder_sources(ids)
source_listings(source_id) -> [Listing { id, name }]
source_filters(source_id) -> [Filter]         // Text, Select, Sort, Check, Group (Aidoku filter model)
browse(source_id, listing_id: String?, query: String?, filters: [FilterValue], page: u32) -> MangaPage { items: [MangaSummary], has_next }
global_search(query) -> [SourceResults { source_id, items, error? }]   // preferred source first
  // streaming variant: global_search_async(query, listener) pushes SourceResults as each source finishes

// Titles
manga_details(source_id, key) -> MangaDetails { key, title, authors, artists, description, tags, status, content_rating, cover_url, url, in_library: i64? }
chapters(source_id, key) -> [Chapter { key, title?, chapter?: f32, volume?: f32, date_uploaded?, scanlators, lang, url? }]
add_to_library(source_id, key, folder_ids: [i64]) -> i64 (title_id)
remove_from_library(title_id)
title_folders(title_id) -> [i64] / set_title_folders(title_id, [i64])
image_request(source_id, url) -> ImageRequest { url, headers: {String: String} }   // load covers/pages with these headers

// History (incognito records nothing)
record_opened(title_id_or_source_key)        // M1: opening a title page; M2 adds chapter/page
history(limit, offset) -> [HistoryEntry { title, source_id, key, cover_url, chapter?, last_read_at }]
remove_history(entry_id) / clear_history()
```
Events add `SourcesChanged` and `HistoryChanged`. `LibraryChanged` also fires on add and remove.
