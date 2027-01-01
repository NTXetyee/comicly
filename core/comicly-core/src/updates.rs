//! Library refresh and the Updates feed (L10, CORE_REQUESTS #12).
//!
//! A library refresh fetches the chapter list of every library title from its source, with the
//! "Skip completed titles" / "Skip titles not started" settings, and stores it. `store_chapters`
//! notes the chapters a library title didn't have before; `chapter_updates` lists them, newest
//! first. Tracker pulls are separate (`tracker_sync`); platforms run both for a refresh.

use crate::db::Db;
use crate::source;
use crate::{Chapter, Core, CoreError, CoreEvent, MangaStatus};
use rusqlite::params;
use std::collections::HashMap;

/// A chapter a library title gained (L10).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ChapterUpdate {
    pub title_id: i64,
    pub title: String,
    pub source_id: String,
    pub manga_key: String,
    pub cover_url: Option<String>,
    pub chapter: Chapter,
    /// When Comicly first saw the chapter (Unix seconds).
    pub found_at: i64,
    pub read: bool,
    pub downloaded: bool,
}

/// What a library refresh did.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct LibraryRefreshResult {
    /// Titles whose chapters were fetched.
    pub checked: u32,
    /// Titles left out by the refresh settings (completed, not started, local only).
    pub skipped: u32,
    /// Titles the source couldn't answer for (offline, source removed, site error).
    pub failed: u32,
    pub new_chapters: u32,
    /// Names of the titles that gained chapters, most new chapters first.
    pub updated_titles: Vec<String>,
}

pub(crate) fn status_to_i64(s: MangaStatus) -> i64 {
    match s {
        MangaStatus::Unknown => 0,
        MangaStatus::Ongoing => 1,
        MangaStatus::Completed => 2,
        MangaStatus::Cancelled => 3,
        MangaStatus::Hiatus => 4,
    }
}

/// One source's part of a refresh: titles checked, titles failed, (name, new chapters, title id).
type SourceRun = (u32, u32, Vec<(String, u32, i64)>);

struct Candidate {
    id: i64,
    source_id: String,
    key: String,
    name: String,
    cover: Option<String>,
    url: Option<String>,
}

impl Db {
    /// Keeps the source's publishing status, for "Skip completed titles".
    pub(crate) fn set_status(&self, title_id: i64, status: MangaStatus) -> Result<(), CoreError> {
        if status == MangaStatus::Unknown {
            return Ok(());
        }
        self.conn.execute(
            "UPDATE title SET status = ?2 WHERE id = ?1",
            params![title_id, status_to_i64(status)],
        )?;
        Ok(())
    }

    /// Library titles to refresh, and how many the settings leave out.
    fn refresh_candidates(
        &self,
        skip_completed: bool,
        skip_unstarted: bool,
    ) -> Result<(Vec<Candidate>, u32), CoreError> {
        let mut st = self.conn.prepare(
            "SELECT t.id, t.source_id, t.source_key, t.name, t.cover_url, t.url, t.status,
                    EXISTS (SELECT 1 FROM chapter_progress p WHERE p.title_id = t.id AND (p.read = 1 OR p.page > 0))
             FROM library_entry l JOIN title t ON t.id = l.title_id
             ORDER BY t.name COLLATE NOCASE",
        )?;
        let rows = st.query_map([], |r| {
            Ok((
                Candidate {
                    id: r.get(0)?,
                    source_id: r.get(1)?,
                    key: r.get(2)?,
                    name: r.get(3)?,
                    cover: r.get(4)?,
                    url: r.get(5)?,
                },
                r.get::<_, Option<i64>>(6)?,
                r.get::<_, bool>(7)?,
            ))
        })?;
        let (mut keep, mut skipped) = (Vec::new(), 0);
        for row in rows {
            let (c, status, started) = row?;
            let completed = matches!(status, Some(2) | Some(3));
            let local = c.source_id.is_empty() || c.source_id == crate::source::files::ID;
            if local || (skip_completed && completed) || (skip_unstarted && !started) {
                skipped += 1;
            } else {
                keep.push(c);
            }
        }
        Ok((keep, skipped))
    }

    pub(crate) fn chapter_updates(
        &self,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<ChapterUpdate>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT t.id, t.name, t.source_id, t.source_key,
                    COALESCE(NULLIF(t.cover_url, ''), (SELECT e.cover_url FROM tracker_entry e WHERE e.title_id = t.id)),
                    u.found_at,
                    c.key, c.name, c.number, c.volume, c.date_uploaded, c.scanlators, c.lang, c.url, c.thumbnail, c.locked,
                    EXISTS (SELECT 1 FROM chapter_progress p WHERE p.title_id = t.id AND p.chapter_key = c.key AND p.read = 1),
                    EXISTS (SELECT 1 FROM downloaded d WHERE d.title_id = t.id AND d.chapter_key = c.key)
             FROM chapter_update u
             JOIN chapter c ON c.title_id = u.title_id AND c.key = u.chapter_key
             JOIN title t ON t.id = u.title_id
             JOIN library_entry l ON l.title_id = t.id
             ORDER BY u.found_at DESC, t.name COLLATE NOCASE, c.sort
             LIMIT ?1 OFFSET ?2",
        )?;
        let rows = st.query_map(params![limit, offset], |r| {
            let scan: String = r.get(11)?;
            Ok(ChapterUpdate {
                title_id: r.get(0)?,
                title: r.get(1)?,
                source_id: r.get(2)?,
                manga_key: r.get(3)?,
                cover_url: r.get(4)?,
                found_at: r.get(5)?,
                chapter: Chapter {
                    key: r.get(6)?,
                    title: r.get(7)?,
                    number: r.get::<_, Option<f64>>(8)?.map(|v| v as f32),
                    volume: r.get::<_, Option<f64>>(9)?.map(|v| v as f32),
                    date_uploaded: r.get(10)?,
                    scanlators: scan
                        .split('\n')
                        .filter(|s| !s.is_empty())
                        .map(String::from)
                        .collect(),
                    lang: r.get(12)?,
                    url: r.get(13)?,
                    thumbnail: r.get(14)?,
                    locked: r.get::<_, i64>(15)? != 0,
                },
                read: r.get(16)?,
                downloaded: r.get(17)?,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }
}

#[uniffi::export]
impl Core {
    /// Library refresh (L10, design 3.3): fetches the chapters of every library title from its
    /// source, sources side by side and each source's titles one after another, following the
    /// "Skip completed titles" and "Skip titles not started" settings. New chapters go to
    /// `chapter_updates`. Blocks on the network; emits LibraryChanged when anything changed.
    /// The tracker pull is separate: call `tracker_sync` too.
    pub fn refresh_library(&self) -> Result<LibraryRefreshResult, CoreError> {
        let settings = self.db.lock().unwrap().settings()?;
        let (candidates, skipped) = self.db.lock().unwrap().refresh_candidates(
            settings.refresh_ongoing_only,
            settings.refresh_skip_unstarted,
        )?;
        let mut by_source: HashMap<String, Vec<Candidate>> = HashMap::new();
        for c in candidates {
            by_source.entry(c.source_id.clone()).or_default().push(c);
        }
        let results: Vec<SourceRun> = std::thread::scope(|s| {
            let handles: Vec<_> = by_source
                .iter()
                .map(|(source_id, titles)| {
                    s.spawn(move || {
                        let Ok(src) = self.source(source_id) else {
                            return (0, titles.len() as u32, Vec::new());
                        };
                        let (mut checked, mut failed, mut found) = (0, 0, Vec::new());
                        for t in titles {
                            let mut known = source::bare_manga(source_id, &t.key);
                            known.title = t.name.clone();
                            known.cover_url = t.cover.clone();
                            known.url = t.url.clone();
                            let fetched = src.manga(&known, true, true).and_then(|(d, ch)| {
                                let mut db = self.db.lock().unwrap();
                                db.set_status(t.id, d.status)?;
                                match ch {
                                    Some(ch) if !ch.is_empty() => db.store_chapters(t.id, &ch),
                                    _ => Ok(0),
                                }
                            });
                            match fetched {
                                Ok(n) => {
                                    checked += 1;
                                    if n > 0 {
                                        found.push((t.name.clone(), n, t.id));
                                    }
                                }
                                Err(_) => failed += 1,
                            }
                        }
                        (checked, failed, found)
                    })
                })
                .collect();
            handles
                .into_iter()
                .map(|h| h.join().unwrap_or((0, 0, Vec::new())))
                .collect()
        });
        let mut r = LibraryRefreshResult {
            checked: 0,
            skipped,
            failed: 0,
            new_chapters: 0,
            updated_titles: Vec::new(),
        };
        let mut found = Vec::new();
        for (checked, failed, f) in results {
            r.checked += checked;
            r.failed += failed;
            found.extend(f);
        }
        found.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
        r.new_chapters = found.iter().map(|f| f.1).sum();
        r.updated_titles = found.iter().map(|f| f.0.clone()).collect();
        for f in &found {
            // A tracker ahead of the stored chapters can mark the new ones read now.
            self.sync_after_chapters(f.2);
        }
        if r.checked > 0 {
            self.emit(CoreEvent::LibraryChanged);
        }
        Ok(r)
    }

    /// New chapters found for library titles, newest first (L10). Titles removed from the
    /// library drop out; chapters the source no longer lists too.
    pub fn chapter_updates(
        &self,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<ChapterUpdate>, CoreError> {
        self.db.lock().unwrap().chapter_updates(limit, offset)
    }
}
