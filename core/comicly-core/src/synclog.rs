//! M3 slice 4: the sync log behind the Sync center (L8) and its undo, edits from the tracking sheet
//! (M6), tracker search, and tracking a library title on the preferred tracker (M2: "Add" puts
//! the title on the tracker too).
//!
//! Every change that goes to or comes from the tracker writes a `sync_log` row (system design:
//! "every sync change writes a sync_log row with an undo payload"). Undo never edits the log; it
//! makes the opposite change the normal way (queue + send), so the next pull can't fight it.

use crate::db::Db;
use crate::db_m1::now;
use crate::matching::{normalize, pick};
use crate::sync::{self, enqueue, Row, SyncKind, SyncQueueItem};
use crate::tracker::{self, Tracker, TrackerStatus};
use crate::{Core, CoreError, CoreEvent};
use rusqlite::{params, OptionalExtension};
use serde_json::{json, Value};

/// Log rows kept (the Sync center shows the newest).
const LOG_KEPT: i64 = 500;

/// What a sync log row records.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum SyncLogKind {
    /// A chapter number went to the tracker. `previous`: what the tracker had.
    ProgressSent,
    /// A status went to the tracker (`value`/`previous`: tracker statuses, e.g. CURRENT).
    StatusSent,
    ScoreSent,
    /// The title was put on the tracker list from here.
    Created,
    /// The title was removed from the tracker list from here.
    Removed,
    /// The tracker's progress was applied here (`previous`: highest chapter read here before).
    ProgressPulled,
    /// The tracker's status moved the title to another tracker folder.
    StatusPulled,
    /// New on the tracker list (`value`: its folder key).
    Added,
    /// Gone from the tracker list; kept here and flagged.
    RemovedOnTracker,
}

impl SyncLogKind {
    fn key(self) -> &'static str {
        match self {
            SyncLogKind::ProgressSent => "progress_sent",
            SyncLogKind::StatusSent => "status_sent",
            SyncLogKind::ScoreSent => "score_sent",
            SyncLogKind::Created => "created",
            SyncLogKind::Removed => "removed",
            SyncLogKind::ProgressPulled => "progress_pulled",
            SyncLogKind::StatusPulled => "status_pulled",
            SyncLogKind::Added => "added",
            SyncLogKind::RemovedOnTracker => "removed_on_tracker",
        }
    }

    fn from_key(k: &str) -> Option<Self> {
        Some(match k {
            "progress_sent" => SyncLogKind::ProgressSent,
            "status_sent" => SyncLogKind::StatusSent,
            "score_sent" => SyncLogKind::ScoreSent,
            "created" => SyncLogKind::Created,
            "removed" => SyncLogKind::Removed,
            "progress_pulled" => SyncLogKind::ProgressPulled,
            "status_pulled" => SyncLogKind::StatusPulled,
            "added" => SyncLogKind::Added,
            "removed_on_tracker" => SyncLogKind::RemovedOnTracker,
            _ => return None,
        })
    }
}

/// One line of recent activity in the Sync center.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SyncLogItem {
    pub id: i64,
    /// Unix seconds.
    pub at: i64,
    pub tracker: Tracker,
    pub media_id: i64,
    /// The library title, when the entry was linked to one at the time.
    pub title_id: Option<i64>,
    pub title: String,
    pub kind: SyncLogKind,
    /// Progress: the chapter. Status: the tracker's status (CURRENT, COMPLETED…). Score: the score.
    /// Added: the folder key (reading, planning…). Otherwise empty.
    pub value: String,
    /// The value before, when known.
    pub previous: Option<String>,
    /// `sync_undo` can reverse it.
    pub can_undo: bool,
    pub undone: bool,
}

/// A title found on a tracker (M8, and "Add" on M2).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TrackerSearchResult {
    pub tracker: Tracker,
    pub media_id: i64,
    pub title: String,
    pub alt_titles: Vec<String>,
    pub cover_url: Option<String>,
    /// MANGA, ONE_SHOT, NOVEL… (empty when unknown).
    pub format: String,
    /// 0 when unknown or ongoing.
    pub chapters: u32,
    pub year: Option<i32>,
    /// The tracker's publishing status (RELEASING, FINISHED…), empty when unknown.
    pub publishing_status: String,
    /// Already on the user's list, with this status.
    pub list_status: Option<TrackerStatus>,
    pub list_progress: u32,
    /// The list entry id when on the list.
    pub list_entry_id: Option<i64>,
}

// ---- writing the log ----------------------------------------------------------------------------

pub(crate) fn log(
    db: &Db,
    tracker: Tracker,
    media_id: i64,
    kind: SyncLogKind,
    value: &str,
    previous: Option<String>,
    undo: Option<Value>,
) -> Result<(), CoreError> {
    let (title, title_id): (String, Option<i64>) = db
        .conn
        .query_row(
            "SELECT title, title_id FROM tracker_entry WHERE tracker = ?1 AND media_id = ?2",
            params![tracker.key(), media_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()?
        .unwrap_or_default();
    db.conn.execute(
        "INSERT INTO sync_log (at, tracker, media_id, title_id, title, kind, value, previous, undo)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
        params![
            now(),
            tracker.key(),
            media_id,
            title_id,
            title,
            kind.key(),
            value,
            previous,
            undo.map(|u| u.to_string())
        ],
    )?;
    db.conn.execute(
        "DELETE FROM sync_log WHERE id <= (SELECT MAX(id) FROM sync_log) - ?1",
        [LOG_KEPT],
    )?;
    Ok(())
}

/// Logs a change the tracker just accepted. `before`: the entry as it was before the send.
pub(crate) fn log_sent(
    db: &Db,
    tracker: Tracker,
    item: &SyncQueueItem,
    before: &Row,
) -> Result<(), CoreError> {
    let media = item.media_id;
    match item.kind {
        SyncKind::Progress => log(
            db,
            tracker,
            media,
            SyncLogKind::ProgressSent,
            &item.value,
            (!before.local_only).then(|| before.progress.to_string()),
            (!before.local_only).then(|| json!({ "progress": before.progress })),
        ),
        SyncKind::Status if before.local_only => log(
            db,
            tracker,
            media,
            SyncLogKind::Created,
            &item.value,
            None,
            Some(json!({ "remove": true })),
        ),
        SyncKind::Status => log(
            db,
            tracker,
            media,
            SyncLogKind::StatusSent,
            &item.value,
            Some(before.remote_status.clone()),
            Some(json!({ "status": before.remote_status })),
        ),
        SyncKind::Score => {
            let prev: f64 = db.conn.query_row(
                "SELECT score FROM tracker_entry WHERE tracker = ?1 AND media_id = ?2",
                params![tracker.key(), media],
                |r| r.get(0),
            )?;
            log(
                db,
                tracker,
                media,
                SyncLogKind::ScoreSent,
                &item.value,
                Some(fmt_score(prev)),
                Some(json!({ "score": prev })),
            )
        }
        SyncKind::Remove => {
            // Enough to put it back on the list, as it was.
            let restore: Option<Value> = db
                .conn
                .query_row(
                    "SELECT title, alt_titles, cover_url, remote_status, progress, score, chapters,
                            COALESCE(format, '')
                     FROM tracker_entry WHERE tracker = ?1 AND media_id = ?2",
                    params![tracker.key(), media],
                    |r| {
                        Ok(json!({ "restore": {
                            "title": r.get::<_, String>(0)?,
                            "alt_titles": r.get::<_, String>(1)?,
                            "cover_url": r.get::<_, Option<String>>(2)?,
                            "status": r.get::<_, String>(3)?,
                            "progress": r.get::<_, i64>(4)?,
                            "score": r.get::<_, f64>(5)?,
                            "chapters": r.get::<_, i64>(6)?,
                            "format": r.get::<_, String>(7)?,
                        }}))
                    },
                )
                .optional()?;
            // A title created here and removed before it ever reached the tracker: nothing to log.
            if before.local_only {
                return Ok(());
            }
            log(db, tracker, media, SyncLogKind::Removed, "", None, restore)
        }
    }
}

fn fmt_score(s: f64) -> String {
    if s.fract() == 0.0 {
        format!("{}", s as i64)
    } else {
        format!("{s}")
    }
}

/// Sets the progress from here (tracking sheet, undo): read marks follow on a linked library
/// title, and the number is queued.
fn set_progress_here(db: &mut Db, tracker: Tracker, row: &Row, n: u32) -> Result<(), CoreError> {
    if let Some(title_id) = row
        .title_id
        .filter(|id| sync::in_library(db, *id).unwrap_or(false))
    {
        let read = sync::chapter_keys(db, title_id, "number < ?2", n)?;
        let unread = sync::chapter_keys(db, title_id, "number >= ?2", n)?;
        let done: std::collections::HashSet<String> = db
            .progress(title_id)?
            .into_iter()
            .filter(|p| p.read)
            .map(|p| p.chapter_key)
            .collect();
        let read: Vec<String> = read.into_iter().filter(|k| !done.contains(k)).collect();
        let unread: Vec<String> = unread.into_iter().filter(|k| done.contains(k)).collect();
        if !read.is_empty() {
            db.mark_read(title_id, &read, true)?;
        }
        if !unread.is_empty() {
            db.mark_read(title_id, &unread, false)?;
        }
    }
    enqueue(
        db,
        tracker,
        row.media_id,
        SyncKind::Progress,
        &n.to_string(),
    )
}

fn set_status_here(
    db: &Db,
    tracker: Tracker,
    row: &Row,
    status: TrackerStatus,
) -> Result<(), CoreError> {
    if let Some(title_id) = row
        .title_id
        .filter(|id| sync::in_library(db, *id).unwrap_or(false))
    {
        sync::set_status_folder(db, title_id, status)?;
    }
    if status.to_anilist() == row.remote_status && !row.local_only {
        db.conn.execute(
            "DELETE FROM sync_queue WHERE tracker = ?1 AND media_id = ?2 AND kind = 'status'",
            params![tracker.key(), row.media_id],
        )?;
        return Ok(());
    }
    enqueue(
        db,
        tracker,
        row.media_id,
        SyncKind::Status,
        status.to_anilist(),
    )
}

fn live_row(db: &Db, tracker: Tracker, media_id: i64) -> Result<Row, CoreError> {
    sync::row_by_media(db, tracker, media_id)?
        .filter(|r| !r.removed)
        .ok_or_else(|| {
            CoreError::Tracker(format!("it's no longer on your {} list", tracker.name()))
        })
}

// ---- AniList search -----------------------------------------------------------------------------

const SEARCH: &str = r#"query ($search: String) {
  Page(perPage: 15) { media(search: $search, type: MANGA) {
    id format chapters status synonyms startDate { year } coverImage { large }
    title { userPreferred romaji english native }
    mediaListEntry { id status progress }
  } }
}"#;

pub(crate) fn search(tracker: Tracker, query: &str) -> Result<Vec<TrackerSearchResult>, CoreError> {
    let token = tracker::token(tracker);
    let data = tracker::graphql(token.as_deref(), SEARCH, json!({ "search": query }))?;
    Ok(parse_search(tracker, &data))
}

fn parse_search(tracker: Tracker, data: &Value) -> Vec<TrackerSearchResult> {
    let media = data["Page"]["media"]
        .as_array()
        .cloned()
        .unwrap_or_default();
    media
        .iter()
        .filter_map(|m| {
            let media_id = m["id"].as_i64()?;
            let t = &m["title"];
            let title = ["userPreferred", "romaji", "english", "native"]
                .iter()
                .find_map(|k| t[*k].as_str().filter(|s| !s.is_empty()))
                .unwrap_or_default()
                .to_string();
            let mut alt_titles: Vec<String> = ["romaji", "english", "native"]
                .iter()
                .filter_map(|k| t[*k].as_str())
                .chain(
                    m["synonyms"]
                        .as_array()
                        .into_iter()
                        .flatten()
                        .filter_map(Value::as_str),
                )
                .filter(|s| !s.is_empty() && *s != title)
                .map(str::to_string)
                .collect();
            alt_titles.dedup();
            let entry = &m["mediaListEntry"];
            Some(TrackerSearchResult {
                tracker,
                media_id,
                title,
                alt_titles,
                cover_url: m["coverImage"]["large"].as_str().map(str::to_string),
                format: m["format"].as_str().unwrap_or_default().to_string(),
                chapters: m["chapters"].as_u64().unwrap_or(0) as u32,
                year: m["startDate"]["year"].as_i64().map(|y| y as i32),
                publishing_status: m["status"].as_str().unwrap_or_default().to_string(),
                list_status: entry["status"]
                    .as_str()
                    .and_then(TrackerStatus::from_anilist),
                list_progress: entry["progress"].as_u64().unwrap_or(0) as u32,
                list_entry_id: entry["id"].as_i64(),
            })
        })
        .collect()
}

// ---- exported API -------------------------------------------------------------------------------

#[uniffi::export]
impl Core {
    /// Recent sync activity, newest first (Sync center, L8).
    pub fn sync_log(&self, limit: u32) -> Result<Vec<SyncLogItem>, CoreError> {
        let db = self.db.lock().unwrap();
        let mut st = db.conn.prepare(
            "SELECT id, at, tracker, media_id, title_id, title, kind, value, previous,
                    undo IS NOT NULL, undone
             FROM sync_log ORDER BY id DESC LIMIT ?1",
        )?;
        let rows = st.query_map([limit], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, i64>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, i64>(3)?,
                r.get::<_, Option<i64>>(4)?,
                r.get::<_, String>(5)?,
                r.get::<_, String>(6)?,
                r.get::<_, String>(7)?,
                r.get::<_, Option<String>>(8)?,
                r.get::<_, bool>(9)?,
                r.get::<_, bool>(10)?,
            ))
        })?;
        let mut out = Vec::new();
        for row in rows {
            let (id, at, t, media_id, title_id, title, kind, value, previous, undo, undone) = row?;
            let (Some(tracker), Some(kind)) = (Tracker::from_key(&t), SyncLogKind::from_key(&kind))
            else {
                continue;
            };
            out.push(SyncLogItem {
                id,
                at,
                tracker,
                media_id,
                title_id,
                title,
                kind,
                value,
                previous,
                can_undo: undo && !undone,
                undone,
            });
        }
        Ok(out)
    }

    /// Reverses a logged change (Sync center "Undo"): sends the opposite change to the tracker and
    /// puts read marks and folders back. The undo shows up in the log as a change of its own.
    pub fn sync_undo(&self, id: i64) -> Result<(), CoreError> {
        {
            let mut db = self.db.lock().unwrap();
            let (t, media_id, undo, undone): (String, i64, Option<String>, bool) = db
                .conn
                .query_row(
                    "SELECT tracker, media_id, undo, undone FROM sync_log WHERE id = ?1",
                    [id],
                    |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
                )
                .optional()?
                .ok_or_else(|| CoreError::Tracker("that change is no longer in the log".into()))?;
            let tracker = Tracker::from_key(&t)
                .ok_or_else(|| CoreError::Tracker("unknown tracker".into()))?;
            let undo: Value = undo
                .filter(|_| !undone)
                .and_then(|u| serde_json::from_str(&u).ok())
                .ok_or_else(|| CoreError::Tracker("this change can't be undone".into()))?;
            if let Some(p) = undo["progress"].as_u64() {
                let row = live_row(&db, tracker, media_id)?;
                set_progress_here(&mut db, tracker, &row, p as u32)?;
            } else if let Some(s) = undo["status"].as_str() {
                let row = live_row(&db, tracker, media_id)?;
                let status = TrackerStatus::from_anilist(s)
                    .ok_or_else(|| CoreError::Tracker("unknown status".into()))?;
                set_status_here(&db, tracker, &row, status)?;
            } else if let Some(s) = undo["score"].as_f64() {
                live_row(&db, tracker, media_id)?;
                enqueue(&db, tracker, media_id, SyncKind::Score, &fmt_score(s))?;
            } else if undo["remove"].as_bool() == Some(true) {
                live_row(&db, tracker, media_id)?;
                enqueue(&db, tracker, media_id, SyncKind::Remove, "")?;
                db.conn.execute(
                    "UPDATE tracker_entry SET title_id = NULL, match_state = ?3
                     WHERE tracker = ?1 AND media_id = ?2",
                    params![tracker.key(), media_id, crate::matching::MANUAL],
                )?;
            } else if let Some(r) = undo.get("restore") {
                if sync::row_by_media(&db, tracker, media_id)?.is_some_and(|r| !r.removed) {
                    return Err(CoreError::Tracker(format!(
                        "it's on your {} list again already",
                        tracker.name()
                    )));
                }
                let status = r["status"].as_str().unwrap_or("PLANNING");
                db.conn.execute(
                    "INSERT INTO tracker_entry (tracker, media_id, title, alt_titles, cover_url,
                        remote_status, progress, score, chapters, format, local_only, removed)
                     VALUES (?1, ?2, ?3, ?4, ?5, ?6, 0, 0, ?7, ?8, 1, 0)
                     ON CONFLICT (tracker, media_id) DO UPDATE SET removed = 0, local_only = 1,
                        progress = 0, score = 0, remote_status = excluded.remote_status",
                    params![
                        tracker.key(),
                        media_id,
                        r["title"].as_str().unwrap_or_default(),
                        r["alt_titles"].as_str().unwrap_or_default(),
                        r["cover_url"].as_str(),
                        status,
                        r["chapters"].as_i64().unwrap_or(0),
                        r["format"].as_str().unwrap_or_default(),
                    ],
                )?;
                enqueue(&db, tracker, media_id, SyncKind::Status, status)?;
                let p = r["progress"].as_i64().unwrap_or(0);
                if p > 0 {
                    enqueue(&db, tracker, media_id, SyncKind::Progress, &p.to_string())?;
                }
                let s = r["score"].as_f64().unwrap_or(0.0);
                if s > 0.0 {
                    enqueue(&db, tracker, media_id, SyncKind::Score, &fmt_score(s))?;
                }
            } else {
                return Err(CoreError::Tracker("this change can't be undone".into()));
            }
            db.conn
                .execute("UPDATE sync_log SET undone = 1 WHERE id = ?1", [id])?;
        }
        self.sync_ctl.schedule();
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        self.emit(CoreEvent::TrackersChanged);
        Ok(())
    }

    /// Changes a library title's entry on the preferred tracker from the tracking sheet (M6):
    /// the status moves it between tracker folders, the progress sets read marks. Sent like any
    /// other change.
    pub fn tracker_update(
        &self,
        title_id: i64,
        status: Option<TrackerStatus>,
        progress: Option<u32>,
        score: Option<f64>,
    ) -> Result<(), CoreError> {
        {
            let mut db = self.db.lock().unwrap();
            let (tracker, row) = sync::row_by_title(&db, title_id)?
                .filter(|(_, r)| !r.removed)
                .ok_or_else(|| CoreError::Tracker("this title isn't tracked".into()))?;
            if let Some(s) = status {
                set_status_here(&db, tracker, &row, s)?;
            }
            if let Some(p) = progress {
                set_progress_here(&mut db, tracker, &row, p)?;
            }
            if let Some(s) = score {
                enqueue(
                    &db,
                    tracker,
                    row.media_id,
                    SyncKind::Score,
                    &fmt_score(s.max(0.0)),
                )?;
            }
        }
        self.sync_ctl.schedule();
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        self.emit(CoreEvent::TrackersChanged);
        Ok(())
    }

    /// Searches the tracker for titles (M8, and the tracking sheet's "Track"). 🌐
    pub fn tracker_search(
        &self,
        tracker: Tracker,
        query: String,
    ) -> Result<Vec<TrackerSearchResult>, CoreError> {
        self.require_preferred(tracker)?;
        self.preferred_search(tracker, query.trim())
    }

    /// Tracks a library title as this search result: links it when it's on the list already,
    /// otherwise puts it on the list with `status` (default: the title's tracker folder, else
    /// Reading when a chapter was read, else Plan to Read) and the progress read here.
    pub fn tracker_track(
        &self,
        title_id: i64,
        result: TrackerSearchResult,
        status: Option<TrackerStatus>,
    ) -> Result<(), CoreError> {
        self.track_as(title_id, &result, status)?;
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        self.emit(CoreEvent::TrackersChanged);
        Ok(())
    }

    /// Takes a library title off the tracker list; the title stays in the library.
    pub fn tracker_remove_entry(&self, title_id: i64) -> Result<(), CoreError> {
        self.sync_before_remove(title_id);
        self.emit(CoreEvent::LibraryChanged);
        Ok(())
    }

    /// The cover to show when the source has none or its image doesn't load (CORE_REQUESTS #14):
    /// the linked tracker entry's cover.
    pub fn title_cover_fallback(&self, title_id: i64) -> Result<Option<String>, CoreError> {
        let db = self.db.lock().unwrap();
        Ok(db
            .conn
            .query_row(
                "SELECT cover_url FROM tracker_entry WHERE title_id = ?1 AND cover_url IS NOT NULL",
                [title_id],
                |r| r.get(0),
            )
            .optional()?)
    }
}

impl Core {
    fn track_as(
        &self,
        title_id: i64,
        r: &TrackerSearchResult,
        status: Option<TrackerStatus>,
    ) -> Result<(), CoreError> {
        let tracker = r.tracker;
        let mut db = self.db.lock().unwrap();
        // Putting this one title on the tracker is asking for its progress there, imported or not.
        db.conn
            .execute("DELETE FROM import_hold WHERE title_id = ?1", [title_id])?;
        if !sync::in_library(&db, title_id)? {
            return Err(CoreError::Tracker("add it to your library first".into()));
        }
        if let Some(other) =
            sync::row_by_media(&db, tracker, r.media_id)?.and_then(|row| row.title_id)
        {
            if other != title_id {
                return Err(CoreError::Tracker(format!(
                    "another title in your library is linked to it on {}",
                    tracker.name()
                )));
            }
        }
        // This title's old entry (another media) lets go of it.
        db.conn.execute(
            "UPDATE tracker_entry SET title_id = NULL, match_state = ?2
             WHERE title_id = ?1",
            params![title_id, crate::matching::MANUAL],
        )?;
        let known = sync::row_by_media(&db, tracker, r.media_id)?;
        if known.is_some() || r.list_status.is_some() {
            // On the list: link it and let 3.2 reconcile both sides.
            if known.is_none() {
                let s = r.list_status.unwrap_or(TrackerStatus::Reading);
                db.conn.execute(
                    "INSERT INTO tracker_entry (tracker, media_id, entry_id, title, alt_titles,
                        cover_url, remote_status, progress, chapters, format)
                     VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
                    params![
                        tracker.key(),
                        r.media_id,
                        r.list_entry_id,
                        r.title,
                        r.alt_titles.join("\n"),
                        r.cover_url,
                        s.to_anilist(),
                        r.list_progress,
                        r.chapters,
                        r.format
                    ],
                )?;
            }
            db.conn.execute(
                "UPDATE tracker_entry SET title_id = ?3, last_synced_progress = NULL,
                    match_state = ?4, removed = 0
                 WHERE tracker = ?1 AND media_id = ?2",
                params![tracker.key(), r.media_id, title_id, crate::matching::MANUAL],
            )?;
            let row = sync::row_by_media(&db, tracker, r.media_id)?.expect("stored above");
            let s = status.or_else(|| TrackerStatus::from_anilist(&row.remote_status));
            if let Some(s) = s {
                set_status_here(&db, tracker, &row, s)?;
            }
            sync::apply_progress(&mut db, tracker, &row, title_id)?;
        } else {
            let local = sync::local_progress(&db, title_id)?.unwrap_or(0);
            let status = status
                .or(sync::folder_status(&db, title_id)?)
                .unwrap_or(if local > 0 {
                    TrackerStatus::Reading
                } else {
                    TrackerStatus::Planning
                });
            db.conn.execute(
                "INSERT INTO tracker_entry (tracker, media_id, title, alt_titles, cover_url,
                    remote_status, progress, chapters, format, title_id, match_state, local_only)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, 0, ?7, ?8, ?9, ?10, 1)",
                params![
                    tracker.key(),
                    r.media_id,
                    r.title,
                    r.alt_titles.join("\n"),
                    r.cover_url,
                    status.to_anilist(),
                    r.chapters,
                    r.format,
                    title_id,
                    crate::matching::MANUAL
                ],
            )?;
            sync::set_status_folder(&db, title_id, status)?;
            // The status goes first: it creates the entry.
            enqueue(
                &db,
                tracker,
                r.media_id,
                SyncKind::Status,
                status.to_anilist(),
            )?;
            if local > 0 {
                enqueue(
                    &db,
                    tracker,
                    r.media_id,
                    SyncKind::Progress,
                    &local.to_string(),
                )?;
            }
        }
        drop(db);
        self.sync_ctl.schedule();
        Ok(())
    }

    /// A title was added to the library and no entry on the list matched it (M2): find it on the
    /// preferred tracker and put it on the list, only when the match is confident. 🌐
    pub(crate) fn track_added_now(&self, title_id: i64) -> Result<bool, CoreError> {
        let tracker = self.preferred();
        if self.signed_in(tracker).is_err() {
            return Ok(false);
        }
        let name = {
            let db = self.db.lock().unwrap();
            if db.settings()?.incognito || !sync::in_library(&db, title_id)? {
                return Ok(false);
            }
            if sync::row_by_title(&db, title_id)?.is_some() {
                return Ok(false);
            }
            db.conn
                .query_row("SELECT name FROM title WHERE id = ?1", [title_id], |r| {
                    r.get::<_, String>(0)
                })?
        };
        if name.trim().is_empty() {
            return Ok(false);
        }
        let results = self.preferred_search(tracker, &name)?;
        let names = vec![normalize(&name)];
        let flat: Vec<(String, String)> = results
            .iter()
            .filter(|r| !r.format.contains("NOVEL"))
            .flat_map(|r| {
                std::iter::once(&r.title)
                    .chain(&r.alt_titles)
                    .map(move |n| (n.clone(), r.media_id.to_string()))
            })
            .collect();
        let Some(best) = pick(&names, &flat, |c| &c.0, |c| &c.1) else {
            return Ok(false);
        };
        let Some(r) = results
            .iter()
            .find(|r| r.media_id.to_string() == best.1)
            .cloned()
        else {
            return Ok(false);
        };
        {
            let db = self.db.lock().unwrap();
            // Linked to another library title meanwhile, or this one got linked: leave it.
            if sync::row_by_title(&db, title_id)?.is_some()
                || sync::row_by_media(&db, tracker, r.media_id)?
                    .is_some_and(|row| row.title_id.is_some())
            {
                return Ok(false);
            }
        }
        self.track_as(title_id, &r, None)?;
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        self.emit(CoreEvent::TrackersChanged);
        Ok(true)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_search_results() {
        let data = json!({ "Page": { "media": [
            { "id": 5, "format": "MANGA", "chapters": 40, "status": "FINISHED", "synonyms": ["AC"],
              "startDate": { "year": 2019 }, "coverImage": { "large": "c.jpg" },
              "title": { "userPreferred": "Ashen Crown", "romaji": "Haiiro no Kanmuri", "english": "Ashen Crown" },
              "mediaListEntry": { "id": 77, "status": "PAUSED", "progress": 12 } },
            { "id": 6, "title": { "romaji": "Other" }, "mediaListEntry": null }
        ] } });
        let r = parse_search(Tracker::AniList, &data);
        assert_eq!(r.len(), 2);
        assert_eq!(r[0].alt_titles, ["Haiiro no Kanmuri", "AC"]);
        assert_eq!(
            (r[0].list_status, r[0].list_progress, r[0].list_entry_id),
            (Some(TrackerStatus::OnHold), 12, Some(77))
        );
        assert_eq!((r[1].title.as_str(), r[1].list_status), ("Other", None));
    }
}
