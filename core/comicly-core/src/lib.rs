//! Comicly shared core.
//!
//! Everything that must behave the same on every platform lives here: the database, library
//! folders, settings and (in later milestones) sync, sources, downloads and upscale scheduling.
//! Native apps talk to it only through the UniFFI interface exported from this crate.
//!
//! M0 surface: open the core, read library folders, create/rename/delete custom folders,
//! read/write app settings, list the (still empty) library and subscribe to change events.

mod db;
mod error;
mod model;

use std::sync::{Arc, Mutex};

pub use error::CoreError;
pub use model::*;

uniffi::setup_scaffolding!();

/// Version of the core library, shown in Settings › About.
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

/// Receives change notifications. Implemented in Swift, Kotlin and C#.
/// Callbacks arrive on a core thread: hop to the UI thread before touching UI state.
#[uniffi::export(with_foreign)]
pub trait EventListener: Send + Sync {
    fn on_event(&self, event: CoreEvent);
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct CoreConfig {
    /// Directory for comicly.db and other app data. Must exist and be writable.
    pub data_dir: String,
}

#[derive(uniffi::Object)]
pub struct Core {
    db: Mutex<db::Db>,
    listeners: Mutex<Vec<Arc<dyn EventListener>>>,
}

#[uniffi::export]
impl Core {
    /// Opens (or creates) the database in `config.data_dir` and runs migrations.
    #[uniffi::constructor]
    pub fn new(config: CoreConfig) -> Result<Arc<Self>, CoreError> {
        let path = std::path::Path::new(&config.data_dir).join("comicly.db");
        let db = db::Db::open(&path)?;
        Ok(Arc::new(Self {
            db: Mutex::new(db),
            listeners: Mutex::new(Vec::new()),
        }))
    }

    /// In-memory core for previews and tests.
    #[uniffi::constructor]
    pub fn in_memory() -> Result<Arc<Self>, CoreError> {
        Ok(Arc::new(Self {
            db: Mutex::new(db::Db::open_in_memory()?),
            listeners: Mutex::new(Vec::new()),
        }))
    }

    pub fn subscribe(&self, listener: Arc<dyn EventListener>) {
        self.listeners.lock().unwrap().push(listener);
    }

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

    /// Library titles, optionally limited to one folder. Empty until sources land in M1.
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
}

impl Core {
    fn emit(&self, event: CoreEvent) {
        let listeners = self.listeners.lock().unwrap().clone();
        for l in listeners {
            l.on_event(event.clone());
        }
    }
}

#[cfg(test)]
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
}
