//! Changing the source a title reads from (design M10), one title or many at once.
//!
//! The library title moves to the same series on another source: read chapters (matched by
//! chapter number), folders, the reading mode, History and the tracker link move with it, and
//! the old title leaves the library. The tracker isn't touched: removing the old title here is a
//! move, not a removal (decision 24 doesn't apply). Afterwards the usual 3.2 reconcile runs, so
//! a linked title also takes the tracker's progress on the new chapters.

use crate::matching::{normalize, pick, score};
use crate::{Core, CoreError, CoreEvent};
use rusqlite::{params, OptionalExtension};
use std::sync::atomic::{AtomicU32, AtomicUsize, Ordering};
use std::sync::Mutex;

/// A title on another source that a library title could move to.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct MigrationCandidate {
    pub source_id: String,
    pub key: String,
    pub title: String,
    pub cover_url: Option<String>,
    /// How well the name matches, 0–1 (0.9 and up is a confident match).
    pub score: f64,
    /// Library title id when this one is already in the library.
    pub in_library: Option<i64>,
}

/// What moves with a title. Tracking always moves.
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct MigrateOptions {
    /// Mark the same chapter numbers read on the new source.
    pub keep_read: bool,
    /// Keep the title in its custom folders (tracker folders always move).
    pub keep_folders: bool,
    /// Delete the old source's downloaded chapters.
    pub delete_old_downloads: bool,
}

/// One title moved.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct MigrateResult {
    /// The library title now (on the new source).
    pub title_id: i64,
    /// Chapters marked read on the new source.
    pub read_moved: u32,
}

/// Many titles moved to one source.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct MigrateBatchResult {
    pub moved: u32,
    /// Already on that source.
    pub skipped: u32,
    /// Names of titles with no clear match there: move them one by one.
    pub not_found: Vec<String>,
    /// "Name: what went wrong" for titles that couldn't be searched or moved.
    pub failed: Vec<String>,
}

const WORKERS: usize = 2;
/// Source errors in a row that end a batch.
const GIVE_UP_AFTER: u32 = 3;

struct Old {
    source_id: String,
    key: String,
    name: String,
    names: Vec<String>,
}

fn old_title(core: &Core, title_id: i64) -> Result<Old, CoreError> {
    let db = core.db.lock().unwrap();
    let (source_id, key, name): (String, String, String) = db
        .conn
        .query_row(
            "SELECT t.source_id, t.source_key, t.name FROM title t
             JOIN library_entry l ON l.title_id = t.id WHERE t.id = ?1",
            [title_id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )
        .optional()?
        .ok_or(CoreError::TitleNotFound)?;
    // The tracker's names help when the source calls it something else.
    let tracked: Option<(String, String)> = db
        .conn
        .query_row(
            "SELECT title, alt_titles FROM tracker_entry WHERE title_id = ?1",
            [title_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()?;
    let mut names = vec![name.clone()];
    if let Some((t, alt)) = tracked {
        names.push(t);
        names.extend(alt.lines().map(String::from));
    }
    names.retain(|n| !n.trim().is_empty());
    let mut seen = Vec::new();
    names.retain(|n| {
        let k = normalize(n);
        let new = !seen.contains(&k);
        seen.push(k);
        new
    });
    Ok(Old {
        source_id,
        key,
        name,
        names,
    })
}

#[uniffi::export]
impl Core {
    /// Searches one source for the title to move a library title to, best match first. `query`
    /// None searches its name (and the linked tracker entry's main name).
    pub fn migration_search(
        &self,
        title_id: i64,
        source_id: String,
        query: Option<String>,
    ) -> Result<Vec<MigrationCandidate>, CoreError> {
        let old = old_title(self, title_id)?;
        self.search_for(&old, &source_id, query)
    }

    /// Moves a library title to `key` on `source_id`. Returns the new library title.
    pub fn migrate_title(
        &self,
        title_id: i64,
        source_id: String,
        key: String,
        options: MigrateOptions,
    ) -> Result<MigrateResult, CoreError> {
        let result = self.migrate_one(title_id, &source_id, &key, options)?;
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        self.emit(CoreEvent::HistoryChanged);
        self.emit(CoreEvent::TrackersChanged);
        Ok(result)
    }

    /// Moves many library titles to one source, each to its confident name match there (the
    /// same rule as tracker matching). Reports `Migrating` as it goes. Titles without a clear
    /// match stay where they are.
    pub fn migrate_titles(
        &self,
        title_ids: Vec<i64>,
        source_id: String,
        options: MigrateOptions,
    ) -> Result<MigrateBatchResult, CoreError> {
        self.source(&source_id)?;
        let total = title_ids.len() as u32;
        let next = AtomicUsize::new(0);
        let done = AtomicU32::new(0);
        // A source that keeps failing (down, browser check) stops the batch instead of timing out
        // on every title.
        let errors_in_row = AtomicU32::new(0);
        let result = Mutex::new(MigrateBatchResult {
            moved: 0,
            skipped: 0,
            not_found: Vec::new(),
            failed: Vec::new(),
        });
        self.emit(CoreEvent::Migrating {
            done: 0,
            total,
            moved: 0,
        });
        std::thread::scope(|s| {
            for _ in 0..WORKERS {
                s.spawn(|| loop {
                    let i = next.fetch_add(1, Ordering::SeqCst);
                    let Some(&id) = title_ids.get(i) else { return };
                    let outcome = if errors_in_row.load(Ordering::SeqCst) >= GIVE_UP_AFTER {
                        Err(CoreError::Source("skipped: the source kept failing".into()))
                    } else {
                        let o = self.migrate_best(id, &source_id, options);
                        match &o {
                            Err(
                                CoreError::Network(_)
                                | CoreError::Challenge(_)
                                | CoreError::Source(_),
                            ) => {
                                errors_in_row.fetch_add(1, Ordering::SeqCst);
                            }
                            _ => errors_in_row.store(0, Ordering::SeqCst),
                        }
                        o
                    };
                    let moved = {
                        let mut r = result.lock().unwrap();
                        match outcome {
                            Ok(Some(true)) => r.moved += 1,
                            Ok(Some(false)) => r.skipped += 1,
                            Ok(None) => r.not_found.push(title_name(self, id)),
                            Err(e) => r.failed.push(format!("{}: {e}", title_name(self, id))),
                        }
                        r.moved
                    };
                    let d = done.fetch_add(1, Ordering::SeqCst) + 1;
                    self.emit(CoreEvent::Migrating {
                        done: d,
                        total,
                        moved,
                    });
                });
            }
        });
        self.emit(CoreEvent::LibraryChanged);
        self.emit(CoreEvent::FoldersChanged);
        self.emit(CoreEvent::HistoryChanged);
        self.emit(CoreEvent::TrackersChanged);
        Ok(result.into_inner().unwrap())
    }
}

fn title_name(core: &Core, id: i64) -> String {
    core.db
        .lock()
        .unwrap()
        .conn
        .query_row("SELECT name FROM title WHERE id = ?1", [id], |r| r.get(0))
        .unwrap_or_default()
}

impl Core {
    fn search_for(
        &self,
        old: &Old,
        source_id: &str,
        query: Option<String>,
    ) -> Result<Vec<MigrationCandidate>, CoreError> {
        let queries: Vec<String> = match query.filter(|q| !q.trim().is_empty()) {
            Some(q) => vec![q],
            None => old.names.iter().take(2).cloned().collect(),
        };
        let names: Vec<String> = old.names.iter().map(|n| normalize(n)).collect();
        let mut out: Vec<MigrationCandidate> = Vec::new();
        let mut first_err = None;
        for q in &queries {
            let page =
                match self.browse(source_id.to_string(), None, Some(q.clone()), Vec::new(), 1) {
                    Ok(p) => p,
                    Err(e) => {
                        first_err.get_or_insert(e);
                        continue;
                    }
                };
            for m in page.items {
                if out.iter().any(|c| c.key == m.key) {
                    continue;
                }
                out.push(MigrationCandidate {
                    score: score(&names, &m.title),
                    source_id: m.source_id,
                    key: m.key,
                    title: m.title,
                    cover_url: m.cover_url,
                    in_library: m.in_library,
                });
            }
        }
        if out.is_empty() {
            if let Some(e) = first_err {
                return Err(e);
            }
        }
        out.sort_by(|a, b| b.score.total_cmp(&a.score));
        Ok(out)
    }

    /// Some(true) moved, Some(false) already there, None no clear match.
    fn migrate_best(
        &self,
        title_id: i64,
        source_id: &str,
        options: MigrateOptions,
    ) -> Result<Option<bool>, CoreError> {
        let old = old_title(self, title_id)?;
        if old.source_id == source_id {
            return Ok(Some(false));
        }
        let found = self.search_for(&old, source_id, None)?;
        let names: Vec<String> = old.names.iter().map(|n| normalize(n)).collect();
        let Some(best) = pick(&names, &found, |c| &c.title, |c| &c.key) else {
            return Ok(None);
        };
        self.migrate_one(title_id, source_id, &best.key, options)?;
        Ok(Some(true))
    }

    fn migrate_one(
        &self,
        title_id: i64,
        source_id: &str,
        key: &str,
        options: MigrateOptions,
    ) -> Result<MigrateResult, CoreError> {
        // Details and chapters of the new title, stored.
        self.manga_with_chapters(source_id.to_string(), key.to_string())?;
        self.migrate_fetched(title_id, source_id, key, options)
    }

    /// `migrate_one` to a title whose details and chapters were fetched just now.
    pub(crate) fn migrate_fetched(
        &self,
        title_id: i64,
        source_id: &str,
        key: &str,
        options: MigrateOptions,
    ) -> Result<MigrateResult, CoreError> {
        let old = old_title(self, title_id)?;
        if old.source_id == source_id && old.key == key {
            return Ok(MigrateResult {
                title_id,
                read_moved: 0,
            });
        }
        let old_downloads: Vec<String>;
        let (new_id, read_moved) = {
            let mut db = self.db.lock().unwrap();
            let new_id = db
                .title_id(source_id, key)?
                .ok_or(CoreError::TitleNotFound)?;
            let old_linked = linked_entry(&db, title_id)?;
            let new_linked = linked_entry(&db, new_id)?;
            if old_linked.is_some() && new_linked.is_some() {
                return Err(CoreError::Tracker(format!(
                    "{} on the new source is already linked to another tracker title",
                    old.name
                )));
            }
            let tx = db.conn.transaction()?;
            // Library entry, keeping when it was added.
            tx.execute(
                "INSERT OR IGNORE INTO library_entry (title_id, added_at)
                 SELECT ?2, added_at FROM library_entry WHERE title_id = ?1",
                params![title_id, new_id],
            )?;
            tx.execute(
                "INSERT OR IGNORE INTO folder_entry (folder_id, title_id)
                 SELECT e.folder_id, ?2 FROM folder_entry e JOIN folder f ON f.id = e.folder_id
                 WHERE e.title_id = ?1 AND (f.kind = 'tracker_status' OR ?3)",
                params![title_id, new_id, options.keep_folders],
            )?;
            // Read chapters, by chapter number.
            let mut read_moved = 0u32;
            if options.keep_read {
                let old_progress: Vec<(f64, bool, u32, Option<u32>)> = {
                    let mut st = tx.prepare(
                        "SELECT c.number, p.read, p.page, p.page_count FROM chapter_progress p
                         JOIN chapter c ON c.title_id = p.title_id AND c.key = p.chapter_key
                         WHERE p.title_id = ?1 AND c.number IS NOT NULL",
                    )?;
                    let rows = st.query_map([title_id], |r| {
                        Ok((r.get(0)?, r.get::<_, i64>(1)? != 0, r.get(2)?, r.get(3)?))
                    })?;
                    rows.collect::<Result<_, _>>()?
                };
                let new_chapters: Vec<(String, f64)> = {
                    let mut st = tx.prepare(
                        "SELECT key, number FROM chapter WHERE title_id = ?1 AND number IS NOT NULL",
                    )?;
                    let rows = st.query_map([new_id], |r| Ok((r.get(0)?, r.get(1)?)))?;
                    rows.collect::<Result<_, _>>()?
                };
                for (number, read, page, page_count) in &old_progress {
                    for (k, n) in &new_chapters {
                        if (n - number).abs() > 0.001 {
                            continue;
                        }
                        let changed = tx.execute(
                            "INSERT INTO chapter_progress
                                 (title_id, chapter_key, read, page, page_count, updated_at)
                             VALUES (?1, ?2, ?3, ?4, ?5, ?6)
                             ON CONFLICT (title_id, chapter_key) DO UPDATE SET
                                 read = MAX(read, excluded.read)
                             WHERE excluded.read > read",
                            params![
                                new_id,
                                k,
                                *read as i64,
                                if *read { 0 } else { *page },
                                if *read { None } else { *page_count },
                                crate::db_m1::now()
                            ],
                        )?;
                        if *read && changed > 0 {
                            read_moved += 1;
                        }
                    }
                }
            }
            tx.execute(
                "UPDATE title SET reading_mode = (SELECT reading_mode FROM title WHERE id = ?1)
                 WHERE id = ?2 AND reading_mode IS NULL",
                params![title_id, new_id],
            )?;
            // History moves with the title; when both have some, the newest stays.
            tx.execute(
                "DELETE FROM history WHERE title_id = ?2 AND read_at <
                     (SELECT read_at FROM history WHERE title_id = ?1)",
                params![title_id, new_id],
            )?;
            tx.execute(
                "UPDATE history SET title_id = ?2,
                     chapter_key = (SELECT n.key FROM chapter n JOIN chapter o
                         ON o.title_id = ?1 AND o.key = history.chapter_key
                         WHERE n.title_id = ?2 AND abs(n.number - o.number) < 0.001 LIMIT 1)
                 WHERE title_id = ?1 AND NOT EXISTS (SELECT 1 FROM history WHERE title_id = ?2)",
                params![title_id, new_id],
            )?;
            tx.execute("DELETE FROM history WHERE title_id = ?1", [title_id])?;
            // The tracker link moves; it was chosen for this series, so it stays manual.
            tx.execute(
                "UPDATE tracker_entry SET title_id = ?2, match_state = ?3, last_synced_progress = NULL
                 WHERE title_id = ?1",
                params![title_id, new_id, crate::matching::MANUAL],
            )?;
            tx.execute(
                "UPDATE OR IGNORE manual_track SET title_id = ?2 WHERE title_id = ?1",
                params![title_id, new_id],
            )?;
            tx.execute(
                "INSERT INTO import_hold (title_id, progress)
                     SELECT ?2, progress FROM import_hold WHERE title_id = ?1
                 ON CONFLICT (title_id) DO UPDATE SET progress = MAX(progress, excluded.progress)",
                params![title_id, new_id],
            )?;
            tx.execute("DELETE FROM import_hold WHERE title_id = ?1", [title_id])?;
            tx.execute(
                "UPDATE OR IGNORE import_link SET title_id = ?2 WHERE title_id = ?1",
                params![title_id, new_id],
            )?;
            tx.execute("DELETE FROM download WHERE title_id = ?1", [title_id])?;
            tx.execute("DELETE FROM library_entry WHERE title_id = ?1", [title_id])?;
            tx.execute("DELETE FROM folder_entry WHERE title_id = ?1", [title_id])?;
            tx.commit()?;
            old_downloads = if options.delete_old_downloads {
                let mut st = db
                    .conn
                    .prepare("SELECT chapter_key FROM downloaded WHERE title_id = ?1")?;
                let rows = st.query_map([title_id], |r| r.get(0))?;
                rows.collect::<Result<_, _>>()?
            } else {
                Vec::new()
            };
            (new_id, read_moved)
        };
        if !old_downloads.is_empty() {
            self.delete_downloads(old.source_id.clone(), old.key.clone(), old_downloads)?;
        }
        // 3.2 with the tracker: its progress marks the new chapters read (or ours goes out).
        self.sync_after_chapters(new_id);
        Ok(MigrateResult {
            title_id: new_id,
            read_moved,
        })
    }
}

fn linked_entry(db: &crate::db::Db, title_id: i64) -> Result<Option<i64>, CoreError> {
    Ok(db
        .conn
        .query_row(
            "SELECT media_id FROM tracker_entry WHERE title_id = ?1",
            [title_id],
            |r| r.get(0),
        )
        .optional()?)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::source::demo::MAIN_ID;

    const ALL: MigrateOptions = MigrateOptions {
        keep_read: true,
        keep_folders: true,
        delete_old_downloads: false,
    };

    #[test]
    fn moves_a_title_with_its_reading() {
        let core = Core::in_memory().unwrap();
        let demo = MAIN_ID.to_string();
        let first = core
            .browse(demo.clone(), None, Some("crimson".into()), Vec::new(), 1)
            .unwrap()
            .items[0]
            .clone();
        let folder = core.create_folder("Favourites".into()).unwrap();
        let old = core
            .add_to_library(demo.clone(), first.key.clone(), vec![folder.id])
            .unwrap();
        let chapters = core
            .manga_with_chapters(demo.clone(), first.key.clone())
            .unwrap()
            .chapters;
        let read: Vec<String> = chapters
            .iter()
            .rev()
            .take(3)
            .map(|c| c.key.clone())
            .collect();
        core.mark_read(demo.clone(), first.key.clone(), read, true)
            .unwrap();
        core.record_opened(demo.clone(), first.key.clone()).unwrap();

        // The demo source's other titles have the same chapter numbers, so they stand in for
        // the same series on another source.
        let found = core
            .migration_search(old, demo.clone(), Some("golden".into()))
            .unwrap();
        let target = found[0].clone();
        let r = core
            .migrate_title(old, demo.clone(), target.key.clone(), ALL)
            .unwrap();
        assert_eq!(r.read_moved, 3);
        let lib = core.library(None).unwrap();
        assert!(lib.iter().all(|t| t.title_id != old));
        assert!(lib.iter().any(|t| t.title_id == r.title_id));
        assert_eq!(core.title_folders(r.title_id).unwrap(), vec![folder.id]);
        assert_eq!(
            core.chapter_progress(demo.clone(), target.key.clone())
                .unwrap()
                .iter()
                .filter(|p| p.read)
                .count(),
            3
        );
        let history = core.history(10, 0).unwrap();
        assert_eq!(history[0].title_id, r.title_id);
    }

    #[test]
    fn a_linked_title_keeps_its_tracker_entry() {
        use crate::tracker::Tracker;
        let core = Core::in_memory().unwrap();
        let demo = MAIN_ID.to_string();
        let from = core
            .browse(demo.clone(), None, Some("crimson".into()), Vec::new(), 1)
            .unwrap()
            .items[0]
            .clone();
        let to = core
            .browse(demo.clone(), None, Some("golden".into()), Vec::new(), 1)
            .unwrap()
            .items[0]
            .clone();
        core.db
            .lock()
            .unwrap()
            .conn
            .execute(
                "INSERT INTO tracker_entry (tracker, media_id, entry_id, title, remote_status, progress)
                 VALUES ('anilist', 7, 7, ?1, 'CURRENT', 4)",
                [&from.title],
            )
            .unwrap();
        let old = core
            .link_entry(Tracker::AniList, 7, demo.clone(), from.key.clone(), true)
            .unwrap();
        let without_read = MigrateOptions {
            keep_read: false,
            ..ALL
        };
        let r = core
            .migrate_title(old, demo.clone(), to.key.clone(), without_read)
            .unwrap();
        let db = core.db.lock().unwrap();
        // The entry follows; nothing goes to AniList (no removal, no lower progress).
        let linked: i64 = db
            .conn
            .query_row(
                "SELECT title_id FROM tracker_entry WHERE media_id = 7",
                [],
                |x| x.get(0),
            )
            .unwrap();
        assert_eq!(linked, r.title_id);
        let queued: i64 = db
            .conn
            .query_row("SELECT COUNT(*) FROM sync_queue", [], |x| x.get(0))
            .unwrap();
        assert_eq!(queued, 0);
        // AniList's progress (4) marks chapters 1–4 read on the new source.
        let read: i64 = db
            .conn
            .query_row(
                "SELECT COUNT(*) FROM chapter_progress WHERE title_id = ?1 AND read = 1",
                [r.title_id],
                |x| x.get(0),
            )
            .unwrap();
        assert_eq!(read, 4);
        // Still in its AniList status folder.
        drop(db);
        let reading = core
            .folders()
            .unwrap()
            .into_iter()
            .find(|f| f.name == "Reading")
            .unwrap();
        assert!(core
            .title_folders(r.title_id)
            .unwrap()
            .contains(&reading.id));
    }

    #[test]
    fn moves_many_by_confident_name() {
        let core = Core::in_memory().unwrap();
        let demo = MAIN_ID.to_string();
        let item = core
            .browse(demo.clone(), None, Some("lunar".into()), Vec::new(), 1)
            .unwrap()
            .items[0]
            .clone();
        let id = core.add_to_library(demo.clone(), item.key, vec![]).unwrap();
        // Same source: nothing to do.
        let r = core.migrate_titles(vec![id], demo.clone(), ALL).unwrap();
        assert_eq!((r.moved, r.skipped), (0, 1));
        // An unknown source fails as a whole.
        assert!(core.migrate_titles(vec![id], "nope".into(), ALL).is_err());
    }
}
