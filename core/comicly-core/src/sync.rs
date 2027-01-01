//! M3 slice 2: two-way sync with the preferred tracker (design 3.1, 3.2, 3.5; owner decision 24).
//!
//! The tracker owns the list (which titles, status, progress); the device owns the reading. A pull
//! mirrors the list into `tracker_entry`. Entries linked to a library title (`title_id`) move that
//! title between tracker folders and reconcile read marks with the 3.2 rules; entries without a
//! title are "unlinked" until the user picks a source (`tracker_link`). Local changes (chapters
//! read, tracker folder moves, removal from the library) go into `sync_queue`, coalesced, and a
//! worker sends them 3 s later. Nothing is sent before a backup of the list has been written.

use crate::db::Db;
use crate::db_m1::now;
use crate::tracker::{self, Tracker, TrackerEntry, TrackerStatus};
use crate::{Core, CoreError, CoreEvent};
use rusqlite::{params, OptionalExtension};
use serde_json::{json, Value};
use std::collections::HashSet;
use std::sync::{Arc, Condvar, Mutex, Weak};
use std::time::{Duration, Instant};

/// Pull again on app open only after this long (3.1).
const PULL_DEBOUNCE: Duration = Duration::from_secs(5 * 60);
/// Changes wait this long so several chapters read in a row go out as one (3.5).
const PUSH_DEBOUNCE: Duration = Duration::from_secs(3);
/// Between two sends: AniList allows 30–90 requests a minute.
const SEND_GAP: Duration = Duration::from_millis(2100);
/// Daily backups kept per tracker (the first one ever is always kept).
const BACKUPS_KEPT: usize = 14;

/// One title on the tracker list, as last pulled.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TrackedTitle {
    pub tracker: Tracker,
    pub media_id: i64,
    pub title: String,
    pub alt_titles: Vec<String>,
    pub cover_url: Option<String>,
    pub status: TrackerStatus,
    pub progress: u32,
    /// Chapters the title has (0 when unknown).
    pub chapters: u32,
    pub score: f64,
    /// Gone from the tracker list: kept here and flagged (3.2 "Removed on tracker").
    pub removed: bool,
    /// The library title it's linked to. None = unlinked: no source chosen yet.
    pub title_id: Option<i64>,
}

/// What a sync did.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TrackerSyncResult {
    /// Entries new on the tracker since the last pull.
    pub added: u32,
    /// Linked library titles the pull changed (folder or read marks).
    pub updated: u32,
    /// Entries removed on the tracker (flagged here).
    pub flagged: u32,
    /// Entries without a source yet.
    pub unlinked: u32,
    /// Changes sent to the tracker.
    pub sent: u32,
    /// Changes still waiting (offline, signed out, or failed).
    pub queued: u32,
    /// Why the queue couldn't be sent, if it couldn't.
    pub queue_error: Option<String>,
    /// The list backup written by this sync.
    pub backup_path: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum SyncKind {
    Progress,
    Status,
    /// Remove the entry from the tracker list (decision 24).
    Remove,
    /// The score, in the user's own format.
    Score,
}

impl SyncKind {
    pub(crate) fn key(self) -> &'static str {
        match self {
            SyncKind::Progress => "progress",
            SyncKind::Status => "status",
            SyncKind::Remove => "delete",
            SyncKind::Score => "score",
        }
    }

    fn from_key(k: &str) -> Option<Self> {
        Some(match k {
            "progress" => SyncKind::Progress,
            "status" => SyncKind::Status,
            "delete" => SyncKind::Remove,
            "score" => SyncKind::Score,
            _ => return None,
        })
    }
}

/// A change waiting to go to the tracker (Settings › Advanced › Sync queue).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SyncQueueItem {
    pub id: i64,
    pub tracker: Tracker,
    pub media_id: i64,
    pub title: String,
    pub kind: SyncKind,
    /// Progress: the chapter number. Status: the tracker's status (e.g. COMPLETED). Score: the
    /// score in the user's format. Remove: empty.
    pub value: String,
    pub attempts: u32,
    pub error: Option<String>,
}

// ---- 3.2 progress rule --------------------------------------------------------------------------

/// What to do with a linked title's progress.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Reconcile {
    Nothing,
    /// The tracker is ahead: mark local chapters up to this number read.
    MarkReadUpTo(u32),
    /// The tracker went down (a re-read): clear local read marks above this number.
    ClearAbove(u32),
    /// Comicly is ahead: send this number.
    Push(u32),
}

/// Design 3.2: the higher chapter wins, except that a value lowered on the tracker (below what
/// was last synced) is followed as a re-read. Never lowers the tracker.
pub(crate) fn reconcile(local: Option<u32>, remote: u32, last_synced: Option<u32>) -> Reconcile {
    if let Some(last) = last_synced {
        if remote < last {
            return Reconcile::ClearAbove(remote);
        }
    }
    let local = local.unwrap_or(0);
    if remote > local {
        Reconcile::MarkReadUpTo(remote)
    } else if local > remote {
        Reconcile::Push(local)
    } else {
        Reconcile::Nothing
    }
}

// ---- worker -------------------------------------------------------------------------------------

#[derive(Default)]
pub(crate) struct Ctl {
    state: Mutex<CtlState>,
    wake: Condvar,
    /// A matching run is going (on its own thread, so sends never wait for it).
    matching: std::sync::atomic::AtomicBool,
    /// Held while pulling or sending, so a pull never reads AniList while a change is half sent
    /// (it would look like a re-read) and the worker and "Send now" never send twice.
    pub(crate) busy: Mutex<()>,
}

#[derive(Default)]
struct CtlState {
    due: Option<Instant>,
    /// Unlinked entries are waiting to be matched to sources (3.4).
    match_requested: bool,
    /// Library titles just added, to put on the tracker list (M2).
    track: Vec<i64>,
    stop: bool,
    last_pull: Option<Instant>,
}

impl Ctl {
    pub(crate) fn stop(&self) {
        self.state.lock().unwrap().stop = true;
        self.wake.notify_all();
    }

    fn request_track(&self, title_id: i64) {
        self.state.lock().unwrap().track.push(title_id);
        self.wake.notify_all();
    }

    pub(crate) fn request_match(&self) {
        self.state.lock().unwrap().match_requested = true;
        self.wake.notify_all();
    }

    fn stopped(&self) -> bool {
        self.state.lock().unwrap().stop
    }

    /// The next sync pulls even within 5 minutes of the last one (a new preferred tracker).
    pub(crate) fn forget_pull(&self) {
        self.state.lock().unwrap().last_pull = None;
    }

    pub(crate) fn schedule(&self) {
        self.state.lock().unwrap().due = Some(Instant::now() + PUSH_DEBOUNCE);
        self.wake.notify_all();
    }
}

pub(crate) fn start_worker(core: &Arc<Core>) {
    let weak: Weak<Core> = Arc::downgrade(core);
    let ctl = core.sync_ctl.clone();
    // Changes left from last time go out once the app has settled.
    let pending = core
        .db
        .lock()
        .unwrap()
        .conn
        .query_row("SELECT COUNT(*) FROM sync_queue", [], |r| {
            r.get::<_, i64>(0)
        })
        .unwrap_or(0);
    if pending > 0 {
        ctl.schedule();
    }
    // Unit tests send by hand (`tracker_send_now`), so a timer never races them.
    if cfg!(test) {
        return;
    }
    std::thread::Builder::new()
        .name("comicly-sync".into())
        .spawn(move || worker(weak, ctl))
        .ok();
}

enum Job {
    Send,
    Match,
    Track(Vec<i64>),
}

fn worker(weak: Weak<Core>, ctl: Arc<Ctl>) {
    loop {
        let job = {
            let mut s = ctl.state.lock().unwrap();
            loop {
                if s.stop {
                    return;
                }
                if s.match_requested {
                    s.match_requested = false;
                    break Job::Match;
                }
                if !s.track.is_empty() {
                    break Job::Track(std::mem::take(&mut s.track));
                }
                match s.due {
                    Some(due) if due <= Instant::now() => {
                        s.due = None;
                        break Job::Send;
                    }
                    Some(due) => {
                        let wait = due.saturating_duration_since(Instant::now());
                        s = ctl.wake.wait_timeout(s, wait).unwrap().0;
                    }
                    None => s = ctl.wake.wait(s).unwrap(),
                }
            }
        };
        let Some(core) = weak.upgrade() else { return };
        match job {
            Job::Send => {
                let _ = core.send_queue(core.preferred());
            }
            Job::Track(ids) => {
                for id in ids {
                    let _ = core.track_added_now(id);
                }
            }
            Job::Match => {
                use std::sync::atomic::Ordering;
                if ctl.matching.swap(true, Ordering::SeqCst) {
                    // One run at a time; it picks up what's new when it's done.
                    ctl.state.lock().unwrap().match_requested = true;
                    std::thread::sleep(Duration::from_secs(2));
                    continue;
                }
                let weak = Arc::downgrade(&core);
                let ctl = ctl.clone();
                drop(core);
                std::thread::Builder::new()
                    .name("comicly-matching".into())
                    .spawn(move || {
                        if let Some(core) = weak.upgrade() {
                            let stop = || ctl.stopped();
                            core.auto_link(core.preferred(), &stop);
                        }
                        ctl.matching.store(false, Ordering::SeqCst);
                    })
                    .ok();
            }
        }
    }
}

// ---- storage ------------------------------------------------------------------------------------

pub(crate) struct Row {
    pub(crate) media_id: i64,
    pub(crate) entry_id: Option<i64>,
    pub(crate) remote_status: String,
    pub(crate) progress: u32,
    pub(crate) last_synced: Option<u32>,
    pub(crate) removed: bool,
    pub(crate) title_id: Option<i64>,
    /// Created here, not on the tracker yet.
    pub(crate) local_only: bool,
    /// In the tracker's own scale (AniList: the user's format; the others 0–10).
    pub(crate) score: f64,
}

pub(crate) fn row_by_title(db: &Db, title_id: i64) -> Result<Option<(Tracker, Row)>, CoreError> {
    rows_where(db, "title_id = ?1", params![title_id]).map(|mut v| v.pop())
}

pub(crate) fn row_by_media(
    db: &Db,
    tracker: Tracker,
    media_id: i64,
) -> Result<Option<Row>, CoreError> {
    Ok(rows_where(
        db,
        "tracker = ?1 AND media_id = ?2",
        params![tracker.key(), media_id],
    )?
    .pop()
    .map(|(_, r)| r))
}

pub(crate) fn rows_where(
    db: &Db,
    filter: &str,
    args: impl rusqlite::Params,
) -> Result<Vec<(Tracker, Row)>, CoreError> {
    let mut st = db.conn.prepare(&format!(
        "SELECT tracker, media_id, entry_id, remote_status, progress, last_synced_progress,
                removed, title_id, local_only, score
         FROM tracker_entry WHERE {filter}"
    ))?;
    let rows = st.query_map(args, |r| {
        Ok((
            r.get::<_, String>(0)?,
            Row {
                media_id: r.get(1)?,
                entry_id: r.get(2)?,
                remote_status: r.get(3)?,
                progress: r.get::<_, i64>(4)?.max(0) as u32,
                last_synced: r.get::<_, Option<i64>>(5)?.map(|v| v.max(0) as u32),
                removed: r.get::<_, i64>(6)? != 0,
                title_id: r.get(7)?,
                local_only: r.get::<_, i64>(8)? != 0,
                score: r.get(9)?,
            },
        ))
    })?;
    let mut out = Vec::new();
    for row in rows {
        let (t, r) = row?;
        if let Some(t) = Tracker::from_key(&t) {
            out.push((t, r));
        }
    }
    Ok(out)
}

/// A story in one chapter that its source numbers 0 or not at all; trackers count it as chapter 1. Not a
/// series of which only the prologue is out: it has to be finished, be called a oneshot or be one on the tracker.
fn is_oneshot(db: &Db, title_id: i64) -> Result<bool, CoreError> {
    Ok(db.conn.query_row(
        "SELECT COUNT(DISTINCT COALESCE(number, 0)) = 1 AND MAX(COALESCE(number, 0)) < 1 AND (
            MAX(REPLACE(REPLACE(LOWER(COALESCE(name, '')), '-', ''), ' ', '') LIKE '%oneshot%')
                OR (SELECT status FROM title WHERE id = ?1) = ?2
                OR EXISTS (SELECT 1 FROM tracker_entry WHERE title_id = ?1 AND chapters = 1))
         FROM chapter WHERE title_id = ?1",
        params![
            title_id,
            crate::updates::status_to_i64(crate::MangaStatus::Completed)
        ],
        |r| Ok(r.get::<_, Option<bool>>(0)?.unwrap_or(false)),
    )?)
}

/// Highest whole chapter read (3.2: decimals floor; chapters without a number don't count, a oneshot is 1).
pub(crate) fn local_progress(db: &Db, title_id: i64) -> Result<Option<u32>, CoreError> {
    let max: Option<f64> = db.conn.query_row(
        "SELECT MAX(c.number) FROM chapter c JOIN chapter_progress p
            ON p.title_id = c.title_id AND p.chapter_key = c.key
         WHERE c.title_id = ?1 AND p.read = 1 AND c.number IS NOT NULL AND c.number >= 0",
        [title_id],
        |r| r.get(0),
    )?;
    let max = max.map(|n| n.floor() as u32);
    if max.unwrap_or(0) == 0 && is_oneshot(db, title_id)? {
        let read: bool = db.conn.query_row(
            "SELECT EXISTS (SELECT 1 FROM chapter c JOIN chapter_progress p
                ON p.title_id = c.title_id AND p.chapter_key = c.key
             WHERE c.title_id = ?1 AND p.read = 1)",
            [title_id],
            |r| r.get(0),
        )?;
        return Ok(read.then_some(1));
    }
    Ok(max)
}

/// A `chapter_keys` condition: the chapter isn't marked read.
const UNREAD: &str = "key NOT IN (SELECT chapter_key FROM chapter_progress
    WHERE title_id = ?1 AND read = 1)";

pub(crate) fn chapter_keys(
    db: &Db,
    title_id: i64,
    condition: &str,
    n: u32,
) -> Result<Vec<String>, CoreError> {
    let number = if is_oneshot(db, title_id)? {
        "1.0"
    } else {
        "number"
    };
    let mut st = db.conn.prepare(&format!(
        "SELECT key FROM (SELECT key, {number} AS number FROM chapter WHERE title_id = ?1)
         WHERE number IS NOT NULL AND {condition}"
    ))?;
    let rows = st.query_map(params![title_id, n as f64 + 1.0], |r| r.get(0))?;
    Ok(rows.collect::<Result<_, _>>()?)
}

pub(crate) fn in_library(db: &Db, title_id: i64) -> Result<bool, CoreError> {
    Ok(db
        .conn
        .query_row(
            "SELECT 1 FROM library_entry WHERE title_id = ?1",
            [title_id],
            |_| Ok(()),
        )
        .optional()?
        .is_some())
}

/// The status a library title's tracker folders give it (the first by folder order).
pub(crate) fn folder_status(db: &Db, title_id: i64) -> Result<Option<TrackerStatus>, CoreError> {
    let key: Option<String> = db
        .conn
        .query_row(
            "SELECT f.status_key FROM folder_entry e JOIN folder f ON f.id = e.folder_id
             WHERE e.title_id = ?1 AND f.kind = 'tracker_status' ORDER BY f.sort, f.id LIMIT 1",
            [title_id],
            |r| r.get(0),
        )
        .optional()?;
    Ok(key.as_deref().and_then(TrackerStatus::from_folder_key))
}

/// Puts a library title in the tracker folder for `status`; custom folders stay as they are.
pub(crate) fn set_status_folder(
    db: &Db,
    title_id: i64,
    status: TrackerStatus,
) -> Result<bool, CoreError> {
    if folder_status(db, title_id)? == Some(status) {
        return Ok(false);
    }
    db.conn.execute(
        "DELETE FROM folder_entry WHERE title_id = ?1
            AND folder_id IN (SELECT id FROM folder WHERE kind = 'tracker_status')",
        [title_id],
    )?;
    db.conn.execute(
        "INSERT OR IGNORE INTO folder_entry (folder_id, title_id)
         SELECT id, ?1 FROM folder WHERE status_key = ?2",
        params![title_id, status.folder_key()],
    )?;
    Ok(true)
}

pub(crate) fn pending(
    db: &Db,
    tracker: Tracker,
    media_id: i64,
    kind: SyncKind,
) -> Result<bool, CoreError> {
    Ok(db
        .conn
        .query_row(
            "SELECT 1 FROM sync_queue WHERE tracker = ?1 AND media_id = ?2 AND kind = ?3",
            params![tracker.key(), media_id, kind.key()],
            |_| Ok(()),
        )
        .optional()?
        .is_some())
}

/// Any change waiting for this entry.
fn pending_any(db: &Db, tracker: Tracker, media_id: i64) -> Result<bool, CoreError> {
    Ok(db
        .conn
        .query_row(
            "SELECT 1 FROM sync_queue WHERE tracker = ?1 AND media_id = ?2",
            params![tracker.key(), media_id],
            |_| Ok(()),
        )
        .optional()?
        .is_some())
}

/// The progress waiting to be sent, if any.
pub(crate) fn pending_progress(
    db: &Db,
    tracker: Tracker,
    media_id: i64,
) -> Result<Option<u32>, CoreError> {
    let v: Option<String> = db
        .conn
        .query_row(
            "SELECT value FROM sync_queue WHERE tracker = ?1 AND media_id = ?2 AND kind = 'progress'",
            params![tracker.key(), media_id],
            |r| r.get(0),
        )
        .optional()?;
    Ok(v.and_then(|v| v.parse().ok()))
}

/// Adds a change, replacing any waiting one of the same kind: the newest local state wins (a
/// progress can go down when chapters are marked unread, decision 27).
pub(crate) fn enqueue(
    db: &Db,
    tracker: Tracker,
    media_id: i64,
    kind: SyncKind,
    value: &str,
) -> Result<(), CoreError> {
    if kind == SyncKind::Remove {
        db.conn.execute(
            "DELETE FROM sync_queue WHERE tracker = ?1 AND media_id = ?2",
            params![tracker.key(), media_id],
        )?;
    }
    db.conn.execute(
        "INSERT INTO sync_queue (tracker, media_id, kind, value, added_at) VALUES (?1, ?2, ?3, ?4, ?5)
         ON CONFLICT (tracker, media_id, kind) DO UPDATE SET
            value = excluded.value, attempts = 0, error = NULL",
        params![tracker.key(), media_id, kind.key(), value, now()],
    )?;
    Ok(())
}

/// Applies a linked entry's progress to the library title (3.2). Returns whether read marks
/// changed and whether something was queued.
pub(crate) fn apply_progress(
    db: &mut Db,
    tracker: Tracker,
    row: &Row,
    title_id: i64,
) -> Result<(bool, bool), CoreError> {
    // A change made here and not sent yet is the truth until it's sent (a lowered progress
    // would otherwise be read again from the tracker's older value).
    if pending_progress(db, tracker, row.media_id)?.is_some() {
        return Ok((false, false));
    }
    let local = local_progress(db, title_id)?;
    let mut changed = false;
    let mut queued = false;
    let synced = match reconcile(local, row.progress, row.last_synced) {
        // Only chapters whose read mark changes: when the tracker is ahead of the source's
        // chapters, the ones read already would otherwise be marked again on every pull, counted
        // as an update and logged each time.
        Reconcile::MarkReadUpTo(n) => {
            let keys = chapter_keys(db, title_id, &format!("number < ?2 AND {UNREAD}"), n)?;
            if !keys.is_empty() {
                db.mark_read(title_id, &keys, true)?;
                changed = true;
                // Undo only what replaced reading done here (not a fresh link).
                let undo = local.map(|l| json!({ "progress": l }));
                crate::synclog::log(
                    db,
                    tracker,
                    row.media_id,
                    crate::SyncLogKind::ProgressPulled,
                    &n.to_string(),
                    local.map(|l| l.to_string()),
                    undo,
                )?;
            }
            Some(n)
        }
        Reconcile::ClearAbove(n) => {
            let keys = chapter_keys(db, title_id, &format!("number >= ?2 AND NOT {UNREAD}"), n)?;
            if !keys.is_empty() {
                db.mark_read(title_id, &keys, false)?;
                changed = true;
                crate::synclog::log(
                    db,
                    tracker,
                    row.media_id,
                    crate::SyncLogKind::ProgressPulled,
                    &n.to_string(),
                    local.map(|l| l.to_string()),
                    local.map(|l| json!({ "progress": l })),
                )?;
            }
            Some(n)
        }
        Reconcile::Push(n) => {
            if crate::backup::held(db, title_id, n)? {
                return Ok((changed, false));
            }
            enqueue(
                db,
                tracker,
                row.media_id,
                SyncKind::Progress,
                &n.to_string(),
            )?;
            queued = true;
            None
        }
        Reconcile::Nothing => Some(row.progress),
    };
    if let Some(n) = synced {
        db.conn.execute(
            "UPDATE tracker_entry SET last_synced_progress = ?3 WHERE tracker = ?1 AND media_id = ?2",
            params![tracker.key(), row.media_id, n],
        )?;
    }
    Ok((changed, queued))
}

pub(crate) fn upsert_entry(db: &Db, tracker: Tracker, e: &TrackerEntry) -> Result<bool, CoreError> {
    let existed = row_by_media(db, tracker, e.media_id)?.is_some();
    db.conn.execute(
        "INSERT INTO tracker_entry (tracker, media_id, entry_id, title, alt_titles, cover_url,
            remote_status, progress, score, chapters, updated_at, removed, format)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, 0, ?12)
         ON CONFLICT (tracker, media_id) DO UPDATE SET entry_id = excluded.entry_id,
            title = excluded.title, alt_titles = excluded.alt_titles, cover_url = excluded.cover_url,
            remote_status = excluded.remote_status, progress = excluded.progress,
            score = excluded.score, chapters = excluded.chapters, updated_at = excluded.updated_at,
            removed = 0, format = excluded.format, local_only = 0",
        params![
            tracker.key(),
            e.media_id,
            e.entry_id,
            e.title,
            e.alt_titles.join("\n"),
            e.cover_url,
            e.remote_status,
            e.progress,
            e.score,
            e.chapters,
            e.updated_at,
            e.format
        ],
    )?;
    Ok(!existed)
}

pub(crate) enum Linked {
    /// The entry has no library title yet.
    Unlinked,
    /// Linked to a title that isn't in the library anymore.
    NotInLibrary,
    /// Applied; true when the title's folder or read marks changed.
    Applied(bool),
}

/// Applies a stored entry's status and progress to its library title (3.2): the full pull and
/// the title page's pull of one entry share it.
fn apply_linked(
    db: &mut Db,
    tracker: Tracker,
    media_id: i64,
    status: TrackerStatus,
    remote_status: &str,
) -> Result<Linked, CoreError> {
    let Some(row) = row_by_media(db, tracker, media_id)? else {
        return Ok(Linked::Unlinked);
    };
    let Some(title_id) = row.title_id else {
        return Ok(Linked::Unlinked);
    };
    if !in_library(db, title_id)? {
        return Ok(Linked::NotInLibrary);
    }
    let mut changed = false;
    // A folder move made here and not sent yet wins over the tracker's older status.
    if !pending(db, tracker, media_id, SyncKind::Status)? {
        let before = folder_status(db, title_id)?;
        if set_status_folder(db, title_id, status)? {
            changed = true;
            crate::synclog::log(
                db,
                tracker,
                media_id,
                crate::SyncLogKind::StatusPulled,
                remote_status,
                before.map(|b| b.to_anilist().to_string()),
                before.map(|b| json!({ "status": b.to_anilist() })),
            )?;
        }
    }
    changed |= apply_progress(db, tracker, &row, title_id)?.0;
    Ok(Linked::Applied(changed))
}

/// Mirrors a pulled list into the database and applies it to linked library titles.
fn apply_pull(
    db: &mut Db,
    tracker: Tracker,
    entries: &[TrackerEntry],
) -> Result<TrackerSyncResult, CoreError> {
    let mut result = TrackerSyncResult {
        added: 0,
        updated: 0,
        flagged: 0,
        unlinked: 0,
        sent: 0,
        queued: 0,
        queue_error: None,
        backup_path: None,
    };
    let mut seen = HashSet::new();
    // The first pull brings the whole list: not worth a log line per title.
    let first = rows_where(db, "tracker = ?1", params![tracker.key()])?.is_empty();
    for e in entries {
        seen.insert(e.media_id);
        // Removed here and the removal is still on its way: don't bring it back.
        if pending(db, tracker, e.media_id, SyncKind::Remove)? {
            continue;
        }
        if upsert_entry(db, tracker, e)? {
            result.added += 1;
            if !first {
                crate::synclog::log(
                    db,
                    tracker,
                    e.media_id,
                    crate::SyncLogKind::Added,
                    e.status.folder_key(),
                    None,
                    None,
                )?;
            }
        }
        match apply_linked(db, tracker, e.media_id, e.status, &e.remote_status)? {
            Linked::Unlinked => result.unlinked += 1,
            Linked::Applied(true) => result.updated += 1,
            Linked::Applied(false) | Linked::NotInLibrary => {}
        }
    }
    let known: Vec<(Tracker, Row)> =
        rows_where(db, "tracker = ?1 AND removed = 0", params![tracker.key()])?;
    for (_, r) in known {
        // Created here or changed here and still on its way: not gone, just not there yet.
        if !seen.contains(&r.media_id) && !r.local_only && !pending_any(db, tracker, r.media_id)? {
            db.conn.execute(
                "UPDATE tracker_entry SET removed = 1 WHERE tracker = ?1 AND media_id = ?2",
                params![tracker.key(), r.media_id],
            )?;
            result.flagged += 1;
            crate::synclog::log(
                db,
                tracker,
                r.media_id,
                crate::SyncLogKind::RemovedOnTracker,
                "",
                None,
                None,
            )?;
        }
    }
    Ok(result)
}

fn queue_rows(db: &Db, tracker: Option<Tracker>) -> Result<Vec<SyncQueueItem>, CoreError> {
    let mut st = db.conn.prepare(
        "SELECT q.id, q.tracker, q.media_id, COALESCE(e.title, ''), q.kind, q.value, q.attempts, q.error
         FROM sync_queue q LEFT JOIN tracker_entry e ON e.tracker = q.tracker AND e.media_id = q.media_id
         WHERE ?1 IS NULL OR q.tracker = ?1 ORDER BY q.id",
    )?;
    let rows = st.query_map([tracker.map(Tracker::key)], |r| {
        Ok((
            r.get::<_, i64>(0)?,
            r.get::<_, String>(1)?,
            r.get::<_, i64>(2)?,
            r.get::<_, String>(3)?,
            r.get::<_, String>(4)?,
            r.get::<_, String>(5)?,
            r.get::<_, i64>(6)?,
            r.get::<_, Option<String>>(7)?,
        ))
    })?;
    let mut out = Vec::new();
    for row in rows {
        let (id, t, media_id, title, kind, value, attempts, error) = row?;
        if let (Some(tracker), Some(kind)) = (Tracker::from_key(&t), SyncKind::from_key(&kind)) {
            out.push(SyncQueueItem {
                id,
                tracker,
                media_id,
                title,
                kind,
                value,
                attempts: attempts.max(0) as u32,
                error,
            });
        }
    }
    Ok(out)
}

pub(crate) fn tracked(tracker: Tracker, r: &rusqlite::Row) -> rusqlite::Result<TrackedTitle> {
    let alt: String = r.get(2)?;
    let status: String = r.get(4)?;
    Ok(TrackedTitle {
        tracker,
        media_id: r.get(0)?,
        title: r.get(1)?,
        alt_titles: alt
            .lines()
            .filter(|l| !l.is_empty())
            .map(str::to_string)
            .collect(),
        cover_url: r.get(3)?,
        status: TrackerStatus::from_anilist(&status).unwrap_or(TrackerStatus::Reading),
        progress: r.get::<_, i64>(5)?.max(0) as u32,
        chapters: r.get::<_, i64>(6)?.max(0) as u32,
        score: r.get(7)?,
        removed: r.get::<_, i64>(8)? != 0,
        title_id: r.get(9)?,
    })
}

pub(crate) const TRACKED_COLUMNS: &str = "media_id, title, alt_titles, cover_url, remote_status, progress, chapters, score, removed, title_id";

// ---- network ------------------------------------------------------------------------------------

const SAVE_PROGRESS: &str = "mutation ($mediaId: Int, $progress: Int) {
  SaveMediaListEntry(mediaId: $mediaId, progress: $progress) { id status progress updatedAt } }";
const SAVE_STATUS: &str = "mutation ($mediaId: Int, $status: MediaListStatus) {
  SaveMediaListEntry(mediaId: $mediaId, status: $status) { id status progress updatedAt } }";
const SAVE_SCORE: &str = "mutation ($mediaId: Int, $score: Float) {
  SaveMediaListEntry(mediaId: $mediaId, score: $score) { id status progress updatedAt } }";
const DELETE_ENTRY: &str = "mutation ($id: Int) { DeleteMediaListEntry(id: $id) { deleted } }";

fn send_one(token: &str, item: &SyncQueueItem, entry_id: Option<i64>) -> Result<Value, CoreError> {
    match item.kind {
        SyncKind::Progress => {
            let p: i64 = item.value.parse().unwrap_or(0);
            tracker::graphql(
                Some(token),
                SAVE_PROGRESS,
                json!({ "mediaId": item.media_id, "progress": p }),
            )
        }
        SyncKind::Status => tracker::graphql(
            Some(token),
            SAVE_STATUS,
            json!({ "mediaId": item.media_id, "status": item.value }),
        ),
        SyncKind::Score => tracker::graphql(
            Some(token),
            SAVE_SCORE,
            json!({ "mediaId": item.media_id, "score": item.value.parse::<f64>().unwrap_or(0.0) }),
        ),
        SyncKind::Remove => match entry_id.filter(|id| *id > 0) {
            Some(id) => tracker::graphql(Some(token), DELETE_ENTRY, json!({ "id": id })),
            // Never pulled with its list id: nothing on the tracker to point at.
            None => Ok(json!({ "DeleteMediaListEntry": { "deleted": true } })),
        },
    }
}

fn backup_dir(core: &Core) -> std::path::PathBuf {
    core.data_dir.join("tracker-backups")
}

/// Writes the pulled list to `tracker-backups/`: the first backup ever is kept for good, then one
/// file a day (the newest `BACKUPS_KEPT`).
pub(crate) fn write_backup(
    core: &Core,
    account: &crate::TrackerAccount,
    raw: &Value,
) -> Result<String, CoreError> {
    let dir = backup_dir(core);
    std::fs::create_dir_all(&dir)
        .map_err(|e| CoreError::Tracker(format!("couldn't save the list backup ({e})")))?;
    let key = account.tracker.key();
    let json = tracker::export_json(account, raw);
    let first = std::fs::read_dir(&dir)
        .map(|it| {
            it.flatten().any(|f| {
                f.file_name()
                    .to_string_lossy()
                    .starts_with(&format!("{key}-first-"))
            })
        })
        .unwrap_or(false);
    let today = chrono::Local::now().format("%Y-%m-%d");
    if !first {
        std::fs::write(dir.join(format!("{key}-first-{today}.json")), &json)
            .map_err(|e| CoreError::Tracker(format!("couldn't save the list backup ({e})")))?;
    }
    let path = dir.join(format!("{key}-{today}.json"));
    std::fs::write(&path, &json)
        .map_err(|e| CoreError::Tracker(format!("couldn't save the list backup ({e})")))?;
    let mut daily: Vec<_> = std::fs::read_dir(&dir)
        .map(|it| {
            it.flatten()
                .map(|f| f.file_name().to_string_lossy().into_owned())
                .filter(|n| n.starts_with(&format!("{key}-20")) && n.ends_with(".json"))
                .collect()
        })
        .unwrap_or_default();
    daily.sort();
    while daily.len() > BACKUPS_KEPT {
        let _ = std::fs::remove_file(dir.join(daily.remove(0)));
    }
    Ok(path.to_string_lossy().into_owned())
}

fn backups_today() -> &'static Mutex<std::collections::HashMap<Tracker, String>> {
    static B: std::sync::OnceLock<Mutex<std::collections::HashMap<Tracker, String>>> =
        std::sync::OnceLock::new();
    B.get_or_init(Default::default)
}

fn today_key(user_id: i64) -> String {
    format!("{user_id}:{}", chrono::Local::now().format("%Y-%m-%d"))
}

/// The list of this account was backed up today already (by a sync or a first write).
pub(crate) fn backed_up_today(tracker: Tracker, user_id: i64) -> bool {
    backups_today().lock().unwrap().get(&tracker) == Some(&today_key(user_id))
}

pub(crate) fn note_backup(tracker: Tracker, user_id: i64) {
    backups_today()
        .lock()
        .unwrap()
        .insert(tracker, today_key(user_id));
}

pub(crate) fn backup_key(tracker: Tracker) -> String {
    format!("tracker_backup_{}", tracker.key())
}

/// Signing in as a different account than last time: the old account's list, links, waiting
/// changes and backup marker don't carry over (they'd be sent to the wrong list).
pub(crate) fn switch_account(db: &Db, tracker: Tracker, user_id: i64) -> Result<(), CoreError> {
    let key = format!("tracker_last_user_{}", tracker.key());
    let previous = db.get(&key)?.and_then(|v| v.parse::<i64>().ok());
    if previous.is_some_and(|p| p != user_id) {
        db.conn
            .execute("DELETE FROM sync_queue WHERE tracker = ?1", [tracker.key()])?;
        db.conn.execute(
            "DELETE FROM tracker_entry WHERE tracker = ?1",
            [tracker.key()],
        )?;
        db.conn
            .execute("DELETE FROM setting WHERE key = ?1", [backup_key(tracker)])?;
        db.conn.execute(
            "DELETE FROM manual_track WHERE tracker = ?1",
            [tracker.key()],
        )?;
    }
    db.conn.execute(
        "INSERT INTO setting (key, value) VALUES (?1, ?2) ON CONFLICT (key) DO UPDATE SET value = excluded.value",
        params![key, user_id.to_string()],
    )?;
    Ok(())
}

// ---- exported API -------------------------------------------------------------------------------

#[uniffi::export]
impl Core {
    /// Pulls the whole list from the tracker, applies it (3.2) and sends waiting changes.
    /// Without `force` it does nothing within 5 minutes of the last pull and returns None
    /// (app open / return to foreground). Library refresh and "Sync now" pass `force`. Writes a
    /// backup of the list first (`tracker_backup_path`). 🌐
    pub fn tracker_sync(
        &self,
        tracker: Tracker,
        force: bool,
    ) -> Result<Option<TrackerSyncResult>, CoreError> {
        self.require_preferred(tracker)?;
        {
            let s = self.sync_ctl.state.lock().unwrap();
            if !force && s.last_pull.is_some_and(|t| t.elapsed() < PULL_DEBOUNCE) {
                return Ok(None);
            }
        }
        let _busy = self.sync_ctl.busy.lock().unwrap();
        let account = self.signed_in(tracker)?;
        let (entries, raw) = self.pull_list(&account)?;
        self.sync_ctl.state.lock().unwrap().last_pull = Some(Instant::now());
        let backup = write_backup(self, &account, &raw)?;
        note_backup(tracker, account.user_id);
        let mut result = {
            let mut db = self.db.lock().unwrap();
            db.conn.execute(
                "INSERT INTO setting (key, value) VALUES (?1, ?2)
                 ON CONFLICT (key) DO UPDATE SET value = excluded.value",
                params![backup_key(tracker), backup],
            )?;
            let result = apply_pull(&mut db, tracker, &entries)?;
            crate::backup::apply_links(&mut db, tracker)?;
            result
        };
        result.backup_path = Some(backup);
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        self.emit(CoreEvent::TrackersChanged);
        let (sent, error) = self.send_queue_locked(tracker);
        result.sent = sent;
        result.queue_error = error;
        result.queued = queue_rows(&self.db.lock().unwrap(), Some(tracker))?.len() as u32;
        // Find sources for new entries in the background (3.4).
        if result.unlinked > 0 {
            self.sync_ctl.request_match();
        }
        Ok(Some(result))
    }

    /// Title page opens (design, sync triggers): fetches just this title's entry from the
    /// preferred tracker and applies it with the same rules as a full pull (3.2). Returns whether
    /// the library title changed (folder or read marks). Does nothing for a title that isn't
    /// linked, while signed out, or when the preferred tracker isn't the one it is linked on. An
    /// entry gone from the list is flagged as a full pull would flag it. 🌐
    pub fn tracker_pull_title(&self, title_id: i64) -> Result<bool, CoreError> {
        let tracker = self.preferred();
        let row = {
            let db = self.db.lock().unwrap();
            match row_by_title(&db, title_id)? {
                Some((t, r)) if t == tracker && !r.removed && !r.local_only => r,
                _ => return Ok(false),
            }
        };
        if self.signed_in(tracker).is_err() {
            return Ok(false);
        }
        let _busy = self.sync_ctl.busy.lock().unwrap();
        let state = self.preferred_state(tracker, row.media_id)?;
        let changed = {
            let mut db = self.db.lock().unwrap();
            match state {
                Some((status, progress, score)) => {
                    let remote_status = status.to_anilist();
                    db.conn.execute(
                        "UPDATE tracker_entry SET remote_status = ?3, progress = ?4, score = ?5,
                            removed = 0
                         WHERE tracker = ?1 AND media_id = ?2",
                        params![tracker.key(), row.media_id, remote_status, progress, score],
                    )?;
                    matches!(
                        apply_linked(&mut db, tracker, row.media_id, status, remote_status)?,
                        Linked::Applied(true)
                    )
                }
                // Removed on the tracker, and not by a change of ours still on its way.
                None if !pending_any(&db, tracker, row.media_id)? => {
                    db.conn.execute(
                        "UPDATE tracker_entry SET removed = 1 WHERE tracker = ?1 AND media_id = ?2",
                        params![tracker.key(), row.media_id],
                    )?;
                    crate::synclog::log(
                        &db,
                        tracker,
                        row.media_id,
                        crate::SyncLogKind::RemovedOnTracker,
                        "",
                        None,
                        None,
                    )?;
                    true
                }
                None => false,
            }
        };
        self.emit(CoreEvent::TrackersChanged);
        if changed {
            self.emit(CoreEvent::LibraryChanged);
            self.emit(CoreEvent::FoldersChanged);
        }
        Ok(changed)
    }

    /// Every title on the tracker list as last pulled, by title.
    pub fn tracker_titles(&self, tracker: Tracker) -> Result<Vec<TrackedTitle>, CoreError> {
        self.require_preferred(tracker)?;
        let db = self.db.lock().unwrap();
        let mut st = db.conn.prepare(&format!(
            "SELECT {TRACKED_COLUMNS} FROM tracker_entry WHERE tracker = ?1 ORDER BY title COLLATE NOCASE"
        ))?;
        let rows = st.query_map([tracker.key()], |r| tracked(tracker, r))?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    /// The tracker entry a library title is linked to (the title page's tracker chip), or none.
    pub fn tracker_title(&self, title_id: i64) -> Result<Option<TrackedTitle>, CoreError> {
        let db = self.db.lock().unwrap();
        let mut st = db.conn.prepare(&format!(
            "SELECT {TRACKED_COLUMNS}, tracker FROM tracker_entry WHERE title_id = ?1"
        ))?;
        let row = st
            .query_row([title_id], |r| {
                let t: String = r.get(10)?;
                Ok(Tracker::from_key(&t).map(|t| tracked(t, r)))
            })
            .optional()?;
        Ok(match row.flatten() {
            Some(t) => Some(t?),
            None => None,
        })
    }

    /// Links a tracker entry to a title from a source: adds it to the library in the tracker
    /// folder for its status and applies the tracker's progress (3.2). A title linked to another
    /// entry before is moved to this one. Returns the title id. 🌐 (fetches details and chapters)
    pub fn tracker_link(
        &self,
        tracker: Tracker,
        media_id: i64,
        source_id: String,
        key: String,
    ) -> Result<i64, CoreError> {
        self.require_preferred(tracker)?;
        self.link_entry(tracker, media_id, source_id, key, true)
    }

    /// Unlinks a library title from its tracker entry. Nothing changes on the tracker, and the
    /// entry isn't matched automatically again.
    pub fn tracker_unlink(&self, title_id: i64) -> Result<(), CoreError> {
        self.db.lock().unwrap().conn.execute(
            "UPDATE tracker_entry SET title_id = NULL, match_state = ?2 WHERE title_id = ?1",
            params![title_id, crate::matching::MANUAL],
        )?;
        self.emit(CoreEvent::TrackersChanged);
        Ok(())
    }

    /// "Keep (stop tracking)" for a title removed on the tracker: forgets the entry; the library
    /// title stays.
    pub fn tracker_forget(&self, tracker: Tracker, media_id: i64) -> Result<(), CoreError> {
        self.require_preferred(tracker)?;
        self.db.lock().unwrap().conn.execute(
            "DELETE FROM tracker_entry WHERE tracker = ?1 AND media_id = ?2 AND removed = 1",
            params![tracker.key(), media_id],
        )?;
        self.emit(CoreEvent::TrackersChanged);
        Ok(())
    }

    /// Searches the sources again for every entry that found nothing ("Search again"). Runs in the
    /// background; progress comes as `TrackerMatching`.
    pub fn tracker_search_again(&self, tracker: Tracker) -> Result<(), CoreError> {
        self.require_preferred(tracker)?;
        self.db.lock().unwrap().conn.execute(
            "UPDATE tracker_entry SET match_state = ?2 WHERE tracker = ?1 AND match_state = ?3",
            params![
                tracker.key(),
                crate::matching::UNTRIED,
                crate::matching::NO_MATCH
            ],
        )?;
        self.sync_ctl.request_match();
        Ok(())
    }

    /// Changes waiting to go to a tracker (all trackers when None).
    pub fn sync_queue(&self, tracker: Option<Tracker>) -> Result<Vec<SyncQueueItem>, CoreError> {
        queue_rows(&self.db.lock().unwrap(), tracker)
    }

    /// Sends waiting changes now ("Retry"). Returns how many went out. 🌐
    pub fn tracker_send_now(&self, tracker: Tracker) -> Result<u32, CoreError> {
        self.require_preferred(tracker)?;
        let (sent, error) = self.send_queue(tracker);
        match error {
            Some(e) if sent == 0 => Err(CoreError::Tracker(e)),
            _ => Ok(sent),
        }
    }

    /// The newest backup of the tracker list this device wrote, if any.
    pub fn tracker_backup_path(&self, tracker: Tracker) -> Result<Option<String>, CoreError> {
        self.require_preferred(tracker)?;
        self.db.lock().unwrap().get(&backup_key(tracker))
    }

    /// The folder with every list backup (the first one ever is kept for good).
    pub fn tracker_backup_folder(&self) -> String {
        backup_dir(self).to_string_lossy().into_owned()
    }
}

// ---- hooks from library and reader --------------------------------------------------------------

impl Core {
    /// Links an entry to a source title (see `tracker_link`). `manual`: the user chose it, so
    /// matching never changes it.
    pub(crate) fn link_entry(
        &self,
        tracker: Tracker,
        media_id: i64,
        source_id: String,
        key: String,
        manual: bool,
    ) -> Result<i64, CoreError> {
        let status = {
            let db = self.db.lock().unwrap();
            let row = row_by_media(&db, tracker, media_id)?.ok_or(CoreError::TitleNotFound)?;
            TrackerStatus::from_anilist(&row.remote_status).unwrap_or(TrackerStatus::Reading)
        };
        self.manga_with_chapters(source_id.clone(), key.clone())?;
        {
            let mut db = self.db.lock().unwrap();
            let title_id = db
                .title_id(&source_id, &key)?
                .ok_or(CoreError::TitleNotFound)?;
            db.add_to_library(title_id, &[])?;
            if manual {
                db.conn
                    .execute("DELETE FROM import_hold WHERE title_id = ?1", [title_id])?;
            }
            db.conn.execute(
                "UPDATE tracker_entry SET title_id = NULL WHERE title_id = ?1",
                [title_id],
            )?;
            db.conn.execute(
                "UPDATE tracker_entry SET title_id = ?3, last_synced_progress = NULL,
                    match_state = CASE WHEN ?4 THEN ?5 ELSE match_state END
                 WHERE tracker = ?1 AND media_id = ?2",
                params![
                    tracker.key(),
                    media_id,
                    title_id,
                    manual,
                    crate::matching::MANUAL
                ],
            )?;
            set_status_folder(&db, title_id, status)?;
            let row = row_by_media(&db, tracker, media_id)?.expect("linked above");
            let (_, queued) = apply_progress(&mut db, tracker, &row, title_id)?;
            if queued {
                self.sync_ctl.schedule();
            }
        }
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        self.emit(CoreEvent::TrackersChanged);
        let db = self.db.lock().unwrap();
        db.title_id(&source_id, &key)?
            .ok_or(CoreError::TitleNotFound)
    }

    /// A chapter was read (reader or by hand): queue the new highest chapter (3.5).
    pub(crate) fn sync_after_read(&self, title_id: i64) {
        let queued = (|| -> Result<bool, CoreError> {
            let db = self.db.lock().unwrap();
            if db.settings()?.incognito {
                return Ok(false);
            }
            let Some((tracker, row)) = row_by_title(&db, title_id)? else {
                return Ok(false);
            };
            if row.removed {
                return Ok(false);
            }
            let Some(local) = local_progress(&db, title_id)? else {
                return Ok(false);
            };
            if crate::backup::held(&db, title_id, local)? {
                return Ok(false);
            }
            // A lowered progress still waiting goes out as what's read now.
            let waiting = pending_progress(&db, tracker, row.media_id)?;
            if waiting.is_some_and(|w| w != local)
                || (waiting.is_none() && local > row.progress.max(row.last_synced.unwrap_or(0)))
            {
                enqueue(
                    &db,
                    tracker,
                    row.media_id,
                    SyncKind::Progress,
                    &local.to_string(),
                )?;
                return Ok(true);
            }
            Ok(false)
        })()
        .unwrap_or(false);
        if queued {
            self.emit(CoreEvent::TrackersChanged);
            self.sync_ctl.schedule();
        }
    }

    /// Puts a newly added library title on the tracker list in the background (M2).
    pub(crate) fn request_track(&self, title_id: i64) {
        if cfg!(test) {
            let _ = self.track_added_now(title_id);
            return;
        }
        self.sync_ctl.request_track(title_id);
    }

    /// The user marked chapters unread: the tracker follows when the highest chapter read is now
    /// lower than its progress (decision 27). Only this explicit action lowers the tracker; a
    /// source with fewer chapters than the tracker never does.
    pub(crate) fn sync_after_unread(&self, title_id: i64) {
        let queued = (|| -> Result<bool, CoreError> {
            let db = self.db.lock().unwrap();
            if db.settings()?.incognito {
                return Ok(false);
            }
            let Some((tracker, row)) = row_by_title(&db, title_id)? else {
                return Ok(false);
            };
            if row.removed {
                return Ok(false);
            }
            let local = local_progress(&db, title_id)?.unwrap_or(0);
            let current = pending_progress(&db, tracker, row.media_id)?.unwrap_or(row.progress);
            if local >= current {
                return Ok(false);
            }
            enqueue(
                &db,
                tracker,
                row.media_id,
                SyncKind::Progress,
                &local.to_string(),
            )?;
            Ok(true)
        })()
        .unwrap_or(false);
        if queued {
            self.emit(CoreEvent::TrackersChanged);
            self.sync_ctl.schedule();
        }
    }

    /// A library title's folders changed: a new tracker folder is a status change (3.2).
    pub(crate) fn sync_after_folders(&self, title_id: i64) {
        let queued = (|| -> Result<bool, CoreError> {
            let db = self.db.lock().unwrap();
            let Some((tracker, row)) = row_by_title(&db, title_id)? else {
                return Ok(false);
            };
            if row.removed {
                return Ok(false);
            }
            let Some(status) = folder_status(&db, title_id)? else {
                return Ok(false);
            };
            if status.to_anilist() == row.remote_status {
                db.conn.execute(
                    "DELETE FROM sync_queue WHERE tracker = ?1 AND media_id = ?2 AND kind = 'status'",
                    params![tracker.key(), row.media_id],
                )?;
                return Ok(false);
            }
            enqueue(&db, tracker, row.media_id, SyncKind::Status, status.to_anilist())?;
            Ok(true)
        })()
        .unwrap_or(false);
        if queued {
            self.emit(CoreEvent::TrackersChanged);
            self.sync_ctl.schedule();
        }
    }

    /// The user removed a linked title from the library: remove it from the tracker list too
    /// (decision 24). Only this explicit removal does that; uninstalling a source, signing out or
    /// losing the data folder never do.
    pub(crate) fn sync_before_remove(&self, title_id: i64) {
        let queued = (|| -> Result<bool, CoreError> {
            let db = self.db.lock().unwrap();
            let Some((tracker, row)) = row_by_title(&db, title_id)? else {
                return Ok(false);
            };
            if row.removed {
                // Already gone from the tracker: just stop tracking it.
                db.conn.execute(
                    "DELETE FROM tracker_entry WHERE tracker = ?1 AND media_id = ?2",
                    params![tracker.key(), row.media_id],
                )?;
                return Ok(false);
            }
            enqueue(&db, tracker, row.media_id, SyncKind::Remove, "")?;
            db.conn.execute(
                "UPDATE tracker_entry SET title_id = NULL WHERE tracker = ?1 AND media_id = ?2",
                params![tracker.key(), row.media_id],
            )?;
            Ok(true)
        })()
        .unwrap_or(false);
        if queued {
            self.emit(CoreEvent::TrackersChanged);
            self.sync_ctl.schedule();
        }
    }

    /// Chapters of a linked title were stored: apply the tracker's progress to them (3.5 "opening
    /// a title page"), without the network.
    pub(crate) fn sync_after_chapters(&self, title_id: i64) {
        let (changed, queued) = (|| -> Result<(bool, bool), CoreError> {
            let mut db = self.db.lock().unwrap();
            let Some((tracker, row)) = row_by_title(&db, title_id)? else {
                return Ok((false, false));
            };
            if row.removed || !in_library(&db, title_id)? {
                return Ok((false, false));
            }
            apply_progress(&mut db, tracker, &row, title_id)
        })()
        .unwrap_or((false, false));
        if changed {
            self.emit(CoreEvent::LibraryChanged);
        }
        if queued {
            self.sync_ctl.schedule();
        }
    }

    /// Sends the queue, oldest first. Stops at the first network error or sign-out (the rest
    /// waits for the next trigger). Nothing goes out before a backup of the list exists, or in
    /// incognito mode. Returns how many were sent and why it stopped early.
    pub(crate) fn send_queue(&self, tracker: Tracker) -> (u32, Option<String>) {
        let _busy = self.sync_ctl.busy.lock().unwrap();
        self.send_queue_locked(tracker)
    }

    pub(crate) fn send_queue_locked(&self, tracker: Tracker) -> (u32, Option<String>) {
        let items = {
            let db = self.db.lock().unwrap();
            if db.settings().map(|s| s.incognito).unwrap_or(false) {
                return (0, None);
            }
            match queue_rows(&db, Some(tracker)) {
                Ok(items) if !items.is_empty() => items,
                _ => return (0, None),
            }
        };
        let note = |id: i64, error: &str| {
            let db = self.db.lock().unwrap();
            let _ = db.conn.execute(
                "UPDATE sync_queue SET attempts = attempts + 1, error = ?2 WHERE id = ?1",
                params![id, error],
            );
        };
        let has_backup = self
            .db
            .lock()
            .unwrap()
            .get(&backup_key(tracker))
            .ok()
            .flatten()
            .is_some();
        if !has_backup {
            let msg = format!(
                "Waiting for a backup of your {} list (it's taken on the next sync)",
                tracker.name()
            );
            for i in &items {
                let db = self.db.lock().unwrap();
                let _ = db.conn.execute(
                    "UPDATE sync_queue SET error = ?2 WHERE id = ?1",
                    params![i.id, msg],
                );
            }
            self.emit(CoreEvent::TrackersChanged);
            return (0, Some(msg));
        }
        let Some(token) = tracker::token(tracker) else {
            let msg = format!("Sign in to {} again", tracker.name());
            for i in &items {
                note(i.id, &msg);
            }
            self.emit(CoreEvent::TrackersChanged);
            return (0, Some(msg));
        };
        let mut sent = 0;
        let mut stopped = None;
        for (n, item) in items.iter().enumerate() {
            if n > 0 {
                std::thread::sleep(SEND_GAP);
            }
            let before = {
                let db = self.db.lock().unwrap();
                row_by_media(&db, tracker, item.media_id).ok().flatten()
            };
            let entry_id = before.as_ref().and_then(|r| r.entry_id);
            let result = if tracker == Tracker::AniList {
                send_one(&token, item, entry_id)
            } else {
                self.send_by_hand(tracker, item, before.as_ref())
            };
            match result {
                Ok(data) => {
                    let db = self.db.lock().unwrap();
                    let saved = &data["SaveMediaListEntry"];
                    if let Some(b) = &before {
                        let _ = crate::synclog::log_sent(&db, tracker, item, b);
                    }
                    let _ = match item.kind {
                        SyncKind::Remove => db.conn.execute(
                            "DELETE FROM tracker_entry WHERE tracker = ?1 AND media_id = ?2",
                            params![tracker.key(), item.media_id],
                        ),
                        SyncKind::Score => db.conn.execute(
                            "UPDATE tracker_entry SET score = ?3, local_only = 0,
                                updated_at = COALESCE(?4, updated_at)
                             WHERE tracker = ?1 AND media_id = ?2",
                            params![
                                tracker.key(),
                                item.media_id,
                                item.value.parse::<f64>().unwrap_or(0.0),
                                saved["updatedAt"].as_i64()
                            ],
                        ),
                        _ => db.conn.execute(
                            "UPDATE tracker_entry SET
                                entry_id = COALESCE(?3, entry_id),
                                remote_status = COALESCE(?4, remote_status),
                                progress = COALESCE(?5, progress),
                                last_synced_progress = COALESCE(?5, last_synced_progress),
                                updated_at = COALESCE(?6, updated_at), local_only = 0
                             WHERE tracker = ?1 AND media_id = ?2",
                            params![
                                tracker.key(),
                                item.media_id,
                                saved["id"].as_i64(),
                                saved["status"].as_str(),
                                saved["progress"].as_i64(),
                                saved["updatedAt"].as_i64()
                            ],
                        ),
                    };
                    // A newer change coalesced into this row while it was on its way stays queued.
                    let _ = db.conn.execute(
                        "DELETE FROM sync_queue WHERE id = ?1 AND value = ?2",
                        params![item.id, item.value],
                    );
                    sent += 1;
                }
                Err(e @ (CoreError::TrackerSignedOut(_) | CoreError::Network(_))) => {
                    let msg = e.to_string();
                    note(item.id, &msg);
                    stopped = Some(msg);
                    break;
                }
                // Already gone from the list (deleted on AniList meanwhile): the removal is done.
                Err(CoreError::Tracker(m))
                    if item.kind == SyncKind::Remove
                        && (m.contains("validation") || m.contains("Not Found")) =>
                {
                    let db = self.db.lock().unwrap();
                    let _ = db.conn.execute(
                        "DELETE FROM tracker_entry WHERE tracker = ?1 AND media_id = ?2",
                        params![tracker.key(), item.media_id],
                    );
                    let _ = db
                        .conn
                        .execute("DELETE FROM sync_queue WHERE id = ?1", [item.id]);
                }
                Err(e) => note(item.id, &e.to_string()),
            }
        }
        self.emit(CoreEvent::TrackersChanged);
        (sent, stopped)
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    #[test]
    fn reconcile_follows_design_3_2() {
        // Tracker ahead: mark local read up to it.
        assert_eq!(
            reconcile(Some(10), 12, Some(10)),
            Reconcile::MarkReadUpTo(12)
        );
        // Nothing read here yet (fresh install): take the tracker's, never send a lower one.
        assert_eq!(reconcile(None, 40, None), Reconcile::MarkReadUpTo(40));
        assert_eq!(reconcile(None, 0, None), Reconcile::Nothing);
        // Comicly ahead: push.
        assert_eq!(reconcile(Some(15), 12, Some(12)), Reconcile::Push(15));
        assert_eq!(reconcile(Some(5), 0, None), Reconcile::Push(5));
        // Lowered on the tracker below what was last synced: a re-read, follow it.
        assert_eq!(reconcile(Some(20), 3, Some(20)), Reconcile::ClearAbove(3));
        // Equal.
        assert_eq!(reconcile(Some(7), 7, Some(7)), Reconcile::Nothing);
    }

    #[test]
    fn a_oneshot_numbered_0_or_not_at_all_counts_as_chapter_1() {
        let core = Core::in_memory().unwrap();
        let mut db = core.db.lock().unwrap();
        let sql = |db: &Db, s: &str| db.conn.execute(s, []).unwrap();
        sql(
            &db,
            "INSERT INTO title (id, source_id, source_key, name) VALUES (900, 's', 'one', 'One')",
        );
        sql(
            &db,
            "INSERT INTO chapter (title_id, key, sort, name, number) VALUES (900, 'a', 0, NULL, 0)",
        );
        assert_eq!(local_progress(&db, 900).unwrap(), None);
        db.mark_read(900, &["a".into()], true).unwrap();
        // So far only a prologue.
        assert_eq!(local_progress(&db, 900).unwrap(), Some(0));
        for how in [
            "UPDATE chapter SET name = 'Oneshot' WHERE title_id = 900",
            "UPDATE chapter SET name = 'The One-Shot', number = NULL WHERE title_id = 900",
            "UPDATE chapter SET name = NULL WHERE title_id = 900",
        ] {
            sql(&db, how);
            if how.contains("name = NULL") {
                assert_eq!(local_progress(&db, 900).unwrap(), None);
                sql(&db, "UPDATE title SET status = 2 WHERE id = 900");
            }
            assert_eq!(local_progress(&db, 900).unwrap(), Some(1), "{how}");
        }
        // The tracker's 1 reads it, its 0 makes it unread.
        assert_eq!(chapter_keys(&db, 900, "number < ?2", 1).unwrap(), ["a"]);
        assert_eq!(chapter_keys(&db, 900, "number >= ?2", 0).unwrap(), ["a"]);
        // A second chapter: an ordinary series again.
        sql(
            &db,
            "INSERT INTO chapter (title_id, key, sort, number) VALUES (900, 'b', 1, 1)",
        );
        sql(
            &db,
            "UPDATE chapter SET number = 0 WHERE key = 'a' AND title_id = 900",
        );
        assert_eq!(local_progress(&db, 900).unwrap(), Some(0));
        assert_eq!(
            chapter_keys(&db, 900, "number < ?2", 1).unwrap(),
            ["a", "b"]
        );
    }

    #[test]
    fn another_account_starts_clean() {
        let core = Core::in_memory().unwrap();
        let db = core.db.lock().unwrap();
        switch_account(&db, Tracker::AniList, 7).unwrap();
        db.conn.execute("INSERT INTO tracker_entry (tracker, media_id, title, remote_status) VALUES ('anilist', 1, 'One', 'CURRENT')", []).unwrap();
        enqueue(&db, Tracker::AniList, 1, SyncKind::Progress, "4").unwrap();
        enqueue(&db, Tracker::AniList, 1, SyncKind::Progress, "2").unwrap();
        // Coalesced: one row, the newest value (a lower one comes from marking unread).
        assert_eq!(
            queue_rows(&db, None)
                .unwrap()
                .iter()
                .map(|q| q.value.clone())
                .collect::<Vec<_>>(),
            ["2"]
        );
        // Same account again: kept.
        switch_account(&db, Tracker::AniList, 7).unwrap();
        assert_eq!(queue_rows(&db, None).unwrap().len(), 1);
        // Someone else: their list must not get these changes.
        switch_account(&db, Tracker::AniList, 8).unwrap();
        assert!(queue_rows(&db, None).unwrap().is_empty());
        assert!(rows_where(&db, "1 = 1", []).unwrap().is_empty());
    }

    /// The fake list: (media id, list entry id, status, progress).
    type Remote = Arc<Mutex<Vec<(i64, i64, &'static str, u32)>>>;
    type Calls = Arc<Mutex<Vec<(String, Value)>>>;
    /// What AniList's search finds: (media id, title).
    type Found = Arc<Mutex<Vec<(i64, String)>>>;

    /// The tracker fake and tokens are global: tests that use them take turns.
    pub(crate) static TRACKER_TESTS: Mutex<()> = Mutex::new(());

    fn fake_anilist(remote: Remote, calls: Calls) {
        fake_anilist_with(remote, calls, Arc::new(Mutex::new(Vec::new())));
    }

    fn fake_anilist_with(remote: Remote, calls: Calls, found: Found) {
        *tracker::fake().lock().unwrap() = Some(Box::new(move |query: &str, vars: &Value| {
            if query.contains("Page(") {
                let media: Vec<Value> = found.lock().unwrap().iter().map(|(id, t)| json!({
                    "id": id, "format": "MANGA", "title": { "userPreferred": t }, "mediaListEntry": null
                })).collect();
                return json!({ "data": { "Page": { "media": media } } });
            }
            if query.contains("MediaListCollection") {
                let entries: Vec<Value> = remote.lock().unwrap().iter().map(|(m, id, st, p)| json!({
                    "id": id, "status": st, "progress": p, "progressVolumes": 0, "score": 0, "updatedAt": 1,
                    "media": { "id": m, "chapters": null, "title": { "userPreferred": format!("Title {m}") } }
                })).collect();
                return json!({ "data": { "MediaListCollection": { "lists": [ { "entries": entries } ] } } });
            }
            if query.contains("MediaList(") {
                let media = vars["mediaId"].as_i64();
                return match remote.lock().unwrap().iter().find(|e| Some(e.0) == media) {
                    Some((_, _, st, p)) => {
                        json!({ "data": { "MediaList": { "status": st, "progress": p, "score": 7 } } })
                    }
                    None => {
                        json!({ "data": { "MediaList": null }, "errors": [ { "message": "Not Found.", "status": 404 } ] })
                    }
                };
            }
            let kind = if query.contains("DeleteMediaListEntry") {
                "delete"
            } else if query.contains("$progress") {
                "progress"
            } else if query.contains("$score") {
                "score"
            } else {
                "status"
            };
            calls.lock().unwrap().push((kind.to_string(), vars.clone()));
            let mut r = remote.lock().unwrap();
            if kind == "delete" {
                let id = vars["id"].as_i64();
                r.retain(|e| Some(e.1) != id);
                return json!({ "data": { "DeleteMediaListEntry": { "deleted": true } } });
            }
            let media = vars["mediaId"].as_i64().unwrap();
            if !r.iter().any(|e| e.0 == media) {
                // Saving a title that isn't on the list creates its entry.
                r.push((media, 900 + media, "PLANNING", 0));
            }
            let e = r.iter_mut().find(|e| e.0 == media).unwrap();
            if let Some(p) = vars["progress"].as_u64() {
                e.3 = p as u32;
            }
            if let Some(st) = vars["status"].as_str() {
                e.2 = Box::leak(st.to_string().into_boxed_str());
            }
            json!({ "data": { "SaveMediaListEntry": { "id": e.1, "status": e.2, "progress": e.3, "updatedAt": 2 } } })
        }));
    }

    fn read_keys(core: &Core, title_id: i64) -> Vec<String> {
        let db = core.db.lock().unwrap();
        let mut keys: Vec<String> = db
            .progress(title_id)
            .unwrap()
            .into_iter()
            .filter(|p| p.read)
            .map(|p| p.chapter_key)
            .collect();
        keys.sort();
        keys
    }

    fn folder_of(core: &Core, key: &str) -> i64 {
        core.folders()
            .unwrap()
            .into_iter()
            .find(|f| f.status_key.as_deref() == Some(key))
            .unwrap()
            .id
    }

    #[test]
    fn pulls_links_pushes_and_removes() {
        let _turn = TRACKER_TESTS.lock().unwrap_or_else(|e| e.into_inner());
        let remote: Remote = Arc::new(Mutex::new(vec![
            (1, 11, "CURRENT", 3),
            (2, 12, "PLANNING", 0),
        ]));
        let calls: Calls = Arc::new(Mutex::new(Vec::new()));
        fake_anilist(remote.clone(), calls.clone());
        let core = Core::in_memory().unwrap();
        let account = crate::TrackerAccount {
            tracker: Tracker::AniList,
            user_id: 7,
            name: "reader".into(),
            avatar_url: None,
            expires_at: None,
        };
        tracker::save_account(&core.db.lock().unwrap(), Some(&account), Tracker::AniList).unwrap();
        tracker::set_token(Tracker::AniList, Some("t".into()));

        // First pull: both entries come in unlinked, a backup is written, nothing is sent.
        let r = core.tracker_sync(Tracker::AniList, true).unwrap().unwrap();
        assert_eq!((r.added, r.unlinked, r.sent, r.queued), (2, 2, 0, 0));
        let backup = core.tracker_backup_path(Tracker::AniList).unwrap().unwrap();
        assert!(std::fs::read_to_string(&backup)
            .unwrap()
            .contains("MediaListCollection"));
        assert!(std::fs::read_dir(core.tracker_backup_folder())
            .unwrap()
            .flatten()
            .any(|f| f
                .file_name()
                .to_string_lossy()
                .starts_with("anilist-first-")));
        // Within 5 minutes an unforced sync does nothing.
        assert!(core
            .tracker_sync(Tracker::AniList, false)
            .unwrap()
            .is_none());

        // Link: into Reading, chapters 1-3 read from the tracker; nothing goes out.
        let id = core
            .tracker_link(
                Tracker::AniList,
                1,
                crate::source::demo::MAIN_ID.into(),
                "demo-1".into(),
            )
            .unwrap();
        assert_eq!(
            core.title_folders(id).unwrap(),
            vec![folder_of(&core, "reading")]
        );
        assert_eq!(read_keys(&core, id), ["demo-1-1", "demo-1-2", "demo-1-3"]);
        assert_eq!(core.tracker_title(id).unwrap().unwrap().media_id, 1);
        assert!(core.sync_queue(None).unwrap().is_empty());

        // Reading chapter 5 queues progress 5; marking it unread again lowers it back to 3
        // (decision 27), reading it again makes it 5 again.
        let ch5 = crate::Chapter {
            key: "demo-1-5".into(),
            title: None,
            number: Some(5.0),
            volume: None,
            date_uploaded: None,
            scanlators: vec![],
            lang: None,
            url: None,
            thumbnail: None,
            locked: false,
        };
        core.record_progress(
            crate::source::demo::MAIN_ID.into(),
            "demo-1".into(),
            ch5,
            9,
            10,
        )
        .unwrap();
        let q = core.sync_queue(None).unwrap();
        assert_eq!(
            (q.len(), q[0].kind, q[0].value.as_str()),
            (1, SyncKind::Progress, "5")
        );
        core.mark_read(
            crate::source::demo::MAIN_ID.into(),
            "demo-1".into(),
            vec!["demo-1-5".into()],
            false,
        )
        .unwrap();
        assert_eq!(core.sync_queue(None).unwrap()[0].value, "3");
        core.mark_read(
            crate::source::demo::MAIN_ID.into(),
            "demo-1".into(),
            vec!["demo-1-5".into()],
            true,
        )
        .unwrap();
        assert_eq!(core.sync_queue(None).unwrap()[0].value, "5");
        assert_eq!(core.tracker_send_now(Tracker::AniList).unwrap(), 1);
        assert_eq!(calls.lock().unwrap()[0].1["progress"], 5);
        assert_eq!(core.tracker_title(id).unwrap().unwrap().progress, 5);

        // Moving to Completed sends the status.
        core.set_title_folders(id, vec![folder_of(&core, "completed")])
            .unwrap();
        assert_eq!(core.sync_queue(None).unwrap()[0].value, "COMPLETED");
        core.tracker_send_now(Tracker::AniList).unwrap();
        assert_eq!(calls.lock().unwrap()[1].1["status"], "COMPLETED");

        // Lowered on AniList (a re-read): followed, marks above 2 cleared, nothing sent back.
        remote.lock().unwrap()[0] = (1, 11, "CURRENT", 2);
        let r = core.tracker_sync(Tracker::AniList, true).unwrap().unwrap();
        assert_eq!((r.updated, r.sent), (1, 0));
        assert_eq!(read_keys(&core, id), ["demo-1-1", "demo-1-2"]);
        assert_eq!(
            core.title_folders(id).unwrap(),
            vec![folder_of(&core, "reading")]
        );
        assert_eq!(calls.lock().unwrap().len(), 2);

        // Removed on AniList: kept here and flagged.
        remote.lock().unwrap().retain(|e| e.0 != 2);
        let r = core.tracker_sync(Tracker::AniList, true).unwrap().unwrap();
        assert_eq!(r.flagged, 1);
        assert!(core
            .tracker_titles(Tracker::AniList)
            .unwrap()
            .iter()
            .any(|t| t.media_id == 2 && t.removed));

        // Incognito: reading queues nothing.
        let mut settings = core.settings().unwrap();
        settings.incognito = true;
        core.set_settings(settings.clone()).unwrap();
        core.mark_read(
            crate::source::demo::MAIN_ID.into(),
            "demo-1".into(),
            vec!["demo-1-9".into()],
            true,
        )
        .unwrap();
        assert!(core.sync_queue(None).unwrap().is_empty());
        settings.incognito = false;
        core.set_settings(settings).unwrap();

        // Removing from the library removes it on AniList too (decision 24).
        core.remove_from_library(id).unwrap();
        let q = core.sync_queue(None).unwrap();
        assert_eq!((q.len(), q[0].kind), (1, SyncKind::Remove));
        // The removal still waiting: a pull doesn't bring the title back.
        core.tracker_sync(Tracker::AniList, true).unwrap();
        let calls_now = calls.lock().unwrap().clone();
        let (kind, vars) = calls_now.last().unwrap();
        assert_eq!((kind.as_str(), vars["id"].as_i64()), ("delete", Some(11)));
        assert!(core
            .tracker_titles(Tracker::AniList)
            .unwrap()
            .iter()
            .all(|t| t.media_id != 1));

        // Signed out: changes wait.
        tracker::set_token(Tracker::AniList, None);
        assert!(matches!(
            core.tracker_sync(Tracker::AniList, true),
            Err(CoreError::TrackerSignedOut(_))
        ));
    }

    /// AniList ahead of the source's chapters: the first pull marks what there is, later pulls
    /// change nothing (no "updated", no new activity).
    #[test]
    fn tracker_ahead_of_the_source_settles() {
        let _turn = TRACKER_TESTS.lock().unwrap_or_else(|e| e.into_inner());
        let remote: Remote = Arc::new(Mutex::new(vec![(1, 11, "CURRENT", 999)]));
        let calls: Calls = Arc::new(Mutex::new(Vec::new()));
        let found: Found = Arc::new(Mutex::new(Vec::new()));
        fake_anilist_with(remote, calls, found);
        let core = Core::in_memory().unwrap();
        let account = crate::TrackerAccount {
            tracker: Tracker::AniList,
            user_id: 7,
            name: "reader".into(),
            avatar_url: None,
            expires_at: None,
        };
        tracker::save_account(&core.db.lock().unwrap(), Some(&account), Tracker::AniList).unwrap();
        tracker::set_token(Tracker::AniList, Some("t".into()));
        core.tracker_sync(Tracker::AniList, true).unwrap();
        let id = core
            .tracker_link(
                Tracker::AniList,
                1,
                crate::source::demo::MAIN_ID.into(),
                "demo-1".into(),
            )
            .unwrap();
        let all_read = read_keys(&core, id).len();
        assert!(all_read > 0);
        let logged = core.sync_log(500).unwrap().len();
        for _ in 0..2 {
            let r = core.tracker_sync(Tracker::AniList, true).unwrap().unwrap();
            assert_eq!((r.updated, r.sent), (0, 0));
        }
        assert_eq!(core.sync_log(500).unwrap().len(), logged);
        assert_eq!(read_keys(&core, id).len(), all_read);
        assert!(core.sync_queue(None).unwrap().is_empty());
    }

    /// Title page opens: one entry is fetched and applied like a full pull (raised, lowered,
    /// status moved, removed on the tracker), and nothing else is touched.
    #[test]
    fn pull_title_applies_one_entry() {
        let _turn = TRACKER_TESTS.lock().unwrap_or_else(|e| e.into_inner());
        let remote: Remote = Arc::new(Mutex::new(vec![(1, 11, "CURRENT", 3)]));
        let calls: Calls = Arc::new(Mutex::new(Vec::new()));
        let found: Found = Arc::new(Mutex::new(Vec::new()));
        fake_anilist_with(remote.clone(), calls.clone(), found);
        let core = Core::in_memory().unwrap();
        let account = crate::TrackerAccount {
            tracker: Tracker::AniList,
            user_id: 7,
            name: "reader".into(),
            avatar_url: None,
            expires_at: None,
        };
        tracker::save_account(&core.db.lock().unwrap(), Some(&account), Tracker::AniList).unwrap();
        tracker::set_token(Tracker::AniList, Some("t".into()));
        core.tracker_sync(Tracker::AniList, true).unwrap();
        let id = core
            .tracker_link(
                Tracker::AniList,
                1,
                crate::source::demo::MAIN_ID.into(),
                "demo-1".into(),
            )
            .unwrap();
        assert_eq!(read_keys(&core, id).len(), 3);
        // Nothing changed on the tracker: nothing changes here.
        assert!(!core.tracker_pull_title(id).unwrap());

        // Raised on the tracker.
        remote.lock().unwrap()[0].3 = 6;
        assert!(core.tracker_pull_title(id).unwrap());
        assert_eq!(read_keys(&core, id).len(), 6);
        // Lowered on the tracker (a re-read): the chapters above it are unread again.
        remote.lock().unwrap()[0].3 = 2;
        assert!(core.tracker_pull_title(id).unwrap());
        assert_eq!(read_keys(&core, id).len(), 2);
        // Status changed on the tracker: the title moves folder.
        remote.lock().unwrap()[0].2 = "PAUSED";
        assert!(core.tracker_pull_title(id).unwrap());
        assert_eq!(
            folder_status(&core.db.lock().unwrap(), id).unwrap(),
            Some(TrackerStatus::OnHold)
        );
        let score: f64 = core
            .db
            .lock()
            .unwrap()
            .conn
            .query_row(
                "SELECT score FROM tracker_entry WHERE media_id = 1",
                [],
                |r| r.get(0),
            )
            .unwrap();
        assert_eq!(score, 7.0);
        // The pulls sent nothing.
        assert!(calls.lock().unwrap().is_empty());
        // Removed on the tracker: flagged and kept, like a full pull.
        remote.lock().unwrap().clear();
        assert!(core.tracker_pull_title(id).unwrap());
        assert!(core.tracker_title(id).unwrap().unwrap().removed);
        assert!(in_library(&core.db.lock().unwrap(), id).unwrap());
        // A title that isn't linked asks nothing.
        assert!(!core.tracker_pull_title(id + 1000).unwrap());
    }

    /// W5.4: every chapter read, Completed folder, and both sent to AniList.
    #[test]
    fn mark_title_completed_reads_moves_and_sends() {
        let _turn = TRACKER_TESTS.lock().unwrap_or_else(|e| e.into_inner());
        let remote: Remote = Arc::new(Mutex::new(vec![(1, 11, "CURRENT", 2)]));
        let calls: Calls = Arc::new(Mutex::new(Vec::new()));
        let found: Found = Arc::new(Mutex::new(Vec::new()));
        fake_anilist_with(remote, calls.clone(), found);
        let core = Core::in_memory().unwrap();
        let account = crate::TrackerAccount {
            tracker: Tracker::AniList,
            user_id: 7,
            name: "reader".into(),
            avatar_url: None,
            expires_at: None,
        };
        tracker::save_account(&core.db.lock().unwrap(), Some(&account), Tracker::AniList).unwrap();
        tracker::set_token(Tracker::AniList, Some("t".into()));
        core.tracker_sync(Tracker::AniList, true).unwrap();
        let id = core
            .tracker_link(
                Tracker::AniList,
                1,
                crate::source::demo::MAIN_ID.into(),
                "demo-1".into(),
            )
            .unwrap();
        let chapters = core
            .chapters(crate::source::demo::MAIN_ID.into(), "demo-1".into())
            .unwrap();
        let last = chapters
            .iter()
            .filter_map(|c| c.number)
            .fold(0f32, f32::max) as u32;

        core.mark_title_completed(id).unwrap();
        assert_eq!(read_keys(&core, id).len(), chapters.len());
        assert_eq!(
            core.title_folders(id).unwrap(),
            vec![folder_of(&core, "completed")]
        );
        let queue: Vec<String> = core
            .sync_queue(None)
            .unwrap()
            .into_iter()
            .map(|q| q.value)
            .collect();
        assert!(queue.contains(&last.to_string()), "{queue:?}");
        assert!(queue.contains(&"COMPLETED".to_string()), "{queue:?}");
        core.tracker_send_now(Tracker::AniList).unwrap();
        let sent = calls.lock().unwrap();
        assert!(sent.iter().any(|c| c.1["progress"] == last));
        assert!(sent.iter().any(|c| c.1["status"] == "COMPLETED"));
        drop(sent);
        assert!(matches!(
            core.mark_title_completed(999_999),
            Err(CoreError::TitleNotFound)
        ));
    }

    #[test]
    fn logs_undoes_and_tracks_added_titles() {
        use crate::SyncLogKind as K;
        let _turn = TRACKER_TESTS.lock().unwrap_or_else(|e| e.into_inner());
        let main = || crate::source::demo::MAIN_ID.to_string();
        let remote: Remote = Arc::new(Mutex::new(vec![(1, 11, "CURRENT", 3)]));
        let calls: Calls = Arc::new(Mutex::new(Vec::new()));
        let found: Found = Arc::new(Mutex::new(Vec::new()));
        fake_anilist_with(remote.clone(), calls.clone(), found.clone());
        let core = Core::in_memory().unwrap();
        let account = crate::TrackerAccount {
            tracker: Tracker::AniList,
            user_id: 7,
            name: "reader".into(),
            avatar_url: None,
            expires_at: None,
        };
        tracker::save_account(&core.db.lock().unwrap(), Some(&account), Tracker::AniList).unwrap();
        tracker::set_token(Tracker::AniList, Some("t".into()));

        // The first pull isn't logged title by title.
        core.tracker_sync(Tracker::AniList, true).unwrap();
        assert!(core.sync_log(50).unwrap().is_empty());
        // Linking marks 1-3 read: logged, but a fresh link has nothing to undo.
        let id = core
            .tracker_link(Tracker::AniList, 1, main(), "demo-1".into())
            .unwrap();
        let log = core.sync_log(50).unwrap();
        assert_eq!(
            (log[0].kind, log[0].value.as_str(), log[0].can_undo),
            (K::ProgressPulled, "3", false)
        );

        // Unread lowers AniList (decision 27); a pull before it's sent doesn't mark it read again.
        core.mark_read(main(), "demo-1".into(), vec!["demo-1-3".into()], false)
            .unwrap();
        assert_eq!(core.sync_queue(None).unwrap()[0].value, "2");
        core.tracker_sync(Tracker::AniList, true).unwrap();
        assert_eq!(read_keys(&core, id), ["demo-1-1", "demo-1-2"]);
        assert_eq!(remote.lock().unwrap()[0].3, 2);
        let sent = core.sync_log(1).unwrap().remove(0);
        assert_eq!(
            (
                sent.kind,
                sent.value.as_str(),
                sent.previous.as_deref(),
                sent.can_undo
            ),
            (K::ProgressSent, "2", Some("3"), true)
        );

        // Undo: back to 3 here and on AniList; the row shows as undone.
        core.sync_undo(sent.id).unwrap();
        assert_eq!(read_keys(&core, id), ["demo-1-1", "demo-1-2", "demo-1-3"]);
        core.tracker_send_now(Tracker::AniList).unwrap();
        assert_eq!(remote.lock().unwrap()[0].3, 3);
        let log = core.sync_log(50).unwrap();
        assert!(log
            .iter()
            .any(|l| l.id == sent.id && l.undone && !l.can_undo));
        assert!(core.sync_undo(sent.id).is_err());

        // The tracking sheet: status moves the folder, score is sent.
        core.tracker_update(id, Some(TrackerStatus::OnHold), None, Some(8.5))
            .unwrap();
        assert_eq!(
            core.title_folders(id).unwrap(),
            vec![folder_of(&core, "on_hold")]
        );
        core.tracker_send_now(Tracker::AniList).unwrap();
        assert_eq!(remote.lock().unwrap()[0].2, "PAUSED");
        assert!(calls
            .lock()
            .unwrap()
            .iter()
            .any(|(k, v)| k == "score" && v["score"] == 8.5));
        let status = core.sync_log(50).unwrap();
        let status = status.iter().find(|l| l.kind == K::StatusSent).unwrap();
        assert_eq!(status.previous.as_deref(), Some("CURRENT"));
        core.sync_undo(status.id).unwrap();
        assert_eq!(
            core.title_folders(id).unwrap(),
            vec![folder_of(&core, "reading")]
        );
        core.tracker_send_now(Tracker::AniList).unwrap();
        assert_eq!(remote.lock().unwrap()[0].2, "CURRENT");

        // Adding a title from a source puts it on AniList when the match is confident (M2).
        let name = core.manga_details(main(), "demo-2".into()).unwrap().title;
        found.lock().unwrap().push((50, name.clone()));
        found
            .lock()
            .unwrap()
            .push((51, format!("{name} Side Stories Collection")));
        let id2 = core
            .add_to_library(main(), "demo-2".into(), vec![])
            .unwrap();
        assert_eq!(core.tracker_title(id2).unwrap().unwrap().media_id, 50);
        assert_eq!(
            core.title_folders(id2).unwrap(),
            vec![folder_of(&core, "planning")]
        );
        // A pull before the entry is sent doesn't flag it as removed on AniList.
        let r = core.tracker_sync(Tracker::AniList, true).unwrap().unwrap();
        assert_eq!(r.flagged, 0);
        assert!(remote
            .lock()
            .unwrap()
            .iter()
            .any(|e| e.0 == 50 && e.2 == "PLANNING"));
        let created = core.sync_log(50).unwrap();
        let created = created
            .iter()
            .find(|l| l.kind == K::Created)
            .unwrap()
            .clone();
        assert_eq!(created.title_id, Some(id2));
        // Undo: off the list again, the title stays in the library, not tracked.
        core.sync_undo(created.id).unwrap();
        core.tracker_send_now(Tracker::AniList).unwrap();
        assert!(remote.lock().unwrap().iter().all(|e| e.0 != 50));
        assert!(core.tracker_title(id2).unwrap().is_none());
        assert!(core
            .library(None)
            .unwrap()
            .iter()
            .any(|t| t.title_id == id2 && !t.tracked));

        // No confident match: nothing is created.
        found.lock().unwrap().clear();
        found
            .lock()
            .unwrap()
            .push((60, "Something Else Entirely".into()));
        let id3 = core
            .add_to_library(main(), "demo-3".into(), vec![])
            .unwrap();
        assert!(core.tracker_title(id3).unwrap().is_none());

        // Removing from the library removes it on AniList; undo puts it back as it was.
        core.remove_from_library(id).unwrap();
        core.tracker_send_now(Tracker::AniList).unwrap();
        assert!(remote.lock().unwrap().iter().all(|e| e.0 != 1));
        let removed = core.sync_log(50).unwrap();
        let removed = removed
            .iter()
            .find(|l| l.kind == K::Removed)
            .unwrap()
            .clone();
        core.sync_undo(removed.id).unwrap();
        core.tracker_send_now(Tracker::AniList).unwrap();
        let back = remote
            .lock()
            .unwrap()
            .iter()
            .find(|e| e.0 == 1)
            .cloned()
            .unwrap();
        assert_eq!((back.2, back.3), ("CURRENT", 3));
        tracker::set_token(Tracker::AniList, None);
    }
}
