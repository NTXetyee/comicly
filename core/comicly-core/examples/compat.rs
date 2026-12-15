//! Source compatibility runner: checks which sites work in Comicly through Aidoku source lists.
//!
//! It names no sites or lists itself; both come from input files:
//!
//! ```text
//! cargo run --release --example compat -- --sites sites.json --lists lists.json --out results \
//!     [--query "one piece"] [--timeout 60] [--only <site name substring>]
//! ```
//!
//! `sites.json`: `[{"name": "...", "url": "https://...", "category": "manga", "aliases": ["https://..."]}]`
//! (`category` and `aliases` optional). `lists.json`: `["https://.../index.min.json", ...]` or
//! `[{"url": "...", "name": "..."}]`.
//!
//! For each site it finds sources whose base URL is on the same domain, downloads the first
//! match's package, reads which host imports its WASM needs (js and canvas are stubs in Comicly),
//! installs it into a throwaway core and runs, each with a timeout: search (falling back to a
//! browse without a query, then the first listing), details + chapters,
//! pages of one chapter. Writes `results.json` and `results.md` to `--out`.

use comicly_core::{Chapter, Core, CoreConfig, CoreError};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};
use std::io::Read;
use std::sync::mpsc;
use std::time::{Duration, Instant};

#[derive(Deserialize, Clone)]
struct Site {
    name: String,
    url: String,
    #[serde(default)]
    category: Option<String>,
    #[serde(default)]
    aliases: Vec<String>,
}

#[derive(Deserialize)]
#[serde(untagged)]
enum ListRef {
    Url(String),
    Named { url: String },
}

impl ListRef {
    fn url(&self) -> &str {
        match self {
            ListRef::Url(u) | ListRef::Named { url: u } => u,
        }
    }
}

/// A source as read from a list (the runner reads lists itself to get download URLs).
#[derive(Clone, Debug)]
struct Entry {
    id: String,
    name: String,
    version: u32,
    base_url: Option<String>,
    download_url: String,
    list_name: String,
}

#[derive(Serialize, Clone, Debug, Default)]
struct StepResult {
    ok: bool,
    ms: u128,
    detail: String,
}

#[derive(Serialize, Clone, Debug, Default)]
struct SiteResult {
    site: String,
    url: String,
    category: Option<String>,
    /// "id vN (list)" of the tested source; None when no source matched.
    source: Option<String>,
    /// Other matching sources, not tested.
    other_sources: Vec<String>,
    /// Host import modules the package uses beyond the always-supported ones.
    imports: Vec<String>,
    steps: BTreeMap<String, StepResult>,
    notes: Vec<String>,
}

const STEPS: [&str; 5] = ["install", "search", "details", "chapters", "pages"];

fn main() {
    if let Err(e) = run() {
        eprintln!("error: {e}");
        std::process::exit(1);
    }
}

fn arg(args: &[String], name: &str) -> Option<String> {
    args.iter()
        .position(|a| a == name)
        .and_then(|i| args.get(i + 1).cloned())
}

fn run() -> Result<(), String> {
    let args: Vec<String> = std::env::args().collect();
    let sites_path = arg(&args, "--sites").ok_or("--sites <sites.json> is required")?;
    let lists_path = arg(&args, "--lists").ok_or("--lists <lists.json> is required")?;
    let out = arg(&args, "--out").unwrap_or_else(|| "compat-results".into());
    let query = arg(&args, "--query").unwrap_or_else(|| "one piece".into());
    let timeout = Duration::from_secs(
        arg(&args, "--timeout")
            .and_then(|t| t.parse().ok())
            .unwrap_or(60),
    );
    let only = arg(&args, "--only").map(|s| s.to_lowercase());

    let read = |p: &str| std::fs::read(p).map_err(|e| format!("{p}: {e}"));
    let mut sites: Vec<Site> =
        serde_json::from_slice(&read(&sites_path)?).map_err(|e| format!("{sites_path}: {e}"))?;
    if let Some(o) = &only {
        sites.retain(|s| s.name.to_lowercase().contains(o));
    }
    let lists: Vec<ListRef> =
        serde_json::from_slice(&read(&lists_path)?).map_err(|e| format!("{lists_path}: {e}"))?;

    let mut entries = Vec::new();
    let mut list_errors = Vec::new();
    for l in &lists {
        match fetch_list(l.url()) {
            Ok(mut e) => {
                eprintln!("list {}: {} sources", l.url(), e.len());
                entries.append(&mut e);
            }
            Err(e) => {
                eprintln!("list {}: {e}", l.url());
                list_errors.push(format!("{}: {e}", l.url()));
            }
        }
    }

    let mut results = Vec::new();
    for site in &sites {
        eprintln!("== {} ({})", site.name, site.url);
        let r = check_site(site, &entries, &query, timeout);
        eprintln!("   {}", summary_line(&r));
        results.push(r);
    }

    std::fs::create_dir_all(&out).map_err(|e| format!("{out}: {e}"))?;
    let json = serde_json::json!({
        "query": query,
        "timeout_secs": timeout.as_secs(),
        "lists": lists.iter().map(|l| l.url()).collect::<Vec<_>>(),
        "list_errors": list_errors,
        "core_version": comicly_core::core_version(),
        "results": results,
    });
    std::fs::write(
        format!("{out}/results.json"),
        serde_json::to_vec_pretty(&json).unwrap(),
    )
    .map_err(|e| e.to_string())?;
    std::fs::write(
        format!("{out}/results.md"),
        markdown(&results, &query, &list_errors),
    )
    .map_err(|e| e.to_string())?;
    eprintln!("wrote {out}/results.json and {out}/results.md");
    Ok(())
}

// ---- lists and matching -----------------------------------------------------------------------

fn http() -> reqwest::blocking::Client {
    reqwest::blocking::Client::builder()
        .user_agent(concat!("Comicly-compat/", env!("CARGO_PKG_VERSION")))
        .timeout(Duration::from_secs(120))
        .build()
        .expect("http client")
}

fn get(url: &str) -> Result<Vec<u8>, String> {
    let r = http().get(url).send().map_err(|e| e.to_string())?;
    if !r.status().is_success() {
        return Err(format!("HTTP {}", r.status().as_u16()));
    }
    r.bytes().map(|b| b.to_vec()).map_err(|e| e.to_string())
}

fn fetch_list(url: &str) -> Result<Vec<Entry>, String> {
    let v: serde_json::Value =
        serde_json::from_slice(&get(url)?).map_err(|e| format!("not JSON: {e}"))?;
    let base = url::Url::parse(url).map_err(|e| e.to_string())?;
    let join = |p: &str| base.join(p).map(|u| u.to_string()).unwrap_or(p.into());
    let list_name = v
        .get("name")
        .and_then(|n| n.as_str())
        .map(String::from)
        .unwrap_or_else(|| base.host_str().unwrap_or(url).to_string());
    let items = v
        .get("sources")
        .or(Some(&v))
        .and_then(|s| s.as_array())
        .ok_or("no sources array")?;
    Ok(items
        .iter()
        .filter_map(|s| {
            let str_of = |k: &str| s.get(k).and_then(|x| x.as_str()).map(String::from);
            let download =
                str_of("downloadURL").or_else(|| str_of("file").map(|f| format!("sources/{f}")))?;
            Some(Entry {
                id: str_of("id")?,
                name: str_of("name").unwrap_or_default(),
                version: s.get("version").and_then(|x| x.as_u64()).unwrap_or(0) as u32,
                base_url: str_of("baseURL"),
                download_url: join(&download),
                list_name: list_name.clone(),
            })
        })
        .collect())
}

/// Registrable-ish domain: host without "www." / "m.", and only the last two labels (three for
/// hosts like "example.co.uk").
fn domain(url: &str) -> Option<String> {
    let with_scheme = if url.contains("://") {
        url.to_string()
    } else {
        format!("https://{url}")
    };
    let host = url::Url::parse(&with_scheme)
        .ok()?
        .host_str()?
        .to_lowercase();
    let labels: Vec<&str> = host.split('.').filter(|l| !l.is_empty()).collect();
    if labels.len() < 2 {
        return Some(host);
    }
    let short_sld = labels[labels.len() - 2].len() <= 3 && labels[labels.len() - 1].len() == 2;
    let keep = if short_sld && labels.len() >= 3 { 3 } else { 2 };
    Some(labels[labels.len() - keep..].join("."))
}

fn matches<'a>(site: &Site, entries: &'a [Entry]) -> Vec<&'a Entry> {
    let wanted: BTreeSet<String> = std::iter::once(&site.url)
        .chain(site.aliases.iter())
        .filter_map(|u| domain(u))
        .collect();
    let mut found: Vec<&Entry> = entries
        .iter()
        .filter(|e| {
            e.base_url
                .as_deref()
                .and_then(domain)
                .is_some_and(|d| wanted.contains(&d))
        })
        .collect();
    // Prefer the newest version, then English, then the shortest id.
    found.sort_by_key(|e| {
        (
            std::cmp::Reverse(e.version),
            !e.id.starts_with("en."),
            e.id.len(),
        )
    });
    found.dedup_by(|a, b| a.id == b.id);
    found
}

// ---- package inspection -----------------------------------------------------------------------

/// Host import modules the package's WASM uses, beyond std/env/net/html/defaults.
fn extra_imports(aix: &[u8]) -> Result<Vec<String>, String> {
    let mut zip = zip::ZipArchive::new(std::io::Cursor::new(aix)).map_err(|e| e.to_string())?;
    let mut wasm = Vec::new();
    zip.by_name("Payload/main.wasm")
        .map_err(|e| e.to_string())?
        .read_to_end(&mut wasm)
        .map_err(|e| e.to_string())?;
    let module =
        wasmi::Module::new(&wasmi::Engine::default(), &wasm[..]).map_err(|e| e.to_string())?;
    let supported = ["std", "env", "net", "html", "defaults"];
    let mut extra: BTreeSet<String> = BTreeSet::new();
    for i in module.imports() {
        if !supported.contains(&i.module()) {
            extra.insert(i.module().to_string());
        }
    }
    Ok(extra.into_iter().collect())
}

// ---- checks -----------------------------------------------------------------------------------

/// Runs `f` on a thread and waits at most `timeout`. A timed-out call keeps running detached.
fn timed<T: Send + 'static>(
    timeout: Duration,
    f: impl FnOnce() -> Result<T, CoreError> + Send + 'static,
) -> (Result<T, String>, u128) {
    let (tx, rx) = mpsc::channel();
    let start = Instant::now();
    std::thread::spawn(move || {
        let _ = tx.send(f());
    });
    let r = match rx.recv_timeout(timeout) {
        Ok(r) => r.map_err(|e| e.to_string()),
        Err(_) => Err(format!("timed out after {}s", timeout.as_secs())),
    };
    (r, start.elapsed().as_millis())
}

fn step<T>(
    r: &mut SiteResult,
    name: &str,
    res: (Result<T, String>, u128),
    ok_detail: impl FnOnce(&T) -> String,
) -> Option<T> {
    let (res, ms) = res;
    let (ok, detail, value) = match res {
        Ok(v) => (true, ok_detail(&v), Some(v)),
        Err(e) => (false, e, None),
    };
    r.steps.insert(name.into(), StepResult { ok, ms, detail });
    value
}

fn check_site(site: &Site, entries: &[Entry], query: &str, timeout: Duration) -> SiteResult {
    let mut r = SiteResult {
        site: site.name.clone(),
        url: site.url.clone(),
        category: site.category.clone(),
        ..Default::default()
    };
    let found = matches(site, entries);
    let Some(entry) = found.first() else {
        r.notes.push("no source in the given lists".into());
        return r;
    };
    r.source = Some(format!(
        "{} ({} v{}, {})",
        entry.name, entry.id, entry.version, entry.list_name
    ));
    r.other_sources = found[1..]
        .iter()
        .map(|e| format!("{} v{} ({})", e.id, e.version, e.list_name))
        .collect();

    let dir = match tempfile::tempdir() {
        Ok(d) => d,
        Err(e) => {
            r.notes.push(format!("tempdir: {e}"));
            return r;
        }
    };
    let core = match Core::new(CoreConfig {
        data_dir: dir.path().to_string_lossy().into(),
        demo_sources: false,
    }) {
        Ok(c) => c,
        Err(e) => {
            r.notes.push(format!("core: {e}"));
            return r;
        }
    };

    // install (download, inspect imports, install the package)
    let dl = entry.download_url.clone();
    let t = Instant::now();
    let pkg = match get(&dl) {
        Ok(b) => b,
        Err(e) => {
            r.steps.insert(
                "install".into(),
                StepResult {
                    ok: false,
                    ms: t.elapsed().as_millis(),
                    detail: format!("download: {e}"),
                },
            );
            return finish(r);
        }
    };
    match extra_imports(&pkg) {
        Ok(i) => r.imports = i,
        Err(e) => r.notes.push(format!("couldn't read imports: {e}")),
    }
    let c = core.clone();
    let id = entry.id.clone();
    let Some(_) = step(
        &mut r,
        "install",
        timed(timeout, move || c.install_source_package(pkg)),
        |i| format!("v{}", i.version),
    ) else {
        return finish(r);
    };

    // search; when the query finds nothing, browse without a query, then the first listing
    let (c, sid, q) = (core.clone(), id.clone(), query.to_string());
    let page = step(
        &mut r,
        "search",
        timed(timeout, move || {
            let p = c.browse(sid.clone(), None, Some(q), vec![], 1)?;
            if !p.items.is_empty() {
                return Ok((p, "query"));
            }
            if let Ok(all) = c.browse(sid.clone(), None, None, vec![], 1) {
                if !all.items.is_empty() {
                    return Ok((all, "browse without query"));
                }
            }
            let first = c.source_listings(sid.clone())?.into_iter().next();
            match first {
                Some(l) => Ok((c.browse(sid, Some(l.id), None, vec![], 1)?, "first listing")),
                None => Ok((p, "query")),
            }
        }),
        |(p, via)| format!("{} results via {via}", p.items.len()),
    );
    let Some((page, _)) = page else {
        return finish(r);
    };
    if page.items.is_empty() {
        r.steps.get_mut("search").unwrap().ok = false;
        r.steps.get_mut("search").unwrap().detail = "no results".into();
        return finish(r);
    }

    // details + chapters: try up to three results until one has readable chapters
    let mut chosen: Option<(String, Chapter)> = None;
    for item in page.items.iter().take(3) {
        let (c, sid, key) = (core.clone(), id.clone(), item.key.clone());
        let got = step(
            &mut r,
            "details",
            timed(timeout, move || c.manga_with_chapters(sid, key)),
            |m| format!("\"{}\", {} chapters", m.details.title, m.chapters.len()),
        );
        let Some(m) = got else { break };
        let readable = m.chapters.iter().find(|c| !c.locked).cloned();
        r.steps.insert(
            "chapters".into(),
            StepResult {
                ok: readable.is_some(),
                ms: 0,
                detail: match &readable {
                    Some(_) => format!("{} chapters", m.chapters.len()),
                    None if m.chapters.is_empty() => "no chapters".into(),
                    None => "all chapters locked".into(),
                },
            },
        );
        if let Some(ch) = readable {
            chosen = Some((item.key.clone(), ch));
            break;
        }
    }
    let Some((key, chapter)) = chosen else {
        return finish(r);
    };

    // pages
    let (c, sid) = (core.clone(), id.clone());
    step(
        &mut r,
        "pages",
        timed(timeout, move || c.pages(sid, key, chapter)),
        |p| {
            let images = p.iter().filter(|p| p.url.is_some()).count();
            format!("{} pages ({images} images)", p.len())
        },
    );
    drop(core);
    finish(r)
}

/// Adds notes derived from the errors and imports.
fn finish(mut r: SiteResult) -> SiteResult {
    let errors: String = r
        .steps
        .values()
        .filter(|s| !s.ok)
        .map(|s| s.detail.to_lowercase())
        .collect::<Vec<_>>()
        .join(" | ");
    let mut add = |n: &str| {
        if !r.notes.iter().any(|x| x == n) {
            r.notes.push(n.to_string());
        }
    };
    if r.imports.iter().any(|i| i == "js") {
        add("uses js (stubbed)");
    }
    if r.imports.iter().any(|i| i == "canvas") {
        add("uses canvas (stubbed)");
    }
    if errors.contains("javascript") || errors.contains("js::") {
        add("failed on js");
    }
    if errors.contains("canvas") {
        add("failed on canvas");
    }
    if errors.contains("cloudflare") || errors.contains("403") || errors.contains("just a moment") {
        add("likely Cloudflare / blocked");
    }
    if errors.contains("timed out") {
        add("timeout");
    }
    r
}

fn verdict(r: &SiteResult) -> &'static str {
    if r.source.is_none() {
        return "no source";
    }
    if STEPS.iter().all(|s| r.steps.get(*s).is_some_and(|x| x.ok)) {
        "works"
    } else if r.steps.get("search").is_some_and(|x| x.ok) {
        "partial"
    } else {
        "fails"
    }
}

fn summary_line(r: &SiteResult) -> String {
    let steps: Vec<String> = STEPS
        .iter()
        .map(|s| match r.steps.get(*s) {
            Some(x) if x.ok => format!("{s} ok"),
            Some(x) => format!("{s} FAIL ({})", x.detail),
            None => format!("{s} -"),
        })
        .collect();
    format!("{}: {}", verdict(r), steps.join(", "))
}

fn cell(s: &str) -> String {
    let s = s.replace('|', "\\|").replace('\n', " ");
    if s.chars().count() > 80 {
        format!("{}…", s.chars().take(80).collect::<String>())
    } else {
        s
    }
}

fn markdown(results: &[SiteResult], query: &str, list_errors: &[String]) -> String {
    let mut md = String::new();
    let count = |v: &str| results.iter().filter(|r| verdict(r) == v).count();
    md.push_str("# Source compatibility\n\n");
    md.push_str(&format!(
        "Core {} · query \"{query}\" · {} sites: **{} work**, {} partial, {} fail, {} without a source.\n\n",
        comicly_core::core_version(),
        results.len(),
        count("works"),
        count("partial"),
        count("fails"),
        count("no source"),
    ));
    let mut imports: BTreeMap<&str, usize> = BTreeMap::new();
    for r in results {
        for i in &r.imports {
            *imports.entry(i.as_str()).or_default() += 1;
        }
    }
    if !imports.is_empty() {
        md.push_str("Stubbed or unknown imports used by tested sources: ");
        md.push_str(
            &imports
                .iter()
                .map(|(k, v)| format!("`{k}` ×{v}"))
                .collect::<Vec<_>>()
                .join(", "),
        );
        md.push_str("\n\n");
    }
    for e in list_errors {
        md.push_str(&format!("List error: {}\n\n", cell(e)));
    }
    md.push_str(
        "| Site | Verdict | Source | Install | Search | Details | Chapters | Pages | Notes |\n",
    );
    md.push_str("|---|---|---|---|---|---|---|---|---|\n");
    for r in results {
        let step_cell = |s: &str| match r.steps.get(s) {
            Some(x) if x.ok => format!("✅ {}", cell(&x.detail)),
            Some(x) => format!("❌ {}", cell(&x.detail)),
            None => "–".into(),
        };
        let mut notes = r.notes.clone();
        if !r.other_sources.is_empty() {
            notes.push(format!("also: {}", r.other_sources.join(", ")));
        }
        md.push_str(&format!(
            "| [{}]({}) | {} | {} | {} | {} | {} | {} | {} | {} |\n",
            cell(&r.site),
            r.url,
            verdict(r),
            cell(r.source.as_deref().unwrap_or("–")),
            step_cell("install"),
            step_cell("search"),
            step_cell("details"),
            step_cell("chapters"),
            step_cell("pages"),
            cell(&notes.join("; ")),
        ));
    }
    md
}
