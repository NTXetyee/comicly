//! The reader's own comic servers (`source/komga.rs`): adding and removing them, their sign-ins, and reading places both ways.
//!
//! A sign-in is never in the database, so it can't get into a backup: the app keeps what `add_server` returns in the Keychain
//! (Keystore, PasswordVault) and hands it back at every start with `use_server_sign_in`.
//!
//! What is read on a server's book is told to the server. What can't be sent waits, one line a book. The other way, the place
//! the server knows comes in with a title's chapters, and the further one counts.

use crate::source::komga::{self, Place, Server as Komga};
use crate::{Core, CoreError, CoreEvent, SourceInfo};
use rusqlite::{params, OptionalExtension};
use std::sync::{Arc, Condvar, Mutex, Weak};
use std::time::{Duration, Instant};

/// A page turned tells nothing yet: the server hears where the reader stopped.
const PAUSE: Duration = Duration::from_secs(4);
/// A server that is off is asked again only now and then.
const RETRY: Duration = Duration::from_secs(300);

/// A server the reader added.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ComicServer {
    /// Its address. Also what its sign-in is kept under.
    pub url: String,
    /// The user name; None when an API key signs in.
    pub user: Option<String>,
    /// False until `use_server_sign_in`, or when the server no longer accepts it.
    pub signed_in: bool,
    /// Its libraries, each a source.
    pub libraries: Vec<SourceInfo>,
}

/// How to sign in to a server.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum ServerSignIn {
    Password { user: String, password: String },
    ApiKey { key: String },
}

/// A server that was added, and the sign-in for the app to keep in a safe place.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct AddedServer {
    pub server: ComicServer,
    pub secret: String,
}

#[derive(Default)]
pub(crate) struct Ctl {
    pub(crate) secrets: komga::Secrets,
    state: Mutex<State>,
    wake: Condvar,
    sending: Mutex<()>,
}

#[derive(Default)]
struct State {
    due: Option<Instant>,
    stop: bool,
}

impl Ctl {
    pub(crate) fn stop(&self) {
        self.state.lock().unwrap().stop = true;
        self.wake.notify_all();
    }

    fn after(&self, wait: Duration) {
        self.state.lock().unwrap().due = Some(Instant::now() + wait);
        self.wake.notify_all();
    }

    fn server(&self, url: &str) -> Option<Komga> {
        let secret = self.secrets.lock().unwrap().get(url).cloned()?;
        Some(Komga {
            url: url.to_string(),
            secret,
        })
    }
}

#[uniffi::export]
impl Core {
    /// Adds a Komga server, or signs in to one again. 🌐 The address may be as people type it. Every library it lets this
    /// sign-in read becomes a source. Keep the secret in the system's safe place, under the server's `url`.
    pub fn add_server(
        &self,
        address: String,
        sign_in: ServerSignIn,
    ) -> Result<AddedServer, CoreError> {
        let url = komga::address(&address)?;
        let (secret, user) = match sign_in {
            ServerSignIn::Password { user, password } => {
                let user = user.trim().to_string();
                if user.is_empty() || password.is_empty() {
                    return Err(CoreError::Server("Type your user name and password".into()));
                }
                (komga::basic(&user, &password), Some(user))
            }
            ServerSignIn::ApiKey { key } => {
                let key = key.trim();
                // What can't be in a header can't be a key.
                if key.is_empty() || !key.bytes().all(|b| b.is_ascii_graphic()) {
                    return Err(CoreError::Server("That isn't an API key".into()));
                }
                (komga::api_key(key), None)
            }
        };
        let libraries = Komga {
            url: url.clone(),
            secret: secret.clone(),
        }
        .libraries()?;
        {
            let db = self.db.lock().unwrap();
            db.conn.execute(
                "INSERT INTO server (url, user, added_at) VALUES (?1, ?2, unixepoch())
                 ON CONFLICT (url) DO UPDATE SET user = excluded.user",
                params![url, user],
            )?;
        }
        self.servers_ctl
            .secrets
            .lock()
            .unwrap()
            .insert(url.clone(), secret.clone());
        self.store_libraries(&url, &libraries)?;
        self.servers_ctl.after(Duration::ZERO);
        Ok(AddedServer {
            server: self.server(&url)?,
            secret,
        })
    }

    /// The servers, in the order they were added.
    pub fn servers(&self) -> Result<Vec<ComicServer>, CoreError> {
        let db = self.db.lock().unwrap();
        let rows: Vec<(String, Option<String>)> = db
            .conn
            .prepare("SELECT url, user FROM server ORDER BY added_at, url")?
            .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
            .collect::<Result<_, _>>()?;
        let sources = db.source_infos(true)?;
        let mut libraries = db
            .conn
            .prepare("SELECT source_id FROM server_library WHERE url = ?1")?;
        let signed_in = self.servers_ctl.secrets.lock().unwrap();
        rows.into_iter()
            .map(|(url, user)| {
                let ids: Vec<String> = libraries
                    .query_map([&url], |r| r.get(0))?
                    .collect::<Result<_, _>>()?;
                Ok(ComicServer {
                    signed_in: signed_in.contains_key(&url),
                    libraries: sources
                        .iter()
                        .filter(|s| ids.contains(&s.id))
                        .cloned()
                        .collect(),
                    url,
                    user,
                })
            })
            .collect()
    }

    /// Hands over a kept sign-in, at every start and for every server; None when there is none.
    pub fn use_server_sign_in(&self, url: String, secret: Option<String>) {
        {
            let mut all = self.servers_ctl.secrets.lock().unwrap();
            match secret {
                Some(s) => all.insert(url, s),
                None => all.remove(&url),
            };
        }
        self.servers_ctl.after(PAUSE);
    }

    /// Asks a server for its libraries again: new ones come in, gone ones go. 🌐
    pub fn refresh_server(&self, url: String) -> Result<ComicServer, CoreError> {
        let server = self
            .servers_ctl
            .server(&url)
            .ok_or_else(|| CoreError::ServerSignedOut(url.clone()))?;
        let libraries = server.libraries()?;
        self.store_libraries(&url, &libraries)?;
        self.server(&url)
    }

    /// Removes a server with its libraries. Titles, downloads and what was read stay here. Delete its sign-in as well.
    pub fn remove_server(&self, url: String) -> Result<(), CoreError> {
        {
            let db = self.db.lock().unwrap();
            let ids = library_sources(&db, &url)?;
            for id in &ids {
                db.uninstall(id)?;
                self.loaded.lock().unwrap().remove(id);
            }
            db.conn
                .execute("DELETE FROM server WHERE url = ?1", [&url])?;
        }
        self.servers_ctl.secrets.lock().unwrap().remove(&url);
        self.emit(CoreEvent::SourcesChanged);
        Ok(())
    }

    /// True for a library of a server: it is removed with its server, not uninstalled.
    pub fn is_server_library(&self, source_id: String) -> bool {
        source_id.starts_with(komga::PREFIX)
    }
}

fn library_sources(db: &crate::db::Db, url: &str) -> Result<Vec<String>, CoreError> {
    Ok(db
        .conn
        .prepare("SELECT source_id FROM server_library WHERE url = ?1")?
        .query_map([url], |r| r.get(0))?
        .collect::<Result<_, _>>()?)
}

impl Core {
    fn server(&self, url: &str) -> Result<ComicServer, CoreError> {
        self.servers()?
            .into_iter()
            .find(|s| s.url == url)
            .ok_or_else(|| CoreError::Server("This server was removed".into()))
    }

    fn store_libraries(&self, url: &str, libraries: &[komga::Library]) -> Result<(), CoreError> {
        {
            let db = self.db.lock().unwrap();
            let now: Vec<String> = libraries.iter().map(|l| komga::source_id(&l.id)).collect();
            for gone in library_sources(&db, url)?
                .iter()
                .filter(|id| !now.contains(id))
            {
                db.uninstall(gone)?;
                db.conn
                    .execute("DELETE FROM server_library WHERE source_id = ?1", [gone])?;
            }
            for (library, id) in libraries.iter().zip(&now) {
                db.install(&komga::manifest(library, url), None, None, None)?;
                // The same server under another address: its libraries are reached through the newest.
                db.conn.execute(
                    "INSERT INTO server_library (source_id, url) VALUES (?1, ?2)
                     ON CONFLICT (source_id) DO UPDATE SET url = excluded.url",
                    params![id, url],
                )?;
            }
            self.loaded
                .lock()
                .unwrap()
                .retain(|id, _| !id.starts_with(komga::PREFIX));
        }
        self.emit(CoreEvent::SourcesChanged);
        self.sync_sources_changed();
        Ok(())
    }

    /// The address of the server a source is on.
    fn server_of(&self, source_id: &str) -> Result<Option<String>, CoreError> {
        if !source_id.starts_with(komga::PREFIX) {
            return Ok(None);
        }
        let db = self.db.lock().unwrap();
        Ok(db
            .conn
            .query_row(
                "SELECT url FROM server_library WHERE source_id = ?1",
                [source_id],
                |r| r.get(0),
            )
            .optional()?)
    }

    pub(crate) fn server_source(
        &self,
        row: crate::source::SourceManifest,
    ) -> Result<komga::KomgaSource, CoreError> {
        let url = self
            .server_of(&row.id)?
            .ok_or_else(|| CoreError::SourceNotInstalled(row.id.clone()))?;
        Ok(komga::KomgaSource::new(
            row,
            url,
            self.servers_ctl.secrets.clone(),
        ))
    }

    /// Notes for the server that books were opened at a page (from 1), read, or made unread (`page` None). Reading never fails
    /// because of it.
    pub(crate) fn tell_server(
        &self,
        source_id: &str,
        books: &[String],
        page: Option<u32>,
        read: bool,
    ) {
        let Ok(Some(url)) = self.server_of(source_id) else {
            return;
        };
        {
            let db = self.db.lock().unwrap();
            for book in books {
                let _ = db.conn.execute(
                    "INSERT INTO server_place (url, book, page, read) VALUES (?1, ?2, ?3, ?4)
                     ON CONFLICT (url, book) DO UPDATE SET page = excluded.page, read = excluded.read",
                    params![url, book, page, read],
                );
            }
        }
        self.servers_ctl.after(PAUSE);
    }

    /// Takes over what the server knows of a title's books: read, or a page further than here. What still waits to be sent is
    /// newer than that. True when something changed.
    pub(crate) fn take_places(
        &self,
        source_id: &str,
        title_id: i64,
        places: &[Place],
    ) -> Result<bool, CoreError> {
        if places.is_empty() {
            return Ok(false);
        }
        let Some(url) = self.server_of(source_id)? else {
            return Ok(false);
        };
        let mut db = self.db.lock().unwrap();
        if db.settings()?.incognito {
            return Ok(false);
        }
        let here = db.progress(title_id)?;
        let waiting: Vec<String> = db
            .conn
            .prepare("SELECT book FROM server_place WHERE url = ?1")?
            .query_map([&url], |r| r.get(0))?
            .collect::<Result<_, _>>()?;
        let mut read = Vec::new();
        let mut changed = false;
        for p in places.iter().filter(|p| !waiting.contains(&p.book)) {
            let mine = here.iter().find(|h| h.chapter_key == p.book);
            if mine.is_some_and(|m| m.read) {
                continue;
            }
            if p.read {
                read.push(p.book.clone());
            } else if p.page > 1 && mine.is_none_or(|m| m.page + 1 < p.page) {
                // Not its last page: that would mark it read here, which the server doesn't say.
                let count = if p.page >= p.pages { 0 } else { p.pages };
                db.set_progress(title_id, &p.book, p.page - 1, count)?;
                changed = true;
            }
        }
        if !read.is_empty() {
            db.mark_read(title_id, &read, true)?;
            changed = true;
        }
        Ok(changed)
    }

    /// Sends what waits. False when some of it has to wait on.
    pub(crate) fn send_places(&self) -> bool {
        let _one = self.servers_ctl.sending.lock().unwrap();
        type Row = (String, String, Option<u32>, bool);
        let rows: Vec<Row> = {
            let db = self.db.lock().unwrap();
            let Ok(mut st) = db
                .conn
                .prepare("SELECT url, book, page, read FROM server_place ORDER BY rowid")
            else {
                return true;
            };
            let Ok(found) = st.query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)))
            else {
                return true;
            };
            found.filter_map(Result::ok).collect()
        };
        let mut off: Vec<String> = Vec::new();
        for (url, book, page, read) in rows {
            if off.contains(&url) {
                continue;
            }
            let Some(server) = self.servers_ctl.server(&url) else {
                off.push(url);
                continue;
            };
            let sent = match page {
                Some(page) => server.set_place(&book, page, read),
                None if read => server.set_place(&book, 1, true),
                None => server.forget_place(&book),
            };
            match sent {
                // Signed out, or not reached: later. Anything else would be refused again just the same.
                Err(CoreError::ServerSignedOut(_)) => off.push(url),
                Err(CoreError::Server(t))
                    if t.contains("can't be reached") || t.contains("certificate") =>
                {
                    off.push(url)
                }
                _ => {
                    // Unless the reader has gone on meanwhile.
                    let db = self.db.lock().unwrap();
                    let _ = db.conn.execute(
                        "DELETE FROM server_place WHERE url = ?1 AND book = ?2 AND page IS ?3 AND read = ?4",
                        params![url, book, page, read],
                    );
                }
            }
        }
        off.is_empty()
    }
}

pub(crate) fn start_worker(core: &Arc<Core>) {
    // Unit tests send by hand.
    if cfg!(test) {
        return;
    }
    let (weak, ctl): (Weak<Core>, _) = (Arc::downgrade(core), core.servers_ctl.clone());
    std::thread::Builder::new()
        .name("comicly-servers".into())
        .spawn(move || loop {
            {
                let mut s = ctl.state.lock().unwrap();
                loop {
                    if s.stop {
                        return;
                    }
                    let now = Instant::now();
                    s = match s.due {
                        Some(due) if due <= now => {
                            s.due = None;
                            break;
                        }
                        Some(due) => ctl.wake.wait_timeout(s, due - now).unwrap().0,
                        None => ctl.wake.wait(s).unwrap(),
                    };
                }
            }
            let Some(core) = weak.upgrade() else { return };
            if !core.send_places() {
                let mut s = ctl.state.lock().unwrap();
                s.due.get_or_insert(Instant::now() + RETRY);
            }
        })
        .ok();
}

#[cfg(test)]
mod tests {
    use super::*;

    const NAS: &str = "http://127.0.0.1:1";

    /// A core with a server nobody answers at, one library and one title with two books.
    fn with_server() -> (Arc<Core>, String, i64) {
        let core = Core::in_memory().unwrap();
        core.db
            .lock()
            .unwrap()
            .conn
            .execute(
                "INSERT INTO server (url, user, added_at) VALUES (?1, 'me', 1)",
                [NAS],
            )
            .unwrap();
        let library = komga::Library {
            id: "L1".into(),
            name: "Manga".into(),
        };
        core.store_libraries(NAS, &[library]).unwrap();
        let source = komga::source_id("L1");
        let id = core
            .db
            .lock()
            .unwrap()
            .upsert_title(&source, "S1", "The Paper Lantern", None, None)
            .unwrap();
        (core, source, id)
    }

    fn waiting(core: &Core) -> Vec<(String, Option<u32>, bool)> {
        let db = core.db.lock().unwrap();
        let mut st = db
            .conn
            .prepare("SELECT book, page, read FROM server_place ORDER BY book")
            .unwrap();
        let rows = st
            .query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))
            .unwrap();
        rows.map(Result::unwrap).collect()
    }

    fn book(key: &str) -> crate::Chapter {
        crate::Chapter {
            key: key.into(),
            title: None,
            number: Some(1.0),
            volume: None,
            date_uploaded: None,
            scanlators: vec![],
            lang: None,
            url: None,
            thumbnail: None,
            locked: false,
        }
    }

    fn place(book: &str, page: u32, read: bool) -> Place {
        Place {
            book: book.into(),
            page,
            pages: 10,
            read,
        }
    }

    #[test]
    fn what_was_read_waits_for_the_server() {
        let (core, source, _) = with_server();
        let read = |key: &str, page| {
            core.record_progress(source.clone(), "S1".into(), book(key), page, 10)
                .unwrap()
        };
        read("B1", 2);
        read("B1", 3);
        read("B2", 9);
        // Opened once more: it stays read.
        read("B2", 0);
        assert_eq!(
            waiting(&core),
            [("B1".into(), Some(4), false), ("B2".into(), Some(10), true)]
        );
        core.mark_read(source.clone(), "S1".into(), vec!["B2".into()], false)
            .unwrap();
        assert_eq!(waiting(&core)[1], ("B2".into(), None, false));
        // Nobody answers: nothing is lost.
        core.use_server_sign_in(NAS.into(), Some(komga::api_key("k")));
        assert!(!core.send_places());
        assert_eq!(waiting(&core).len(), 2);
        // Titles of other sources are none of a server's business.
        core.tell_server("comicly.demo", &["x".into()], Some(1), false);
        assert_eq!(waiting(&core).len(), 2);
    }

    #[test]
    fn incognito_tells_and_takes_nothing() {
        let (core, source, id) = with_server();
        let mut s = core.settings().unwrap();
        s.incognito = true;
        core.set_settings(s).unwrap();
        core.record_progress(source.clone(), "S1".into(), book("B1"), 3, 10)
            .unwrap();
        assert!(waiting(&core).is_empty());
        assert!(!core
            .take_places(&source, id, &[place("B1", 5, true)])
            .unwrap());
    }

    #[test]
    fn the_further_place_counts() {
        let (core, source, id) = with_server();
        let here = |key: &str| {
            let all = core.chapter_progress(source.clone(), "S1".into()).unwrap();
            all.into_iter()
                .find(|p| p.chapter_key == key)
                .map(|p| (p.page, p.read))
        };
        assert!(core
            .take_places(
                &source,
                id,
                &[
                    place("B1", 6, false),
                    place("B2", 10, true),
                    place("B3", 1, false)
                ]
            )
            .unwrap());
        assert_eq!((here("B1"), here("B3")), (Some((5, false)), None));
        assert!(here("B2").unwrap().1);
        // Behind, the same once more, and its last page without being read there.
        assert!(!core
            .take_places(&source, id, &[place("B1", 3, false), place("B2", 2, false)])
            .unwrap());
        assert!(core
            .take_places(&source, id, &[place("B1", 10, false)])
            .unwrap());
        assert_eq!(here("B1"), Some((9, false)));
        assert!(
            waiting(&core).is_empty(),
            "what came from the server isn't sent back"
        );
        // Made unread here and not sent yet: the server's old word doesn't undo it.
        core.mark_read(source.clone(), "S1".into(), vec!["B2".into()], false)
            .unwrap();
        core.take_places(&source, id, &[place("B2", 10, true)])
            .unwrap();
        assert_eq!(here("B2"), None);
    }

    #[test]
    fn servers_come_move_and_go() {
        let (core, source, id) = with_server();
        assert!(!core
            .title_languages()
            .unwrap()
            .sources
            .contains_key(&source));
        let all = core.servers().unwrap();
        assert_eq!(
            (all.len(), all[0].signed_in, all[0].libraries.len()),
            (1, false, 1)
        );
        assert!(
            matches!(core.browse(source.clone(), None, None, vec![], 1), Err(CoreError::ServerSignedOut(u)) if u == NAS)
        );
        // The same library through another address: the titles are the same ones.
        let other = "http://127.0.0.1:2";
        core.db
            .lock()
            .unwrap()
            .conn
            .execute("INSERT INTO server (url, added_at) VALUES (?1, 2)", [other])
            .unwrap();
        core.store_libraries(
            other,
            &[komga::Library {
                id: "L1".into(),
                name: "Comics".into(),
            }],
        )
        .unwrap();
        let all = core.servers().unwrap();
        assert!(all[0].libraries.is_empty() && all[1].libraries[0].name == "Comics");
        core.remove_server(other.into()).unwrap();
        assert!(!core
            .installed_sources()
            .unwrap()
            .iter()
            .any(|s| s.id == source));
        assert_eq!(
            core.db.lock().unwrap().title_id(&source, "S1").unwrap(),
            Some(id),
            "titles stay"
        );
    }

    #[test]
    fn sign_ins_are_not_in_the_database() {
        let (core, _, _) = with_server();
        core.use_server_sign_in(NAS.into(), Some(komga::api_key("topsecret")));
        let dump: Vec<String> = {
            let db = core.db.lock().unwrap();
            let mut out = Vec::new();
            let tables: Vec<String> = db
                .conn
                .prepare("SELECT name FROM sqlite_master WHERE type = 'table'")
                .unwrap()
                .query_map([], |r| r.get(0))
                .unwrap()
                .map(Result::unwrap)
                .collect();
            for t in tables {
                let mut st = db.conn.prepare(&format!("SELECT * FROM \"{t}\"")).unwrap();
                let n = st.column_count();
                let mut rows = st.query([]).unwrap();
                while let Some(r) = rows.next().unwrap() {
                    for i in 0..n {
                        out.push(format!("{:?}", r.get_ref(i).unwrap()));
                    }
                }
            }
            out
        };
        assert!(!dump.iter().any(|v| v.contains("topsecret")));
    }

    #[test]
    fn a_wrong_address_says_so() {
        let core = Core::in_memory().unwrap();
        let add = |a: &str| {
            core.add_server(a.into(), ServerSignIn::ApiKey { key: "k".into() })
                .unwrap_err()
                .to_string()
        };
        assert!(add("two words").contains("isn't an address"));
        assert!(add("127.0.0.1:1").contains("can't be reached"));
        assert!(core.servers().unwrap().is_empty());
        let bad = core.add_server(
            "nas".into(),
            ServerSignIn::ApiKey {
                key: "a\r\nX: y".into(),
            },
        );
        assert!(bad.unwrap_err().to_string().contains("API key"));
    }

    /// Against a real Komga (`COMICLY_KOMGA=address|user|password`); see docs/core-api.md for its test comics.
    #[test]
    fn a_real_komga() {
        let Ok(at) = std::env::var("COMICLY_KOMGA") else {
            return;
        };
        let at: Vec<&str> = at.splitn(3, '|').collect();
        let sign_in = |password: &str| ServerSignIn::Password {
            user: at[1].into(),
            password: password.into(),
        };
        let core = Core::in_memory().unwrap();
        let wrong = core
            .add_server(at[0].into(), sign_in("wrong"))
            .unwrap_err()
            .to_string();
        assert!(wrong.contains("doesn't accept"), "{wrong}");
        let added = core.add_server(at[0].into(), sign_in(at[2])).unwrap();
        let url = added.server.url.clone();
        let library = |name: &str| {
            added
                .server
                .libraries
                .iter()
                .find(|l| l.name == name)
                .unwrap()
                .id
                .clone()
        };
        let (manga, comics) = (library("manga"), library("comics"));

        let all = core.browse(comics.clone(), None, None, vec![], 1).unwrap();
        assert_eq!((all.items.len(), all.has_next), (30, false));
        assert_eq!(all.items[0].title, "Test Series 01");
        let found = core
            .browse(manga.clone(), None, Some("lantern".into()), vec![], 1)
            .unwrap();
        assert_eq!(found.items.len(), 1);
        assert!(core
            .browse(comics.clone(), None, Some("lantern".into()), vec![], 1)
            .unwrap()
            .items
            .is_empty());
        for listing in core.source_listings(manga.clone()).unwrap() {
            assert_eq!(
                core.browse(manga.clone(), Some(listing.id), None, vec![], 1)
                    .unwrap()
                    .items
                    .len(),
                1
            );
        }

        let key = found.items[0].key.clone();
        let t = core
            .manga_with_chapters(manga.clone(), key.clone())
            .unwrap();
        assert_eq!(
            (t.details.title.as_str(), t.details.viewer),
            ("The Paper Lantern", crate::Viewer::RightToLeft)
        );
        assert_eq!(
            (&t.details.authors[0][..], &t.details.artists[0][..]),
            ("Mika Example", "Jo Example")
        );
        assert_eq!(t.chapters.len(), 13);
        assert_eq!(t.chapters[0].lang.as_deref(), Some("en"));
        assert_eq!(
            (t.chapters[0].number, t.chapters[0].title.as_deref()),
            (Some(12.5), Some("Between"))
        );

        let get = |url: &str, headers: &std::collections::HashMap<String, String>| {
            let mut r = crate::http::client().get(url);
            for (k, v) in headers {
                r = r.header(k, v);
            }
            r.send().unwrap()
        };
        let pages = core
            .pages(manga.clone(), key.clone(), t.chapters[0].clone())
            .unwrap();
        assert_eq!(pages.len(), 3);
        let p = get(pages[2].url.as_deref().unwrap(), &pages[2].headers);
        assert!(p.status().is_success() && p.bytes().unwrap().starts_with(b"\x89PNG"));
        let cover = core
            .image_request(manga.clone(), t.details.cover_url.clone().unwrap())
            .unwrap();
        assert!(get(&cover.url, &cover.headers).status().is_success());

        // Read here, known there, and on another device.
        let (a, b) = (t.chapters[12].clone(), t.chapters[11].clone());
        core.record_progress(manga.clone(), key.clone(), a.clone(), 2, 5)
            .unwrap();
        core.record_progress(manga.clone(), key.clone(), b.clone(), 4, 5)
            .unwrap();
        assert!(core.send_places() && waiting(&core).is_empty());
        let other = Core::in_memory().unwrap();
        other.add_server(url.clone(), sign_in(at[2])).unwrap();
        other
            .manga_with_chapters(manga.clone(), key.clone())
            .unwrap();
        let there = |k: &str| {
            let all = other.chapter_progress(manga.clone(), key.clone()).unwrap();
            all.into_iter()
                .find(|p| p.chapter_key == k)
                .map(|p| (p.page, p.read))
        };
        assert_eq!(there(&a.key), Some((2, false)));
        assert!(there(&b.key).unwrap().1);
        core.mark_read(
            manga.clone(),
            key.clone(),
            vec![a.key.clone(), b.key.clone()],
            false,
        )
        .unwrap();
        assert!(core.send_places());
        let third = Core::in_memory().unwrap();
        third.add_server(url.clone(), sign_in(at[2])).unwrap();
        third
            .manga_with_chapters(manga.clone(), key.clone())
            .unwrap();
        assert!(third
            .chapter_progress(manga.clone(), key.clone())
            .unwrap()
            .is_empty());

        // Signed out: it says whose sign-in is missing.
        core.use_server_sign_in(url.clone(), None);
        assert!(
            matches!(core.pages(manga, key, a), Err(CoreError::ServerSignedOut(u)) if u == url)
        );
    }
}
