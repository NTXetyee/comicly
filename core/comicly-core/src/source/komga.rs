//! Komga servers: the reader's own comics on a computer or NAS, over Komga's REST API (looked at with 1.30.3). Each library of
//! a server is a source: a series is a title, a book a chapter. Adding servers, their sign-ins and telling them what
//! was read is in `servers.rs`.
//!
//! Comicly for Windows is to answer like a Komga too, without knowing totals or page counts beforehand: nothing here relies
//! on them.

use super::{files, Source, SourceManifest};
use crate::{
    Chapter, ContentRating, CoreError, Filter, FilterValue, ImageRequest, Listing, ListingKind,
    MangaDetails, MangaPage, MangaStatus, MangaSummary, Page, SourceContentRating, Viewer,
};
use reqwest::blocking::{Client, RequestBuilder};
use reqwest::{Method, StatusCode};
use serde::de::DeserializeOwned;
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

/// A library's source id. Library ids are random and the server's own, so it is the same source on every device and
/// after the server got another address.
pub const PREFIX: &str = "komga.";
const PAGE: usize = 50;
const BOOKS: usize = 500;
/// Pictures every platform can show. Others the server turns into JPEG.
const SHOWN: [&str; 6] = [
    "image/jpeg",
    "image/png",
    "image/webp",
    "image/gif",
    "image/avif",
    "image/bmp",
];

pub fn source_id(library: &str) -> String {
    format!("{PREFIX}{library}")
}

/// What signs in, as the app keeps it: `key:…` or `basic:…`. Only in memory here.
pub type Secrets = Arc<Mutex<HashMap<String, String>>>;

pub fn basic(user: &str, password: &str) -> String {
    format!("basic:{}", base64(format!("{user}:{password}").as_bytes()))
}

pub fn api_key(key: &str) -> String {
    format!("key:{key}")
}

fn base64(bytes: &[u8]) -> String {
    const ABC: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    bytes
        .chunks(3)
        .flat_map(|c| {
            let n = c.iter().fold(0u32, |n, b| n << 8 | *b as u32) << (8 * (3 - c.len()));
            (0..4).map(move |i| {
                if i > c.len() {
                    '='
                } else {
                    ABC[(n >> (18 - 6 * i)) as usize & 63] as char
                }
            })
        })
        .collect()
}

// ---- the server ----------------------------------------------------------------------------------

/// Without the shared cookies: Komga's session cookie would sign in where a changed password no longer does. And it
/// follows no redirect to another host, which would be handed the sign-in.
fn client() -> &'static Client {
    static CLIENT: OnceLock<Client> = OnceLock::new();
    CLIENT.get_or_init(|| {
        let same_host = reqwest::redirect::Policy::custom(|a| {
            let from = a.previous().last().and_then(|u| u.host_str());
            if a.previous().len() < 5 && from == a.url().host_str() {
                a.follow()
            } else {
                a.stop()
            }
        });
        Client::builder()
            .user_agent(crate::http::APP_USER_AGENT)
            .redirect(same_host)
            .connect_timeout(Duration::from_secs(10))
            .timeout(Duration::from_secs(60))
            .build()
            .expect("HTTP client")
    })
}

fn say(text: impl Into<String>) -> CoreError {
    CoreError::Server(text.into())
}

/// An address as people type it, without the slash at the end. Without `http` or `https`, addresses at home get http (a
/// Komga there has no certificate) and all others https, so that a sign-in never crosses the internet in the clear unasked.
pub fn address(typed: &str) -> Result<String, CoreError> {
    let typed = typed.trim();
    let whole = if typed.contains("://") {
        typed.to_string()
    } else {
        let host = url::Url::parse(&format!("http://{typed}"))
            .ok()
            .and_then(|u| u.host().map(|h| at_home(&h)));
        format!(
            "http{}://{typed}",
            if host == Some(true) { "" } else { "s" }
        )
    };
    let wrong = || say("That isn't an address. It looks like http://192.168.1.10:25600");
    let mut url = url::Url::parse(&whole).map_err(|_| wrong())?;
    if !matches!(url.scheme(), "http" | "https") || url.host_str().is_none_or(str::is_empty) {
        return Err(wrong());
    }
    url.set_query(None);
    url.set_fragment(None);
    let _ = url.set_username("");
    let _ = url.set_password(None);
    Ok(url.as_str().trim_end_matches('/').to_string())
}

fn at_home(host: &url::Host<&str>) -> bool {
    match host {
        url::Host::Domain(name) => {
            !name.contains('.')
                || [".local", ".lan", ".home", ".home.arpa", ".internal"]
                    .iter()
                    .any(|end| name.ends_with(end))
        }
        url::Host::Ipv4(ip) => ip.is_private() || ip.is_loopback() || ip.is_link_local(),
        url::Host::Ipv6(ip) => {
            ip.is_loopback()
                || (ip.segments()[0] & 0xfe00) == 0xfc00
                || (ip.segments()[0] & 0xffc0) == 0xfe80
        }
    }
}

/// One server, signed in.
#[derive(Clone)]
pub struct Server {
    /// Its address, without a slash at the end.
    pub url: String,
    pub secret: String,
}

#[derive(Deserialize)]
pub struct Library {
    pub id: String,
    pub name: String,
}

/// A book somebody has begun: the page (from 1), and whether it is read.
#[derive(Debug, Clone, PartialEq)]
pub struct Place {
    pub book: String,
    pub page: u32,
    pub pages: u32,
    pub read: bool,
}

impl Server {
    fn header(&self) -> Option<(&'static str, String)> {
        match self.secret.split_once(':')? {
            ("key", key) => Some(("X-API-Key", key.to_string())),
            ("basic", both) => Some(("Authorization", format!("Basic {both}"))),
            _ => None,
        }
    }

    fn request(&self, method: Method, path: &str) -> RequestBuilder {
        let mut r = client().request(method, format!("{}/api/{path}", self.url));
        if let Some((name, value)) = self.header() {
            r = r.header(name, value);
        }
        r
    }

    fn send(&self, r: RequestBuilder) -> Result<Vec<u8>, CoreError> {
        let answer = r.send().map_err(unreachable)?;
        let status = answer.status();
        let body = answer.bytes().map_err(unreachable)?.to_vec();
        if status.is_success() {
            return Ok(body);
        }
        let said = serde_json::from_slice::<Value>(&body)
            .ok()
            .and_then(|v| v["message"].as_str().map(str::trim).map(String::from))
            .filter(|m| !m.is_empty());
        Err(match status {
            StatusCode::UNAUTHORIZED => CoreError::ServerSignedOut(self.url.clone()),
            StatusCode::FORBIDDEN => say("The server doesn't allow this account to read here"),
            StatusCode::NOT_FOUND => say("It isn't on the server any more"),
            _ => match said {
                Some(said) => say(format!("The server says: {said}")),
                None => say(format!(
                    "The server answered with error {}",
                    status.as_u16()
                )),
            },
        })
    }

    fn read<T: DeserializeOwned>(&self, r: RequestBuilder) -> Result<T, CoreError> {
        serde_json::from_slice(&self.send(r)?)
            .map_err(|_| say("The server's answer can't be read. Is it a Komga, and up to date?"))
    }

    fn get<T: DeserializeOwned>(&self, path: &str) -> Result<T, CoreError> {
        self.read(self.request(Method::GET, path))
    }

    fn list<T: DeserializeOwned>(&self, path: &str, what: Value) -> Result<List<T>, CoreError> {
        let r = self
            .request(Method::POST, path)
            .header("Content-Type", "application/json")
            .body(what.to_string());
        self.read(r)
    }

    /// The libraries this sign-in can read. The first call to a new server: what fails says what is wrong.
    pub fn libraries(&self) -> Result<Vec<Library>, CoreError> {
        let none = || say("There is no Komga at this address. Check the address and the port");
        let me: Value = self.get("v2/users/me").map_err(|e| match e {
            CoreError::ServerSignedOut(_) => say("The server doesn't accept this sign-in"),
            CoreError::Server(t)
                if t.starts_with("There")
                    || t.contains("can't be reached")
                    || t.contains("certificate") =>
            {
                say(t)
            }
            _ => none(),
        })?;
        if me["id"].as_str().is_none() {
            return Err(none());
        }
        self.get("v1/libraries")
    }

    /// Tells the server the page (from 1) a book is open at, or that it is read.
    pub fn set_place(&self, book: &str, page: u32, read: bool) -> Result<(), CoreError> {
        let what = if read {
            json!({ "completed": true })
        } else {
            json!({ "page": page, "completed": false })
        };
        let r = self
            .request(
                Method::PATCH,
                &format!("v1/books/{}/read-progress", part(book)),
            )
            .header("Content-Type", "application/json")
            .body(what.to_string());
        self.send(r).map(|_| ())
    }

    pub fn forget_place(&self, book: &str) -> Result<(), CoreError> {
        self.send(self.request(
            Method::DELETE,
            &format!("v1/books/{}/read-progress", part(book)),
        ))
        .map(|_| ())
    }
}

/// An id in an address. They come from the server, so they aren't trusted to be harmless there.
fn part(id: &str) -> String {
    url::form_urlencoded::byte_serialize(id.as_bytes()).collect()
}

fn unreachable(e: reqwest::Error) -> CoreError {
    let mut text = String::new();
    let mut cause: Option<&dyn std::error::Error> = Some(&e);
    while let Some(c) = cause {
        text.push_str(&c.to_string().to_lowercase());
        cause = c.source();
    }
    if text.contains("certificate") {
        say("The server's certificate isn't trusted. Certificates you made yourself don't work here; at home you can use the http address instead")
    } else {
        say("The server can't be reached. Is it on, and is this device on the same network?")
    }
}

// ---- its answers ---------------------------------------------------------------------------------

#[derive(Deserialize)]
struct List<T> {
    content: Vec<T>,
    last: Option<bool>,
}

impl<T> List<T> {
    fn goes_on(&self, size: usize) -> bool {
        !self.content.is_empty() && !self.last.unwrap_or(self.content.len() < size)
    }
}

#[derive(Deserialize)]
struct Series {
    id: String,
    #[serde(default)]
    name: String,
    #[serde(default)]
    metadata: SeriesAbout,
    #[serde(default, rename = "booksMetadata")]
    books: BooksAbout,
}

#[derive(Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct SeriesAbout {
    title: String,
    summary: String,
    status: String,
    reading_direction: Option<String>,
    age_rating: Option<i64>,
    language: String,
    genres: Vec<String>,
    tags: Vec<String>,
}

#[derive(Default, Deserialize)]
#[serde(default)]
struct BooksAbout {
    authors: Vec<Author>,
    summary: String,
}

#[derive(Deserialize)]
struct Author {
    name: String,
    #[serde(default)]
    role: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Book {
    id: String,
    #[serde(default)]
    name: String,
    created: Option<String>,
    #[serde(default)]
    metadata: BookAbout,
    #[serde(default)]
    media: Media,
    read_progress: Option<Progress>,
}

#[derive(Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct BookAbout {
    title: String,
    number_sort: Option<f32>,
    release_date: Option<String>,
}

#[derive(Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct Media {
    pages_count: u32,
}

#[derive(Deserialize)]
struct Progress {
    #[serde(default)]
    page: u32,
    #[serde(default)]
    completed: bool,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Sheet {
    number: u32,
    #[serde(default)]
    media_type: String,
}

fn filled(text: &str) -> Option<String> {
    Some(text.trim())
        .filter(|t| !t.is_empty())
        .map(String::from)
}

impl Series {
    fn title(&self) -> String {
        filled(&self.metadata.title).unwrap_or_else(|| self.name.clone())
    }
}

impl Book {
    fn chapter(&self, server: &str, lang: Option<&str>) -> Chapter {
        let named = files::from_name(std::path::Path::new(&format!("{}.cbz", self.name)));
        // A volume is only known from its name: to Komga every book has just a number.
        let volume = named.volume;
        let number = if volume.is_some() && named.number.is_none() {
            None
        } else {
            self.metadata.number_sort.or(named.number)
        };
        Chapter {
            key: self.id.clone(),
            // Without a title of its own, Komga gives the file's name, which says the series and number once more.
            title: filled(&self.metadata.title)
                .filter(|t| *t != self.name || (number.is_none() && volume.is_none())),
            number,
            volume,
            date_uploaded: self
                .metadata
                .release_date
                .as_deref()
                .or(self.created.as_deref())
                .and_then(seconds),
            scanlators: Vec::new(),
            lang: lang.map(String::from),
            url: Some(format!("{server}/book/{}", part(&self.id))),
            thumbnail: None,
            locked: false,
        }
    }
}

/// "2027-01-02" or "2027-01-02T18:38:10Z" in Unix seconds.
fn seconds(date: &str) -> Option<i64> {
    let n = |range: std::ops::Range<usize>| date.get(range)?.parse::<i64>().ok();
    let (y, m, d) = (n(0..4)?, n(5..7)?, n(8..10)?);
    // Days since 1970 (Howard Hinnant's civil calendar).
    let (y, m2) = if m <= 2 { (y - 1, m + 9) } else { (y, m - 3) };
    let era = y.div_euclid(400);
    let of_era = y - era * 400;
    let days = era * 146_097 + of_era * 365 + of_era / 4 - of_era / 100 + (153 * m2 + 2) / 5 + d
        - 1
        - 719_468;
    Some(
        days * 86_400
            + n(11..13).unwrap_or(0) * 3600
            + n(14..16).unwrap_or(0) * 60
            + n(17..19).unwrap_or(0),
    )
}

// ---- a library as a source -----------------------------------------------------------------------

pub struct KomgaSource {
    manifest: SourceManifest,
    library: String,
    url: String,
    secrets: Secrets,
    /// What the server said about reading with a series' books, until the core asks for it.
    places: Mutex<HashMap<String, Vec<Place>>>,
}

pub fn manifest(library: &Library, url: &str) -> SourceManifest {
    SourceManifest {
        id: source_id(&library.id),
        name: library.name.clone(),
        version: 1,
        // A library says nothing about its language; its series do.
        languages: Vec::new(),
        content_rating: SourceContentRating::Safe,
        base_url: Some(url.to_string()),
    }
}

impl KomgaSource {
    pub fn new(manifest: SourceManifest, url: String, secrets: Secrets) -> Self {
        Self {
            library: manifest.id.trim_start_matches(PREFIX).to_string(),
            manifest,
            url,
            secrets,
            places: Mutex::default(),
        }
    }

    fn server(&self) -> Result<Server, CoreError> {
        let secret = self.secrets.lock().unwrap().get(&self.url).cloned();
        Ok(Server {
            url: self.url.clone(),
            secret: secret.ok_or_else(|| CoreError::ServerSignedOut(self.url.clone()))?,
        })
    }

    fn series(
        &self,
        query: Option<&str>,
        sort: Option<&str>,
        page: u32,
    ) -> Result<MangaPage, CoreError> {
        let mut what =
            json!({ "condition": { "libraryId": { "operator": "is", "value": self.library } } });
        if let Some(q) = query {
            what["fullTextSearch"] = json!(q);
        }
        let sort = sort.map(|s| format!("&sort={s}")).unwrap_or_default();
        let found: List<Series> = self.server()?.list(
            &format!("v1/series/list?page={}&size={PAGE}{sort}", page.max(1) - 1),
            what,
        )?;
        let has_next = found.goes_on(PAGE);
        Ok(MangaPage {
            items: found
                .content
                .iter()
                .map(|s| MangaSummary {
                    source_id: self.manifest.id.clone(),
                    key: s.id.clone(),
                    title: s.title(),
                    cover_url: Some(self.cover(&s.id)),
                    in_library: None,
                })
                .collect(),
            has_next,
        })
    }

    fn cover(&self, series: &str) -> String {
        format!("{}/api/v1/series/{}/thumbnail", self.url, part(series))
    }

    fn details(&self, s: Series) -> MangaDetails {
        let mut d = super::bare_manga(&self.manifest.id, &s.id);
        let people = |writes: bool| {
            let mut names: Vec<String> = Vec::new();
            for a in &s.books.authors {
                if (a.role.eq_ignore_ascii_case("writer")) == writes
                    && (writes
                        || matches!(
                            a.role.to_lowercase().as_str(),
                            "penciller" | "artist" | "illustrator"
                        ))
                    && !names.contains(&a.name)
                {
                    names.push(a.name.clone());
                }
            }
            names
        };
        d.title = s.title();
        d.authors = people(true);
        d.artists = people(false);
        d.description = filled(&s.metadata.summary).or_else(|| filled(&s.books.summary));
        d.tags = s
            .metadata
            .genres
            .iter()
            .chain(&s.metadata.tags)
            .cloned()
            .collect();
        d.status = match s.metadata.status.as_str() {
            "ONGOING" => MangaStatus::Ongoing,
            "ENDED" => MangaStatus::Completed,
            "ABANDONED" => MangaStatus::Cancelled,
            "HIATUS" => MangaStatus::Hiatus,
            _ => MangaStatus::Unknown,
        };
        d.content_rating = match s.metadata.age_rating {
            Some(18..) => ContentRating::Nsfw,
            _ => ContentRating::Unknown,
        };
        d.viewer = match s.metadata.reading_direction.as_deref() {
            Some("LEFT_TO_RIGHT") => Viewer::LeftToRight,
            Some("RIGHT_TO_LEFT") => Viewer::RightToLeft,
            Some("VERTICAL") => Viewer::Vertical,
            Some("WEBTOON") => Viewer::Webtoon,
            _ => Viewer::Unknown,
        };
        d.cover_url = Some(self.cover(&s.id));
        d.url = Some(format!("{}/series/{}", self.url, part(&s.id)));
        d
    }

    /// Every book of a series, the newest first as in other sources.
    fn books(&self, series: &str, lang: Option<&str>) -> Result<Vec<Chapter>, CoreError> {
        let server = self.server()?;
        let what = json!({ "condition": { "seriesId": { "operator": "is", "value": series } } });
        let mut books: Vec<Book> = Vec::new();
        for page in 0..100 {
            let path =
                format!("v1/books/list?page={page}&size={BOOKS}&sort=metadata.numberSort,asc");
            let some: List<Book> = server.list(&path, what.clone())?;
            let more = some.goes_on(BOOKS);
            books.extend(some.content);
            if !more {
                break;
            }
        }
        let places = books
            .iter()
            .filter_map(|b| {
                let p = b.read_progress.as_ref()?;
                Some(Place {
                    book: b.id.clone(),
                    page: p.page,
                    pages: b.media.pages_count,
                    read: p.completed,
                })
            })
            .collect();
        self.places
            .lock()
            .unwrap()
            .insert(series.to_string(), places);
        Ok(books
            .iter()
            .rev()
            .map(|b| b.chapter(&self.url, lang))
            .collect())
    }

    /// The sign-in, only for this server's own addresses.
    fn headers(&self, url: &str) -> Result<HashMap<String, String>, CoreError> {
        if !url.starts_with(&format!("{}/api/", self.url)) {
            return Ok(HashMap::new());
        }
        Ok(self
            .server()?
            .header()
            .map(|(k, v)| (k.to_string(), v))
            .into_iter()
            .collect())
    }
}

impl Source for KomgaSource {
    fn manifest(&self) -> &SourceManifest {
        &self.manifest
    }

    fn listings(&self) -> Result<Vec<Listing>, CoreError> {
        Ok(
            [("updated", "Recently updated"), ("added", "Recently added")]
                .map(|(id, name)| Listing {
                    id: id.into(),
                    name: name.into(),
                    kind: ListingKind::Default,
                })
                .into(),
        )
    }

    fn filters(&self) -> Result<Vec<Filter>, CoreError> {
        Ok(Vec::new())
    }

    fn search(
        &self,
        query: Option<&str>,
        page: u32,
        _: &[FilterValue],
    ) -> Result<MangaPage, CoreError> {
        match query.map(str::trim).filter(|q| !q.is_empty()) {
            // The server puts the best match first.
            Some(q) => self.series(Some(q), None, page),
            None => self.series(None, Some("metadata.titleSort,asc"), page),
        }
    }

    fn listing(&self, listing: &Listing, page: u32) -> Result<MangaPage, CoreError> {
        let sort = if listing.id == "added" {
            "created,desc"
        } else {
            "lastModified,desc"
        };
        self.series(None, Some(sort), page)
    }

    fn manga(
        &self,
        known: &MangaDetails,
        details: bool,
        chapters: bool,
    ) -> Result<(MangaDetails, Option<Vec<Chapter>>), CoreError> {
        let series: Series = self
            .server()?
            .get(&format!("v1/series/{}", part(&known.key)))?;
        let lang = filled(&series.metadata.language);
        let about = if details {
            self.details(series)
        } else {
            known.clone()
        };
        let chapters = chapters
            .then(|| self.books(&known.key, lang.as_deref()))
            .transpose()?;
        Ok((about, chapters))
    }

    fn image_request(&self, url: &str) -> Result<ImageRequest, CoreError> {
        Ok(ImageRequest {
            url: url.to_string(),
            headers: self.headers(url)?,
        })
    }

    fn pages(&self, _: &MangaDetails, chapter: &Chapter) -> Result<Vec<Page>, CoreError> {
        let book = part(&chapter.key);
        let sheets: Vec<Sheet> = self.server()?.get(&format!("v1/books/{book}/pages"))?;
        if sheets.is_empty() {
            return Err(say(
                "This book has no pages to show. Novels can't be read here",
            ));
        }
        sheets
            .iter()
            .enumerate()
            .map(|(i, s)| {
                let convert = if s.media_type.is_empty() || SHOWN.contains(&s.media_type.as_str()) {
                    ""
                } else {
                    "?convert=jpeg"
                };
                let url = format!(
                    "{}/api/v1/books/{book}/pages/{}{convert}",
                    self.url, s.number
                );
                Ok(Page {
                    index: i as u32,
                    headers: self.headers(&url)?,
                    url: Some(url),
                    text: None,
                    thumbnail: None,
                    description: None,
                })
            })
            .collect()
    }

    fn places(&self, manga_key: &str) -> Vec<Place> {
        self.places
            .lock()
            .unwrap()
            .remove(manga_key)
            .unwrap_or_default()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn addresses_as_people_type_them() {
        for (typed, is) in [
            ("192.168.1.10:25600", "http://192.168.1.10:25600"),
            (" nas:25600/ ", "http://nas:25600"),
            ("komga.local", "http://komga.local"),
            ("[fd00::1]:25600", "http://[fd00::1]:25600"),
            ("comics.example.com", "https://comics.example.com"),
            ("8.8.8.8:25600", "https://8.8.8.8:25600"),
            (
                "http://comics.example.com/komga/",
                "http://comics.example.com/komga",
            ),
            (
                "https://me:secret@example.com/?x=1#top",
                "https://example.com",
            ),
        ] {
            assert_eq!(address(typed).unwrap(), is, "{typed}");
        }
        for wrong in ["", "http://", "ftp://nas", "two words"] {
            assert!(address(wrong).is_err(), "{wrong}");
        }
    }

    #[test]
    fn sign_ins_in_headers() {
        for (text, is) in [
            ("", ""),
            ("f", "Zg=="),
            ("fo", "Zm8="),
            ("foo", "Zm9v"),
            ("ü:?>", "w7w6Pz4="),
        ] {
            assert_eq!(base64(text.as_bytes()), is);
        }
        let secrets = Secrets::default();
        let url = "http://nas:25600".to_string();
        let m = manifest(
            &Library {
                id: "L1".into(),
                name: "Manga".into(),
            },
            &url,
        );
        let s = KomgaSource::new(m, url.clone(), secrets.clone());
        let cover = s.cover("S1");
        assert!(matches!(s.image_request(&cover), Err(CoreError::ServerSignedOut(u)) if u == url));
        secrets.lock().unwrap().insert(url, api_key("abc"));
        assert_eq!(s.image_request(&cover).unwrap().headers["X-API-Key"], "abc");
        // Nobody else gets it, whatever address a picture has.
        for other in [
            "http://nas:25600.evil.example/api/x",
            "http://evil.example/api/x",
            "http://nas:2560/api/x",
        ] {
            assert!(
                s.image_request(other).unwrap().headers.is_empty(),
                "{other}"
            );
        }
    }

    #[test]
    fn books_become_chapters() {
        let book = |name: &str, title: &str, number: f32| -> Chapter {
            serde_json::from_value::<Book>(json!({
                "id": "B1", "name": name, "created": "2027-01-02T18:38:10Z",
                "metadata": { "title": title, "numberSort": number }
            }))
            .unwrap()
            .chapter("http://nas", None)
        };
        let c = book("The Paper Lantern 012.5", "Between", 12.5);
        assert_eq!(
            (c.number, c.volume, c.title.as_deref()),
            (Some(12.5), None, Some("Between"))
        );
        assert_eq!(c.date_uploaded, Some(1_798_915_090));
        let c = book("Test Series v01", "Test Series v01", 1.0);
        assert_eq!((c.number, c.volume, c.title), (None, Some(1.0), None));
        // A server that says little is enough.
        let bare: Book = serde_json::from_value(json!({ "id": "B2" })).unwrap();
        assert_eq!(bare.chapter("http://nas", None).key, "B2");
    }

    #[test]
    fn lists_end_without_totals() {
        let list = |last: Option<bool>, n: usize| List {
            content: vec![0; n],
            last,
        };
        assert!(list(Some(false), 50).goes_on(50) && !list(Some(true), 50).goes_on(50));
        assert!(list(None, 50).goes_on(50) && !list(None, 49).goes_on(50));
        assert!(
            !list(Some(false), 0).goes_on(50),
            "an empty page is the end, whatever it says"
        );
    }

    #[test]
    fn dates() {
        assert_eq!(seconds("1970-01-01"), Some(0));
        assert_eq!(seconds("2000-02-29"), Some(951_782_400));
        assert_eq!(seconds("soon"), None);
    }
}
