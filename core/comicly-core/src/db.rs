//! SQLite storage. Only the core opens the database; native code never does.

use crate::{
    AppSettings, CoreError, CoverTapAction, CoverTitle, Folder, FolderKind, LibraryItem,
    PageLayout, PageScaling, ReaderBackground, ReadingMode, TapZones, Theme,
};
use rusqlite::{params, Connection, OptionalExtension};
use std::path::Path;

/// Numbered migrations. Never edit one that has shipped; append a new one.
pub(crate) const MIGRATIONS: &[&str] = &[
    // 1: folders, titles, library, settings
    r#"
    CREATE TABLE folder (
        id INTEGER PRIMARY KEY,
        name TEXT NOT NULL,
        kind TEXT NOT NULL CHECK (kind IN ('tracker_status', 'custom')),
        status_key TEXT UNIQUE,
        sort INTEGER NOT NULL
    );
    CREATE UNIQUE INDEX folder_name ON folder (name COLLATE NOCASE);
    CREATE TABLE title (
        id INTEGER PRIMARY KEY,
        source_id TEXT NOT NULL,
        source_key TEXT NOT NULL,
        name TEXT NOT NULL,
        cover_url TEXT,
        UNIQUE (source_id, source_key)
    );
    CREATE TABLE library_entry (
        title_id INTEGER PRIMARY KEY REFERENCES title (id) ON DELETE CASCADE,
        added_at INTEGER NOT NULL,
        unread_count INTEGER NOT NULL DEFAULT 0,
        downloaded_count INTEGER NOT NULL DEFAULT 0
    );
    CREATE TABLE folder_entry (
        folder_id INTEGER NOT NULL REFERENCES folder (id) ON DELETE CASCADE,
        title_id INTEGER NOT NULL REFERENCES title (id) ON DELETE CASCADE,
        PRIMARY KEY (folder_id, title_id)
    );
    CREATE TABLE setting (key TEXT PRIMARY KEY, value TEXT NOT NULL);
    INSERT INTO folder (name, kind, status_key, sort) VALUES
        ('Reading', 'tracker_status', 'reading', 0),
        ('Plan to Read', 'tracker_status', 'planning', 1),
        ('Completed', 'tracker_status', 'completed', 2),
        ('On Hold', 'tracker_status', 'on_hold', 3),
        ('Dropped', 'tracker_status', 'dropped', 4),
        ('Rereading', 'tracker_status', 'rereading', 5);
    "#,
    // 2: source lists, installed sources, title details, history, onboarding (M1)
    r#"
    ALTER TABLE title ADD COLUMN url TEXT;
    CREATE TABLE source_list (
        url TEXT PRIMARY KEY,
        name TEXT,
        sort INTEGER NOT NULL,
        official INTEGER NOT NULL DEFAULT 0,
        last_refreshed INTEGER,
        error TEXT
    );
    CREATE TABLE source_list_entry (
        list_url TEXT NOT NULL REFERENCES source_list (url) ON DELETE CASCADE,
        id TEXT NOT NULL,
        name TEXT NOT NULL,
        version INTEGER NOT NULL,
        icon_url TEXT,
        download_url TEXT NOT NULL,
        languages TEXT NOT NULL,
        content_rating INTEGER NOT NULL,
        base_url TEXT,
        PRIMARY KEY (list_url, id)
    );
    CREATE TABLE installed_source (
        id TEXT PRIMARY KEY,
        name TEXT NOT NULL,
        version INTEGER NOT NULL,
        languages TEXT NOT NULL,
        content_rating INTEGER NOT NULL,
        icon_url TEXT,
        base_url TEXT,
        list_url TEXT,
        sort INTEGER NOT NULL,
        preferred INTEGER NOT NULL DEFAULT 0,
        installed_at INTEGER NOT NULL,
        package BLOB
    );
    CREATE TABLE source_default (
        source_id TEXT NOT NULL,
        key TEXT NOT NULL,
        value TEXT NOT NULL,
        PRIMARY KEY (source_id, key)
    );
    CREATE TABLE history (
        id INTEGER PRIMARY KEY,
        title_id INTEGER NOT NULL UNIQUE REFERENCES title (id) ON DELETE CASCADE,
        chapter_key TEXT,
        chapter_label TEXT,
        read_at INTEGER NOT NULL
    );
    "#,
    // 3: no pre-added source list (owner decision 21). Migration 2 used to seed one, marked
    // official = 1; drop it unless a source was installed from it, then keep it as a user list.
    r#"
    DELETE FROM source_list WHERE official = 1
        AND NOT EXISTS (SELECT 1 FROM installed_source s WHERE s.list_url = source_list.url);
    UPDATE source_list SET official = 0;
    "#,
    // 4: web sessions from the in-app browser (B6): cookies and UA per host
    r#"
    CREATE TABLE web_session (
        host TEXT PRIMARY KEY,
        cookies TEXT NOT NULL,
        user_agent TEXT,
        updated_at INTEGER NOT NULL
    );
    "#,
    // 5: M2 reader: stored chapters, progress, reading mode per title
    r#"
    ALTER TABLE title ADD COLUMN viewer INTEGER;
    ALTER TABLE title ADD COLUMN reading_mode INTEGER;
    CREATE TABLE chapter (
        title_id INTEGER NOT NULL REFERENCES title (id) ON DELETE CASCADE,
        key TEXT NOT NULL,
        sort INTEGER NOT NULL,
        name TEXT,
        number REAL,
        volume REAL,
        date_uploaded INTEGER,
        scanlators TEXT NOT NULL DEFAULT '',
        lang TEXT,
        url TEXT,
        thumbnail TEXT,
        locked INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY (title_id, key)
    );
    CREATE TABLE chapter_progress (
        title_id INTEGER NOT NULL REFERENCES title (id) ON DELETE CASCADE,
        chapter_key TEXT NOT NULL,
        read INTEGER NOT NULL DEFAULT 0,
        page INTEGER NOT NULL DEFAULT 0,
        page_count INTEGER,
        updated_at INTEGER NOT NULL,
        PRIMARY KEY (title_id, chapter_key)
    );
    "#,
    // 6: M2 downloads: queue and finished chapters
    r#"
    CREATE TABLE download (
        id INTEGER PRIMARY KEY,
        title_id INTEGER NOT NULL REFERENCES title (id) ON DELETE CASCADE,
        chapter_key TEXT NOT NULL,
        state TEXT NOT NULL CHECK (state IN ('queued', 'failed')),
        sort INTEGER NOT NULL,
        page_count INTEGER,
        error TEXT,
        added_at INTEGER NOT NULL,
        UNIQUE (title_id, chapter_key)
    );
    CREATE TABLE downloaded (
        title_id INTEGER NOT NULL REFERENCES title (id) ON DELETE CASCADE,
        chapter_key TEXT NOT NULL,
        path TEXT NOT NULL,
        page_count INTEGER NOT NULL,
        bytes INTEGER NOT NULL,
        downloaded_at INTEGER NOT NULL,
        PRIMARY KEY (title_id, chapter_key)
    );
    "#,
    // 7: M3 tracker sync: the user's tracker list as last pulled, linked to library titles, and
    // the queue of changes waiting to go to the tracker.
    r#"
    CREATE TABLE tracker_entry (
        tracker TEXT NOT NULL,
        media_id INTEGER NOT NULL,
        entry_id INTEGER,
        title TEXT NOT NULL,
        alt_titles TEXT NOT NULL DEFAULT '',
        cover_url TEXT,
        remote_status TEXT NOT NULL,
        progress INTEGER NOT NULL DEFAULT 0,
        last_synced_progress INTEGER,
        score REAL NOT NULL DEFAULT 0,
        chapters INTEGER NOT NULL DEFAULT 0,
        updated_at INTEGER NOT NULL DEFAULT 0,
        removed INTEGER NOT NULL DEFAULT 0,
        title_id INTEGER UNIQUE REFERENCES title (id) ON DELETE SET NULL,
        PRIMARY KEY (tracker, media_id)
    );
    CREATE TABLE sync_queue (
        id INTEGER PRIMARY KEY,
        tracker TEXT NOT NULL,
        media_id INTEGER NOT NULL,
        kind TEXT NOT NULL CHECK (kind IN ('progress', 'status', 'delete')),
        value TEXT NOT NULL,
        attempts INTEGER NOT NULL DEFAULT 0,
        error TEXT,
        added_at INTEGER NOT NULL,
        UNIQUE (tracker, media_id, kind)
    );
    "#,
    // 8: M3 matching (3.4): 0 not searched yet, 1 nothing confident, 2 linked or unlinked by hand.
    r#"
    ALTER TABLE tracker_entry ADD COLUMN match_state INTEGER NOT NULL DEFAULT 0;
    ALTER TABLE tracker_entry ADD COLUMN format TEXT;
    "#,
    // 9: M3 slice 4: score changes in the queue, entries created here and not on the tracker yet
    // (local_only), and the sync log behind the Sync center (L8), each row with its undo.
    r#"
    CREATE TABLE sync_queue_new (
        id INTEGER PRIMARY KEY,
        tracker TEXT NOT NULL,
        media_id INTEGER NOT NULL,
        kind TEXT NOT NULL CHECK (kind IN ('progress', 'status', 'delete', 'score')),
        value TEXT NOT NULL,
        attempts INTEGER NOT NULL DEFAULT 0,
        error TEXT,
        added_at INTEGER NOT NULL,
        UNIQUE (tracker, media_id, kind)
    );
    INSERT INTO sync_queue_new SELECT id, tracker, media_id, kind, value, attempts, error, added_at FROM sync_queue;
    DROP TABLE sync_queue;
    ALTER TABLE sync_queue_new RENAME TO sync_queue;
    ALTER TABLE tracker_entry ADD COLUMN local_only INTEGER NOT NULL DEFAULT 0;
    CREATE TABLE sync_log (
        id INTEGER PRIMARY KEY,
        at INTEGER NOT NULL,
        tracker TEXT NOT NULL,
        media_id INTEGER NOT NULL,
        title_id INTEGER,
        title TEXT NOT NULL,
        kind TEXT NOT NULL,
        value TEXT NOT NULL,
        previous TEXT,
        undo TEXT,
        undone INTEGER NOT NULL DEFAULT 0
    );
    "#,
    // 10: titles tracked by hand on trackers other than the preferred one (M3 slice 5).
    r#"
    CREATE TABLE manual_track (
        tracker TEXT NOT NULL,
        title_id INTEGER NOT NULL REFERENCES title (id) ON DELETE CASCADE,
        remote_id TEXT NOT NULL,
        title TEXT NOT NULL,
        cover_url TEXT,
        status TEXT NOT NULL,
        progress INTEGER NOT NULL DEFAULT 0,
        score REAL NOT NULL DEFAULT 0,
        chapters INTEGER NOT NULL DEFAULT 0,
        updated_at INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY (tracker, title_id)
    );
    "#,
    // 11: library refresh and the Updates feed (L10): when a library title gained a chapter, and the
    // source status, for "Skip completed titles".
    r#"
    ALTER TABLE title ADD COLUMN status INTEGER;
    CREATE TABLE chapter_update (
        title_id INTEGER NOT NULL REFERENCES title (id) ON DELETE CASCADE,
        chapter_key TEXT NOT NULL,
        found_at INTEGER NOT NULL,
        PRIMARY KEY (title_id, chapter_key)
    );
    CREATE INDEX chapter_update_found ON chapter_update (found_at);
    "#,
    // 12: upscaling (M4): a title's own choice (R3) and the disk cache of upscaled pages.
    r#"
    CREATE TABLE title_upscale (
        title_id INTEGER PRIMARY KEY REFERENCES title (id) ON DELETE CASCADE,
        on_ INTEGER NOT NULL,
        model TEXT NOT NULL,
        scale INTEGER NOT NULL
    );
    CREATE TABLE upscale_cache (
        key TEXT PRIMARY KEY,
        path TEXT NOT NULL,
        bytes INTEGER NOT NULL,
        last_used INTEGER NOT NULL
    );
    "#,
    // 13: Download upscaled (M4): a queued chapter can carry a scale to bake, a downloaded chapter
    // knows the scale it was baked at. `bake` = downloaded, waiting to be upscaled.
    r#"
    CREATE TABLE download_new (
        id INTEGER PRIMARY KEY,
        title_id INTEGER NOT NULL REFERENCES title (id) ON DELETE CASCADE,
        chapter_key TEXT NOT NULL,
        state TEXT NOT NULL CHECK (state IN ('queued', 'bake', 'failed')),
        sort INTEGER NOT NULL,
        page_count INTEGER,
        error TEXT,
        added_at INTEGER NOT NULL,
        upscale INTEGER NOT NULL DEFAULT 0,
        UNIQUE (title_id, chapter_key)
    );
    INSERT INTO download_new (id, title_id, chapter_key, state, sort, page_count, error, added_at)
        SELECT id, title_id, chapter_key, state, sort, page_count, error, added_at FROM download;
    DROP TABLE download;
    ALTER TABLE download_new RENAME TO download;
    ALTER TABLE downloaded ADD COLUMN upscaled INTEGER NOT NULL DEFAULT 0;
    "#,
    // 14: backups and imports (M5). `import_hold`: imported titles the tracker hears nothing about
    // until the user sends them, with the highest chapter imported. `import_link`: tracker ids from
    // a backup, linked once that entry is on the pulled list. `import_source`: names of sources a
    // backup's titles came from.
    r#"
    CREATE TABLE import_hold (
        title_id INTEGER PRIMARY KEY REFERENCES title (id) ON DELETE CASCADE,
        progress INTEGER NOT NULL
    );
    CREATE TABLE import_link (
        tracker TEXT NOT NULL,
        remote_id TEXT NOT NULL,
        title_id INTEGER NOT NULL REFERENCES title (id) ON DELETE CASCADE,
        PRIMARY KEY (tracker, title_id)
    );
    CREATE TABLE import_source (id TEXT PRIMARY KEY, name TEXT NOT NULL);
    "#,
    // 15: authors of an imported title without a source, one a line: two series can share a name.
    r#"
    CREATE TABLE import_author (
        title_id INTEGER PRIMARY KEY REFERENCES title (id) ON DELETE CASCADE,
        names TEXT NOT NULL
    );
    "#,
    // 16: sync between devices (`device_sync.rs`): every shared item with its value (NULL = gone), when
    // that was decided and by which device, and what this library had for it after the last round.
    r#"
    CREATE TABLE device_sync (
        key TEXT PRIMARY KEY,
        value TEXT,
        at INTEGER NOT NULL,
        by_ TEXT NOT NULL,
        seen TEXT
    ) WITHOUT ROWID;
    "#,
    // 17: comic servers (`servers.rs`), which source is a library of which, and reading places a server has still to hear
    // (page from 1; NULL and unread = forget it). Sign-ins are never in here.
    r#"
    CREATE TABLE server (url TEXT PRIMARY KEY, user TEXT, added_at INTEGER NOT NULL);
    CREATE TABLE server_library (
        source_id TEXT PRIMARY KEY,
        url TEXT NOT NULL REFERENCES server (url) ON DELETE CASCADE
    );
    CREATE TABLE server_place (
        url TEXT NOT NULL REFERENCES server (url) ON DELETE CASCADE,
        book TEXT NOT NULL,
        page INTEGER,
        read INTEGER NOT NULL,
        PRIMARY KEY (url, book)
    );
    "#,
];

pub struct Db {
    pub(crate) conn: Connection,
}

impl Db {
    pub fn open(path: &Path) -> Result<Self, CoreError> {
        let conn = Connection::open(path)?;
        conn.pragma_update(None, "journal_mode", "WAL")?;
        Self::init(conn)
    }

    pub fn open_in_memory() -> Result<Self, CoreError> {
        Self::init(Connection::open_in_memory()?)
    }

    /// Corrects stored file paths when the app's folder has moved since the last start. iOS gives
    /// the app a new folder path with every update; the files move along, the paths kept in the
    /// database (downloads, upscaled pages, tracker backups) don't. Only paths whose file is there
    /// under the new folder are changed.
    pub fn relocate(&self, dir: &Path) -> Result<(), CoreError> {
        let now = dir.to_string_lossy().to_string();
        let before = self.get("data_dir")?;
        if before.as_deref() == Some(now.as_str()) {
            return Ok(());
        }
        let tx = self.conn.unchecked_transaction()?;
        if let Some(before) = before.filter(|b| !b.is_empty()) {
            for (table, key, column) in [
                ("downloaded", "rowid", "path"),
                ("upscale_cache", "rowid", "path"),
                ("setting", "rowid", "value"),
            ] {
                let rows: Vec<(i64, String)> = {
                    let mut st = tx.prepare(&format!(
                        "SELECT {key}, {column} FROM {table}
                         WHERE typeof({column}) = 'text' AND substr({column}, 1, length(?1)) = ?1"
                    ))?;
                    let rows = st.query_map([&before], |r| Ok((r.get(0)?, r.get(1)?)))?;
                    rows.collect::<Result<_, _>>()?
                };
                for (id, old) in rows {
                    let rest = &old[before.len()..];
                    if !rest.starts_with(['/', '\\']) {
                        continue;
                    }
                    let moved = format!("{now}{rest}");
                    if Path::new(&moved).exists() {
                        tx.execute(
                            &format!("UPDATE {table} SET {column} = ?1 WHERE {key} = ?2"),
                            rusqlite::params![moved, id],
                        )?;
                    }
                }
            }
            crate::own_files::folder_moved(&tx, &before, &now)?;
        }
        tx.execute(
            "INSERT INTO setting (key, value) VALUES ('data_dir', ?1)
             ON CONFLICT (key) DO UPDATE SET value = excluded.value",
            [now],
        )?;
        tx.commit()?;
        Ok(())
    }

    fn init(mut conn: Connection) -> Result<Self, CoreError> {
        conn.pragma_update(None, "foreign_keys", "ON")?;
        let version: usize = conn.pragma_query_value(None, "user_version", |r| r.get(0))?;
        // An older Comicly doesn't know what a newer one keeps here. v1.2 took a v2 library's preferred tracker for
        // AniList and added everything on that list once more.
        if version > MIGRATIONS.len() {
            return Err(CoreError::Database(
                "it was made by a newer version of Comicly; update Comicly to open it".into(),
            ));
        }
        let tx = conn.transaction()?;
        for (i, m) in MIGRATIONS.iter().enumerate().skip(version) {
            tx.execute_batch(m)?;
            tx.pragma_update(None, "user_version", i + 1)?;
        }
        tx.commit()?;
        Ok(Self { conn })
    }

    pub fn folders(&self) -> Result<Vec<Folder>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT f.id, f.name, f.kind, f.status_key,
                    (SELECT COUNT(*) FROM folder_entry e WHERE e.folder_id = f.id)
             FROM folder f ORDER BY f.kind = 'custom', f.sort, f.id",
        )?;
        let rows = st.query_map([], |r| {
            Ok(Folder {
                id: r.get(0)?,
                name: r.get(1)?,
                kind: if r.get::<_, String>(2)? == "custom" {
                    FolderKind::Custom
                } else {
                    FolderKind::TrackerStatus
                },
                status_key: r.get(3)?,
                title_count: r.get(4)?,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    fn check_name(&self, name: &str, except: Option<i64>) -> Result<String, CoreError> {
        let name = name.trim();
        if name.is_empty() {
            return Err(CoreError::InvalidName);
        }
        let clash: Option<i64> = self
            .conn
            .query_row(
                "SELECT id FROM folder WHERE name = ?1 COLLATE NOCASE",
                [name],
                |r| r.get(0),
            )
            .optional()?;
        match clash {
            Some(id) if Some(id) != except => Err(CoreError::DuplicateName),
            _ => Ok(name.to_string()),
        }
    }

    fn custom_folder(&self, id: i64) -> Result<(), CoreError> {
        let kind: Option<String> = self
            .conn
            .query_row("SELECT kind FROM folder WHERE id = ?1", [id], |r| r.get(0))
            .optional()?;
        match kind.as_deref() {
            None => Err(CoreError::FolderNotFound),
            Some("custom") => Ok(()),
            Some(_) => Err(CoreError::FolderLocked),
        }
    }

    pub fn create_folder(&self, name: &str) -> Result<Folder, CoreError> {
        let name = self.check_name(name, None)?;
        self.conn.execute(
            "INSERT INTO folder (name, kind, sort) VALUES (?1, 'custom', (SELECT COALESCE(MAX(sort), 0) + 1 FROM folder))",
            [&name],
        )?;
        Ok(Folder {
            id: self.conn.last_insert_rowid(),
            name,
            kind: FolderKind::Custom,
            status_key: None,
            title_count: 0,
        })
    }

    pub fn rename_folder(&self, id: i64, name: &str) -> Result<(), CoreError> {
        self.custom_folder(id)?;
        let name = self.check_name(name, Some(id))?;
        self.conn.execute(
            "UPDATE folder SET name = ?1 WHERE id = ?2",
            params![name, id],
        )?;
        Ok(())
    }

    pub fn delete_folder(&self, id: i64) -> Result<(), CoreError> {
        self.custom_folder(id)?;
        self.conn
            .execute("DELETE FROM folder WHERE id = ?1", [id])?;
        Ok(())
    }

    pub fn library(&self, folder_id: Option<i64>) -> Result<Vec<LibraryItem>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT t.id, t.name,
                    COALESCE(NULLIF(t.cover_url, ''), (SELECT e.cover_url FROM tracker_entry e WHERE e.title_id = t.id)),
                    t.source_id,
                    (SELECT COUNT(*) FROM chapter c WHERE c.title_id = t.id AND NOT EXISTS
                        (SELECT 1 FROM chapter_progress p WHERE p.title_id = t.id
                            AND p.chapter_key = c.key AND p.read = 1)),
                    (SELECT COUNT(*) FROM downloaded d WHERE d.title_id = t.id), t.source_key,
                    (SELECT e.removed FROM tracker_entry e WHERE e.title_id = t.id),
                    t.source_id <> 'comicly.files'
                        AND NOT EXISTS (SELECT 1 FROM installed_source s WHERE s.id = t.source_id)
             FROM library_entry l JOIN title t ON t.id = l.title_id
             WHERE ?1 IS NULL OR EXISTS (SELECT 1 FROM folder_entry e WHERE e.title_id = t.id AND e.folder_id = ?1)
             ORDER BY t.name COLLATE NOCASE",
        )?;
        let rows = st.query_map([folder_id], |r| {
            Ok(LibraryItem {
                title_id: r.get(0)?,
                name: r.get(1)?,
                cover_url: r.get(2)?,
                source_id: r.get(3)?,
                unread_count: r.get(4)?,
                downloaded_count: r.get(5)?,
                key: r.get(6)?,
                tracked: r.get::<_, Option<i64>>(7)?.is_some(),
                tracker_removed: r.get::<_, Option<i64>>(7)? == Some(1),
                needs_source: r.get(8)?,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    pub(crate) fn get(&self, key: &str) -> Result<Option<String>, CoreError> {
        Ok(self
            .conn
            .query_row("SELECT value FROM setting WHERE key = ?1", [key], |r| {
                r.get(0)
            })
            .optional()?)
    }

    fn get_bool(&self, key: &str, d: bool) -> Result<bool, CoreError> {
        Ok(self.get(key)?.map(|v| v == "1").unwrap_or(d))
    }

    fn get_parsed<T: std::str::FromStr>(&self, key: &str, d: T) -> Result<T, CoreError> {
        Ok(self.get(key)?.and_then(|v| v.parse().ok()).unwrap_or(d))
    }

    pub fn settings(&self) -> Result<AppSettings, CoreError> {
        let d = AppSettings::default();
        let default_folder_id = match self
            .get("default_folder_id")?
            .and_then(|v| v.parse::<i64>().ok())
        {
            Some(id) if self.folder_exists(id)? => Some(id),
            _ => None,
        };
        Ok(AppSettings {
            theme: match self.get("theme")?.as_deref() {
                Some("light") => Theme::Light,
                Some("dark") => Theme::Dark,
                Some("system") => Theme::System,
                _ => d.theme,
            },
            true_black: self.get_bool("true_black", d.true_black)?,
            grid_columns_portrait: self
                .get_parsed("grid_columns_portrait", d.grid_columns_portrait)?,
            grid_columns_landscape: self
                .get_parsed("grid_columns_landscape", d.grid_columns_landscape)?,
            cover_title: match self.get("cover_title")?.as_deref() {
                Some("on_cover") => CoverTitle::OnCover,
                Some("below") => CoverTitle::Below,
                Some("hidden") => CoverTitle::Hidden,
                _ => d.cover_title,
            },
            badge_unread: self.get_bool("badge_unread", d.badge_unread)?,
            badge_downloaded: self.get_bool("badge_downloaded", d.badge_downloaded)?,
            badge_tracker_status: self.get_bool("badge_tracker_status", d.badge_tracker_status)?,
            badge_upscaled: self.get_bool("badge_upscaled", d.badge_upscaled)?,
            default_folder_id,
            show_all_folder: self.get_bool("show_all_folder", d.show_all_folder)?,
            tap_on_cover: match self.get("tap_on_cover")?.as_deref() {
                Some("open_details") => CoverTapAction::OpenDetails,
                Some("resume_reading") => CoverTapAction::ResumeReading,
                _ => d.tap_on_cover,
            },
            resume_button: self.get_bool("resume_button", d.resume_button)?,
            refresh_ongoing_only: self.get_bool("refresh_ongoing_only", d.refresh_ongoing_only)?,
            refresh_wifi_only: self.get_bool("refresh_wifi_only", d.refresh_wifi_only)?,
            refresh_on_app_open: self.get_bool("refresh_on_app_open", d.refresh_on_app_open)?,
            refresh_skip_unstarted: self
                .get_bool("refresh_skip_unstarted", d.refresh_skip_unstarted)?,
            notify_new_chapters: self.get_bool("notify_new_chapters", d.notify_new_chapters)?,
            library_list_view: self.get_bool("library_list_view", d.library_list_view)?,
            incognito: self.get_bool("incognito", d.incognito)?,
            reader_default_mode: match self.get("reader_default_mode")?.as_deref() {
                Some("left_to_right") => Some(ReadingMode::LeftToRight),
                Some("right_to_left") => Some(ReadingMode::RightToLeft),
                Some("vertical") => Some(ReadingMode::Vertical),
                Some("webtoon") => Some(ReadingMode::Webtoon),
                _ => d.reader_default_mode,
            },
            reader_page_layout: match self.get("reader_page_layout")?.as_deref() {
                Some("auto") => PageLayout::Auto,
                Some("single") => PageLayout::Single,
                Some("double") => PageLayout::Double,
                _ => d.reader_page_layout,
            },
            reader_background: match self.get("reader_background")?.as_deref() {
                Some("black") => ReaderBackground::Black,
                Some("gray") => ReaderBackground::Gray,
                Some("white") => ReaderBackground::White,
                _ => d.reader_background,
            },
            reader_scaling: match self.get("reader_scaling")?.as_deref() {
                Some("fit_screen") => PageScaling::FitScreen,
                Some("fit_width") => PageScaling::FitWidth,
                Some("fit_height") => PageScaling::FitHeight,
                Some("original") => PageScaling::Original,
                _ => d.reader_scaling,
            },
            reader_tap_zones: match self.get("reader_tap_zones")?.as_deref() {
                Some("halves") => TapZones::Halves,
                Some("edges") => TapZones::Edges,
                Some("off") => TapZones::Off,
                _ => d.reader_tap_zones,
            },
            reader_invert_tap_zones: self
                .get_bool("reader_invert_tap_zones", d.reader_invert_tap_zones)?,
            reader_preload_pages: self
                .get_parsed("reader_preload_pages", d.reader_preload_pages)?
                .min(10),
            reader_strip_gaps: self.get_bool("reader_strip_gaps", d.reader_strip_gaps)?,
            // Not under its first name: 0.28 and 0.29 wrote "off" there with any other setting, so an "off"
            // from then says nothing about what the reader wants.
            reader_crop_borders: self.get_bool("reader_crop", d.reader_crop_borders)?,
            reader_keep_screen_on: self
                .get_bool("reader_keep_screen_on", d.reader_keep_screen_on)?,
            reader_hide_bars: self.get_bool("reader_hide_bars", d.reader_hide_bars)?,
            reader_ask_mark_completed: self
                .get_bool("reader_ask_mark_completed", d.reader_ask_mark_completed)?,
            accent_color: self
                .get("accent_color")?
                .and_then(|v| u32::from_str_radix(&v, 16).ok()),
            check_for_updates: self.get_bool("check_for_updates", d.check_for_updates)?,
        })
    }

    pub fn set_settings(&self, s: &AppSettings) -> Result<(), CoreError> {
        if let Some(id) = s.default_folder_id {
            if !self.folder_exists(id)? {
                return Err(CoreError::FolderNotFound);
            }
        }
        let b = |v: bool| if v { "1" } else { "0" }.to_string();
        let pairs: Vec<(&str, String)> = vec![
            (
                "theme",
                match s.theme {
                    Theme::System => "system",
                    Theme::Light => "light",
                    Theme::Dark => "dark",
                }
                .into(),
            ),
            ("true_black", b(s.true_black)),
            (
                "grid_columns_portrait",
                s.grid_columns_portrait.clamp(2, 5).to_string(),
            ),
            (
                "grid_columns_landscape",
                s.grid_columns_landscape.clamp(2, 10).to_string(),
            ),
            (
                "cover_title",
                match s.cover_title {
                    CoverTitle::OnCover => "on_cover",
                    CoverTitle::Below => "below",
                    CoverTitle::Hidden => "hidden",
                }
                .into(),
            ),
            ("badge_unread", b(s.badge_unread)),
            ("badge_downloaded", b(s.badge_downloaded)),
            ("badge_tracker_status", b(s.badge_tracker_status)),
            ("badge_upscaled", b(s.badge_upscaled)),
            (
                "default_folder_id",
                s.default_folder_id
                    .map(|v| v.to_string())
                    .unwrap_or_default(),
            ),
            ("show_all_folder", b(s.show_all_folder)),
            (
                "tap_on_cover",
                match s.tap_on_cover {
                    CoverTapAction::OpenDetails => "open_details",
                    CoverTapAction::ResumeReading => "resume_reading",
                }
                .into(),
            ),
            ("resume_button", b(s.resume_button)),
            ("refresh_ongoing_only", b(s.refresh_ongoing_only)),
            ("refresh_wifi_only", b(s.refresh_wifi_only)),
            ("refresh_on_app_open", b(s.refresh_on_app_open)),
            ("refresh_skip_unstarted", b(s.refresh_skip_unstarted)),
            ("notify_new_chapters", b(s.notify_new_chapters)),
            ("library_list_view", b(s.library_list_view)),
            ("incognito", b(s.incognito)),
            (
                "reader_default_mode",
                match s.reader_default_mode {
                    None => "auto",
                    Some(ReadingMode::LeftToRight) => "left_to_right",
                    Some(ReadingMode::RightToLeft) => "right_to_left",
                    Some(ReadingMode::Vertical) => "vertical",
                    Some(ReadingMode::Webtoon) => "webtoon",
                }
                .into(),
            ),
            (
                "reader_page_layout",
                match s.reader_page_layout {
                    PageLayout::Auto => "auto",
                    PageLayout::Single => "single",
                    PageLayout::Double => "double",
                }
                .into(),
            ),
            (
                "reader_background",
                match s.reader_background {
                    ReaderBackground::Black => "black",
                    ReaderBackground::Gray => "gray",
                    ReaderBackground::White => "white",
                }
                .into(),
            ),
            (
                "reader_scaling",
                match s.reader_scaling {
                    PageScaling::FitScreen => "fit_screen",
                    PageScaling::FitWidth => "fit_width",
                    PageScaling::FitHeight => "fit_height",
                    PageScaling::Original => "original",
                }
                .into(),
            ),
            (
                "reader_tap_zones",
                match s.reader_tap_zones {
                    TapZones::Halves => "halves",
                    TapZones::Edges => "edges",
                    TapZones::Off => "off",
                }
                .into(),
            ),
            ("reader_invert_tap_zones", b(s.reader_invert_tap_zones)),
            (
                "reader_preload_pages",
                s.reader_preload_pages.min(10).to_string(),
            ),
            ("reader_strip_gaps", b(s.reader_strip_gaps)),
            ("reader_crop", b(s.reader_crop_borders)),
            ("reader_keep_screen_on", b(s.reader_keep_screen_on)),
            ("reader_hide_bars", b(s.reader_hide_bars)),
            ("reader_ask_mark_completed", b(s.reader_ask_mark_completed)),
            (
                "accent_color",
                s.accent_color
                    .map(|c| format!("{:06X}", c & 0xFF_FFFF))
                    .unwrap_or_default(),
            ),
            ("check_for_updates", b(s.check_for_updates)),
        ];
        for (k, v) in pairs {
            self.conn.execute(
                "INSERT INTO setting (key, value) VALUES (?1, ?2) ON CONFLICT (key) DO UPDATE SET value = excluded.value",
                params![k, v],
            )?;
        }
        Ok(())
    }

    fn folder_exists(&self, id: i64) -> Result<bool, CoreError> {
        Ok(self
            .conn
            .query_row("SELECT 1 FROM folder WHERE id = ?1", [id], |_| Ok(()))
            .optional()?
            .is_some())
    }

    pub fn library_count(&self) -> Result<u32, CoreError> {
        Ok(self
            .conn
            .query_row("SELECT COUNT(*) FROM library_entry", [], |r| r.get(0))?)
    }

    /// Sets the order of custom folders. `ids` must list every custom folder exactly once.
    pub fn reorder_folders(&mut self, ids: &[i64]) -> Result<(), CoreError> {
        let mut current: Vec<i64> = {
            let mut st = self
                .conn
                .prepare("SELECT id FROM folder WHERE kind = 'custom'")?;
            let rows = st.query_map([], |r| r.get(0))?;
            rows.collect::<Result<_, _>>()?
        };
        let mut given = ids.to_vec();
        current.sort_unstable();
        given.sort_unstable();
        if current != given {
            for id in ids {
                self.custom_folder(*id)?;
            }
            return Err(CoreError::FolderNotFound);
        }
        let tx = self.conn.transaction()?;
        let base: i64 = tx.query_row(
            "SELECT COALESCE(MAX(sort), 0) FROM folder WHERE kind != 'custom'",
            [],
            |r| r.get(0),
        )?;
        for (i, id) in ids.iter().enumerate() {
            tx.execute(
                "UPDATE folder SET sort = ?1 WHERE id = ?2",
                params![base + 1 + i as i64, id],
            )?;
        }
        tx.commit()?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_library_from_a_newer_version_stays_closed() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("comicly.db");
        drop(Db::open(&path).unwrap());
        assert!(Db::open(&path).is_ok());
        Connection::open(&path)
            .unwrap()
            .pragma_update(None, "user_version", MIGRATIONS.len() + 1)
            .unwrap();
        let e = Db::open(&path).err().unwrap().to_string();
        assert!(e.contains("newer version of Comicly"), "{e}");
    }
}
