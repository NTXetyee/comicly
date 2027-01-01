//! M3: the preferred tracker can be any of AniList, MyAnimeList, Kitsu, MangaUpdates or MangaBaka
//! (design T7, T13). The preferred one syncs both ways (`sync.rs`); every other connected tracker is edited by
//! hand (`manual.rs`), AniList included when it isn't the preferred one.
//!
//! `tracker_entry.remote_status` keeps AniList's words (CURRENT, PLANNING…) for every tracker, so
//! the sync code reads the same whichever tracker the list came from. The other trackers' lists
//! are pulled whole and written through their manual-tracker calls with the entry's full state.
//!
//! MangaDex can't be preferred: it keeps no chapter count, and its ids are UUIDs.
//!
//! Switching (`set_preferred_tracker`) changes nothing on either tracker. The old tracker's linked
//! titles become manual entries, the new tracker's manual entries become linked titles, and the
//! next sync pulls the new list. Changes still waiting for the old tracker go out first.

use crate::db::Db;
use crate::manual::{ManualEntry, ManualSearchResult};
use crate::sync::{Row, SyncKind, SyncQueueItem};
use crate::synclog::TrackerSearchResult;
use crate::tracker::{self, Tracker, TrackerAccount, TrackerEntry, TrackerStatus};
use crate::{Core, CoreError, CoreEvent};
use rusqlite::params;
use serde_json::{json, Value};

/// Trackers that can be the preferred one, in the order Settings offers them.
pub(crate) const CHOICES: &[Tracker] = &[
    Tracker::AniList,
    Tracker::MyAnimeList,
    Tracker::Kitsu,
    Tracker::MangaUpdates,
    Tracker::MangaBaka,
];

/// Every tracker the app offers, in the order the tracking sheet lists the ones edited by hand.
/// MangaDex isn't offered since 0.22.0 (owner, 2026-12-18): MangaDex rejects personal API clients'
/// sign-ins, so it never worked for users. Its code and enum value stay for stored data.
const ALL: &[Tracker] = &[
    Tracker::AniList,
    Tracker::MyAnimeList,
    Tracker::Kitsu,
    Tracker::MangaUpdates,
    Tracker::MangaBaka,
];

const KEY: &str = "preferred_tracker";

pub(crate) fn preferred(db: &Db) -> Tracker {
    db.get(KEY)
        .ok()
        .flatten()
        .and_then(|k| Tracker::from_key(&k))
        .filter(|t| CHOICES.contains(t))
        .unwrap_or(Tracker::AniList)
}

/// The trackers edited by hand while `preferred` syncs.
pub(crate) fn manual_trackers(preferred: Tracker) -> Vec<Tracker> {
    ALL.iter().copied().filter(|t| *t != preferred).collect()
}

/// Where the preferred tracker's list stands (the sync progress screen, O5 and Settings).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TrackerOverview {
    pub tracker: Tracker,
    /// Titles on the list (not counting ones removed on the tracker).
    pub total: u32,
    /// Linked to a library title.
    pub linked: u32,
    /// Searched for in the sources and nothing sure was found: they need a look.
    pub need_a_look: u32,
    /// Not searched for yet.
    pub waiting: u32,
    /// Removed on the tracker and still in the library.
    pub removed: u32,
    /// Tracker folders in the library.
    pub folders: u32,
    /// A list has been pulled from this tracker at least once.
    pub pulled: bool,
}

// ---- AniList edited by hand -----------------------------------------------------------------

const ANILIST_ENTRY: &str = r#"query ($userId: Int, $mediaId: Int) {
  MediaList(userId: $userId, mediaId: $mediaId, type: MANGA) {
    id status progress score(format: POINT_100) media { chapters } } }"#;
// The score in the user's own format, as the list pull reads it.
const ANILIST_STATE: &str = r#"query ($userId: Int, $mediaId: Int) {
  MediaList(userId: $userId, mediaId: $mediaId, type: MANGA) { status progress score } }"#;
const ANILIST_SAVE: &str =
    "mutation ($mediaId: Int, $status: MediaListStatus, $progress: Int, $scoreRaw: Int) {
  SaveMediaListEntry(mediaId: $mediaId, status: $status, progress: $progress, scoreRaw: $scoreRaw) {
    id status progress score(format: POINT_100) } }";
const ANILIST_DELETE: &str = "mutation ($id: Int) { DeleteMediaListEntry(id: $id) { deleted } }";

/// An AniList list entry's (status, progress, score out of 100).
fn anilist_state(v: &Value) -> Option<(TrackerStatus, u32, f64)> {
    Some((
        TrackerStatus::from_anilist(v["status"].as_str()?)?,
        v["progress"].as_u64().unwrap_or(0) as u32,
        v["score"].as_f64().unwrap_or(0.0),
    ))
}

fn not_found(e: &CoreError) -> bool {
    matches!(e, CoreError::Tracker(m) if m.contains("Not Found"))
}

impl Core {
    pub(crate) fn preferred(&self) -> Tracker {
        preferred(&self.db.lock().unwrap())
    }

    /// The sync calls (list, backups, linking) are for the preferred tracker only.
    pub(crate) fn require_preferred(&self, tracker: Tracker) -> Result<(), CoreError> {
        if self.preferred() == tracker {
            Ok(())
        } else {
            Err(CoreError::Tracker(format!(
                "{} is edited by hand on the title page",
                tracker.name()
            )))
        }
    }

    /// The whole list of a tracker that can be preferred, and the raw answer for the backup. 🌐
    pub(crate) fn pull_list(
        &self,
        account: &TrackerAccount,
    ) -> Result<(Vec<TrackerEntry>, Value), CoreError> {
        match account.tracker {
            Tracker::AniList => tracker::list_raw(account),
            Tracker::MyAnimeList => self.mal_list_raw(),
            Tracker::Kitsu => self.kitsu_list_raw(),
            Tracker::MangaUpdates => self.mu_list_raw(),
            Tracker::MangaBaka => self.mb_list_raw(),
            t @ Tracker::MangaDex => Err(CoreError::Tracker(format!(
                "{} can't be the preferred tracker",
                t.name()
            ))),
        }
    }

    /// Searches the preferred tracker (the tracking sheet, and putting added titles on the list).
    /// 🌐
    pub(crate) fn preferred_search(
        &self,
        tracker: Tracker,
        query: &str,
    ) -> Result<Vec<TrackerSearchResult>, CoreError> {
        if tracker == Tracker::AniList {
            return crate::synclog::search(tracker, query);
        }
        Ok(self
            .manual_search_any(tracker, query)?
            .into_iter()
            .filter_map(|r| {
                Some(TrackerSearchResult {
                    tracker,
                    media_id: r.remote_id.parse().ok()?,
                    title: r.title,
                    alt_titles: r.alt_titles,
                    cover_url: r.cover_url,
                    format: r.format,
                    chapters: r.chapters,
                    year: r.year,
                    publishing_status: r.publishing_status,
                    list_status: r.list_status,
                    list_progress: r.list_progress,
                    list_entry_id: None,
                })
            })
            .collect())
    }

    /// Sends one queued change to a preferred tracker other than AniList. These trackers take
    /// the whole entry, so it goes out with everything known about it: what was pulled, with
    /// every change still waiting on top. Answers in the shape AniList's save does, so the queue
    /// stores it the same way. 🌐
    pub(crate) fn send_by_hand(
        &self,
        tracker: Tracker,
        item: &SyncQueueItem,
        before: Option<&Row>,
    ) -> Result<Value, CoreError> {
        let remote = item.media_id.to_string();
        if item.kind == SyncKind::Remove {
            self.manual_remove(tracker, &remote)?;
            return Ok(json!({ "deleted": true }));
        }
        let row = before.ok_or_else(|| {
            CoreError::Tracker(format!("it's no longer on your {} list", tracker.name()))
        })?;
        let mut status =
            TrackerStatus::from_anilist(&row.remote_status).unwrap_or(TrackerStatus::Reading);
        let mut progress = row.progress;
        let mut score = row.score;
        let waiting: Vec<(String, String)> = {
            let db = self.db.lock().unwrap();
            let mut st = db.conn.prepare(
                "SELECT kind, value FROM sync_queue WHERE tracker = ?1 AND media_id = ?2 ORDER BY id",
            )?;
            let rows = st.query_map(params![tracker.key(), item.media_id], |r| {
                Ok((r.get(0)?, r.get(1)?))
            })?;
            rows.collect::<Result<_, _>>()?
        };
        let changes = waiting
            .iter()
            .map(|(k, v)| (k.as_str(), v.as_str()))
            .chain(std::iter::once((item.kind.key(), item.value.as_str())));
        for (kind, value) in changes {
            match kind {
                "status" => status = TrackerStatus::from_anilist(value).unwrap_or(status),
                "progress" => progress = value.parse().unwrap_or(progress),
                "score" => score = value.parse().unwrap_or(score),
                _ => {}
            }
        }
        let (s, p, _) = self.manual_write(tracker, &remote, status, progress, score)?;
        Ok(json!({ "SaveMediaListEntry": {
            "status": s.to_anilist(),
            "progress": p,
            "updatedAt": chrono::Utc::now().timestamp(),
        } }))
    }

    /// Decision 25 for AniList edited by hand: the list is saved before the day's first change.
    fn anilist_backup(&self) -> Result<TrackerAccount, CoreError> {
        let account = self.signed_in(Tracker::AniList)?;
        if !crate::sync::backed_up_today(Tracker::AniList, account.user_id) {
            let (_, raw) = tracker::list_raw(&account)?;
            crate::sync::write_backup(self, &account, &raw)?;
            crate::sync::note_backup(Tracker::AniList, account.user_id);
        }
        Ok(account)
    }

    fn anilist_token(&self) -> Result<(TrackerAccount, String), CoreError> {
        let account = self.signed_in(Tracker::AniList)?;
        let token = tracker::token(Tracker::AniList)
            .ok_or(CoreError::TrackerSignedOut("AniList".into()))?;
        Ok((account, token))
    }

    /// AniList as a manual tracker: search, with the list state of each result. 🌐
    pub(crate) fn anilist_search_by_hand(
        &self,
        query: &str,
    ) -> Result<Vec<ManualSearchResult>, CoreError> {
        Ok(crate::synclog::search(Tracker::AniList, query)?
            .into_iter()
            .map(|r| ManualSearchResult {
                tracker: Tracker::AniList,
                remote_id: r.media_id.to_string(),
                title: r.title,
                alt_titles: r.alt_titles,
                cover_url: r.cover_url,
                format: r.format,
                chapters: r.chapters,
                year: r.year,
                publishing_status: r.publishing_status,
                list_status: r.list_status,
                list_progress: r.list_progress,
                list_score: 0.0,
            })
            .collect())
    }

    /// The title's AniList entry: ((status, progress, score out of 100), chapters, entry id). 🌐
    #[allow(clippy::type_complexity)]
    pub(crate) fn anilist_entry(
        &self,
        media_id: &str,
    ) -> Result<Option<((TrackerStatus, u32, f64), u32, i64)>, CoreError> {
        let (account, token) = self.anilist_token()?;
        let id: i64 = media_id
            .parse()
            .map_err(|_| CoreError::Tracker(format!("AniList: bad id {media_id}")))?;
        let data = match tracker::graphql(
            Some(&token),
            ANILIST_ENTRY,
            json!({ "userId": account.user_id, "mediaId": id }),
        ) {
            Ok(d) => d,
            Err(e) if not_found(&e) => return Ok(None),
            Err(e) => return Err(e),
        };
        let m = &data["MediaList"];
        Ok(anilist_state(m).map(|s| {
            (
                s,
                m["media"]["chapters"].as_u64().unwrap_or(0) as u32,
                m["id"].as_i64().unwrap_or(0),
            )
        }))
    }

    /// One title's state on the preferred tracker, in the scale its list pull stores (AniList:
    /// the user's score format). None when it isn't on the list. 🌐
    pub(crate) fn preferred_state(
        &self,
        tracker: Tracker,
        media_id: i64,
    ) -> Result<Option<(TrackerStatus, u32, f64)>, CoreError> {
        match tracker {
            Tracker::AniList => {
                let (account, token) = self.anilist_token()?;
                match tracker::graphql(
                    Some(&token),
                    ANILIST_STATE,
                    json!({ "userId": account.user_id, "mediaId": media_id }),
                ) {
                    Ok(d) => Ok(anilist_state(&d["MediaList"])),
                    Err(e) if not_found(&e) => Ok(None),
                    Err(e) => Err(e),
                }
            }
            Tracker::MyAnimeList => self.mal_state(media_id),
            Tracker::Kitsu => Ok(self
                .kitsu_entry(&media_id.to_string())?
                .map(|(_, state, _)| state)),
            Tracker::MangaUpdates => self.mu_entry(&media_id.to_string()),
            Tracker::MangaBaka => self.mb_state(&media_id.to_string()),
            t @ Tracker::MangaDex => Err(CoreError::Tracker(format!(
                "{} can't be the preferred tracker",
                t.name()
            ))),
        }
    }

    /// Saves status, chapters and score (0–100) to AniList. 🌐
    pub(crate) fn anilist_save(
        &self,
        media_id: &str,
        status: TrackerStatus,
        progress: u32,
        score: f64,
    ) -> Result<(TrackerStatus, u32, f64), CoreError> {
        self.anilist_backup()?;
        let (_, token) = self.anilist_token()?;
        let id: i64 = media_id
            .parse()
            .map_err(|_| CoreError::Tracker(format!("AniList: bad id {media_id}")))?;
        let data = tracker::graphql(
            Some(&token),
            ANILIST_SAVE,
            json!({
                "mediaId": id,
                "status": status.to_anilist(),
                "progress": progress,
                "scoreRaw": score.round().clamp(0.0, 100.0) as i64,
            }),
        )?;
        Ok(anilist_state(&data["SaveMediaListEntry"]).unwrap_or((status, progress, score)))
    }

    /// Takes the title off the AniList list. 🌐
    pub(crate) fn anilist_remove(&self, media_id: &str) -> Result<(), CoreError> {
        self.anilist_backup()?;
        let Some((_, _, entry)) = self.anilist_entry(media_id)? else {
            return Ok(());
        };
        let (_, token) = self.anilist_token()?;
        match tracker::graphql(Some(&token), ANILIST_DELETE, json!({ "id": entry })) {
            Err(e) if !not_found(&e) => Err(e),
            _ => Ok(()),
        }
    }
}

// ---- switching ----------------------------------------------------------------------------

/// Turns the old preferred tracker's links into manual entries and the new one's manual entries
/// into links. Nothing is sent and nothing is deleted on either tracker.
fn switch(db: &Db, old: Tracker, new: Tracker) -> Result<(), CoreError> {
    let tx = db.conn.unchecked_transaction()?;
    tx.execute(
        "INSERT INTO manual_track (tracker, title_id, remote_id, title, cover_url, status, progress,
            score, chapters, updated_at)
         SELECT tracker, title_id, CAST(media_id AS TEXT), title, cover_url,
            CASE remote_status WHEN 'PLANNING' THEN 'planning' WHEN 'COMPLETED' THEN 'completed'
                WHEN 'PAUSED' THEN 'on_hold' WHEN 'DROPPED' THEN 'dropped'
                WHEN 'REPEATING' THEN 'rereading' ELSE 'reading' END,
            progress, score, chapters, updated_at
         FROM tracker_entry
         WHERE tracker = ?1 AND title_id IS NOT NULL AND removed = 0 AND local_only = 0
            AND title_id IN (SELECT title_id FROM library_entry)
         ON CONFLICT (tracker, title_id) DO NOTHING",
        [old.key()],
    )?;
    tx.execute("DELETE FROM sync_queue WHERE tracker = ?1", [old.key()])?;
    tx.execute("DELETE FROM tracker_entry WHERE tracker = ?1", [old.key()])?;
    let manual: Vec<(i64, ManualEntry)> = {
        let mut st = tx.prepare(
            "SELECT title_id FROM manual_track WHERE tracker = ?1
                AND title_id IN (SELECT title_id FROM library_entry)",
        )?;
        let ids: Vec<i64> = st
            .query_map([new.key()], |r| r.get(0))?
            .collect::<Result<_, _>>()?;
        let mut out = Vec::new();
        for id in ids {
            if let Some(e) = crate::manual::load_entry(db, new, id)? {
                out.push((id, e));
            }
        }
        out
    };
    for (title_id, e) in manual {
        let Ok(media_id) = e.remote_id.parse::<i64>() else {
            continue;
        };
        tx.execute(
            "INSERT OR IGNORE INTO tracker_entry (tracker, media_id, title, alt_titles, cover_url,
                remote_status, progress, score, chapters, updated_at, title_id, match_state)
             VALUES (?1, ?2, ?3, '', ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
            params![
                new.key(),
                media_id,
                e.title,
                e.cover_url,
                e.status.to_anilist(),
                e.progress,
                e.score,
                e.chapters,
                e.updated_at,
                title_id,
                crate::matching::MANUAL
            ],
        )?;
    }
    tx.execute("DELETE FROM manual_track WHERE tracker = ?1", [new.key()])?;
    tx.execute(
        "INSERT INTO setting (key, value) VALUES (?1, ?2)
         ON CONFLICT (key) DO UPDATE SET value = excluded.value",
        params![KEY, new.key()],
    )?;
    tx.commit()?;
    Ok(())
}

fn count(db: &Db, tracker: Tracker, filter: &str) -> Result<u32, CoreError> {
    let n: i64 = db.conn.query_row(
        &format!("SELECT COUNT(*) FROM tracker_entry WHERE tracker = ?1 AND {filter}"),
        [tracker.key()],
        |r| r.get(0),
    )?;
    Ok(n.max(0) as u32)
}

#[uniffi::export]
impl Core {
    /// The tracker that syncs both ways (default AniList). The others are edited by hand.
    pub fn preferred_tracker(&self) -> Tracker {
        self.preferred()
    }

    /// The trackers that can be the preferred one (MangaDex can't: it keeps no chapter count).
    pub fn preferred_tracker_choices(&self) -> Vec<Tracker> {
        CHOICES.to_vec()
    }

    /// Makes `tracker` the preferred tracker (T13). It must be signed in. Changes still waiting
    /// for the old one are sent first; when they can't be, nothing switches and the error says
    /// why. The old tracker's linked titles become entries edited by hand, the new tracker's
    /// manual entries become linked titles, and nothing changes on either tracker. Run
    /// `tracker_sync(tracker, true)` next: it pulls the new list into the library. 🌐 (only when
    /// changes are waiting)
    pub fn set_preferred_tracker(&self, tracker: Tracker) -> Result<(), CoreError> {
        if !CHOICES.contains(&tracker) {
            return Err(CoreError::Tracker(format!(
                "{} can't be the preferred tracker",
                tracker.name()
            )));
        }
        let old = self.preferred();
        if old == tracker {
            return Ok(());
        }
        self.signed_in(tracker)?;
        {
            let _busy = self.sync_ctl.busy.lock().unwrap();
            let (_, why) = self.send_queue_locked(old);
            let waiting = self.sync_queue(Some(old))?.len();
            if waiting > 0 {
                let why = why.map(|w| format!(" ({w})")).unwrap_or_default();
                return Err(CoreError::Tracker(format!(
                    "{waiting} change{} to {} couldn't be sent yet{why}. Try again once they're sent, or clear them in the sync queue.",
                    if waiting == 1 { "" } else { "s" },
                    old.name()
                )));
            }
            switch(&self.db.lock().unwrap(), old, tracker)?;
            self.sync_ctl.forget_pull();
        }
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        self.emit(CoreEvent::TrackersChanged);
        Ok(())
    }

    /// Counts for the sync progress screen: titles on the list, linked, needing a look, not
    /// searched yet. No network.
    pub fn tracker_overview(&self, tracker: Tracker) -> Result<TrackerOverview, CoreError> {
        let db = self.db.lock().unwrap();
        let unlinked = "removed = 0 AND title_id IS NULL";
        let folders: i64 = db.conn.query_row(
            "SELECT COUNT(*) FROM folder WHERE kind = 'tracker_status'",
            [],
            |r| r.get(0),
        )?;
        let pulled = db
            .get(&crate::sync::backup_key(tracker))?
            .is_some_and(|v| !v.is_empty());
        Ok(TrackerOverview {
            tracker,
            total: count(&db, tracker, "removed = 0")?,
            linked: count(&db, tracker, "removed = 0 AND title_id IS NOT NULL")?,
            need_a_look: count(
                &db,
                tracker,
                &format!("{unlinked} AND match_state <> {}", crate::matching::UNTRIED),
            )?,
            waiting: count(
                &db,
                tracker,
                &format!("{unlinked} AND match_state = {}", crate::matching::UNTRIED),
            )?,
            removed: count(&db, tracker, "removed = 1 AND title_id IS NOT NULL")?,
            folders: folders.max(0) as u32,
            pulled,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::manual::{fake_mal, OAuthToken};
    use std::sync::{Arc, Mutex};

    type Forms = Arc<Mutex<Vec<Vec<(String, String)>>>>;

    fn sign_in(core: &Core, tracker: Tracker, user_id: i64, token: String) {
        let account = TrackerAccount {
            tracker,
            user_id,
            name: "reader".into(),
            avatar_url: None,
            expires_at: None,
        };
        tracker::save_account(&core.db.lock().unwrap(), Some(&account), tracker).unwrap();
        tracker::set_token(tracker, Some(token));
    }

    #[test]
    fn reads_mangaupdates_list_items() {
        let item = json!({
            "record": { "series": { "id": 55_123_456_789_i64, "title": "Demo" }, "list_id": 2,
                "status": { "chapter": 40 } },
            "metadata": { "user_rating": 8.0 }
        });
        let e = crate::mangaupdates::parse_list_item(&item, 0).unwrap();
        assert_eq!(e.media_id, 55_123_456_789);
        assert_eq!(
            (e.status, e.remote_status.as_str(), e.progress, e.score),
            (TrackerStatus::Completed, "COMPLETED", 40, 8.0)
        );
        // A custom list counts as Reading.
        let custom = json!({ "series": { "id": 9, "title": "X" }, "list_id": 101 });
        assert_eq!(
            crate::mangaupdates::parse_list_item(&custom, 101)
                .unwrap()
                .status,
            TrackerStatus::Reading
        );
    }

    #[test]
    fn switches_the_preferred_tracker_and_syncs_with_myanimelist() {
        let _turn = crate::sync::tests::TRACKER_TESTS
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let core = Core::in_memory().unwrap();
        let main = || crate::source::demo::MAIN_ID.to_string();
        core.manga_with_chapters(main(), "demo-1".into()).unwrap();
        let title_id = core
            .add_to_library(main(), "demo-1".into(), vec![])
            .unwrap();
        core.mark_read(
            main(),
            "demo-1".into(),
            vec!["demo-1-1".into(), "demo-1-2".into()],
            true,
        )
        .unwrap();
        sign_in(&core, Tracker::AniList, 7, "t".into());
        let blob = OAuthToken {
            access: "m".into(),
            refresh: "r".into(),
            expires_at: chrono::Utc::now().timestamp() + 86_400 * 30,
        }
        .blob();
        sign_in(&core, Tracker::MyAnimeList, 8, blob);
        // The title is linked on AniList (as a pull and a link would leave it).
        core.db
            .lock()
            .unwrap()
            .conn
            .execute(
                "INSERT INTO tracker_entry (tracker, media_id, title, remote_status, progress, score,
                    chapters, title_id)
                 VALUES ('anilist', 1, 'Demo', 'COMPLETED', 2, 80, 2, ?1)",
                [title_id],
            )
            .unwrap();
        assert_eq!(core.preferred_tracker(), Tracker::AniList);
        assert!(core
            .manual_trackers(title_id)
            .unwrap()
            .iter()
            .all(|m| m.tracker != Tracker::AniList));
        // MangaDex can't be preferred; MyAnimeList can, once signed in.
        assert!(core.set_preferred_tracker(Tracker::MangaDex).is_err());

        let remote: Arc<Mutex<(String, u32, f64)>> =
            Arc::new(Mutex::new(("reading".into(), 1, 7.0)));
        let sent: Forms = Arc::default();
        {
            let (remote, sent) = (remote.clone(), sent.clone());
            *fake_mal().lock().unwrap() = Some(Box::new(move |method, url, form| {
                if url.contains("/users/@me/mangalist") {
                    let (s, p, sc) = remote.lock().unwrap().clone();
                    return (
                        200,
                        json!({ "data": [{ "node": { "id": 21, "title": "Demo", "num_chapters": 0 },
                            "list_status": { "status": s, "num_chapters_read": p, "score": sc,
                                "updated_at": "2026-12-01T10:00:00+00:00" } }], "paging": {} }),
                    );
                }
                if method == "PATCH" && url.contains("/manga/21/my_list_status") {
                    sent.lock().unwrap().push(form.to_vec());
                    let get = |k: &str| {
                        form.iter()
                            .find(|(a, _)| a == k)
                            .map(|(_, v)| v.clone())
                            .unwrap_or_default()
                    };
                    let p: u32 = get("num_chapters_read").parse().unwrap();
                    let sc: f64 = get("score").parse().unwrap();
                    *remote.lock().unwrap() = (get("status"), p, sc);
                    return (
                        200,
                        json!({ "status": get("status"), "num_chapters_read": p, "score": sc }),
                    );
                }
                panic!("unexpected MyAnimeList call {method} {url}");
            }));
        }

        core.set_preferred_tracker(Tracker::MyAnimeList).unwrap();
        assert_eq!(core.preferred_tracker(), Tracker::MyAnimeList);
        // AniList is edited by hand now, with the title's entry as it was.
        let anilist = core
            .manual_trackers(title_id)
            .unwrap()
            .into_iter()
            .find(|m| m.tracker == Tracker::AniList)
            .unwrap();
        let e = anilist.entry.unwrap();
        assert_eq!(
            (e.remote_id.as_str(), e.status, e.progress),
            ("1", TrackerStatus::Completed, 2)
        );
        assert!(core
            .manual_trackers(title_id)
            .unwrap()
            .iter()
            .all(|m| m.tracker != Tracker::MyAnimeList));
        assert!(core.tracker_titles(Tracker::AniList).is_err());

        // The first pull brings MyAnimeList's list in, unlinked, with a backup.
        let r = core
            .tracker_sync(Tracker::MyAnimeList, true)
            .unwrap()
            .unwrap();
        assert_eq!((r.added, r.unlinked), (1, 1));
        assert!(r.backup_path.unwrap().contains("myanimelist-"));
        let o = core.tracker_overview(Tracker::MyAnimeList).unwrap();
        assert_eq!((o.total, o.linked, o.pulled), (1, 0, true));
        assert!(o.folders >= 6);

        // Linked, Comicly is ahead (2 read, 1 on the list): the whole entry goes out with the
        // new chapter, keeping status and score.
        core.db
            .lock()
            .unwrap()
            .conn
            .execute(
                "UPDATE tracker_entry SET title_id = ?1 WHERE tracker = 'myanimelist'",
                [title_id],
            )
            .unwrap();
        core.tracker_sync(Tracker::MyAnimeList, true).unwrap();
        let form = sent.lock().unwrap().last().cloned().unwrap();
        assert!(form.contains(&("num_chapters_read".into(), "2".into())));
        assert!(form.contains(&("status".into(), "reading".into())));
        assert!(form.contains(&("score".into(), "7".into())));
        assert_eq!(core.tracker_title(title_id).unwrap().unwrap().progress, 2);
        assert_eq!(
            core.tracker_overview(Tracker::MyAnimeList).unwrap().linked,
            1
        );

        // A folder move goes out as a status, with the chapters kept.
        core.tracker_update(title_id, Some(TrackerStatus::OnHold), None, None)
            .unwrap();
        core.tracker_send_now(Tracker::MyAnimeList).unwrap();
        let form = sent.lock().unwrap().last().cloned().unwrap();
        assert!(form.contains(&("status".into(), "on_hold".into())));
        assert!(form.contains(&("num_chapters_read".into(), "2".into())));

        // Back to AniList: MyAnimeList's link becomes a manual entry, AniList's one a link again.
        core.set_preferred_tracker(Tracker::AniList).unwrap();
        let mal = core
            .manual_trackers(title_id)
            .unwrap()
            .into_iter()
            .find(|m| m.tracker == Tracker::MyAnimeList)
            .unwrap();
        let e = mal.entry.unwrap();
        assert_eq!(
            (e.remote_id.as_str(), e.status, e.progress),
            ("21", TrackerStatus::OnHold, 2)
        );
        let linked = core.tracker_title(title_id).unwrap().unwrap();
        assert_eq!(
            (linked.tracker, linked.media_id, linked.status),
            (Tracker::AniList, 1, TrackerStatus::Completed)
        );
        assert!(core.sync_queue(None).unwrap().is_empty());

        *fake_mal().lock().unwrap() = None;
        tracker::set_token(Tracker::AniList, None);
        tracker::set_token(Tracker::MyAnimeList, None);
    }

    /// MangaBaka as the preferred tracker: the list comes in over several pages (waiting out a
    /// "busy"), a list that ends early changes nothing, and only what differs goes back, so
    /// "considering" and a half chapter stay as they are there.
    #[test]
    fn syncs_with_mangabaka() {
        let _turn = crate::sync::tests::TRACKER_TESTS
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let core = Core::in_memory().unwrap();
        let main = || crate::source::demo::MAIN_ID.to_string();
        core.manga_with_chapters(main(), "demo-1".into()).unwrap();
        let title_id = core
            .add_to_library(main(), "demo-1".into(), vec![])
            .unwrap();
        core.mark_read(
            main(),
            "demo-1".into(),
            vec!["demo-1-1".into(), "demo-1-2".into()],
            true,
        )
        .unwrap();
        let blob = OAuthToken {
            access: "b".into(),
            refresh: "r".into(),
            expires_at: chrono::Utc::now().timestamp() + 86_400 * 30,
        }
        .blob();
        sign_in(&core, Tracker::MangaBaka, 4242, blob);

        // Two entries, one a page: 77 is read here too, 78 is "considering" at chapter 12.5.
        let list: Arc<Mutex<Vec<Value>>> = Arc::new(Mutex::new(vec![
            json!({ "id": 1, "series_id": 77, "state": "reading", "progress_chapter": 1, "rating": 85,
                "updated_at": "2026-12-01T10:00:00.000Z" }),
            json!({ "id": 2, "series_id": 78, "state": "considering", "progress_chapter": 12.5,
                "rating": null, "updated_at": "2026-12-01T10:00:00.000Z" }),
        ]));
        let sent: Arc<Mutex<Vec<(String, Value)>>> = Arc::default();
        let (busy, broken) = (Arc::new(Mutex::new(1)), Arc::new(Mutex::new(false)));
        {
            let (list, sent, busy, broken) =
                (list.clone(), sent.clone(), busy.clone(), broken.clone());
            *crate::mangabaka::fake_mangabaka().lock().unwrap() = Some(Box::new(
                move |method, url, body| {
                    let mut list = list.lock().unwrap();
                    if url.contains("/v2/my/library") {
                        let second = url.contains("page=2");
                        if second && *busy.lock().unwrap() > 0 {
                            *busy.lock().unwrap() -= 1;
                            return (429, json!({ "status": 429 }));
                        }
                        if second && *broken.lock().unwrap() {
                            return (200, Value::Null);
                        }
                        let e = list[second as usize].clone();
                        let next = (!second).then(|| format!("{url}&page=2"));
                        return (
                            200,
                            json!({ "status": 200, "pagination": { "next": next }, "data": [{
                                "series": { "id": e["series_id"], "state": "active", "type": "manga",
                                    "total_chapters": "30",
                                    "titles": [{ "language": "en", "title": format!("Title {}", e["series_id"]) }] },
                                "entry": e, "lists": [] }] }),
                        );
                    }
                    let id: i64 = url.rsplit('/').next().unwrap().parse().unwrap();
                    let e = list.iter_mut().find(|e| e["series_id"] == id).unwrap();
                    if method == "GET" {
                        return (200, json!({ "status": 200, "data": e.clone() }));
                    }
                    assert_eq!(method, "PATCH");
                    sent.lock().unwrap().push((id.to_string(), body.clone()));
                    for (k, v) in body.as_object().unwrap() {
                        e[k] = v.clone();
                    }
                    (200, json!({ "status": 200, "data": true }))
                },
            ));
        }

        assert!(core
            .preferred_tracker_choices()
            .contains(&Tracker::MangaBaka));
        core.set_preferred_tracker(Tracker::MangaBaka).unwrap();
        let r = core
            .tracker_sync(Tracker::MangaBaka, true)
            .unwrap()
            .unwrap();
        assert_eq!((r.added, r.unlinked), (2, 2));
        assert!(r.backup_path.unwrap().contains("mangabaka-"));
        let titles = core.tracker_titles(Tracker::MangaBaka).unwrap();
        let of = |id: i64| titles.iter().find(|t| t.media_id == id).unwrap();
        assert_eq!(
            (of(77).title.as_str(), of(77).status, of(77).progress),
            ("Title 77", TrackerStatus::Reading, 1)
        );
        assert_eq!(
            (of(78).status, of(78).progress),
            (TrackerStatus::Planning, 12)
        );

        // A list that ends early is an error, and nothing counts as removed.
        *broken.lock().unwrap() = true;
        assert!(core.tracker_sync(Tracker::MangaBaka, true).is_err());
        assert_eq!(core.tracker_overview(Tracker::MangaBaka).unwrap().total, 2);
        *broken.lock().unwrap() = false;

        // Linked, and ahead here (2 read, 1 there): only the chapter goes out.
        let link = |media: i64| {
            let db = core.db.lock().unwrap();
            db.conn
                .execute(
                    "UPDATE tracker_entry SET title_id = CASE media_id WHEN ?1 THEN ?2 END
                     WHERE tracker = 'mangabaka'",
                    [media, title_id],
                )
                .unwrap();
        };
        link(77);
        core.tracker_sync(Tracker::MangaBaka, true).unwrap();
        assert_eq!(
            sent.lock().unwrap().clone(),
            vec![("77".to_string(), json!({ "progress_chapter": 2 }))]
        );

        // A score on the "considering" title: neither its state nor chapter 12.5 is sent.
        sent.lock().unwrap().clear();
        link(78);
        core.tracker_update(title_id, None, None, Some(90.0))
            .unwrap();
        core.tracker_send_now(Tracker::MangaBaka).unwrap();
        assert_eq!(
            sent.lock().unwrap().clone(),
            vec![("78".to_string(), json!({ "rating": 90 }))]
        );
        assert_eq!(list.lock().unwrap()[1]["state"], "considering");
        assert_eq!(
            core.preferred_state(Tracker::MangaBaka, 78).unwrap(),
            Some((TrackerStatus::Planning, 12, 90.0))
        );

        // A folder move is the user's own change: it does go out.
        core.tracker_update(title_id, Some(TrackerStatus::Reading), None, None)
            .unwrap();
        core.tracker_send_now(Tracker::MangaBaka).unwrap();
        assert_eq!(list.lock().unwrap()[1]["state"], "reading");

        *crate::mangabaka::fake_mangabaka().lock().unwrap() = None;
        tracker::set_token(Tracker::MangaBaka, None);
    }
}
