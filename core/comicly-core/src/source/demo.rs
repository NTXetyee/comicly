//! A deterministic built-in source for previews and tests, available only with
//! `Core::in_memory()` or `CoreConfig.demo_sources`. It never touches the network except for
//! its cover URLs, which point at placehold.co images.

use super::{list::ListEntry, Source, SourceManifest};
use crate::{
    Chapter, ContentRating, CoreError, Filter, FilterKind, FilterValue, ImageRequest, Listing,
    ListingKind, MangaDetails, MangaPage, MangaStatus, MangaSummary, Page, SourceContentRating,
    Viewer,
};
use std::collections::HashMap;

pub const LIST_URL: &str = "comicly-demo://list";
pub const LIST_NAME: &str = "Comicly Demo";
/// Installed by default in demo mode (at version 1, so an update to 2 is offered).
pub const MAIN_ID: &str = "comicly.demo";
pub const SECOND_ID: &str = "comicly.demo-ja";
const PAGE: usize = 20;
const COUNT: usize = 64;
const GENRES: [&str; 6] = ["Action", "Comedy", "Drama", "Fantasy", "Romance", "Sci-Fi"];
const ADJ: [&str; 8] = [
    "Silent", "Crimson", "Last", "Hidden", "Endless", "Lunar", "Broken", "Golden",
];
const NOUN: [&str; 8] = [
    "Blade", "Garden", "Kingdom", "Signal", "Tide", "Archive", "Harbor", "Comet",
];

pub fn manifest(id: &str, version: u32) -> Option<SourceManifest> {
    let (name, lang) = match id {
        MAIN_ID => ("Demo", "en"),
        SECOND_ID => ("Demo (日本語)", "ja"),
        _ => return None,
    };
    Some(SourceManifest {
        id: id.into(),
        name: name.into(),
        version,
        languages: vec![lang.into()],
        content_rating: SourceContentRating::Safe,
        base_url: Some("https://demo.comicly.invalid".into()),
    })
}

/// Entries of the demo source list.
pub fn list_entries() -> Vec<ListEntry> {
    [(MAIN_ID, 2), (SECOND_ID, 1)]
        .into_iter()
        .map(|(id, v)| ListEntry {
            manifest: manifest(id, v).unwrap(),
            icon_url: Some(cover_url(0, "D")),
            download_url: format!("comicly-demo://{id}"),
        })
        .collect()
}

pub struct DemoSource {
    manifest: SourceManifest,
}

impl DemoSource {
    pub fn new(manifest: SourceManifest) -> Self {
        Self { manifest }
    }

    fn lang_prefix(&self) -> &str {
        if self.manifest.id == SECOND_ID {
            "ja "
        } else {
            ""
        }
    }

    fn summary(&self, i: usize) -> MangaSummary {
        MangaSummary {
            source_id: self.manifest.id.clone(),
            key: format!("demo-{i}"),
            title: self.title(i),
            cover_url: Some(cover_url(i, &(i + 1).to_string())),
            in_library: None,
        }
    }

    fn title(&self, i: usize) -> String {
        format!(
            "{}The {} {}{}",
            self.lang_prefix(),
            ADJ[i % 8],
            NOUN[(i / 8) % 8],
            if i >= 64 {
                format!(" {}", i / 64 + 1)
            } else {
                String::new()
            }
        )
    }

    fn page(&self, mut idx: Vec<usize>, page: u32) -> MangaPage {
        let start = (page.max(1) as usize - 1) * PAGE;
        let has_next = idx.len() > start + PAGE;
        idx = idx.into_iter().skip(start).take(PAGE).collect();
        MangaPage {
            items: idx.into_iter().map(|i| self.summary(i)).collect(),
            has_next,
        }
    }
}

fn cover_url(i: usize, text: &str) -> String {
    let shades = ["1d2410", "2a3317", "11170a", "33401c"];
    format!(
        "https://placehold.co/300x450/{}/9fc131/png?text={text}",
        shades[i % 4]
    )
}

fn genre(i: usize) -> &'static str {
    GENRES[i % GENRES.len()]
}

fn completed(i: usize) -> bool {
    i.is_multiple_of(3)
}

fn chapter_count(i: usize) -> usize {
    5 + (i * 7) % 40
}

fn index_of(key: &str) -> Result<usize, CoreError> {
    key.strip_prefix("demo-")
        .and_then(|n| n.parse().ok())
        .filter(|n| *n < COUNT)
        .ok_or_else(|| CoreError::Source(format!("unknown title {key}")))
}

impl Source for DemoSource {
    fn manifest(&self) -> &SourceManifest {
        &self.manifest
    }

    fn listings(&self) -> Result<Vec<Listing>, CoreError> {
        Ok(vec![
            Listing {
                id: "popular".into(),
                name: "Popular".into(),
                kind: ListingKind::Default,
            },
            Listing {
                id: "latest".into(),
                name: "Latest".into(),
                kind: ListingKind::Default,
            },
        ])
    }

    fn filters(&self) -> Result<Vec<Filter>, CoreError> {
        Ok(vec![
            Filter {
                id: "sort".into(),
                title: Some("Sort".into()),
                hide_from_header: false,
                kind: FilterKind::Sort {
                    can_ascend: true,
                    options: vec!["Popularity".into(), "Title".into(), "Latest".into()],
                    default_index: Some(0),
                    default_ascending: false,
                },
            },
            Filter {
                id: "genre".into(),
                title: Some("Genre".into()),
                hide_from_header: false,
                kind: FilterKind::Select {
                    is_genre: true,
                    uses_tag_style: true,
                    options: std::iter::once("Any")
                        .chain(GENRES)
                        .map(String::from)
                        .collect(),
                    ids: Some(
                        std::iter::once("")
                            .chain(GENRES)
                            .map(|g| g.to_lowercase())
                            .collect(),
                    ),
                    default_value: Some(String::new()),
                },
            },
            Filter {
                id: "completed".into(),
                title: None,
                hide_from_header: false,
                kind: FilterKind::Check {
                    name: Some("Completed only".into()),
                    can_exclude: false,
                    default_value: None,
                },
            },
            Filter {
                id: "note".into(),
                title: None,
                hide_from_header: true,
                kind: FilterKind::Note {
                    content: "Demo data for previews and tests.".into(),
                },
            },
        ])
    }

    fn search(
        &self,
        query: Option<&str>,
        page: u32,
        filters: &[FilterValue],
    ) -> Result<MangaPage, CoreError> {
        let q = query.unwrap_or("").trim().to_lowercase();
        let mut idx: Vec<usize> = (0..COUNT)
            .filter(|i| q.is_empty() || self.title(*i).to_lowercase().contains(&q))
            .collect();
        for f in filters {
            match f {
                FilterValue::Select { id, value } if id == "genre" && !value.is_empty() => {
                    idx.retain(|i| genre(*i).eq_ignore_ascii_case(value))
                }
                FilterValue::Check { id, value } if id == "completed" && *value == 1 => {
                    idx.retain(|i| completed(*i))
                }
                FilterValue::Sort {
                    id,
                    index,
                    ascending,
                } if id == "sort" => {
                    match index {
                        1 => idx.sort_by_key(|i| self.title(*i)),
                        2 => idx.sort_by_key(|i| std::cmp::Reverse(*i)),
                        _ => {}
                    }
                    if *ascending {
                        idx.reverse();
                    }
                }
                _ => {}
            }
        }
        Ok(self.page(idx, page))
    }

    fn listing(&self, listing: &Listing, page: u32) -> Result<MangaPage, CoreError> {
        let idx: Vec<usize> = match listing.id.as_str() {
            "latest" => (0..COUNT).rev().collect(),
            "popular" => (0..COUNT).collect(),
            other => return Err(CoreError::Source(format!("unknown listing {other}"))),
        };
        Ok(self.page(idx, page))
    }

    fn manga(
        &self,
        known: &MangaDetails,
        _details: bool,
        chapters: bool,
    ) -> Result<(MangaDetails, Option<Vec<Chapter>>), CoreError> {
        let i = index_of(&known.key)?;
        let s = self.summary(i);
        let details = MangaDetails {
            source_id: self.manifest.id.clone(),
            key: s.key.clone(),
            title: s.title.clone(),
            authors: vec![format!("Author {}", i % 5 + 1)],
            artists: vec![format!("Artist {}", i % 4 + 1)],
            description: Some(format!(
                "{} is a demo title from Comicly's built-in demo source. Its data is generated, not real.",
                s.title
            )),
            tags: vec![genre(i).into(), GENRES[(i + 2) % GENRES.len()].into()],
            status: if completed(i) {
                MangaStatus::Completed
            } else {
                MangaStatus::Ongoing
            },
            content_rating: ContentRating::Safe,
            viewer: if i % 4 == 0 {
                Viewer::Webtoon
            } else {
                Viewer::RightToLeft
            },
            cover_url: s.cover_url,
            url: Some(format!("https://demo.comicly.invalid/title/{i}")),
            in_library: None,
        };
        let chapters = chapters.then(|| {
            let n = chapter_count(i);
            (1..=n)
                .rev()
                .map(|c| Chapter {
                    key: format!("demo-{i}-{c}"),
                    title: (c % 5 == 1).then(|| format!("Arc {}", c / 5 + 1)),
                    number: Some(c as f32),
                    volume: Some(((c - 1) / 10 + 1) as f32),
                    date_uploaded: Some(1_765_000_000 - ((n - c) as i64) * 7 * 86_400),
                    scanlators: vec!["Demo Scans".into()],
                    lang: self.manifest.languages.first().cloned(),
                    url: Some(format!("https://demo.comicly.invalid/title/{i}/{c}")),
                    thumbnail: None,
                    locked: false,
                })
                .collect()
        });
        Ok((details, chapters))
    }

    fn pages(&self, manga: &MangaDetails, chapter: &Chapter) -> Result<Vec<Page>, CoreError> {
        let i = index_of(&manga.key)?;
        let n = 6 + (i % 5) as u32;
        let headers = self.image_request("")?.headers;
        let mut pages: Vec<Page> = (0..n)
            .map(|p| Page {
                index: p,
                url: Some(format!(
                    "https://placehold.co/800x1200/11170a/9fc131/png?text={}+%C2%B7+{}",
                    chapter.key,
                    p + 1
                )),
                text: None,
                headers: headers.clone(),
                thumbnail: None,
                description: None,
            })
            .collect();
        pages.push(Page {
            index: n,
            url: None,
            text: Some(format!("# End of {}\n\nDemo text page.", chapter.key)),
            headers: HashMap::new(),
            thumbnail: None,
            description: None,
        });
        Ok(pages)
    }

    fn image_request(&self, url: &str) -> Result<ImageRequest, CoreError> {
        Ok(ImageRequest {
            url: url.to_string(),
            headers: HashMap::from([(
                "Referer".to_string(),
                "https://demo.comicly.invalid/".to_string(),
            )]),
        })
    }
}
