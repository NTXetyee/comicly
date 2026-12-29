//! Backup files as one common form (`Archive`), whichever app wrote them: Comicly (its own zip),
//! Mihon and Tachiyomi (protobuf in gzip), Aidoku (property list or JSON) and Paperback (JSON
//! tables in a zip). The kind is told from the content, never from the file name.

use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::{BTreeMap, HashMap};
use std::io::{Cursor, Read, Write};

/// The app a backup file comes from.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
pub enum BackupApp {
    #[default]
    Comicly,
    /// Mihon, Tachiyomi and their forks.
    Mihon,
    Aidoku,
    Paperback,
}

/// Newest version of Comicly's own format this core reads.
pub(crate) const VERSION: u32 = 1;
const ENTRY: &str = "backup.json";
/// Unpacked size at which a file is refused: a real library is far below it.
const MAX_UNPACKED: u64 = 1 << 30;

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub(crate) struct Archive {
    pub version: u32,
    pub app: BackupApp,
    /// Seconds since 1970; 0 when the file doesn't say.
    pub created_at: i64,
    pub folders: Vec<ArcFolder>,
    pub titles: Vec<ArcTitle>,
    /// URLs, in order.
    pub source_lists: Vec<String>,
    pub sources: Vec<ArcSource>,
    /// (source id, key, value)
    pub source_settings: Vec<(String, String, String)>,
    pub settings: BTreeMap<String, String>,
    pub default_folder: Option<String>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub(crate) struct ArcFolder {
    pub name: String,
    /// A tracker status folder.
    pub status: Option<String>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub(crate) struct ArcSource {
    pub id: String,
    pub name: String,
    pub list_url: Option<String>,
    pub icon_url: Option<String>,
    pub preferred: bool,
    /// The package's bytes: a zip entry of its own, not in the JSON.
    #[serde(skip)]
    pub package: Option<Vec<u8>>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub(crate) struct ArcTitle {
    pub source: String,
    pub key: String,
    pub name: String,
    /// Authors and artists, as far as the file says.
    pub authors: Vec<String>,
    pub cover: Option<String>,
    pub url: Option<String>,
    pub status: Option<i64>,
    pub viewer: Option<i64>,
    pub reading_mode: Option<i64>,
    /// False for a title that is only in History.
    pub in_library: bool,
    pub added_at: i64,
    /// Folder names.
    pub folders: Vec<String>,
    /// Source order, newest first.
    pub chapters: Vec<ArcChapter>,
    pub progress: Vec<ArcProgress>,
    pub history: Option<ArcHistory>,
    /// (on, model, scale)
    pub upscale: Option<(bool, String, u32)>,
    pub links: Vec<ArcLink>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub(crate) struct ArcChapter {
    pub key: String,
    pub name: Option<String>,
    pub number: Option<f64>,
    pub volume: Option<f64>,
    pub date: Option<i64>,
    pub scanlators: String,
    pub lang: Option<String>,
    pub url: Option<String>,
    pub thumbnail: Option<String>,
    pub locked: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub(crate) struct ArcProgress {
    pub key: String,
    pub read: bool,
    /// Zero-based.
    pub page: u32,
    pub page_count: Option<u32>,
    pub at: i64,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub(crate) struct ArcHistory {
    pub chapter: Option<String>,
    pub label: Option<String>,
    pub at: i64,
}

/// A title's entry on a tracker. `manual` has the rest for one edited by hand there.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub(crate) struct ArcLink {
    pub tracker: String,
    pub id: String,
    pub manual: Option<ArcManual>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub(crate) struct ArcManual {
    pub title: String,
    pub cover: Option<String>,
    pub status: String,
    pub progress: i64,
    pub score: f64,
    pub chapters: i64,
    pub at: i64,
}

type Res<T> = Result<T, String>;

const UNKNOWN: &str =
    "This isn't a backup Comicly can read. It opens backups from Comicly, Mihon, Tachiyomi, Aidoku and Paperback.";
const DAMAGED: &str = "This backup is damaged or incomplete.";

/// Reads a backup of any supported app.
pub(crate) fn parse(data: &[u8]) -> Res<Archive> {
    if data.starts_with(b"PK") {
        return read_zip(data);
    }
    if data.starts_with(&[0x1f, 0x8b]) {
        let mut raw = Vec::new();
        flate2::read::MultiGzDecoder::new(data)
            .take(MAX_UNPACKED)
            .read_to_end(&mut raw)
            .map_err(|_| DAMAGED.to_string())?;
        // Aidoku has written gzipped lists, Tachiyomi long ago gzipped JSON.
        return if looks_like_aidoku(&raw) {
            aidoku(&raw)
        } else {
            mihon(&raw)
        };
    }
    if looks_like_aidoku(data) {
        return aidoku(data);
    }
    // Some forks save the protobuf unpacked.
    mihon(data)
}

// ---- Comicly ------------------------------------------------------------------------------------

/// Writes Comicly's own file: `backup.json` and one `sources/<n>.aix` per installed source.
pub(crate) fn write(archive: &Archive) -> Res<Vec<u8>> {
    let fail = |e: &dyn std::fmt::Display| format!("The backup couldn't be written ({e}).");
    let mut zip = zip::ZipWriter::new(Cursor::new(Vec::new()));
    let deflate = zip::write::SimpleFileOptions::default();
    let store = deflate.compression_method(zip::CompressionMethod::Stored);
    zip.start_file(ENTRY, deflate).map_err(|e| fail(&e))?;
    let json = serde_json::to_vec(archive).map_err(|e| fail(&e))?;
    zip.write_all(&json).map_err(|e| fail(&e))?;
    for (i, s) in archive.sources.iter().enumerate() {
        if let Some(p) = &s.package {
            zip.start_file(format!("sources/{i}.aix"), store)
                .map_err(|e| fail(&e))?;
            zip.write_all(p).map_err(|e| fail(&e))?;
        }
    }
    Ok(zip.finish().map_err(|e| fail(&e))?.into_inner())
}

fn read_zip(data: &[u8]) -> Res<Archive> {
    let mut zip = zip::ZipArchive::new(Cursor::new(data)).map_err(|_| DAMAGED.to_string())?;
    let names: Vec<String> = zip.file_names().map(String::from).collect();
    let mut budget = MAX_UNPACKED;
    let mut entry = |name: &str| -> Res<Vec<u8>> {
        let mut f = zip.by_name(name).map_err(|_| DAMAGED.to_string())?;
        let mut out = Vec::new();
        f.by_ref()
            .take(budget)
            .read_to_end(&mut out)
            .map_err(|_| DAMAGED.to_string())?;
        budget -= out.len() as u64;
        if budget == 0 {
            return Err(DAMAGED.into());
        }
        Ok(out)
    };
    if names.iter().any(|n| n == ENTRY) {
        let json: Value =
            serde_json::from_slice(&entry(ENTRY)?).map_err(|_| DAMAGED.to_string())?;
        // The version first: a newer format may not fit this one's shape.
        if json["version"].as_u64().unwrap_or(0) > VERSION as u64 {
            return Err(
                "This backup is from a newer version of Comicly. Update Comicly, then open it again."
                    .into(),
            );
        }
        let mut a: Archive = serde_json::from_value(json).map_err(|_| DAMAGED.to_string())?;
        for i in 0..a.sources.len() {
            let name = format!("sources/{i}.aix");
            if names.contains(&name) {
                a.sources[i].package = Some(entry(&name)?);
            }
        }
        return Ok(a);
    }
    let table = |n: &String| {
        let n = n.rsplit('/').next().unwrap_or(n).to_ascii_uppercase();
        [
            "__CHAPTER_PROGRESS_MARKER",
            "__CHAPTER",
            "__LIBRARY_MANGA",
            "__SOURCE_MANGA",
            "__MANGA_INFO",
        ]
        .into_iter()
        .find(|t| n.starts_with(t))
    };
    let mut tables: HashMap<&str, serde_json::Map<String, Value>> = HashMap::new();
    for n in &names {
        let Some(t) = table(n) else { continue };
        let v: Value = serde_json::from_slice(&entry(n)?).map_err(|_| DAMAGED.to_string())?;
        if let Value::Object(m) = v {
            tables.entry(t).or_default().extend(m);
        }
    }
    if !tables.contains_key("__SOURCE_MANGA") {
        return Err(UNKNOWN.into());
    }
    Ok(paperback(&tables))
}

// ---- Mihon and Tachiyomi --------------------------------------------------------------------------

/// One protobuf field: its number and value.
enum Wire<'a> {
    Int(u64),
    Fixed32(u32),
    Bytes(&'a [u8]),
    Other,
}

/// The fields of a protobuf message, in order.
fn fields(mut b: &[u8]) -> Res<Vec<(u64, Wire<'_>)>> {
    fn varint(b: &mut &[u8]) -> Res<u64> {
        let mut v = 0u64;
        for i in 0..10 {
            let (&x, rest) = b.split_first().ok_or(DAMAGED)?;
            *b = rest;
            v |= ((x & 0x7f) as u64) << (7 * i);
            if x & 0x80 == 0 {
                return Ok(v);
            }
        }
        Err(DAMAGED.into())
    }
    fn take<'a>(b: &mut &'a [u8], n: u64) -> Res<&'a [u8]> {
        let n = usize::try_from(n).map_err(|_| DAMAGED)?;
        if n > b.len() {
            return Err(DAMAGED.into());
        }
        let (a, rest) = b.split_at(n);
        *b = rest;
        Ok(a)
    }
    let mut out = Vec::new();
    while !b.is_empty() {
        let tag = varint(&mut b)?;
        let value = match tag & 7 {
            0 => Wire::Int(varint(&mut b)?),
            1 => {
                take(&mut b, 8)?;
                Wire::Other
            }
            2 => {
                let n = varint(&mut b)?;
                Wire::Bytes(take(&mut b, n)?)
            }
            5 => Wire::Fixed32(u32::from_le_bytes(take(&mut b, 4)?.try_into().unwrap())),
            _ => return Err(DAMAGED.into()),
        };
        if tag >> 3 == 0 {
            return Err(DAMAGED.into());
        }
        out.push((tag >> 3, value));
    }
    Ok(out)
}

impl<'a> Wire<'a> {
    fn int(&self) -> i64 {
        match self {
            Wire::Int(v) => *v as i64,
            _ => 0,
        }
    }
    fn float(&self) -> f32 {
        match self {
            Wire::Fixed32(v) => f32::from_bits(*v),
            _ => 0.0,
        }
    }
    fn bytes(&self) -> &'a [u8] {
        match self {
            Wire::Bytes(b) => b,
            _ => &[],
        }
    }
    fn text(&self) -> String {
        String::from_utf8_lossy(self.bytes()).into_owned()
    }
}

/// A chapter number as written ("10.1"), not as the 32-bit float it is stored as.
fn number(v: f32) -> Option<f64> {
    (v.is_finite() && v >= 0.0).then(|| v.to_string().parse().unwrap_or(v as f64))
}

/// "One, Murata Yuusuke" as names. Placeholders for an unknown author are dropped.
pub(crate) fn people(s: &str) -> Vec<String> {
    s.split([',', ';', '/', '&', '、', '\n'])
        .map(str::trim)
        .filter(|p| !p.is_empty())
        .filter(|p| {
            !["unknown", "unknown author", "n/a", "updating", "various"]
                .contains(&p.to_lowercase().as_str())
        })
        .map(String::from)
        .collect()
}

/// The id of a Mihon source here. Its titles need one of the user's own sources first.
pub(crate) fn foreign(app: BackupApp, id: &str) -> String {
    let app = match app {
        BackupApp::Mihon => "mihon",
        BackupApp::Paperback => "paperback",
        BackupApp::Aidoku | BackupApp::Comicly => return id.to_string(),
    };
    format!("{app}:{id}")
}

fn mihon(raw: &[u8]) -> Res<Archive> {
    let top = fields(raw).map_err(|_| UNKNOWN.to_string())?;
    let mut a = Archive {
        app: BackupApp::Mihon,
        ..Archive::default()
    };
    // Categories: a title names the ones it is in by their order.
    let mut categories: Vec<(i64, String)> = Vec::new();
    for (_, v) in top.iter().filter(|(n, _)| *n == 2) {
        let (mut name, mut order) = (String::new(), 0);
        for (n, v) in fields(v.bytes())? {
            match n {
                1 => name = v.text(),
                2 => order = v.int(),
                _ => {}
            }
        }
        if !name.trim().is_empty() {
            categories.push((order, name));
        }
    }
    categories.sort_by_key(|c| c.0);
    a.folders = categories
        .iter()
        .map(|c| ArcFolder {
            name: c.1.clone(),
            status: None,
        })
        .collect();
    let mut names: HashMap<i64, String> = HashMap::new();
    for (_, v) in top.iter().filter(|(n, _)| *n == 101) {
        let (mut name, mut id) = (String::new(), 0);
        for (n, v) in fields(v.bytes())? {
            match n {
                1 => name = v.text(),
                2 => id = v.int(),
                _ => {}
            }
        }
        names.insert(id, name);
    }
    let mut used = Vec::new();
    for (_, v) in top.iter().filter(|(n, _)| *n == 1) {
        let Some((id, title)) = mihon_title(v.bytes(), &categories)? else {
            continue;
        };
        if !used.contains(&id) {
            used.push(id);
        }
        a.titles.push(title);
    }
    if a.titles.is_empty() && a.folders.is_empty() && names.is_empty() {
        return Err(UNKNOWN.into());
    }
    a.sources = used
        .into_iter()
        .map(|id| ArcSource {
            id: foreign(BackupApp::Mihon, &id.to_string()),
            name: names.get(&id).cloned().unwrap_or_default(),
            ..ArcSource::default()
        })
        .collect();
    Ok(a)
}

/// (source id, title); None for a title that isn't in the library there.
fn mihon_title(b: &[u8], categories: &[(i64, String)]) -> Res<Option<(i64, ArcTitle)>> {
    let mut source = 0;
    let mut favorite = true;
    let (mut viewer, mut viewer_flags) = (0, None);
    let mut orders = Vec::new();
    let mut chapters: Vec<(i64, ArcChapter)> = Vec::new();
    let mut history: Vec<(String, i64)> = Vec::new();
    let mut t = ArcTitle {
        in_library: true,
        ..ArcTitle::default()
    };
    for (n, v) in fields(b)? {
        match n {
            1 => source = v.int(),
            2 => t.key = v.text(),
            3 => t.name = v.text(),
            4 | 5 => t.authors.extend(people(&v.text())),
            8 => {
                // Ongoing, completed, licensed, publishing finished, cancelled, hiatus.
                t.status = match v.int() {
                    1 | 3 => Some(1),
                    2 | 4 => Some(2),
                    5 => Some(3),
                    6 => Some(4),
                    _ => None,
                }
            }
            9 => t.cover = Some(v.text()).filter(|c| !c.is_empty()),
            13 => t.added_at = v.int() / 1000,
            14 => viewer = v.int(),
            16 => {
                let mut c = ArcChapter::default();
                let (mut read, mut page, mut order) = (false, 0, 0);
                for (n, v) in fields(v.bytes())? {
                    match n {
                        1 => c.key = v.text(),
                        2 => c.name = Some(v.text()).filter(|x| !x.is_empty()),
                        3 => c.scanlators = v.text(),
                        4 => read = v.int() != 0,
                        6 => page = v.int(),
                        8 => c.date = Some(v.int() / 1000).filter(|d| *d > 0),
                        9 => c.number = number(v.float()),
                        10 => order = v.int(),
                        _ => {}
                    }
                }
                if read || page > 0 {
                    t.progress.push(ArcProgress {
                        key: c.key.clone(),
                        read,
                        page: u32::try_from(page).unwrap_or(0),
                        page_count: None,
                        at: 0,
                    });
                }
                chapters.push((order, c));
            }
            17 => match v {
                Wire::Int(o) => orders.push(o as i64),
                // The same list packed into one field.
                Wire::Bytes(mut p) => {
                    while let Some((&x, rest)) = p.split_first() {
                        let mut o = (x & 0x7f) as i64;
                        let (mut more, mut shift) = (x & 0x80 != 0, 7);
                        p = rest;
                        while more && shift < 63 {
                            let (&x, rest) = p.split_first().ok_or(DAMAGED)?;
                            o |= ((x & 0x7f) as i64) << shift;
                            more = x & 0x80 != 0;
                            shift += 7;
                            p = rest;
                        }
                        orders.push(o);
                    }
                }
                _ => {}
            },
            18 => {
                let (mut tracker, mut old, mut media) = (0, 0, 0);
                for (n, v) in fields(v.bytes())? {
                    match n {
                        1 => tracker = v.int(),
                        3 => old = v.int(),
                        100 => media = v.int(),
                        _ => {}
                    }
                }
                let id = if media != 0 { media } else { old };
                let tracker = match tracker {
                    1 => "myanimelist",
                    2 => "anilist",
                    3 => "kitsu",
                    7 => "mangaupdates",
                    _ => "",
                };
                if !tracker.is_empty() && id > 0 {
                    t.links.push(ArcLink {
                        tracker: tracker.into(),
                        id: id.to_string(),
                        manual: None,
                    });
                }
            }
            100 => favorite = v.int() != 0,
            103 => viewer_flags = Some(v.int()),
            104 => {
                let (mut url, mut at) = (String::new(), 0);
                for (n, v) in fields(v.bytes())? {
                    match n {
                        1 => url = v.text(),
                        2 => at = v.int() / 1000,
                        _ => {}
                    }
                }
                history.push((url, at));
            }
            _ => {}
        }
    }
    if !favorite || t.key.is_empty() {
        return Ok(None);
    }
    if t.name.is_empty() {
        t.name = t.key.clone();
    }
    // Left to right, right to left, vertical, webtoon, vertical with gaps.
    t.reading_mode = match viewer_flags.unwrap_or(viewer) & 7 {
        n @ 1..=4 => Some(n),
        5 => Some(3),
        _ => None,
    };
    t.folders = categories
        .iter()
        .filter(|c| orders.contains(&c.0))
        .map(|c| c.1.clone())
        .collect();
    for p in &mut t.progress {
        if let Some(h) = history.iter().find(|h| h.0 == p.key) {
            p.at = h.1;
        }
    }
    chapters.sort_by_key(|c| c.0);
    t.chapters = chapters.into_iter().map(|c| c.1).collect();
    t.history = history
        .into_iter()
        .filter(|h| h.1 > 0)
        .max_by_key(|h| h.1)
        .map(|(key, at)| last_read(&t.chapters, key, at));
    t.source = foreign(BackupApp::Mihon, &source.to_string());
    Ok(Some((source, t)))
}

fn last_read(chapters: &[ArcChapter], key: String, at: i64) -> ArcHistory {
    let label = chapters
        .iter()
        .find(|c| c.key == key)
        .and_then(|c| c.number)
        .map(|n| format!("Chapter {n}"));
    ArcHistory {
        chapter: Some(key),
        label,
        at,
    }
}

// ---- Aidoku ---------------------------------------------------------------------------------------

fn looks_like_aidoku(data: &[u8]) -> bool {
    let start = data
        .iter()
        .position(|b| !b.is_ascii_whitespace() && ![0xef, 0xbb, 0xbf].contains(b))
        .unwrap_or(0);
    let data = &data[start..];
    data.starts_with(b"bplist") || data.starts_with(b"<?xml") || data.starts_with(b"{")
}

/// A property list as JSON: dates become seconds since 1970, data is dropped.
fn plist_json(v: plist::Value) -> Value {
    match v {
        plist::Value::Array(a) => Value::Array(a.into_iter().map(plist_json).collect()),
        plist::Value::Dictionary(d) => {
            Value::Object(d.into_iter().map(|(k, v)| (k, plist_json(v))).collect())
        }
        plist::Value::Boolean(b) => b.into(),
        plist::Value::Date(d) => {
            let t: std::time::SystemTime = d.into();
            match t.duration_since(std::time::UNIX_EPOCH) {
                Ok(d) => d.as_secs_f64().into(),
                Err(_) => 0.into(),
            }
        }
        plist::Value::Real(r) => r.into(),
        plist::Value::Integer(i) => i
            .as_signed()
            .map(Value::from)
            .or_else(|| i.as_unsigned().map(Value::from))
            .unwrap_or(Value::Null),
        plist::Value::String(s) => s.into(),
        _ => Value::Null,
    }
}

fn list<'a>(v: &'a Value, key: &str) -> &'a [Value] {
    v[key].as_array().map_or(&[], Vec::as_slice)
}
fn text(v: &Value) -> Option<String> {
    v.as_str().filter(|s| !s.is_empty()).map(String::from)
}
/// Seconds of a date after 1970, else None (Swift's "distant past" and unset dates).
fn seconds(v: &Value) -> Option<i64> {
    v.as_f64()
        .filter(|s| *s > 0.0 && *s < 1e11)
        .map(|s| s as i64)
}
/// A JSON number written from a 32-bit float ("10.1" may be stored as 10.100000381).
fn json_number(v: &Value) -> Option<f64> {
    v.as_f64().and_then(|n| number(n as f32))
}

fn aidoku(data: &[u8]) -> Res<Archive> {
    let root: Value = if data.starts_with(b"bplist") || data.starts_with(b"<?xml") {
        plist_json(plist::Value::from_reader(Cursor::new(data)).map_err(|_| DAMAGED.to_string())?)
    } else {
        let data = data.strip_prefix(b"\xef\xbb\xbf").unwrap_or(data);
        serde_json::from_slice(data).map_err(|_| DAMAGED.to_string())?
    };
    if !root["library"].is_array() && !root["manga"].is_array() {
        return Err(UNKNOWN.into());
    }
    let id = |v: &Value| {
        (
            v["sourceId"].as_str().unwrap_or_default().to_string(),
            v["mangaId"].as_str().unwrap_or_default().to_string(),
        )
    };
    let mut titles: HashMap<(String, String), ArcTitle> = HashMap::new();
    let mut order = Vec::new();
    for m in list(&root, "manga") {
        let k = (
            m["sourceId"].as_str().unwrap_or_default().to_string(),
            m["id"].as_str().unwrap_or_default().to_string(),
        );
        if k.0.is_empty() || k.1.is_empty() || titles.contains_key(&k) {
            continue;
        }
        order.push(k.clone());
        titles.insert(
            k.clone(),
            ArcTitle {
                source: k.0,
                name: text(&m["title"]).unwrap_or_else(|| k.1.clone()),
                key: k.1,
                authors: [&m["author"], &m["artist"]]
                    .into_iter()
                    .filter_map(text)
                    .flat_map(|p| people(&p))
                    .collect(),
                cover: text(&m["cover"]),
                url: text(&m["url"]),
                status: m["status"].as_i64().filter(|s| (1..=4).contains(s)),
                ..ArcTitle::default()
            },
        );
    }
    for l in list(&root, "library") {
        if let Some(t) = titles.get_mut(&id(l)) {
            t.in_library = true;
            t.added_at = seconds(&l["dateAdded"]).unwrap_or(0);
            t.folders = list(l, "categories").iter().filter_map(text).collect();
        }
    }
    let mut chapters: Vec<&Value> = list(&root, "chapters").iter().collect();
    chapters.sort_by_key(|c| c["sourceOrder"].as_i64().unwrap_or(0));
    for c in chapters {
        let (Some(t), Some(key)) = (titles.get_mut(&id(c)), text(&c["id"])) else {
            continue;
        };
        t.chapters.push(ArcChapter {
            key,
            name: text(&c["title"]),
            number: json_number(&c["chapter"]),
            volume: json_number(&c["volume"]),
            date: seconds(&c["dateUploaded"]),
            scanlators: text(&c["scanlator"]).unwrap_or_default(),
            lang: text(&c["lang"]),
            url: text(&c["url"]),
            thumbnail: text(&c["thumbnail"]),
            locked: c["locked"].as_bool().unwrap_or(false),
        });
    }
    for h in list(&root, "history") {
        let (Some(t), Some(key)) = (titles.get_mut(&id(h)), text(&h["chapterId"])) else {
            continue;
        };
        let at = seconds(&h["dateRead"]).unwrap_or(0);
        let read = h["completed"].as_bool().unwrap_or(false);
        let page = h["progress"].as_i64().unwrap_or(0);
        if read || page > 0 {
            t.progress.push(ArcProgress {
                key: key.clone(),
                read,
                // Aidoku counts pages from 1.
                page: u32::try_from(page - 1).unwrap_or(0),
                page_count: h["total"]
                    .as_u64()
                    .and_then(|n| u32::try_from(n).ok())
                    .filter(|n| *n > 0),
                at,
            });
        }
        if at > t.history.as_ref().map_or(0, |x| x.at) {
            t.history = Some(last_read(&t.chapters, key, at));
        }
    }
    for l in list(&root, "trackItems") {
        let (Some(t), Some(tracker)) = (titles.get_mut(&id(l)), text(&l["trackerId"])) else {
            continue;
        };
        if let Some(id) = text(&l["id"]) {
            t.links.push(ArcLink {
                tracker,
                id,
                manual: None,
            });
        }
    }
    // Written as names, and as objects since 0.8.
    let folders = list(&root, "categories")
        .iter()
        .filter(|c| !c["group"].as_bool().unwrap_or(false))
        .filter_map(|c| text(c).or_else(|| text(&c["title"])))
        .map(|name| ArcFolder { name, status: None })
        .collect();
    let titles: Vec<ArcTitle> = order
        .iter()
        .filter_map(|k| titles.remove(k))
        .filter(|t| t.in_library || t.history.is_some())
        .collect();
    let mut sources: Vec<ArcSource> = Vec::new();
    for t in titles.iter().filter(|t| t.in_library) {
        if !sources.iter().any(|s| s.id == t.source) {
            sources.push(ArcSource {
                id: t.source.clone(),
                ..ArcSource::default()
            });
        }
    }
    Ok(Archive {
        app: BackupApp::Aidoku,
        created_at: seconds(&root["date"]).unwrap_or(0),
        folders,
        titles,
        source_lists: list(&root, "sourceLists").iter().filter_map(text).collect(),
        sources,
        ..Archive::default()
    })
}

// ---- Paperback ------------------------------------------------------------------------------------

/// Seconds from 1970 to 2001, where Paperback's dates start.
const APPLE_EPOCH: f64 = 978_307_200.0;

fn paperback(tables: &HashMap<&str, serde_json::Map<String, Value>>) -> Archive {
    let empty = serde_json::Map::new();
    let table = |n: &str| tables.get(n).unwrap_or(&empty);
    let date = |v: &Value| {
        v.as_f64()
            .map(|s| s + APPLE_EPOCH)
            .filter(|s| *s > 0.0 && *s < 1e10)
            .map(|s| s as i64)
    };
    let mut a = Archive {
        app: BackupApp::Paperback,
        ..Archive::default()
    };
    let mut chapters: HashMap<&str, Vec<(&str, &Value)>> = HashMap::new();
    for (k, c) in table("__CHAPTER") {
        if let Some(owner) = c["sourceManga"]["id"].as_str() {
            chapters.entry(owner).or_default().push((k, c));
        }
    }
    let markers: HashMap<&str, &Value> = table("__CHAPTER_PROGRESS_MARKER")
        .iter()
        .map(|(k, m)| (m["chapter"]["id"].as_str().unwrap_or(k), m))
        .collect();
    let mut tabs: Vec<(i64, String)> = Vec::new();
    for entry in table("__LIBRARY_MANGA").values() {
        let Some(link) = entry["primarySource"]["id"].as_str() else {
            continue;
        };
        let Some(source) = table("__SOURCE_MANGA").get(link) else {
            continue;
        };
        let (Some(source_id), Some(key)) = (text(&source["sourceId"]), text(&source["mangaId"]))
        else {
            continue;
        };
        let info = source["mangaInfo"]["id"]
            .as_str()
            .and_then(|i| table("__MANGA_INFO").get(i))
            .unwrap_or(&Value::Null);
        let mut t = ArcTitle {
            source: foreign(BackupApp::Paperback, &source_id),
            name: list(info, "titles")
                .iter()
                .find_map(text)
                .unwrap_or_else(|| key.clone()),
            key,
            authors: [&info["author"], &info["artist"]]
                .into_iter()
                .filter_map(text)
                .flat_map(|p| people(&p))
                .collect(),
            cover: text(&info["image"]),
            in_library: true,
            added_at: date(&entry["dateBookmarked"]).unwrap_or(0),
            ..ArcTitle::default()
        };
        for tab in list(entry, "libraryTabs") {
            if let Some(name) = text(&tab["name"]) {
                if !tabs.iter().any(|x| x.1 == name) {
                    tabs.push((tab["sortOrder"].as_i64().unwrap_or(0), name.clone()));
                }
                t.folders.push(name);
            }
        }
        let mut own = chapters.remove(link).unwrap_or_default();
        // Its own order differs per extension; the number tells more.
        own.sort_by(|a, b| {
            let n = |c: &Value| c["chapNum"].as_f64().unwrap_or(-1.0);
            n(b.1).total_cmp(&n(a.1))
        });
        let mut last: Option<(String, i64)> = None;
        for (k, c) in own {
            let key = text(&c["chapterId"]).unwrap_or_else(|| k.to_string());
            if let Some(m) = markers.get(k) {
                let read = m["completed"].as_bool().unwrap_or(false);
                let page = m["lastPage"].as_i64().unwrap_or(0);
                let at = date(&m["time"]).unwrap_or(0);
                if read || page > 0 {
                    t.progress.push(ArcProgress {
                        key: key.clone(),
                        read,
                        page: u32::try_from(page).unwrap_or(0),
                        page_count: m["totalPages"]
                            .as_u64()
                            .and_then(|n| u32::try_from(n).ok())
                            .filter(|n| *n > 0),
                        at,
                    });
                }
                if at > last.as_ref().map_or(0, |l| l.1) {
                    last = Some((key.clone(), at));
                }
            }
            t.chapters.push(ArcChapter {
                key,
                name: text(&c["name"]),
                number: json_number(&c["chapNum"]),
                volume: json_number(&c["volume"]).filter(|v| *v > 0.0),
                date: date(&c["time"]),
                scanlators: text(&c["group"]).unwrap_or_default(),
                lang: text(&c["langCode"]),
                ..ArcChapter::default()
            });
        }
        t.history = last.map(|(k, at)| last_read(&t.chapters, k, at));
        if !a.sources.iter().any(|s| s.id == t.source) {
            a.sources.push(ArcSource {
                id: t.source.clone(),
                name: source_id,
                ..ArcSource::default()
            });
        }
        a.titles.push(t);
    }
    tabs.sort_by_key(|t| t.0);
    a.folders = tabs
        .into_iter()
        .map(|(_, name)| ArcFolder { name, status: None })
        .collect();
    a.titles
        .sort_by(|x, y| (&x.name, &x.key).cmp(&(&y.name, &y.key)));
    a
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use serde_json::json;

    // A tiny protobuf writer, so the tests don't lean on the reader's own idea of the format.
    pub(crate) fn int(n: u64, v: u64) -> Vec<u8> {
        let mut b = varint(n << 3);
        b.extend(varint(v));
        b
    }
    pub(crate) fn msg(n: u64, v: &[u8]) -> Vec<u8> {
        let mut b = varint(n << 3 | 2);
        b.extend(varint(v.len() as u64));
        b.extend(v);
        b
    }
    fn float(n: u64, v: f32) -> Vec<u8> {
        let mut b = varint(n << 3 | 5);
        b.extend(v.to_le_bytes());
        b
    }
    fn varint(mut v: u64) -> Vec<u8> {
        let mut b = Vec::new();
        while v > 0x7f {
            b.push(v as u8 | 0x80);
            v >>= 7;
        }
        b.push(v as u8);
        b
    }
    fn gz(b: &[u8]) -> Vec<u8> {
        let mut e = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::fast());
        e.write_all(b).unwrap();
        e.finish().unwrap()
    }
    pub(crate) fn mihon_chapter(url: &str, n: f32, read: bool, page: u64, order: u64) -> Vec<u8> {
        let mut c = [msg(1, url.as_bytes()), msg(2, b"Name"), float(9, n)].concat();
        c.extend(int(10, order));
        if read {
            c.extend(int(4, 1));
        }
        c.extend(int(6, page));
        msg(16, &c)
    }
    pub(crate) fn mihon_file(name: &str) -> Vec<u8> {
        let title = [
            int(1, 2499283573021220255),
            msg(2, b"/manga/1"),
            msg(3, name.as_bytes()),
            int(8, 1),
            int(13, 1_700_000_000_000),
            mihon_chapter("/c/3", 3.0, false, 4, 0),
            mihon_chapter("/c/2", 2.5, true, 0, 1),
            mihon_chapter("/c/1", 1.0, true, 0, 2),
            int(17, 1),
            msg(18, &[int(1, 2), int(100, 30013)].concat()),
            int(103, 4),
            msg(104, &[msg(1, b"/c/2"), int(2, 1_700_000_500_000)].concat()),
        ]
        .concat();
        let gone = [int(1, 5), msg(2, b"/x"), msg(3, b"Not kept"), int(100, 0)].concat();
        gz(&[
            msg(1, &title),
            msg(1, &gone),
            msg(2, &[msg(1, b"Default"), int(2, 0)].concat()),
            msg(2, &[msg(1, b"Weekly"), int(2, 1)].concat()),
            msg(
                101,
                &[msg(1, b"MangaSite"), int(2, 2499283573021220255)].concat(),
            ),
        ]
        .concat())
    }

    #[test]
    fn reads_mihon() {
        let a = parse(&mihon_file("One Piece")).unwrap();
        assert_eq!(a.app, BackupApp::Mihon);
        assert_eq!(a.titles.len(), 1);
        let t = &a.titles[0];
        assert_eq!(t.source, "mihon:2499283573021220255");
        assert_eq!(a.sources[0].name, "MangaSite");
        assert_eq!((t.name.as_str(), t.added_at), ("One Piece", 1_700_000_000));
        assert_eq!(t.folders, ["Weekly"]);
        assert_eq!(t.reading_mode, Some(4));
        assert_eq!(t.chapters[0].key, "/c/3");
        assert_eq!(t.chapters[1].number, Some(2.5));
        assert_eq!(t.progress.iter().filter(|p| p.read).count(), 2);
        assert_eq!(t.progress.iter().find(|p| !p.read).unwrap().page, 4);
        assert_eq!(t.links[0].id, "30013");
        let h = t.history.as_ref().unwrap();
        assert_eq!(
            (h.at, h.label.as_deref()),
            (1_700_000_500, Some("Chapter 2.5"))
        );
        assert_eq!(number(10.1), Some(10.1));
        assert_eq!(number(-1.0), None);
    }

    fn aidoku_json() -> Value {
        json!({
            "library": [{ "sourceId": "en.a", "mangaId": "m1", "dateAdded": 1700000000.5, "categories": ["Fun"] }],
            "manga": [{ "sourceId": "en.a", "id": "m1", "title": "Berserk", "status": 1, "viewer": 1, "nsfw": 0 }],
            "chapters": [
                { "sourceId": "en.a", "mangaId": "m1", "id": "c1", "chapter": 1, "lang": "en", "sourceOrder": 1 },
                { "sourceId": "en.a", "mangaId": "m1", "id": "c2", "chapter": 2, "lang": "en", "sourceOrder": 0 }],
            "history": [
                { "sourceId": "en.a", "mangaId": "m1", "chapterId": "c1", "dateRead": 1700000100, "completed": true },
                { "sourceId": "en.a", "mangaId": "m1", "chapterId": "c2", "dateRead": 1700000200, "completed": false, "progress": 5, "total": 20 }],
            "trackItems": [{ "id": "30002", "trackerId": "anilist", "sourceId": "en.a", "mangaId": "m1" }],
            "categories": [{ "title": "Fun", "sort": 0 }, "Old style"],
            "sourceLists": ["https://example.org/index.json"],
            "date": 1700001000
        })
    }

    #[test]
    fn reads_aidoku_as_json_and_as_a_property_list() {
        let check = |a: Archive| {
            assert_eq!(a.app, BackupApp::Aidoku);
            assert_eq!(a.created_at, 1700001000);
            let t = &a.titles[0];
            assert_eq!((t.source.as_str(), t.key.as_str()), ("en.a", "m1"));
            assert_eq!(t.chapters[0].key, "c2");
            assert_eq!(t.progress[1].page, 4);
            assert_eq!(t.history.as_ref().unwrap().chapter.as_deref(), Some("c2"));
            assert_eq!(t.links[0].tracker, "anilist");
            assert_eq!(
                a.folders.iter().map(|f| &f.name).collect::<Vec<_>>(),
                ["Fun", "Old style"]
            );
            assert_eq!(a.source_lists.len(), 1);
        };
        let v = aidoku_json();
        check(parse(&serde_json::to_vec(&v).unwrap()).unwrap());
        // Dates are real dates in the list, as Aidoku writes them.
        let mut p = plist::to_value(&v).unwrap();
        let when = std::time::UNIX_EPOCH + std::time::Duration::from_secs(1700001000);
        p.as_dictionary_mut()
            .unwrap()
            .insert("date".into(), plist::Value::Date(when.into()));
        let mut b = Vec::new();
        p.to_writer_binary(&mut b).unwrap();
        check(parse(&b).unwrap());
    }

    /// Written by Mihon 0.21.3 itself: three local titles, one chapter read, one at its second page.
    #[test]
    fn reads_a_real_mihon_file() {
        let a = parse(include_bytes!("../tests/fixtures/mihon-0.21.3.tachibk")).unwrap();
        assert_eq!(a.titles.len(), 3);
        assert_eq!(a.sources[0].name, "Local source");
        let t = a
            .titles
            .iter()
            .find(|t| t.name == "The Crimson Garden")
            .unwrap();
        assert_eq!(t.folders, ["Weekly reads"]);
        assert_eq!(t.chapters.len(), 5);
        assert_eq!(
            (t.chapters[0].number, t.chapters[4].number),
            (Some(5.0), Some(1.0))
        );
        let at = |n: f64| {
            let key = &t.chapters.iter().find(|c| c.number == Some(n)).unwrap().key;
            t.progress.iter().find(|p| &p.key == key).unwrap()
        };
        assert!(at(1.0).read && at(1.0).at > 0);
        assert_eq!((at(2.0).read, at(2.0).page), (false, 1));
        let last = t.history.as_ref().unwrap();
        assert_eq!(last.label.as_deref(), Some("Chapter 2"));
    }

    #[test]
    fn reads_paperback() {
        let mut z = zip::ZipWriter::new(Cursor::new(Vec::new()));
        let mut put = |n: &str, v: Value| {
            z.start_file(n, zip::write::SimpleFileOptions::default())
                .unwrap();
            z.write_all(v.to_string().as_bytes()).unwrap();
        };
        put(
            "__LIBRARY_MANGA_V4",
            json!({ "l": { "id": "l", "primarySource": { "id": "s" }, "dateBookmarked": 700000000.0, "libraryTabs": [{ "id": "t", "name": "Later", "sortOrder": 1 }] } }),
        );
        put(
            "__SOURCE_MANGA_V4",
            json!({ "s": { "id": "s", "sourceId": "MangaSite", "mangaId": "77", "mangaInfo": { "id": "i" } } }),
        );
        put(
            "__MANGA_INFO_V4",
            json!({ "i": { "id": "i", "titles": ["Vagabond", "Bagabondo"], "image": "https://x/y.jpg" } }),
        );
        put(
            "__CHAPTER_V4",
            json!({
            "c1": { "chapterId": "11", "chapNum": 1, "volume": 0, "name": "", "langCode": "en", "group": "", "sourceManga": { "id": "s" }, "time": 700000000.0 },
            "c2": { "chapterId": "12", "chapNum": 2, "volume": 1, "name": "Two", "langCode": "en", "group": "", "sourceManga": { "id": "s" }, "time": -63114076800.0 } }),
        );
        put(
            "__CHAPTER_PROGRESS_MARKER_V4-1",
            json!({ "c1": { "chapter": { "id": "c1" }, "completed": true, "lastPage": 0, "totalPages": 0, "time": 700000100.0 } }),
        );
        put(
            "__CHAPTER_PROGRESS_MARKER_V4-2",
            json!({ "c2": { "chapter": { "id": "c2" }, "completed": false, "lastPage": 3, "totalPages": 10, "time": 700000200.0 } }),
        );
        let a = parse(&z.finish().unwrap().into_inner()).unwrap();
        assert_eq!(a.app, BackupApp::Paperback);
        let t = &a.titles[0];
        assert_eq!(
            (t.name.as_str(), t.source.as_str()),
            ("Vagabond", "paperback:MangaSite")
        );
        assert_eq!(t.added_at, 1678307200);
        assert_eq!(t.folders, ["Later"]);
        assert_eq!(
            (t.chapters[0].key.as_str(), t.chapters[0].date),
            ("12", None)
        );
        assert_eq!(t.progress.len(), 2);
        assert_eq!(t.history.as_ref().unwrap().chapter.as_deref(), Some("12"));
    }

    #[test]
    fn refuses_other_files() {
        for bad in [
            &b""[..],
            b"hello there",
            b"{\"a\":1}",
            b"PK\x03\x04junk",
            b"\x1f\x8bjunk",
            b"\xff\xd8\xff\xe0\x00\x10JFIF",
        ] {
            assert!(parse(bad).is_err(), "{bad:?}");
        }
        let mut whole = mihon_file("X");
        whole.truncate(whole.len() / 2);
        assert_eq!(parse(&whole).unwrap_err(), DAMAGED);
        let newer = Archive {
            version: VERSION + 1,
            ..Archive::default()
        };
        assert!(parse(&write(&newer).unwrap())
            .unwrap_err()
            .contains("newer version"));
    }
}
