//! Fetches `{base}/list` (base from the "base" default) and returns one title per
//! `key|title` line. Used to test networking, cookies and challenge detection.
#![no_std]
use aidoku::{
	alloc::{String, Vec},
	imports::{defaults::defaults_get, net::Request},
	prelude::*,
	Chapter, FilterValue, Manga, MangaPageResult, Page, Result, Source,
};

struct NetTest;

impl Source for NetTest {
	fn new() -> Self {
		Self
	}

	fn get_search_manga_list(
		&self,
		_query: Option<String>,
		_page: i32,
		_filters: Vec<FilterValue>,
	) -> Result<MangaPageResult> {
		let base: String = defaults_get("base").unwrap_or_default();
		let body = Request::get(format!("{base}/list"))?.string()?;
		let entries = body
			.lines()
			.filter_map(|l| {
				let (key, title) = l.split_once('|')?;
				Some(Manga {
					key: key.into(),
					title: title.into(),
					..Default::default()
				})
			})
			.collect();
		Ok(MangaPageResult {
			entries,
			has_next_page: false,
		})
	}

	fn get_manga_update(&self, manga: Manga, _details: bool, _chapters: bool) -> Result<Manga> {
		Ok(manga)
	}

	fn get_page_list(&self, _manga: Manga, _chapter: Chapter) -> Result<Vec<Page>> {
		Ok(Vec::new())
	}
}

register_source!(NetTest);
