//! Comicly shared core.
//!
//! Everything that must behave the same on every platform lives here: the database, library
//! folders, settings, sources (Aidoku WASM runtime), history and (in later milestones) sync,
//! downloads and upscale scheduling. Native apps talk to it only through the UniFFI interface
//! exported from this crate.
//!
//! All calls are synchronous. Calls that touch a source may block on the network: call them off
//! the UI thread.

mod accent;
mod app_update;
mod backup;
mod backup_formats;
mod bake;
mod borders;
mod db;
mod db_m1;
mod db_m2;
mod device_sync;
mod downloads;
mod error;
mod export;
mod google_drive;
mod http;
mod kitsu;
mod languages;
mod mangabaka;
mod mangadex;
mod mangaupdates;
mod manual;
mod matching;
mod migration;
mod model;
mod own_files;
mod preferred;
mod reader;
#[cfg(feature = "sources")]
mod runtime;
mod servers;
mod source;
mod sync;
mod synclog;
mod tracker;
mod updates;
mod upscale;

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

pub use accent::{accent_palette, AccentPalette};
pub use app_update::{AppPlatform, AppUpdate};
pub use backup::{BackupSettings, BackupSummary, ImportResult, UnsourcedTitle};
pub use backup_formats::BackupApp;
pub use bake::{BakeOutcome, ChapterUpscaled, PageUpscaler};
pub use borders::{page_crop, PageCrop};
pub use device_sync::{DeviceSyncResult, DeviceSyncState, SyncedDevice};
pub use downloads::{remove_all_downloads, DownloadItem, DownloadState};
pub use error::CoreError;
pub use export::ExportProgress;
pub use google_drive::google_drive_available;
pub use languages::{TitleLanguage, TitleLanguages};
pub use manual::{ManualEntry, ManualSearchResult, ManualTracker};
pub use migration::{MigrateBatchResult, MigrateOptions, MigrateResult, MigrationCandidate};
pub use model::*;
pub use own_files::{own_files_source, own_page, AddFilesResult, FileProblem};
pub use preferred::TrackerOverview;
pub use servers::{AddedServer, ComicServer, ServerSignIn};
pub use source::files::PdfReader;
use source::{demo, files, DynSource};
pub use sync::{SyncQueueItem, TrackedTitle, TrackerSyncResult};
pub use synclog::{SyncLogItem, SyncLogKind, TrackerSearchResult};
pub use tracker::{Tracker, TrackerAccount, TrackerEntry, TrackerSignIn, TrackerStatus};
pub use updates::{ChapterUpdate, LibraryRefreshResult};
pub use upscale::{BakeFormat, TitleUpscale, UpscaleKey, UpscaleModel, UpscaleSettings};

uniffi::setup_scaffolding!();

/// Version of the core library, shown in Settings › About.
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

/// Previous and next chapter for the reader, in reading order (the reverse of the source's
/// newest-first list). Other versions of the current chapter number are skipped; for the next
/// number, the version from the same scanlator is preferred.
#[uniffi::export]
pub fn adjacent_chapters(chapters: Vec<Chapter>, current_key: String) -> AdjacentChapters {
    reader::adjacent(&chapters, &current_key)
}

/// Receives change notifications. Implemented in Swift, Kotlin and C#.
/// Callbacks arrive on the thread of the call that caused them: hop to the UI thread.
#[uniffi::export(with_foreign)]
pub trait EventListener: Send + Sync {
    fn on_event(&self, event: CoreEvent);
}

/// Receives global search results as each source finishes (`global_search_streaming`).
/// Called from worker threads.
#[uniffi::export(with_foreign)]
pub trait SearchListener: Send + Sync {
    fn on_source_results(&self, results: SourceResults);
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct CoreConfig {
    /// Directory for comicly.db and other app data. Must exist and be writable.
    pub data_dir: String,
    /// Adds the built-in demo source list and installs the demo source. For UI tests and
    /// screenshots; `in_memory()` always has it.
    #[uniffi(default = false)]
    pub demo_sources: bool,
}

/// False in the App Store version, which has no source lists, packages or anything to run them. Show nothing about them then.
#[uniffi::export]
pub fn sources_included() -> bool {
    cfg!(feature = "sources")
}

/// A title's details and chapters from one source call.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct MangaWithChapters {
    pub details: MangaDetails,
    pub chapters: Vec<Chapter>,
}

/// Steps of the welcome setup, in the design's order (O1, O2, O4).
const ONBOARDING_STEPS: [OnboardingStep; 4] = [
    OnboardingStep::Welcome,
    OnboardingStep::Tracker,
    OnboardingStep::Sources,
    OnboardingStep::Upscaling,
];

#[derive(uniffi::Object)]
pub struct Core {
    db: Arc<Mutex<db::Db>>,
    listeners: Mutex<Vec<Arc<dyn EventListener>>>,
    /// Sources instantiated so far, by id.
    loaded: Mutex<HashMap<String, DynSource>>,
    demo: bool,
    /// App data directory (in-memory cores use a temp folder); downloads default to a subfolder.
    data_dir: std::path::PathBuf,
    downloads_ctl: Arc<downloads::Ctl>,
    sync_ctl: Arc<sync::Ctl>,
    /// The platform's upscaler for "Download upscaled" (`set_page_upscaler`).
    page_upscaler: Mutex<Option<Arc<dyn bake::PageUpscaler>>>,
    /// The platform's way into PDFs (`set_pdf_reader`).
    pdf: files::SharedPdf,
    /// One round of `sync_devices` at a time.
    device_sync: device_sync::Busy,
    drive: google_drive::Session,
    importing: backup::Importing,
    servers_ctl: Arc<servers::Ctl>,
}

#[uniffi::export]
impl Core {
    /// Opens (or creates) the database in `config.data_dir` and runs migrations.
    #[uniffi::constructor]
    pub fn new(config: CoreConfig) -> Result<Arc<Self>, CoreError> {
        let dir = std::path::PathBuf::from(&config.data_dir);
        let db = db::Db::open(&dir.join("comicly.db"))?;
        db.relocate(&dir)?;
        Self::build(db, config.demo_sources, dir)
    }

    /// In-memory core for previews and tests, with the demo source installed.
    #[uniffi::constructor]
    pub fn in_memory() -> Result<Arc<Self>, CoreError> {
        static N: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
        let n = N.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
        let dir =
            std::env::temp_dir().join(format!("comicly-in-memory-{}-{n}", std::process::id()));
        Self::build(db::Db::open_in_memory()?, true, dir)
    }

    pub fn subscribe(&self, listener: Arc<dyn EventListener>) {
        self.listeners.lock().unwrap().push(listener);
    }

    // ---- folders, library, settings (M0) ---------------------------------------------------

    /// Library folders in display order: tracker-status folders first, then custom folders.
    pub fn folders(&self) -> Result<Vec<Folder>, CoreError> {
        self.db.lock().unwrap().folders()
    }

    pub fn create_folder(&self, name: String) -> Result<Folder, CoreError> {
        let f = self.db.lock().unwrap().create_folder(&name)?;
        self.emit(CoreEvent::FoldersChanged);
        Ok(f)
    }

    /// Only custom folders can be renamed; tracker folders mirror the preferred tracker.
    pub fn rename_folder(&self, id: i64, name: String) -> Result<(), CoreError> {
        self.db.lock().unwrap().rename_folder(id, &name)?;
        self.emit(CoreEvent::FoldersChanged);
        Ok(())
    }

    pub fn delete_folder(&self, id: i64) -> Result<(), CoreError> {
        self.db.lock().unwrap().delete_folder(id)?;
        self.emit(CoreEvent::FoldersChanged);
        Ok(())
    }

    /// Sets the order of custom folders (L6 drag handles). Pass every custom folder id once;
    /// tracker folders keep their fixed order before them.
    pub fn reorder_folders(&self, ids: Vec<i64>) -> Result<(), CoreError> {
        self.db.lock().unwrap().reorder_folders(&ids)?;
        self.emit(CoreEvent::FoldersChanged);
        Ok(())
    }

    /// Number of titles in the library (the "All" folder's count).
    pub fn library_count(&self) -> Result<u32, CoreError> {
        self.db.lock().unwrap().library_count()
    }

    /// Library titles, optionally limited to one folder, sorted by name.
    pub fn library(&self, folder_id: Option<i64>) -> Result<Vec<LibraryItem>, CoreError> {
        self.db.lock().unwrap().library(folder_id)
    }

    pub fn settings(&self) -> Result<AppSettings, CoreError> {
        self.db.lock().unwrap().settings()
    }

    pub fn set_settings(&self, settings: AppSettings) -> Result<(), CoreError> {
        self.db.lock().unwrap().set_settings(&settings)?;
        self.emit(CoreEvent::SettingsChanged);
        Ok(())
    }

    // ---- onboarding ------------------------------------------------------------------------

    /// Welcome-setup steps still to show. Drive the flow from this list. The tracker step is
    /// left out while the preferred tracker is signed in.
    pub fn onboarding_state(&self) -> Result<OnboardingState, CoreError> {
        let db = self.db.lock().unwrap();
        let mut pending_steps = Vec::new();
        for s in ONBOARDING_STEPS {
            if s == OnboardingStep::Sources && !sources_included() {
                continue;
            }
            if s == OnboardingStep::Tracker
                && tracker::load_account(&db, preferred::preferred(&db))?.is_some()
            {
                continue;
            }
            if !db.step_done(s)? {
                pending_steps.push(s);
            }
        }
        Ok(OnboardingState { pending_steps })
    }

    /// Marks a step done, whether the user finished or skipped it.
    pub fn complete_onboarding_step(&self, step: OnboardingStep) -> Result<(), CoreError> {
        self.db.lock().unwrap().complete_step(step)
    }

    // ---- source lists ----------------------------------------------------------------------

    /// Source lists the user added, in the order they were added. None are pre-added.
    pub fn source_lists(&self) -> Result<Vec<SourceList>, CoreError> {
        self.db.lock().unwrap().source_lists()
    }

    /// Fetches and validates a list, then adds it. Blocks on the network.
    pub fn add_source_list(&self, url: String) -> Result<SourceList, CoreError> {
        let url = url.trim().to_string();
        if self.db.lock().unwrap().source_list(&url)?.is_some() {
            return Err(CoreError::DuplicateSourceList);
        }
        let parsed = self.fetch_list(&url)?;
        {
            let mut db = self.db.lock().unwrap();
            db.add_source_list(&url)?;
            db.store_list(&url, Ok(&parsed))?;
        }
        self.emit(CoreEvent::SourcesChanged);
        self.db
            .lock()
            .unwrap()
            .source_list(&url)?
            .ok_or(CoreError::DuplicateSourceList)
    }

    /// Removes a list. Sources installed from it stay installed but get no updates.
    pub fn remove_source_list(&self, url: String) -> Result<(), CoreError> {
        if self.db.lock().unwrap().remove_source_list(&url)? {
            self.emit(CoreEvent::SourcesChanged);
        }
        Ok(())
    }

    /// Re-fetches every list. A list that fails keeps its old entries and reports `error`.
    /// Blocks on the network.
    pub fn refresh_source_lists(&self) -> Result<Vec<SourceList>, CoreError> {
        let urls = self.db.lock().unwrap().source_list_urls()?;
        let results: Vec<_> = std::thread::scope(|s| {
            let handles: Vec<_> = urls
                .iter()
                .map(|u| s.spawn(move || (u, self.fetch_list(u))))
                .collect();
            handles.into_iter().map(|h| h.join().unwrap()).collect()
        });
        {
            let mut db = self.db.lock().unwrap();
            for (url, r) in &results {
                db.store_list(url, r.as_ref().map_err(|e| e.to_string()))?;
            }
        }
        self.emit(CoreEvent::SourcesChanged);
        self.source_lists()
    }

    // ---- sources ---------------------------------------------------------------------------

    /// Every source offered by the lists (newest version per id), installed or not, sorted by
    /// language then name.
    pub fn available_sources(&self) -> Result<Vec<SourceInfo>, CoreError> {
        self.db.lock().unwrap().source_infos(false)
    }

    /// Installed sources: the preferred one first, then the user's order.
    pub fn installed_sources(&self) -> Result<Vec<SourceInfo>, CoreError> {
        self.db.lock().unwrap().source_infos(true)
    }

    /// Downloads and installs a source from the lists. Blocks on the network.
    pub fn install_source(&self, id: String) -> Result<SourceInfo, CoreError> {
        let (list_url, entry) = self
            .db
            .lock()
            .unwrap()
            .list_entry(&id)?
            .ok_or_else(|| CoreError::SourceNotFound(id.clone()))?;
        if let Some(demo_id) = entry.download_url.strip_prefix("comicly-demo://") {
            if !self.demo || demo_id != id {
                return Err(CoreError::SourceNotFound(id));
            }
            self.db.lock().unwrap().install(
                &entry.manifest,
                entry.icon_url.as_deref(),
                Some(&list_url),
                None,
            )?;
        } else if !sources_included() {
            source::read_package(&[])?;
        } else {
            let bytes = http::get_app(&entry.download_url)?;
            let manifest = source::read_package(&bytes)?;
            if manifest.id != id {
                return Err(CoreError::InvalidPackage(format!(
                    "package is {}, expected {id}",
                    manifest.id
                )));
            }
            self.db.lock().unwrap().install(
                &manifest,
                entry.icon_url.as_deref(),
                Some(&list_url),
                Some(&bytes),
            )?;
        }
        self.after_install(&id)
    }

    /// Installs the newest version from the lists. Same as `install_source` for an installed
    /// source; fails with SourceNotInstalled otherwise.
    pub fn update_source(&self, id: String) -> Result<SourceInfo, CoreError> {
        if self.db.lock().unwrap().installed_row(&id)?.is_none() {
            return Err(CoreError::SourceNotInstalled(id));
        }
        self.install_source(id)
    }

    /// Installs an `.aix` package directly (sideloading, "Open with Comicly").
    pub fn install_source_package(&self, data: Vec<u8>) -> Result<SourceInfo, CoreError> {
        let manifest = source::read_package(&data)?;
        let id = manifest.id.clone();
        self.db
            .lock()
            .unwrap()
            .install(&manifest, None, None, Some(&data))?;
        self.after_install(&id)
    }

    /// Uninstalls a source. Its library titles and history stay.
    pub fn uninstall_source(&self, id: String) -> Result<(), CoreError> {
        if !self.db.lock().unwrap().uninstall(&id)? {
            return Err(CoreError::SourceNotInstalled(id));
        }
        self.loaded.lock().unwrap().remove(&id);
        self.emit(CoreEvent::SourcesChanged);
        Ok(())
    }

    /// Sets the preferred source (listed and searched first). None clears it.
    pub fn set_preferred_source(&self, id: Option<String>) -> Result<(), CoreError> {
        self.db.lock().unwrap().set_preferred(id.as_deref())?;
        self.emit(CoreEvent::SourcesChanged);
        Ok(())
    }

    /// Sets the order of installed sources. Pass every installed id once.
    pub fn reorder_sources(&self, ids: Vec<String>) -> Result<(), CoreError> {
        self.db.lock().unwrap().reorder_sources(&ids)?;
        self.emit(CoreEvent::SourcesChanged);
        Ok(())
    }

    /// Browse listings of a source (Popular, Latest, …). May block on the network.
    pub fn source_listings(&self, source_id: String) -> Result<Vec<Listing>, CoreError> {
        self.source(&source_id)?.listings()
    }

    /// Search filters of a source. May block on the network.
    pub fn source_filters(&self, source_id: String) -> Result<Vec<Filter>, CoreError> {
        self.source(&source_id)?.filters()
    }

    /// One page (1-based) of a listing, or of a search when `listing_id` is None. Filters
    /// apply to searches only. Blocks on the network.
    pub fn browse(
        &self,
        source_id: String,
        listing_id: Option<String>,
        query: Option<String>,
        filters: Vec<FilterValue>,
        page: u32,
    ) -> Result<MangaPage, CoreError> {
        let src = self.source(&source_id)?;
        let page = page.max(1);
        let mut result = match listing_id {
            Some(lid) => {
                let listing =
                    src.listings()?
                        .into_iter()
                        .find(|l| l.id == lid)
                        .unwrap_or(Listing {
                            name: lid.clone(),
                            id: lid,
                            kind: ListingKind::Default,
                        });
                src.listing(&listing, page)?
            }
            None => src.search(
                query.as_deref().filter(|q| !q.trim().is_empty()),
                page,
                &filters,
            )?,
        };
        self.mark_in_library(&mut result.items)?;
        Ok(result)
    }

    /// Searches every installed source (in parallel); preferred first, then the user's order.
    /// Blocks until all sources answered.
    pub fn global_search(&self, query: String) -> Result<Vec<SourceResults>, CoreError> {
        self.global_search_impl(&query, None)
    }

    /// Like `global_search`, but also hands each source's results to `listener` as soon as
    /// that source finishes. Still blocks until all are done.
    pub fn global_search_streaming(
        &self,
        query: String,
        listener: Arc<dyn SearchListener>,
    ) -> Result<Vec<SourceResults>, CoreError> {
        self.global_search_impl(&query, Some(listener))
    }

    /// Title details. Blocks on the network.
    pub fn manga_details(&self, source_id: String, key: String) -> Result<MangaDetails, CoreError> {
        Ok(self.fetch_manga(&source_id, &key, true, false)?.details)
    }

    /// Chapters, newest first (as the source orders them). Blocks on the network.
    pub fn chapters(&self, source_id: String, key: String) -> Result<Vec<Chapter>, CoreError> {
        Ok(self.fetch_manga(&source_id, &key, false, true)?.chapters)
    }

    /// Details and chapters in one source call (cheaper for most sources).
    pub fn manga_with_chapters(
        &self,
        source_id: String,
        key: String,
    ) -> Result<MangaWithChapters, CoreError> {
        self.fetch_manga(&source_id, &key, true, true)
    }

    /// Adds a title to the library and the given folders (may be empty). Uses stored details
    /// when the title page was opened before, otherwise fetches them. Returns the title id.
    pub fn add_to_library(
        &self,
        source_id: String,
        key: String,
        folder_ids: Vec<i64>,
    ) -> Result<i64, CoreError> {
        let known = self.db.lock().unwrap().title_by_key(&source_id, &key)?;
        let title_id = match known {
            Some((name, ..)) if !name.is_empty() => self
                .db
                .lock()
                .unwrap()
                .upsert_title(&source_id, &key, &name, None, None)?,
            _ => {
                self.manga_details(source_id.clone(), key.clone())?;
                self.db
                    .lock()
                    .unwrap()
                    .upsert_title(&source_id, &key, "", None, None)?
            }
        };
        self.db
            .lock()
            .unwrap()
            .add_to_library(title_id, &folder_ids)?;
        // An AniList entry with this name links to it (3.4), taking its status and progress.
        self.match_added_title(title_id);
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        Ok(title_id)
    }

    /// Removes a title from the library and all folders. History keeps it.
    pub fn remove_from_library(&self, title_id: i64) -> Result<(), CoreError> {
        // Decision 24: a linked title leaves the tracker list too.
        self.sync_before_remove(title_id);
        self.db.lock().unwrap().remove_from_library(title_id)?;
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        Ok(())
    }

    /// Folder ids a title is in.
    pub fn title_folders(&self, title_id: i64) -> Result<Vec<i64>, CoreError> {
        self.db.lock().unwrap().title_folders(title_id)
    }

    /// Replaces a library title's folders.
    pub fn set_title_folders(&self, title_id: i64, folder_ids: Vec<i64>) -> Result<(), CoreError> {
        self.db
            .lock()
            .unwrap()
            .set_title_folders(title_id, &folder_ids)?;
        self.sync_after_folders(title_id);
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        Ok(())
    }

    /// URL and headers to load a cover or page image. Titles whose source is no longer
    /// installed get the plain URL.
    pub fn image_request(&self, source_id: String, url: String) -> Result<ImageRequest, CoreError> {
        let mut req = match self.source(&source_id) {
            Ok(src) => src.image_request(&url)?,
            Err(CoreError::SourceNotInstalled(_)) => ImageRequest {
                url,
                headers: HashMap::new(),
            },
            Err(e) => return Err(e),
        };
        with_session_headers(&req.url.clone(), &mut req.headers);
        Ok(req)
    }

    /// Pages of a chapter (M2). Pass the `Chapter` as returned by `chapters()`. Each image page
    /// comes with the headers needed to load it. Blocks on the network.
    pub fn pages(
        &self,
        source_id: String,
        manga_key: String,
        chapter: Chapter,
    ) -> Result<Vec<Page>, CoreError> {
        if let Some(p) = self.offline_pages(&source_id, &manga_key, &chapter.key)? {
            return Ok(p);
        }
        self.remote_pages(&source_id, &manga_key, &chapter)
    }

    // ---- reader (M2) ---------------------------------------------------------------------------

    /// Chapters as last fetched for a known title, source order (newest first). Works offline.
    pub fn stored_chapters(
        &self,
        source_id: String,
        manga_key: String,
    ) -> Result<Vec<Chapter>, CoreError> {
        let db = self.db.lock().unwrap();
        let id = db
            .title_id(&source_id, &manga_key)?
            .ok_or(CoreError::TitleNotFound)?;
        db.stored_chapters(id)
    }

    /// Progress of every chapter of a title that has any.
    pub fn chapter_progress(
        &self,
        source_id: String,
        manga_key: String,
    ) -> Result<Vec<ChapterProgress>, CoreError> {
        let db = self.db.lock().unwrap();
        match db.title_id(&source_id, &manga_key)? {
            Some(id) => db.progress(id),
            None => Ok(Vec::new()),
        }
    }

    /// Records the page the reader shows (0-based) out of `page_count`. The last page marks the
    /// chapter read. Updates History. Does nothing in incognito mode. Call after `manga_details`.
    pub fn record_progress(
        &self,
        source_id: String,
        manga_key: String,
        chapter: Chapter,
        page: u32,
        page_count: u32,
    ) -> Result<(), CoreError> {
        let became_read;
        let was_read;
        let title_id;
        {
            let db = self.db.lock().unwrap();
            if db.settings()?.incognito {
                return Ok(());
            }
            let id = db
                .title_id(&source_id, &manga_key)?
                .ok_or(CoreError::TitleNotFound)?;
            title_id = id;
            was_read = db
                .progress(id)?
                .iter()
                .any(|p| p.chapter_key == chapter.key && p.read);
            db.set_progress(id, &chapter.key, page, page_count)?;
            became_read = !was_read && page_count > 0 && page + 1 >= page_count;
            db.record_history(id, Some(&chapter.key), Some(&reader::label(&chapter)))?;
        }
        // Leafing through a read book again doesn't make it unread on its server.
        if !was_read {
            self.tell_server(
                &source_id,
                std::slice::from_ref(&chapter.key),
                Some(page + 1),
                became_read,
            );
        }
        self.emit(CoreEvent::HistoryChanged);
        if became_read {
            self.emit(CoreEvent::LibraryChanged);
            self.sync_after_read(title_id);
        }
        Ok(())
    }

    /// Marks chapters read or unread (unread also clears their page progress).
    pub fn mark_read(
        &self,
        source_id: String,
        manga_key: String,
        chapter_keys: Vec<String>,
        read: bool,
    ) -> Result<(), CoreError> {
        let id = {
            let mut db = self.db.lock().unwrap();
            let id = db
                .title_id(&source_id, &manga_key)?
                .ok_or(CoreError::TitleNotFound)?;
            db.mark_read(id, &chapter_keys, read)?;
            id
        };
        self.tell_server(&source_id, &chapter_keys, None, read);
        self.emit(CoreEvent::LibraryChanged);
        // Unread lowers the tracker when the highest chapter read goes down (decision 27).
        if read {
            self.sync_after_read(id);
        } else {
            self.sync_after_unread(id);
        }
        Ok(())
    }

    /// Marks a title completed (W5.4): every chapter read, the title moved to the Completed folder
    /// (a library title only), and both sent to the preferred tracker when it's tracked there.
    pub fn mark_title_completed(&self, title_id: i64) -> Result<(), CoreError> {
        let in_library = {
            let mut db = self.db.lock().unwrap();
            let keys: Vec<String> = {
                let mut st = db
                    .conn
                    .prepare("SELECT key FROM chapter WHERE title_id = ?1")?;
                let rows = st.query_map([title_id], |r| r.get(0))?;
                rows.collect::<Result<_, _>>()?
            };
            let exists = db
                .conn
                .query_row("SELECT 1 FROM title WHERE id = ?1", [title_id], |_| Ok(()))
                .map(Some)
                .or_else(|e| match e {
                    rusqlite::Error::QueryReturnedNoRows => Ok(None),
                    e => Err(e),
                })?
                .is_some();
            if !exists {
                return Err(CoreError::TitleNotFound);
            }
            db.mark_read(title_id, &keys, true)?;
            let in_library = sync::in_library(&db, title_id)?;
            if in_library {
                sync::set_status_folder(&db, title_id, TrackerStatus::Completed)?;
            }
            in_library
        };
        self.emit(CoreEvent::LibraryChanged);
        if in_library {
            self.emit(CoreEvent::FoldersChanged);
        }
        self.sync_after_read(title_id);
        if in_library {
            self.sync_after_folders(title_id);
        }
        Ok(())
    }

    /// Where Resume/Start opens: the chapter in progress most recently, else the first unread
    /// chapter after the last read one, else the first chapter. None without stored chapters.
    pub fn resume_point(
        &self,
        source_id: String,
        manga_key: String,
    ) -> Result<Option<ResumePoint>, CoreError> {
        let db = self.db.lock().unwrap();
        let Some(id) = db.title_id(&source_id, &manga_key)? else {
            return Ok(None);
        };
        let chapters = db.stored_chapters(id)?;
        let progress = db.progress(id)?;
        Ok(reader::resume(&chapters, &progress))
    }

    /// The user's reading mode for a title; None = automatic.
    pub fn title_reading_mode(
        &self,
        source_id: String,
        manga_key: String,
    ) -> Result<TitleReadingMode, CoreError> {
        let db = self.db.lock().unwrap();
        match db.title_id(&source_id, &manga_key)? {
            Some(id) => Ok(db.reading_modes(id)?.0),
            None => Ok(TitleReadingMode::Default),
        }
    }

    /// Sets a title's reading mode choice. Call after `manga_details`.
    pub fn set_title_reading_mode(
        &self,
        source_id: String,
        manga_key: String,
        mode: TitleReadingMode,
    ) -> Result<(), CoreError> {
        let db = self.db.lock().unwrap();
        let id = db
            .title_id(&source_id, &manga_key)?
            .ok_or(CoreError::TitleNotFound)?;
        db.set_reading_mode(id, mode)
    }

    /// The mode the reader should use: the title's fixed mode; for Default, Settings › Reader's
    /// mode; for Automatic (or a Default that is automatic), what the title is (the source's
    /// viewer, else its tags from the last details), else right to left.
    pub fn effective_reading_mode(
        &self,
        source_id: String,
        manga_key: String,
    ) -> Result<ReadingMode, CoreError> {
        let db = self.db.lock().unwrap();
        let (choice, suggested) = match db.title_id(&source_id, &manga_key)? {
            Some(id) => db.reading_modes(id)?,
            None => (TitleReadingMode::Default, None),
        };
        let automatic = suggested.unwrap_or(ReadingMode::RightToLeft);
        Ok(match choice {
            TitleReadingMode::Default => db.settings()?.reader_default_mode.unwrap_or(automatic),
            TitleReadingMode::Automatic => automatic,
            TitleReadingMode::LeftToRight => ReadingMode::LeftToRight,
            TitleReadingMode::RightToLeft => ReadingMode::RightToLeft,
            TitleReadingMode::Vertical => ReadingMode::Vertical,
            TitleReadingMode::Webtoon => ReadingMode::Webtoon,
        })
    }

    /// Can "Crop borders" cut this title's pages, the way it is read now? Not in the long strip of a webtoon: its
    /// pictures are one drawing in pieces, which would jump. A manga read as a strip has pages of its own.
    pub fn crop_fits(&self, source_id: String, manga_key: String) -> Result<bool, CoreError> {
        let mode = self.effective_reading_mode(source_id.clone(), manga_key.clone())?;
        if mode != ReadingMode::Webtoon {
            return Ok(true);
        }
        let db = self.db.lock().unwrap();
        let is = match db.title_id(&source_id, &manga_key)? {
            Some(id) => db.reading_modes(id)?.1,
            None => None,
        };
        Ok(is != Some(ReadingMode::Webtoon))
    }

    // ---- in-app browser sessions (B6) -------------------------------------------------------

    /// Hands the core the in-app browser's cookies and User-Agent after the user solved a
    /// challenge or logged in at `url`. Cookies are `Set-Cookie`-style strings for that URL
    /// ("cf_clearance=…; Path=/"; plain "name=value" works). They apply to the URL's host
    /// (without "www.") and its subdomains, replace that host's earlier session, persist across
    /// restarts, and are sent with source requests and returned in image request headers. Pass
    /// the WebView's own UA: Cloudflare only accepts its cookie with the UA that earned it.
    pub fn set_web_session(
        &self,
        url: String,
        cookies: Vec<String>,
        user_agent: Option<String>,
    ) -> Result<(), CoreError> {
        let parsed =
            url::Url::parse(&url).map_err(|e| CoreError::Network(format!("invalid URL: {e}")))?;
        let host =
            http::session_host(&url).ok_or_else(|| CoreError::Network("URL has no host".into()))?;
        let user_agent = user_agent.filter(|u| !u.trim().is_empty());
        self.db
            .lock()
            .unwrap()
            .set_web_session(&host, &cookies, user_agent.as_deref())?;
        http::clear_sessions(Some(&host));
        http::set_session(
            &host,
            &parsed,
            http::WebSession {
                cookies,
                user_agent,
            },
        );
        Ok(())
    }

    /// Stored in-app browser sessions (Settings › Advanced: clear cookies).
    pub fn web_sessions(&self) -> Result<Vec<WebSession>, CoreError> {
        self.db.lock().unwrap().web_sessions()
    }

    /// Forgets the session for a URL's host, or all sessions when `url` is null. Also drops the
    /// cookies sites set during normal requests.
    pub fn clear_web_sessions(&self, url: Option<String>) -> Result<(), CoreError> {
        let host = url.as_deref().and_then(http::session_host);
        self.db
            .lock()
            .unwrap()
            .clear_web_sessions(host.as_deref())?;
        http::clear_sessions(host.as_deref());
        Ok(())
    }

    // ---- history ---------------------------------------------------------------------------

    /// Records that a title page was opened. Call after `manga_details` (or for a library
    /// title). Does nothing in incognito mode.
    pub fn record_opened(&self, source_id: String, key: String) -> Result<(), CoreError> {
        {
            let db = self.db.lock().unwrap();
            if db.settings()?.incognito {
                return Ok(());
            }
            if db.title_by_key(&source_id, &key)?.is_none() {
                return Err(CoreError::TitleNotFound);
            }
            let id = db.upsert_title(&source_id, &key, "", None, None)?;
            db.record_history(id, None, None)?;
        }
        self.emit(CoreEvent::HistoryChanged);
        Ok(())
    }

    /// History, newest first.
    pub fn history(&self, limit: u32, offset: u32) -> Result<Vec<HistoryEntry>, CoreError> {
        self.db.lock().unwrap().history(limit, offset)
    }

    pub fn remove_history(&self, entry_id: i64) -> Result<(), CoreError> {
        self.db.lock().unwrap().remove_history(entry_id)?;
        self.emit(CoreEvent::HistoryChanged);
        Ok(())
    }

    pub fn clear_history(&self) -> Result<(), CoreError> {
        self.db.lock().unwrap().clear_history()?;
        self.emit(CoreEvent::HistoryChanged);
        Ok(())
    }
}

impl Core {
    fn build(db: db::Db, demo: bool, data_dir: std::path::PathBuf) -> Result<Arc<Self>, CoreError> {
        // The demo source is one too. Only the core's own tests have it in both builds.
        let demo = demo && (sources_included() || cfg!(test));
        let core = Self {
            db: Arc::new(Mutex::new(db)),
            listeners: Mutex::new(Vec::new()),
            loaded: Mutex::new(HashMap::new()),
            demo,
            data_dir,
            downloads_ctl: Arc::new(downloads::Ctl::default()),
            sync_ctl: Arc::new(sync::Ctl::default()),
            page_upscaler: Mutex::new(None),
            pdf: files::SharedPdf::default(),
            device_sync: device_sync::Busy::default(),
            drive: google_drive::Session::default(),
            importing: backup::Importing::default(),
            servers_ctl: Arc::default(),
        };
        if demo {
            core.seed_demo()?;
        }
        for s in core.db.lock().unwrap().web_sessions()? {
            if let Ok(u) = url::Url::parse(&format!("https://{}/", s.host)) {
                http::set_session(
                    &s.host,
                    &u,
                    http::WebSession {
                        cookies: s.cookies,
                        user_agent: s.user_agent,
                    },
                );
            }
        }
        let core = Arc::new(core);
        Self::start_download_worker(&core);
        bake::start_worker(&core);
        sync::start_worker(&core);
        servers::start_worker(&core);
        Ok(core)
    }

    /// Adds the demo list and installs the main demo source at version 1 (so an update shows).
    fn seed_demo(&self) -> Result<(), CoreError> {
        let mut db = self.db.lock().unwrap();
        if db.source_list(demo::LIST_URL)?.is_none() {
            db.add_source_list(demo::LIST_URL)?;
            let parsed = demo_list();
            db.store_list(demo::LIST_URL, Ok(&parsed))?;
            if db.installed_row(demo::MAIN_ID)?.is_none() {
                let m = demo::manifest(demo::MAIN_ID, 1).expect("demo manifest");
                db.install(&m, None, Some(demo::LIST_URL), None)?;
            }
        }
        Ok(())
    }

    fn fetch_list(&self, url: &str) -> Result<source::list::ParsedList, CoreError> {
        if url == demo::LIST_URL && self.demo {
            return Ok(demo_list());
        }
        let parsed = url::Url::parse(url)
            .map_err(|e| CoreError::InvalidSourceList(format!("invalid URL: {e}")))?;
        if !matches!(parsed.scheme(), "https" | "http") {
            return Err(CoreError::InvalidSourceList("URL must use https".into()));
        }
        if !sources_included() {
            return source::read_list(url, &[]);
        }
        source::read_list(url, &http::get_app(url)?)
    }

    fn after_install(&self, id: &str) -> Result<SourceInfo, CoreError> {
        self.loaded.lock().unwrap().remove(id);
        self.emit(CoreEvent::SourcesChanged);
        self.sync_sources_changed();
        self.db
            .lock()
            .unwrap()
            .source_infos(true)?
            .into_iter()
            .find(|s| s.id == id)
            .ok_or_else(|| CoreError::SourceNotInstalled(id.into()))
    }

    /// The loaded source for an installed id, instantiating it on first use.
    fn source(&self, id: &str) -> Result<DynSource, CoreError> {
        if let Some(s) = self.loaded.lock().unwrap().get(id) {
            return Ok(s.clone());
        }
        if id == files::ID {
            return Ok(Arc::new(files::FilesSource::new(
                self.db.clone(),
                self.pdf.clone(),
            )));
        }
        let (row, pkg) = {
            let db = self.db.lock().unwrap();
            let row = db
                .installed_row(id)?
                .ok_or_else(|| CoreError::SourceNotInstalled(id.into()))?;
            (row, db.package(id)?.flatten())
        };
        let src: DynSource = match pkg {
            None if self.demo && demo::manifest(id, 1).is_some() => {
                Arc::new(demo::DemoSource::new(row.manifest))
            }
            None if id.starts_with(source::komga::PREFIX) => {
                Arc::new(self.server_source(row.manifest)?)
            }
            None => return Err(CoreError::SourceNotInstalled(id.into())),
            Some(bytes) => source::load(&bytes, self.db.clone())?,
        };
        self.loaded
            .lock()
            .unwrap()
            .entry(id.to_string())
            .or_insert(src.clone());
        Ok(src)
    }

    /// Pages from the source (not from downloads), with session headers.
    pub(crate) fn remote_pages(
        &self,
        source_id: &str,
        manga_key: &str,
        chapter: &Chapter,
    ) -> Result<Vec<Page>, CoreError> {
        let src = self.source(source_id)?;
        let mut manga = source::bare_manga(source_id, manga_key);
        if let Some((name, cover, url)) =
            self.db.lock().unwrap().title_by_key(source_id, manga_key)?
        {
            manga.title = name;
            manga.cover_url = cover;
            manga.url = url;
        }
        let mut pages = src.pages(&manga, chapter)?;
        for p in &mut pages {
            if let Some(u) = p.url.clone() {
                with_session_headers(&u, &mut p.headers);
            }
        }
        Ok(pages)
    }

    fn mark_in_library(&self, items: &mut [MangaSummary]) -> Result<(), CoreError> {
        let db = self.db.lock().unwrap();
        for i in items {
            i.in_library = db.in_library(&i.source_id, &i.key)?;
        }
        Ok(())
    }

    fn fetch_manga(
        &self,
        source_id: &str,
        key: &str,
        details: bool,
        chapters: bool,
    ) -> Result<MangaWithChapters, CoreError> {
        let src = self.source(source_id)?;
        let mut known = source::bare_manga(source_id, key);
        if let Some((name, cover, url)) = self.db.lock().unwrap().title_by_key(source_id, key)? {
            known.title = name;
            known.cover_url = cover;
            known.url = url;
        }
        let chapters_requested = chapters;
        let (mut d, ch) = src.manga(&known, details, chapters)?;
        d.source_id = source_id.to_string();
        d.key = key.to_string();
        if d.title.is_empty() {
            d.title = known.title;
        }
        let chapters = ch.unwrap_or_default();
        let mut stored = None;
        {
            let mut db = self.db.lock().unwrap();
            if details && !d.title.is_empty() {
                let id = db.upsert_title(
                    source_id,
                    key,
                    &d.title,
                    d.cover_url.as_deref(),
                    d.url.as_deref(),
                )?;
                db.set_viewer(id, d.viewer, &d.tags)?;
                db.set_status(id, d.status)?;
            }
            // Keep chapters of known titles for progress, unread counts and offline use.
            if chapters_requested {
                if let Some(id) = db.title_id(source_id, key)? {
                    db.store_chapters(id, &chapters)?;
                    stored = Some(id);
                }
            }
            d.in_library = db.in_library(source_id, key)?;
        }
        if let Some(id) = stored {
            self.take_places(source_id, id, &src.places(key))?;
            self.sync_after_chapters(id);
        }
        if chapters_requested && d.in_library.is_some() {
            self.emit(CoreEvent::LibraryChanged);
        }
        Ok(MangaWithChapters {
            details: d,
            chapters,
        })
    }

    fn global_search_impl(
        &self,
        query: &str,
        listener: Option<Arc<dyn SearchListener>>,
    ) -> Result<Vec<SourceResults>, CoreError> {
        let installed = self.installed_sources()?;
        let listener = listener.as_ref();
        let results: Vec<SourceResults> = std::thread::scope(|s| {
            let handles: Vec<_> = installed
                .iter()
                .map(|info| {
                    s.spawn(move || {
                        let r = self.browse(
                            info.id.clone(),
                            None,
                            Some(query.to_string()),
                            Vec::new(),
                            1,
                        );
                        let res = match r {
                            Ok(p) => SourceResults {
                                source_id: info.id.clone(),
                                source_name: info.name.clone(),
                                items: p.items,
                                has_next: p.has_next,
                                error: None,
                            },
                            Err(e) => SourceResults {
                                source_id: info.id.clone(),
                                source_name: info.name.clone(),
                                items: Vec::new(),
                                has_next: false,
                                error: Some(e.to_string()),
                            },
                        };
                        if let Some(l) = listener {
                            l.on_source_results(res.clone());
                        }
                        res
                    })
                })
                .collect();
            handles.into_iter().map(|h| h.join().unwrap()).collect()
        });
        Ok(results)
    }

    fn emit(&self, event: CoreEvent) {
        let listeners = self.listeners.lock().unwrap().clone();
        for l in listeners {
            l.on_event(event.clone());
        }
    }
}

/// Adds the in-app browser session's Cookie and User-Agent for an image URL. The session UA
/// replaces any other; cookies are added unless the source set its own Cookie header.
fn with_session_headers(url: &str, headers: &mut HashMap<String, String>) {
    for (k, v) in http::image_headers(url) {
        if k == "User-Agent" {
            headers.retain(|h, _| !h.eq_ignore_ascii_case("user-agent"));
            headers.insert(k, v);
        } else if !headers.keys().any(|h| h.eq_ignore_ascii_case(&k)) {
            headers.insert(k, v);
        }
    }
}

fn demo_list() -> source::list::ParsedList {
    source::list::ParsedList {
        name: Some(demo::LIST_NAME.into()),
        entries: demo::list_entries(),
    }
}

#[cfg(all(test, feature = "sources"))]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};

    struct Counter(AtomicUsize);
    impl EventListener for Counter {
        fn on_event(&self, _e: CoreEvent) {
            self.0.fetch_add(1, Ordering::SeqCst);
        }
    }

    #[test]
    fn seeds_tracker_folders() {
        let core = Core::in_memory().unwrap();
        let f = core.folders().unwrap();
        let keys: Vec<_> = f.iter().filter_map(|f| f.status_key.clone()).collect();
        assert_eq!(
            keys,
            [
                "reading",
                "planning",
                "completed",
                "on_hold",
                "dropped",
                "rereading"
            ]
        );
        assert!(f.iter().all(|f| f.kind == FolderKind::TrackerStatus));
    }

    #[test]
    fn custom_folders_crud_and_events() {
        let core = Core::in_memory().unwrap();
        let c = Arc::new(Counter(AtomicUsize::new(0)));
        core.subscribe(c.clone());
        let fav = core.create_folder("Favorites".into()).unwrap();
        assert_eq!(fav.kind, FolderKind::Custom);
        core.rename_folder(fav.id, "Faves".into()).unwrap();
        assert_eq!(core.folders().unwrap().last().unwrap().name, "Faves");
        core.delete_folder(fav.id).unwrap();
        assert_eq!(core.folders().unwrap().len(), 6);
        assert_eq!(c.0.load(Ordering::SeqCst), 3);
    }

    #[test]
    fn tracker_folders_are_locked() {
        let core = Core::in_memory().unwrap();
        let reading = core.folders().unwrap()[0].id;
        assert!(matches!(
            core.rename_folder(reading, "x".into()),
            Err(CoreError::FolderLocked)
        ));
        assert!(matches!(
            core.delete_folder(reading),
            Err(CoreError::FolderLocked)
        ));
    }

    #[test]
    fn rejects_blank_and_duplicate_names() {
        let core = Core::in_memory().unwrap();
        assert!(matches!(
            core.create_folder("  ".into()),
            Err(CoreError::InvalidName)
        ));
        core.create_folder("Weekend".into()).unwrap();
        assert!(matches!(
            core.create_folder("weekend".into()),
            Err(CoreError::DuplicateName)
        ));
    }

    #[test]
    fn settings_round_trip_and_persist() {
        let dir = tempfile::tempdir().unwrap();
        let cfg = CoreConfig {
            data_dir: dir.path().to_string_lossy().into(),
            demo_sources: false,
        };
        let core = Core::new(cfg.clone()).unwrap();
        assert_eq!(core.settings().unwrap(), AppSettings::default());
        let s = AppSettings {
            theme: Theme::Light,
            true_black: true,
            grid_columns_portrait: 4,
            ..AppSettings::default()
        };
        core.set_settings(s.clone()).unwrap();
        drop(core);
        assert_eq!(Core::new(cfg).unwrap().settings().unwrap(), s);
    }

    #[test]
    fn library_starts_empty() {
        let core = Core::in_memory().unwrap();
        assert!(core.library(None).unwrap().is_empty());
    }

    #[test]
    fn reorder_custom_folders() {
        let core = Core::in_memory().unwrap();
        let a = core.create_folder("A".into()).unwrap();
        let b = core.create_folder("B".into()).unwrap();
        let c = core.create_folder("C".into()).unwrap();
        core.reorder_folders(vec![c.id, a.id, b.id]).unwrap();
        let names: Vec<_> = core
            .folders()
            .unwrap()
            .into_iter()
            .skip(6)
            .map(|f| f.name)
            .collect();
        assert_eq!(names, ["C", "A", "B"]);
        assert_eq!(
            core.folders().unwrap()[0].status_key.as_deref(),
            Some("reading")
        );
        assert!(core.reorder_folders(vec![a.id, b.id]).is_err());
        let tracker = core.folders().unwrap()[0].id;
        assert!(matches!(
            core.reorder_folders(vec![tracker, a.id, b.id]),
            Err(CoreError::FolderLocked)
        ));
        assert_eq!(core.library_count().unwrap(), 0);
    }

    #[test]
    fn extended_settings_and_default_folder() {
        let core = Core::in_memory().unwrap();
        let f = core.create_folder("Weekly".into()).unwrap();
        let s = AppSettings {
            grid_columns_landscape: 42,
            cover_title: CoverTitle::Hidden,
            tap_on_cover: CoverTapAction::ResumeReading,
            default_folder_id: Some(f.id),
            incognito: true,
            badge_upscaled: true,
            notify_new_chapters: false,
            refresh_skip_unstarted: true,
            ..AppSettings::default()
        };
        core.set_settings(s.clone()).unwrap();
        let got = core.settings().unwrap();
        assert_eq!(got.grid_columns_landscape, 10);
        assert_eq!(
            AppSettings {
                grid_columns_landscape: 42,
                ..got.clone()
            },
            s
        );
        core.delete_folder(f.id).unwrap();
        assert_eq!(core.settings().unwrap().default_folder_id, None);
        assert!(matches!(
            core.set_settings(AppSettings {
                default_folder_id: Some(9999),
                ..AppSettings::default()
            }),
            Err(CoreError::FolderNotFound)
        ));
    }

    fn demo() -> Arc<Core> {
        Core::in_memory().unwrap()
    }

    #[test]
    fn onboarding_steps() {
        let core = demo();
        assert_eq!(
            core.onboarding_state().unwrap().pending_steps,
            [
                OnboardingStep::Welcome,
                OnboardingStep::Tracker,
                OnboardingStep::Sources,
                OnboardingStep::Upscaling
            ]
        );
        core.complete_onboarding_step(OnboardingStep::Welcome)
            .unwrap();
        // Signed in to AniList already: the tracker step isn't shown.
        let account = tracker::TrackerAccount {
            tracker: tracker::Tracker::AniList,
            user_id: 1,
            name: "ntx".into(),
            avatar_url: None,
            expires_at: None,
        };
        tracker::save_account(&core.db.lock().unwrap(), Some(&account), account.tracker).unwrap();
        assert_eq!(
            core.onboarding_state().unwrap().pending_steps,
            [OnboardingStep::Sources, OnboardingStep::Upscaling]
        );
        tracker::save_account(&core.db.lock().unwrap(), None, tracker::Tracker::AniList).unwrap();
        assert_eq!(
            core.onboarding_state().unwrap().pending_steps,
            [
                OnboardingStep::Tracker,
                OnboardingStep::Sources,
                OnboardingStep::Upscaling
            ]
        );
        core.complete_onboarding_step(OnboardingStep::Tracker)
            .unwrap();
        core.complete_onboarding_step(OnboardingStep::Sources)
            .unwrap();
        assert_eq!(
            core.onboarding_state().unwrap().pending_steps,
            [OnboardingStep::Upscaling]
        );
        core.complete_onboarding_step(OnboardingStep::Upscaling)
            .unwrap();
        assert!(core.onboarding_state().unwrap().pending_steps.is_empty());
    }

    #[test]
    fn no_default_list_only_demo() {
        let core = demo();
        let lists = core.source_lists().unwrap();
        assert_eq!(lists.len(), 1);
        assert_eq!(lists[0].url, demo::LIST_URL);
        assert_eq!(lists[0].name, demo::LIST_NAME);
        assert_eq!(lists[0].source_count, 2);
        assert!(matches!(
            core.add_source_list(demo::LIST_URL.into()),
            Err(CoreError::DuplicateSourceList)
        ));
        assert!(matches!(
            core.add_source_list("ftp://example.com/x.json".into()),
            Err(CoreError::InvalidSourceList(_))
        ));
        // A real core starts with no lists and no sources.
        let dir = tempfile::tempdir().unwrap();
        let real = Core::new(CoreConfig {
            data_dir: dir.path().to_string_lossy().into(),
            demo_sources: false,
        })
        .unwrap();
        assert!(real.source_lists().unwrap().is_empty());
        assert!(real.installed_sources().unwrap().is_empty());
        assert!(real.available_sources().unwrap().is_empty());
    }

    #[test]
    fn sources_install_update_order() {
        let core = demo();
        let c = Arc::new(Counter(AtomicUsize::new(0)));
        core.subscribe(c.clone());
        let installed = core.installed_sources().unwrap();
        assert_eq!(installed.len(), 1);
        assert_eq!(installed[0].id, demo::MAIN_ID);
        assert_eq!(installed[0].version, 1);
        assert!(installed[0].update_available);
        assert!(
            installed[0].icon_url.is_some(),
            "falls back to the list entry's icon"
        );
        let avail = core.available_sources().unwrap();
        assert_eq!(avail.len(), 2);
        assert!(avail
            .iter()
            .any(|s| s.id == demo::SECOND_ID && !s.installed));

        let up = core.update_source(demo::MAIN_ID.into()).unwrap();
        assert_eq!(up.version, 2);
        assert!(!up.update_available);
        assert!(matches!(
            core.update_source(demo::SECOND_ID.into()),
            Err(CoreError::SourceNotInstalled(_))
        ));
        core.install_source(demo::SECOND_ID.into()).unwrap();
        let ids = |core: &Core| -> Vec<String> {
            core.installed_sources()
                .unwrap()
                .into_iter()
                .map(|s| s.id)
                .collect()
        };
        assert_eq!(ids(&core), [demo::MAIN_ID, demo::SECOND_ID]);
        core.reorder_sources(vec![demo::SECOND_ID.into(), demo::MAIN_ID.into()])
            .unwrap();
        assert_eq!(ids(&core), [demo::SECOND_ID, demo::MAIN_ID]);
        core.set_preferred_source(Some(demo::MAIN_ID.into()))
            .unwrap();
        assert_eq!(ids(&core), [demo::MAIN_ID, demo::SECOND_ID]);
        assert!(core.installed_sources().unwrap()[0].preferred);
        assert!(core.reorder_sources(vec![demo::MAIN_ID.into()]).is_err());
        assert!(core.set_preferred_source(Some("nope".into())).is_err());
        core.uninstall_source(demo::SECOND_ID.into()).unwrap();
        assert_eq!(ids(&core), [demo::MAIN_ID]);
        assert!(matches!(
            core.install_source("missing".into()),
            Err(CoreError::SourceNotFound(_))
        ));
        assert_eq!(c.0.load(Ordering::SeqCst), 5);
        assert!(matches!(
            core.install_source_package(b"junk".to_vec()),
            Err(CoreError::InvalidPackage(_))
        ));
    }

    #[test]
    fn browse_search_and_filters() {
        let core = demo();
        let id = demo::MAIN_ID.to_string();
        let listings = core.source_listings(id.clone()).unwrap();
        assert_eq!(listings[0].id, "popular");
        assert!(!core.source_filters(id.clone()).unwrap().is_empty());
        let p1 = core
            .browse(id.clone(), Some("popular".into()), None, vec![], 1)
            .unwrap();
        assert_eq!(p1.items.len(), 20);
        assert!(p1.has_next);
        let p4 = core
            .browse(id.clone(), Some("popular".into()), None, vec![], 4)
            .unwrap();
        assert_eq!(p4.items.len(), 4);
        assert!(!p4.has_next);
        let found = core
            .browse(id.clone(), None, Some("crimson".into()), vec![], 1)
            .unwrap();
        assert!(!found.items.is_empty());
        assert!(found.items.iter().all(|m| m.title.contains("Crimson")));
        let done = core
            .browse(
                id.clone(),
                None,
                None,
                vec![FilterValue::Check {
                    id: "completed".into(),
                    value: 1,
                }],
                1,
            )
            .unwrap();
        assert_eq!(done.items[0].key, "demo-0");
        assert_eq!(done.items[1].key, "demo-3");
        assert!(matches!(
            core.browse("x".into(), None, None, vec![], 1),
            Err(CoreError::SourceNotInstalled(_))
        ));
    }

    #[test]
    fn details_library_and_history() {
        let core = demo();
        let id = demo::MAIN_ID.to_string();
        let d = core.manga_details(id.clone(), "demo-5".into()).unwrap();
        assert_eq!(d.title, "The Lunar Blade");
        assert_eq!(d.in_library, None);
        let ch = core.chapters(id.clone(), "demo-5".into()).unwrap();
        assert_eq!(ch.len(), 40);
        assert_eq!(ch[0].number, Some(40.0));
        let both = core
            .manga_with_chapters(id.clone(), "demo-5".into())
            .unwrap();
        assert_eq!(both.details.title, d.title);
        assert_eq!(both.chapters.len(), 40);

        let fav = core.create_folder("Favorites".into()).unwrap();
        // Not opened before: add_to_library fetches the details itself.
        let t2 = core
            .add_to_library(id.clone(), "demo-9".into(), vec![])
            .unwrap();
        let t1 = core
            .add_to_library(id.clone(), "demo-5".into(), vec![fav.id])
            .unwrap();
        assert_eq!(core.library_count().unwrap(), 2);
        let all = core.library(None).unwrap();
        assert_eq!(all[0].name, "The Crimson Garden");
        assert_eq!(all[1].name, "The Lunar Blade");
        assert_eq!(all[1].key, "demo-5");
        assert!(all[1].cover_url.is_some());
        assert_eq!(core.library(Some(fav.id)).unwrap().len(), 1);
        assert_eq!(core.title_folders(t1).unwrap(), [fav.id]);
        let reading = core.folders().unwrap()[0].id;
        core.set_title_folders(t2, vec![reading, fav.id]).unwrap();
        assert_eq!(core.title_folders(t2).unwrap(), [reading, fav.id]);
        assert_eq!(
            core.manga_details(id.clone(), "demo-5".into())
                .unwrap()
                .in_library,
            Some(t1)
        );
        let page = core
            .browse(id.clone(), Some("popular".into()), None, vec![], 1)
            .unwrap();
        assert_eq!(page.items[5].in_library, Some(t1));
        assert!(matches!(
            core.add_to_library(id.clone(), "demo-1".into(), vec![9999]),
            Err(CoreError::FolderNotFound)
        ));

        core.record_opened(id.clone(), "demo-5".into()).unwrap();
        core.record_opened(id.clone(), "demo-9".into()).unwrap();
        assert!(matches!(
            core.record_opened(id.clone(), "demo-30".into()),
            Err(CoreError::TitleNotFound)
        ));
        let h = core.history(10, 0).unwrap();
        assert_eq!(h.len(), 2);
        assert!(h.iter().any(|e| e.title == "The Lunar Blade"));
        core.remove_history(h[0].id).unwrap();
        assert_eq!(core.history(10, 0).unwrap().len(), 1);

        core.remove_from_library(t1).unwrap();
        assert_eq!(core.library_count().unwrap(), 1);
        assert_eq!(core.library(Some(fav.id)).unwrap()[0].key, "demo-9");
        assert!(matches!(
            core.remove_from_library(t1),
            Err(CoreError::TitleNotFound)
        ));

        core.clear_history().unwrap();
        let s = AppSettings {
            incognito: true,
            ..core.settings().unwrap()
        };
        core.set_settings(s).unwrap();
        core.record_opened(id, "demo-5".into()).unwrap();
        assert!(core.history(10, 0).unwrap().is_empty());
    }

    struct Collect(Mutex<Vec<String>>);
    impl SearchListener for Collect {
        fn on_source_results(&self, r: SourceResults) {
            self.0.lock().unwrap().push(r.source_id);
        }
    }

    #[test]
    fn global_search_and_images() {
        let core = demo();
        core.install_source(demo::SECOND_ID.into()).unwrap();
        core.set_preferred_source(Some(demo::SECOND_ID.into()))
            .unwrap();
        let l = Arc::new(Collect(Mutex::new(Vec::new())));
        let r = core
            .global_search_streaming("golden".into(), l.clone())
            .unwrap();
        assert_eq!(r[0].source_id, demo::SECOND_ID);
        assert_eq!(r.len(), 2);
        assert!(r.iter().all(|x| x.error.is_none() && !x.items.is_empty()));
        assert_eq!(l.0.lock().unwrap().len(), 2);
        assert_eq!(core.global_search("golden".into()).unwrap().len(), 2);

        let img = core
            .image_request(demo::MAIN_ID.into(), "https://x/y.png".into())
            .unwrap();
        assert_eq!(img.url, "https://x/y.png");
        assert!(img.headers.contains_key("Referer"));
        let plain = core
            .image_request("gone".into(), "https://x/y.png".into())
            .unwrap();
        assert!(plain.headers.is_empty());
    }

    #[test]
    fn migrates_m0_database() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("comicly.db");
        {
            let conn = rusqlite::Connection::open(&path).unwrap();
            conn.execute_batch(db::MIGRATIONS[0]).unwrap();
            conn.pragma_update(None, "user_version", 1).unwrap();
            conn.execute(
                "INSERT INTO folder (name, kind, sort) VALUES ('Mine', 'custom', 7)",
                [],
            )
            .unwrap();
        }
        let core = Core::new(CoreConfig {
            data_dir: dir.path().to_string_lossy().into(),
            demo_sources: true,
        })
        .unwrap();
        assert_eq!(core.folders().unwrap().len(), 7);
        assert_eq!(core.source_lists().unwrap().len(), 1);
        assert_eq!(core.installed_sources().unwrap().len(), 1);
        drop(core);
        // Re-opening doesn't re-seed or fail.
        let core = Core::new(CoreConfig {
            data_dir: dir.path().to_string_lossy().into(),
            demo_sources: true,
        })
        .unwrap();
        assert_eq!(core.installed_sources().unwrap().len(), 1);
    }

    /// Aidoku's example source (aidoku-rs `examples/example-source`, MIT), built for wasm32.
    const EXAMPLE_WASM: &[u8] = include_bytes!("../tests/fixtures/example-source.wasm");
    const EXAMPLE_JSON: &str = r#"{"info":{"id":"en.example-source","name":"Example Source","version":1,"url":"https://aidoku.app","contentRating":0,"languages":["en"]},"listings":[{"id":"test","name":"Test"}]}"#;

    fn example_core() -> Arc<Core> {
        let core = demo();
        let pkg = source::package::build_test_package(EXAMPLE_JSON, EXAMPLE_WASM);
        let info = core.install_source_package(pkg).unwrap();
        assert_eq!(info.id, "en.example-source");
        assert!(info.installed);
        core
    }

    #[test]
    fn wasm_example_source_browse() {
        let core = example_core();
        let id = "en.example-source".to_string();
        let listings = core.source_listings(id.clone()).unwrap();
        let ids: Vec<_> = listings.iter().map(|l| l.id.as_str()).collect();
        assert_eq!(ids, ["test", "listing"]);
        assert_eq!(listings[1].kind, ListingKind::List);

        let filters = core.source_filters(id.clone()).unwrap();
        assert_eq!(filters.len(), 7);
        assert!(matches!(filters[1].kind, FilterKind::Sort { .. }));
        assert!(matches!(
            filters[4].kind,
            FilterKind::MultiSelect {
                can_exclude: true,
                ..
            }
        ));
        assert!(matches!(
            filters[6].kind,
            FilterKind::Range { decimal: true, .. }
        ));

        let p = core.browse(id.clone(), None, None, vec![], 1).unwrap();
        assert_eq!(p.items.len(), 20);
        assert_eq!(p.items[0].title, "Manga 1");
        assert!(p.has_next);
        let q = core
            .browse(
                id.clone(),
                None,
                Some("Manga 2".into()),
                vec![FilterValue::Sort {
                    id: "sort".into(),
                    index: 1,
                    ascending: false,
                }],
                2,
            )
            .unwrap();
        assert_eq!(q.items.len(), 9);
        assert_eq!(q.items[0].title, "Manga 21");

        let l = core
            .browse(id.clone(), Some("listing".into()), None, vec![], 1)
            .unwrap();
        assert_eq!(l.items.len(), 1);
        let err = core
            .browse(id.clone(), Some("test".into()), None, vec![], 1)
            .unwrap_err();
        assert!(
            matches!(&err, CoreError::Source(m) if m.contains("Not supported")),
            "{err:?}"
        );
        let img = core
            .image_request(id, "https://aidoku.app/images/icon.png".into())
            .unwrap();
        assert_eq!(
            img.headers.get("Referer").map(String::as_str),
            Some("https://aidoku.app/")
        );
    }

    #[test]
    fn wasm_example_source_title() {
        let core = example_core();
        let id = "en.example-source".to_string();
        // Chapters only: no network involved.
        let ch = core.chapters(id.clone(), "3".into()).unwrap();
        assert_eq!(ch.len(), 8);
        assert_eq!(ch[0].number, Some(8.0));
        assert_eq!(ch[2].date_uploaded, Some(1692318525));
        assert_eq!(ch[1].title.as_deref(), Some("Title"));
        let t = core.add_to_library(id.clone(), "3".into(), vec![]).unwrap();
        let lib = core.library(None).unwrap();
        assert_eq!(lib[0].title_id, t);
        assert_eq!(lib[0].name, "");
    }

    /// Serves a source list and packages on 127.0.0.1; `version` picks what the list offers.
    fn serve_list(version: Arc<AtomicUsize>) -> String {
        use std::io::{Read, Write};
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let Ok(mut stream) = stream else { continue };
                let mut buf = [0u8; 4096];
                let n = stream.read(&mut buf).unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]).to_string();
                let path = req.split_whitespace().nth(1).unwrap_or("/").to_string();
                let v = version.load(Ordering::SeqCst);
                let (status, body): (&str, Vec<u8>) = if path == "/repo/index.min.json" {
                    let json = format!(
                        r#"{{"name":"Local","sources":[{{"id":"en.example-source","name":"Example Source","version":{v},"iconURL":"icons/x.png","downloadURL":"sources/example-v{v}.aix","languages":["en"],"contentRating":0}}]}}"#
                    );
                    ("200 OK", json.into_bytes())
                } else if let Some(ver) = path
                    .strip_prefix("/repo/sources/example-v")
                    .and_then(|p| p.strip_suffix(".aix"))
                {
                    let json =
                        EXAMPLE_JSON.replace(r#""version":1"#, &format!(r#""version":{ver}"#));
                    (
                        "200 OK",
                        source::package::build_test_package(&json, EXAMPLE_WASM),
                    )
                } else {
                    ("404 Not Found", b"nope".to_vec())
                };
                let _ = write!(
                    stream,
                    "HTTP/1.1 {status}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    body.len()
                );
                let _ = stream.write_all(&body);
            }
        });
        format!("http://{addr}/repo/index.min.json")
    }

    #[test]
    fn list_install_update_over_http() {
        let version = Arc::new(AtomicUsize::new(1));
        let url = serve_list(version.clone());
        let dir = tempfile::tempdir().unwrap();
        let core = Core::new(CoreConfig {
            data_dir: dir.path().to_string_lossy().into(),
            demo_sources: false,
        })
        .unwrap();
        let list = core.add_source_list(url.clone()).unwrap();
        assert_eq!(list.name, "Local");
        assert_eq!(list.source_count, 1);
        assert!(list.last_refreshed.is_some());
        let avail = core.available_sources().unwrap();
        assert_eq!(
            avail[0].icon_url.as_deref(),
            Some(url.replace("index.min.json", "icons/x.png").as_str())
        );
        assert!(!avail[0].installed);

        let info = core.install_source("en.example-source".into()).unwrap();
        assert_eq!(info.version, 1);
        assert_eq!(info.list_url.as_deref(), Some(url.as_str()));
        assert_eq!(core.chapters(info.id.clone(), "1".into()).unwrap().len(), 8);

        version.store(2, Ordering::SeqCst);
        let lists = core.refresh_source_lists().unwrap();
        let local = lists.iter().find(|l| l.url == url).unwrap();
        assert_eq!(local.error, None);
        assert!(core.installed_sources().unwrap()[0].update_available);
        let up = core.update_source(info.id.clone()).unwrap();
        assert_eq!(up.version, 2);
        assert!(!up.update_available);
        assert_eq!(core.chapters(info.id.clone(), "1".into()).unwrap().len(), 8);

        // Installed sources survive a restart.
        drop(core);
        let core = Core::new(CoreConfig {
            data_dir: dir.path().to_string_lossy().into(),
            demo_sources: false,
        })
        .unwrap();
        assert_eq!(core.installed_sources().unwrap()[0].version, 2);
        assert_eq!(
            core.browse(info.id.clone(), None, None, vec![], 1)
                .unwrap()
                .items
                .len(),
            20
        );
        core.remove_source_list(url.clone()).unwrap();
        assert!(core.installed_sources().unwrap()[0].installed);
        core.uninstall_source(info.id).unwrap();
        assert!(core.installed_sources().unwrap().is_empty());
        assert!(matches!(
            core.add_source_list(url.replace("index.min.json", "missing.json")),
            Err(CoreError::Network(_))
        ));
    }

    #[test]
    fn demo_pages() {
        let core = demo();
        let id = demo::MAIN_ID.to_string();
        let ch = core.chapters(id.clone(), "demo-2".into()).unwrap();
        let pages = core.pages(id, "demo-2".into(), ch[0].clone()).unwrap();
        assert_eq!(pages.len(), 9);
        assert_eq!(pages[0].index, 0);
        assert!(pages[0].url.as_deref().unwrap().contains("demo-2-"));
        assert!(pages[0].headers.contains_key("Referer"));
        assert!(pages[8].url.is_none());
        assert!(pages[8].text.as_deref().unwrap().starts_with("# End of"));
    }

    #[test]
    fn wasm_example_source_pages() {
        let core = example_core();
        let id = "en.example-source".to_string();
        let ch = core.chapters(id.clone(), "3".into()).unwrap();
        let pages = core.pages(id, "3".into(), ch[0].clone()).unwrap();
        assert_eq!(pages.len(), 2);
        assert_eq!(
            pages[0].url.as_deref(),
            Some("https://aidoku.app/images/icon.png")
        );
        assert_eq!(pages[0].description.as_deref(), Some("Description"));
        assert!(pages[0].headers.contains_key("User-Agent"));
        assert_eq!(pages[1].index, 1);
        assert!(pages[1].text.as_deref().unwrap().starts_with("# Title"));
        assert!(pages[1].url.is_none());
    }

    #[test]
    fn migration_3_drops_unused_preadded_list() {
        for keep in [false, true] {
            let dir = tempfile::tempdir().unwrap();
            {
                let conn = rusqlite::Connection::open(dir.path().join("comicly.db")).unwrap();
                conn.execute_batch(db::MIGRATIONS[0]).unwrap();
                conn.execute_batch(db::MIGRATIONS[1]).unwrap();
                conn.pragma_update(None, "user_version", 2).unwrap();
                // What migration 2 used to seed.
                conn.execute(
                    "INSERT INTO source_list (url, name, sort, official) VALUES ('https://example.com/index.min.json', 'Pre-added', 0, 1)",
                    [],
                )
                .unwrap();
                if keep {
                    conn.execute(
                        "INSERT INTO installed_source (id, name, version, languages, content_rating, list_url, sort, installed_at)
                         VALUES ('en.x', 'X', 1, 'en', 0, 'https://example.com/index.min.json', 0, 0)",
                        [],
                    )
                    .unwrap();
                }
            }
            let core = Core::new(CoreConfig {
                data_dir: dir.path().to_string_lossy().into(),
                demo_sources: false,
            })
            .unwrap();
            let lists = core.source_lists().unwrap();
            assert_eq!(lists.len(), keep as usize, "keep = {keep}");
        }
    }

    const NET_TEST_WASM: &[u8] = include_bytes!("../tests/fixtures/net-test-source.wasm");

    /// Serves `/list` behind a fake Cloudflare challenge: 503 unless the request carries
    /// `cf_clearance=ok` and the WebView UA.
    fn serve_challenge() -> String {
        use std::io::{Read, Write};
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let Ok(mut stream) = stream else { continue };
                let mut buf = [0u8; 8192];
                let n = stream.read(&mut buf).unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]).to_lowercase();
                let cleared =
                    req.contains("cf_clearance=ok") && req.contains("user-agent: webviewua/1");
                let resp = if cleared {
                    "HTTP/1.1 200 OK\r\nContent-Length: 8\r\nConnection: close\r\n\r\nk1|Hello"
                        .to_string()
                } else {
                    let body = "<html><title>Just a moment...</title><script src=\"/cdn-cgi/challenge-platform/x\"></script></html>";
                    format!("HTTP/1.1 503 Service Unavailable\r\nServer: cloudflare\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len())
                };
                let _ = stream.write_all(resp.as_bytes());
            }
        });
        format!("http://{addr}")
    }

    #[test]
    fn web_session_clears_challenge() {
        use std::io::Write;
        let base = serve_challenge();
        let mut pkg = std::io::Cursor::new(Vec::new());
        {
            let mut w = zip::ZipWriter::new(&mut pkg);
            let o = zip::write::SimpleFileOptions::default();
            w.start_file("Payload/source.json", o).unwrap();
            w.write_all(
                br#"{"info":{"id":"en.nettest","name":"Net Test","version":1,"languages":["en"]}}"#,
            )
            .unwrap();
            w.start_file("Payload/settings.json", o).unwrap();
            w.write_all(
                format!(r#"[{{"type":"text","key":"base","default":"{base}"}}]"#).as_bytes(),
            )
            .unwrap();
            w.start_file("Payload/main.wasm", o).unwrap();
            w.write_all(NET_TEST_WASM).unwrap();
            w.finish().unwrap();
        }
        let dir = tempfile::tempdir().unwrap();
        let cfg = CoreConfig {
            data_dir: dir.path().to_string_lossy().into(),
            demo_sources: false,
        };
        let core = Core::new(cfg.clone()).unwrap();
        core.install_source_package(pkg.into_inner()).unwrap();
        let id = "en.nettest".to_string();
        let browse = |core: &Core| core.browse(id.clone(), None, None, vec![], 1);

        let url = format!("{base}/list");
        match browse(&core) {
            Err(CoreError::Challenge(u)) => assert_eq!(u, url),
            other => panic!("expected a challenge, got {other:?}"),
        }
        // A plain 403 from a non-Cloudflare server is not a challenge; covered in http tests.

        core.set_web_session(
            url.clone(),
            vec!["cf_clearance=ok; Path=/".into()],
            Some("WebViewUA/1".into()),
        )
        .unwrap();
        let page = browse(&core).unwrap();
        assert_eq!(page.items[0].title, "Hello");
        let img = core
            .image_request(id.clone(), format!("{base}/cover.jpg"))
            .unwrap();
        assert_eq!(
            img.headers.get("User-Agent").map(String::as_str),
            Some("WebViewUA/1")
        );
        assert!(img
            .headers
            .get("Cookie")
            .is_some_and(|c| c.contains("cf_clearance=ok")));
        let sessions = core.web_sessions().unwrap();
        assert_eq!(sessions.len(), 1);
        assert_eq!(sessions[0].host, "127.0.0.1");

        // Sessions persist.
        drop(core);
        let core = Core::new(cfg).unwrap();
        assert_eq!(core.web_sessions().unwrap().len(), 1);
        assert_eq!(browse(&core).unwrap().items.len(), 1);

        core.clear_web_sessions(None).unwrap();
        assert!(core.web_sessions().unwrap().is_empty());
        assert!(matches!(browse(&core), Err(CoreError::Challenge(_))));
    }

    #[test]
    fn upscale_settings_title_choice_and_cache() {
        let core = demo();
        let id = demo::MAIN_ID.to_string();
        let key = "demo-4".to_string();
        core.manga_details(id.clone(), key.clone()).unwrap();

        // Off by default; a title follows the settings until it has its own choice.
        let s = core.upscale_settings().unwrap();
        assert!(!s.while_reading);
        assert_eq!(
            (s.model, s.scale, s.pages_ahead),
            (UpscaleModel::AnimeVideoV3, 2, 3)
        );
        assert!(!core.title_upscale(id.clone(), key.clone()).unwrap().on);
        core.set_title_upscale(
            id.clone(),
            key.clone(),
            TitleUpscale {
                on: true,
                model: UpscaleModel::Anime4K,
                scale: 9,
            },
        )
        .unwrap();
        let t = core.title_upscale(id.clone(), key.clone()).unwrap();
        assert_eq!((t.on, t.model, t.scale), (true, UpscaleModel::Anime4K, 4));
        assert!(core
            .set_title_upscale(id.clone(), "nope".into(), t)
            .is_err());

        // Cache: stored pages come back; the limit drops the least recently used.
        let mut s = core.upscale_settings().unwrap();
        s.cache_limit_mb = 50;
        core.set_upscale_settings(s).unwrap();
        let k = |page| UpscaleKey {
            source_id: id.clone(),
            manga_key: key.clone(),
            chapter_key: "c/1?".into(),
            page,
            model: UpscaleModel::AnimeVideoV3,
            scale: 2,
            cropped: false,
        };
        let p0 = core.upscale_store(k(0), vec![1; 30 << 20]).unwrap();
        assert_eq!(
            core.upscale_cached(k(0)).unwrap().as_deref(),
            Some(p0.as_str())
        );
        assert!(core.upscale_cached(k(1)).unwrap().is_none());
        core.upscale_store(k(1), vec![2; 30 << 20]).unwrap();
        assert!(core.upscale_cached(k(0)).unwrap().is_none());
        assert!(core.upscale_cached(k(1)).unwrap().is_some());
        assert_eq!(core.upscale_cache_size().unwrap(), 30 << 20);

        // A page written to a file is moved in, over an older one with the same key.
        let file = std::env::temp_dir().join(format!("comicly-store-{}.png", std::process::id()));
        std::fs::write(&file, [7; 100]).unwrap();
        let moved = core
            .upscale_store_file(k(1), file.to_string_lossy().to_string())
            .unwrap();
        assert!(!file.exists());
        assert_eq!(std::fs::read(&moved).unwrap(), vec![7; 100]);
        assert_eq!(core.upscale_cached(k(1)).unwrap(), Some(moved));
        assert_eq!(core.upscale_cache_size().unwrap(), 100);
        assert!(core.upscale_store_file(k(2), "missing.png".into()).is_err());
        assert!(core.upscale_cached(k(2)).unwrap().is_none());

        core.clear_upscale_cache().unwrap();
        assert_eq!(core.upscale_cache_size().unwrap(), 0);
        assert_eq!(core.upscale_order(1, 3, 3, true), vec![1, 2]);
    }

    #[test]
    fn library_refresh_finds_new_chapters() {
        let core = demo();
        let id = demo::MAIN_ID.to_string();
        let key = "demo-4".to_string(); // ongoing
        let t = core
            .add_to_library(id.clone(), key.clone(), vec![])
            .unwrap();
        core.add_to_library(id.clone(), "demo-3".into(), vec![])
            .unwrap(); // completed

        // The first fetch stores the list without calling it new; the completed title is skipped.
        let r = core.refresh_library().unwrap();
        assert_eq!(
            (r.checked, r.skipped, r.failed, r.new_chapters),
            (1, 1, 0, 0)
        );
        assert!(core.chapter_updates(50, 0).unwrap().is_empty());

        // The two newest chapters weren't there at the last refresh.
        let all = core.stored_chapters(id.clone(), key.clone()).unwrap();
        {
            let db = core.db.lock().unwrap();
            for c in &all[..2] {
                db.conn
                    .execute(
                        "DELETE FROM chapter WHERE title_id = ?1 AND key = ?2",
                        rusqlite::params![t, c.key],
                    )
                    .unwrap();
            }
        }
        let r = core.refresh_library().unwrap();
        assert_eq!(r.new_chapters, 2);
        assert_eq!(r.updated_titles.len(), 1);
        let u = core.chapter_updates(50, 0).unwrap();
        assert_eq!(u.len(), 2);
        assert_eq!(u[0].chapter.key, all[0].key);
        assert_eq!(
            (u[0].title_id, u[0].read, u[0].downloaded),
            (t, false, false)
        );
        core.mark_read(id.clone(), key.clone(), vec![all[0].key.clone()], true)
            .unwrap();
        assert!(core.chapter_updates(50, 0).unwrap()[0].read);
        // Nothing new the second time.
        assert_eq!(core.refresh_library().unwrap().new_chapters, 0);

        // "Skip titles not started" leaves out titles with nothing read.
        let mut s = core.settings().unwrap();
        s.refresh_skip_unstarted = true;
        s.refresh_ongoing_only = false;
        core.set_settings(s).unwrap();
        let r = core.refresh_library().unwrap();
        assert_eq!((r.checked, r.skipped), (1, 1));

        // A title removed from the library drops out of Updates.
        core.remove_from_library(t).unwrap();
        assert!(core.chapter_updates(50, 0).unwrap().is_empty());
    }

    #[test]
    fn reader_progress_unread_resume_modes() {
        let core = demo();
        let id = demo::MAIN_ID.to_string();
        let key = "demo-4".to_string(); // 33 chapters, webtoon viewer
        let t = core
            .add_to_library(id.clone(), key.clone(), vec![])
            .unwrap();
        assert_eq!(core.library(None).unwrap()[0].unread_count, 0);
        let all = core.manga_with_chapters(id.clone(), key.clone()).unwrap();
        let n = all.chapters.len() as u32;
        assert_eq!(n, 33);
        assert_eq!(core.library(None).unwrap()[0].unread_count, n);
        assert_eq!(
            core.stored_chapters(id.clone(), key.clone()).unwrap(),
            all.chapters
        );

        // Start → first chapter (oldest), not started.
        let r = core.resume_point(id.clone(), key.clone()).unwrap().unwrap();
        assert_eq!(r.chapter.number, Some(1.0));
        assert!(!r.started);

        let ch1 = all.chapters.last().unwrap().clone();
        core.record_progress(id.clone(), key.clone(), ch1.clone(), 3, 10)
            .unwrap();
        let r = core.resume_point(id.clone(), key.clone()).unwrap().unwrap();
        assert_eq!(
            (r.chapter.key.clone(), r.page, r.started),
            (ch1.key.clone(), 3, true)
        );
        assert_eq!(core.library(None).unwrap()[0].unread_count, n);
        let h = core.history(1, 0).unwrap();
        assert_eq!(h[0].chapter_label.as_deref(), Some("Vol. 1 Ch. 1"));
        assert_eq!(h[0].chapter_key.as_deref(), Some(ch1.key.as_str()));

        core.record_progress(id.clone(), key.clone(), ch1.clone(), 9, 10)
            .unwrap();
        assert_eq!(core.library(None).unwrap()[0].unread_count, n - 1);
        let r = core.resume_point(id.clone(), key.clone()).unwrap().unwrap();
        assert_eq!(r.chapter.number, Some(2.0));
        // Going back a page keeps it read.
        core.record_progress(id.clone(), key.clone(), ch1.clone(), 2, 10)
            .unwrap();
        let p = core.chapter_progress(id.clone(), key.clone()).unwrap();
        assert!(p[0].read);
        assert_eq!(p[0].page, 2);

        let keys: Vec<String> = all.chapters.iter().map(|c| c.key.clone()).collect();
        core.mark_read(id.clone(), key.clone(), keys.clone(), true)
            .unwrap();
        assert_eq!(core.library(None).unwrap()[0].unread_count, 0);
        core.mark_read(id.clone(), key.clone(), keys[..5].to_vec(), false)
            .unwrap();
        assert_eq!(core.library(None).unwrap()[0].unread_count, 5);
        assert_eq!(core.library(None).unwrap()[0].title_id, t);

        let adj = adjacent_chapters(all.chapters.clone(), ch1.key.clone());
        assert!(adj.previous.is_none());
        assert_eq!(adj.next.unwrap().number, Some(2.0));

        // Reading mode: source suggestion (webtoon), then the user's override.
        assert_eq!(
            core.effective_reading_mode(id.clone(), key.clone())
                .unwrap(),
            ReadingMode::Webtoon
        );
        assert_eq!(
            core.title_reading_mode(id.clone(), key.clone()).unwrap(),
            TitleReadingMode::Default
        );
        core.set_title_reading_mode(id.clone(), key.clone(), TitleReadingMode::LeftToRight)
            .unwrap();
        assert_eq!(
            core.effective_reading_mode(id.clone(), key.clone())
                .unwrap(),
            ReadingMode::LeftToRight
        );
        assert_eq!(
            core.title_reading_mode(id.clone(), key.clone()).unwrap(),
            TitleReadingMode::LeftToRight
        );

        // A webtoon is only cropped when it isn't read as one.
        assert!(core.crop_fits(id.clone(), key.clone()).unwrap());
        core.set_title_reading_mode(id.clone(), key.clone(), TitleReadingMode::Webtoon)
            .unwrap();
        assert!(!core.crop_fits(id.clone(), key.clone()).unwrap());
        // No hint what it is, as for a manga: its pages are pages, also in a strip.
        core.set_settings(AppSettings {
            reader_default_mode: Some(ReadingMode::Webtoon),
            ..core.settings().unwrap()
        })
        .unwrap();
        assert!(core.crop_fits(id.clone(), "unknown".into()).unwrap());

        // Default follows Settings › Reader; Automatic ignores it and uses what the title is.
        core.set_settings(AppSettings {
            reader_default_mode: Some(ReadingMode::Vertical),
            ..core.settings().unwrap()
        })
        .unwrap();
        core.set_title_reading_mode(id.clone(), key.clone(), TitleReadingMode::Default)
            .unwrap();
        assert_eq!(
            core.effective_reading_mode(id.clone(), key.clone())
                .unwrap(),
            ReadingMode::Vertical
        );
        core.set_title_reading_mode(id.clone(), key.clone(), TitleReadingMode::Automatic)
            .unwrap();
        assert_eq!(
            core.title_reading_mode(id.clone(), key.clone()).unwrap(),
            TitleReadingMode::Automatic
        );
        assert_eq!(
            core.effective_reading_mode(id.clone(), key.clone())
                .unwrap(),
            ReadingMode::Webtoon
        );
        core.set_settings(AppSettings {
            reader_default_mode: None,
            ..core.settings().unwrap()
        })
        .unwrap();
        core.set_title_reading_mode(id.clone(), key.clone(), TitleReadingMode::LeftToRight)
            .unwrap();
        assert_eq!(
            core.effective_reading_mode(id.clone(), "demo-5".into())
                .unwrap(),
            ReadingMode::RightToLeft
        );
        assert!(matches!(
            core.record_progress(id.clone(), "demo-50".into(), ch1.clone(), 0, 1),
            Err(CoreError::TitleNotFound)
        ));

        // Incognito records nothing.
        core.set_settings(AppSettings {
            incognito: true,
            ..core.settings().unwrap()
        })
        .unwrap();
        core.mark_read(id.clone(), key.clone(), keys.clone(), false)
            .unwrap();
        core.record_progress(id.clone(), key.clone(), ch1, 9, 10)
            .unwrap();
        assert!(core.chapter_progress(id, key).unwrap().is_empty());
    }

    /// A source whose pages point at a local image server. Chapter "bad" has a missing image.
    struct DlSource {
        m: source::SourceManifest,
        base: String,
    }

    impl source::Source for DlSource {
        fn manifest(&self) -> &source::SourceManifest {
            &self.m
        }
        fn listings(&self) -> Result<Vec<Listing>, CoreError> {
            Ok(vec![])
        }
        fn filters(&self) -> Result<Vec<Filter>, CoreError> {
            Ok(vec![])
        }
        fn search(
            &self,
            _: Option<&str>,
            _: u32,
            _: &[FilterValue],
        ) -> Result<MangaPage, CoreError> {
            Ok(MangaPage {
                items: vec![],
                has_next: false,
            })
        }
        fn listing(&self, _: &Listing, _: u32) -> Result<MangaPage, CoreError> {
            Ok(MangaPage {
                items: vec![],
                has_next: false,
            })
        }
        fn manga(
            &self,
            known: &MangaDetails,
            _: bool,
            chapters: bool,
        ) -> Result<(MangaDetails, Option<Vec<Chapter>>), CoreError> {
            let mut d = known.clone();
            d.title = "Downloadable".into();
            let chs = ["c2", "c1", "bad"]
                .iter()
                .map(|k| reader::ch(k, None, ""))
                .collect();
            Ok((d, chapters.then_some(chs)))
        }
        fn image_request(&self, url: &str) -> Result<ImageRequest, CoreError> {
            Ok(ImageRequest {
                url: url.into(),
                headers: HashMap::new(),
            })
        }
        fn pages(&self, _: &MangaDetails, chapter: &Chapter) -> Result<Vec<Page>, CoreError> {
            let mut pages: Vec<Page> = (0..4)
                .map(|i| Page {
                    index: i,
                    url: Some(if chapter.key == "bad" && i == 2 {
                        format!("{}/img/missing.png", self.base)
                    } else {
                        format!("{}/img/{}-{i}.png", self.base, chapter.key)
                    }),
                    text: None,
                    headers: HashMap::from([("Referer".into(), "x".into())]),
                    thumbnail: None,
                    description: None,
                })
                .collect();
            pages.push(Page {
                index: 4,
                url: None,
                text: Some("the end".into()),
                headers: HashMap::new(),
                thumbnail: None,
                description: Some("note".into()),
            });
            Ok(pages)
        }
    }

    fn serve_images() -> String {
        use std::io::{Read, Write};
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let Ok(mut stream) = stream else { continue };
                std::thread::spawn(move || {
                    let mut buf = [0u8; 4096];
                    let n = stream.read(&mut buf).unwrap_or(0);
                    let req = String::from_utf8_lossy(&buf[..n]).to_string();
                    let path = req.split_whitespace().nth(1).unwrap_or("/").to_string();
                    std::thread::sleep(std::time::Duration::from_millis(30));
                    let resp: Vec<u8> = if path.contains("missing") {
                        b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            .to_vec()
                    } else {
                        let body = format!("PNG:{path}");
                        let mut r = format!("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len()).into_bytes();
                        r.extend(body.as_bytes());
                        r
                    };
                    let _ = stream.write_all(&resp);
                });
            }
        });
        format!("http://{addr}")
    }

    fn wait_for(what: &str, mut f: impl FnMut() -> bool) {
        let start = std::time::Instant::now();
        while !f() {
            assert!(
                start.elapsed().as_secs() < 30,
                "timed out waiting for {what}"
            );
            std::thread::sleep(std::time::Duration::from_millis(50));
        }
    }

    struct DlEvents(Mutex<Vec<CoreEvent>>);
    impl EventListener for DlEvents {
        fn on_event(&self, e: CoreEvent) {
            self.0.lock().unwrap().push(e);
        }
    }

    #[test]
    fn downloads_queue_offline_pages() {
        let base = serve_images();
        let dir = tempfile::tempdir().unwrap();
        let core = Core::new(CoreConfig {
            data_dir: dir.path().to_string_lossy().into(),
            demo_sources: false,
        })
        .unwrap();
        let sid = "test.dl".to_string();
        core.loaded.lock().unwrap().insert(
            sid.clone(),
            Arc::new(DlSource {
                m: source::SourceManifest {
                    id: sid.clone(),
                    name: "DL".into(),
                    version: 1,
                    languages: vec!["en".into()],
                    content_rating: SourceContentRating::Safe,
                    base_url: None,
                },
                base,
            }),
        );
        let events = Arc::new(DlEvents(Mutex::new(Vec::new())));
        core.subscribe(events.clone());
        let key = "m1".to_string();
        let full = core.manga_with_chapters(sid.clone(), key.clone()).unwrap();
        core.add_to_library(sid.clone(), key.clone(), vec![])
            .unwrap();
        assert_eq!(
            core.download_dir().unwrap(),
            dir.path().join("downloads").to_string_lossy()
        );
        let dl_dir = dir.path().join("elsewhere");
        core.set_download_dir(dl_dir.to_string_lossy().into())
            .unwrap();
        assert!(core.set_download_dir("relative/path".into()).is_err());

        let (c2, c1, bad) = (
            full.chapters[0].clone(),
            full.chapters[1].clone(),
            full.chapters[2].clone(),
        );
        core.enqueue_downloads(sid.clone(), key.clone(), vec![c1.clone(), c2.clone()])
            .unwrap();
        wait_for("two chapters", || {
            core.downloaded_chapters(sid.clone(), key.clone())
                .unwrap()
                .len()
                == 2
        });
        assert!(core.downloads().unwrap().is_empty());
        assert_eq!(core.library(None).unwrap()[0].downloaded_count, 2);
        let ev = events.0.lock().unwrap().clone();
        assert!(ev.iter().any(
            |e| matches!(e, CoreEvent::ChapterDownloaded { chapter_key, .. } if chapter_key == "c1")
        ));
        assert!(ev.iter().any(|e| matches!(
            e,
            CoreEvent::DownloadProgress {
                pages_done: 5,
                page_count: 5,
                ..
            }
        )));

        // Offline pages come from disk.
        let pages = core.pages(sid.clone(), key.clone(), c1.clone()).unwrap();
        assert_eq!(pages.len(), 5);
        let u = url::Url::parse(pages[0].url.as_deref().unwrap()).unwrap();
        assert_eq!(u.scheme(), "file");
        let path = u.to_file_path().unwrap();
        assert!(path.starts_with(&dl_dir));
        assert_eq!(std::fs::read(&path).unwrap(), b"PNG:/img/c1-0.png");
        assert!(path.to_string_lossy().ends_with("0001.png"));
        assert!(pages[0].headers.is_empty());
        assert_eq!(pages[4].text.as_deref(), Some("the end"));
        assert_eq!(pages[4].description.as_deref(), Some("note"));
        assert!(core.download_size(None, None).unwrap() > 0);
        assert_eq!(
            core.download_size(Some(sid.clone()), Some("other".into()))
                .unwrap(),
            0
        );

        // Already downloaded chapters are skipped.
        core.enqueue_downloads(sid.clone(), key.clone(), vec![c1.clone()])
            .unwrap();
        assert!(core.downloads().unwrap().is_empty());

        core.delete_downloads(sid.clone(), key.clone(), vec![c1.key.clone()])
            .unwrap();
        assert!(!path.exists());
        assert_eq!(
            core.downloaded_chapters(sid.clone(), key.clone()).unwrap(),
            std::slice::from_ref(&c2.key)
        );

        // Pause, enqueue, see it paused, resume.
        core.pause_downloads().unwrap();
        core.enqueue_downloads(sid.clone(), key.clone(), vec![c1.clone()])
            .unwrap();
        std::thread::sleep(std::time::Duration::from_millis(300));
        let q = core.downloads().unwrap();
        assert_eq!(q.len(), 1);
        assert_eq!(q[0].state, DownloadState::Paused);
        assert_eq!(q[0].title, "Downloadable");
        core.resume_downloads().unwrap();
        wait_for("c1 again", || {
            core.downloaded_chapters(sid.clone(), key.clone())
                .unwrap()
                .len()
                == 2
        });

        // A failing chapter ends up Failed with the error; retry and cancel.
        core.enqueue_downloads(sid.clone(), key.clone(), vec![bad.clone()])
            .unwrap();
        wait_for("bad to fail", || {
            core.downloads()
                .unwrap()
                .first()
                .is_some_and(|d| d.state == DownloadState::Failed)
        });
        let d = core.downloads().unwrap()[0].clone();
        assert!(
            d.error.as_deref().unwrap().contains("HTTP 404"),
            "{:?}",
            d.error
        );
        core.retry_download(d.id).unwrap();
        core.cancel_download(d.id).unwrap();
        assert!(core.downloads().unwrap().is_empty());
        assert!(!core
            .downloaded_chapters(sid, key)
            .unwrap()
            .contains(&bad.key));
        // The worker may have started on the retry: it drops what it has a moment after the cancel.
        fn partial(p: &std::path::Path) -> bool {
            std::fs::read_dir(p).is_ok_and(|d| {
                d.flatten().any(|e| {
                    e.path().is_dir()
                        && (e.path().extension().is_some_and(|x| x == "tmp") || partial(&e.path()))
                })
            })
        }
        wait_for("the cancelled chapter's files to go", || {
            core.downloads_ctl.state.lock().unwrap().current.is_none() && !partial(&dl_dir)
        });

        // Uninstalling: every chapter goes, also from a folder picked earlier; the reader's own files stay.
        core.set_download_dir(dir.path().join("another").to_string_lossy().into())
            .unwrap();
        let data = dir.path().to_string_lossy().into_owned();
        drop(core);
        std::fs::write(dl_dir.join("mine.txt"), "x").unwrap();
        let folders = |p: &std::path::Path| {
            std::fs::read_dir(p)
                .unwrap()
                .filter(|e| e.as_ref().unwrap().path().is_dir())
                .count()
        };
        assert_eq!(folders(&dl_dir), 1);
        remove_all_downloads(data.clone()).unwrap();
        assert_eq!(folders(&dl_dir), 0);
        assert!(dl_dir.join("mine.txt").exists());
        remove_all_downloads(data).unwrap();
        let empty = dir.path().join("none").to_string_lossy().into_owned();
        remove_all_downloads(empty.clone()).unwrap();
        assert!(!std::path::Path::new(&empty).exists());
    }

    struct FakeUpscaler(bool);
    impl PageUpscaler for FakeUpscaler {
        fn upscale(
            &self,
            image: Vec<u8>,
            _model: UpscaleModel,
            scale: u32,
            _skip: u32,
        ) -> BakeOutcome {
            if !self.0 {
                return BakeOutcome::Failed {
                    reason: "test".into(),
                };
            }
            if image.ends_with(b"-1.png") {
                return BakeOutcome::Skipped;
            }
            let mut png = Vec::new();
            {
                let mut e = png::Encoder::new(&mut png, 4 * scale, 4 * scale);
                e.set_color(png::ColorType::Rgb);
                let mut w = e.write_header().unwrap();
                w.write_image_data(&vec![200u8; (4 * scale * 4 * scale * 3) as usize])
                    .unwrap();
            }
            BakeOutcome::Done { png }
        }
    }

    /// iOS gives the app's folder a new path with every update: downloads must come along.
    #[test]
    fn downloads_and_upscaled_pages_survive_a_moved_data_folder() {
        let base = serve_images();
        let root = tempfile::tempdir().unwrap();
        let (old, new) = (root.path().join("old"), root.path().join("new"));
        std::fs::create_dir_all(&old).unwrap();
        let sid = "test.dl".to_string();
        let key = "m1".to_string();
        let upscaled = UpscaleKey {
            source_id: sid.clone(),
            manga_key: key.clone(),
            chapter_key: "c".into(),
            page: 0,
            model: UpscaleModel::AnimeVideoV3,
            scale: 2,
            cropped: false,
        };
        let c1 = {
            let core = Core::new(CoreConfig {
                data_dir: old.to_string_lossy().into(),
                demo_sources: false,
            })
            .unwrap();
            core.loaded.lock().unwrap().insert(
                sid.clone(),
                Arc::new(DlSource {
                    m: source::SourceManifest {
                        id: sid.clone(),
                        name: "DL".into(),
                        version: 1,
                        languages: vec!["en".into()],
                        content_rating: SourceContentRating::Safe,
                        base_url: None,
                    },
                    base,
                }),
            );
            let full = core.manga_with_chapters(sid.clone(), key.clone()).unwrap();
            let c1 = full.chapters[1].clone();
            core.enqueue_downloads(sid.clone(), key.clone(), vec![c1.clone()])
                .unwrap();
            wait_for("c1 downloaded", || {
                !core
                    .downloaded_chapters(sid.clone(), key.clone())
                    .unwrap()
                    .is_empty()
            });
            core.upscale_store(upscaled.clone(), vec![1, 2, 3]).unwrap();
            c1
        };
        std::fs::rename(&old, &new).unwrap();

        let core = Core::new(CoreConfig {
            data_dir: new.to_string_lossy().into(),
            demo_sources: false,
        })
        .unwrap();
        // The source isn't loaded here, so pages can only come from the disk.
        let pages = core.pages(sid.clone(), key.clone(), c1).unwrap();
        assert!(!pages.is_empty());
        for p in &pages {
            let Some(u) = &p.url else { continue };
            let file = url::Url::parse(u).unwrap().to_file_path().unwrap();
            assert!(file.starts_with(&new), "{u}");
            assert!(file.exists(), "{u}");
        }
        assert!(core.download_size(None, None).unwrap() > 0);
        let cached = core.upscale_cached(upscaled).unwrap().unwrap();
        assert!(cached.starts_with(&*new.to_string_lossy()), "{cached}");
    }

    #[test]
    fn download_upscaled_bakes_after_download() {
        let base = serve_images();
        let dir = tempfile::tempdir().unwrap();
        let core = Core::new(CoreConfig {
            data_dir: dir.path().to_string_lossy().into(),
            demo_sources: false,
        })
        .unwrap();
        let sid = "test.dl".to_string();
        core.loaded.lock().unwrap().insert(
            sid.clone(),
            Arc::new(DlSource {
                m: source::SourceManifest {
                    id: sid.clone(),
                    name: "DL".into(),
                    version: 1,
                    languages: vec!["en".into()],
                    content_rating: SourceContentRating::Safe,
                    base_url: None,
                },
                base,
            }),
        );
        let key = "m1".to_string();
        let full = core.manga_with_chapters(sid.clone(), key.clone()).unwrap();
        core.add_to_library(sid.clone(), key.clone(), vec![])
            .unwrap();
        let (c2, c1) = (full.chapters[0].clone(), full.chapters[1].clone());
        let defaults = core.upscale_settings().unwrap();
        assert_eq!(defaults.bake_format, BakeFormat::WebpLossless);
        assert!(defaults.pause_in_battery_saver);

        // No upscaler yet: the chapter downloads and waits, readable offline.
        core.enqueue_upscaled_downloads(sid.clone(), key.clone(), vec![c1.clone()])
            .unwrap();
        wait_for("c1 downloaded", || {
            !core
                .downloaded_chapters(sid.clone(), key.clone())
                .unwrap()
                .is_empty()
        });
        wait_for("waiting to upscale", || {
            core.downloads()
                .unwrap()
                .first()
                .is_some_and(|d| d.state == DownloadState::WaitingToUpscale && d.upscale == 2)
        });

        // Only while charging, on battery: still waiting.
        core.set_upscale_settings(UpscaleSettings {
            only_while_charging: true,
            ..defaults.clone()
        })
        .unwrap();
        core.set_power_state(true, false);
        core.set_page_upscaler(Arc::new(FakeUpscaler(true)));
        std::thread::sleep(std::time::Duration::from_millis(400));
        assert_eq!(
            core.downloads().unwrap()[0].state,
            DownloadState::WaitingToUpscale
        );
        core.set_power_state(false, false);
        wait_for("c1 baked", || core.downloads().unwrap().is_empty());
        assert_eq!(
            core.upscaled_chapters(sid.clone(), key.clone()).unwrap(),
            vec![ChapterUpscaled {
                chapter_key: c1.key.clone(),
                scale: 2
            }]
        );
        let pages = core.pages(sid.clone(), key.clone(), c1.clone()).unwrap();
        assert_eq!(pages.len(), 5);
        let p0 = url::Url::parse(pages[0].url.as_deref().unwrap())
            .unwrap()
            .to_file_path()
            .unwrap();
        assert!(p0.to_string_lossy().ends_with("0001.x2.webp"));
        assert_eq!(&std::fs::read(&p0).unwrap()[..4], b"RIFF");
        assert!(!p0.with_file_name("0001.png").exists());
        // The skipped page keeps its original.
        assert!(pages[1].url.as_deref().unwrap().ends_with("0002.png"));
        assert_eq!(pages[4].text.as_deref(), Some("the end"));

        // Already saved upscaled: nothing to do.
        core.enqueue_upscaled_downloads(sid.clone(), key.clone(), vec![c1.clone()])
            .unwrap();
        assert!(core.downloads().unwrap().is_empty());

        // A plain download upscaled later only bakes; a failure can be retried.
        core.enqueue_downloads(sid.clone(), key.clone(), vec![c2.clone()])
            .unwrap();
        wait_for("c2 downloaded", || {
            core.downloaded_chapters(sid.clone(), key.clone())
                .unwrap()
                .len()
                == 2
                && core.downloads().unwrap().is_empty()
        });
        core.set_page_upscaler(Arc::new(FakeUpscaler(false)));
        core.enqueue_upscaled_downloads(sid.clone(), key.clone(), vec![c2.clone()])
            .unwrap();
        wait_for("bake failed", || {
            core.downloads().unwrap().first().is_some_and(|d| {
                d.state == DownloadState::Failed
                    && d.error.as_deref() == Some("Couldn't upscale page 1")
            })
        });
        core.set_page_upscaler(Arc::new(FakeUpscaler(true)));
        let id = core.downloads().unwrap()[0].id;
        core.retry_download(id).unwrap();
        wait_for("c2 baked", || {
            core.upscaled_chapters(sid.clone(), key.clone())
                .unwrap()
                .len()
                == 2
        });
        assert!(core.downloads().unwrap().is_empty());

        // Battery saver pauses; deleting a waiting chapter takes it off the queue.
        core.delete_downloads(sid.clone(), key.clone(), vec![c2.key.clone()])
            .unwrap();
        core.set_power_state(false, true);
        core.enqueue_upscaled_downloads(sid.clone(), key.clone(), vec![c2.clone()])
            .unwrap();
        wait_for("c2 downloaded again", || {
            core.downloads()
                .unwrap()
                .first()
                .is_some_and(|d| d.state == DownloadState::WaitingToUpscale)
        });
        std::thread::sleep(std::time::Duration::from_millis(300));
        assert_eq!(
            core.downloads().unwrap()[0].state,
            DownloadState::WaitingToUpscale
        );
        core.delete_downloads(sid.clone(), key.clone(), vec![c2.key.clone()])
            .unwrap();
        assert!(core.downloads().unwrap().is_empty());
    }

    #[test]
    fn webp_lossless_from_png() {
        let mut png = Vec::new();
        {
            let mut e = png::Encoder::new(&mut png, 3, 2);
            e.set_color(png::ColorType::Grayscale);
            let mut w = e.write_header().unwrap();
            w.write_image_data(&[0, 128, 255, 10, 20, 30]).unwrap();
        }
        let webp = bake::webp_lossless(&png).unwrap();
        assert_eq!(&webp[..4], b"RIFF");
        assert_eq!(&webp[8..12], b"WEBP");
        assert!(bake::webp_lossless(b"nope").is_err());
    }

    struct Stop(u32);
    impl ExportProgress for Stop {
        fn progress(&self, done: u32, _total: u32) -> bool {
            done < self.0
        }
    }

    #[test]
    fn export_cbz_one_and_many() {
        use std::io::Read;
        let base = serve_images();
        let dir = tempfile::tempdir().unwrap();
        let core = Core::new(CoreConfig {
            data_dir: dir.path().to_string_lossy().into(),
            demo_sources: false,
        })
        .unwrap();
        let sid = "test.dl".to_string();
        core.loaded.lock().unwrap().insert(
            sid.clone(),
            Arc::new(DlSource {
                m: source::SourceManifest {
                    id: sid.clone(),
                    name: "DL".into(),
                    version: 1,
                    languages: vec!["en".into()],
                    content_rating: SourceContentRating::Safe,
                    base_url: None,
                },
                base,
            }),
        );
        let key = "m1".to_string();
        let full = core.manga_with_chapters(sid.clone(), key.clone()).unwrap();
        let (c2, c1) = (full.chapters[0].clone(), full.chapters[1].clone());
        let all = Arc::new(Stop(u32::MAX));

        // One chapter, not downloaded: a CBZ of its 4 images (the text page has none) + ComicInfo.
        assert_eq!(
            core.export_file_name(sid.clone(), key.clone(), vec![c1.key.clone()])
                .unwrap(),
            "Downloadable - Chapter.cbz"
        );
        let one = dir.path().join("one.cbz");
        assert!(core
            .export_cbz(
                sid.clone(),
                key.clone(),
                vec![c1.key.clone()],
                one.to_string_lossy().into(),
                all.clone()
            )
            .unwrap());
        let mut z = zip::ZipArchive::new(std::fs::File::open(&one).unwrap()).unwrap();
        let names: Vec<String> = z.file_names().map(String::from).collect();
        assert_eq!(
            names,
            ["001.png", "002.png", "003.png", "004.png", "ComicInfo.xml"]
        );
        let mut info = String::new();
        z.by_name("ComicInfo.xml")
            .unwrap()
            .read_to_string(&mut info)
            .unwrap();
        assert!(
            info.contains("<Series>Downloadable</Series>")
                && info.contains("<PageCount>4</PageCount>")
        );

        // Two chapters, one downloaded: a ZIP with a CBZ each, in reading order.
        core.add_to_library(sid.clone(), key.clone(), vec![])
            .unwrap();
        core.enqueue_downloads(sid.clone(), key.clone(), vec![c1.clone()])
            .unwrap();
        wait_for("c1 downloaded", || {
            !core
                .downloaded_chapters(sid.clone(), key.clone())
                .unwrap()
                .is_empty()
        });
        assert_eq!(
            core.export_file_name(
                sid.clone(),
                key.clone(),
                vec![c2.key.clone(), c1.key.clone()]
            )
            .unwrap(),
            "Downloadable - 2 chapters.zip"
        );
        let many = dir.path().join("many.zip");
        assert!(core
            .export_cbz(
                sid.clone(),
                key.clone(),
                vec![c2.key.clone(), c1.key.clone()],
                many.to_string_lossy().into(),
                all
            )
            .unwrap());
        let mut z = zip::ZipArchive::new(std::fs::File::open(&many).unwrap()).unwrap();
        let names: Vec<String> = z.file_names().map(String::from).collect();
        assert_eq!(
            names,
            [
                "Downloadable - Chapter.cbz",
                "Downloadable - Chapter (2).cbz"
            ]
        );
        let mut inner = Vec::new();
        z.by_index(1).unwrap().read_to_end(&mut inner).unwrap();
        assert_eq!(
            zip::ZipArchive::new(std::io::Cursor::new(inner))
                .unwrap()
                .len(),
            5
        );

        // Stopped half way: no file, no leftovers.
        let stopped = dir.path().join("stopped.zip");
        assert!(!core
            .export_cbz(
                sid.clone(),
                key.clone(),
                vec![c2.key.clone(), c1.key.clone()],
                stopped.to_string_lossy().into(),
                Arc::new(Stop(3))
            )
            .unwrap());
        assert!(!stopped.exists() && !stopped.with_extension("part").exists());
    }

    #[test]
    fn download_queue_order() {
        let core = demo();
        let id = demo::MAIN_ID.to_string();
        let ch = core
            .manga_with_chapters(id.clone(), "demo-1".into())
            .unwrap()
            .chapters;
        // Pause first so nothing starts (demo pages point at the network).
        core.pause_downloads().unwrap();
        core.enqueue_downloads(id.clone(), "demo-1".into(), ch[..3].to_vec())
            .unwrap();
        let q = core.downloads().unwrap();
        assert_eq!(q.len(), 3);
        core.move_download(q[2].id, 0).unwrap();
        let q2 = core.downloads().unwrap();
        assert_eq!(q2[0].id, q[2].id);
        assert_eq!(q2[1].id, q[0].id);
        for d in q2 {
            core.cancel_download(d.id).unwrap();
        }
        assert!(core.downloads().unwrap().is_empty());
        assert!(matches!(
            core.enqueue_downloads(id, "unknown".into(), ch[..1].to_vec()),
            Err(CoreError::TitleNotFound)
        ));
    }

    #[test]
    fn reader_settings_round_trip_and_clamp() {
        let core = demo();
        let d = core.settings().unwrap();
        assert_eq!(d.reader_default_mode, None);
        assert_eq!(d.reader_page_layout, PageLayout::Auto);
        assert_eq!(d.reader_tap_zones, TapZones::Halves);
        assert_eq!(d.reader_preload_pages, 4);
        assert!(d.reader_keep_screen_on && d.reader_hide_bars && d.reader_crop_borders);
        let s = AppSettings {
            reader_default_mode: Some(ReadingMode::LeftToRight),
            reader_page_layout: PageLayout::Double,
            reader_background: ReaderBackground::White,
            reader_scaling: PageScaling::FitWidth,
            reader_tap_zones: TapZones::Edges,
            reader_invert_tap_zones: true,
            reader_preload_pages: 40,
            reader_strip_gaps: true,
            reader_crop_borders: false,
            accent_color: Some(0x3E8EF7),
            reader_keep_screen_on: false,
            reader_hide_bars: false,
            reader_ask_mark_completed: false,
            ..d
        };
        core.set_settings(s.clone()).unwrap();
        assert_eq!(
            core.settings().unwrap(),
            AppSettings {
                reader_preload_pages: 10,
                ..s
            }
        );
    }

    /// Comicly 2.0 stored "off" along with any other setting; only an "off" from later counts.
    #[test]
    fn crop_borders_is_on_for_libraries_from_before_too() {
        let core = demo();
        core.db
            .lock()
            .unwrap()
            .conn
            .execute(
                "INSERT INTO setting (key, value) VALUES ('reader_crop_borders', '0')",
                [],
            )
            .unwrap();
        let s = core.settings().unwrap();
        assert!(s.reader_crop_borders);
        core.set_settings(AppSettings {
            reader_crop_borders: false,
            ..s
        })
        .unwrap();
        assert!(!core.settings().unwrap().reader_crop_borders);
    }

    #[test]
    fn automatic_reads_webtoon_tags_as_long_strip() {
        use crate::db_m2::suggested_mode;
        let tags = |t: &[&str]| t.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        assert_eq!(
            suggested_mode(Viewer::Unknown, &tags(&["Action", "Manhwa"])),
            Some(ReadingMode::Webtoon)
        );
        assert_eq!(
            suggested_mode(Viewer::Unknown, &tags(&["Long Strip"])),
            Some(ReadingMode::Webtoon)
        );
        assert_eq!(suggested_mode(Viewer::Unknown, &tags(&["Action"])), None);
        // The source's own viewer wins over tags.
        assert_eq!(
            suggested_mode(Viewer::RightToLeft, &tags(&["Manhwa"])),
            Some(ReadingMode::RightToLeft)
        );
    }
}
