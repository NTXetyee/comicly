//! Live test against the Comicly Official list and its first real source (MangaDex). Ignored by default
//! (needs the network and the published list):
//! `cargo test --test live -- --ignored --nocapture`
//! `COMICLY_LIVE_LIST` overrides the list URL, `COMICLY_LIVE_SOURCE` the source id,
//! `COMICLY_LIVE_QUERY` the search (default: a title with English chapters on MangaDex).

use comicly_core::{Core, CoreConfig};

fn env_or(key: &str, default: &str) -> String {
    std::env::var(key).unwrap_or_else(|_| default.to_string())
}

#[test]
#[ignore]
fn official_search_details_library() {
    let id = env_or("COMICLY_LIVE_SOURCE", "en.mangadex");
    let dir = tempfile::tempdir().unwrap();
    let core = Core::new(CoreConfig {
        data_dir: dir.path().to_string_lossy().into(),
        demo_sources: false,
    })
    .unwrap();
    if let Ok(list) = std::env::var("COMICLY_LIVE_LIST") {
        core.add_source_list(list).unwrap();
    }
    for l in core.refresh_source_lists().unwrap() {
        println!(
            "list: {} ({} sources) {:?}",
            l.name, l.source_count, l.error
        );
    }
    let info = core.install_source(id.clone()).unwrap();
    println!("installed {} v{}", info.name, info.version);
    let listings = core.source_listings(id.clone()).unwrap();
    println!("listings: {listings:?}");
    println!(
        "filters: {}",
        core.source_filters(id.clone()).unwrap().len()
    );

    let t = std::time::Instant::now();
    let results = core
        .global_search(env_or(
            "COMICLY_LIVE_QUERY",
            "I Met the Male Lead in Prison",
        ))
        .unwrap();
    println!("global search took {:?}", t.elapsed());
    let r = &results[0];
    assert!(r.error.is_none(), "search failed: {:?}", r.error);
    for m in r.items.iter().take(5) {
        println!("  {} [{}] {:?}", m.title, m.key, m.cover_url);
    }
    let first = r.items.first().expect("no results");

    let t = std::time::Instant::now();
    let full = core
        .manga_with_chapters(id.clone(), first.key.clone())
        .unwrap();
    println!("details+chapters took {:?}", t.elapsed());
    println!(
        "{} by {:?}; {:?}; {} tags; {} chapters; first {:?}",
        full.details.title,
        full.details.authors,
        full.details.status,
        full.details.tags.len(),
        full.chapters.len(),
        full.chapters.first()
    );
    assert!(!full.details.title.is_empty());
    assert!(!full.chapters.is_empty());
    let t = std::time::Instant::now();
    let pages = core
        .pages(id.clone(), first.key.clone(), full.chapters[0].clone())
        .unwrap();
    println!("pages took {:?}: {} pages", t.elapsed(), pages.len());
    if let Some(p) = pages.first() {
        println!("first page: {:?} {:?}", p.url, p.headers);
    }
    assert!(!pages.is_empty());
    assert!(pages.iter().all(|p| p.url.is_some() || p.text.is_some()));
    if let Some(cover) = &full.details.cover_url {
        println!(
            "cover: {:?}",
            core.image_request(id.clone(), cover.clone()).unwrap()
        );
    }

    core.record_opened(id.clone(), first.key.clone()).unwrap();
    let folder = core.create_folder("Weekly".into()).unwrap();
    let title_id = core
        .add_to_library(id, first.key.clone(), vec![folder.id])
        .unwrap();
    let lib = core.library(Some(folder.id)).unwrap();
    assert_eq!(lib[0].title_id, title_id);
    assert_eq!(core.history(10, 0).unwrap().len(), 1);
    println!("library: {:?}", lib[0]);
}
