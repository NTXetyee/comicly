//! Backups and imports (design T10): Comicly's own backup file, and backups of Mihon/Tachiyomi,
//! Aidoku and Paperback.
//!
//! An import only adds. Nothing leaves the library, the furthest reading wins, and a backup is
//! written first. Titles whose source isn't installed are searched for in the sources that are,
//! with the same confident name match as "Change source"; the rest stay in the library and need
//! a source. The tracker gets nothing from an import: imported titles are held
//! (`import_hold`) until the user sends them or reads further than what was imported.
//! Sign-ins, site cookies and downloads are never in a backup.

use crate::backup_formats::{
    parse, people, write, ArcChapter, ArcFolder, ArcHistory, ArcLink, ArcManual, ArcProgress,
    ArcSource, ArcTitle, Archive, BackupApp, VERSION,
};
use crate::db::Db;
use crate::db_m1::now;
use crate::matching::{normalize, pick, similarity};
use crate::{sync, Core, CoreError, CoreEvent, MigrateOptions, Tracker, TrackerStatus};
use rusqlite::{params, OptionalExtension};
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicUsize, Ordering};
use std::sync::Mutex;

const EXTENSION: &str = "comicly";
const AUTOMATIC: &str = "Comicly automatic backup ";
const BEFORE_IMPORT: &str = "Before import ";
/// Automatic backups kept.
const KEEP: usize = 7;
const KEEP_BEFORE_IMPORT: usize = 3;
const WORKERS: usize = 3;
/// Errors in a row after which a source is left out of the rest of an import.
const GIVE_UP_AFTER: u32 = 3;

/// Settings a backup carries: everything else in the table belongs to this device (accounts,
/// folders on disk, sync markers).
const SETTINGS: [&str; 14] = [
    "theme",
    "true_black",
    "grid_columns_",
    "cover_title",
    "badge_",
    "show_all_folder",
    "tap_on_cover",
    "resume_button",
    "refresh_",
    "notify_new_chapters",
    "library_list_view",
    "reader_",
    "upscale_",
    "accent_color",
];
/// Source settings that look like a sign-in stay out of backups.
const PRIVATE: [&str; 9] = [
    "login", "user", "pass", "token", "auth", "cookie", "session", "secret", "email",
];

/// What a backup file holds, before anything is imported.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct BackupSummary {
    pub app: BackupApp,
    /// Seconds since 1970, when the file says.
    pub created_at: Option<i64>,
    /// Library titles in the file.
    pub titles: u32,
    /// Those not in the library here yet.
    pub new_titles: u32,
    pub folders: u32,
    pub read_chapters: u32,
    /// Source lists the import adds (URLs).
    pub source_lists_added: Vec<String>,
    /// Sources the import installs: from the file, or from the lists.
    pub sources_added: Vec<String>,
    /// Sources of the titles that are neither here nor in the file.
    pub sources_missing: Vec<String>,
    /// Titles on those: the import searches the installed sources for them.
    pub titles_to_match: u32,
    /// The file has Comicly's own settings (`import_backup`'s `use_settings`).
    pub has_settings: bool,
}

/// A library title by name.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct UnsourcedTitle {
    pub title_id: i64,
    pub name: String,
    pub source_id: String,
    pub key: String,
    /// The source it came with, when known by name.
    pub from: String,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ImportResult {
    /// Titles that are new in the library.
    pub added: u32,
    /// Titles that were there already (their reading is merged).
    pub already_there: u32,
    pub folders_added: u32,
    /// Chapters that weren't marked read here before.
    pub chapters_read: u32,
    pub sources_added: Vec<String>,
    /// Titles found on an installed source.
    pub matched: u32,
    /// Imported titles that still need a source.
    pub need_source: Vec<UnsourcedTitle>,
    /// What didn't work, in the user's words.
    pub problems: Vec<String>,
    /// The search for sources was stopped (`cancel_import`); everything found so far is kept.
    pub cancelled: bool,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct BackupSettings {
    /// One backup a day when something changed.
    pub automatic: bool,
    /// Where they go; None = the platform's default.
    pub folder: Option<String>,
    /// The newest automatic backup, seconds since 1970.
    pub last_at: Option<i64>,
    /// Why the last one couldn't be written.
    pub last_error: Option<String>,
}

fn err(s: impl Into<String>) -> CoreError {
    CoreError::Backup(s.into())
}

fn file_name(prefix: &str, with_time: bool) -> String {
    let format = if with_time {
        "%Y-%m-%d %H.%M.%S"
    } else {
        "%Y-%m-%d"
    };
    format!(
        "{prefix}{}.{EXTENSION}",
        chrono::Local::now().format(format)
    )
}

/// Writes next to the target first, so a full disk or a crash never leaves half a backup.
fn write_file(path: &Path, bytes: &[u8]) -> Result<(), CoreError> {
    let fail = |e: std::io::Error| err(format!("The backup couldn't be saved: {e}"));
    if let Some(dir) = path.parent() {
        std::fs::create_dir_all(dir).map_err(fail)?;
    }
    let mut tmp = path.as_os_str().to_owned();
    tmp.push(".part");
    let tmp = PathBuf::from(tmp);
    let done = std::fs::write(&tmp, bytes).and_then(|_| std::fs::rename(&tmp, path));
    if done.is_err() {
        let _ = std::fs::remove_file(&tmp);
    }
    done.map_err(fail)
}

/// Deletes the oldest files called `prefix…`, leaving `keep`. Their names sort by date.
fn prune(dir: &Path, prefix: &str, keep: usize) {
    let mut files: Vec<PathBuf> = std::fs::read_dir(dir)
        .into_iter()
        .flatten()
        .flatten()
        .map(|e| e.path())
        .filter(|p| {
            p.extension().is_some_and(|e| e == EXTENSION)
                && p.file_name()
                    .is_some_and(|n| n.to_string_lossy().starts_with(prefix))
        })
        .collect();
    files.sort();
    let extra = files.len().saturating_sub(keep);
    for f in files.into_iter().take(extra) {
        let _ = std::fs::remove_file(f);
    }
}

pub(crate) fn set(db: &Db, key: &str, value: Option<&str>) -> Result<(), CoreError> {
    match value {
        Some(v) => db.conn.execute(
            "INSERT INTO setting (key, value) VALUES (?1, ?2)
             ON CONFLICT (key) DO UPDATE SET value = excluded.value",
            params![key, v],
        )?,
        None => db
            .conn
            .execute("DELETE FROM setting WHERE key = ?1", [key])?,
    };
    Ok(())
}

// ---- the archive of this library ------------------------------------------------------------------

fn collect(db: &Db) -> Result<Archive, CoreError> {
    let c = &db.conn;
    let mut a = Archive {
        version: VERSION,
        app: BackupApp::Comicly,
        ..Archive::default()
    };
    a.folders = c
        .prepare("SELECT name, status_key FROM folder ORDER BY kind = 'custom', sort, id")?
        .query_map([], |r| {
            Ok(ArcFolder {
                name: r.get(0)?,
                status: r.get(1)?,
            })
        })?
        .collect::<Result<_, _>>()?;
    let mut ids: Vec<i64> = Vec::new();
    // Library titles, and those that are only in History.
    let mut st = c.prepare(
        "SELECT t.id, t.source_id, t.source_key, t.name, t.cover_url, t.url, t.status, t.viewer,
                t.reading_mode, l.added_at, h.chapter_key, h.chapter_label, h.read_at,
                u.on_, u.model, u.scale
         FROM title t LEFT JOIN library_entry l ON l.title_id = t.id
         LEFT JOIN history h ON h.title_id = t.id LEFT JOIN title_upscale u ON u.title_id = t.id
         WHERE l.title_id IS NOT NULL OR h.title_id IS NOT NULL ORDER BY t.id",
    )?;
    let mut rows = st.query([])?;
    while let Some(r) = rows.next()? {
        ids.push(r.get(0)?);
        let added: Option<i64> = r.get(9)?;
        let read_at: Option<i64> = r.get(12)?;
        let on: Option<i64> = r.get(13)?;
        a.titles.push(ArcTitle {
            source: r.get(1)?,
            key: r.get(2)?,
            name: r.get(3)?,
            cover: r.get(4)?,
            url: r.get(5)?,
            status: r.get(6)?,
            viewer: r.get(7)?,
            reading_mode: r.get(8)?,
            in_library: added.is_some(),
            added_at: added.unwrap_or(0),
            history: match read_at {
                Some(at) => Some(ArcHistory {
                    chapter: r.get(10)?,
                    label: r.get(11)?,
                    at,
                }),
                None => None,
            },
            upscale: match on {
                Some(on) => Some((on != 0, r.get(14)?, r.get(15)?)),
                None => None,
            },
            ..ArcTitle::default()
        });
    }
    drop(rows);
    let mut folders = c.prepare(
        "SELECT f.name FROM folder_entry e JOIN folder f ON f.id = e.folder_id WHERE e.title_id = ?1
         ORDER BY f.kind = 'custom', f.sort, f.id",
    )?;
    let mut chapters = c.prepare(
        "SELECT key, name, number, volume, date_uploaded, scanlators, lang, url, thumbnail, locked
         FROM chapter WHERE title_id = ?1 ORDER BY sort",
    )?;
    let mut progress = c.prepare(
        "SELECT chapter_key, read, page, page_count, updated_at FROM chapter_progress
         WHERE title_id = ?1 ORDER BY chapter_key",
    )?;
    let mut links = c.prepare(
        "SELECT tracker, CAST(media_id AS TEXT) FROM tracker_entry WHERE title_id = ?1 AND removed = 0
         UNION SELECT tracker, remote_id FROM import_link WHERE title_id = ?1 ORDER BY 1, 2",
    )?;
    let mut authors = c.prepare("SELECT names FROM import_author WHERE title_id = ?1")?;
    let mut manual = c.prepare(
        "SELECT tracker, remote_id, title, cover_url, status, progress, score, chapters, updated_at
         FROM manual_track WHERE title_id = ?1 ORDER BY tracker",
    )?;
    for (id, t) in ids.iter().zip(&mut a.titles) {
        t.folders = folders
            .query_map([id], |r| r.get(0))?
            .collect::<Result<_, _>>()?;
        t.chapters = chapters
            .query_map([id], |r| {
                Ok(ArcChapter {
                    key: r.get(0)?,
                    name: r.get(1)?,
                    number: r.get(2)?,
                    volume: r.get(3)?,
                    date: r.get(4)?,
                    scanlators: r.get(5)?,
                    lang: r.get(6)?,
                    url: r.get(7)?,
                    thumbnail: r.get(8)?,
                    locked: r.get::<_, i64>(9)? != 0,
                })
            })?
            .collect::<Result<_, _>>()?;
        t.progress = progress
            .query_map([id], |r| {
                Ok(ArcProgress {
                    key: r.get(0)?,
                    read: r.get::<_, i64>(1)? != 0,
                    page: r.get(2)?,
                    page_count: r.get(3)?,
                    at: r.get(4)?,
                })
            })?
            .collect::<Result<_, _>>()?;
        t.links = links
            .query_map([id], |r| {
                Ok(ArcLink {
                    tracker: r.get(0)?,
                    id: r.get(1)?,
                    manual: None,
                })
            })?
            .collect::<Result<_, _>>()?;
        let by_hand: Vec<ArcLink> = manual
            .query_map([id], |r| {
                Ok(ArcLink {
                    tracker: r.get(0)?,
                    id: r.get(1)?,
                    manual: Some(ArcManual {
                        title: r.get(2)?,
                        cover: r.get(3)?,
                        status: r.get(4)?,
                        progress: r.get(5)?,
                        score: r.get(6)?,
                        chapters: r.get(7)?,
                        at: r.get(8)?,
                    }),
                })
            })?
            .collect::<Result<_, _>>()?;
        t.links.extend(by_hand);
        let names: Option<String> = authors.query_row([id], |r| r.get(0)).optional()?;
        t.authors = names.iter().flat_map(|n| people(n)).collect();
    }
    // The built-in demo list and sources are for testing: they aren't the user's.
    a.source_lists = db
        .source_list_urls()?
        .into_iter()
        .filter(|u| u != crate::source::demo::LIST_URL)
        .collect();
    let mut st = c.prepare(
        "SELECT id, name, list_url, icon_url, preferred, package FROM installed_source
         WHERE package IS NOT NULL ORDER BY sort, id",
    )?;
    a.sources = st
        .query_map([], |r| {
            Ok(ArcSource {
                id: r.get(0)?,
                name: r.get(1)?,
                list_url: r.get(2)?,
                icon_url: r.get(3)?,
                preferred: r.get::<_, i64>(4)? != 0,
                package: r.get(5)?,
            })
        })?
        .collect::<Result<_, _>>()?;
    // Names for titles whose source isn't here.
    let foreign: Vec<ArcSource> = c
        .prepare("SELECT id, name FROM import_source ORDER BY id")?
        .query_map([], |r| {
            Ok(ArcSource {
                id: r.get(0)?,
                name: r.get(1)?,
                ..ArcSource::default()
            })
        })?
        .collect::<Result<_, _>>()?;
    for f in foreign {
        if !a.sources.iter().any(|s| s.id == f.id) {
            a.sources.push(f);
        }
    }
    a.source_settings = c
        .prepare("SELECT source_id, key, value FROM source_default ORDER BY source_id, key")?
        .query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?
        .collect::<Result<Vec<(String, String, String)>, _>>()?
        .into_iter()
        .filter(|s| !is_private(&s.1))
        .collect();
    a.settings = c
        .prepare("SELECT key, value FROM setting ORDER BY key")?
        .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
        .collect::<Result<Vec<(String, String)>, _>>()?
        .into_iter()
        .filter(|(k, _)| is_portable(k))
        .collect();
    if let Some(id) = db.settings()?.default_folder_id {
        a.default_folder = c
            .query_row("SELECT name FROM folder WHERE id = ?1", [id], |r| r.get(0))
            .optional()?;
    }
    Ok(a)
}

fn is_portable(key: &str) -> bool {
    SETTINGS.iter().any(|s| key.starts_with(s))
}

fn is_private(key: &str) -> bool {
    let key = key.to_ascii_lowercase();
    PRIVATE.iter().any(|p| key.contains(p))
}

// ---- merging into the library ------------------------------------------------------------------

struct Merged {
    /// Imported library titles.
    ids: Vec<i64>,
    folders_added: u32,
    chapters_read: u32,
}

fn installed(db: &Db, id: &str) -> Result<bool, CoreError> {
    if id == crate::source::files::ID {
        return Ok(true);
    }
    Ok(db
        .conn
        .query_row("SELECT 1 FROM installed_source WHERE id = ?1", [id], |_| {
            Ok(())
        })
        .optional()?
        .is_some())
}

/// Adds the archive's titles, folders and reading in one step: all of it or nothing.
fn merge(db: &mut Db, a: &Archive) -> Result<Merged, CoreError> {
    db.conn.execute_batch("BEGIN IMMEDIATE")?;
    let done = merge_now(db, a);
    db.conn
        .execute_batch(if done.is_ok() { "COMMIT" } else { "ROLLBACK" })?;
    done
}

fn merge_now(db: &Db, a: &Archive) -> Result<Merged, CoreError> {
    let c = &db.conn;
    let mut m = Merged {
        ids: Vec::new(),
        folders_added: 0,
        chapters_read: 0,
    };
    for s in a.sources.iter().filter(|s| !s.name.is_empty()) {
        c.execute(
            "INSERT INTO import_source (id, name) VALUES (?1, ?2)
             ON CONFLICT (id) DO UPDATE SET name = excluded.name",
            params![s.id, s.name],
        )?;
    }
    // Folder name → (id, it's a tracker status folder). A tracker folder is found by its status,
    // so a backup from another tracker's names still lands in the right one.
    let mut folders: HashMap<String, (i64, bool)> = HashMap::new();
    let used = a.titles.iter().flat_map(|t| &t.folders).map(|n| ArcFolder {
        name: n.clone(),
        status: None,
    });
    for f in a.folders.iter().cloned().chain(used) {
        let name = f.name.trim();
        let key = name.to_lowercase();
        if name.is_empty() || folders.contains_key(&key) {
            continue;
        }
        let found: Option<(i64, bool)> = c
            .query_row(
                "SELECT id, kind = 'tracker_status' FROM folder
                 WHERE status_key = ?1 OR (?1 IS NULL AND name = ?2 COLLATE NOCASE)",
                params![f.status, name],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()?;
        let entry = match found {
            Some(e) => e,
            None => {
                let id = db.create_folder(name)?.id;
                m.folders_added += 1;
                (id, false)
            }
        };
        folders.insert(key, entry);
    }
    let mut chapter = c.prepare(
        "INSERT OR IGNORE INTO chapter (title_id, key, sort, name, number, volume, date_uploaded,
             scanlators, lang, url, thumbnail, locked)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)",
    )?;
    let mut was_read =
        c.prepare("SELECT read FROM chapter_progress WHERE title_id = ?1 AND chapter_key = ?2")?;
    let mut progress = c.prepare(
        "INSERT INTO chapter_progress (title_id, chapter_key, read, page, page_count, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6)
         ON CONFLICT (title_id, chapter_key) DO UPDATE SET read = MAX(read, excluded.read),
             page = MAX(page, excluded.page), page_count = COALESCE(page_count, excluded.page_count),
             updated_at = MAX(updated_at, excluded.updated_at)
         WHERE excluded.read > read OR excluded.page > page",
    )?;
    for t in &a.titles {
        if t.key.is_empty() || t.source.is_empty() || (!t.in_library && t.history.is_none()) {
            continue;
        }
        let known = db.title_id(&t.source, &t.key)?;
        let id = match known {
            // What's stored here is newer than the file.
            Some(id) => id,
            None => db.upsert_title(
                &t.source,
                &t.key,
                &t.name,
                t.cover.as_deref(),
                t.url.as_deref(),
            )?,
        };
        let mode = t.reading_mode.filter(|m| (0..=4).contains(m));
        c.execute(
            "UPDATE title SET status = COALESCE(status, ?2), viewer = COALESCE(viewer, ?3),
                 reading_mode = COALESCE(reading_mode, ?4) WHERE id = ?1",
            params![id, t.status, t.viewer, mode],
        )?;
        let before = sync::local_progress(db, id)?;
        let has_chapters: bool = c.query_row(
            "SELECT EXISTS (SELECT 1 FROM chapter WHERE title_id = ?1)",
            [id],
            |r| r.get(0),
        )?;
        if !has_chapters {
            for (i, ch) in t.chapters.iter().enumerate() {
                chapter.execute(params![
                    id,
                    ch.key,
                    i as i64,
                    ch.name,
                    ch.number,
                    ch.volume,
                    ch.date,
                    ch.scanlators,
                    ch.lang,
                    ch.url,
                    ch.thumbnail,
                    ch.locked as i64
                ])?;
            }
        }
        for p in &t.progress {
            let read: bool = was_read
                .query_row(params![id, p.key], |r| r.get(0))
                .optional()?
                .unwrap_or(false);
            progress.execute(params![
                id,
                p.key,
                p.read as i64,
                p.page,
                p.page_count,
                if p.at > 0 { p.at } else { now() }
            ])?;
            m.chapters_read += (t.in_library && p.read && !read) as u32;
        }
        if let Some(h) = &t.history {
            c.execute(
                "INSERT INTO history (title_id, chapter_key, chapter_label, read_at) VALUES (?1, ?2, ?3, ?4)
                 ON CONFLICT (title_id) DO UPDATE SET chapter_key = excluded.chapter_key,
                     chapter_label = excluded.chapter_label, read_at = excluded.read_at
                 WHERE excluded.read_at > read_at",
                params![id, h.chapter, h.label, h.at],
            )?;
        }
        if !t.in_library {
            continue;
        }
        m.ids.push(id);
        if !t.authors.is_empty() {
            c.execute(
                "INSERT INTO import_author (title_id, names) VALUES (?1, ?2)
                 ON CONFLICT (title_id) DO UPDATE SET names = excluded.names",
                params![id, t.authors.join("\n")],
            )?;
        }
        let new = c.execute(
            "INSERT OR IGNORE INTO library_entry (title_id, added_at) VALUES (?1, ?2)",
            params![id, if t.added_at > 0 { t.added_at } else { now() }],
        )? > 0;
        if let Some((on, model, scale)) = &t.upscale {
            c.execute(
                "INSERT OR IGNORE INTO title_upscale (title_id, on_, model, scale) VALUES (?1, ?2, ?3, ?4)",
                params![id, *on as i64, model, scale],
            )?;
        }
        let linked = sync::row_by_title(db, id)?.is_some();
        for name in &t.folders {
            let Some((folder, status)) = folders.get(&name.trim().to_lowercase()) else {
                continue;
            };
            // One status only, and never against the tracker or what's chosen here.
            if *status && (linked || sync::folder_status(db, id)?.is_some()) {
                continue;
            }
            c.execute(
                "INSERT OR IGNORE INTO folder_entry (folder_id, title_id) VALUES (?1, ?2)",
                params![folder, id],
            )?;
        }
        let after = sync::local_progress(db, id)?;
        if new || after > before {
            c.execute(
                "INSERT INTO import_hold (title_id, progress) VALUES (?1, ?2)
                 ON CONFLICT (title_id) DO UPDATE SET progress = MAX(progress, excluded.progress)",
                params![id, after.unwrap_or(0)],
            )?;
        }
        let preferred = crate::preferred::preferred(db);
        for l in &t.links {
            let Some(tracker) = Tracker::from_key(&l.tracker) else {
                continue;
            };
            match &l.manual {
                Some(e) if tracker != preferred => {
                    c.execute(
                        "INSERT OR IGNORE INTO manual_track (tracker, title_id, remote_id, title, cover_url,
                             status, progress, score, chapters, updated_at)
                         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
                        params![
                            l.tracker, id, l.id, e.title, e.cover, e.status, e.progress, e.score,
                            e.chapters, e.at
                        ],
                    )?;
                }
                _ if !linked || tracker != preferred => {
                    c.execute(
                        "INSERT OR IGNORE INTO import_link (tracker, remote_id, title_id) VALUES (?1, ?2, ?3)",
                        params![l.tracker, l.id, id],
                    )?;
                }
                _ => {}
            }
        }
    }
    Ok(m)
}

/// An imported title's progress isn't sent until the user sends it or reads further here.
/// Reading further ends the hold.
pub(crate) fn held(db: &Db, title_id: i64, local: u32) -> Result<bool, CoreError> {
    let hold: Option<i64> = db
        .conn
        .query_row(
            "SELECT progress FROM import_hold WHERE title_id = ?1",
            [title_id],
            |r| r.get(0),
        )
        .optional()?;
    match hold {
        Some(p) if local as i64 <= p => Ok(true),
        Some(_) => {
            db.conn
                .execute("DELETE FROM import_hold WHERE title_id = ?1", [title_id])?;
            Ok(false)
        }
        None => Ok(false),
    }
}

/// Imported tracker links whose entry is on the pulled list now: links them, as if by hand.
pub(crate) fn apply_links(db: &mut Db, tracker: Tracker) -> Result<bool, CoreError> {
    let found: Vec<(i64, i64)> = db
        .conn
        .prepare(
            "SELECT i.title_id, e.media_id FROM import_link i
             JOIN tracker_entry e ON e.tracker = i.tracker AND CAST(e.media_id AS TEXT) = i.remote_id
             JOIN library_entry l ON l.title_id = i.title_id
             WHERE i.tracker = ?1 AND e.title_id IS NULL AND e.removed = 0
                 AND NOT EXISTS (SELECT 1 FROM tracker_entry x WHERE x.title_id = i.title_id)",
        )?
        .query_map([tracker.key()], |r| Ok((r.get(0)?, r.get(1)?)))?
        .collect::<Result<_, _>>()?;
    for (title_id, media_id) in &found {
        let n = db.conn.execute(
            "UPDATE OR IGNORE tracker_entry SET title_id = ?3, last_synced_progress = NULL, match_state = ?4
             WHERE tracker = ?1 AND media_id = ?2 AND title_id IS NULL",
            params![tracker.key(), media_id, title_id, crate::matching::MANUAL],
        )?;
        if n == 0 {
            continue;
        }
        let Some(row) = sync::row_by_media(db, tracker, *media_id)? else {
            continue;
        };
        let status =
            TrackerStatus::from_anilist(&row.remote_status).unwrap_or(TrackerStatus::Reading);
        sync::set_status_folder(db, *title_id, status)?;
        sync::apply_progress(db, tracker, &row, *title_id)?;
    }
    // Done with: the tracker's own entry holds the link from here on.
    db.conn.execute(
        "DELETE FROM import_link WHERE tracker = ?1 AND title_id IN
             (SELECT title_id FROM tracker_entry WHERE tracker = ?1 AND title_id IS NOT NULL)",
        [tracker.key()],
    )?;
    Ok(!found.is_empty())
}

const NEED_SOURCE: &str =
    "SELECT t.id, t.name, t.source_id, t.source_key, COALESCE(s.name, '') FROM library_entry l
     JOIN title t ON t.id = l.title_id LEFT JOIN import_source s ON s.id = t.source_id
     WHERE t.source_id <> 'comicly.files'
       AND NOT EXISTS (SELECT 1 FROM installed_source i WHERE i.id = t.source_id)
     ORDER BY t.name COLLATE NOCASE";

fn need_source(db: &Db) -> Result<Vec<UnsourcedTitle>, CoreError> {
    let mut st = db.conn.prepare(NEED_SOURCE)?;
    let rows = st.query_map([], unsourced_row)?;
    Ok(rows.collect::<Result<_, _>>()?)
}

fn unsourced_row(r: &rusqlite::Row) -> rusqlite::Result<UnsourcedTitle> {
    Ok(UnsourcedTitle {
        title_id: r.get(0)?,
        name: r.get(1)?,
        source_id: r.get(2)?,
        key: r.get(3)?,
        from: r.get(4)?,
    })
}

/// Whether two lists of authors have someone in common; None when that can't be told (one is
/// empty, or they are in different scripts).
fn same_people(a: &[String], b: &[String]) -> Option<bool> {
    let names = |l: &[String]| -> Vec<String> {
        l.iter()
            .flat_map(|p| people(p))
            .map(|p| normalize(&p).replace(' ', ""))
            .filter(|p| !p.is_empty() && p.is_ascii())
            .collect()
    };
    let (a, b) = (names(a), names(b));
    if a.is_empty() || b.is_empty() {
        return None;
    }
    Some(a.iter().any(|x| b.iter().any(|y| similarity(x, y) >= 0.85)))
}

/// Imported titles the preferred tracker doesn't know, or is behind on.
fn waiting(db: &Db) -> Result<Vec<i64>, CoreError> {
    let held: Vec<i64> = db
        .conn
        .prepare(
            "SELECT h.title_id FROM import_hold h JOIN library_entry l ON l.title_id = h.title_id
             JOIN title t ON t.id = h.title_id JOIN installed_source s ON s.id = t.source_id
             ORDER BY t.name COLLATE NOCASE",
        )?
        .query_map([], |r| r.get(0))?
        .collect::<Result<_, _>>()?;
    let mut out = Vec::new();
    for id in held {
        let waits = match sync::row_by_title(db, id)? {
            Some((_, row)) => {
                !row.removed && sync::local_progress(db, id)?.unwrap_or(0) > row.progress
            }
            None => true,
        };
        if waits {
            out.push(id);
        }
    }
    Ok(out)
}

// ---- exported API -------------------------------------------------------------------------------

#[uniffi::export]
impl Core {
    /// Suggested name for a backup made by hand: "Comicly backup 2026-12-29.comicly".
    pub fn backup_file_name(&self) -> String {
        file_name("Comicly backup ", false)
    }

    /// Writes a backup to `path`: library, folders, reading, history, tracker links, source
    /// lists, sources and settings. No sign-ins, site cookies or downloads.
    pub fn create_backup(&self, path: String) -> Result<(), CoreError> {
        let bytes = self.backup_bytes()?.0;
        write_file(Path::new(&path), &bytes)
    }

    /// Before a new version of the app is installed: a backup in the app's data, next to those from before
    /// an import. The latest few stay.
    pub fn backup_before_update(&self) -> Result<(), CoreError> {
        self.backup_before("Before update ")
    }

    pub fn backup_settings(&self) -> Result<BackupSettings, CoreError> {
        let db = self.db.lock().unwrap();
        Ok(BackupSettings {
            automatic: db.get("backup_automatic")?.as_deref() != Some("0"),
            folder: db.get("backup_folder")?.filter(|f| !f.is_empty()),
            last_at: db.get("backup_last_at")?.and_then(|v| v.parse().ok()),
            last_error: db.get("backup_last_error")?,
        })
    }

    /// Changes `automatic` and `folder`; the rest is the core's.
    pub fn set_backup_settings(&self, settings: BackupSettings) -> Result<(), CoreError> {
        let db = self.db.lock().unwrap();
        let folder = settings.folder.filter(|f| !f.trim().is_empty());
        if folder != db.get("backup_folder")?.filter(|f| !f.is_empty()) {
            // The new folder gets a backup with the next check, changed or not.
            set(&db, "backup_last_hash", None)?;
            set(&db, "backup_last_error", None)?;
        }
        set(
            &db,
            "backup_automatic",
            Some(if settings.automatic { "1" } else { "0" }),
        )?;
        set(&db, "backup_folder", folder.as_deref())
    }

    /// The daily backup: writes one when automatic backups are on, none was written today and
    /// something changed since the last. Call it after the app starts and now and then while it
    /// runs. Returns the file, or None when there was nothing to do.
    pub fn automatic_backup(&self, default_folder: String) -> Result<Option<String>, CoreError> {
        let settings = self.backup_settings()?;
        if !settings.automatic {
            return Ok(None);
        }
        let dir = PathBuf::from(settings.folder.unwrap_or(default_folder));
        let last = self.db.lock().unwrap().get("backup_last_hash")?;
        let day = |t: i64| {
            chrono::DateTime::from_timestamp(t, 0)
                .map(|d| d.with_timezone(&chrono::Local).date_naive())
        };
        if last.is_some() && settings.last_at.and_then(day) == day(now()) {
            return Ok(None);
        }
        let (bytes, hash, empty) = self.backup_bytes()?;
        if empty || last.as_deref() == Some(&hash) {
            return Ok(None);
        }
        let path = dir.join(file_name(AUTOMATIC, false));
        let done = write_file(&path, &bytes);
        let db = self.db.lock().unwrap();
        match done {
            Ok(()) => {
                prune(&dir, AUTOMATIC, KEEP);
                set(&db, "backup_last_hash", Some(&hash))?;
                set(&db, "backup_last_at", Some(&now().to_string()))?;
                set(&db, "backup_last_error", None)?;
                Ok(Some(path.to_string_lossy().into_owned()))
            }
            Err(e) => {
                set(&db, "backup_last_error", Some(&e.to_string()))?;
                Err(e)
            }
        }
    }

    /// Reads a backup of any supported app and says what importing it would do. Changes nothing.
    pub fn read_backup(&self, path: String) -> Result<BackupSummary, CoreError> {
        let a = open(&path)?;
        let db = self.db.lock().unwrap();
        let library: Vec<&ArcTitle> = a.titles.iter().filter(|t| t.in_library).collect();
        let mut new_titles = 0;
        let mut on: HashMap<&str, u32> = HashMap::new();
        for t in &library {
            new_titles += db.in_library(&t.source, &t.key)?.is_none() as u32;
            *on.entry(&t.source).or_default() += 1;
        }
        let lists = new_lists(&db, &a)?;
        let mut s = BackupSummary {
            app: a.app,
            created_at: Some(a.created_at).filter(|t| *t > 0),
            titles: library.len() as u32,
            new_titles,
            folders: a.folders.iter().filter(|f| f.status.is_none()).count() as u32,
            read_chapters: library
                .iter()
                .map(|t| t.progress.iter().filter(|p| p.read).count() as u32)
                .sum(),
            sources_added: Vec::new(),
            sources_missing: Vec::new(),
            titles_to_match: 0,
            has_settings: !a.settings.is_empty(),
            source_lists_added: Vec::new(),
        };
        // Titles can be on sources the file doesn't list: uninstalled ones, or Aidoku's, which it has no names for.
        let mut unlisted: Vec<ArcSource> = on
            .keys()
            .filter(|id| !a.sources.iter().any(|s| s.id == **id))
            .map(|id| ArcSource {
                id: id.to_string(),
                ..ArcSource::default()
            })
            .collect();
        unlisted.sort_by(|x, y| x.id.cmp(&y.id));
        for src in a.sources.iter().chain(&unlisted) {
            if installed(&db, &src.id)? {
                continue;
            }
            let entry = db.list_entry(&src.id)?.map(|e| e.1.manifest.name);
            let titles = on.get(src.id.as_str()).copied().unwrap_or(0);
            // Aidoku says which lists its sources are from; they are looked up while importing.
            let from_new_list = a.app == BackupApp::Aidoku && !lists.is_empty();
            if src.package.is_some() || (titles > 0 && (entry.is_some() || from_new_list)) {
                s.sources_added.push(match entry {
                    _ if !src.name.is_empty() => src.name.clone(),
                    Some(name) => name,
                    None => src.id.clone(),
                });
            } else if titles > 0 {
                s.titles_to_match += titles;
                s.sources_missing.push(if src.name.is_empty() {
                    src.id.clone()
                } else {
                    src.name.clone()
                });
            }
        }
        s.source_lists_added = lists;
        Ok(s)
    }

    /// Imports a backup: see the module's rules above. Blocks, on the network too, and reports
    /// `Importing` while it searches the installed sources for titles that need one.
    /// `use_settings` also takes over a Comicly backup's settings. 🌐
    pub fn import_backup(
        &self,
        path: String,
        use_settings: bool,
    ) -> Result<ImportResult, CoreError> {
        let Ok(_one) = self.importing.busy.try_lock() else {
            return Err(err("Another import is still running."));
        };
        self.importing.cancel.store(false, Ordering::SeqCst);
        let a = open(&path)?;
        self.emit(CoreEvent::Importing {
            done: 0,
            total: 0,
            found: 0,
        });
        let before = self.library_count()?;
        self.backup_before(BEFORE_IMPORT)?;
        let mut problems = Vec::new();
        let (merged, lists) = {
            let mut db = self.db.lock().unwrap();
            let lists = if crate::sources_included() {
                new_lists(&db, &a)?
            } else {
                Vec::new()
            };
            let merged = merge(&mut db, &a)?;
            for l in &lists {
                db.add_source_list(l)?;
            }
            let tracker = crate::preferred::preferred(&db);
            apply_links(&mut db, tracker)?;
            (merged, !lists.is_empty())
        };
        if use_settings && !a.settings.is_empty() {
            self.take_settings(&a)?;
        }
        let sources_added = self.add_sources(&a, lists, use_settings, &mut problems)?;
        self.library_events();
        let ids: HashSet<i64> = merged.ids.iter().copied().collect();
        let matched = self.find_sources(Some(&ids), &mut problems)?;
        self.library_events();
        let cancelled = self.importing.cancel.load(Ordering::SeqCst);
        let added = self.library_count()?.saturating_sub(before);
        // The tracker's list may have links for the new titles, found by name.
        self.sync_ctl.request_match();
        let need_source = need_source(&self.db.lock().unwrap())?
            .into_iter()
            .filter(|t| ids.contains(&t.title_id))
            .collect();
        Ok(ImportResult {
            added,
            already_there: (merged.ids.len() as u32).saturating_sub(added),
            folders_added: merged.folders_added,
            chapters_read: merged.chapters_read,
            sources_added,
            matched,
            need_source,
            problems,
            cancelled,
        })
    }

    /// Stops the running import's search for sources. What's imported stays.
    pub fn cancel_import(&self) {
        self.importing.cancel.store(true, Ordering::SeqCst);
    }

    /// Library titles whose source isn't installed: imported ones that weren't found on another,
    /// and those of a source that was uninstalled.
    pub fn titles_without_source(&self) -> Result<Vec<UnsourcedTitle>, CoreError> {
        need_source(&self.db.lock().unwrap())
    }

    /// Searches the installed sources again for every title without one. Reports `Importing`.
    /// Returns how many were found. 🌐
    pub fn find_missing_sources(&self) -> Result<u32, CoreError> {
        let Ok(_one) = self.importing.busy.try_lock() else {
            return Err(err("An import is still running."));
        };
        self.importing.cancel.store(false, Ordering::SeqCst);
        let n = self.find_sources(None, &mut Vec::new())?;
        self.library_events();
        Ok(n)
    }

    /// Imported titles the preferred tracker doesn't have, or is behind on. Empty while signed out.
    pub fn imported_titles_to_send(&self) -> Result<Vec<UnsourcedTitle>, CoreError> {
        if self.signed_in(self.preferred()).is_err() {
            return Ok(Vec::new());
        }
        let db = self.db.lock().unwrap();
        let mut st = db
            .conn
            .prepare("SELECT id, name, source_id, source_key, '' FROM title WHERE id = ?1")?;
        waiting(&db)?
            .into_iter()
            .map(|id| Ok(st.query_row([id], unsourced_row)?))
            .collect()
    }

    /// Sends imported titles and their progress to the preferred tracker, by the usual rules: a
    /// title it doesn't have is added when its name is a confident match. Returns how many went;
    /// the others stay in `imported_titles_to_send`, for the user to pick their entry. 🌐
    pub fn send_imported_titles(&self) -> Result<u32, CoreError> {
        self.signed_in(self.preferred())?;
        let ids = waiting(&self.db.lock().unwrap())?;
        let mut sent = 0;
        for id in ids {
            let (linked, hold) = {
                let db = self.db.lock().unwrap();
                let hold: i64 = db.conn.query_row(
                    "SELECT progress FROM import_hold WHERE title_id = ?1",
                    [id],
                    |r| r.get(0),
                )?;
                db.conn
                    .execute("DELETE FROM import_hold WHERE title_id = ?1", [id])?;
                (sync::row_by_title(&db, id)?.is_some(), hold)
            };
            let went = if linked {
                self.sync_after_read(id);
                Ok(true)
            } else if self.link_added_title(id) {
                Ok(true)
            } else {
                self.track_added_now(id)
            };
            if matches!(went, Ok(true)) {
                sent += 1;
                continue;
            }
            // Several titles of that name, none, or no answer: it waits as before.
            self.db.lock().unwrap().conn.execute(
                "INSERT OR IGNORE INTO import_hold (title_id, progress) VALUES (?1, ?2)",
                params![id, hold],
            )?;
            went?;
        }
        self.emit(CoreEvent::TrackersChanged);
        Ok(sent)
    }
}

/// What is known of an imported title besides its name.
struct Facts {
    authors: Vec<String>,
    /// Highest chapter read.
    read_to: Option<u32>,
}

/// The source goes at least as far as was read (or gives no chapter numbers).
fn reaches(known: &Facts, chapters: &[crate::Chapter]) -> bool {
    let last = chapters
        .iter()
        .filter_map(|c| c.number)
        .fold(-1.0, f32::max);
    known
        .read_to
        .is_none_or(|read| last < 0.0 || last >= read as f32)
}

/// `title` is `name` itself or `name` with one of its authors in brackets, the way sites keep
/// series of one name apart. Other brackets ("Official Colored") are another edition.
fn named_with_author(name: &str, authors: &[String], title: &str) -> bool {
    if authors.is_empty() {
        return false;
    }
    let same = |t: &str| similarity(&normalize(t), &normalize(name)) >= 0.98;
    if same(title) {
        return true;
    }
    let Some((base, rest)) = title.trim_end().split_once('(') else {
        return false;
    };
    let Some(who) = rest.strip_suffix(')') else {
        return false;
    };
    same(base) && same_people(authors, &people(who)) == Some(true)
}

fn written_by(authors: &[String], d: &crate::MangaDetails) -> Option<bool> {
    let theirs: Vec<String> = d.authors.iter().chain(&d.artists).cloned().collect();
    same_people(authors, &theirs)
}

/// State of the running import.
#[derive(Default)]
pub(crate) struct Importing {
    busy: Mutex<()>,
    cancel: AtomicBool,
}

fn open(path: &str) -> Result<Archive, CoreError> {
    let bytes =
        std::fs::read(path).map_err(|e| err(format!("The file couldn't be opened: {e}")))?;
    parse(&bytes).map_err(CoreError::Backup)
}

fn new_lists(db: &Db, a: &Archive) -> Result<Vec<String>, CoreError> {
    let known = db.source_list_urls()?;
    let mut out: Vec<String> = Vec::new();
    for l in a.source_lists.iter().map(|l| l.trim()) {
        let web = url::Url::parse(l).is_ok_and(|u| matches!(u.scheme(), "https" | "http"));
        if web && !known.iter().any(|k| k == l) && !out.iter().any(|k| k == l) {
            out.push(l.to_string());
        }
    }
    Ok(out)
}

impl Core {
    /// A backup in the app's own data before something that changes a lot. Nothing for an empty library.
    pub(crate) fn backup_before(&self, prefix: &str) -> Result<(), CoreError> {
        if self.library_count()? > 0 {
            let dir = self.data_dir.join("backups");
            let path = dir.join(file_name(prefix, true));
            self.create_backup(path.to_string_lossy().into_owned())?;
            prune(&dir, prefix, KEEP_BEFORE_IMPORT);
        }
        Ok(())
    }

    /// (the file, a hash of what's in it, there is nothing worth keeping)
    fn backup_bytes(&self) -> Result<(Vec<u8>, String, bool), CoreError> {
        use sha2::{Digest, Sha256};
        let mut a = collect(&self.db.lock().unwrap())?;
        let mut h = Sha256::new();
        h.update(serde_json::to_vec(&a).map_err(|e| err(e.to_string()))?);
        for s in &a.sources {
            h.update(s.package.as_deref().unwrap_or_default());
        }
        let hash = h.finalize().iter().map(|b| format!("{b:02x}")).collect();
        let empty = a.titles.is_empty() && a.sources.is_empty() && a.source_lists.is_empty();
        a.created_at = now();
        Ok((write(&a).map_err(CoreError::Backup)?, hash, empty))
    }

    fn library_events(&self) {
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        self.emit(CoreEvent::HistoryChanged);
        self.emit(CoreEvent::TrackersChanged);
    }

    fn take_settings(&self, a: &Archive) -> Result<(), CoreError> {
        {
            let db = self.db.lock().unwrap();
            for (k, v) in a.settings.iter().filter(|(k, _)| is_portable(k)) {
                set(&db, k, Some(v))?;
            }
            if let Some(f) = &a.default_folder {
                let id: Option<i64> = db
                    .conn
                    .query_row(
                        "SELECT id FROM folder WHERE name = ?1 COLLATE NOCASE",
                        [f],
                        |r| r.get(0),
                    )
                    .optional()?;
                if let Some(id) = id {
                    set(&db, "default_folder_id", Some(&id.to_string()))?;
                }
            }
            // Read and written once more, so odd values from an edited file get in range.
            let s = db.settings()?;
            db.set_settings(&s)?;
        }
        self.emit(CoreEvent::SettingsChanged);
        Ok(())
    }

    /// Installs what the archive's titles read from: packages in the file, else from the lists.
    fn add_sources(
        &self,
        a: &Archive,
        lists_added: bool,
        use_settings: bool,
        problems: &mut Vec<String>,
    ) -> Result<Vec<String>, CoreError> {
        if lists_added {
            self.refresh_source_lists()?;
        }
        let needed: HashSet<&str> = a
            .titles
            .iter()
            .filter(|t| t.in_library)
            .map(|t| t.source.as_str())
            .collect();
        let mut added = Vec::new();
        let mut fresh = HashSet::new();
        // Without sources there is nothing to install: their titles come in and say they need one.
        for s in a.sources.iter().filter(|_| crate::sources_included()) {
            if installed(&self.db.lock().unwrap(), &s.id)? {
                continue;
            }
            let name = if s.name.is_empty() { &s.id } else { &s.name };
            let result = if let Some(p) = &s.package {
                self.install_from_backup(s, p)
            } else if needed.contains(s.id.as_str())
                && self.db.lock().unwrap().list_entry(&s.id)?.is_some()
            {
                self.install_source(s.id.clone())
            } else {
                continue;
            };
            match result {
                Ok(i) => {
                    added.push(i.name);
                    fresh.insert(s.id.as_str());
                }
                Err(e) => problems.push(format!("{name} couldn't be installed: {e}")),
            }
        }
        {
            let db = self.db.lock().unwrap();
            for (id, key, value) in &a.source_settings {
                if is_private(key) || !installed(&db, id)? {
                    continue;
                }
                if use_settings || fresh.contains(id.as_str()) {
                    db.set_source_default(id, key, Some(value))?;
                    self.loaded.lock().unwrap().remove(id);
                }
            }
        }
        if use_settings {
            let here: Vec<String> = self
                .installed_sources()?
                .into_iter()
                .map(|s| s.id)
                .collect();
            let mut order: Vec<String> = a
                .sources
                .iter()
                .map(|s| s.id.clone())
                .filter(|id| here.contains(id))
                .collect();
            order.extend(
                here.iter()
                    .filter(|id| !order.contains(id))
                    .cloned()
                    .collect::<Vec<_>>(),
            );
            if !order.is_empty() {
                self.reorder_sources(order)?;
            }
            if let Some(p) = a
                .sources
                .iter()
                .find(|s| s.preferred && here.contains(&s.id))
            {
                self.set_preferred_source(Some(p.id.clone()))?;
            }
        }
        Ok(added)
    }

    fn install_from_backup(
        &self,
        s: &ArcSource,
        package: &[u8],
    ) -> Result<crate::SourceInfo, CoreError> {
        let manifest = crate::source::read_package(package)?;
        if manifest.id != s.id {
            return Err(CoreError::InvalidPackage("it is another source".into()));
        }
        self.db.lock().unwrap().install(
            &manifest,
            s.icon_url.as_deref(),
            s.list_url.as_deref(),
            Some(package),
        )?;
        self.after_install(&s.id)
    }

    /// Moves titles without a source to one that has them: first a title of the same name in the
    /// library, then a confident match on each source, the one named like the old source first.
    fn find_sources(
        &self,
        only: Option<&HashSet<i64>>,
        problems: &mut Vec<String>,
    ) -> Result<u32, CoreError> {
        let mut titles = need_source(&self.db.lock().unwrap())?;
        titles.retain(|t| only.is_none_or(|o| o.contains(&t.title_id)));
        let sources = self.installed_sources()?;
        if titles.is_empty() || sources.is_empty() {
            return Ok(0);
        }
        let total = titles.len() as u32;
        let (next, done, found) = (AtomicUsize::new(0), AtomicU32::new(0), AtomicU32::new(0));
        let errors: HashMap<&str, AtomicU32> = sources
            .iter()
            .map(|s| (s.id.as_str(), AtomicU32::new(0)))
            .collect();
        let why: Mutex<HashMap<&str, String>> = Mutex::new(HashMap::new());
        // Two titles becoming one is a merge: one at a time.
        let moving = Mutex::new(());
        self.emit(CoreEvent::Importing {
            done: 0,
            total,
            found: 0,
        });
        let options = MigrateOptions {
            keep_read: true,
            keep_folders: true,
            delete_old_downloads: false,
        };
        let one = |t: &UnsourcedTitle| -> bool {
            let known = self.imported_facts(t.title_id);
            // Moves the title there when it is the same series.
            let take = |source: &str, key: &str| -> Result<bool, CoreError> {
                if !self.is_same_series(&known, source, key)? {
                    return Ok(false);
                }
                let _m = moving.lock().unwrap();
                self.migrate_fetched(t.title_id, source, key, options)?;
                Ok(true)
            };
            if let Some((source, key)) = self.same_name_in_library(&t.name) {
                if take(&source, &key).unwrap_or(false) {
                    return true;
                }
            }
            let from = normalize(&t.from);
            let mut order: Vec<_> = sources.iter().collect();
            order.sort_by_key(|s| similarity(&normalize(&s.name), &from) < 0.8);
            for s in order {
                let failed = &errors[s.id.as_str()];
                if self.importing.cancel.load(Ordering::SeqCst) {
                    return false;
                }
                if failed.load(Ordering::SeqCst) >= GIVE_UP_AFTER {
                    continue;
                }
                let hit = self
                    .migration_search(t.title_id, s.id.clone(), None)
                    .and_then(|found| {
                        let names = [normalize(&t.name)];
                        let best = pick(&names, &found, |c| &c.title, |c| &c.key);
                        if let Some(best) = best {
                            if take(&s.id, &best.key)? {
                                return Ok(true);
                            }
                        }
                        // Several of that name, or the author is part of it: "Citrus (Saburouta)".
                        let mut longest: Option<(usize, &str)> = None;
                        for c in found
                            .iter()
                            .filter(|c| best.is_none_or(|b| b.key != c.key))
                            .filter(|c| named_with_author(&t.name, &known.authors, &c.title))
                            .take(4)
                        {
                            let m = self.manga_with_chapters(s.id.clone(), c.key.clone())?;
                            let same = normalize(&c.title) != names[0]
                                || written_by(&known.authors, &m.details) == Some(true);
                            if same
                                && reaches(&known, &m.chapters)
                                && longest.is_none_or(|l| m.chapters.len() > l.0)
                            {
                                longest = Some((m.chapters.len(), &c.key));
                            }
                        }
                        let Some((_, key)) = longest else {
                            return Ok(false);
                        };
                        let _m = moving.lock().unwrap();
                        self.migrate_fetched(t.title_id, &s.id, key, options)?;
                        Ok(true)
                    });
                match hit {
                    Ok(true) => {
                        failed.store(0, Ordering::SeqCst);
                        return true;
                    }
                    Ok(false) => failed.store(0, Ordering::SeqCst),
                    Err(e) => {
                        if failed.fetch_add(1, Ordering::SeqCst) + 1 == GIVE_UP_AFTER {
                            let e = match e {
                                CoreError::Challenge(_) => "it asks for a browser check".into(),
                                e => e.to_string(),
                            };
                            why.lock().unwrap().insert(&s.id, e);
                        }
                    }
                }
            }
            false
        };
        std::thread::scope(|s| {
            for _ in 0..WORKERS {
                s.spawn(|| loop {
                    let Some(t) = titles.get(next.fetch_add(1, Ordering::SeqCst)) else {
                        return;
                    };
                    if self.importing.cancel.load(Ordering::SeqCst) {
                        return;
                    }
                    if one(t) {
                        found.fetch_add(1, Ordering::SeqCst);
                    }
                    let done = done.fetch_add(1, Ordering::SeqCst) + 1;
                    self.emit(CoreEvent::Importing {
                        done,
                        total,
                        found: found.load(Ordering::SeqCst),
                    });
                });
            }
        });
        let why = why.into_inner().unwrap();
        for s in &sources {
            if let Some(e) = why.get(s.id.as_str()) {
                problems.push(format!("{} couldn't be searched: {e}", s.name));
            }
        }
        Ok(found.into_inner())
    }

    fn imported_facts(&self, title_id: i64) -> Facts {
        let db = self.db.lock().unwrap();
        let authors: Option<String> = db
            .conn
            .query_row(
                "SELECT names FROM import_author WHERE title_id = ?1",
                [title_id],
                |r| r.get(0),
            )
            .ok();
        Facts {
            authors: authors.iter().flat_map(|a| people(a)).collect(),
            read_to: sync::local_progress(&db, title_id).ok().flatten(),
        }
    }

    /// Two series can share a name. Fetches the one found and says no when its author is someone
    /// else, or when it doesn't go as far as was read.
    fn is_same_series(&self, known: &Facts, source: &str, key: &str) -> Result<bool, CoreError> {
        let m = self.manga_with_chapters(source.to_string(), key.to_string())?;
        if written_by(&known.authors, &m.details) == Some(false) {
            return Ok(false);
        }
        Ok(reaches(known, &m.chapters))
    }

    /// A library title with this very name on an installed source.
    fn same_name_in_library(&self, name: &str) -> Option<(String, String)> {
        let name = normalize(name);
        let db = self.db.lock().unwrap();
        let mut st = db
            .conn
            .prepare(
                "SELECT t.name, t.source_id, t.source_key FROM library_entry l
                 JOIN title t ON t.id = l.title_id JOIN installed_source s ON s.id = t.source_id",
            )
            .ok()?;
        let rows = st
            .query_map([], |r| Ok((r.get::<_, String>(0)?, r.get(1)?, r.get(2)?)))
            .ok()?;
        let mut rows = rows.flatten();
        rows.find(|r| !name.is_empty() && normalize(&r.0) == name)
            .map(|r| (r.1, r.2))
    }
}

#[cfg(all(test, feature = "sources"))]
mod tests {
    use super::*;
    use crate::backup_formats::tests::mihon_file;
    use crate::source::demo::MAIN_ID;

    struct Dir(tempfile::TempDir);
    impl Dir {
        fn new() -> Self {
            Dir(tempfile::tempdir().unwrap())
        }
        fn file(&self, name: &str) -> String {
            self.0.path().join(name).to_string_lossy().into_owned()
        }
    }

    fn find(core: &Core, q: &str) -> crate::MangaSummary {
        core.browse(MAIN_ID.into(), None, Some(q.into()), Vec::new(), 1)
            .unwrap()
            .items[0]
            .clone()
    }

    /// A library with a title in a folder, three chapters read, history and a setting.
    fn used() -> (std::sync::Arc<Core>, String) {
        let core = Core::in_memory().unwrap();
        let t = find(&core, "crimson");
        let f = core.create_folder("Favourites".into()).unwrap();
        core.add_to_library(MAIN_ID.into(), t.key.clone(), vec![f.id])
            .unwrap();
        let ch = core
            .manga_with_chapters(MAIN_ID.into(), t.key.clone())
            .unwrap()
            .chapters;
        let read = ch.iter().rev().take(3).map(|c| c.key.clone()).collect();
        core.mark_read(MAIN_ID.into(), t.key.clone(), read, true)
            .unwrap();
        core.record_opened(MAIN_ID.into(), t.key.clone()).unwrap();
        let mut s = core.settings().unwrap();
        s.true_black = true;
        s.default_folder_id = Some(f.id);
        core.set_settings(s).unwrap();
        (core, t.key)
    }

    #[test]
    fn a_backup_brings_a_library_back() {
        let dir = Dir::new();
        let (old, key) = used();
        {
            let db = old.db.lock().unwrap();
            db.set_source_default(MAIN_ID, "server", Some("b")).unwrap();
            db.set_source_default(MAIN_ID, "loginPassword", Some("hunter2"))
                .unwrap();
            set(&db, "tracker_account_anilist", Some("someone")).unwrap();
        }
        let path = dir.file("a.comicly");
        old.create_backup(path.clone()).unwrap();
        let a = open(&path).unwrap();
        assert_eq!(a.source_settings.len(), 1);
        assert!(!a.settings.contains_key("tracker_account_anilist"));

        let new = Core::in_memory().unwrap();
        let s = new.read_backup(path.clone()).unwrap();
        assert_eq!((s.app, s.titles, s.new_titles), (BackupApp::Comicly, 1, 1));
        assert_eq!((s.folders, s.read_chapters, s.has_settings), (1, 3, true));
        assert_eq!(new.library_count().unwrap(), 0, "a preview changes nothing");
        let r = new.import_backup(path.clone(), true).unwrap();
        assert_eq!((r.added, r.already_there, r.chapters_read), (1, 0, 3));
        assert_eq!((r.folders_added, r.need_source.len()), (1, 0));
        let read = |c: &Core| {
            c.chapter_progress(MAIN_ID.into(), key.clone())
                .unwrap()
                .iter()
                .filter(|p| p.read)
                .count()
        };
        assert_eq!(read(&new), 3);
        assert_eq!(new.history(10, 0).unwrap().len(), 1);
        let settings = new.settings().unwrap();
        assert!(settings.true_black);
        let folder = new
            .folders()
            .unwrap()
            .into_iter()
            .find(|f| f.name == "Favourites")
            .unwrap();
        assert_eq!(settings.default_folder_id, Some(folder.id));
        assert_eq!(folder.title_count, 1);

        // Once more: nothing doubles. Reading done here since stays.
        let more = new
            .stored_chapters(MAIN_ID.into(), key.clone())
            .unwrap()
            .into_iter()
            .map(|c| c.key)
            .collect();
        new.mark_read(MAIN_ID.into(), key.clone(), more, true)
            .unwrap();
        let all = read(&new);
        let r = new.import_backup(path, false).unwrap();
        assert_eq!((r.added, r.already_there, r.chapters_read), (0, 1, 0));
        assert_eq!(read(&new), all);
        // A backup was written before this one, as the library wasn't empty.
        let kept = std::fs::read_dir(new.data_dir.join("backups"))
            .unwrap()
            .count();
        assert_eq!(kept, 1);
    }

    /// A library keeps the titles of a source that was uninstalled; its backup has no source for them.
    #[test]
    fn the_preview_counts_titles_whose_source_the_file_does_not_list() {
        let dir = Dir::new();
        let (old, _) = used();
        old.db
            .lock()
            .unwrap()
            .conn
            .execute("UPDATE title SET source_id = 'gone.source'", [])
            .unwrap();
        let path = dir.file("a.comicly");
        old.create_backup(path.clone()).unwrap();
        assert!(!open(&path)
            .unwrap()
            .sources
            .iter()
            .any(|s| s.id == "gone.source"));
        let new = Core::in_memory().unwrap();
        let s = new.read_backup(path.clone()).unwrap();
        assert_eq!(
            (s.titles_to_match, s.sources_missing),
            (1, vec!["gone.source".to_string()])
        );
        let r = new.import_backup(path, false).unwrap();
        assert_eq!(r.matched as usize + r.need_source.len(), 1);
    }

    #[test]
    fn a_title_from_another_app_moves_to_an_installed_source() {
        let dir = Dir::new();
        let core = Core::in_memory().unwrap();
        let t = find(&core, "crimson");
        let path = dir.file("m.tachibk");
        std::fs::write(&path, mihon_file(&t.title)).unwrap();
        let s = core.read_backup(path.clone()).unwrap();
        assert_eq!((s.app, s.titles_to_match), (BackupApp::Mihon, 1));
        assert_eq!(s.sources_missing, ["MangaSite"]);
        let r = core.import_backup(path.clone(), false).unwrap();
        assert_eq!((r.added, r.matched, r.need_source.len()), (1, 1, 0));
        let lib = core.library(None).unwrap();
        assert_eq!((lib.len(), lib[0].source_id.as_str()), (1, MAIN_ID));
        assert!(!lib[0].needs_source);
        assert_eq!(core.title_folders(lib[0].title_id).unwrap().len(), 1);
        // Chapter 1 has the same number there.
        let read = core
            .chapter_progress(MAIN_ID.into(), t.key.clone())
            .unwrap()
            .iter()
            .filter(|p| p.read)
            .count();
        assert!(read >= 1);
        // The same file again finds its title in the library instead of adding a second one.
        let r = core.import_backup(path, false).unwrap();
        assert_eq!((r.added, r.already_there), (0, 1));
        assert_eq!(core.library_count().unwrap(), 1);
        let history = core.history(10, 0).unwrap();
        assert_eq!(history.len(), 1);
        assert_eq!(history[0].title_id, lib[0].title_id);
    }

    #[test]
    fn an_unknown_title_stays_and_says_it_needs_a_source() {
        let dir = Dir::new();
        let core = Core::in_memory().unwrap();
        let path = dir.file("m.tachibk");
        std::fs::write(&path, mihon_file("Nobody Has This Title")).unwrap();
        let r = core.import_backup(path.clone(), false).unwrap();
        assert_eq!((r.added, r.matched), (1, 0));
        assert_eq!(r.need_source[0].from, "MangaSite");
        let lib = core.library(None).unwrap();
        assert!(lib[0].needs_source);
        assert_eq!(lib[0].unread_count, 1);
        assert_eq!(core.titles_without_source().unwrap().len(), 1);
        // By hand, with "Change source".
        let to = find(&core, "golden");
        core.migrate_title(
            lib[0].title_id,
            MAIN_ID.into(),
            to.key,
            MigrateOptions {
                keep_read: true,
                keep_folders: true,
                delete_old_downloads: false,
            },
        )
        .unwrap();
        assert!(core.titles_without_source().unwrap().is_empty());
        // It survives a Comicly backup, name of its old source and all.
        let b = dir.file("b.comicly");
        let other = Core::in_memory().unwrap();
        other.import_backup(path, false).unwrap();
        other.create_backup(b.clone()).unwrap();
        let third = Core::in_memory().unwrap();
        let r = third.import_backup(b, false).unwrap();
        assert_eq!(r.need_source[0].from, "MangaSite");
    }

    #[test]
    fn the_tracker_hears_nothing_until_asked() {
        let dir = Dir::new();
        let core = Core::in_memory().unwrap();
        let t = find(&core, "crimson");
        let entry = |progress: i64| {
            let db = core.db.lock().unwrap();
            db.conn
                .execute(
                    "INSERT INTO tracker_entry (tracker, media_id, entry_id, title, remote_status, progress)
                     VALUES ('anilist', 30013, 1, 'Something else entirely', 'PAUSED', ?1)",
                    [progress],
                )
                .unwrap();
        };
        entry(0);
        let queued = || core.sync_queue(None).unwrap().len();
        let path = dir.file("m.tachibk");
        std::fs::write(&path, mihon_file(&t.title)).unwrap();
        core.import_backup(path, false).unwrap();
        // Linked by the id in the backup, not by name, with the tracker's status.
        let lib = core.library(None).unwrap();
        assert!(lib[0].tracked);
        let on_hold = core
            .folders()
            .unwrap()
            .into_iter()
            .find(|f| f.name == "On Hold")
            .unwrap();
        assert!(core
            .title_folders(lib[0].title_id)
            .unwrap()
            .contains(&on_hold.id));
        assert_eq!(queued(), 0);
        // Opening the title or reading something again below the imported chapter: still nothing.
        core.sync_after_chapters(lib[0].title_id);
        core.sync_after_read(lib[0].title_id);
        assert_eq!(queued(), 0);
        assert_eq!(waiting(&core.db.lock().unwrap()).unwrap().len(), 1);
        // Reading further is reading: it goes out.
        let ch = core.stored_chapters(MAIN_ID.into(), t.key.clone()).unwrap();
        core.mark_read(MAIN_ID.into(), t.key, vec![ch[0].key.clone()], true)
            .unwrap();
        assert_eq!(queued(), 1);
        assert!(waiting(&core.db.lock().unwrap()).unwrap().is_empty());
    }

    #[test]
    fn a_daily_backup_only_when_something_changed() {
        let dir = Dir::new();
        let folder = dir.file("auto");
        let (core, key) = used();
        for day in 1..=9 {
            std::fs::create_dir_all(&folder).unwrap();
            std::fs::write(
                Path::new(&folder).join(format!("{AUTOMATIC}2020-01-0{day}.comicly")),
                "old",
            )
            .unwrap();
        }
        std::fs::write(Path::new(&folder).join("mine.comicly"), "mine").unwrap();
        let first = core.automatic_backup(folder.clone()).unwrap().unwrap();
        assert!(open(&first).is_ok());
        assert_eq!(std::fs::read_dir(&folder).unwrap().count(), KEEP + 1);
        assert!(core.automatic_backup(folder.clone()).unwrap().is_none());
        // Another day, nothing changed; then something did.
        let yesterday = |c: &Core| {
            let db = c.db.lock().unwrap();
            set(&db, "backup_last_at", Some(&(now() - 86_400).to_string())).unwrap();
        };
        yesterday(&core);
        assert!(core.automatic_backup(folder.clone()).unwrap().is_none());
        core.mark_read(MAIN_ID.into(), key, vec!["x".into()], true)
            .unwrap();
        assert!(core.automatic_backup(folder.clone()).unwrap().is_some());
        // A folder that can't be written is told, not swallowed.
        let mut s = core.backup_settings().unwrap();
        s.folder = Some(dir.file("auto/mine.comicly"));
        core.set_backup_settings(s.clone()).unwrap();
        assert!(core.automatic_backup(folder.clone()).is_err());
        assert!(core.backup_settings().unwrap().last_error.is_some());
        s.automatic = false;
        core.set_backup_settings(s).unwrap();
        assert!(core.automatic_backup(folder).unwrap().is_none());
        // Nothing to keep, no file.
        let empty = Db::open_in_memory().unwrap();
        assert!(collect(&empty).unwrap().titles.is_empty());
    }

    #[test]
    fn a_bad_file_changes_nothing() {
        let dir = Dir::new();
        let core = Core::in_memory().unwrap();
        let path = dir.file("x.comicly");
        std::fs::write(&path, b"not a backup").unwrap();
        assert!(core.read_backup(path.clone()).is_err());
        assert!(core.import_backup(path, false).is_err());
        assert!(core.read_backup(dir.file("missing")).is_err());
        assert_eq!(core.library_count().unwrap(), 0);
    }

    #[test]
    fn two_series_of_one_name_are_told_apart() {
        let v = |l: &[&str]| l.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        assert_eq!(
            same_people(&v(&["Saburouta"]), &v(&["Saburo Uta"])),
            Some(true)
        );
        assert_eq!(
            same_people(&v(&["Oda Eiichiro"]), &v(&["Eiichirou Oda"])),
            Some(true)
        );
        assert_eq!(same_people(&v(&["Saburouta"]), &v(&["Ayuko"])), Some(false));
        assert_eq!(same_people(&v(&["Unknown"]), &v(&["Ayuko"])), None);
        assert_eq!(same_people(&v(&["サブロウタ"]), &v(&["Saburouta"])), None);

        let by = v(&["Saburouta"]);
        for (title, same) in [
            ("Citrus", true),
            ("Citrus (Saburo Uta)", true),
            ("citrus (SABUROUTA) ", true),
            ("Citrus (Ayuko)", false),
            ("Citrus (Official Colored)", false),
            ("Citrus Plus (Saburouta)", false),
            ("Citrus Comic Anthology", false),
        ] {
            assert_eq!(named_with_author("Citrus", &by, title), same, "{title}");
        }
        assert!(!named_with_author("Citrus", &[], "Citrus (Saburouta)"));

        let core = Core::in_memory().unwrap();
        let t = find(&core, "crimson");
        let d = core.manga_details(MAIN_ID.into(), t.key.clone()).unwrap();
        let chapters = core.chapters(MAIN_ID.into(), t.key.clone()).unwrap().len() as u32;
        let same = |authors: &[&str], read_to| {
            let known = Facts {
                authors: v(authors),
                read_to,
            };
            core.is_same_series(&known, MAIN_ID, &t.key).unwrap()
        };
        assert!(same(&[], None));
        assert!(same(&[&d.authors[0]], Some(1)));
        assert!(!same(&["Somebody Else"], Some(1)));
        assert!(!same(&[], Some(chapters + 40)));
    }
}
