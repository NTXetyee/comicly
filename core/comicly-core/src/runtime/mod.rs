//! Aidoku-compatible WASM source runtime on wasmi (a pure-Rust interpreter: no JIT, so it runs on
//! iOS too).
//!
//! The host imports (`std`, `net`, `html`, `defaults`, `env`) are ported from the aidoku-rs test
//! runner (MIT, see NOTICE). `canvas` and `js`'s web views are stubs that return error codes.

mod aidoku;
mod defaults;
mod html;
mod imports;
mod js;
mod net_types;
pub mod rate;
mod store;
mod tz;

use crate::db::Db;
use crate::source::{package::Package, Source, SourceManifest};
use crate::{
    Chapter, CoreError, Filter, FilterValue, ImageRequest, Listing, MangaDetails, MangaPage,
};
use anyhow::{anyhow, Result};
use defaults::UserDefaults;
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use store::{GlobalStore, StoreItem};
use wasmi::{Caller, Engine, Instance, Linker, Memory, Module, Store};

/// A descriptor (reference id) for host-side objects. Valid ones are positive.
pub type Rid = i32;
/// An error code (negative), descriptor (positive) or success (0).
pub type FFIResult = i32;
/// A pointer into WASM memory.
pub type Ptr = u32;

/// Cap on the log kept per source (bytes); older output is dropped.
const LOG_CAP: usize = 64 * 1024;

pub struct WasmEnv {
    pub memory: Option<Memory>,
    pub store: GlobalStore,
    pub defaults: UserDefaults,
    pub stdout: String,
    pub rate_limit: Option<Arc<rate::RateLimit>>,
    /// URL of the first request in the current call that hit a browser challenge (B6).
    pub challenge: Option<String>,
    source_id: String,
    db: Option<Arc<Mutex<Db>>>,
}

impl WasmEnv {
    pub fn write_stdout(&mut self, s: &str) {
        if self.stdout.len() + s.len() > LOG_CAP {
            let cut = (self.stdout.len() + s.len()).saturating_sub(LOG_CAP / 2);
            let cut = (cut..=self.stdout.len())
                .find(|i| self.stdout.is_char_boundary(*i))
                .unwrap_or(self.stdout.len());
            self.stdout.drain(..cut);
        }
        self.stdout.push_str(s);
    }

    /// Sets a default and persists it for the source.
    pub fn set_default(&mut self, key: String, value: defaults::DefaultValue) {
        if let Some(db) = &self.db {
            let json = serde_json::to_string(&value).ok();
            if let Ok(db) = db.lock() {
                let _ = db.set_source_default(&self.source_id, &key, json.as_deref());
            }
        }
        self.defaults.set(key, value);
    }
}

/// Memory access helpers on a host-function caller.
pub trait Mem {
    fn memory(&self) -> Result<Memory>;
    fn read_bytes(&self, ptr: Ptr, len: u32) -> Result<Vec<u8>>;
    fn read_string(&self, ptr: Ptr, len: u32) -> Result<String> {
        Ok(String::from_utf8(self.read_bytes(ptr, len)?)?)
    }
    fn read_u32(&self, ptr: Ptr) -> Result<u32> {
        let b = self.read_bytes(ptr, 4)?;
        Ok(u32::from_le_bytes([b[0], b[1], b[2], b[3]]))
    }
    /// Reads an `encode`d item: `[len: i32][cap: i32][data...]`, len includes the header.
    fn read_item_bytes(&self, ptr: Ptr) -> Result<Vec<u8>> {
        let len = self.read_u32(ptr)?;
        self.read_bytes(ptr + 8, len.saturating_sub(8))
    }
    // Clippy 1.98 suggests `as_chunks::<T::SIZE>()`, which doesn't compile for an associated
    // constant of a generic type. `unknown_lints` keeps older toolchains (CI) quiet about the name.
    #[allow(unknown_lints)]
    #[allow(clippy::chunks_exact_to_as_chunks)]
    fn read_values<T: FromLe>(&self, ptr: Ptr, len: u32) -> Result<Vec<T>> {
        let bytes = self.read_bytes(ptr, len * T::SIZE as u32)?;
        Ok(bytes.chunks_exact(T::SIZE).map(T::from_le).collect())
    }
    fn write_buffer(&mut self, ptr: Ptr, bytes: &[u8]) -> Result<()>;
    fn write_values<T: FromLe>(&mut self, ptr: Ptr, values: Vec<T>) -> Result<()> {
        let bytes: Vec<u8> = values.iter().flat_map(|v| v.to_le()).collect();
        self.write_buffer(ptr, &bytes)
    }
}

pub trait FromLe: Sized {
    const SIZE: usize;
    fn from_le(b: &[u8]) -> Self;
    fn to_le(&self) -> Vec<u8>;
}

impl FromLe for i32 {
    const SIZE: usize = 4;
    fn from_le(b: &[u8]) -> Self {
        i32::from_le_bytes([b[0], b[1], b[2], b[3]])
    }
    fn to_le(&self) -> Vec<u8> {
        self.to_le_bytes().to_vec()
    }
}

impl Mem for Caller<'_, WasmEnv> {
    fn memory(&self) -> Result<Memory> {
        self.data()
            .memory
            .ok_or_else(|| anyhow!("Memory not initialized"))
    }
    fn read_bytes(&self, ptr: Ptr, len: u32) -> Result<Vec<u8>> {
        let mut buf = vec![0u8; len as usize];
        if len > 0 {
            self.memory()?
                .read(self, ptr as usize, &mut buf)
                .map_err(|e| anyhow!("{e}"))?;
        }
        Ok(buf)
    }
    fn write_buffer(&mut self, ptr: Ptr, bytes: &[u8]) -> Result<()> {
        let mem = self.memory()?;
        mem.write(self, ptr as usize, bytes)
            .map_err(|e| anyhow!("{e}"))
    }
}

fn engine() -> &'static Engine {
    static ENGINE: std::sync::OnceLock<Engine> = std::sync::OnceLock::new();
    ENGINE.get_or_init(Engine::default)
}

struct Inner {
    store: Store<WasmEnv>,
    instance: Instance,
}

/// A source running in the WASM interpreter. Calls are serialised per source.
pub struct WasmSource {
    manifest: SourceManifest,
    static_listings: Vec<Listing>,
    static_filters: Option<Vec<Filter>>,
    inner: Mutex<Inner>,
    cached_listings: Mutex<Option<Vec<Listing>>>,
    cached_filters: Mutex<Option<Vec<Filter>>>,
    /// Entries from recent search/listing results, by key. Aidoku hands a source the entry it
    /// returned earlier (with its URL and other fields), and some sources rely on that.
    seen: Mutex<HashMap<String, aidoku::Manga>>,
}

/// Cap on remembered result entries per source.
const SEEN_CAP: usize = 2000;

impl WasmSource {
    /// Instantiates a package. `db` persists the source's defaults (None in validation).
    pub fn new(pkg: &Package, db: Option<Arc<Mutex<Db>>>) -> Result<Self, CoreError> {
        let module = Module::new(engine(), &pkg.wasm)
            .map_err(|e| CoreError::InvalidPackage(format!("invalid WASM: {e}")))?;
        let mut defaults = UserDefaults::new();
        if let Some(json) = &pkg.settings_json {
            defaults::seed_from_settings(&mut defaults, json);
        }
        if let Some(db) = &db {
            let stored = db
                .lock()
                .map_err(|_| CoreError::Database("poisoned".into()))?
                .source_defaults(&pkg.manifest.id)?;
            for (k, v) in stored {
                if let Ok(v) = serde_json::from_str(&v) {
                    defaults.set(k, v);
                }
            }
        }
        let env = WasmEnv {
            memory: None,
            store: GlobalStore::new(),
            defaults,
            stdout: String::new(),
            rate_limit: None,
            challenge: None,
            source_id: pkg.manifest.id.clone(),
            db,
        };
        let mut store = Store::new(engine(), env);
        let mut linker = Linker::<WasmEnv>::new(engine());
        imports::register(&mut linker, &module).map_err(src_err)?;
        let instance = linker
            .instantiate_and_start(&mut store, &module)
            .map_err(|e| CoreError::InvalidPackage(format!("can't instantiate: {e}")))?;
        let memory = instance
            .get_memory(&store, "memory")
            .ok_or_else(|| CoreError::InvalidPackage("WASM exports no memory".into()))?;
        store.data_mut().memory = Some(memory);
        let mut inner = Inner { store, instance };
        if let Ok(start) = inner
            .instance
            .get_typed_func::<(), ()>(&inner.store, "start")
        {
            start
                .call(&mut inner.store, ())
                .map_err(|e| CoreError::Source(format!("start failed: {e}")))?;
        }
        let static_filters = match &pkg.filters_json {
            Some(j) => Some(aidoku::filters_from_json(j)?),
            None => None,
        };
        Ok(Self {
            manifest: pkg.manifest.clone(),
            static_listings: pkg.listings.clone(),
            static_filters,
            inner: Mutex::new(inner),
            cached_listings: Mutex::new(None),
            cached_filters: Mutex::new(None),
            seen: Mutex::new(HashMap::new()),
        })
    }

    fn has_export(&self, name: &str) -> bool {
        let inner = self.inner.lock().unwrap();
        inner.instance.get_func(&inner.store, name).is_some()
    }

    /// Calls an export whose arguments are host objects and plain ints, and returns the raw
    /// result bytes. `args` are stored as descriptors first.
    fn call(&self, name: &str, args: Vec<Arg>) -> Result<Vec<u8>, CoreError> {
        let mut inner = self.inner.lock().unwrap();
        let Inner { store, instance } = &mut *inner;
        let func = instance
            .get_func(&*store, name)
            .ok_or_else(|| CoreError::Source(format!("source doesn't implement {name}")))?;
        let mut params = Vec::new();
        let mut rids = Vec::new();
        for a in args {
            params.push(wasmi::Val::I32(match a {
                Arg::Int(i) => i,
                Arg::None => -1,
                Arg::Item(item) => {
                    let rid = store.data_mut().store.store(item);
                    rids.push(rid);
                    rid
                }
            }));
        }
        let mut results = [wasmi::Val::I32(0)];
        let call = func.call(&mut *store, &params, &mut results);
        let out = match call {
            Err(e) => Err(CoreError::Source(format!(
                "{name} crashed: {e}{}",
                last_log_line(&store.data().stdout)
            ))),
            Ok(()) => {
                let ret = results[0].i32().unwrap_or(-1);
                read_result(store, instance, name, ret)
            }
        };
        store.data_mut().store.end_call();
        drop(rids);
        // A challenge makes the result unreliable (often empty or a parse error): report it so the
        // app can open the URL in a WebView and retry.
        if let Some(url) = store.data_mut().challenge.take() {
            return Err(CoreError::Challenge(url));
        }
        out
    }

    fn decode<T: serde::de::DeserializeOwned>(name: &str, bytes: &[u8]) -> Result<T, CoreError> {
        postcard::from_bytes(bytes)
            .map_err(|e| CoreError::Source(format!("{name}: unexpected result ({e})")))
    }

    fn page(&self, name: &str, bytes: Vec<u8>) -> Result<MangaPage, CoreError> {
        let r: aidoku::MangaPageResult = Self::decode(name, &bytes)?;
        {
            let mut seen = self.seen.lock().unwrap();
            if seen.len() + r.entries.len() > SEEN_CAP {
                seen.clear();
            }
            for m in &r.entries {
                seen.insert(m.key.clone(), m.clone());
            }
        }
        Ok(MangaPage {
            items: r
                .entries
                .into_iter()
                .map(|m| m.into_summary(&self.manifest.id))
                .collect(),
            has_next: r.has_next_page,
        })
    }

    /// What the core knows about a title, filled in from the source's own earlier result entry.
    fn base_manga(&self, known: &MangaDetails) -> aidoku::Manga {
        let mut m = aidoku::Manga::from_details(known);
        if let Some(s) = self.seen.lock().unwrap().get(&known.key) {
            if m.title.is_empty() {
                m.title = s.title.clone();
            }
            m.cover = m.cover.or_else(|| s.cover.clone());
            m.url = m.url.or_else(|| s.url.clone());
            m.authors = m.authors.or_else(|| s.authors.clone());
            m.artists = m.artists.or_else(|| s.artists.clone());
            m.description = m.description.or_else(|| s.description.clone());
            m.tags = m.tags.or_else(|| s.tags.clone());
            m.status = s.status;
            m.content_rating = s.content_rating;
            m.viewer = s.viewer;
        }
        m
    }

    /// The source's log (its `println!` output), for diagnostics.
    #[allow(dead_code)]
    pub fn log(&self) -> String {
        self.inner.lock().unwrap().store.data().stdout.clone()
    }
}

/// An argument to a source export.
enum Arg {
    Int(i32),
    /// Passed as -1 (absent descriptor).
    None,
    Item(StoreItem),
}

fn encoded<T: serde::Serialize>(v: &T) -> Result<Arg, CoreError> {
    postcard::to_allocvec(v)
        .map(|b| Arg::Item(StoreItem::Encoded(b)))
        .map_err(|e| CoreError::Source(format!("encode: {e}")))
}

fn last_log_line(log: &str) -> String {
    log.lines()
        .rev()
        .find(|l| !l.trim().is_empty())
        .map(|l| format!(" ({})", l.trim()))
        .unwrap_or_default()
}

fn src_err(e: anyhow::Error) -> CoreError {
    CoreError::Source(e.to_string())
}

fn read_mem(store: &Store<WasmEnv>, ptr: u32, len: u32) -> Result<Vec<u8>, CoreError> {
    let mem = store
        .data()
        .memory
        .ok_or_else(|| CoreError::Source("no memory".into()))?;
    let mut buf = vec![0u8; len as usize];
    mem.read(store, ptr as usize, &mut buf)
        .map_err(|e| CoreError::Source(format!("bad result pointer: {e}")))?;
    Ok(buf)
}

fn i32_at(store: &Store<WasmEnv>, ptr: u32) -> Result<i32, CoreError> {
    let b = read_mem(store, ptr, 4)?;
    Ok(i32::from_le_bytes([b[0], b[1], b[2], b[3]]))
}

/// Decodes an export's return value: a negative error code, or a pointer to
/// `[len][cap][postcard bytes]`, or to `[-1][cap][len][message]` for an error message.
fn read_result(
    store: &mut Store<WasmEnv>,
    instance: &Instance,
    name: &str,
    ret: i32,
) -> Result<Vec<u8>, CoreError> {
    if ret < 0 {
        let msg = match ret {
            -2 => "not implemented",
            -3 => "request failed",
            -4 => "HTML error",
            -5 => "its JavaScript didn't work",
            -6 => "canvas is not supported yet",
            -7 => "invalid UTF-8",
            -8 => "JSON parse error",
            -9 => "couldn't read input",
            _ => "failed",
        };
        return Err(CoreError::Source(format!(
            "{name}: {msg}{}",
            last_log_line(&store.data().stdout)
        )));
    }
    let ptr = ret as u32;
    let first = i32_at(store, ptr)?;
    let result = if first == -1 {
        let len = i32_at(store, ptr + 8)?.max(12) as u32;
        let msg = read_mem(store, ptr + 12, len - 12)?;
        Err(CoreError::Source(
            String::from_utf8_lossy(&msg).into_owned(),
        ))
    } else {
        let len = (first.max(8) as u32) - 8;
        read_mem(store, ptr + 8, len)
    };
    if let Ok(free) = instance.get_typed_func::<i32, ()>(&*store, "free_result") {
        let _ = free.call(&mut *store, ret);
    }
    result
}

impl Source for WasmSource {
    fn manifest(&self) -> &SourceManifest {
        &self.manifest
    }

    fn listings(&self) -> Result<Vec<Listing>, CoreError> {
        if let Some(l) = self.cached_listings.lock().unwrap().clone() {
            return Ok(l);
        }
        let mut out = self.static_listings.clone();
        if self.has_export("get_listings") {
            let bytes = self.call("get_listings", vec![])?;
            let dynamic: Vec<aidoku::Listing> = Self::decode("get_listings", &bytes)?;
            out.extend(dynamic.into_iter().map(Into::into));
        }
        *self.cached_listings.lock().unwrap() = Some(out.clone());
        Ok(out)
    }

    fn filters(&self) -> Result<Vec<Filter>, CoreError> {
        if let Some(f) = self.cached_filters.lock().unwrap().clone() {
            return Ok(f);
        }
        let mut out = self.static_filters.clone().unwrap_or_default();
        if self.has_export("get_filters") {
            let bytes = self.call("get_filters", vec![])?;
            out.extend(aidoku::filters_from_postcard(&bytes)?);
        }
        *self.cached_filters.lock().unwrap() = Some(out.clone());
        Ok(out)
    }

    fn search(
        &self,
        query: Option<&str>,
        page: u32,
        filters: &[FilterValue],
    ) -> Result<MangaPage, CoreError> {
        let q = match query {
            Some(q) => Arg::Item(StoreItem::String(q.to_string())),
            None => Arg::None,
        };
        let f: Vec<aidoku::FilterValue> = filters.iter().cloned().map(Into::into).collect();
        let bytes = self.call(
            "get_search_manga_list",
            vec![q, Arg::Int(page as i32), encoded(&f)?],
        )?;
        self.page("get_search_manga_list", bytes)
    }

    fn listing(&self, listing: &Listing, page: u32) -> Result<MangaPage, CoreError> {
        let l = aidoku::Listing::from(listing.clone());
        let bytes = self.call("get_manga_list", vec![encoded(&l)?, Arg::Int(page as i32)])?;
        self.page("get_manga_list", bytes)
    }

    fn manga(
        &self,
        known: &MangaDetails,
        details: bool,
        chapters: bool,
    ) -> Result<(MangaDetails, Option<Vec<Chapter>>), CoreError> {
        let m = self.base_manga(known);
        let bytes = self.call(
            "get_manga_update",
            vec![
                encoded(&m)?,
                Arg::Int(details as i32),
                Arg::Int(chapters as i32),
            ],
        )?;
        let mut m: aidoku::Manga = Self::decode("get_manga_update", &bytes)?;
        let ch = m.chapters.take();
        Ok((
            m.into_details(&self.manifest.id),
            if chapters {
                Some(ch.unwrap_or_default().into_iter().map(Into::into).collect())
            } else {
                None
            },
        ))
    }

    fn image_request(&self, url: &str) -> Result<ImageRequest, CoreError> {
        self.image_request_ctx(url, None)
    }

    fn pages(
        &self,
        manga: &MangaDetails,
        chapter: &Chapter,
    ) -> Result<Vec<crate::Page>, CoreError> {
        let m = self.base_manga(manga);
        let c = aidoku::Chapter::from(chapter);
        let bytes = self.call("get_page_list", vec![encoded(&m)?, encoded(&c)?])?;
        let pages: Vec<aidoku::Page> = Self::decode("get_page_list", &bytes)?;
        pages
            .into_iter()
            .enumerate()
            .map(|(i, p)| {
                let (url, text, headers) = match p.content {
                    aidoku::PageContent::Url(url, ctx) => {
                        let req = self.image_request_ctx(&url, ctx.as_ref())?;
                        (Some(req.url), None, req.headers)
                    }
                    aidoku::PageContent::Text(t) => (None, Some(t), HashMap::new()),
                    aidoku::PageContent::Image(_) => {
                        return Err(CoreError::Source(
                            "this chapter uses canvas images, which aren't supported yet".into(),
                        ))
                    }
                    aidoku::PageContent::Zip(..) => {
                        return Err(CoreError::Source(
                            "this chapter is a zip archive, which isn't supported yet".into(),
                        ))
                    }
                };
                Ok(crate::Page {
                    index: i as u32,
                    url,
                    text,
                    headers,
                    thumbnail: p.thumbnail,
                    description: if p.has_description {
                        p.description
                    } else {
                        None
                    },
                })
            })
            .collect()
    }
}

impl WasmSource {
    /// URL and headers for an image, using the source's `get_image_request` (with the page's
    /// context, if any) when it has one.
    fn image_request_ctx(
        &self,
        url: &str,
        context: Option<&HashMap<String, String>>,
    ) -> Result<ImageRequest, CoreError> {
        let default = || {
            let mut headers = HashMap::new();
            headers.insert(
                "User-Agent".to_string(),
                crate::http::SOURCE_USER_AGENT.to_string(),
            );
            if let Some(base) = &self.manifest.base_url {
                headers.insert(
                    "Referer".to_string(),
                    format!("{}/", base.trim_end_matches('/')),
                );
            }
            ImageRequest {
                url: url.to_string(),
                headers,
            }
        };
        if !self.has_export("get_image_request") {
            return Ok(default());
        }
        // The export returns the descriptor of a net request it built; read it before the
        // descriptor store is cleared.
        let mut inner = self.inner.lock().unwrap();
        let Inner { store, instance } = &mut *inner;
        let func = instance
            .get_typed_func::<(i32, i32), i32>(&*store, "get_image_request")
            .map_err(|e| CoreError::Source(e.to_string()))?;
        let url_rid = store.data_mut().store.store(StoreItem::Encoded(
            postcard::to_allocvec(&url.to_string()).unwrap_or_default(),
        ));
        let ctx_rid = match context {
            Some(c) => store.data_mut().store.store(StoreItem::Encoded(
                postcard::to_allocvec(c).unwrap_or_default(),
            )),
            None => -1,
        };
        let ret = func.call(&mut *store, (url_rid, ctx_rid));
        let out = match ret {
            Err(e) => Err(CoreError::Source(format!("get_image_request crashed: {e}"))),
            Ok(ret) => read_result(store, instance, "get_image_request", ret).and_then(|b| {
                let rid: i32 = Self::decode("get_image_request", &b)?;
                let req = store
                    .data_mut()
                    .store
                    .get_mut(rid)
                    .and_then(|i| i.as_request())
                    .ok_or_else(|| CoreError::Source("get_image_request: no request".into()))?;
                let mut headers: HashMap<String, String> = req
                    .headers
                    .iter()
                    .filter_map(|(k, v)| Some((k.to_string(), v.to_str().ok()?.to_string())))
                    .collect();
                if !headers.keys().any(|k| k.eq_ignore_ascii_case("user-agent")) {
                    headers.insert(
                        "User-Agent".into(),
                        crate::http::SOURCE_USER_AGENT.to_string(),
                    );
                }
                Ok(ImageRequest {
                    url: req
                        .url
                        .as_ref()
                        .map(|u| u.to_string())
                        .unwrap_or_else(|| url.to_string()),
                    headers,
                })
            }),
        };
        store.data_mut().store.end_call();
        if let Some(url) = store.data_mut().challenge.take() {
            return Err(CoreError::Challenge(url));
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A source that starts JavaScript once and uses it in every call, as those with their own code in JavaScript do.
    /// It has nothing to return: "not implemented" (-2) says its engine is there, "didn't work" (-5) that it's gone.
    const KEEPS_ITS_ENGINE: &str = r#"(module
        (import "js" "context_create" (func $create (result i32)))
        (import "js" "context_eval" (func $eval (param i32 i32 i32) (result i32)))
        (memory (export "memory") 1)
        (data (i32.const 16) "n = 1")
        (global $js (mut i32) (i32.const 0))
        (func (export "start") (global.set $js (call $create)))
        (func $use (result i32)
            (if (result i32) (i32.lt_s (call $eval (global.get $js) (i32.const 16) (i32.const 5)) (i32.const 0))
                (then (i32.const -5)) (else (i32.const -2))))
        (func (export "get_search_manga_list") (param i32 i32 i32) (result i32) (call $use))
        (func (export "get_image_request") (param i32 i32) (result i32) (call $use)))"#;

    #[test]
    fn a_source_keeps_its_javascript_whatever_is_called_in_between() {
        let source = WasmSource::new(
            &Package {
                manifest: SourceManifest {
                    id: "en.test".into(),
                    name: "Test".into(),
                    version: 1,
                    languages: vec!["en".into()],
                    content_rating: crate::SourceContentRating::Safe,
                    base_url: None,
                },
                listings: vec![],
                wasm: wat::parse_str(KEEPS_ITS_ENGINE).unwrap(),
                filters_json: None,
                settings_json: None,
            },
            None,
        )
        .unwrap();
        let there = |e: CoreError| assert!(e.to_string().contains("not implemented"), "{e}");
        there(source.search(None, 1, &[]).unwrap_err());
        there(source.search(None, 1, &[]).unwrap_err());
        // Loading a cover went another way, which threw the engine out (found in the app, 28 Dec).
        there(
            source
                .image_request("https://example.org/1.jpg")
                .unwrap_err(),
        );
        there(source.search(None, 1, &[]).unwrap_err());
    }
}
