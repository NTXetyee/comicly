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
| iOS | `core/scripts/build-apple.sh` | macOS, Xcode (its libclang), rustup |
| Android | `core/scripts/build-android.sh` | `ANDROID_NDK_HOME`, `cargo install cargo-ndk`, libclang (`apt install libclang-dev`), rustup |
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

## What the Komga client asks a server for (0.38.0)
Everything `source/komga.rs` uses, for a server that answers like a Komga (1.30.3). Sign-in: `X-API-Key` or Basic, on every call and every picture.

| Call | What is read |
|---|---|
| `GET /api/v2/users/me` | 401 without a valid sign-in; else any `id` |
| `GET /api/v1/libraries` | `id`, `name`. Ids are random, lasting and the same whatever address the server has: the source is `komga.<id>` |
| `POST /api/v1/series/list?page&size=50[&sort]`, `{"condition":{"libraryId":{"operator":"is","value":…}},"fullTextSearch":"…"}` | `content[]`: `id`, `name`, `metadata.title`. Sorts: `metadata.titleSort,asc`, `lastModified,desc`, `created,desc`; none with a search |
| `GET /api/v1/series/{id}`, `/series/{id}/thumbnail` | `metadata` (title, summary, status, readingDirection, ageRating, language, genres, tags), `booksMetadata` (authors with role, summary) |
| `POST /api/v1/books/list?page&size=500&sort=metadata.numberSort,asc`, `{"condition":{"seriesId":{"operator":"is","value":…}}}` | `content[]`: `id`, `name`, `created`, `metadata` (title, numberSort, releaseDate), `media.pagesCount`, `readProgress` (page from 1, completed) |
| `GET /api/v1/books/{id}/pages`, `/pages/{number}[?convert=jpeg]` | `number`, `mediaType`; the picture |
| `PATCH /api/v1/books/{id}/read-progress` with `{"page":n,"completed":false}` or `{"completed":true}`; `DELETE` | nothing |

Of a list only `content` is needed: without `last`, a page shorter than `size` ends it. Page counts may be 0 or missing. The field `message` of an error is shown to the
reader ("The server says: …"), for example that a site's browser check has to be passed at the PC.

## Changelog
- **0.38.0** (Komga servers; joined with Windows' 0.37.0). `add_server(address, ServerSignIn::Password { user, password } | ApiKey { key }) -> AddedServer { server, secret }` 🌐
  takes an address as people type it and makes every library of the server a source (`komga.<library id>`, the same on every device), so Browse, library, reader and
  downloads work as they are. Keep `secret` in Keychain / Keystore / PasswordVault under `server.url` and hand it back at every start with
  `use_server_sign_in(url, secret?)`; it is never in the database, a backup or device sync. `servers()`, `refresh_server(url)` 🌐, `remove_server(url)` (titles stay; delete the
  secret too), `is_server_library(source_id)`: removed with its server, not uninstalled. Reading is told to the server a few seconds after the last page turn and waits while
  it is off; its own places come in with a title's chapters, the further one counts; nothing of both in incognito. Titles from servers are not in device sync yet.
  New errors: `Server(text)`, for the user as it is, and `ServerSignedOut(url)`: ask for the sign-in again. Page images carry the sign-in in their headers.
  Database migration 17. Tested with Komga 1.30.3: `COMICLY_KOMGA="address|user|password" cargo test a_real_komga`, with the test comics named in that test.
  Also new: the Cargo feature `sources`, on by default. `--no-default-features` leaves out source lists, packages and the interpreters, for the App Store version; own files and
  servers stay. Every call is still there, and those about lists and packages fail before asking the network. `sources_included()` tells an app to show nothing about sources.
  A source in an imported backup is passed over; its titles come in and say they need one.
- **0.37.0** (Windows v2.1; 0.36.0 is on the iOS branch). When a device joins the sync, a series both have from **different sources** (the same exact name,
  once on each side) moves here to the other device's source, as with "Change source". It stays, and is then there twice, when the other source doesn't go as
  far as was read here, when chapters of it are downloaded, or when the languages differ. `DeviceSyncResult.titles_moved` counts them: show it.
- **0.35.0** (Windows v2.1). No new calls: joins 0.34.0 (iOS) and 0.33.0 (Android) with the Windows branch.
- **0.34.0** (Google Drive on iOS). `google_drive_app_redirect() -> String?`: the address an iOS sign-in comes back to; hand it to
  `google_drive_sign_in_url` and give its scheme to the system's sign-in window. The iOS client has no secret; its ID comes from
  `COMICLY_GOOGLE_CLIENT_ID` at build time. Without one nothing is offered.
- **0.33.1** (joins `ios/v1`'s 0.32.1 with 0.33.0; no API change).
- **0.33.0** (Google Drive on Android). Google wants Android apps to sign in with the system's own window, which only gives short-lived access tokens:
  `google_drive_connect(access_token, device_name)` 🌐 turns syncing on, `google_drive_use_access_token(token?)` hands over a fresh one before every
  `sync_devices()` and before signing out. None, or one that Google refuses: `needs_sign_in`. Nothing changes for Windows. `google_drive_available()` is about
  the browser sign-in only; Android asks the system instead.
- **0.32.1** (joins `ios/v1` with 0.32.0; no API change). A cancelled or failed download leaves no empty folders behind.
- **0.32.0** (owner feedback, 2027-01-02). `crop_fits(source_id, manga_key) -> bool`: "Crop borders" now also works in the long strip, unless the title is a webtoon.
  Ask it instead of comparing the mode, also for showing the switch. And no API change: a read oneshot that its source numbers 0, or not at all, counts as 1
  chapter for every tracker (it was sent as 0), and the tracker's 1 marks it read.
- **0.31.2** (own files on iOS; no API change). When the data folder moved (every iOS update does that), own files inside it are found again: their
  chapter keys, reading and covers follow. An app that keeps copies of own files must keep them under `data_dir`.
- **0.31.1** (joins the iOS branch, 0.24.0 below; no API change). `Core::new` corrects stored file paths when the data folder moved.
- **0.31.0** (joins two branches that were both called 0.30.0: Google Drive and crop borders from Windows, app updates from Android). New:
  `app_update_checked_at() -> time?`, for "Checked today". On a PC or phone under test, `COMICLY_UPDATE_FEED=http://127.0.0.1:<port>/…` stands in for
  GitHub; any other address is ignored.
- **0.31.0** (v2.1, sync through Google Drive without its app; `google_drive.rs`). `google_drive_available()` (false in a build without
  `COMICLY_GOOGLE_CLIENT_ID`: show nothing about it), `google_drive_sign_in_url(redirect_uri)`, `google_drive_finish_sign_in(callback_url, device_name)
  -> token` (turns syncing on; keep the token in Keychain / Keystore / Credential Manager), `google_drive_use_token(token?)` at every start. Then
  `sync_devices()` as before, but nothing tells when another device wrote: ask every few minutes and when the app comes back. `DeviceSyncState` has
  `google_account` (syncing is on when this or `folder` is set) and `needs_sign_in`. `set_device_sync(None, …)` signs out; delete the stored token then.
  `rename_sync_device(name)` renames without a folder. Scope `drive.appdata`: a hidden folder of our own, nothing else in the Drive.
- **0.31.0** (v2.1, also). `reader_crop_borders` is **on** by default, also for libraries from 0.28 and 0.29, whose stored "off" is ignored.
  `backup_before_update()`: call it before the app installs a new version of itself.
- **0.30.0** (Comicly updates itself; `app_update.rs`). `check_app_update(platform, running, file_name, now) -> AppUpdate?` 🌐 looks at this repo's published releases
  (`android-v…`, `windows-v…`; drafts and pre-releases don't count). `now = false` for the check by itself: at most once a day, None while
  `AppSettings.check_for_updates` (new, on; not in backups) is off. `file_name` may hold `{version}`: `Comicly-Setup-v{version}-x64.exe`.
  `download_app_update(update, folder) -> path` 🌐 keeps the file only if size and SHA-256 are the ones GitHub gives. Installing is each platform's own part.
- **0.29.1** (no API change; 0.26.1 on the Android branch). `read_backup` also counts titles on a source that the file doesn't list (it was uninstalled before the backup, or
  Aidoku gave no name for it): `titles_to_match` and `sources_missing` left them out, so the preview promised less than the import then said.
- **0.29.0** (v2, also). Opening a library that a newer Comicly made fails with `CoreError.Database` ("it was made by a newer version…") instead of
  working on it. Show the message; don't write an automatic backup then.
- **0.29.0** (v2, the language on every title; `languages.rs`). `title_languages() -> TitleLanguages`: a language code ("tr") or "multi" by source id, and
  the titles of multi-language sources whose chapters are all in one language. Ask again after `SourcesChanged` and `LibraryChanged`, and keep it
  in memory: covers look it up while scrolling. Additive.
- **0.29.0** (v2, MangaBaka as the preferred tracker). `preferred_tracker_choices()` has `MangaBaka` too: platforms that build the list from it only
  need its texts, and a score out of 100. Its list comes in and changes go back like for the other four. Saving to MangaBaka sends only what
  differs, so "considering" and a half chapter stay as they are there; a "busy" answer is waited out. No new calls.
- **0.28.0** (v2, sync between devices; `device_sync.rs`, migration 16). `set_device_sync(folder?, device_name)`, `device_sync_state()`, `sync_devices() ->
  DeviceSyncResult` (blocks; call it after the start, some seconds after a change, when a `*.comiclysync` file in the folder changes, and when the app goes to
  the background). Each device writes `Comicly Sync/<id>.comiclysync` and reads the others'.
- **0.28.0** (v2, your own files; `own_files.rs`, `source/files.rs`). `add_files(paths, folder_ids) -> AddFilesResult` (files and folders; blocks),
  `own_files_source()` (the source id; it isn't among the installed sources), `own_page(url) -> bytes` for `comicly-file:` page and cover URLs. Pages of PDFs
  are `comicly-pdf:///<path>?page=n`: the platform draws them, and tells the core how many there are (`set_pdf_reader`, call it at start).
  `CoreError.File` says why a file can't be read. Titles of this source have nothing to download, no web page and no other source.
- **0.28.0** (v2, also). Setting `accent_color` (0xRRGGBB, none = lime) and `accent_palette(color) -> AccentPalette`: the shades to draw with in dark and
  light themes, readable whatever was picked. Never use the raw color for text.
- **0.28.0** (v2: crop borders). `page_crop(gray, width, height) -> PageCrop?`: the part of a decoded page without its empty margins (one byte of
  brightness per pixel). Setting `reader_crop_borders` (off); platforms leave the long strip alone. `UpscaleKey.cropped` (default false) keeps upscaled
  pages with and without margins apart. Additive.
- **0.27.0** (the Windows installer). `remove_all_downloads(data_dir)`, a function without a `Core`: deletes every downloaded chapter of
  that library in whichever folder it is, for uninstalling. Additive.
- **0.26.0** (M5: backups and imports; `backup.rs`, `backup_formats.rs`, migration 14).
  - `create_backup(path)`, `backup_file_name()`; `backup_settings()` / `set_backup_settings()`, `automatic_backup(default_folder)`: call it after
    start and hourly, the core decides whether one is due (once a day, when something changed; the last 7 are kept).
  - `read_backup(path) -> BackupSummary` (changes nothing), `import_backup(path, use_settings) -> ImportResult` (blocks, network),
    `cancel_import()`, event `Importing { done, total, found }`. Reads Comicly, Mihon/Tachiyomi, Aidoku and Paperback, told apart by content.
    An import only adds; a backup goes to `<data>/backups/` first. Titles of Mihon and Paperback get source ids `mihon:<id>` and
    `paperback:<name>` until they are matched to an installed source.
  - `titles_without_source()`, `find_missing_sources()`; `LibraryItem.needs_source`.
  - A match needs more than the name: the author must fit when both sides give one, and the source must go as far as was read.
  - The tracker gets nothing from an import: `imported_titles_to_send()` lists them, `send_imported_titles()` sends the sure ones (the rest stay listed). Reading past the imported chapter sends as usual.
  - Backups never hold sign-ins, site cookies, downloads, or source settings whose key looks like a sign-in.
  - `CoreError::Backup`. Moving a title to another source no longer leaves its old History row behind.
- **0.25.1** (no API change). Cached pages of Anime4K get a new key: on Windows it now restores a page before upscaling it, and pages
  cached without that are upscaled again. A platform whose Anime4K only upscales should add the Restore shader too.
- **0.25.0** (JavaScript for sources; no API change). The `js::context_*` imports run on QuickJS (`rquickjs`): a bare engine
  without page, network or timers, one thread per context, stopped after 30 s a call, at most 256 MB. A source's contexts now live on
  between its calls (the newest four). `js::webview_*` stays a stub ("a hidden web page is not supported yet"), and so does
  `canvas`. **Building for Android and iOS now needs libclang** (the bindings are generated there). 0.24.0 is on
  the iOS branch (`006a5d3`) and not part of this one.
- **0.24.0** (iOS). `Core::new` corrects the file paths kept in the database (downloads, upscaled pages, tracker
  backups) when `data_dir` isn't the folder it was last time. iOS gives the app's folder a new path with every update,
  so without this an update would lose every download. The last folder is kept in the setting `data_dir`; only paths
  whose file is there under the new folder change. No API change, and nothing to do on Windows and Android.
- **0.23.1** (Windows build only; no API change). The C runtime is linked into `comicly_core.dll`
  (`core/.cargo/config.toml`), so it no longer needs `vcruntime140.dll` on the PC. Android and iOS are unaffected.
- **0.23.0** (W9.2). `upscale_store_file(key, file) -> path`: like `upscale_store`, for an upscaled page the
  platform already wrote to a file. The file is moved into the cache (copied when it is on another drive).
- **0.22.0** (MangaDex no longer offered; owner, 2026-12-18, QUESTIONS #30). MangaDex rejects the
  sign-ins of personal API clients (B19), so it never worked for users. `manual_trackers` leaves it out,
  and `manual_search` / `manual_track` / `manual_save` / `manual_remove` refuse it ("MangaDex isn't
  offered"). `Tracker::MangaDex` keeps its place in the enum (ordinal 5) and its code stays, so stored
  data and bindings don't change; platforms drop its settings card and sign-in.
- **0.21.0** (MangaBaka, the last M3 tracker; QUESTIONS #28). New `Tracker::MangaBaka` (appended, so
  the other values keep their numbers), edited by hand like MyAnimeList and not a preferred choice.
  Sign-in is the web flow: `tracker_sign_in_url(MangaBaka)` (authorization code + PKCE S256 on
  Comicly's public client, scopes openid profile library.read library.write offline_access),
  `tracker_redirect_uri` = `comicly://auth/mangabaka`, `tracker_is_redirect`, then
  `tracker_sign_in(MangaBaka, redirect)` (checks state and issuer). The token is a JSON blob
  {access, refresh, expires_at} for the secure store. Access tokens last 7 days and are refreshed a
  day early; refresh tokens rotate, so only one refresh runs at a time and the new blob comes back
  through `CoreEvent::TrackerTokenChanged` at once (store it: the old one is retired). Search,
  track, save, refresh and remove go through the `manual_*` calls; `score_max` is 100 (MangaBaka
  rates 0–100) and `has_progress` is true. The list is backed up before the first change of the day.
  New dependency: `sha2` (PKCE).
- **0.20.1** (fix). An installed source without its own icon (the seeded demo source, a `.aix`
  install) reports its source-list entry's icon in `installed_sources()`, instead of none. No API change.
- **0.20.0** (Export as CBZ, owner request 2026-12-17). `export_file_name(source_id, manga_key,
  chapter_keys)` suggests "Title - Vol. 1 Ch. 5.cbz" for one chapter, "Title - 3 chapters.zip" for
  several. `export_cbz(source_id, manga_key, chapter_keys, dest, progress)` writes a CBZ (one
  chapter) or a ZIP of CBZs (several) in reading order: downloaded chapters from disk (upscaled
  pages included), the others fetched from the source; images stored as they are, plus
  ComicInfo.xml. Blocking; `ExportProgress::progress(done, total)` returning false stops it and
  removes the partial file (returns false).
- **0.19.0** (M4 upscaling, part 3: Anime4K). `PageUpscaler::upscale` takes the model too:
  `upscale(image, model, scale, skip_taller_than)`. "Download upscaled" bakes with the model in
  Settings › Upscaling; the platform may fall back to the other model where the chosen one can't run.
- **0.18.0** (M4 upscaling, part 2: Download upscaled). `enqueue_upscaled_downloads(source_id, manga_key,
  chapters)` queues chapters to download and then upscale at the settings' scale (already downloaded:
  upscale only; already upscaled: skipped; already queued: upscaled too). After the download the chapter is
  readable offline and waits as `DownloadState::WaitingToUpscale`, then `Upscaling` (`pages_done` counts
  upscaled pages, `DownloadProgress` as for downloads); `DownloadItem.upscale` is the scale (0 = plain).
  The core calls the platform's upscaler through the new foreign trait `PageUpscaler::upscale(image,
  scale, skip_taller_than) -> BakeOutcome { Done { png } | Skipped | Unavailable | Failed { reason } }`;
  register it with `set_page_upscaler(…)` / `clear_page_upscaler()`. Pages are saved next to the
  originals (`0001.x2.webp`) and the manifest switches over when the chapter is done, then the originals go;
  skipped pages keep the original. `Unavailable` keeps the chapter waiting (retried after a minute); a
  failure marks it failed and `retry_download` puts it back to waiting. Baking waits while downloads are
  paused, with no upscaler, and by the power rules: `set_power_state(on_battery, battery_saver)` from the
  platform plus the new settings `pause_in_battery_saver` (on) and `bake_format` (`BakeFormat::WebpLossless`
  (libwebp, about a third smaller than PNG) / `Png`). `upscaled_chapters(source_id, manga_key) ->
  [ChapterUpscaled { chapter_key, scale }]` for the "Upscaled 2×" badge. `delete_downloads` also takes a
  waiting chapter off the queue. Schema 13: `download.upscale`, state `bake`, `downloaded.upscaled`. New
  dependencies: `png`, `libwebp-sys` (C, built with `cc` like SQLite). Breaking for exhaustive matches on
  `DownloadState` and for code that constructs `UpscaleSettings` or `DownloadItem`.
- **0.17.0** (M4 upscaling, part 1). The core side of design chapter 5 except baking. `upscale_settings()` /
  `set_upscale_settings(UpscaleSettings)` for T5: `while_reading` (off), `model` (`UpscaleModel::AnimeVideoV3`
  / `Anime4K`), `scale` 2–4, `pages_ahead` 0–10 (3), `skip_taller_than` px (4000, 0 = none),
  `cache_limit_mb` (500, min 50), `only_while_charging`, `show_original_while_held`.
  `title_upscale(source_id, manga_key)` / `set_title_upscale(…, TitleUpscale { on, model, scale })` for R3:
  a title follows the settings until it has its own choice. `upscale_order(current, count, ahead,
  forward)`: the page on screen, then the look-ahead in reading direction. Disk cache in
  `<data>/upscale-cache`: `upscale_cached(UpscaleKey) -> Option<path>`, `upscale_store(UpscaleKey, png)
  -> path` (drops least recently used pages past the limit), `upscale_cache_size()`,
  `clear_upscale_cache()`. Inference stays native. Schema 12: `title_upscale`, `upscale_cache`. `OnboardingStep::Upscaling` (O6)
  comes last in `onboarding_state()`; people who finished onboarding see that one step once. Additive
  except for exhaustive matches on `OnboardingStep`.
- **0.16.0** (L10 Updates feed, CORE_REQUESTS #12). `refresh_library() -> LibraryRefreshResult` fetches the
  chapters of every library title from its source (sources side by side, one title at a time per
  source), skipping what the settings say: `refresh_ongoing_only` (source status Completed or
  Cancelled; the status is now kept per title whenever details are fetched) and
  `refresh_skip_unstarted` (nothing read or opened). Titles whose source fails count in `failed`;
  nothing else stops the run. `LibraryRefreshResult { checked, skipped, failed, new_chapters,
  updated_titles }`, the names sorted by most new chapters, for the notification. It does not pull
  the tracker: a library refresh (F5, Refresh, app open) calls `tracker_sync` too.
  `chapter_updates(limit, offset) -> [ChapterUpdate]`: chapters a library title gained, newest
  first (`title_id, title, source_id, manga_key, cover_url, chapter, found_at, read, downloaded`).
  Any chapter fetch counts, not only a refresh: opening a title page that shows a new chapter adds
  it too. The first fetch of a title, and a fetch where every key changed (a source update), add
  nothing. Removed titles and chapters the source dropped leave the list. Emits LibraryChanged.
  Schema 11: `title.status`, `chapter_update`. Additive.
- **0.15.1** MangaDex sign-in: when MangaDex hands out a token that names no account ("Invalid
  token sub format"), the error says so in plain words and suggests trying later or a new personal
  client (B19 of the 2026-12-17 Windows test).
- **0.15.0** (M3 sync triggers). `tracker_pull_title(title_id) -> bool`: the design's "Title page opens"
  pull. Fetches just that title's entry from the preferred tracker and applies it with the full
  pull's rules (3.2: progress raised or lowered, status folder, score stored; gone from the list =
  flagged, kept). Returns whether the library title changed; does nothing when the title isn't
  linked or the user is signed out. Additive.
- **0.14.0** (M3: any preferred tracker, T7/T13/O5). The preferred tracker can now be AniList,
  MyAnimeList, Kitsu or MangaUpdates (`preferred_tracker_choices()`; MangaDex can't: it keeps no
  chapter count and its ids are UUIDs). New `preferred_tracker()` (default AniList) and
  `set_preferred_tracker(tracker)`: the new one must be signed in; changes still waiting for the old
  one are sent first, and if they can't be, nothing switches and the error says why. Switching changes
  nothing on either tracker: the old tracker's linked titles become `manual_track` entries ("the old one
  becomes manual-only"), the new tracker's manual entries become linked titles. Then call
  `tracker_sync(new, true)`: it pulls the whole new list (with a backup first), files titles in tracker
  folders and starts matching. All sync calls (`tracker_sync`, `tracker_titles`, `tracker_link`,
  `tracker_search`, `tracker_send_now`, `tracker_backup_path`, `tracker_list`, `tracker_export`…) take the
  preferred tracker and refuse the others; the worker, matching and "put added titles on the list" follow
  it. `manual_trackers()` lists every tracker but the preferred one, so **AniList shows up there** when
  it isn't preferred (search, track, save, refresh, stop all work for it; its score is the raw 0–100,
  `score_max` 100). For MyAnimeList, Kitsu and MangaUpdates as preferred, each queued change goes out as
  the entry's whole state (status, chapters, score in 0–10). `TrackedTitle.score` is in the tracker's
  own scale. MangaUpdates' list pull has no covers or other names (its list search doesn't send them),
  so matching uses the main name only. `TrackerEntry.remote_status` is now always in AniList's words.
  New `tracker_overview(tracker)` → `TrackerOverview {total, linked, need_a_look, waiting, removed,
  folders, pulled}` for the sync progress screen (O5 and Settings), read without the network; refresh it
  on `TrackerMatching` and `TrackersChanged`. `onboarding_state()` skips the Tracker step when the
  preferred tracker is signed in.
- **0.13.0** (M3 onboarding). New `OnboardingStep.Tracker` (O2/O3 "Pick your preferred tracker";
  exhaustive matches need a new arm). `onboarding_state()` now lists Welcome, Tracker, Sources in the
  design's order. The Tracker step is left out while AniList (the preferred tracker) is signed in, so
  existing users who are connected never see it; others see it once, then mark it done with
  `complete_onboarding_step(Tracker)` whether they connected or skipped. Android and iOS still assert
  `[Welcome, Sources]` in their tests and need the new case when they take this core.
- **0.12.0** (M3: MangaDex, tracked by hand). New `Tracker.MangaDex` (key `mangadex`; exhaustive
  matches need a new arm), last in `manual_trackers()`. New field `ManualTracker.has_progress`: false for
  MangaDex, which keeps only a reading status and a 1–10 rating per title (no chapter count), so hide the
  chapters field there; its `behind` is always 0 and its entry's `progress` 0.
  MangaDex has no sign-in for apps: each user registers a **personal API client** on mangadex.org
  (Settings › API clients, approved by MangaDex). New `tracker_sign_in_client(tracker, client_id,
  client_secret, username, password)` signs in with it (OAuth password grant). The password is sent once
  and never stored. The returned token blob holds the access and refresh tokens **and the user's client id
  and secret** (a refresh needs them), so it goes only to the secure store; the core refreshes it (access
  tokens last 15 minutes) and emits `TrackerTokenChanged`. `tracker_sign_in_password` refuses MangaDex.
  Re-reading is MangaDex's `re_reading`. Before the first write each day every status and rating is saved
  to `tracker-backups/mangadex-*.json`; nothing is sent if that fails. Stop tracking with "remove from
  list" clears the status and the rating.
- **0.11.0** (M3: MangaUpdates, tracked by hand). New `Tracker.MangaUpdates` (key `mangaupdates`;
  exhaustive matches need a new arm). It is in `manual_trackers()` after Kitsu, and
  `manual_search/track/save/refresh/stop` work for it like Kitsu. Sign in with
  `tracker_sign_in_password(MangaUpdates, username, password)`: the username, not the email. The password
  goes to MangaUpdates once and is never stored; the token blob (a session token, no refresh) goes to the
  secure store. A dead session comes back as `TrackerSignedOut`. No client id or secret.
  Statuses are MangaUpdates' lists: Reading (Re-reading goes here too; there is no re-reading list), Wish
  = Plan to Read, Complete, Unfinished = Dropped, On Hold; a custom list reads as Reading. The score is the
  user's own rating, whole points 1–10 (0 clears it). `chapters` is known only for a finished series.
  Before the first write each day every list (the five default ones and the user's own) is saved to
  `tracker-backups/mangaupdates-*.json`; nothing is sent if that fails.
- **0.10.1** (no API change). Kitsu: when a sign-in is refused and a username was entered, the error
  says Kitsu signs in with the account's email address.
- **0.10.0** (M3: Kitsu, tracked by hand). New `Tracker.Kitsu` (key `kitsu`; exhaustive matches need a
  new arm). It is in `manual_trackers()`, and `manual_search/track/save/refresh/stop` work for it like
  MyAnimeList. Kitsu takes half points: the 0–10 score maps to its ratingTwenty 2–20 (0 = no score).
  New `tracker_sign_in_password(tracker, username, password)` signs in with the user's email (or
  username) and password (OAuth password grant, no client secret). The password is sent once and never
  stored. It returns `TrackerSignIn` like `tracker_sign_in`, and the token blob goes to the secure store.
  Refreshed tokens come back through `TrackerTokenChanged`. `tracker_sign_in_url` and `tracker_sign_in`
  return an error for Kitsu. The list is backed up before the first write each day.
  Fix: as 0.8.1 promised, signing in to a manual tracker as another account now drops the old account's
  manual links. Before, nothing cleared them.
- **0.9.0**. New: `mark_title_completed(title_id)` marks every chapter read, moves a library title to the
  Completed folder and queues progress + Completed for the preferred tracker. New setting
  `reader_ask_mark_completed` (default true): leaving the reader on the last page of the last chapter asks
  to mark the title completed.
- **0.8.2** (no API change). Fix: when the tracker is ahead of the source's chapters, every pull marked
  the same read chapters again, counted the title as updated and wrote a new "changed on AniList" entry to
  the sync log. A pull now marks read only unread chapters, and clears only read ones.
- **0.8.1** (no API change). MyAnimeList: the list is backed up to `tracker-backups/myanimelist-*.json`
  before the first change each day; nothing is sent if that fails (decision 25). A failed code
  exchange shows MyAnimeList's reason. The state must match. Only one token refresh runs at a time.
  Signing in as another account clears the old account's manual tracking.
- **0.8.0** (M3 slice 5: MyAnimeList, tracked by hand). New `Tracker.MyAnimeList` (exhaustive matches
  need it). New calls: `manual_trackers`, `manual_search`, `manual_track`, `manual_save`, `manual_refresh`,
  `manual_stop`, `tracker_is_redirect`. New records: `ManualTracker`, `ManualEntry`, `ManualSearchResult`.
  New event: `CoreEvent.TrackerTokenChanged`. AniList-only calls (sync, list, link, backups, search) refuse
  other trackers. See "M3 slice 5".
- **0.7.0** (M3 slice 4: Sync center, tracking sheet, add creates the entry). New: `sync_log`,
  `sync_undo`, `tracker_update`, `tracker_search`, `tracker_track`, `tracker_remove_entry`,
  `title_cover_fallback`; records `SyncLogItem`, `TrackerSearchResult`; enum `SyncLogKind`; `SyncKind.Score`
  (exhaustive matches need it). `LibraryItem` gains `tracked` and `tracker_removed`, and its `cover_url`
  falls back to the tracker's cover. **Behaviour change (decision 27):** marking chapters unread lowers
  the tracker when the highest chapter read goes down. See "M3 slice 4".
- **0.6.0** (change source, M10). `migration_search`, `migrate_title`, `migrate_titles` and the records
  `MigrationCandidate`, `MigrateOptions`, `MigrateResult`, `MigrateBatchResult`; new event
  `CoreEvent.Migrating { done, total, moved }` (exhaustive matches need it). See "Change source".
- **0.5.0** (M3 slice 3a: automatic matching, 3.4). After a sync, unlinked AniList entries are searched for
  in the installed sources (preferred first) and confident matches link by themselves. New event
  `CoreEvent.TrackerMatching { done, total, linked }` (exhaustive matches need it). See "M3 matching".
- **0.4.0** (M3 slice 2: two-way AniList sync). `tracker_sync`, linking, the sync queue and list backups;
  reading, tracker folder moves and removal now queue changes for AniList. See "M3 sync". Not purely
  additive: `TrackerEntry` gains `entry_id`, and `tracker_export` now writes AniList's whole answer under
  `list` (every field, so a backup can restore dates, notes and custom lists). Signing in as a different
  account than last time clears the old account's list, links and waiting changes.
- **0.3.1** (no API change): Comicly's AniList client id (60281, registered by the owner) is built in, so
  sign-in works in every build. `COMICLY_ANILIST_CLIENT_ID` at build time still overrides it.
- **0.3.0** (additive, starts M3; `CoreEvent` and `CoreError` gain cases, so exhaustive matches need them):
  AniList sign-in, the stored account and a read-only list pull, plus `cancel_all_downloads`. See "M3 trackers".
  Nothing writes to a tracker yet.
- **0.2.12** (changes the 0.2.9 mode API, which no app had used yet): reader settings and a per-title reading mode
  choice. `TitleReadingMode { Default, Automatic, LeftToRight, RightToLeft, Vertical, Webtoon }` replaces
  `Option<ReadingMode>` in `title_reading_mode` / `set_title_reading_mode`. `effective_reading_mode` resolves Default
  through the new `AppSettings.reader_default_mode` (None = automatic). Automatic now also reads Manhwa / Manhua /
  Webtoon / Long Strip tags as long strip when the source gives no viewer. `AppSettings` gains reader fields (defaults
  in the core; the four enum fields have no binding default because uniffi-bindgen-cs can't express one): `reader_page_layout`, `reader_background`, `reader_scaling`, `reader_tap_zones`,
  `reader_invert_tap_zones`, `reader_preload_pages` (0–10), `reader_strip_gaps`, `reader_keep_screen_on`,
  `reader_hide_bars`; new enums `PageLayout`, `ReaderBackground`, `PageScaling`, `TapZones`. No migration.
- **0.2.11** (no API change): silences clippy 1.98's `chunks_exact_to_as_chunks` lint in the Wasm runtime, whose
  suggested fix doesn't compile for a generic constant. Keeps `cargo clippy -D warnings` green on current stable.
- **0.2.10** (additive, branch `core/m2-downloads`, on top of `core/m2-reader`): the download queue, worker and
  offline pages. `CoreEvent` gains `DownloadsChanged`, `DownloadProgress`, `ChapterDownloaded` (exhaustive
  matches need them). `LibraryItem.downloaded_count` counts downloaded chapters. See "M2 downloads".
- **0.2.9** (additive, branch `core/m2-reader`, on top of `core/webview`): M2 reader core: stored chapters,
  progress, mark read/unread, resume point, adjacent chapters, reading mode per title. `LibraryItem.unread_count`
  now counts stored chapters not read. See "M2 reader".
- **0.2.8** (additive, branch `core/webview`): B6 in-app browser support. `CoreError::Challenge(url)`,
  `set_web_session`, `web_sessions`, `clear_web_sessions`, record `WebSession`. Exhaustive `when`/`switch`
  over `CoreError` needs the new case.
- **0.2.7** (**breaking**, branch `core/compat`): no pre-added source list (owner decision 21). `SourceList.official`
  is removed. Migration 3 deletes the list earlier versions pre-added, unless a source was installed from it
  (then it stays as an ordinary list). Search/listing results keep the source's full entry, so details get
  fields like the title URL that some sources need.
- **0.2.6** (fix, branch `core/compat`): packages whose listings have only an `id` install (they were rejected);
  source lists may be a bare array of current-format items.
- **0.2.5** (additive, branch `core/m2-pages`): `pages(source_id, manga_key, chapter) -> [Page]` for M2.
- **0.2.4**: `AppSettings.library_list_view` (default false), so grid/list is saved in the core and in backups.
- **0.2.3** (no API change, branch `core/size`): about 3.5 MB smaller (Linux x86_64 stripped .so 12.3 → 8.7 MB).
  HTTP/1.1 with gzip/deflate only (no HTTP/2, brotli or charset decoding); `parse_date` uses a built-in zone
  table instead of the IANA database.
- **0.2.2** (additive, branch `core/m1-runtime`): the Aidoku WASM runtime (wasmi). Real `.aix` sources install,
  update and browse; `js`/`canvas` are stubs. No API changes.
- **0.2.1** (breaking, C# would not compile): `Chapter.chapter` → `Chapter.number`; `FilterKind::Note.text` → `content`.
- **0.1.1** (M0 core requests): extended `AppSettings`, `reorder_folders`, `library_count`,
  C# types are `public` (drop `InternalsVisibleTo`), `build-android.sh` works on Linux.

- **0.1.2**: `refresh_on_app_open`, `refresh_skip_unstarted`, `notify_new_chapters` (Android T3 rows).

- **0.2.0** (M1, branch `core/m1`): onboarding, source lists, sources (Aidoku WASM runtime), browse, global
  search, title details/chapters, add to library, history, demo source. See "M1 surface" below.

## Roadmap
M1 sources (Aidoku WASM runtime), M2 reader + downloads, M3 trackers + sync,
M4 upscaling scheduling, M5 backups import. The surface grows per milestone; breaking changes
are announced in this file.

## M1 surface (core 0.2.0) — on branch `core/m1` until merged
All calls stay synchronous. Anything marked 🌐 may block on the network: call it off the UI thread.
Errors: `Network(msg)`, `Source(msg)`, `SourceNotFound(id)`, `SourceNotInstalled(id)`,
`InvalidSourceList(msg)`, `DuplicateSourceList`, `InvalidPackage(msg)`, `TitleNotFound` (flat errors:
platforms see the message string).
```
record CoreConfig { data_dir, demo_sources: bool = false }   // demo_sources: demo list + demo source, for UI tests
Core.in_memory()                                // always has the demo source installed (see "Demo source")

// Onboarding (O1, O4). Drive the flow from pending_steps; skipped steps are completed too.
onboarding_state() -> OnboardingState { pending_steps: [OnboardingStep] }   // Welcome, Sources (M3/M4 append)
complete_onboarding_step(step)

// Source lists (Settings › Source Lists). None are pre-added: the user adds a list URL, or
// installs a source file with install_source_package (owner decision 21).
source_lists() -> [SourceList { url, name, source_count, last_refreshed: i64?, error: String? }]
add_source_list(url) -> SourceList          🌐 fetches + validates first; DuplicateSourceList / InvalidSourceList / Network
remove_source_list(url)                     // installed sources stay installed
refresh_source_lists() -> [SourceList]      🌐 per-list failures land in SourceList.error, old entries kept

// Sources
available_sources() -> [SourceInfo]        // every list's sources (newest version per id), sorted by lang, name
installed_sources() -> [SourceInfo]        // preferred first, then user order
record SourceInfo { id, name, lang ("multi" if several), languages, version, icon_url?, content_rating: SourceContentRating,
                    base_url?, installed, update_available, preferred, list_url? }
enum SourceContentRating { Safe, ContainsNsfw, PrimarilyNsfw }
install_source(id) -> SourceInfo           🌐 downloads the .aix from its list
update_source(id) -> SourceInfo            🌐 SourceNotInstalled if not installed
install_source_package(data: bytes) -> SourceInfo   // sideload an .aix ("Open with Comicly")
uninstall_source(id)                        // library titles and history stay
set_preferred_source(id: String?)           // null clears
reorder_sources(ids: [String])              // every installed id once
source_listings(source_id) -> [Listing { id, name, kind: ListingKind (Default | List) }]   🌐
source_filters(source_id) -> [Filter { id, title?, hide_from_header, kind: FilterKind }]  🌐
enum FilterKind { Text{placeholder?}, Sort{can_ascend, options, default_index?, default_ascending},
                  Check{name?, can_exclude, default_value?}, Select{is_genre, uses_tag_style, options, ids?, default_value?},
                  MultiSelect{is_genre, can_exclude, uses_tag_style, options, ids?, default_included, default_excluded},
                  Note{text}, Range{min?, max?, decimal} }
enum FilterValue { Text{id, value}, Sort{id, index, ascending}, Check{id, value: i32 (1 include, 0 exclude)},
                   Select{id, value}, MultiSelect{id, included, excluded}, Range{id, from?, to?} }
  // Select/MultiSelect values are the option's id, or its text when ids is null.
browse(source_id, listing_id: String?, query: String?, filters: [FilterValue], page: u32 (1-based)) -> MangaPage   🌐
  // listing_id set → that listing (query/filters ignored); else search with query + filters.
record MangaPage { items: [MangaSummary], has_next }
record MangaSummary { source_id, key, title, cover_url?, in_library: i64? }
global_search(query) -> [SourceResults]     🌐 all installed sources in parallel, preferred first, then user order
global_search_streaming(query, listener: SearchListener) -> [SourceResults]   🌐 also calls listener per source as it finishes (worker threads); returns when all are done
record SourceResults { source_id, source_name, items, has_next, error: String? }
callback interface SearchListener { on_source_results(results: SourceResults) }

// Titles
manga_details(source_id, key) -> MangaDetails   🌐 also stores the title (needed by record_opened)
record MangaDetails { source_id, key, title, authors, artists, description?, tags, status: MangaStatus,
                      content_rating: ContentRating, viewer: Viewer, cover_url?, url?, in_library: i64? }
enum MangaStatus { Unknown, Ongoing, Completed, Cancelled, Hiatus }
enum ContentRating { Unknown, Safe, Suggestive, Nsfw }
enum Viewer { Unknown, LeftToRight, RightToLeft, Vertical, Webtoon }
chapters(source_id, key) -> [Chapter]       🌐 newest first, as the source orders them
manga_with_chapters(source_id, key) -> MangaWithChapters { details, chapters }   🌐 one source call; prefer this on the title page
record Chapter { key, title?, chapter: f32?, volume: f32?, date_uploaded: i64? (unix s), scanlators, lang?, url?, thumbnail?, locked }
add_to_library(source_id, key, folder_ids: [i64]) -> i64 (title_id)   🌐 only if the title was never opened
remove_from_library(title_id)
title_folders(title_id) -> [i64] / set_title_folders(title_id, [i64])
image_request(source_id, url) -> ImageRequest { url, headers: {String: String} }   // load covers/pages with these headers
  // a source that is no longer installed gives the plain URL and no headers

// History (incognito records nothing)
record_opened(source_id, key)               // after manga_details; TitleNotFound if the title was never loaded
history(limit, offset) -> [HistoryEntry { id, title_id, title, source_id, key, cover_url?, chapter_key?, chapter_label?, last_read_at }]
remove_history(entry_id) / clear_history()
```
`LibraryItem` gains `key` (the title's source key). Events add `SourcesChanged` (installed sources, lists,
preferred, order) and `HistoryChanged`. `LibraryChanged` and `FoldersChanged` fire on add/remove and
`set_title_folders` (folder counts change).

### Differences from the M1 draft
- `browse`'s `page` is 1-based. `MangaSummary` carries `source_id` and `in_library`.
- Filters follow the current Aidoku model: Text, Sort, Check, Select, **MultiSelect**, Note, Range. There is
  no Group (Aidoku dropped it); MultiSelect replaces genre groups.
- `global_search_async` is `global_search_streaming`: it blocks like every other call, but pushes each
  source's results to the listener as soon as they arrive.
- Added: `manga_with_chapters`, `install_source_package`, `SourceList.{last_refreshed, error}`,
  `SourceInfo.{languages, base_url, preferred, list_url}`, `Chapter.{thumbnail, locked}`, `MangaDetails.viewer`.
- `record_opened(source_id, key)` (not a title id): History lists any opened title, in the library or not.
  `HistoryEntry` has `chapter_key`/`chapter_label` (null until M2) instead of `chapter`.
- `set_preferred_source` takes an optional id.
- `refresh_source_lists` returns the lists and reports per-list errors instead of failing.

### M2 groundwork (0.2.5)
```
pages(source_id, manga_key, chapter: Chapter) -> [Page]   🌐 pass the Chapter as chapters() returned it
record Page { index: u32 (0-based), url: String?, text: String?, headers: {String: String},
              thumbnail: String?, description: String? }
  // exactly one of url (image; load it with headers) and text (Markdown text page) is set.
  // headers come from the source's get_image_request with the page's context, resolved up front.
  // Chapters made of canvas images or zip archives fail with Source(...) for now.
```
The demo source returns 6–10 placeholder image pages plus a final text page per chapter.

### B6: in-app browser (Cloudflare challenges, logins) — 0.2.8
```
error CoreError::Challenge(url)        // message is the URL to open in the in-app browser
set_web_session(url, cookies: [String], user_agent: String?)
web_sessions() -> [WebSession { host, cookies: [String], user_agent: String?, updated_at: i64 }]
clear_web_sessions(url: String?)       // null = all
```
- **Detection.** While a source call runs, every response is checked. A Cloudflare challenge
  (`cf-mitigated: challenge`, or a 403/429/503 from a `cloudflare`/`ddos-guard` server whose page looks like
  "Just a moment…" / `challenge-platform`) makes that call fail with `Challenge(url)`, where url is the
  request that was challenged. Any source call can return it: browse, search, details, chapters, pages,
  listings, filters. In global search it shows up as that source's `SourceResults.error` (the URL).
- **Platform flow.** Catch `Challenge`, show the in-app browser (B6) at the URL with the platform WebView's
  default UA, and let the user pass the check or log in. When the page no longer shows a challenge (or the
  user taps Done), read that WebView's cookies for the URL (iOS `WKHTTPCookieStore`, Android
  `CookieManager.getCookie`, WebView2 `CookieManager.GetCookiesAsync`) and its `navigator.userAgent`, then
  call `set_web_session(url, cookies, ua)` and retry the call.
  Cookies may be full `Set-Cookie` strings or plain `name=value` pairs.
- **Effect.** The cookies go into the core's cookie store. The session's UA replaces any other UA for that
  host and its subdomains (Cloudflare only honours its cookie with the same UA). `image_request()` and
  `pages()` add the session's `Cookie` and `User-Agent` headers for covered hosts, so images load too.
  Sessions persist across restarts. `set_web_session` replaces the host's earlier session.
- **Settings › Advanced.** `web_sessions()` lists them, and `clear_web_sessions(null)` clears them (and all
  cookies sites set).
- The core has no UI dependency: it never opens a browser itself.

### M2 reader (branch `core/m2-reader`, core 0.2.9) — additive
```
// Chapters are stored when fetched (chapters(), manga_with_chapters()) for any title the core knows
// (opened or in the library), so progress, unread counts and resume work offline.
stored_chapters(source_id, manga_key) -> [Chapter]          // as last fetched, source order (newest first)

// Progress (incognito records nothing)
record ChapterProgress { chapter_key, read: bool, page: u32 (0-based, last page shown), page_count: u32?,
                         updated_at: i64 }
chapter_progress(source_id, manga_key) -> [ChapterProgress]  // only chapters with any progress
record_progress(source_id, manga_key, chapter: Chapter, page: u32, page_count: u32)
  // call as the reader turns pages; reaching the last page marks the chapter read.
  // Also updates History (chapter_key + a label like "Vol. 2 Ch. 12") and fires HistoryChanged.
mark_read(source_id, manga_key, chapter_keys: [String], read: bool)
  // read=false clears progress too. Fires LibraryChanged (unread counts).
resume_point(source_id, manga_key) -> ResumePoint?          // the "Resume" / "Start" button
record ResumePoint { chapter: Chapter, page: u32, started: bool }
  // the chapter in progress most recently, else the first unread chapter after the last read one
  // (reading order), else the first chapter; started=false means nothing was read yet.

// Navigation (pure, no database)
adjacent_chapters(chapters: [Chapter], current_key) -> AdjacentChapters { previous: Chapter?, next: Chapter? }
  // reading order is the reverse of the source's list (oldest first). Chapters with the same number
  // (other scanlators/languages) are skipped; among candidates for the next number, the one with
  // the same scanlator as the current chapter wins.

// Reading mode per title (0.2.12)
enum ReadingMode { LeftToRight, RightToLeft, Vertical, Webtoon }
enum TitleReadingMode { Default, Automatic, LeftToRight, RightToLeft, Vertical, Webtoon }
title_reading_mode(source_id, manga_key) -> TitleReadingMode      // Default until the user picks
set_title_reading_mode(source_id, manga_key, mode: TitleReadingMode)
effective_reading_mode(source_id, manga_key) -> ReadingMode
  // a fixed choice wins; Default = AppSettings.reader_default_mode (None = automatic);
  // Automatic = the source's Viewer from the last details, else long strip for Manhwa / Manhua /
  // Webtoon / Long Strip tags, else RightToLeft

// Reader settings (AppSettings, 0.2.12; core defaults shown)
reader_default_mode: ReadingMode?  (None = automatic)   reader_page_layout: PageLayout { Auto, Single, Double }
reader_background: ReaderBackground { Black, Gray, White }
reader_scaling: PageScaling { FitScreen, FitWidth, FitHeight, Original }
reader_tap_zones: TapZones { Halves, Edges, Off } (Halves: left half previous, right half next, mirrored for RTL)
reader_invert_tap_zones: bool = false   reader_preload_pages: u8 = 4 (0–10)   reader_strip_gaps: bool = false
reader_keep_screen_on: bool = true      reader_hide_bars: bool = true
```
`LibraryItem.unread_count` becomes the number of stored chapters not marked read (0 until chapters
were fetched once). Notes: `mark_read` is an explicit user action and works in incognito; `record_progress`
does not. `adjacent_chapters` is a top-level function (no Core needed).

### M2 downloads (branch `core/m2-downloads`, core 0.2.10) — additive
The core owns the queue, the worker and the files; the platform only picks the folder and shows progress.
```
download_dir() -> String                      // default <data_dir>/downloads
set_download_dir(path: String)                // absolute; created if missing. Existing downloads stay where
                                              // they are and keep working; new ones go to the new folder.
enqueue_downloads(source_id, manga_key, chapters: [Chapter])   // skips chapters already queued or downloaded
downloads() -> [DownloadItem]                 // queue in order, then failed; done items drop out
record DownloadItem { id: i64, source_id, manga_key, title, chapter: Chapter, state: DownloadState,
                      pages_done: u32, page_count: u32?, error: String? }
enum DownloadState { Queued, Downloading, Paused, Failed }
pause_downloads() / resume_downloads()        // the whole queue; paused state persists across restarts
cancel_download(id) / retry_download(id)      // cancel deletes partial files
move_download(id, to_index: u32)              // reorder the queue (L10 drag)
downloaded_chapters(source_id, manga_key) -> [String]   // chapter keys fully downloaded
delete_downloads(source_id, manga_key, chapter_keys: [String])   // removes files
download_size(source_id: String?, manga_key: String?) -> u64     // bytes on disk (T6 storage row)

// Events (CoreEvent gains variants with data; exhaustive matches need the new cases)
DownloadsChanged                              // queue changed (added, removed, state, reordered)
DownloadProgress { id: i64, pages_done: u32, page_count: u32 }   // at most a few per second per item
ChapterDownloaded { source_id, manga_key, chapter_key }          // for the platform notification
```
- **Worker.** One background thread in the core, started by `Core::new`, one chapter at a time; a chapter's
  images load 3 at a time with the headers from `pages()` (source headers + B6 session). Network errors retry
  3 times with backoff, then the item is `Failed` with the message. A `Challenge` pauses the queue and fails
  the item with the challenge URL as `error`, so the app can open the in-app browser.
- **Storage.** `<download_dir>/<source_id>/<manga_key hash>/<chapter_key hash>/0001.jpg …` plus a small
  manifest (page order, text pages, original URLs). A chapter counts as downloaded only after all its
  pages are written (written to a temp folder, then renamed).
- **Offline.** `pages()` returns a downloaded chapter from disk without touching the source: `url` is a
  `file://` URL and `headers` is empty. `LibraryItem.downloaded_count` counts downloaded chapters.
- **As built.** The worker starts with every core (`new` and `in_memory`; an in-memory core downloads to a
  temp folder). `DownloadProgress` counts text pages too, fires at most 4 times a second plus once at the end.
  `downloads()` lists the item downloading first, then queued/paused, then failed; finished items leave the
  queue (see `downloaded_chapters`). Pausing stops the chapter in progress; it restarts from its first page.
- **Not in the core.** Wi-Fi-only and battery rules: the platform calls `pause_downloads()` /
  `resume_downloads()` when its network or power state changes (it can see them; the core can't).

### M3 trackers, slice 1 (core 0.3.0) — additive
AniList only for now (decision 25). Tokens live in the platform's secure store (Keychain / Keystore /
PasswordVault), never in the database: the platform passes them in at start, the core keeps them in memory.
```
enum Tracker { AniList }
tracker_sign_in_url(tracker) -> String        // AniList implicit grant (no secret), Comicly's client id 60281
                                              // (COMICLY_ANILIST_CLIENT_ID at build time overrides it)
tracker_redirect_uri(tracker) -> String       // "comicly://auth/anilist": stop the sign-in web view there
tracker_sign_in(tracker, callback_url) -> TrackerSignIn { account, token }   🌐 parses #access_token, checks it
                                              // (Viewer), stores the account's public part. Save `token` securely.
                                              // A bare pasted token works too (AniList's pin page).
tracker_use_token(tracker, token)             // at every start, from the secure store; no network
tracker_sign_out(tracker)                     // forgets account + token here; the list on AniList is untouched
tracker_account(tracker) -> TrackerAccount?   // { tracker, user_id, name, avatar_url?, expires_at? } (stored)
tracker_list(tracker) -> [TrackerEntry]       🌐 read only: { media_id, title, alt_titles, cover_url?, status,
                                              // remote_status, progress, progress_volumes, score, chapters, updated_at }
tracker_export(tracker) -> String             🌐 the list as JSON for a backup file (take one before slice 2 pushes)
enum TrackerStatus { Reading, Planning, Completed, OnHold, Dropped, Rereading }   // = tracker folder status_key
CoreEvent.TrackersChanged                     // signed in / out
CoreError.Tracker(message), CoreError.TrackerSignedOut(tracker name)   // the latter: ask to sign in again
cancel_all_downloads()                        // L11 "Cancel all"
```
- **Rate limits.** AniList allows 90 requests a minute (30 while its API is degraded). The core waits out one 429
  (Retry-After, at most 60 s) and then reports "AniList is busy".
- **Next slices.** 2 is below. 3: matching tracker titles to sources (3.4), Sync center, Link title.

### M3 sync, slice 2 (core 0.4.0) — additive
Design 3.1/3.2/3.5 and decision 24. The core does all of it; apps call these and show the results.
```
tracker_sync(tracker, force) -> TrackerSyncResult?   🌐 pull the whole list, apply it, send waiting changes.
        // force = false (app open / foreground): None within 5 min of the last pull. Library refresh and
        // "Sync now" pass true. Every sync first writes the list to tracker-backups/ (the first ever is kept
        // for good, then one a day, 14 kept). Nothing is ever sent before a backup exists.
TrackerSyncResult { added, updated, flagged, unlinked, sent, queued, queue_error?, backup_path? }
tracker_titles(tracker) -> [TrackedTitle]   // the list as last pulled
tracker_title(title_id) -> TrackedTitle?    // the entry a library title is linked to (title page chip)
TrackedTitle { tracker, media_id, title, alt_titles, cover_url?, status, progress, chapters, score,
               removed /* gone on the tracker: flag it */, title_id? /* None = unlinked */ }
tracker_link(tracker, media_id, source_id, key) -> title_id   🌐 adds to the library in the status folder and
        // applies the tracker's progress (chapters <= progress marked read). Matching (3.4) comes in slice 3.
tracker_unlink(title_id)                    // nothing changes on the tracker
tracker_forget(tracker, media_id)           // "Keep (stop tracking)" for an entry removed on the tracker
sync_queue(tracker?) -> [SyncQueueItem { id, tracker, media_id, title, kind, value, attempts, error? }]
enum SyncKind { Progress, Status, Remove }
tracker_send_now(tracker) -> u32            🌐 "Retry"
tracker_backup_path(tracker) -> String?, tracker_backup_folder() -> String
```
- **What queues a change** (sent by the core 3 s later, coalesced, 2 s apart): a chapter read in the reader
  or marked read by hand (the highest whole chapter number read; never lower than the tracker); moving a
  linked title to another tracker folder (status); `remove_from_library` on a linked title (removes it from
  the AniList list, decision 24). Nothing else removes: not uninstalling a source, signing out or losing
  data. Marking unread never lowers AniList.
- **What a pull does to linked titles:** status → tracker folder (custom folders untouched, a folder move not
  sent yet wins); progress by 3.2 (tracker higher → mark read; lowered below the last synced value → treat as
  a re-read and clear marks above it; local higher → send). Entries gone from the list are flagged
  (`removed`), not deleted. Opening a linked title's chapters applies the stored progress too.
- **Incognito** queues nothing from reading and sends nothing. **Signed out:** the queue waits
  (`queue_error` "Sign in to AniList again").
- Events: `TrackersChanged` (list, queue or account), plus `LibraryChanged` / `FoldersChanged` after a pull.

### M3 slice 5 (core 0.8.0)
- **Manual trackers (3.3, M6–M8):** trackers other than the preferred one are edited by hand.
  `manual_trackers(title_id)` lists them for a title. Each gives connected or not, the account name,
  the entry, the local chapters read, how far behind the tracker is, and `score_max` (MyAnimeList: 10).
  It makes no network calls.
  - `manual_search` finds titles (M8).
  - `manual_track` links a title. If it's already on the list it is linked as is; otherwise it is added
    with the status (default Reading when something was read, else Plan to Read) and local progress.
  - `manual_save` sends status, chapters and score (M7: only on Save).
  - `manual_refresh` reads the entry back. It returns None and drops the link when the title is no
    longer on the list.
  - `manual_stop(remove_from_list)` stops tracking, and optionally removes the title from the list there.
  - Nothing is queued or retried. Errors come back from the call.
- **MyAnimeList sign-in:** OAuth2 with PKCE (plain), using the public client
  `63b6d105203e84f45a89bf1185dddaf9` (override it with COMICLY_MAL_CLIENT_ID at build time).
  1. `tracker_sign_in_url(MyAnimeList)` gives the page to open. It has no redirect_uri, so MAL uses the
     one registered with the client.
  2. The web view stops when `tracker_is_redirect(tracker, url)` is true (`comicly://auth/mal…` or
     `http://localhost/comicly/auth/mal…`).
  3. `tracker_sign_in(MyAnimeList, url)` exchanges the code.
  - The "token" for the secure store is a JSON blob holding the access and refresh tokens.
  - The core refreshes it about an hour before it expires, and once after a 401. It then emits
    `TrackerTokenChanged { tracker, token }`; replace the stored token with it.
- Moving a title to another source moves its manual tracking too.

### M3 slice 4 (core 0.7.0)
- **Sync log (L8):** every change sent (progress, status, score, created, removed) and every change a
  pull made (progress applied, status → folder, new entry, removed on the tracker) writes a row.
  `sync_log(limit)` returns them newest first (500 kept). `value`/`previous` are raw: chapter numbers,
  AniList statuses (CURRENT…), scores, or a folder key for `Added`; the app words them. The first pull
  isn't logged entry by entry.
- **Undo:** `sync_undo(id)` for rows with `can_undo`. It makes the opposite change the normal way (queued,
  sent 3 s later), so the next pull doesn't fight it: progress back (read marks follow), status back
  (folder follows), score back, a created entry removed from the list (the title stays, untracked), a
  removed entry put back with its status, progress and score (unlinked). A progress applied by a fresh link
  has no undo. The undo itself shows up as a new row; the old row reports `undone`.
- **Unread lowers the tracker (decision 27):** `mark_read(…, false)` queues the new highest chapter read
  when it's below the tracker's progress. Only that explicit action lowers it: a source with fewer
  chapters, a link, a move or a pull never does. While a progress waits to be sent, pulls and opening the
  title leave the read marks alone. The queue keeps the newest value of each kind.
- **Tracking sheet (M6):** `tracker_title(title_id)` for the card; `tracker_update(title_id, status?,
  progress?, score?)` changes the preferred tracker's entry (status moves the folder, progress sets read
  marks up to it and clears them above; the score is in the user's own AniList format).
- **Track / search (M8, M2):** `tracker_search(tracker, query)` 🌐 (15 results; `list_status` when the
  user has it already). `tracker_track(title_id, result, status?)` links a library title to it, or puts it
  on the list with `status` (default: its tracker folder, else Reading when a chapter was read, else
  Plan to Read) plus the progress read here. `tracker_remove_entry(title_id)` takes it off the list and
  keeps the title.
- **Adding a title from a source (M2)** that matches no entry on the list searches AniList in the
  background and puts it on the list when one result is confident (same rule as matching: ≥ 0.90 and 0.08
  ahead; novels skipped). Not done in incognito, nor for titles added by matching, links or moves.
- **Cover fallback (CORE_REQUESTS #14):** `LibraryItem.cover_url` is the tracker's cover when the source
  has none; `title_cover_fallback(title_id)` gives it for an image that didn't load. MangaBaka for
  titles without a tracker comes with the MangaBaka tracker.

### Change source (M10, core 0.6.0)
- `migration_search(title_id, source_id, query?)`: one source's results for a library title, scored
  0–1 by name (its own name and its tracker entry's names), best first. Search each source on its own
  thread to fill the sheet as they answer.
- `migrate_title(title_id, source_id, key, options)`: moves the library title to that title. Read
  chapters move by chapter number (`keep_read`), tracker folders always and custom folders with
  `keep_folders`, plus the reading mode, History and the tracker link. The old title leaves the
  library without touching the tracker (a move, not a removal). Its queued downloads are dropped; its
  downloaded chapters are deleted with `delete_old_downloads`. Then 3.2 runs against the tracker.
  Fails with `Tracker` when both titles are linked to different tracker entries.
- `migrate_titles(title_ids, source_id, options)`: many at once, each to its confident name match
  (≥ 0.90 and 0.08 ahead, as in matching), 2 at a time, reporting `Migrating`. Returns how many moved,
  were already there, had no clear match (names) or failed. Blocking: call it off the UI thread After 3 source
  errors in a row the rest are reported as failed ("skipped: the source kept failing"). A linked title
  takes the tracker's progress again after the move, as with `tracker_link`.

### M3 matching, slice 3a (core 0.5.0)
- **When:** after a sync that left entries unlinked, and when a source is installed (entries that found
  nothing are searched again). It runs on the core's sync thread, 2 searches at a time, and reports
  `TrackerMatching { done, total, linked }`; links raise `LibraryChanged` / `FoldersChanged` as usual.
- **How:** library titles first (no network), then each installed source in the user's order, searching
  the main name and one other. A result links when its normalised name scores ≥ 0.90 and leads the
  source's next different result by 0.08. Normalising: lowercase, accents and long vowels folded
  (ō/ou/oo), punctuation, articles, "[…]" and "(Official)" dropped, words sorted.
- **Deviation from 3.4:** the score is the name alone. The list query has no authors, years or source
  chapter counts, so the threshold and lead do the work. Ambiguous names stay unlinked.
- **Adding a title** from a source links it to an unlinked entry with a confidently matching name, so it
  takes AniList's status and progress.
- **Never automatic:** an entry the user linked or unlinked (`tracker_link` / `tracker_unlink`), entries
  sharing a name with another entry, and novels.
- **Failures:** a source that errors (offline, busy, browser check) is skipped for the rest of the run and
  its entries are searched again next time; with no source installed nothing is searched.
  `tracker_search_again(tracker)` searches every entry that found nothing again. Matching runs on its own
  thread, so changes still go out while it runs.
- `TrackerEntry` gains `format` (MANGA, NOVEL, ONE_SHOT).

### Demo source
`Core.in_memory()` (and `CoreConfig.demo_sources = true`) adds a "Comicly Demo" list with two built-in
sources: `comicly.demo` (English, installed at v1 so an update to v2 shows) and `comicly.demo-ja`
(available). 64 generated titles, 20 per page, listings Popular/Latest, filters Sort/Genre/Completed/Note,
5–44 chapters each. Covers are `placehold.co` images in the theme colours. Real cores never show it.

### Runtime
Aidoku sources (`.aix`, current aidoku-rs API) run in **wasmi**, a pure-Rust interpreter (no JIT; iOS-safe).
Networking is reqwest (blocking) + rustls with ring and the Mozilla roots, a cookie store, per-source rate
limits and a Safari-like User-Agent. HTTP/1.1 only, gzip/deflate. Extra root certificates are read from `SSL_CERT_FILE` if set.
`js`'s web views and `canvas` imports return errors for now (plain JavaScript works since 0.25.0); sources that need them fail with
`Source(...)` on the affected call. HTML mutation imports (`set_text`, `remove`, `add_class`, …) also
return errors, as in the upstream test runner. A source's `println!` output is kept in memory (64 KB) and
the last line is appended to `Source(...)` errors. Source settings ("defaults") are seeded from the
package's settings.json and persisted per source; there is no settings UI API yet.
