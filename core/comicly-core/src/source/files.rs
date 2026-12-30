//! The reader's own files (CBZ, ZIP, picture EPUB, PDF) as a built-in source. A title is a series, a
//! chapter one file, and the chapter's key is the file's path: files are read where they are, never
//! copied, moved or deleted. The core reads archives; the platform draws PDF pages.

use super::{Source, SourceManifest};
use crate::db::Db;
use crate::{
    Chapter, CoreError, Filter, FilterValue, ImageRequest, Listing, MangaDetails, MangaPage, Page,
    SourceContentRating, Viewer,
};
use quick_xml::events::Event;
use std::collections::HashMap;
use std::io::{Read, Seek};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

pub const ID: &str = "comicly.files";
pub const NAME: &str = "Your files";
/// A page in an archive, for `own_page`; one in a PDF, for the platform. Both: the path, `?page=n`.
const ARCHIVE: &str = "comicly-file:///";
const PDF: &str = "comicly-pdf:///";
const PICTURES: [&str; 7] = ["jpg", "jpeg", "png", "webp", "gif", "avif", "bmp"];
/// More text than this for each picture: a novel with illustrations.
const TEXT_PER_PICTURE: usize = 400;

/// Counts a PDF's pages; the platform knows PDFs.
#[uniffi::export(with_foreign)]
pub trait PdfReader: Send + Sync {
    /// 0 when it can't be opened (damaged, or it needs a password).
    fn page_count(&self, path: String) -> u32;
}

pub type SharedPdf = Arc<Mutex<Option<Arc<dyn PdfReader>>>>;

fn problem(text: impl Into<String>) -> CoreError {
    CoreError::File(text.into())
}

fn gone(path: &Path) -> CoreError {
    problem(format!(
        "The file isn't there any more: {}. If you moved it, add it again from its new place",
        path.display()
    ))
}

fn extension(path: &Path) -> String {
    path.extension()
        .map(|e| e.to_string_lossy().to_lowercase())
        .unwrap_or_default()
}

pub fn supported(path: &Path) -> bool {
    matches!(extension(path).as_str(), "cbz" | "zip" | "epub" | "pdf")
}

/// What a file is, from its name and, better, from what it says about itself.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Book {
    pub series: String,
    pub title: Option<String>,
    pub number: Option<f32>,
    pub volume: Option<f32>,
    pub authors: Vec<String>,
    pub description: Option<String>,
    pub tags: Vec<String>,
    pub viewer: Viewer,
    pub pages: u32,
}

// ---- names ---------------------------------------------------------------------------------------

/// "Ashen Crown v02 (2019) [Group]" → the series, and volume 2.
pub fn from_name(path: &Path) -> Book {
    let stem = path
        .file_stem()
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default();
    let mut plain = String::new();
    let mut depth = 0;
    for c in stem.chars() {
        match c {
            '(' | '[' | '{' => depth += 1,
            ')' | ']' | '}' => depth = (depth - 1).max(0),
            _ if depth > 0 => {}
            '_' => plain.push(' '),
            _ => plain.push(c),
        }
    }
    let words: Vec<&str> = plain.split_whitespace().collect();
    let (mut number, mut volume) = (None, None);
    // Where the name ends and the counting starts.
    let mut end = words.len();
    let mut i = 0;
    while i < words.len() {
        let (kind, value, used) = count_at(&words[i..]);
        match kind {
            Some(true) if volume.is_none() => volume = value,
            Some(false) if number.is_none() => number = value,
            _ => {
                i += 1;
                continue;
            }
        }
        end = end.min(i);
        i += used;
    }
    // "Ashen Crown 03": a bare number at the end counts too, unless it is all there is.
    if number.is_none() && volume.is_none() && words.len() > 1 {
        if let Some(n) = words
            .last()
            .and_then(|w| w.trim_start_matches('#').parse::<f32>().ok())
            .filter(|n| *n < 1900.0)
        {
            number = Some(n);
            end = words.len() - 1;
        }
    }
    let tidy = |s: String| {
        s.trim_matches(|c: char| c.is_whitespace() || matches!(c, '-' | '–' | ',' | '.' | ':'))
            .to_string()
    };
    let series = tidy(words[..end].join(" "));
    Book {
        series: if series.is_empty() {
            stem.trim().to_string()
        } else {
            series
        },
        number,
        volume,
        ..Book::default()
    }
}

/// A volume (true) or chapter (false) mark at the start of these words, its number and how many words it takes.
fn count_at(words: &[&str]) -> (Option<bool>, Option<f32>, usize) {
    let word = words[0]
        .trim_matches(|c| matches!(c, ',' | '-'))
        .to_lowercase();
    for (mark, volume) in [
        ("volume", true),
        ("vol.", true),
        ("vol", true),
        ("v", true),
        ("t", true),
        ("chapter", false),
        ("chap", false),
        ("ch.", false),
        ("ch", false),
        ("c", false),
        ("issue", false),
        ("ep.", false),
        ("ep", false),
        ("#", false),
    ] {
        let Some(rest) = word.strip_prefix(mark) else {
            continue;
        };
        // "v2-3", "c012": the first number counts.
        let first = |s: &str| {
            s.split(['-', '–'])
                .next()
                .and_then(|n| n.parse::<f32>().ok())
                .filter(|n| n.is_finite())
        };
        if let Some(n) = first(rest) {
            return (Some(volume), Some(n), 1);
        }
        if rest.is_empty() && mark.len() > 1 {
            if let Some(n) = words.get(1).and_then(|w| first(w.trim_matches(','))) {
                return (Some(volume), Some(n), 2);
            }
        }
    }
    (None, None, 1)
}

/// "page 2" before "page 10".
pub fn natural(a: &str, b: &str) -> std::cmp::Ordering {
    let (mut x, mut y) = (a.chars().peekable(), b.chars().peekable());
    loop {
        match (x.peek().copied(), y.peek().copied()) {
            (None, None) => return a.cmp(b),
            (None, _) => return std::cmp::Ordering::Less,
            (_, None) => return std::cmp::Ordering::Greater,
            (Some(p), Some(q)) if p.is_ascii_digit() && q.is_ascii_digit() => {
                let number = |it: &mut std::iter::Peekable<std::str::Chars>| {
                    let mut n = 0u128;
                    while let Some(d) = it.peek().and_then(|c| c.to_digit(10)) {
                        n = n.saturating_mul(10).saturating_add(d as u128);
                        it.next();
                    }
                    n
                };
                let order = number(&mut x).cmp(&number(&mut y));
                if order.is_ne() {
                    return order;
                }
            }
            (Some(p), Some(q)) => {
                let order = p.to_lowercase().cmp(q.to_lowercase());
                if order.is_ne() {
                    return order;
                }
                x.next();
                y.next();
            }
        }
    }
}

// ---- archives ------------------------------------------------------------------------------------

type Zip = zip::ZipArchive<std::io::BufReader<std::fs::File>>;

fn open(path: &Path) -> Result<Zip, CoreError> {
    let file = std::fs::File::open(path).map_err(|e| match e.kind() {
        std::io::ErrorKind::NotFound => gone(path),
        _ => problem(format!("{} can't be opened: {e}", path.display())),
    })?;
    let mut file = std::io::BufReader::new(file);
    let mut start = [0u8; 4];
    let _ = file.read(&mut start);
    let _ = file.rewind();
    if &start == b"Rar!" {
        return Err(problem(
            "It's a RAR archive (CBR), which Comicly can't read yet",
        ));
    }
    zip::ZipArchive::new(file).map_err(|_| problem("The file is damaged or not a ZIP archive"))
}

fn read(zip: &mut Zip, name: &str) -> Result<Vec<u8>, CoreError> {
    let mut entry = zip.by_name(name).map_err(|e| match e {
        zip::result::ZipError::UnsupportedArchive(_) => {
            problem("The archive is protected or packed in a way Comicly can't read")
        }
        _ => problem("The file is damaged: a page is missing"),
    })?;
    let mut bytes = Vec::with_capacity(entry.size().min(64 << 20) as usize);
    entry
        .read_to_end(&mut bytes)
        .map_err(|_| problem("The file is damaged: a page can't be unpacked"))?;
    Ok(bytes)
}

fn is_picture(name: &str) -> bool {
    let file = name.rsplit('/').next().unwrap_or(name);
    !file.starts_with('.')
        && !name.contains("__MACOSX/")
        && PICTURES.contains(&extension(Path::new(file)).as_str())
}

/// The pictures of an archive in reading order.
fn pictures(path: &Path, zip: &mut Zip) -> Result<Vec<String>, CoreError> {
    if extension(path) == "epub" {
        return Ok(epub(zip)?.0);
    }
    let mut names: Vec<String> = zip
        .file_names()
        .filter(|n| is_picture(n))
        .map(String::from)
        .collect();
    names.sort_by(|a, b| natural(a, b));
    Ok(names)
}

/// One element: its name without a prefix, its attributes without theirs, and the text right after it.
struct Element {
    name: String,
    attributes: HashMap<String, String>,
    text: String,
}

fn elements(xml: &[u8]) -> Vec<Element> {
    let text = match xml {
        [0xFF, 0xFE, rest @ ..] => utf16(rest, u16::from_le_bytes),
        [0xFE, 0xFF, rest @ ..] => utf16(rest, u16::from_be_bytes),
        [0xEF, 0xBB, 0xBF, rest @ ..] => String::from_utf8_lossy(rest).into_owned(),
        _ => String::from_utf8_lossy(xml).into_owned(),
    };
    let mut reader = quick_xml::Reader::from_str(&text);
    reader.config_mut().check_end_names = false;
    let mut found: Vec<Element> = Vec::new();
    loop {
        let more = match reader.read_event() {
            Ok(Event::Start(e)) | Ok(Event::Empty(e)) => {
                found.push(Element {
                    name: e.local_name().as_ref().to_string(),
                    attributes: e
                        .attributes()
                        .with_checks(false)
                        .flatten()
                        .map(|a| {
                            let value = quick_xml::escape::unescape(&a.value)
                                .map(|v| v.into_owned())
                                .unwrap_or_else(|_| a.value.to_string());
                            (a.key.local_name().as_ref().to_string(), value)
                        })
                        .collect(),
                    text: String::new(),
                });
                continue;
            }
            Ok(Event::Text(t)) => t.to_string(),
            Ok(Event::CData(t)) => t.to_string(),
            Ok(Event::GeneralRef(r)) => match r.as_ref() {
                "amp" => "&",
                "lt" => "<",
                "gt" => ">",
                "quot" => "\"",
                "apos" => "'",
                _ => " ",
            }
            .to_string(),
            Ok(Event::Eof) | Err(_) => return found,
            _ => continue,
        };
        if let Some(last) = found.last_mut() {
            last.text += &more;
        }
    }
}

fn utf16(bytes: &[u8], unit: fn([u8; 2]) -> u16) -> String {
    char::decode_utf16(bytes.chunks_exact(2).map(|c| unit([c[0], c[1]])))
        .map(|c| c.unwrap_or(' '))
        .collect()
}

fn percent_decode(s: &str) -> String {
    let b = s.as_bytes();
    let mut out = Vec::with_capacity(b.len());
    let mut i = 0;
    while i < b.len() {
        let hex = (b[i] == b'%')
            .then(|| s.get(i + 1..i + 3))
            .flatten()
            .and_then(|h| u8::from_str_radix(h, 16).ok());
        out.push(hex.unwrap_or(b[i]));
        i += if hex.is_some() { 3 } else { 1 };
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// "text/p1.xhtml" + "../images/1.jpg" → "images/1.jpg".
fn beside(document: &str, link: &str) -> String {
    let link = percent_decode(link.split('#').next().unwrap_or(link));
    let mut parts: Vec<&str> = document.split('/').collect();
    parts.pop();
    for p in link.split('/') {
        match p {
            ".." => {
                parts.pop();
            }
            "." | "" => {}
            p => parts.push(p),
        }
    }
    parts.join("/")
}

/// An EPUB's pictures in the order of its pages, and what it says about itself.
fn epub(zip: &mut Zip) -> Result<(Vec<String>, Book), CoreError> {
    let container = read(zip, "META-INF/container.xml")
        .map_err(|_| problem("The file is damaged or not an EPUB"))?;
    let package = elements(&container)
        .into_iter()
        .find(|e| e.name == "rootfile")
        .and_then(|e| e.attributes.get("full-path").cloned())
        .ok_or_else(|| problem("The file is damaged or not an EPUB"))?;
    let parts = elements(&read(zip, &package)?);
    let attribute = |e: &Element, k: &str| e.attributes.get(k).cloned().unwrap_or_default();
    let mut book = Book::default();
    let mut items: HashMap<String, String> = HashMap::new();
    let mut spine = Vec::new();
    let mut fixed = false;
    for e in &parts {
        let text = e.text.trim();
        match e.name.as_str() {
            "title" if book.series.is_empty() => book.series = text.into(),
            "creator" if !text.is_empty() => book.authors.push(text.into()),
            "description" if !text.is_empty() => book.description = Some(text.into()),
            "subject" if !text.is_empty() => book.tags.push(text.into()),
            "meta" => {
                match (
                    attribute(e, "name").as_str(),
                    attribute(e, "property").as_str(),
                ) {
                    ("calibre:series", _) => book.series = attribute(e, "content"),
                    ("calibre:series_index", _) => {
                        book.volume = attribute(e, "content").parse().ok()
                    }
                    (_, "belongs-to-collection") if !text.is_empty() => book.series = text.into(),
                    (_, "group-position") => book.volume = text.parse().ok(),
                    (_, "rendition:layout") => fixed = text == "pre-paginated",
                    ("fixed-layout", _) => fixed = attribute(e, "content") == "true",
                    _ => {}
                }
            }
            "item" => {
                items.insert(attribute(e, "id"), beside(&package, &attribute(e, "href")));
            }
            "spine" if attribute(e, "page-progression-direction") == "rtl" => {
                book.viewer = Viewer::RightToLeft
            }
            "itemref" => spine.push(attribute(e, "idref")),
            _ => {}
        }
    }
    let (mut found, mut letters) = (Vec::<String>::new(), 0);
    for document in spine.iter().filter_map(|id| items.get(id)) {
        if is_picture(document) {
            found.push(document.clone());
            continue;
        }
        let Ok(bytes) = read(zip, document) else {
            continue;
        };
        for e in elements(&bytes) {
            if !matches!(e.name.as_str(), "style" | "script" | "title") {
                letters += e.text.trim().chars().count();
            }
            let link = match e.name.as_str() {
                "img" => e.attributes.get("src"),
                "image" => e.attributes.get("href"),
                _ => None,
            };
            if let Some(picture) = link.map(|l| beside(document, l)).filter(|p| is_picture(p)) {
                // A cover page often shows the first page's picture again.
                if found.last() != Some(&picture) {
                    found.push(picture);
                }
            }
        }
    }
    if found.is_empty() || (!fixed && letters > found.len() * TEXT_PER_PICTURE) {
        return Err(problem(
            "This book is text. Comicly reads books made of pictures",
        ));
    }
    Ok((found, book))
}

/// ComicInfo.xml, which most comic tools put into a CBZ.
fn comic_info(xml: &[u8], book: &mut Book) {
    let list = |s: &str| -> Vec<String> {
        s.split(',')
            .map(|p| p.trim().to_string())
            .filter(|p| !p.is_empty())
            .collect()
    };
    for e in elements(xml) {
        let text = e.text.trim();
        if text.is_empty() {
            continue;
        }
        match e.name.as_str() {
            "Series" => book.series = text.into(),
            "Title" => book.title = Some(text.into()),
            "Number" => book.number = text.parse().ok().or(book.number),
            // Some tools write the year a series began here.
            "Volume" => {
                book.volume = text.parse().ok().filter(|v| *v < 1900.0).or(book.volume);
            }
            "Writer" | "Penciller" => {
                for name in list(text) {
                    if !book.authors.contains(&name) {
                        book.authors.push(name);
                    }
                }
            }
            "Summary" => book.description = Some(text.into()),
            "Genre" => book.tags = list(text),
            "Manga" if text == "YesAndRightToLeft" => book.viewer = Viewer::RightToLeft,
            "Manga" if text == "No" => book.viewer = Viewer::LeftToRight,
            _ => {}
        }
    }
}

/// Looks into a file: what it is and how many pages it has, or why it can't be read.
pub fn inspect(path: &Path, pdf: &SharedPdf) -> Result<Book, CoreError> {
    let mut book = from_name(path);
    if extension(path) == "pdf" {
        if !path.exists() {
            return Err(gone(path));
        }
        let reader = pdf.lock().unwrap().clone();
        book.pages = reader
            .map(|r| r.page_count(path.to_string_lossy().into_owned()))
            .unwrap_or(0);
        return if book.pages == 0 {
            Err(problem("The PDF is damaged or needs a password"))
        } else {
            Ok(book)
        };
    }
    let mut zip = open(path)?;
    if extension(path) == "epub" {
        let (found, said) = epub(&mut zip)?;
        let named = std::mem::take(&mut book);
        book = Book {
            // The name of the file knows the number when the book doesn't say it.
            series: if said.volume.is_none() && (named.number.is_some() || named.volume.is_some()) {
                named.series
            } else if said.series.is_empty() {
                named.series
            } else {
                said.series.clone()
            },
            number: named.number,
            volume: said.volume.or(named.volume),
            pages: found.len() as u32,
            ..said
        };
        return Ok(book);
    }
    let found = pictures(path, &mut zip)?;
    if found.is_empty() {
        return Err(problem("There are no pictures in it"));
    }
    book.pages = found.len() as u32;
    let info = zip
        .file_names()
        .find(|n| n.rsplit('/').next() == Some("ComicInfo.xml"))
        .map(String::from);
    if let Some(bytes) = info.and_then(|n| read(&mut zip, &n).ok()) {
        comic_info(&bytes, &mut book);
    }
    Ok(book)
}

// ---- pages ---------------------------------------------------------------------------------------

pub fn page_url(path: &Path, page: u32) -> String {
    let scheme = if extension(path) == "pdf" {
        PDF
    } else {
        ARCHIVE
    };
    let mut url = String::from(scheme);
    for b in path.to_string_lossy().bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~' | b'/') {
            url.push(b as char);
        } else {
            url += &format!("%{b:02X}");
        }
    }
    format!("{url}?page={page}")
}

/// One page of an archive: the bytes of its picture.
pub fn page(url: &str) -> Result<Vec<u8>, CoreError> {
    let (path, page) = url
        .strip_prefix(ARCHIVE)
        .and_then(|u| u.rsplit_once("?page="))
        .ok_or_else(|| problem("Not a page of a file"))?;
    let path = PathBuf::from(percent_decode(path));
    let mut zip = open(&path)?;
    let names = pictures(&path, &mut zip)?;
    let name = page
        .parse::<usize>()
        .ok()
        .and_then(|p| names.get(p))
        .ok_or_else(|| problem("The file has changed: this page is gone"))?;
    read(&mut zip, name)
}

/// A file as a chapter; its name stands in where it has no number.
pub fn chapter(path: &Path, book: &Book) -> Chapter {
    let name = path
        .file_stem()
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default();
    Chapter {
        key: path.to_string_lossy().into_owned(),
        title: book
            .title
            .clone()
            .filter(|t| *t != book.series)
            .or((book.number.is_none() && book.volume.is_none()).then_some(name)),
        number: book.number,
        volume: book.volume,
        date_uploaded: std::fs::metadata(path)
            .and_then(|m| m.modified())
            .ok()
            .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
            .map(|d| d.as_secs() as i64),
        scanlators: Vec::new(),
        lang: None,
        url: None,
        thumbnail: None,
        locked: false,
    }
}

/// Newest first, as sources list them: by volume, number and name.
pub fn sort(chapters: &mut [Chapter]) {
    let name = |c: &Chapter| {
        Path::new(&c.key)
            .file_name()
            .map(|n| n.to_string_lossy().into_owned())
            .unwrap_or_default()
    };
    // With numbers all over, volumes only label them; without, they are the order.
    let numbered = chapters.iter().all(|c| c.number.is_some());
    chapters.sort_by(|a, b| {
        let by =
            |f: fn(&Chapter) -> Option<f32>| f(b).unwrap_or(-1.0).total_cmp(&f(a).unwrap_or(-1.0));
        let (volume, number) = (by(|c| c.volume), by(|c| c.number));
        if numbered {
            number.then(volume)
        } else {
            volume.then(number)
        }
        .then_with(|| natural(&name(b), &name(a)))
    });
}

pub struct FilesSource {
    manifest: SourceManifest,
    db: Arc<Mutex<Db>>,
    pdf: SharedPdf,
}

impl FilesSource {
    pub fn new(db: Arc<Mutex<Db>>, pdf: SharedPdf) -> Self {
        Self {
            manifest: SourceManifest {
                id: ID.into(),
                name: NAME.into(),
                version: 1,
                languages: Vec::new(),
                content_rating: SourceContentRating::Safe,
                base_url: None,
            },
            db,
            pdf,
        }
    }
}

impl Source for FilesSource {
    fn manifest(&self) -> &SourceManifest {
        &self.manifest
    }

    fn listings(&self) -> Result<Vec<Listing>, CoreError> {
        Ok(Vec::new())
    }

    fn filters(&self) -> Result<Vec<Filter>, CoreError> {
        Ok(Vec::new())
    }

    fn search(&self, _: Option<&str>, _: u32, _: &[FilterValue]) -> Result<MangaPage, CoreError> {
        Ok(MangaPage {
            items: Vec::new(),
            has_next: false,
        })
    }

    fn listing(&self, _: &Listing, _: u32) -> Result<MangaPage, CoreError> {
        self.search(None, 1, &[])
    }

    fn manga(
        &self,
        known: &MangaDetails,
        details: bool,
        _: bool,
    ) -> Result<(MangaDetails, Option<Vec<Chapter>>), CoreError> {
        let chapters = {
            let db = self.db.lock().unwrap();
            let id = db
                .title_id(ID, &known.key)?
                .ok_or(CoreError::TitleNotFound)?;
            db.stored_chapters(id)?
        };
        let mut manga = known.clone();
        // The first file that can be read says who made it.
        if details {
            if let Some(book) = chapters
                .iter()
                .rev()
                .take(3)
                .find_map(|c| inspect(Path::new(&c.key), &self.pdf).ok())
            {
                manga.authors = book.authors;
                manga.description = book.description;
                manga.tags = book.tags;
                manga.viewer = book.viewer;
            }
        }
        Ok((manga, Some(chapters)))
    }

    fn image_request(&self, url: &str) -> Result<ImageRequest, CoreError> {
        Ok(ImageRequest {
            url: url.into(),
            headers: HashMap::new(),
        })
    }

    fn pages(&self, _: &MangaDetails, chapter: &Chapter) -> Result<Vec<Page>, CoreError> {
        let path = Path::new(&chapter.key);
        let book = inspect(path, &self.pdf)?;
        Ok((0..book.pages)
            .map(|index| Page {
                index,
                url: Some(page_url(path, index)),
                text: None,
                headers: HashMap::new(),
                thumbnail: None,
                description: None,
            })
            .collect())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_tell_series_and_number() {
        let b = |n: &str| {
            let b = from_name(Path::new(n));
            (b.series, b.volume, b.number)
        };
        let is = |s: &str, v: Option<f32>, n: Option<f32>| (s.to_string(), v, n);
        assert_eq!(
            b("Ashen Crown v02 (2019) [Group].cbz"),
            is("Ashen Crown", Some(2.0), None)
        );
        assert_eq!(
            b("Ashen Crown - Vol. 3 Ch. 12.5.cbz"),
            is("Ashen Crown", Some(3.0), Some(12.5))
        );
        assert_eq!(
            b("Ashen_Crown_c007.zip"),
            is("Ashen Crown", None, Some(7.0))
        );
        assert_eq!(
            b("Ashen Crown Chapter 9 - The Fall.cbz"),
            is("Ashen Crown", None, Some(9.0))
        );
        assert_eq!(
            b("Night Hero #014 (2021).cbz"),
            is("Night Hero", None, Some(14.0))
        );
        assert_eq!(
            b("Night Hero 2099 03.cbz"),
            is("Night Hero 2099", None, Some(3.0))
        );
        assert_eq!(b("Night Hero 1984.pdf"), is("Night Hero 1984", None, None));
        // Words that only begin like a mark, and a name that is a number.
        assert_eq!(b("Vagrant Cats.epub"), is("Vagrant Cats", None, None));
        assert_eq!(b("1984.pdf"), is("1984", None, None));
        assert_eq!(b("[Group] v01.cbz").0, "[Group] v01");
    }

    #[test]
    fn pages_are_in_the_order_people_count() {
        let mut v = vec![
            "p10.jpg", "p2.jpg", "P1.jpg", "a/2.jpg", "a/10.jpg", "p02b.jpg",
        ];
        v.sort_by(|a, b| natural(a, b));
        assert_eq!(
            v,
            ["a/2.jpg", "a/10.jpg", "P1.jpg", "p2.jpg", "p02b.jpg", "p10.jpg"]
        );
    }

    #[test]
    fn urls_survive_any_path() {
        let path = Path::new("C:\\Çizgi roman\\100% #1 & more?.cbz");
        let url = page_url(path, 3);
        assert!(url::Url::parse(&url).is_ok(), "{url}");
        let (p, n) = url
            .strip_prefix(ARCHIVE)
            .unwrap()
            .rsplit_once("?page=")
            .unwrap();
        assert_eq!(
            (percent_decode(p).as_str(), n),
            (path.to_str().unwrap(), "3")
        );
        assert!(page_url(Path::new("a.PDF"), 0).starts_with(PDF));
        assert_eq!(
            beside("OEBPS/text/1.xhtml", "../img/a%20b.jpg#x"),
            "OEBPS/img/a b.jpg"
        );
    }
}
