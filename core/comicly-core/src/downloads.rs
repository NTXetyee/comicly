//! M2 downloads: the queue, a background worker and the files on disk.
//!
//! Layout: `<download_dir>/<source>/<fnv(manga key)>/<fnv(chapter key)>/` with `0001.jpg …` and a
//! `manifest.json` (page order, text pages, captions). A chapter is written to a `.tmp` folder
//! first and renamed when every page is there, so a half-written chapter never counts.

use crate::db::Db;
use crate::db_m1::now;
use crate::{http, Chapter, Core, CoreError, CoreEvent, Page};
use rusqlite::{params, OptionalExtension};
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Condvar, Mutex, Weak};
use std::time::{Duration, Instant};

/// State of a queued chapter.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum DownloadState {
    Queued,
    Downloading,
    Paused,
    Failed,
    /// Downloaded, readable offline, waiting for its turn (or for the device) to be upscaled.
    WaitingToUpscale,
    /// Being upscaled now; `pages_done` counts upscaled pages.
    Upscaling,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct DownloadItem {
    pub id: i64,
    pub source_id: String,
    pub manga_key: String,
    /// Title name, for the queue page.
    pub title: String,
    pub chapter: Chapter,
    pub state: DownloadState,
    pub pages_done: u32,
    pub page_count: Option<u32>,
    pub error: Option<String>,
    /// Scale "Download upscaled" bakes this chapter at; 0 for a plain download.
    pub upscale: u32,
}

/// Worker coordination: wake-ups, pause, and what is downloading right now.
#[derive(Default)]
pub struct Ctl {
    pub(crate) state: Mutex<CtlState>,
    pub(crate) wake: Condvar,
}

#[derive(Default)]
pub(crate) struct CtlState {
    pub(crate) paused: bool,
    /// (download id, pages done, page count) of the item being downloaded.
    pub(crate) current: Option<(i64, u32, Option<u32>)>,
    /// Set by cancel_download for the current item.
    cancel: bool,
    pub(crate) stop: bool,
    /// (download id, pages upscaled, page count) of the chapter being baked.
    pub(crate) baking: Option<(i64, u32, Option<u32>)>,
    /// Set by cancel_download / delete_downloads for the chapter being baked.
    pub(crate) bake_cancel: bool,
    /// From the platform (`set_power_state`).
    pub(crate) on_battery: bool,
    pub(crate) battery_saver: bool,
}

#[derive(Serialize, Deserialize)]
pub(crate) struct Manifest {
    pub(crate) pages: Vec<ManifestPage>,
}

#[derive(Serialize, Deserialize)]
pub(crate) struct ManifestPage {
    pub(crate) file: Option<String>,
    pub(crate) text: Option<String>,
    pub(crate) description: Option<String>,
}

/// FNV-1a 64: a stable, short folder name for arbitrary keys.
pub(crate) fn fnv(s: &str) -> String {
    let mut h: u64 = 0xcbf29ce484222325;
    for b in s.as_bytes() {
        h ^= *b as u64;
        h = h.wrapping_mul(0x100000001b3);
    }
    format!("{h:016x}")
}

fn safe(s: &str) -> String {
    s.chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || c == '.' || c == '-' {
                c
            } else {
                '_'
            }
        })
        .collect()
}

fn ext_for(content_type: Option<&str>, url: &str) -> &'static str {
    let ct = content_type.unwrap_or("").to_ascii_lowercase();
    let u = url.to_ascii_lowercase();
    let u = u.split(['?', '#']).next().unwrap_or("");
    if ct.contains("png") || u.ends_with(".png") {
        "png"
    } else if ct.contains("webp") || u.ends_with(".webp") {
        "webp"
    } else if ct.contains("gif") || u.ends_with(".gif") {
        "gif"
    } else if ct.contains("avif") || u.ends_with(".avif") {
        "avif"
    } else {
        "jpg"
    }
}

pub(crate) fn file_url(path: &Path) -> String {
    url::Url::from_file_path(path)
        .map(|u| u.to_string())
        .unwrap_or_else(|_| format!("file://{}", path.display()))
}

pub(crate) fn dir_size(p: &Path) -> u64 {
    std::fs::read_dir(p)
        .map(|rd| {
            rd.flatten()
                .map(|e| match e.metadata() {
                    Ok(m) if m.is_dir() => dir_size(&e.path()),
                    Ok(m) => m.len(),
                    Err(_) => 0,
                })
                .sum()
        })
        .unwrap_or(0)
}

/// (id, title_id, chapter_key, state, page_count, error, upscale)
pub(crate) type QueueRow = (i64, i64, String, String, Option<u32>, Option<String>, u32);

// ---- storage ------------------------------------------------------------------------------------

impl Db {
    /// Makes sure the chapter row exists (enqueueing a chapter that was never stored).
    pub(crate) fn ensure_chapter(&self, title_id: i64, c: &Chapter) -> Result<(), CoreError> {
        self.conn.execute(
            "INSERT OR IGNORE INTO chapter (title_id, key, sort, name, number, volume, date_uploaded,
                 scanlators, lang, url, thumbnail, locked)
             VALUES (?1, ?2, 1000000, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
            params![
                title_id,
                c.key,
                c.title,
                c.number,
                c.volume,
                c.date_uploaded,
                c.scanlators.join("\n"),
                c.lang,
                c.url,
                c.thumbnail,
                c.locked as i64
            ],
        )?;
        Ok(())
    }

    pub(crate) fn chapter_row(
        &self,
        title_id: i64,
        key: &str,
    ) -> Result<Option<Chapter>, CoreError> {
        Ok(self
            .stored_chapters(title_id)?
            .into_iter()
            .find(|c| c.key == key))
    }

    pub fn downloaded_path(
        &self,
        title_id: i64,
        chapter_key: &str,
    ) -> Result<Option<PathBuf>, CoreError> {
        Ok(self
            .conn
            .query_row(
                "SELECT path FROM downloaded WHERE title_id = ?1 AND chapter_key = ?2",
                params![title_id, chapter_key],
                |r| r.get::<_, String>(0),
            )
            .optional()?
            .map(PathBuf::from))
    }

    pub(crate) fn queue_rows(&self) -> Result<Vec<QueueRow>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT id, title_id, chapter_key, state, page_count, error, upscale FROM download
             ORDER BY state = 'failed', sort, id",
        )?;
        let rows = st.query_map([], |r| {
            Ok((
                r.get(0)?,
                r.get(1)?,
                r.get(2)?,
                r.get(3)?,
                r.get(4)?,
                r.get(5)?,
                r.get(6)?,
            ))
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    pub(crate) fn title_keys(&self, title_id: i64) -> Result<(String, String, String), CoreError> {
        Ok(self.conn.query_row(
            "SELECT source_id, source_key, name FROM title WHERE id = ?1",
            [title_id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )?)
    }
}

// ---- API ------------------------------------------------------------------------------------------

/// Deletes every downloaded chapter of the library in `data_dir` from the disk, in whichever folders
/// they are; for uninstalling. Only chapter folders Comicly made go, and the folders above them once
/// they are empty, never the picked folder itself. No `Core` may be open on that library: opening one
/// would go on with its queue. Without a library there is nothing to do.
#[uniffi::export]
pub fn remove_all_downloads(data_dir: String) -> Result<(), CoreError> {
    let data = PathBuf::from(data_dir);
    if !data.join("comicly.db").exists() {
        return Ok(());
    }
    let db = Db::open(&data.join("comicly.db"))?;
    let mut chapters: Vec<PathBuf> = db
        .conn
        .prepare("SELECT path FROM downloaded")?
        .query_map([], |r| r.get::<_, String>(0).map(PathBuf::from))?
        .collect::<Result<_, _>>()?;
    // Half-written chapters, had the app been ended while it was downloading.
    let root = root_of(&db, &data)?;
    for (_, title, key, ..) in db.queue_rows()? {
        let (source, manga, _) = db.title_keys(title)?;
        chapters.push(chapter_dir(&root, &source, &manga, &key).with_extension("tmp"));
    }
    let mut failed = None;
    for dir in &chapters {
        // <source>/<16 hex digits>/<16 hex digits>, whatever the database says.
        let ours = |p: Option<&Path>| {
            p.and_then(Path::file_stem)
                .and_then(|n| n.to_str())
                .is_some_and(|n| n.len() == 16 && n.bytes().all(|b| b.is_ascii_hexdigit()))
        };
        if !ours(Some(dir)) || !ours(dir.parent()) {
            continue;
        }
        if dir.exists() {
            if let Err(e) = std::fs::remove_dir_all(dir) {
                failed = Some(format!("{}: {e}", dir.display()));
                continue; // The others still go.
            }
        }
        // Fails for a folder that still holds something, which is meant to stay.
        for up in dir.ancestors().skip(1).take(2) {
            let _ = std::fs::remove_dir(up);
        }
    }
    match failed {
        Some(why) => Err(CoreError::Database(why)),
        None => Ok(()),
    }
}

/// Deletes a half-written chapter, and its title's and source's folders when nothing else is in them.
fn drop_partial(tmp: &Path) {
    let _ = std::fs::remove_dir_all(tmp);
    for up in tmp.ancestors().skip(1).take(2) {
        // Fails for a folder that still holds something, which is meant to stay.
        let _ = std::fs::remove_dir(up);
    }
}

fn root_of(db: &Db, data_dir: &Path) -> Result<PathBuf, CoreError> {
    Ok(match db.get("download_dir")? {
        Some(p) if !p.is_empty() => PathBuf::from(p),
        _ => data_dir.join("downloads"),
    })
}

fn chapter_dir(root: &Path, source_id: &str, manga_key: &str, chapter_key: &str) -> PathBuf {
    root.join(safe(source_id))
        .join(fnv(manga_key))
        .join(fnv(chapter_key))
}

#[uniffi::export]
impl Core {
    /// Folder new downloads go to. Default: `<data_dir>/downloads`.
    pub fn download_dir(&self) -> Result<String, CoreError> {
        Ok(self.download_root()?.to_string_lossy().into_owned())
    }

    /// Sets the download folder (absolute path; created if missing). Existing downloads stay
    /// where they are and keep working.
    pub fn set_download_dir(&self, path: String) -> Result<(), CoreError> {
        let p = PathBuf::from(&path);
        if !p.is_absolute() {
            return Err(CoreError::Database(format!("not an absolute path: {path}")));
        }
        std::fs::create_dir_all(&p).map_err(|e| CoreError::Database(format!("{path}: {e}")))?;
        let db = self.db.lock().unwrap();
        db.conn.execute(
            "INSERT INTO setting (key, value) VALUES ('download_dir', ?1)
             ON CONFLICT (key) DO UPDATE SET value = excluded.value",
            [path],
        )?;
        Ok(())
    }

    /// Queues chapters of a title. Chapters already queued or downloaded are skipped. Call after
    /// `manga_details` (the title must be known).
    pub fn enqueue_downloads(
        &self,
        source_id: String,
        manga_key: String,
        chapters: Vec<Chapter>,
    ) -> Result<(), CoreError> {
        {
            let db = self.db.lock().unwrap();
            let id = db
                .title_id(&source_id, &manga_key)?
                .ok_or(CoreError::TitleNotFound)?;
            for c in &chapters {
                if db.downloaded_path(id, &c.key)?.is_some() {
                    continue;
                }
                db.ensure_chapter(id, c)?;
                db.conn.execute(
                    "INSERT OR IGNORE INTO download (title_id, chapter_key, state, sort, added_at)
                     VALUES (?1, ?2, 'queued', (SELECT COALESCE(MAX(sort), 0) + 1 FROM download), ?3)",
                    params![id, c.key, now()],
                )?;
            }
        }
        self.emit(CoreEvent::DownloadsChanged);
        self.downloads_ctl.wake.notify_all();
        Ok(())
    }

    /// The queue in order (the item downloading first), then failed items.
    pub fn downloads(&self) -> Result<Vec<DownloadItem>, CoreError> {
        let (paused, current, baking) = {
            let s = self.downloads_ctl.state.lock().unwrap();
            (s.paused, s.current, s.baking)
        };
        let db = self.db.lock().unwrap();
        let mut out = Vec::new();
        for (id, title_id, key, state, page_count, error, upscale) in db.queue_rows()? {
            let (source_id, manga_key, title) = db.title_keys(title_id)?;
            let Some(chapter) = db.chapter_row(title_id, &key)? else {
                continue;
            };
            let cur = current
                .filter(|c| c.0 == id)
                .or(baking.filter(|c| c.0 == id));
            let state = if state == "failed" {
                DownloadState::Failed
            } else if state == "bake" {
                if cur.is_some() {
                    DownloadState::Upscaling
                } else if paused {
                    DownloadState::Paused
                } else {
                    DownloadState::WaitingToUpscale
                }
            } else if cur.is_some() {
                DownloadState::Downloading
            } else if paused {
                DownloadState::Paused
            } else {
                DownloadState::Queued
            };
            out.push(DownloadItem {
                id,
                source_id,
                manga_key,
                title,
                chapter,
                state,
                pages_done: cur.map(|c| c.1).unwrap_or(0),
                page_count: cur.and_then(|c| c.2).or(page_count),
                error,
                upscale,
            });
        }
        out.sort_by_key(|i| {
            !matches!(
                i.state,
                DownloadState::Downloading | DownloadState::Upscaling
            )
        });
        Ok(out)
    }

    /// Pauses the queue (persists across restarts). The chapter in progress stops and stays queued.
    pub fn pause_downloads(&self) -> Result<(), CoreError> {
        self.set_paused(true)
    }

    pub fn resume_downloads(&self) -> Result<(), CoreError> {
        self.set_paused(false)
    }

    /// Removes an item from the queue; a chapter in progress stops and its partial files go.
    pub fn cancel_download(&self, id: i64) -> Result<(), CoreError> {
        {
            let mut s = self.downloads_ctl.state.lock().unwrap();
            if s.current.is_some_and(|c| c.0 == id) {
                s.cancel = true;
            }
            if s.baking.is_some_and(|c| c.0 == id) {
                s.bake_cancel = true;
            }
        }
        self.db
            .lock()
            .unwrap()
            .conn
            .execute("DELETE FROM download WHERE id = ?1", [id])?;
        self.emit(CoreEvent::DownloadsChanged);
        Ok(())
    }

    /// Empties the queue: the chapter downloading stops and its partial files go; downloaded
    /// chapters stay (L11 "Cancel all", W34).
    pub fn cancel_all_downloads(&self) -> Result<(), CoreError> {
        {
            let mut s = self.downloads_ctl.state.lock().unwrap();
            if s.current.is_some() {
                s.cancel = true;
            }
            if s.baking.is_some() {
                s.bake_cancel = true;
            }
        }
        self.db
            .lock()
            .unwrap()
            .conn
            .execute("DELETE FROM download", [])?;
        self.emit(CoreEvent::DownloadsChanged);
        Ok(())
    }

    /// Puts a failed item back in the queue (an upscaled download that's already downloaded goes
    /// back to waiting to be upscaled).
    pub fn retry_download(&self, id: i64) -> Result<(), CoreError> {
        self.db.lock().unwrap().conn.execute(
            "UPDATE download SET error = NULL,
                 state = CASE WHEN upscale > 0 AND EXISTS (SELECT 1 FROM downloaded d
                     WHERE d.title_id = download.title_id AND d.chapter_key = download.chapter_key)
                 THEN 'bake' ELSE 'queued' END
             WHERE id = ?1",
            [id],
        )?;
        self.emit(CoreEvent::DownloadsChanged);
        self.downloads_ctl.wake.notify_all();
        Ok(())
    }

    /// Moves a queued item to `to_index` (0-based) in the queue.
    pub fn move_download(&self, id: i64, to_index: u32) -> Result<(), CoreError> {
        {
            let mut db = self.db.lock().unwrap();
            let mut ids: Vec<i64> = db
                .queue_rows()?
                .into_iter()
                .filter(|r| r.3 != "failed")
                .map(|r| r.0)
                .collect();
            let Some(from) = ids.iter().position(|i| *i == id) else {
                return Ok(());
            };
            let item = ids.remove(from);
            ids.insert((to_index as usize).min(ids.len()), item);
            let tx = db.conn.transaction()?;
            for (i, d) in ids.iter().enumerate() {
                tx.execute(
                    "UPDATE download SET sort = ?1 WHERE id = ?2",
                    params![i as i64, d],
                )?;
            }
            tx.commit()?;
        }
        self.emit(CoreEvent::DownloadsChanged);
        Ok(())
    }

    /// Keys of a title's fully downloaded chapters.
    pub fn downloaded_chapters(
        &self,
        source_id: String,
        manga_key: String,
    ) -> Result<Vec<String>, CoreError> {
        let db = self.db.lock().unwrap();
        let Some(id) = db.title_id(&source_id, &manga_key)? else {
            return Ok(Vec::new());
        };
        let mut st = db.conn.prepare(
            "SELECT chapter_key FROM downloaded WHERE title_id = ?1 ORDER BY downloaded_at",
        )?;
        let rows = st.query_map([id], |r| r.get(0))?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    /// Deletes downloaded chapters (files and records).
    pub fn delete_downloads(
        &self,
        source_id: String,
        manga_key: String,
        chapter_keys: Vec<String>,
    ) -> Result<(), CoreError> {
        {
            let db = self.db.lock().unwrap();
            let id = db
                .title_id(&source_id, &manga_key)?
                .ok_or(CoreError::TitleNotFound)?;
            for k in &chapter_keys {
                // A chapter waiting to be (or being) upscaled leaves the queue with its files.
                let bake: Option<i64> = db
                    .conn
                    .query_row(
                        "SELECT id FROM download WHERE title_id = ?1 AND chapter_key = ?2
                         AND state <> 'queued'",
                        params![id, k],
                        |r| r.get(0),
                    )
                    .optional()?;
                if let Some(b) = bake {
                    let mut s = self.downloads_ctl.state.lock().unwrap();
                    if s.baking.is_some_and(|c| c.0 == b) {
                        s.bake_cancel = true;
                    }
                    drop(s);
                    db.conn.execute("DELETE FROM download WHERE id = ?1", [b])?;
                }
                if let Some(p) = db.downloaded_path(id, k)? {
                    let _ = std::fs::remove_dir_all(&p);
                }
                db.conn.execute(
                    "DELETE FROM downloaded WHERE title_id = ?1 AND chapter_key = ?2",
                    params![id, k],
                )?;
            }
        }
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::DownloadsChanged);
        Ok(())
    }

    /// Bytes on disk for all downloads, one source, or one title.
    pub fn download_size(
        &self,
        source_id: Option<String>,
        manga_key: Option<String>,
    ) -> Result<u64, CoreError> {
        let db = self.db.lock().unwrap();
        let mut st = db.conn.prepare(
            "SELECT d.bytes FROM downloaded d JOIN title t ON t.id = d.title_id
             WHERE (?1 IS NULL OR t.source_id = ?1) AND (?2 IS NULL OR t.source_key = ?2)",
        )?;
        let rows = st.query_map(params![source_id, manga_key], |r| r.get::<_, i64>(0))?;
        let mut total = 0u64;
        for r in rows {
            total += r?.max(0) as u64;
        }
        Ok(total)
    }
}

impl Core {
    pub(crate) fn download_root(&self) -> Result<PathBuf, CoreError> {
        root_of(&self.db.lock().unwrap(), &self.data_dir)
    }

    fn set_paused(&self, paused: bool) -> Result<(), CoreError> {
        self.db.lock().unwrap().conn.execute(
            "INSERT INTO setting (key, value) VALUES ('downloads_paused', ?1)
             ON CONFLICT (key) DO UPDATE SET value = excluded.value",
            [if paused { "1" } else { "0" }],
        )?;
        self.downloads_ctl.state.lock().unwrap().paused = paused;
        self.downloads_ctl.wake.notify_all();
        self.emit(CoreEvent::DownloadsChanged);
        Ok(())
    }

    /// Pages of a downloaded chapter, from disk.
    pub(crate) fn offline_pages(
        &self,
        source_id: &str,
        manga_key: &str,
        chapter_key: &str,
    ) -> Result<Option<Vec<Page>>, CoreError> {
        let path = {
            let db = self.db.lock().unwrap();
            let Some(id) = db.title_id(source_id, manga_key)? else {
                return Ok(None);
            };
            db.downloaded_path(id, chapter_key)?
        };
        let Some(dir) = path else { return Ok(None) };
        let Ok(bytes) = std::fs::read(dir.join("manifest.json")) else {
            return Ok(None); // files gone: fall back to the source
        };
        let Ok(m) = serde_json::from_slice::<Manifest>(&bytes) else {
            return Ok(None);
        };
        Ok(Some(
            m.pages
                .into_iter()
                .enumerate()
                .map(|(i, p)| Page {
                    index: i as u32,
                    url: p.file.map(|f| file_url(&dir.join(f))),
                    text: p.text,
                    headers: Default::default(),
                    thumbnail: None,
                    description: p.description,
                })
                .collect(),
        ))
    }

    /// Starts the download worker. It holds only a weak reference and ends with the core.
    pub(crate) fn start_download_worker(core: &Arc<Core>) {
        let paused = core
            .db
            .lock()
            .unwrap()
            .get("downloads_paused")
            .ok()
            .flatten()
            .as_deref()
            == Some("1");
        core.downloads_ctl.state.lock().unwrap().paused = paused;
        let weak: Weak<Core> = Arc::downgrade(core);
        let ctl = core.downloads_ctl.clone();
        std::thread::Builder::new()
            .name("comicly-downloads".into())
            .spawn(move || worker(weak, ctl))
            .ok();
    }
}

impl Drop for Core {
    fn drop(&mut self) {
        self.downloads_ctl.state.lock().unwrap().stop = true;
        self.downloads_ctl.wake.notify_all();
        self.sync_ctl.stop();
        self.servers_ctl.stop();
    }
}

// ---- worker -------------------------------------------------------------------------------------

enum Outcome {
    Done,
    /// Paused or cancelled: drop partial files, keep (or not) the row as it is.
    Stopped,
    Failed(String, bool),
}

fn worker(weak: Weak<Core>, ctl: Arc<Ctl>) {
    loop {
        // Wait until not paused and there is something queued.
        {
            let s = ctl.state.lock().unwrap();
            if s.stop {
                return;
            }
            if s.paused {
                let _ = ctl.wake.wait_timeout(s, Duration::from_secs(5));
                continue;
            }
        }
        let Some(core) = weak.upgrade() else { return };
        let next = {
            let db = core.db.lock().unwrap();
            db.queue_rows()
                .ok()
                .and_then(|rows| rows.into_iter().find(|r| r.3 == "queued"))
        };
        let Some((id, title_id, key, _, _, _, upscale)) = next else {
            drop(core);
            let s = ctl.state.lock().unwrap();
            if s.stop {
                return;
            }
            let _ = ctl.wake.wait_timeout(s, Duration::from_secs(5));
            continue;
        };
        {
            let mut s = ctl.state.lock().unwrap();
            s.current = Some((id, 0, None));
            s.cancel = false;
        }
        core.emit(CoreEvent::DownloadsChanged);
        let outcome = download_chapter(&core, &ctl, id, title_id, &key, upscale);
        ctl.state.lock().unwrap().current = None;
        match outcome {
            Outcome::Done => {}
            Outcome::Stopped => {}
            Outcome::Failed(msg, pause) => {
                let _ = core.db.lock().unwrap().conn.execute(
                    "UPDATE download SET state = 'failed', error = ?2 WHERE id = ?1",
                    params![id, msg],
                );
                if pause {
                    let _ = core.set_paused(true);
                }
            }
        }
        core.emit(CoreEvent::DownloadsChanged);
    }
}

fn stopped(ctl: &Ctl) -> bool {
    let s = ctl.state.lock().unwrap();
    s.cancel || s.paused || s.stop
}

fn download_chapter(
    core: &Arc<Core>,
    ctl: &Ctl,
    id: i64,
    title_id: i64,
    key: &str,
    upscale: u32,
) -> Outcome {
    let info = {
        let db = core.db.lock().unwrap();
        db.title_keys(title_id)
            .and_then(|t| Ok((t, db.chapter_row(title_id, key)?)))
    };
    let ((source_id, manga_key, _), Some(chapter)) = (match info {
        Ok(v) => v,
        Err(e) => return Outcome::Failed(e.to_string(), false),
    }) else {
        return Outcome::Failed("chapter not found".into(), false);
    };
    let pages = match core.remote_pages(&source_id, &manga_key, &chapter) {
        Ok(p) => p,
        Err(CoreError::Challenge(url)) => return Outcome::Failed(url, true),
        Err(e) => return Outcome::Failed(e.to_string(), false),
    };
    let total = pages.len() as u32;
    let _ = core.db.lock().unwrap().conn.execute(
        "UPDATE download SET page_count = ?2 WHERE id = ?1",
        params![id, total],
    );
    let root = match core.download_root() {
        Ok(r) => r,
        Err(e) => return Outcome::Failed(e.to_string(), false),
    };
    let dir = chapter_dir(&root, &source_id, &manga_key, key);
    let tmp = dir.with_extension("tmp");
    let _ = std::fs::remove_dir_all(&tmp);
    if let Err(e) = std::fs::create_dir_all(&tmp) {
        return Outcome::Failed(format!("{}: {e}", tmp.display()), false);
    }

    let mut manifest = Manifest { pages: Vec::new() };
    let done = Mutex::new(0u32);
    let last_emit = Mutex::new(Instant::now() - Duration::from_secs(1));
    let mut files: Vec<Option<Result<String, CoreError>>> =
        (0..pages.len()).map(|_| None).collect();
    // Images 3 at a time.
    for chunk_start in (0..pages.len()).step_by(3) {
        if stopped(ctl) {
            drop_partial(&tmp);
            return Outcome::Stopped;
        }
        let chunk = &pages[chunk_start..(chunk_start + 3).min(pages.len())];
        let results: Vec<Option<Result<String, CoreError>>> = std::thread::scope(|s| {
            let handles: Vec<_> = chunk
                .iter()
                .map(|p| {
                    let tmp = &tmp;
                    let done = &done;
                    let last_emit = &last_emit;
                    s.spawn(move || {
                        let r = p
                            .url
                            .as_ref()
                            .map(|url| fetch_page(url, &p.headers, tmp, p.index));
                        let n = {
                            let mut d = done.lock().unwrap();
                            *d += 1;
                            *d
                        };
                        {
                            let mut s = ctl.state.lock().unwrap();
                            if let Some(c) = s.current.as_mut() {
                                c.1 = n;
                                c.2 = Some(total);
                            }
                        }
                        let mut le = last_emit.lock().unwrap();
                        if le.elapsed() >= Duration::from_millis(250) || n == total {
                            *le = Instant::now();
                            core.emit(CoreEvent::DownloadProgress {
                                id,
                                pages_done: n,
                                page_count: total,
                            });
                        }
                        r
                    })
                })
                .collect();
            handles
                .into_iter()
                .map(|h| h.join().unwrap_or(None))
                .collect()
        });
        for (i, r) in results.into_iter().enumerate() {
            files[chunk_start + i] = r;
        }
    }
    for (p, f) in pages.iter().zip(files) {
        let file = match f {
            None => None,
            Some(Ok(name)) => Some(name),
            Some(Err(CoreError::Challenge(url))) => {
                drop_partial(&tmp);
                return Outcome::Failed(url, true);
            }
            Some(Err(e)) => {
                drop_partial(&tmp);
                return Outcome::Failed(format!("page {}: {e}", p.index + 1), false);
            }
        };
        manifest.pages.push(ManifestPage {
            file,
            text: p.text.clone(),
            description: p.description.clone(),
        });
    }
    if stopped(ctl) {
        drop_partial(&tmp);
        return Outcome::Stopped;
    }
    if let Err(e) = std::fs::write(
        tmp.join("manifest.json"),
        serde_json::to_vec(&manifest).unwrap_or_default(),
    ) {
        drop_partial(&tmp);
        return Outcome::Failed(e.to_string(), false);
    }
    let _ = std::fs::remove_dir_all(&dir);
    if let Err(e) = std::fs::rename(&tmp, &dir) {
        drop_partial(&tmp);
        return Outcome::Failed(e.to_string(), false);
    }
    let bytes = dir_size(&dir);
    {
        let db = core.db.lock().unwrap();
        let _ = db.conn.execute(
            "INSERT OR REPLACE INTO downloaded (title_id, chapter_key, path, page_count, bytes, downloaded_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
            params![title_id, key, dir.to_string_lossy(), total, bytes as i64, now()],
        );
        if upscale > 0 {
            // Readable offline now; the bake worker upscales it next (design 5.2).
            let _ = db.conn.execute(
                "UPDATE download SET state = 'bake', page_count = ?2 WHERE id = ?1",
                params![id, total],
            );
        } else {
            let _ = db.conn.execute("DELETE FROM download WHERE id = ?1", [id]);
        }
    }
    if upscale > 0 {
        ctl.wake.notify_all();
    }
    core.emit(CoreEvent::ChapterDownloaded {
        source_id,
        manga_key,
        chapter_key: key.to_string(),
    });
    core.emit(CoreEvent::LibraryChanged);
    Outcome::Done
}

/// Downloads one image (3 tries with backoff) into `dir`; returns the file name.
fn fetch_page(
    url: &str,
    headers: &std::collections::HashMap<String, String>,
    dir: &Path,
    index: u32,
) -> Result<String, CoreError> {
    let (bytes, ext) = fetch_image(url, headers)?;
    let name = format!("{:04}.{ext}", index + 1);
    std::fs::write(dir.join(&name), &bytes)
        .map_err(|e| CoreError::Database(format!("write {name}: {e}")))?;
    Ok(name)
}

/// One image from the source (3 tries with backoff): its bytes and file extension.
pub(crate) fn fetch_image(
    url: &str,
    headers: &std::collections::HashMap<String, String>,
) -> Result<(Vec<u8>, &'static str), CoreError> {
    let mut last = String::new();
    for attempt in 0..3 {
        if attempt > 0 {
            std::thread::sleep(Duration::from_millis(500 * (1 << attempt)));
        }
        let mut req = http::client().get(url);
        for (k, v) in headers {
            req = req.header(k.as_str(), v.as_str());
        }
        match req.send() {
            Ok(resp) if resp.status().is_success() => {
                let ct = resp
                    .headers()
                    .get("content-type")
                    .and_then(|v| v.to_str().ok())
                    .map(String::from);
                let bytes = resp.bytes().map_err(http::net_err)?;
                return Ok((bytes.to_vec(), ext_for(ct.as_deref(), url)));
            }
            Ok(resp) => {
                let status = resp.status().as_u16();
                let h = resp.headers().clone();
                let body = resp.bytes().unwrap_or_default();
                if http::is_challenge(status, &h, &body) {
                    return Err(CoreError::Challenge(url.to_string()));
                }
                last = format!("HTTP {status}");
                if (400..500).contains(&status) && status != 429 {
                    break;
                }
            }
            Err(e) => last = http::net_err(e).to_string(),
        }
    }
    Err(CoreError::Network(last))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names() {
        assert_eq!(fnv("a"), fnv("a"));
        assert_ne!(fnv("a"), fnv("b"));
        assert_eq!(fnv("").len(), 16);
        assert_eq!(safe("en.x/../y"), "en.x_.._y");
        assert_eq!(ext_for(Some("image/png"), "x"), "png");
        assert_eq!(ext_for(None, "https://a/b.webp?x=1"), "webp");
        assert_eq!(ext_for(None, "https://a/b"), "jpg");
    }
}
