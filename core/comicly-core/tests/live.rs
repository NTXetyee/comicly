//! Live test against a real source list and source. Ignored by default, and skipped unless
//! both are given (the repository names none):
//! `COMICLY_LIVE_LIST=<list url> COMICLY_LIVE_SOURCE=<source id> cargo test --test live -- --ignored --nocapture`
//! `COMICLY_LIVE_QUERY` sets the search (default "one piece"); pick a title with readable chapters.

use comicly_core::{Core, CoreConfig};

#[test]
#[ignore]
fn live_search_details_pages_library() {
    let (Ok(list), Ok(id)) = (
        std::env::var("COMICLY_LIVE_LIST"),
        std::env::var("COMICLY_LIVE_SOURCE"),
    ) else {
        eprintln!("skipped: set COMICLY_LIVE_LIST and COMICLY_LIVE_SOURCE");
        return;
    };
    let query = std::env::var("COMICLY_LIVE_QUERY").unwrap_or_else(|_| "one piece".into());
    let dir = tempfile::tempdir().unwrap();
    let core = Core::new(CoreConfig {
        data_dir: dir.path().to_string_lossy().into(),
        demo_sources: false,
    })
    .unwrap();
    assert!(core.source_lists().unwrap().is_empty());
    let l = core.add_source_list(list).unwrap();
    println!("list: {} ({} sources)", l.name, l.source_count);
    let info = core.install_source(id.clone()).unwrap();
    println!("installed {} v{}", info.name, info.version);
    let listings = core.source_listings(id.clone()).unwrap();
    println!("listings: {listings:?}");
    println!(
        "filters: {}",
        core.source_filters(id.clone()).unwrap().len()
    );

    let t = std::time::Instant::now();
    let results = core.global_search(query).unwrap();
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
