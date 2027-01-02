//! Sync between a reader's own devices through a folder something else keeps in step (OneDrive,
//! Google Drive, Syncthing), or through Google Drive itself (`google_drive.rs`). No server of our own, no
//! account with Comicly.
//!
//! Everything shared is a list of items: a key, its value or "gone", when that was decided and by which
//! device. Each device writes one file of its own with all items it knows, and reads the others'; for
//! every item the newest decision wins. So two devices never write the same file, a device can be away
//! for months, and the file of a lost one loses nothing. What changed here is found by comparing the
//! library with what it was after the last round (`seen`), so no other code has to know about syncing.
//!
//! Shared: library titles, folders, reading, history, reading modes, source lists and sources, and their
//! removal. Not shared: sign-ins, settings, downloads, upscaling and the reader's own files.

use crate::backup;
use crate::db::Db;
use crate::db_m1::now;
use crate::source::{demo, files};
use crate::{sync, Core, CoreError, CoreEvent};
use rusqlite::{params, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

const VERSION: u32 = 1;
pub(crate) const DIR: &str = "Comicly Sync";
pub(crate) const EXTENSION: &str = "comiclysync";
/// Between the parts of a key.
const SEP: char = '\u{1f}';
/// A round that takes this many titles away writes a backup first.
const MANY: usize = 10;
const MAX_UNPACKED: u64 = 1 << 29;

/// Settings › Sync.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct DeviceSyncState {
    /// The folder the reader picked. Off when this and `google_account` are None.
    pub folder: Option<String>,
    /// Through Google Drive without a folder: the account that is signed in.
    #[uniffi(default = None)]
    pub google_account: Option<String>,
    /// Google doesn't take the sign-in any more: ask for it again (`google_drive_sign_in_url`).
    #[uniffi(default = false)]
    pub needs_sign_in: bool,
    /// What the others call this device.
    pub device_name: String,
    /// The last round that worked, seconds since 1970.
    pub last_at: Option<i64>,
    pub last_error: Option<String>,
    /// The other devices, the one heard from last first.
    pub others: Vec<SyncedDevice>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SyncedDevice {
    pub name: String,
    /// When it last wrote its file, seconds since 1970.
    pub at: i64,
}

/// What a round brought here.
#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct DeviceSyncResult {
    pub titles_added: u32,
    pub titles_removed: u32,
    /// Titles whose reading moved on, or back.
    pub titles_read: u32,
    pub sources_added: Vec<String>,
    /// Titles that now read from the source another device has them from, so they aren't there twice.
    #[uniffi(default = 0)]
    pub titles_moved: u32,
    /// What didn't work, in the reader's words; tried again next time.
    pub problems: Vec<String>,
}

#[derive(Serialize, Deserialize, Default)]
#[serde(default)]
struct File {
    version: u32,
    device: String,
    name: String,
    at: i64,
    /// (key, value or null when gone, decided at, by which device)
    items: Vec<(String, Option<Value>, i64, String)>,
}

#[derive(Debug, Clone, PartialEq)]
struct Item {
    value: Option<Value>,
    at: i64,
    by: String,
    /// What this library had for it after the last round.
    seen: Option<String>,
}

/// One item as this library has it now.
struct Here {
    value: Value,
    /// What a change is told by: not everything in a title's value is the reader's doing.
    mark: String,
    /// When it happened, where that is known.
    at: Option<i64>,
}

#[derive(Default)]
pub(crate) struct Busy(Mutex<()>);

fn problem(e: impl std::fmt::Display) -> CoreError {
    CoreError::Backup(e.to_string())
}

pub(crate) fn signed_out() -> CoreError {
    CoreError::TrackerSignedOut("Google Drive".into())
}

fn key(parts: &[&str]) -> String {
    parts.join(&SEP.to_string())
}

fn text(v: &Value, k: &str) -> Option<String> {
    v.get(k).and_then(|x| x.as_str()).map(String::from)
}

// ---- this library as items -------------------------------------------------------------------------

fn here(db: &Db) -> Result<BTreeMap<String, Here>, CoreError> {
    let c = &db.conn;
    let mut items = BTreeMap::new();
    let mut put = |k: String, value: Value, mark: Option<String>, at: Option<i64>| {
        let mark = mark.unwrap_or_else(|| value.to_string());
        items.insert(k, Here { value, mark, at });
    };
    for url in db.source_list_urls()? {
        if url != demo::LIST_URL {
            put(key(&["list", &url]), json!({}), None, None);
        }
    }
    let mut st = c.prepare(
        "SELECT id, name, list_url, package IS NOT NULL FROM installed_source ORDER BY id",
    )?;
    let mut rows = st.query([])?;
    while let Some(r) = rows.next()? {
        let (id, name, list): (String, String, Option<String>) = (r.get(0)?, r.get(1)?, r.get(2)?);
        if r.get::<_, bool>(3)? {
            // Updates change names and versions: only having it or not is shared.
            put(
                key(&["source", &id]),
                json!({"name": name, "list": list}),
                Some("1".into()),
                None,
            );
        }
    }
    let mut st = c.prepare("SELECT name, sort FROM folder WHERE kind = 'custom' ORDER BY id")?;
    let mut rows = st.query([])?;
    while let Some(r) = rows.next()? {
        let (name, sort): (String, i64) = (r.get(0)?, r.get(1)?);
        put(
            key(&["folder", &name.to_lowercase()]),
            json!({"name": name, "sort": sort}),
            None,
            None,
        );
    }
    let mut folders: HashMap<i64, Vec<String>> = HashMap::new();
    let mut st = c.prepare(
        "SELECT e.title_id, COALESCE('s:' || f.status_key, 'c:' || f.name) FROM folder_entry e
         JOIN folder f ON f.id = e.folder_id ORDER BY 1, 2",
    )?;
    let mut rows = st.query([])?;
    while let Some(r) = rows.next()? {
        folders.entry(r.get(0)?).or_default().push(r.get(1)?);
    }
    let mut st = c.prepare(
        "SELECT t.id, t.source_id, t.source_key, t.name, t.cover_url, t.url, l.added_at,
                t.reading_mode, h.chapter_key, h.chapter_label, h.read_at
         FROM title t LEFT JOIN library_entry l ON l.title_id = t.id
         LEFT JOIN history h ON h.title_id = t.id
         WHERE t.source_id NOT IN (?1, '') AND t.source_id NOT GLOB 'komga.*' ORDER BY t.id",
    )?;
    let mut rows = st.query([files::ID])?;
    while let Some(r) = rows.next()? {
        let id: i64 = r.get(0)?;
        let (source, k, name): (String, String, String) = (r.get(1)?, r.get(2)?, r.get(3)?);
        let about = json!({
            "name": name, "cover": r.get::<_, Option<String>>(4)?, "url": r.get::<_, Option<String>>(5)?,
        });
        if let Some(added) = r.get::<_, Option<i64>>(6)? {
            let mut value = about.clone();
            value["added"] = json!(added);
            put(
                key(&["title", &source, &k]),
                value,
                Some("1".into()),
                Some(added),
            );
            put(
                key(&["in", &source, &k]),
                json!(folders.remove(&id).unwrap_or_default()),
                None,
                None,
            );
        }
        if let Some(mode) = r.get::<_, Option<i64>>(7)? {
            put(key(&["mode", &source, &k]), json!(mode), None, None);
        }
        if let Some(at) = r.get::<_, Option<i64>>(10)? {
            let (chapter, label): (Option<String>, Option<String>) = (r.get(8)?, r.get(9)?);
            let mut value = about;
            value["chapter"] = json!(chapter);
            value["label"] = json!(label);
            value["at"] = json!(at);
            put(
                key(&["history", &source, &k]),
                value,
                Some(at.to_string()),
                Some(at),
            );
        }
    }
    let mut st = c.prepare(
        "SELECT t.source_id, t.source_key, p.chapter_key, p.read, p.page, p.page_count, p.updated_at
         FROM chapter_progress p JOIN title t ON t.id = p.title_id
         WHERE t.source_id NOT IN (?1, '') AND t.source_id NOT GLOB 'komga.*' AND (p.read <> 0 OR p.page > 0)",
    )?;
    let mut rows = st.query([files::ID])?;
    while let Some(r) = rows.next()? {
        let (source, k, chapter): (String, String, String) = (r.get(0)?, r.get(1)?, r.get(2)?);
        let read: bool = r.get(3)?;
        let (page, count): (u32, Option<u32>) = (r.get(4)?, r.get(5)?);
        put(
            key(&["read", &source, &k, &chapter]),
            json!([read as u8, page, count]),
            None,
            Some(r.get(6)?),
        );
    }
    Ok(items)
}

fn load(db: &Db) -> Result<BTreeMap<String, Item>, CoreError> {
    let mut st = db
        .conn
        .prepare("SELECT key, value, at, by_, seen FROM device_sync")?;
    let rows = st.query_map([], |r| {
        Ok((
            r.get::<_, String>(0)?,
            Item {
                value: r
                    .get::<_, Option<String>>(1)?
                    .and_then(|v| serde_json::from_str(&v).ok()),
                at: r.get(2)?,
                by: r.get(3)?,
                seen: r.get(4)?,
            },
        ))
    })?;
    Ok(rows.collect::<Result<_, _>>()?)
}

fn save(
    db: &Db,
    before: &BTreeMap<String, Item>,
    items: &BTreeMap<String, Item>,
) -> Result<(), CoreError> {
    let mut st = db.conn.prepare(
        "INSERT OR REPLACE INTO device_sync (key, value, at, by_, seen) VALUES (?1, ?2, ?3, ?4, ?5)",
    )?;
    for (k, i) in items.iter().filter(|(k, i)| before.get(*k) != Some(i)) {
        st.execute(params![
            k,
            i.value.as_ref().map(|v| v.to_string()),
            i.at,
            i.by,
            i.seen
        ])?;
    }
    Ok(())
}

/// Finds what the reader did here since the last round.
fn note_changes(
    items: &mut BTreeMap<String, Item>,
    here: &BTreeMap<String, Here>,
    me: &str,
    joining: bool,
    now: i64,
) {
    for (k, h) in here {
        match items.get_mut(k) {
            Some(i) if i.seen.as_deref() == Some(&h.mark) => {}
            Some(i) => {
                *i = Item {
                    value: Some(h.value.clone()),
                    at: h.at.unwrap_or(now).max(i.at + 1),
                    by: me.into(),
                    seen: Some(h.mark.clone()),
                };
            }
            None => {
                // A device that joins brings its library. In everything else the others know better.
                let at = match h.at {
                    _ if joining && k.starts_with("title") => now,
                    Some(at) => at,
                    None if joining => 1,
                    None => now,
                };
                items.insert(
                    k.clone(),
                    Item {
                        value: Some(h.value.clone()),
                        at,
                        by: me.into(),
                        seen: Some(h.mark.clone()),
                    },
                );
            }
        }
    }
    for (k, i) in items.iter_mut() {
        if i.seen.is_some() && !here.contains_key(k) {
            *i = Item {
                value: None,
                at: now.max(i.at + 1),
                by: me.into(),
                seen: None,
            };
        }
    }
}

// ---- files -------------------------------------------------------------------------------------------

fn read_file(path: &Path) -> Option<File> {
    let mut raw = Vec::new();
    flate2::read::GzDecoder::new(std::fs::File::open(path).ok()?)
        .take(MAX_UNPACKED)
        .read_to_end(&mut raw)
        .ok()?;
    serde_json::from_slice(&raw).ok()
}

fn write_file(path: &Path, file: &File) -> Result<(), CoreError> {
    use std::io::Write;
    let fail = |e: std::io::Error| problem(format!("The sync folder can't be written to: {e}"));
    let dir = path.parent().unwrap_or(Path::new("."));
    std::fs::create_dir_all(dir).map_err(fail)?;
    let mut gz = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::default());
    gz.write_all(&serde_json::to_vec(file).map_err(problem)?)
        .map_err(fail)?;
    let bytes = gz.finish().map_err(fail)?;
    // Whole or not at all: what keeps the folder in step may pick it up at any moment.
    let part = path.with_extension("part");
    std::fs::write(&part, bytes)
        .and_then(|_| std::fs::rename(&part, path))
        .map_err(fail)
}

/// Every device's file but our own; copies a cloud made of a conflict are read like any other.
fn other_files(dir: &Path, own: &Path) -> Vec<PathBuf> {
    let mut found: Vec<PathBuf> = std::fs::read_dir(dir)
        .into_iter()
        .flatten()
        .flatten()
        .map(|e| e.path())
        .filter(|p| p.extension().is_some_and(|e| e == EXTENSION) && p != own)
        .collect();
    found.sort();
    found
}

// ---- taking over what others decided ---------------------------------------------------------------

#[derive(Default)]
struct Applied {
    added: Vec<i64>,
    removed: u32,
    /// Titles whose reading changed, with the highest chapter read before.
    read: HashMap<i64, Option<u32>>,
}

/// Puts the changed items into the library: everything the database can do by itself.
fn apply(db: &mut Db, changed: &[(String, Option<Value>)]) -> Result<Applied, CoreError> {
    db.conn.execute_batch("BEGIN IMMEDIATE")?;
    let done = apply_now(db, changed);
    db.conn
        .execute_batch(if done.is_ok() { "COMMIT" } else { "ROLLBACK" })?;
    done
}

fn apply_now(db: &mut Db, changed: &[(String, Option<Value>)]) -> Result<Applied, CoreError> {
    let mut out = Applied::default();
    let of = |kind: &str| {
        changed
            .iter()
            .filter_map(|(k, v)| {
                let parts: Vec<&str> = k.split(SEP).collect();
                (parts[0] == kind).then_some((parts, v.as_ref()))
            })
            .collect::<Vec<_>>()
    };
    for (_, v) in of("folder") {
        let Some(v) = v else { continue };
        let name = text(v, "name").unwrap_or_default();
        let sort = v.get("sort").and_then(|s| s.as_i64());
        let known: Option<i64> = folder(db, &name)?;
        let id = match known {
            Some(id) => id,
            None => match db.create_folder(&name) {
                Ok(f) => f.id,
                Err(_) => continue, // Not a name a folder can have here.
            },
        };
        db.conn.execute(
            "UPDATE folder SET name = ?2, sort = COALESCE(?3, sort) WHERE id = ?1 AND kind = 'custom'",
            params![id, name, sort],
        )?;
    }
    for (p, v) in of("title") {
        let [_, source, k] = p[..] else { continue };
        match v {
            Some(v) => {
                let id = title(db, source, k, v)?;
                let added = v.get("added").and_then(|a| a.as_i64()).unwrap_or_else(now);
                if db.conn.execute(
                    "INSERT OR IGNORE INTO library_entry (title_id, added_at) VALUES (?1, ?2)",
                    params![id, added],
                )? > 0
                {
                    out.added.push(id);
                }
            }
            None => {
                if let Some(id) = db.title_id(source, k)? {
                    if db.in_library(source, k)?.is_some() {
                        db.conn
                            .execute("DELETE FROM library_entry WHERE title_id = ?1", [id])?;
                        for table in ["folder_entry", "import_hold", "import_link"] {
                            db.conn.execute(
                                &format!("DELETE FROM {table} WHERE title_id = ?1"),
                                [id],
                            )?;
                        }
                        // Whoever removed it told the tracker, if there was one: nothing is deleted there from here.
                        db.conn.execute(
                            "UPDATE tracker_entry SET title_id = NULL WHERE title_id = ?1",
                            [id],
                        )?;
                        out.removed += 1;
                    }
                }
            }
        }
    }
    for (p, v) in of("in") {
        let [_, source, k] = p[..] else { continue };
        let (Some(id), Some(names)) = (db.title_id(source, k)?, v.and_then(|v| v.as_array()))
        else {
            continue;
        };
        if db.in_library(source, k)?.is_none() {
            continue;
        }
        // The status of a title that is on this device's tracker is the tracker's to say.
        let linked = sync::row_by_title(db, id)?.is_some();
        db.conn.execute(
            "DELETE FROM folder_entry WHERE title_id = ?1 AND folder_id IN
                 (SELECT id FROM folder WHERE kind = 'custom' OR ?2 = 0)",
            params![id, linked as i64],
        )?;
        for name in names.iter().filter_map(|n| n.as_str()) {
            let to = match name.split_once(':') {
                Some(("s", _)) if linked => None,
                Some(("s", status)) => db
                    .conn
                    .query_row(
                        "SELECT id FROM folder WHERE status_key = ?1",
                        [status],
                        |r| r.get(0),
                    )
                    .optional()?,
                Some((_, name)) => folder(db, name)?,
                None => None,
            };
            if let Some(to) = to {
                db.conn.execute(
                    "INSERT OR IGNORE INTO folder_entry (folder_id, title_id) VALUES (?1, ?2)",
                    params![to, id],
                )?;
            }
        }
    }
    for (p, v) in of("folder") {
        if let (None, [_, name]) = (v, &p[..]) {
            db.conn.execute(
                "DELETE FROM folder WHERE kind = 'custom' AND name = ?1 COLLATE NOCASE",
                [name],
            )?;
        }
    }
    for (p, v) in of("mode") {
        let [_, source, k] = p[..] else { continue };
        if let Some(id) = db.title_id(source, k)? {
            db.conn.execute(
                "UPDATE title SET reading_mode = ?2 WHERE id = ?1",
                params![
                    id,
                    v.and_then(|v| v.as_i64()).filter(|m| (0..=5).contains(m))
                ],
            )?;
        }
    }
    for (p, v) in of("history") {
        let [_, source, k] = p[..] else { continue };
        match v {
            Some(v) => {
                let id = title(db, source, k, v)?;
                db.conn.execute(
                    "INSERT INTO history (title_id, chapter_key, chapter_label, read_at) VALUES (?1, ?2, ?3, ?4)
                     ON CONFLICT (title_id) DO UPDATE SET chapter_key = excluded.chapter_key,
                         chapter_label = excluded.chapter_label, read_at = excluded.read_at",
                    params![
                        id,
                        text(v, "chapter"),
                        text(v, "label"),
                        v.get("at").and_then(|a| a.as_i64()).unwrap_or_else(now)
                    ],
                )?;
            }
            None => {
                if let Some(id) = db.title_id(source, k)? {
                    db.conn
                        .execute("DELETE FROM history WHERE title_id = ?1", [id])?;
                }
            }
        }
    }
    Ok(out)
}

/// The folders of a title on both sides; of the status folders the other side's, a title has only one.
fn both_folders(theirs: &Value, ours: &Value) -> Value {
    let list = |v: &Value| -> Vec<String> {
        v.as_array()
            .into_iter()
            .flatten()
            .filter_map(|n| n.as_str().map(String::from))
            .collect()
    };
    let mut both = list(theirs);
    let has_status = both.iter().any(|n| n.starts_with("s:"));
    for n in list(ours) {
        if !both.contains(&n) && !(has_status && n.starts_with("s:")) {
            both.push(n);
        }
    }
    both.sort();
    json!(both)
}

fn folder(db: &Db, name: &str) -> Result<Option<i64>, CoreError> {
    Ok(db
        .conn
        .query_row(
            "SELECT id FROM folder WHERE kind = 'custom' AND name = ?1 COLLATE NOCASE",
            [name],
            |r| r.get(0),
        )
        .optional()?)
}

/// The title, made known here if it isn't.
fn title(db: &Db, source: &str, k: &str, v: &Value) -> Result<i64, CoreError> {
    match db.title_id(source, k)? {
        Some(id) => Ok(id),
        None => db.upsert_title(
            source,
            k,
            &text(v, "name").unwrap_or_default(),
            text(v, "cover").as_deref(),
            text(v, "url").as_deref(),
        ),
    }
}

/// Reading comes last and by itself: it belongs to titles the others steps have made known.
fn apply_reading(
    db: &mut Db,
    changed: &[(String, Option<Value>, i64)],
    out: &mut Applied,
) -> Result<HashSet<String>, CoreError> {
    let mut left = HashSet::new();
    let tx = db.conn.unchecked_transaction()?;
    for (k, v, at) in changed {
        let p: Vec<&str> = k.split(SEP).collect();
        let [_, source, title, chapter] = p[..] else {
            continue;
        };
        let Some(id) = db.title_id(source, title)? else {
            left.insert(k.clone()); // Its title isn't known here: neither in the library nor in History.
            continue;
        };
        if let std::collections::hash_map::Entry::Vacant(e) = out.read.entry(id) {
            e.insert(sync::local_progress(db, id)?);
        }
        match v {
            Some(v) => {
                let n = |i: usize| v.get(i).and_then(|x| x.as_i64());
                db.conn.execute(
                    "INSERT INTO chapter_progress (title_id, chapter_key, read, page, page_count, updated_at)
                     VALUES (?1, ?2, ?3, ?4, ?5, ?6)
                     ON CONFLICT (title_id, chapter_key) DO UPDATE SET read = excluded.read, page = excluded.page,
                         page_count = excluded.page_count, updated_at = excluded.updated_at",
                    params![id, chapter, n(0).unwrap_or(0), n(1).unwrap_or(0), n(2), at],
                )?;
            }
            None => {
                db.conn.execute(
                    "DELETE FROM chapter_progress WHERE title_id = ?1 AND chapter_key = ?2",
                    params![id, chapter],
                )?;
            }
        }
    }
    tx.commit()?;
    Ok(left)
}

// ---- the same series from two sources -------------------------------------------------------------

/// A name as it has to match exactly: letters and digits in any script. "+" stays ("Citrus+" is a sequel).
fn plain_name(name: &str) -> String {
    name.to_lowercase()
        .chars()
        .filter(|c| c.is_alphanumeric() || *c == '+')
        .collect()
}

/// (source, key, name) of a library title.
type Known = (String, String, String);

/// Own files and titles of a comic server aren't shared, so they don't make way for another source either.
fn stays_here(source: &str) -> bool {
    source == files::ID || source.starts_with(crate::source::komga::PREFIX)
}

/// Series both libraries have, each from another source: (ours, theirs). Only when the name is there once on
/// each side and neither has the other's: anything less clear stays as it is.
fn from_two_sources<'a>(ours: &'a [Known], theirs: &'a [Known]) -> Vec<(&'a Known, &'a Known)> {
    fn by_name(all: &[Known]) -> HashMap<String, Option<&Known>> {
        let mut m: HashMap<String, Option<&Known>> = HashMap::new();
        for t in all {
            m.entry(plain_name(&t.2))
                .and_modify(|e| *e = None)
                .or_insert(Some(t));
        }
        m
    }
    let there = by_name(theirs);
    let mut found: Vec<_> = by_name(ours)
        .into_iter()
        .filter(|(name, _)| !name.is_empty())
        .filter_map(|(name, o)| Some((o?, (*there.get(&name)?)?)))
        .filter(|(o, t)| o.0 != t.0 && !stays_here(&o.0) && !stays_here(&t.0))
        .collect();
    found.sort();
    found
}

impl Core {
    /// This library joins others: series they have from another source move there, as with "Change source".
    /// Best effort: what can't be moved without losing something stays, and is then there twice.
    fn meet_sources(&self, fresh: &[File], result: &mut DeviceSyncResult) -> Result<(), CoreError> {
        let mut newest: BTreeMap<&str, (&Option<Value>, i64, &str)> = BTreeMap::new();
        for (k, v, at, by) in fresh.iter().flat_map(|f| &f.items) {
            let e = newest.entry(k).or_insert((v, *at, by));
            if (*at, by.as_str()) > (e.1, e.2) {
                *e = (v, *at, by);
            }
        }
        let theirs: Vec<Known> = newest
            .iter()
            .filter_map(|(k, (v, ..))| {
                let p: Vec<&str> = k.split(SEP).collect();
                let ["title", source, key] = p[..] else {
                    return None;
                };
                Some((source.into(), key.into(), text(v.as_ref()?, "name")?))
            })
            .collect();
        let (ids, ours) = {
            let db = self.db.lock().unwrap();
            let mut st = db.conn.prepare(
                "SELECT t.id, t.source_id, t.source_key, t.name FROM library_entry l
                 JOIN title t ON t.id = l.title_id",
            )?;
            let rows: Vec<(i64, Known)> = st
                .query_map([], |r| Ok((r.get(0)?, (r.get(1)?, r.get(2)?, r.get(3)?))))?
                .collect::<Result<_, _>>()?;
            let ids: HashMap<Known, i64> = rows.iter().map(|(i, k)| (k.clone(), *i)).collect();
            (ids, rows.into_iter().map(|(_, k)| k).collect::<Vec<_>>())
        };
        let pairs = from_two_sources(&ours, &theirs);
        if pairs.is_empty() {
            return Ok(());
        }
        // The other device's sources first. What fails here is said by the round itself.
        let sources: BTreeMap<String, (Option<Value>, i64)> = newest
            .iter()
            .filter(|(k, (v, ..))| {
                v.is_some() && (k.starts_with("list") || k.starts_with("source"))
            })
            .map(|(k, (v, at, _))| (k.to_string(), ((*v).clone(), *at)))
            .collect();
        let mut got = DeviceSyncResult::default();
        let folder = match self.device_sync_state()?.folder {
            Some(f) => f,
            None => self.drive_folder().to_string_lossy().into_owned(),
        };
        self.take_sources(&sources, &folder, &mut got);
        result.sources_added.append(&mut got.sources_added);

        let next = std::sync::atomic::AtomicUsize::new(0);
        let moved = std::sync::atomic::AtomicU32::new(0);
        // A source that is down would hold up the start of syncing for every one of its titles.
        let failures: Mutex<HashMap<String, u32>> = Mutex::default();
        std::thread::scope(|s| {
            for _ in 0..3.min(pairs.len()) {
                s.spawn(|| loop {
                    let i = next.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                    let Some((from, to)) = pairs.get(i) else {
                        break;
                    };
                    if failures.lock().unwrap().get(&to.0).copied().unwrap_or(0) >= 3 {
                        continue;
                    }
                    match self.meet_source(ids[*from], from, to) {
                        Ok(true) => {
                            moved.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                        }
                        Ok(false) => {}
                        Err(_) => *failures.lock().unwrap().entry(to.0.clone()).or_default() += 1,
                    }
                });
            }
        });
        result.titles_moved = moved.into_inner();
        Ok(())
    }

    /// Moves one title, unless its downloads or its place would be lost.
    fn meet_source(&self, id: i64, from: &Known, to: &Known) -> Result<bool, CoreError> {
        let count = |sql: &str| -> Result<bool, CoreError> {
            let db = self.db.lock().unwrap();
            Ok(db.conn.query_row(sql, [id], |r| r.get(0))?)
        };
        if count(
            "SELECT EXISTS (SELECT 1 FROM downloaded WHERE title_id = ?1)
                 OR EXISTS (SELECT 1 FROM download WHERE title_id = ?1)",
        )? {
            return Ok(false);
        }
        self.manga_with_chapters(to.0.clone(), to.1.clone())?;
        // Someone can have it in two languages on purpose. Known only now for a source with several.
        let languages = self.title_languages()?;
        let language = |t: &Known| {
            languages
                .titles
                .iter()
                .find(|l| l.source_id == t.0 && l.key == t.1)
                .map(|l| &l.lang)
                .or_else(|| languages.sources.get(&t.0))
                .filter(|l| *l != "multi")
                .cloned()
        };
        if matches!((language(from), language(to)), (Some(a), Some(b)) if a != b) {
            return Ok(false);
        }
        // The other source has to go at least as far as was read here.
        let keeps_place: bool = {
            let db = self.db.lock().unwrap();
            db.conn.query_row(
                "SELECT NOT EXISTS (SELECT 1 FROM chapter_progress WHERE title_id = ?1)
                     OR (SELECT MAX(n.number) FROM chapter n JOIN title t ON t.id = n.title_id
                         WHERE t.source_id = ?2 AND t.source_key = ?3) >= (
                             SELECT CAST(MAX(c.number) AS INTEGER) FROM chapter c JOIN chapter_progress p
                             ON p.title_id = c.title_id AND p.chapter_key = c.key
                             WHERE c.title_id = ?1)",
                params![id, to.0, to.1],
                |r| Ok(r.get::<_, Option<bool>>(0)?.unwrap_or(false)),
            )?
        };
        if !keeps_place {
            return Ok(false);
        }
        let all = crate::migration::MigrateOptions {
            keep_read: true,
            keep_folders: true,
            delete_old_downloads: false,
        };
        self.migrate_fetched(id, &to.0, &to.1, all)?;
        Ok(true)
    }
}

// ---- rounds ----------------------------------------------------------------------------------------

#[uniffi::export]
impl Core {
    pub fn device_sync_state(&self) -> Result<DeviceSyncState, CoreError> {
        let db = self.db.lock().unwrap();
        let mut others: Vec<SyncedDevice> = db
            .get("device_sync_others")?
            .and_then(|v| serde_json::from_str::<Vec<(String, i64)>>(&v).ok())
            .unwrap_or_default()
            .into_iter()
            .map(|(name, at)| SyncedDevice { name, at })
            .collect();
        others.sort_by_key(|d| std::cmp::Reverse(d.at));
        let google_account = db.get("device_sync_google")?.filter(|f| !f.is_empty());
        let last_error = db.get("device_sync_error")?;
        Ok(DeviceSyncState {
            needs_sign_in: google_account.is_some()
                && last_error.as_deref() == Some(&signed_out().to_string()),
            google_account,
            folder: db.get("device_sync_folder")?.filter(|f| !f.is_empty()),
            device_name: db.get("device_sync_name")?.unwrap_or_default(),
            last_at: db.get("device_sync_at")?.and_then(|v| v.parse().ok()),
            last_error,
            others,
        })
    }

    /// Turns syncing on with a folder (and a name the other devices show for this one), or off with
    /// None. Turning it on writes a backup into the app's data first. Call `sync_devices` next.
    /// Turning it off takes this device's file away; the library stays as it is.
    ///
    /// Through Google Drive, `google_drive_finish_sign_in` turns it on; `folder` None turns it off too, and the
    /// platform forgets the stored sign-in.
    pub fn set_device_sync(
        &self,
        folder: Option<String>,
        device_name: String,
    ) -> Result<(), CoreError> {
        self.sync_through(folder, None, &device_name)
    }

    /// Changes what the other devices call this one.
    pub fn rename_sync_device(&self, device_name: String) -> Result<(), CoreError> {
        let db = self.db.lock().unwrap();
        backup::set(&db, "device_sync_name", Some(device_name.trim()))
    }

    /// One round: reads the other devices' files, takes over what's newer, writes our own. Call it after
    /// the app starts, some seconds after something changed, and when the folder changes. Does nothing
    /// when syncing is off. Blocks, on the network too when sources come in. 🌐
    pub fn sync_devices(&self) -> Result<DeviceSyncResult, CoreError> {
        let _one = self.device_sync.0.lock().unwrap();
        let state = self.device_sync_state()?;
        let done = match (state.folder, state.google_account) {
            (Some(folder), _) => self.sync_round(&folder),
            (None, Some(_)) => self.drive_round(),
            (None, None) => return Ok(DeviceSyncResult::default()),
        };
        let db = self.db.lock().unwrap();
        match &done {
            Ok(_) => {
                backup::set(&db, "device_sync_at", Some(&now().to_string()))?;
                backup::set(&db, "device_sync_error", None)?;
            }
            Err(e) => backup::set(&db, "device_sync_error", Some(&e.to_string()))?,
        }
        done
    }
}

fn own_file(folder: &str, id: &str) -> PathBuf {
    Path::new(folder)
        .join(DIR)
        .join(format!("{id}.{EXTENSION}"))
}

impl Core {
    /// Through a folder, through a Google account, or (both None) not at all.
    pub(crate) fn sync_through(
        &self,
        folder: Option<String>,
        google: Option<String>,
        device_name: &str,
    ) -> Result<(), CoreError> {
        let _one = self.device_sync.0.lock().unwrap();
        let folder = folder.filter(|f| !f.trim().is_empty());
        let old = self.device_sync_state()?;
        if (folder.is_some() || google.is_some())
            && folder == old.folder
            && google == old.google_account
        {
            let db = self.db.lock().unwrap();
            backup::set(&db, "device_sync_error", None)?;
            return backup::set(&db, "device_sync_name", Some(device_name.trim()));
        }
        if let Some(to) = &folder {
            if !Path::new(to).is_dir() {
                return Err(problem("This folder isn't there any more. Pick another"));
            }
            // Can it be written to? Better to know now.
            let test = Path::new(to).join(".comicly-test");
            std::fs::write(&test, b"x")
                .and_then(|_| std::fs::remove_file(&test))
                .map_err(|e| problem(format!("Comicly can't write to this folder: {e}")))?;
            self.backup_before("Before sync ")?;
        }
        if google.is_some() {
            self.backup_before("Before sync ")?;
        }
        let id = self.db.lock().unwrap().get("device_sync_id")?;
        if let (Some(from), Some(id)) = (&old.folder, &id) {
            let _ = std::fs::remove_file(own_file(from, id));
        }
        if let (Some(_), Some(id)) = (&old.google_account, &id) {
            self.drive_leave(&format!("{id}.{EXTENSION}"));
        }
        let db = self.db.lock().unwrap();
        // A new start: the folder and this library meet as if for the first time.
        db.conn.execute("DELETE FROM device_sync", [])?;
        for k in ["at", "error", "others", "devices", "read", "wrote", "drive"] {
            backup::set(&db, &format!("device_sync_{k}"), None)?;
        }
        if db.get("device_sync_id")?.is_none() {
            let mut id = [0u8; 8];
            getrandom::getrandom(&mut id).map_err(problem)?;
            let id: String = id.iter().map(|b| format!("{b:02x}")).collect();
            backup::set(&db, "device_sync_id", Some(&id))?;
        }
        backup::set(&db, "device_sync_name", Some(device_name.trim()))?;
        backup::set(&db, "device_sync_google", google.as_deref())?;
        backup::set(&db, "device_sync_folder", folder.as_deref())
    }

    fn drive_round(&self) -> Result<DeviceSyncResult, CoreError> {
        let id = self.db.lock().unwrap().get("device_sync_id")?;
        let own = format!("{}.{EXTENSION}", id.unwrap_or_default());
        self.drive_fetch(&own)?;
        let result = self.sync_round(&self.drive_folder().to_string_lossy())?;
        self.drive_send(&own)?;
        Ok(result)
    }

    fn sync_round(&self, folder: &str) -> Result<DeviceSyncResult, CoreError> {
        let mut result = DeviceSyncResult::default();
        if !Path::new(folder).is_dir() {
            return Err(problem(
                "The sync folder isn't there. Check that its drive is connected or the cloud app is running",
            ));
        }
        let (me, name, joining, read_before, wrote) = {
            let db = self.db.lock().unwrap();
            (
                db.get("device_sync_id")?.unwrap_or_default(),
                db.get("device_sync_name")?.unwrap_or_default(),
                db.get("device_sync_at")?.is_none(),
                db.get("device_sync_read")?.unwrap_or_default(),
                db.get("device_sync_wrote")?,
            )
        };
        let own = own_file(folder, &me);
        // Files that haven't changed since they were read hold nothing new.
        let mut stamps: BTreeMap<String, String> =
            serde_json::from_str(&read_before).unwrap_or_default();
        let mut fresh = Vec::new();
        let paths = other_files(own.parent().unwrap_or(Path::new(folder)), &own);
        for path in &paths {
            let file = path
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_default();
            let stamp = std::fs::metadata(path)
                .map(|m| {
                    let at = m.modified().ok().and_then(|t| {
                        t.duration_since(std::time::UNIX_EPOCH)
                            .ok()
                            .map(|d| d.as_millis())
                    });
                    format!("{at:?} {}", m.len())
                })
                .unwrap_or_default();
            if stamps.get(&file) == Some(&stamp) {
                continue;
            }
            match read_file(path) {
                Some(f) if f.version > VERSION => result.problems.push(format!(
                    "{} uses a newer Comicly. Update Comicly here to sync with it",
                    if f.name.is_empty() {
                        "A device"
                    } else {
                        &f.name
                    }
                )),
                Some(f) => {
                    stamps.insert(file, stamp);
                    fresh.push(f);
                }
                // Not all of it has arrived yet, most likely: the next round looks again.
                None => {
                    stamps.remove(&file);
                }
            }
        }
        stamps.retain(|f, _| paths.iter().any(|p| p.ends_with(f)));

        if joining {
            self.meet_sources(&fresh, &mut result)?;
        }

        // What changed here, then what the others know better.
        let (before, mut items, coming) = {
            let db = self.db.lock().unwrap();
            let before = load(&db)?;
            let mut items = before.clone();
            note_changes(&mut items, &here(&db)?, &me, joining, now());
            let mut coming: BTreeMap<String, (Option<Value>, i64)> = BTreeMap::new();
            for f in &fresh {
                for (k, value, at, by) in &f.items {
                    // Joining takes nothing away: a title removed elsewhere before comes back with this library.
                    if joining && value.is_none() && (k.starts_with("title") || k.starts_with("in"))
                    {
                        if let Some(ours) = items.get_mut(k).filter(|i| i.value.is_some()) {
                            ours.at = ours.at.max(at + 1);
                            continue;
                        }
                    }
                    let newer = items
                        .get(k)
                        .is_none_or(|i| (*at, by.as_str()) > (i.at, i.by.as_str()));
                    if !newer {
                        continue;
                    }
                    let seen = items.get(k).and_then(|i| i.seen.clone());
                    // Joining only adds: a title both have is in the folders of both.
                    if let (true, Some(ours), Some(theirs)) = (
                        joining && k.starts_with("in"),
                        items.get(k).and_then(|i| i.value.clone()),
                        value,
                    ) {
                        let both = both_folders(theirs, &ours);
                        if both != *theirs {
                            coming.insert(k.clone(), (Some(both.clone()), at + 1));
                            items.insert(
                                k.clone(),
                                Item {
                                    value: Some(both),
                                    at: at + 1,
                                    by: me.clone(),
                                    seen,
                                },
                            );
                            continue;
                        }
                    }
                    if items.get(k).is_none_or(|i| i.value != *value) {
                        coming.insert(k.clone(), (value.clone(), *at));
                    }
                    items.insert(
                        k.clone(),
                        Item {
                            value: value.clone(),
                            at: *at,
                            by: by.clone(),
                            seen,
                        },
                    );
                }
            }
            // Sources that couldn't be installed last time.
            for (k, i) in &items {
                if i.value.is_some()
                    && i.seen.is_none()
                    && (k.starts_with("list") || k.starts_with("source"))
                {
                    coming.insert(k.clone(), (i.value.clone(), i.at));
                }
            }
            (before, items, coming)
        };
        let leaving = coming
            .iter()
            .filter(|(k, v)| k.starts_with("title") && v.0.is_none())
            .count();
        if leaving >= MANY {
            self.backup_before("Before sync ")?;
        }
        self.take_sources(&coming, folder, &mut result);
        let mut applied;
        {
            let mut db = self.db.lock().unwrap();
            let plain: Vec<(String, Option<Value>)> = coming
                .iter()
                .filter(|(k, _)| !k.starts_with("read"))
                .map(|(k, v)| (k.clone(), v.0.clone()))
                .collect();
            applied = apply(&mut db, &plain)?;
            let reading: Vec<(String, Option<Value>, i64)> = coming
                .iter()
                .filter(|(k, _)| k.starts_with("read"))
                .map(|(k, v)| (k.clone(), v.0.clone(), v.1))
                .collect();
            let left = apply_reading(&mut db, &reading, &mut applied)?;
            // What came in isn't a change made here.
            let after = here(&db)?;
            for k in coming.keys() {
                if let Some(i) = items.get_mut(k) {
                    i.seen = after
                        .get(k)
                        .filter(|_| !left.contains(k))
                        .map(|h| h.mark.clone());
                }
            }
            save(&db, &before, &items)?;
            if joining {
                self.hold(&db, &applied)?;
            }
        }
        result.titles_added = applied.added.len() as u32;
        result.titles_removed = applied.removed;
        result.titles_read = applied.read.len() as u32;

        // Our own file: everything we know now.
        let list: Vec<(String, Option<Value>, i64, String)> = items
            .iter()
            .map(|(k, i)| (k.clone(), i.value.clone(), i.at, i.by.clone()))
            .collect();
        let state = {
            use sha2::{Digest, Sha256};
            let mut h = Sha256::new();
            h.update(name.as_bytes());
            h.update(serde_json::to_vec(&list).map_err(problem)?);
            h.finalize()
                .iter()
                .map(|b| format!("{b:02x}"))
                .collect::<String>()
        };
        if wrote.as_deref() != Some(&state) || !own.exists() {
            self.write_packages(own.parent().unwrap_or(Path::new(folder)))?;
            write_file(
                &own,
                &File {
                    version: VERSION,
                    device: me.clone(),
                    name,
                    at: now(),
                    items: list,
                },
            )?;
        }
        {
            let db = self.db.lock().unwrap();
            let mut known: BTreeMap<String, (String, i64)> = db
                .get("device_sync_devices")?
                .and_then(|v| serde_json::from_str(&v).ok())
                .unwrap_or_default();
            for f in fresh.iter().filter(|f| f.device != me) {
                let e = known
                    .entry(f.device.clone())
                    .or_insert((f.name.clone(), f.at));
                if f.at >= e.1 {
                    *e = (f.name.clone(), f.at);
                }
            }
            // A device that turned syncing off took its file along.
            known.retain(|id, _| {
                paths.iter().any(|p| {
                    p.file_name()
                        .is_some_and(|n| n.to_string_lossy().starts_with(id))
                })
            });
            let list: Vec<&(String, i64)> = known.values().collect();
            backup::set(&db, "device_sync_devices", Some(&json!(known).to_string()))?;
            backup::set(&db, "device_sync_others", Some(&json!(list).to_string()))?;
            backup::set(&db, "device_sync_read", Some(&json!(stamps).to_string()))?;
            backup::set(&db, "device_sync_wrote", Some(&state))?;
        }
        self.after_round(&applied, joining, !coming.is_empty());
        Ok(result)
    }

    /// Lists and sources the others added or removed. What fails is tried again next time.
    fn take_sources(
        &self,
        coming: &BTreeMap<String, (Option<Value>, i64)>,
        folder: &str,
        result: &mut DeviceSyncResult,
    ) {
        for (k, (v, _)) in coming.iter().filter(|(k, _)| k.starts_with("list")) {
            let url = k.split(SEP).nth(1).unwrap_or_default().to_string();
            match v {
                Some(_) => match self.add_source_list(url.clone()) {
                    Ok(_) | Err(CoreError::DuplicateSourceList) => {}
                    Err(e) => result
                        .problems
                        .push(format!("A source list couldn't be added ({url}): {e}")),
                },
                None => {
                    let _ = self.remove_source_list(url);
                }
            }
        }
        for (k, (v, _)) in coming.iter().filter(|(k, _)| k.starts_with("source")) {
            let id = k.split(SEP).nth(1).unwrap_or_default().to_string();
            let have = self
                .db
                .lock()
                .unwrap()
                .installed_row(&id)
                .is_ok_and(|r| r.is_some());
            match v {
                Some(v) if !have => {
                    let name = text(v, "name").unwrap_or_else(|| id.clone());
                    let done = self.install_source(id.clone()).or_else(|e| {
                        // Installed from a file over there: that comes along in the folder.
                        let path = Path::new(folder)
                            .join(DIR)
                            .join("sources")
                            .join(package_name(&id));
                        match std::fs::read(path) {
                            Ok(bytes) => self.install_source_package(bytes),
                            Err(_) => Err(e),
                        }
                    });
                    match done {
                        Ok(s) => result.sources_added.push(s.name),
                        Err(e) => result
                            .problems
                            .push(format!("{name} couldn't be installed: {e}")),
                    }
                }
                None if have => {
                    let _ = self.uninstall_source(id);
                }
                _ => {}
            }
        }
    }

    /// Sources that are in no list (installed from a file) go into the folder themselves.
    fn write_packages(&self, dir: &Path) -> Result<(), CoreError> {
        let db = self.db.lock().unwrap();
        let mut st = db.conn.prepare(
            "SELECT id, package FROM installed_source WHERE package IS NOT NULL AND list_url IS NULL",
        )?;
        let found: Vec<(String, Vec<u8>)> = st
            .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
            .collect::<Result<_, _>>()?;
        for (id, bytes) in found {
            let path = dir.join("sources").join(package_name(&id));
            if std::fs::metadata(&path).is_ok_and(|m| m.len() == bytes.len() as u64) {
                continue;
            }
            let _ = std::fs::create_dir_all(dir.join("sources"));
            std::fs::write(&path, bytes)
                .map_err(|e| problem(format!("The sync folder can't be written to: {e}")))?;
        }
        Ok(())
    }

    /// Joining is like an import: the tracker hears nothing of what came in until the reader sends it or
    /// reads on.
    fn hold(&self, db: &Db, applied: &Applied) -> Result<(), CoreError> {
        let mut ids: Vec<i64> = applied.added.clone();
        for (id, before) in &applied.read {
            if sync::local_progress(db, *id)? > *before && !ids.contains(id) {
                ids.push(*id);
            }
        }
        for id in ids {
            db.conn.execute(
                "INSERT INTO import_hold (title_id, progress) SELECT ?1, ?2
                     WHERE EXISTS (SELECT 1 FROM library_entry WHERE title_id = ?1)
                 ON CONFLICT (title_id) DO UPDATE SET progress = MAX(progress, excluded.progress)",
                params![id, sync::local_progress(db, id)?.unwrap_or(0)],
            )?;
        }
        Ok(())
    }

    fn after_round(&self, applied: &Applied, joining: bool, changed: bool) {
        for id in &applied.added {
            self.link_added_title(*id);
        }
        // Chapters of titles that are new here: for the count of unread ones and to read offline.
        let missing: Vec<(String, String)> = {
            let db = self.db.lock().unwrap();
            applied
                .added
                .iter()
                .filter(|id| db.stored_chapters(**id).is_ok_and(|c| c.is_empty()))
                .filter_map(|id| db.title_keys(*id).ok().map(|t| (t.0, t.1)))
                .collect()
        };
        let next = std::sync::atomic::AtomicUsize::new(0);
        std::thread::scope(|s| {
            for _ in 0..3.min(missing.len()) {
                s.spawn(|| loop {
                    let i = next.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                    let Some((source, k)) = missing.get(i) else {
                        break;
                    };
                    let _ = self.manga_with_chapters(source.clone(), k.clone());
                });
            }
        });
        if !joining {
            // Read further on a device without a tracker: this one can tell it.
            for (id, before) in &applied.read {
                let now = sync::local_progress(&self.db.lock().unwrap(), *id).unwrap_or(None);
                if now > *before {
                    self.sync_after_read(*id);
                }
            }
        }
        if changed {
            self.emit(CoreEvent::LibraryChanged);
            self.emit(CoreEvent::FoldersChanged);
            self.emit(CoreEvent::HistoryChanged);
        }
    }
}

fn package_name(id: &str) -> String {
    let safe: String = id
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_') {
                c
            } else {
                '_'
            }
        })
        .collect();
    format!("{safe}.aix")
}

#[cfg(all(test, feature = "sources"))]
mod tests {
    use super::*;
    use crate::source::demo::MAIN_ID;
    use crate::CoreConfig;
    use std::sync::Arc;

    struct Devices {
        dir: tempfile::TempDir,
    }

    impl Devices {
        fn new() -> Self {
            let dir = tempfile::tempdir().unwrap();
            std::fs::create_dir(dir.path().join("cloud")).unwrap();
            Self { dir }
        }

        /// A device that hasn't joined yet.
        fn alone(&self, name: &str) -> Arc<Core> {
            let data = self.dir.path().join(name);
            std::fs::create_dir_all(&data).unwrap();
            Core::new(CoreConfig {
                data_dir: data.to_string_lossy().into(),
                demo_sources: true,
            })
            .unwrap()
        }

        fn join(&self, core: &Core, name: &str) -> DeviceSyncResult {
            let cloud = self.dir.path().join("cloud");
            core.set_device_sync(Some(cloud.to_string_lossy().into()), name.into())
                .unwrap();
            core.sync_devices().unwrap()
        }

        fn files(&self) -> Vec<PathBuf> {
            other_files(&self.dir.path().join("cloud").join(DIR), Path::new(""))
        }
    }

    fn add(core: &Core, n: usize) -> i64 {
        let k = format!("demo-{n}");
        core.manga_with_chapters(MAIN_ID.into(), k.clone()).unwrap();
        core.add_to_library(MAIN_ID.into(), k, vec![]).unwrap()
    }

    fn keys(core: &Core) -> Vec<String> {
        let mut k: Vec<String> = core
            .library(None)
            .unwrap()
            .into_iter()
            .map(|t| t.key)
            .collect();
        k.sort();
        k
    }

    fn read(core: &Core, n: usize, chapter: usize, page: u32, of: u32) {
        let k = format!("demo-{n}");
        let c = core.stored_chapters(MAIN_ID.into(), k.clone()).unwrap();
        let c = c
            .iter()
            .find(|c| c.number == Some(chapter as f32))
            .unwrap()
            .clone();
        core.record_progress(MAIN_ID.into(), k, c, page, of)
            .unwrap();
    }

    fn progress(core: &Core, n: usize) -> Vec<(String, bool, u32)> {
        let mut p: Vec<_> = core
            .chapter_progress(MAIN_ID.into(), format!("demo-{n}"))
            .unwrap()
            .into_iter()
            .map(|p| (p.chapter_key, p.read, p.page))
            .collect();
        p.sort();
        p
    }

    /// Changes made in the same second count by the order of the rounds, not by the clock.
    fn both(a: &Core, b: &Core) {
        for c in [a, b, a, b] {
            let r = c.sync_devices().unwrap();
            assert!(r.problems.is_empty(), "{:?}", r.problems);
        }
    }

    #[test]
    fn two_libraries_become_one_and_stay_in_step() {
        let d = Devices::new();
        let (a, b) = (d.alone("a"), d.alone("b"));
        add(&a, 1);
        add(&a, 2);
        add(&b, 2);
        let three = add(&b, 3);
        read(&a, 1, 1, 7, 8);
        read(&a, 1, 2, 3, 8);
        let night = b.create_folder("Night".into()).unwrap();
        b.set_title_folders(three, vec![night.id]).unwrap();

        d.join(&a, "Desk");
        let r = d.join(&b, "Phone");
        assert_eq!((r.titles_added, r.titles_removed), (1, 0));
        both(&a, &b);
        let all = ["demo-1", "demo-2", "demo-3"];
        assert_eq!(
            (keys(&a), keys(&b)),
            (
                all.map(String::from).to_vec(),
                all.map(String::from).to_vec()
            )
        );
        assert_eq!(progress(&b, 1).len(), 2);
        assert_eq!(progress(&a, 1), progress(&b, 1));
        // The place in the chapter and what was read last come along, and chapters are there to read.
        let resume = b
            .resume_point(MAIN_ID.into(), "demo-1".into())
            .unwrap()
            .unwrap();
        assert_eq!((resume.chapter.number, resume.page), (Some(2.0), 3));
        assert_eq!(b.history(5, 0).unwrap()[0].key, "demo-1");
        let folder = |c: &Core| {
            let f = c
                .folders()
                .unwrap()
                .into_iter()
                .find(|f| f.name == "Night")?;
            Some(
                c.library(Some(f.id))
                    .unwrap()
                    .iter()
                    .map(|t| t.key.clone())
                    .collect::<Vec<_>>(),
            )
        };
        assert_eq!(folder(&a), Some(vec!["demo-3".to_string()]));
        assert_eq!(a.device_sync_state().unwrap().others[0].name, "Phone");

        // Nothing changed: nothing is written, nothing comes in.
        let before: Vec<_> = d
            .files()
            .iter()
            .map(|f| std::fs::metadata(f).unwrap().modified().unwrap())
            .collect();
        both(&a, &b);
        let after: Vec<_> = d
            .files()
            .iter()
            .map(|f| std::fs::metadata(f).unwrap().modified().unwrap())
            .collect();
        assert_eq!((before.len(), &before), (2, &after));

        // Removals travel too, and a folder's new name.
        let gone = a
            .library(None)
            .unwrap()
            .into_iter()
            .find(|t| t.key == "demo-2")
            .unwrap();
        a.remove_from_library(gone.title_id).unwrap();
        let f = a
            .folders()
            .unwrap()
            .into_iter()
            .find(|f| f.name == "Night")
            .unwrap();
        a.rename_folder(f.id, "Late".into()).unwrap();
        b.mark_read(
            MAIN_ID.into(),
            "demo-1".into(),
            vec!["demo-1-1".into()],
            false,
        )
        .unwrap();
        both(&a, &b);
        assert_eq!(
            (keys(&a), keys(&b)),
            (
                vec!["demo-1".into(), "demo-3".into()],
                vec!["demo-1".into(), "demo-3".into()]
            )
        );
        let names = |c: &Core| {
            c.folders()
                .unwrap()
                .into_iter()
                .map(|f| f.name)
                .filter(|n| n == "Night" || n == "Late")
                .collect::<Vec<_>>()
        };
        assert_eq!(
            (names(&a), names(&b)),
            (vec!["Late".to_string()], vec!["Late".to_string()])
        );
        let late = b
            .folders()
            .unwrap()
            .into_iter()
            .find(|f| f.name == "Late")
            .unwrap();
        assert_eq!(b.library(Some(late.id)).unwrap().len(), 1);
        assert_eq!(progress(&a, 1), progress(&b, 1));
        assert_eq!(progress(&a, 1).len(), 1);
    }

    #[test]
    fn joining_takes_nothing_away() {
        let d = Devices::new();
        let (a, b) = (d.alone("a"), d.alone("b"));
        for n in [1, 2, 3] {
            add(&a, n);
        }
        d.join(&a, "Desk");
        let gone = a.library(None).unwrap()[0].clone();
        a.remove_from_library(gone.title_id).unwrap();
        a.sync_devices().unwrap();
        // B still has the title A removed before B joined.
        let n = gone.key.trim_start_matches("demo-").parse().unwrap();
        let id = add(&b, n);
        let mine = b.create_folder("Mine".into()).unwrap();
        b.set_title_folders(id, vec![mine.id]).unwrap();
        d.join(&b, "Phone");
        assert_eq!(keys(&b).len(), 3);
        both(&a, &b);
        assert_eq!(keys(&a), keys(&b));
        assert_eq!(keys(&a).len(), 3);
        // A backup from before is there.
        let backups = std::fs::read_dir(d.dir.path().join("b/backups"))
            .unwrap()
            .count();
        assert_eq!(backups, 1);

        // Folders of both sides for a title both had.
        let c = d.alone("c");
        let id = add(&c, n);
        let other = c.create_folder("Other".into()).unwrap();
        c.set_title_folders(id, vec![other.id]).unwrap();
        d.join(&c, "Tablet");
        both(&a, &c);
        let id = a
            .library(None)
            .unwrap()
            .into_iter()
            .find(|t| t.key == gone.key)
            .unwrap()
            .title_id;
        assert_eq!(a.title_folders(id).unwrap().len(), 2);
    }

    #[test]
    fn a_series_from_two_sources_is_told_by_its_exact_name() {
        let k = |s: &str, k: &str, n: &str| (s.to_string(), k.to_string(), n.to_string());
        let ours = [
            k("en.a", "1", "Hello, Melancholic!"),
            k("en.a", "2", "Citrus+"),
            k("en.a", "3", "Twice"),
            k("en.b", "4", "Twice"),
            k("en.a", "5", "Same"),
            k("en.a", "6", "!?"),
            k("en.a", "7", "ゆるゆり"),
            k("komga.L1", "8", "On a server"),
        ];
        let theirs = [
            k("en.b", "h", "Hello Melancholic"),
            k("en.b", "c", "Citrus"),
            k("en.c", "t", "Twice"),
            k("en.a", "5", "Same"),
            k("en.b", "x", "..."),
            k("ja.b", "y", "ゆるゆり"),
            k("en.b", "s", "On a server"),
        ];
        let found: Vec<(&str, &str)> = from_two_sources(&ours, &theirs)
            .iter()
            .map(|(o, t)| (o.1.as_str(), t.1.as_str()))
            .collect();
        assert_eq!(found, [("1", "h"), ("7", "y")]);
    }

    /// Both have it, B from another source: B takes A's, with what was read.
    #[test]
    fn joining_moves_a_series_to_the_others_source() {
        let second = crate::source::demo::SECOND_ID.to_string();
        let set = |c: &Core, sql: &str| {
            c.db.lock().unwrap().conn.execute_batch(sql).unwrap();
        };
        // The demo's second source is Japanese and names its titles so; here it is one more English one.
        let same = "UPDATE installed_source SET languages = (SELECT languages FROM installed_source WHERE id = 'comicly.demo')
                        WHERE id = 'comicly.demo-ja';
                    UPDATE title SET name = (SELECT name FROM title WHERE source_id = 'comicly.demo' AND source_key = title.source_key)
                        WHERE source_id = 'comicly.demo-ja'";
        for (case, sql, moves) in [
            ("plain", "", true),
            ("other language", "-", false),
            ("read further than they have", "UPDATE chapter SET number = 900 WHERE key = 'demo-1-2' AND title_id = (SELECT id FROM title WHERE source_id = 'comicly.demo-ja')", false),
            ("downloads", "INSERT INTO downloaded (title_id, chapter_key, path, page_count, bytes, downloaded_at)
                SELECT id, 'x', 'x', 1, 1, 0 FROM title WHERE source_id = 'comicly.demo-ja'", false),
        ] {
            let d = Devices::new();
            let (a, b) = (d.alone("a"), d.alone("b"));
            add(&a, 1);
            read(&a, 1, 1, 0, 1);
            d.join(&a, "Desk");
            b.install_source(second.clone()).unwrap();
            b.manga_with_chapters(MAIN_ID.into(), "demo-1".into()).unwrap(); // Known, not in the library.
            b.manga_with_chapters(second.clone(), "demo-1".into()).unwrap();
            let id = b
                .add_to_library(second.clone(), "demo-1".into(), vec![])
                .unwrap();
            let mine = b.create_folder("Mine".into()).unwrap();
            b.set_title_folders(id, vec![mine.id]).unwrap();
            let chapters = b.stored_chapters(second.clone(), "demo-1".into()).unwrap();
            for n in [1.0, 2.0] {
                let ch = chapters.iter().find(|c| c.number == Some(n)).unwrap();
                b.mark_read(second.clone(), "demo-1".into(), vec![ch.key.clone()], true)
                    .unwrap();
            }
            set(&b, same);
            if sql == "-" {
                set(&b, "UPDATE installed_source SET languages = 'ja' WHERE id = 'comicly.demo-ja'");
            } else {
                set(&b, sql);
            }
            let r = d.join(&b, "Phone");
            let library = b.library(None).unwrap();
            if moves {
                assert_eq!((r.titles_moved, r.titles_added), (1, 0), "{case}");
                assert_eq!(library.len(), 1, "{case}");
                assert_eq!(library[0].source_id, MAIN_ID);
                let folders = b.title_folders(library[0].title_id).unwrap();
                assert!(folders.contains(&mine.id));
                both(&a, &b);
                assert_eq!(a.library(None).unwrap().len(), 1);
                let done = progress(&a, 1).iter().filter(|p| p.1).count();
                assert_eq!(done, 2, "chapter 2 was read on B");
            } else {
                assert_eq!((r.titles_moved, library.len()), (0, 2), "{case}");
            }
        }
    }

    #[test]
    fn a_device_that_was_away_catches_up_and_the_newest_wins() {
        let d = Devices::new();
        let (a, b, c) = (d.alone("a"), d.alone("b"), d.alone("c"));
        add(&a, 1);
        d.join(&a, "Desk");
        d.join(&b, "Phone");
        d.join(&c, "Tablet");
        both(&a, &b);
        // C is away. A reads and turns syncing off; B passes on what it knows of A.
        read(&a, 1, 1, 5, 8);
        both(&a, &b);
        let of_a = d.files().len();
        a.set_device_sync(None, "Desk".into()).unwrap();
        assert_eq!(d.files().len(), of_a - 1);
        add(&b, 4);
        b.sync_devices().unwrap();
        c.sync_devices().unwrap();
        assert_eq!(keys(&c), ["demo-1", "demo-4"]);
        assert_eq!(progress(&c, 1), [("demo-1-1".to_string(), false, 5)]);
        assert_eq!(b.device_sync_state().unwrap().others.len(), 1);
        // A keeps its library and does nothing more.
        assert_eq!(a.sync_devices().unwrap(), DeviceSyncResult::default());
        assert_eq!(keys(&a), ["demo-1"]);
        // Later reading wins, also when it is further back.
        std::thread::sleep(std::time::Duration::from_millis(1100));
        read(&c, 1, 1, 2, 8);
        both(&c, &b);
        assert_eq!(progress(&b, 1), [("demo-1-1".to_string(), false, 2)]);
    }

    #[test]
    fn half_a_file_and_a_missing_folder_do_no_harm() {
        let d = Devices::new();
        let (a, b) = (d.alone("a"), d.alone("b"));
        add(&a, 1);
        d.join(&a, "Desk");
        let whole = std::fs::read(&d.files()[0]).unwrap();
        std::fs::write(&d.files()[0], &whole[..whole.len() / 2]).unwrap();
        let r = d.join(&b, "Phone");
        assert_eq!((r.titles_added, r.problems.len()), (0, 0));
        // The rest arrives.
        let of_a = d
            .files()
            .into_iter()
            .find(|f| {
                std::fs::metadata(f).unwrap().len() < whole.len() as u64 && read_file(f).is_none()
            })
            .unwrap();
        std::fs::write(of_a, &whole).unwrap();
        assert_eq!(b.sync_devices().unwrap().titles_added, 1);

        let (cloud, aside) = (d.dir.path().join("cloud"), d.dir.path().join("aside"));
        std::fs::rename(&cloud, &aside).unwrap();
        assert!(b.sync_devices().is_err());
        assert!(b
            .device_sync_state()
            .unwrap()
            .last_error
            .unwrap()
            .contains("isn't there"));
        assert_eq!(keys(&b), ["demo-1"]);
        std::fs::rename(&aside, &cloud).unwrap();
        b.sync_devices().unwrap();
        assert_eq!(b.device_sync_state().unwrap().last_error, None);
        assert!(b
            .set_device_sync(Some("Z:/nowhere".into()), "x".into())
            .is_err());
        assert!(b.device_sync_state().unwrap().folder.is_some());
    }

    #[test]
    fn sources_come_along_and_what_is_private_stays() {
        let d = Devices::new();
        let (a, b) = (d.alone("a"), d.alone("b"));
        let package = include_bytes!("../tests/fixtures/example-source.wasm");
        let aix = crate::source::package::build_test_package(
            r#"{"info":{"id":"test.example","name":"Example","version":1,"url":"https://example.org","contentRating":0,"languages":["en"]}}"#,
            package,
        );
        a.install_source_package(aix).unwrap();
        a.db.lock()
            .unwrap()
            .conn
            .execute(
                "INSERT INTO setting (key, value) VALUES ('anilist_token', 'secret')",
                [],
            )
            .unwrap();
        d.join(&a, "Desk");
        let r = d.join(&b, "Phone");
        assert_eq!(r.sources_added.len(), 1, "{:?}", r.problems);
        let has = |c: &Core| {
            c.installed_sources()
                .unwrap()
                .iter()
                .any(|s| s.id == "test.example")
        };
        assert!(has(&b));
        for f in d.files() {
            let mut raw = String::new();
            flate2::read::GzDecoder::new(std::fs::File::open(f).unwrap())
                .read_to_string(&mut raw)
                .unwrap();
            assert!(!raw.contains("secret") && !raw.contains("setting"));
        }
        b.uninstall_source("test.example".into()).unwrap();
        both(&b, &a);
        assert!(!has(&a) && !has(&b));
    }
}
