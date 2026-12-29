//! M3 slice 3: matching tracker titles to sources (design 3.4).
//!
//! After a pull, AniList entries without a source are searched for in the installed sources, the
//! preferred source first. A result links when its name is a confident match (≥ 0.90 after
//! normalising) and clearly ahead (0.08) of the source's next result; otherwise the entry stays
//! unlinked for the user to link. Library titles are tried first (no network), and a title added
//! from a source is matched against unlinked entries.
//!
//! Deviation from 3.4: the AniList list query carries no authors, years or source chapter counts,
//! so the score is the name similarity alone (the strict threshold and the lead keep it safe).
//! A link the user made or undid is never changed automatically.

use crate::db::Db;
use crate::tracker::Tracker;
use crate::{Core, CoreError, CoreEvent};
use rusqlite::params;
use std::collections::{HashMap, HashSet};
use std::sync::atomic::{AtomicU32, AtomicUsize, Ordering};
use std::sync::Mutex;

/// Matching state of a tracker entry (`tracker_entry.match_state`).
pub(crate) const UNTRIED: i64 = 0;
/// Searched; nothing confident. Tried again when a source is installed.
pub(crate) const NO_MATCH: i64 = 1;
/// The user unlinked or linked it by hand: never matched automatically.
pub(crate) const MANUAL: i64 = 2;

const CONFIDENT: f64 = 0.90;
const LEAD: f64 = 0.08;
/// Names searched per entry and source (the main name, then one other).
const QUERIES_PER_SOURCE: usize = 2;
/// Source searches running at once (3.4: at most 2).
const WORKERS: usize = 2;

// ---- names ------------------------------------------------------------------------------------

fn fold(c: char) -> char {
    match c {
        'ā' | 'â' | 'á' | 'à' | 'ä' | 'ã' | 'å' => 'a',
        'ē' | 'é' | 'è' | 'ê' | 'ë' => 'e',
        'ī' | 'í' | 'ì' | 'î' | 'ï' => 'i',
        'ō' | 'ô' | 'ó' | 'ò' | 'ö' | 'õ' | 'ø' => 'o',
        'ū' | 'û' | 'ú' | 'ù' | 'ü' => 'u',
        'ñ' => 'n',
        'ç' => 'c',
        '’' | '\'' => '\0',
        _ => c,
    }
}

/// 3.4 normalisation: lowercase, accents and long vowels folded (ō/ou/oo → o), punctuation and
/// articles dropped, "+" read as a word, "[Webtoon]"-style brackets and "(Official)" removed, words sorted.
pub(crate) fn normalize(name: &str) -> String {
    let lower = name.to_lowercase();
    let mut cleaned = String::with_capacity(lower.len());
    let mut depth = 0;
    for c in lower.chars() {
        match c {
            '[' => depth += 1,
            ']' => depth = (depth - 1).max(0),
            _ if depth > 0 => {}
            // "Citrus+" is the sequel of "Citrus", not the same title.
            '+' => cleaned.push_str(" plus "),
            _ => cleaned.push(c),
        }
    }
    let cleaned = cleaned.replace("(official)", " ");
    let mut words: Vec<String> = cleaned
        .chars()
        .map(fold)
        .filter(|c| *c != '\0')
        .map(|c| if c.is_alphanumeric() { c } else { ' ' })
        .collect::<String>()
        .split_whitespace()
        .filter(|w| !matches!(*w, "the" | "a" | "an"))
        .map(|w| {
            if w.is_ascii() {
                w.replace("ou", "o").replace("oo", "o").replace("uu", "u")
            } else {
                w.to_string()
            }
        })
        .collect();
    words.sort();
    words.join(" ")
}

fn levenshtein(a: &[char], b: &[char]) -> usize {
    let mut prev: Vec<usize> = (0..=b.len()).collect();
    let mut cur = vec![0; b.len() + 1];
    for (i, ca) in a.iter().enumerate() {
        cur[0] = i + 1;
        for (j, cb) in b.iter().enumerate() {
            let cost = usize::from(ca != cb);
            cur[j + 1] = (prev[j + 1] + 1).min(cur[j] + 1).min(prev[j] + cost);
        }
        std::mem::swap(&mut prev, &mut cur);
    }
    prev[b.len()]
}

/// Similarity of two normalised names, 0–1 (token-sort ratio).
pub(crate) fn similarity(a: &str, b: &str) -> f64 {
    if a.is_empty() || b.is_empty() {
        return 0.0;
    }
    let (a, b): (Vec<char>, Vec<char>) = (a.chars().collect(), b.chars().collect());
    1.0 - levenshtein(&a, &b) as f64 / a.len().max(b.len()) as f64
}

/// The best similarity between any of an entry's names and a candidate's name.
pub(crate) fn score(names: &[String], candidate: &str) -> f64 {
    let c = normalize(candidate);
    names.iter().map(|n| similarity(n, &c)).fold(0.0, f64::max)
}

/// Picks the confident candidate among one source's results, if any: ≥ 0.90 and 0.08 ahead of
/// the next different title.
pub(crate) fn pick<'a, T>(
    names: &[String],
    candidates: &'a [T],
    name_of: impl Fn(&T) -> &str,
    id_of: impl Fn(&T) -> &str,
) -> Option<&'a T> {
    let mut scored: Vec<(f64, &T)> = candidates
        .iter()
        .map(|c| (score(names, name_of(c)), c))
        .collect();
    scored.sort_by(|a, b| b.0.total_cmp(&a.0));
    let (best, top) = *scored.first()?;
    if best < CONFIDENT {
        return None;
    }
    let runner_up = scored
        .iter()
        .skip(1)
        .find(|(_, c)| id_of(c) != id_of(top))
        .map_or(0.0, |(s, _)| *s);
    (best - runner_up >= LEAD).then_some(top)
}

/// (tracker key, media id, normalised names)
type NamedEntry = (String, i64, Vec<String>);

/// One matching run: the sources to search, those that failed during it, and the link lock.
struct Run {
    sources: Vec<crate::SourceInfo>,
    failed: Mutex<HashSet<String>>,
    linking: Mutex<()>,
}

struct Entry {
    media_id: i64,
    /// AniList's format (MANGA, NOVEL, ONE_SHOT).
    format: String,
    names: Vec<String>,
    /// Names to search for, in order.
    queries: Vec<String>,
}

fn untried(db: &Db, tracker: Tracker) -> Result<Vec<Entry>, CoreError> {
    let mut st = db.conn.prepare(
        "SELECT media_id, title, alt_titles, COALESCE(format, '') FROM tracker_entry
         WHERE tracker = ?1 AND title_id IS NULL AND removed = 0 AND match_state = ?2
         ORDER BY title COLLATE NOCASE",
    )?;
    let rows = st.query_map(params![tracker.key(), UNTRIED], |r| {
        Ok((
            r.get::<_, i64>(0)?,
            r.get::<_, String>(1)?,
            r.get::<_, String>(2)?,
            r.get::<_, String>(3)?,
        ))
    })?;
    let mut out = Vec::new();
    for row in rows {
        let (media_id, title, alt, format) = row?;
        let mut queries = vec![title.clone()];
        for a in alt.lines().filter(|a| !a.is_empty()) {
            if !queries.iter().any(|q| normalize(q) == normalize(a)) {
                queries.push(a.to_string());
            }
        }
        let names = queries.iter().map(|q| normalize(q)).collect();
        out.push(Entry {
            media_id,
            format,
            names,
            queries,
        });
    }
    Ok(out)
}

/// Library titles not linked to any tracker entry: (title id, name).
fn free_library_titles(db: &Db) -> Result<Vec<(i64, String)>, CoreError> {
    let mut st = db.conn.prepare(
        "SELECT t.id, t.name FROM library_entry l JOIN title t ON t.id = l.title_id
         WHERE t.name <> '' AND NOT EXISTS (SELECT 1 FROM tracker_entry e WHERE e.title_id = t.id)",
    )?;
    let rows = st.query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?;
    Ok(rows.collect::<Result<_, _>>()?)
}

fn title_linked(db: &Db, source_id: &str, key: &str) -> bool {
    db.conn
        .query_row(
            "SELECT 1 FROM tracker_entry e JOIN title t ON t.id = e.title_id
             WHERE t.source_id = ?1 AND t.source_key = ?2",
            params![source_id, key],
            |_| Ok(()),
        )
        .is_ok()
}

fn set_state(db: &Db, tracker: Tracker, media_id: i64, state: i64) {
    let _ = db.conn.execute(
        "UPDATE tracker_entry SET match_state = ?3 WHERE tracker = ?1 AND media_id = ?2",
        params![tracker.key(), media_id, state],
    );
}

// ---- the job ----------------------------------------------------------------------------------

impl Core {
    /// Matches every untried unlinked entry. Runs on the sync worker; emits `TrackerMatching` as it
    /// goes and the usual library events when something links. Stops early when the core closes.
    pub(crate) fn auto_link(&self, tracker: Tracker, stop: &(dyn Fn() -> bool + Sync)) {
        let Ok(mut entries) = untried(&self.db.lock().unwrap(), tracker) else {
            return;
        };
        let sources = self.installed_sources().unwrap_or_default();
        // No sources yet: nothing to search; the entries wait for the first install.
        if entries.is_empty() || sources.is_empty() {
            return;
        }
        // Two list entries with the same name (a novel and its manga, a remake): whichever were
        // searched first would take the source title. Leave them, and novels, to the user.
        let mut by_name: HashMap<String, u32> = HashMap::new();
        for e in &entries {
            *by_name.entry(e.names[0].clone()).or_default() += 1;
        }
        let db = self.db.lock().unwrap();
        entries.retain(|e| {
            let skip = by_name[&e.names[0]] > 1 || e.format == "NOVEL";
            if skip {
                set_state(&db, tracker, e.media_id, NO_MATCH);
            }
            !skip
        });
        drop(db);
        if entries.is_empty() {
            self.emit(CoreEvent::TrackersChanged);
            return;
        }
        let total = entries.len() as u32;
        let done = AtomicU32::new(0);
        let linked = AtomicU32::new(0);
        self.emit(CoreEvent::TrackerMatching {
            done: 0,
            total,
            linked: 0,
        });
        let run = Run {
            sources,
            failed: Mutex::new(HashSet::new()),
            linking: Mutex::new(()),
        };
        let next = AtomicUsize::new(0);
        std::thread::scope(|s| {
            for _ in 0..WORKERS {
                s.spawn(|| loop {
                    let i = next.fetch_add(1, Ordering::SeqCst);
                    let Some(entry) = entries.get(i) else { return };
                    if stop() {
                        return;
                    }
                    if self.match_entry(tracker, entry, &run) {
                        linked.fetch_add(1, Ordering::SeqCst);
                    }
                    let d = done.fetch_add(1, Ordering::SeqCst) + 1;
                    self.emit(CoreEvent::TrackerMatching {
                        done: d,
                        total,
                        linked: linked.load(Ordering::SeqCst),
                    });
                });
            }
        });
        self.emit(CoreEvent::TrackersChanged);
    }

    /// Library first, then each source in the user's order. Returns whether it linked. Marks the
    /// entry "no match" only when every source answered; a source that failed (offline, busy, a
    /// browser check) is skipped for the rest of the run and the entry is tried again next time.
    fn match_entry(&self, tracker: Tracker, entry: &Entry, run: &Run) -> bool {
        let free = free_library_titles(&self.db.lock().unwrap()).unwrap_or_default();
        if let Some((title_id, _)) = pick(&entry.names, &free, |t| &t.1, |t| &t.1) {
            let ids = {
                let db = self.db.lock().unwrap();
                db.conn
                    .query_row(
                        "SELECT source_id, source_key FROM title WHERE id = ?1",
                        [title_id],
                        |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)),
                    )
                    .ok()
            };
            if let Some((source_id, key)) = ids {
                let _one = run.linking.lock().unwrap();
                if self.link_auto(tracker, entry.media_id, source_id, key) {
                    return true;
                }
            }
        }
        let mut complete = true;
        for source in &run.sources {
            if run.failed.lock().unwrap().contains(&source.id) {
                complete = false;
                continue;
            }
            for query in entry.queries.iter().take(QUERIES_PER_SOURCE) {
                let page = match self.browse(
                    source.id.clone(),
                    None,
                    Some(query.clone()),
                    Vec::new(),
                    1,
                ) {
                    Ok(page) => page,
                    Err(_) => {
                        run.failed.lock().unwrap().insert(source.id.clone());
                        complete = false;
                        break;
                    }
                };
                let Some(m) = pick(&entry.names, &page.items, |m| &m.title, |m| &m.key) else {
                    continue;
                };
                // One link at a time, so two searches never take the same source title.
                let _one = run.linking.lock().unwrap();
                if title_linked(&self.db.lock().unwrap(), &m.source_id, &m.key) {
                    continue;
                }
                if self.link_auto(tracker, entry.media_id, m.source_id.clone(), m.key.clone()) {
                    return true;
                }
            }
        }
        if complete {
            set_state(&self.db.lock().unwrap(), tracker, entry.media_id, NO_MATCH);
        }
        false
    }

    fn link_auto(&self, tracker: Tracker, media_id: i64, source_id: String, key: String) -> bool {
        // The user may have linked it while the search ran.
        let still_free = self
            .db
            .lock()
            .unwrap()
            .conn
            .query_row(
                "SELECT 1 FROM tracker_entry WHERE tracker = ?1 AND media_id = ?2
                    AND title_id IS NULL AND match_state = ?3",
                params![tracker.key(), media_id, UNTRIED],
                |_| Ok(()),
            )
            .is_ok();
        still_free
            && self
                .link_entry(tracker, media_id, source_id, key, false)
                .is_ok()
    }

    /// A title was added to the library from a source: link it to an unlinked entry with a
    /// confidently matching name (no network).
    pub(crate) fn match_added_title(&self, title_id: i64) {
        if !self.link_added_title(title_id) {
            // Not on the list: put it there when the tracker has a confident match (M2).
            self.request_track(title_id);
        }
    }

    /// Whether an unlinked entry on the pulled list matches the title and got linked to it.
    pub(crate) fn link_added_title(&self, title_id: i64) -> bool {
        let found = (|| -> Result<Option<(Tracker, i64)>, CoreError> {
            let db = self.db.lock().unwrap();
            let name: String =
                db.conn
                    .query_row("SELECT name FROM title WHERE id = ?1", [title_id], |r| {
                        r.get(0)
                    })?;
            if name.is_empty()
                || db
                    .conn
                    .query_row(
                        "SELECT 1 FROM tracker_entry WHERE title_id = ?1",
                        [title_id],
                        |_| Ok(()),
                    )
                    .is_ok()
            {
                return Ok(None);
            }
            let mut st = db.conn.prepare(
                "SELECT tracker, media_id, title, alt_titles FROM tracker_entry
                 WHERE title_id IS NULL AND removed = 0 AND match_state <> ?1",
            )?;
            let rows: Vec<NamedEntry> = st
                .query_map([MANUAL], |r| {
                    let title: String = r.get(2)?;
                    let alt: String = r.get(3)?;
                    let names = std::iter::once(title.as_str())
                        .chain(alt.lines())
                        .filter(|n| !n.is_empty())
                        .map(normalize)
                        .collect();
                    Ok((r.get(0)?, r.get(1)?, names))
                })?
                .collect::<Result<_, _>>()?;
            // One name against every entry's names: the best entry must lead the next by 0.08.
            let target = normalize(&name);
            let mut scored: Vec<(f64, &NamedEntry)> = rows
                .iter()
                .map(|r| {
                    (
                        r.2.iter()
                            .map(|n| similarity(n, &target))
                            .fold(0.0, f64::max),
                        r,
                    )
                })
                .collect();
            scored.sort_by(|a, b| b.0.total_cmp(&a.0));
            let Some(&(best, top)) = scored.first() else {
                return Ok(None);
            };
            let runner_up = scored.get(1).map_or(0.0, |s| s.0);
            if best < CONFIDENT || best - runner_up < LEAD {
                return Ok(None);
            }
            Ok(Tracker::from_key(&top.0).map(|t| (t, top.1)))
        })()
        .ok()
        .flatten();
        let Some((tracker, media_id)) = found else {
            return false;
        };
        let ids = self
            .db
            .lock()
            .unwrap()
            .conn
            .query_row(
                "SELECT source_id, source_key FROM title WHERE id = ?1",
                [title_id],
                |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)),
            )
            .ok();
        ids.is_some_and(|(source_id, key)| {
            self.link_entry(tracker, media_id, source_id, key, false)
                .is_ok()
        })
    }

    /// A source was installed: entries it may have are worth another search.
    pub(crate) fn sync_sources_changed(&self) {
        let _ = self.db.lock().unwrap().conn.execute(
            "UPDATE tracker_entry SET match_state = ?1 WHERE match_state = ?2",
            params![UNTRIED, NO_MATCH],
        );
        self.sync_ctl.request_match();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_sequel_named_with_a_plus_is_another_title() {
        let found = ["Citrus+", "Citrus", "Citrus Days"];
        let best = |name: &str| pick(&[normalize(name)], &found, |c| c, |c| c).copied();
        assert_eq!(best("Citrus"), Some("Citrus"));
        assert_eq!(best("Citrus +"), Some("Citrus+"));
    }

    fn add_entry(core: &Core, media_id: i64, title: &str) {
        core.db.lock().unwrap().conn.execute(
            "INSERT INTO tracker_entry (tracker, media_id, entry_id, title, remote_status, progress)
             VALUES ('anilist', ?1, ?1, ?2, 'CURRENT', 2)",
            params![media_id, title],
        ).unwrap();
    }

    fn state(core: &Core, media_id: i64) -> (Option<i64>, i64) {
        core.db
            .lock()
            .unwrap()
            .conn
            .query_row(
                "SELECT title_id, match_state FROM tracker_entry WHERE media_id = ?1",
                [media_id],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .unwrap()
    }

    #[test]
    fn links_confident_matches_from_sources_and_the_library() {
        let core = Core::in_memory().unwrap();
        let demo = crate::source::demo::MAIN_ID.to_string();
        let page = core
            .browse(demo.clone(), None, Some("crimson".into()), Vec::new(), 1)
            .unwrap();
        let crimson = page.items[0].clone();
        // AniList calls it without "The"; another entry exists in no source.
        add_entry(&core, 1, crimson.title.trim_start_matches("The "));
        add_entry(&core, 2, "Zzyzx Unknown Saga");
        core.auto_link(Tracker::AniList, &|| false);
        let (title_id, _) = state(&core, 1);
        let id = title_id.expect("linked");
        assert_eq!(
            core.library(None)
                .unwrap()
                .iter()
                .filter(|t| t.title_id == id)
                .count(),
            1
        );
        // AniList's progress came with it.
        assert_eq!(core.tracker_title(id).unwrap().unwrap().progress, 2);
        assert_eq!(state(&core, 2), (None, NO_MATCH));

        // Unlinked by hand: never matched again, even after a source is installed.
        core.tracker_unlink(id).unwrap();
        core.sync_sources_changed();
        assert_eq!(state(&core, 1), (None, MANUAL));
        assert_eq!(state(&core, 2), (None, UNTRIED));
        core.auto_link(Tracker::AniList, &|| false);
        assert_eq!(state(&core, 1).0, None);

        // Two AniList entries with the same name: neither is linked automatically.
        let page = core
            .browse(
                crate::source::demo::MAIN_ID.into(),
                None,
                Some("lunar".into()),
                Vec::new(),
                1,
            )
            .unwrap();
        add_entry(&core, 4, &page.items[0].title);
        add_entry(&core, 5, &page.items[0].title);
        core.auto_link(Tracker::AniList, &|| false);
        assert_eq!(state(&core, 4), (None, NO_MATCH));
        assert_eq!(state(&core, 5), (None, NO_MATCH));

        // Adding a title from a source links it to the entry with its name.
        let page = core
            .browse(demo.clone(), None, Some("golden".into()), Vec::new(), 1)
            .unwrap();
        let golden = page.items[0].clone();
        add_entry(&core, 3, &golden.title);
        let added = core
            .add_to_library(demo, golden.key.clone(), vec![])
            .unwrap();
        assert_eq!(state(&core, 3).0, Some(added));
    }

    #[test]
    fn normalizes_names() {
        assert_eq!(normalize("The Ashen Crown"), normalize("ashen crown"));
        assert_eq!(normalize("Shōnen no Abyss"), normalize("Shounen no Abyss"));
        assert_eq!(
            normalize("Solo Leveling [Webtoon]"),
            normalize("Solo Leveling")
        );
        assert_eq!(
            normalize("Kaguya-sama: Love is War"),
            normalize("kaguya sama love is war")
        );
        assert_eq!(
            normalize("Tower of God (Official)"),
            normalize("Tower of God")
        );
        assert_eq!(normalize("Hunter x Hunter"), "hunter hunter x");
        assert!(similarity(&normalize("One Piece"), &normalize("One Punch-Man")) < 0.9);
    }

    #[test]
    fn picks_only_confident_clear_matches() {
        let names = vec![normalize("Ashen Crown"), normalize("Haiiro no Kanmuri")];
        let items = vec![("Ashen Crown", "1"), ("Ashen Crown: Side Stories", "2")];
        assert_eq!(pick(&names, &items, |t| t.0, |t| t.1).unwrap().1, "1");
        // An alternative name matches too.
        let items = vec![("Haiiro no Kanmuri", "9")];
        assert_eq!(pick(&names, &items, |t| t.0, |t| t.1).unwrap().1, "9");
        // Two equally good different titles: ambiguous, leave it to the user.
        let items = vec![("Ashen Crown", "1"), ("Ashen Crown", "2")];
        assert!(pick(&names, &items, |t| t.0, |t| t.1).is_none());
        // Only a loose match: no.
        let items = vec![("Ashen Crowns of the North", "3")];
        assert!(pick(&names, &items, |t| t.0, |t| t.1).is_none());
        assert!(pick::<(&str, &str)>(&names, &[], |t| t.0, |t| t.1).is_none());
    }
}
