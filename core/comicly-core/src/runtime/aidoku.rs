//! Mirrors of aidoku-rs's postcard-encoded structs (field order matters) and conversions to the
//! core's records.

use crate::{CoreError, FilterKind};
use serde::{Deserialize, Serialize};

#[derive(Serialize, Deserialize, Default, Clone, Copy, Debug, PartialEq)]
pub enum MangaStatus {
    #[default]
    Unknown,
    Ongoing,
    Completed,
    Cancelled,
    Hiatus,
}

#[derive(Serialize, Deserialize, Default, Clone, Copy, Debug, PartialEq)]
pub enum ContentRating {
    #[default]
    Unknown,
    Safe,
    Suggestive,
    Nsfw,
}

#[derive(Serialize, Deserialize, Default, Clone, Copy, Debug, PartialEq)]
pub enum Viewer {
    #[default]
    Unknown,
    LeftToRight,
    RightToLeft,
    Vertical,
    Webtoon,
}

#[derive(Serialize, Deserialize, Default, Clone, Copy, Debug, PartialEq)]
pub enum UpdateStrategy {
    #[default]
    Always,
    Never,
}

#[derive(Serialize, Deserialize, Default, Clone, Debug, PartialEq)]
pub struct Manga {
    pub key: String,
    pub title: String,
    pub cover: Option<String>,
    pub artists: Option<Vec<String>>,
    pub authors: Option<Vec<String>>,
    pub description: Option<String>,
    pub url: Option<String>,
    pub tags: Option<Vec<String>>,
    pub status: MangaStatus,
    pub content_rating: ContentRating,
    pub viewer: Viewer,
    pub update_strategy: UpdateStrategy,
    pub next_update_time: Option<i64>,
    pub chapters: Option<Vec<Chapter>>,
}

#[derive(Serialize, Deserialize, Default, Clone, Debug, PartialEq)]
pub struct Chapter {
    pub key: String,
    pub title: Option<String>,
    pub chapter_number: Option<f32>,
    pub volume_number: Option<f32>,
    pub date_uploaded: Option<i64>,
    pub scanlators: Option<Vec<String>>,
    pub url: Option<String>,
    pub language: Option<String>,
    pub thumbnail: Option<String>,
    pub locked: bool,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub enum PageContent {
    Url(String, Option<std::collections::HashMap<String, String>>),
    Text(String),
    /// A canvas image (descriptor); needs the canvas API.
    Image(i32),
    /// An image inside a zip: (zip URL, file path).
    Zip(String, String),
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Page {
    pub content: PageContent,
    pub thumbnail: Option<String>,
    pub has_description: bool,
    pub description: Option<String>,
}

#[derive(Serialize, Deserialize, Default, Clone, Debug, PartialEq)]
pub struct MangaPageResult {
    pub entries: Vec<Manga>,
    pub has_next_page: bool,
}

#[derive(Serialize, Deserialize, Default, Clone, Copy, Debug, PartialEq)]
pub enum ListingKind {
    #[default]
    Default,
    List,
}

#[derive(Serialize, Deserialize, Default, Clone, Debug, PartialEq)]
pub struct Listing {
    pub id: String,
    pub name: String,
    pub kind: ListingKind,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub enum FilterValue {
    Text {
        id: String,
        value: String,
    },
    Sort {
        id: String,
        index: i32,
        ascending: bool,
    },
    Check {
        id: String,
        value: i32,
    },
    Select {
        id: String,
        value: String,
    },
    MultiSelect {
        id: String,
        included: Vec<String>,
        excluded: Vec<String>,
    },
    Range {
        id: String,
        from: Option<f32>,
        to: Option<f32>,
    },
}

// ---- conversions --------------------------------------------------------------------------

fn non_empty(v: Option<String>) -> Option<String> {
    v.filter(|s| !s.trim().is_empty())
}

impl Manga {
    pub fn from_details(d: &crate::MangaDetails) -> Self {
        let opt = |v: &Vec<String>| (!v.is_empty()).then(|| v.clone());
        Manga {
            key: d.key.clone(),
            title: d.title.clone(),
            cover: d.cover_url.clone(),
            artists: opt(&d.artists),
            authors: opt(&d.authors),
            description: d.description.clone(),
            url: d.url.clone(),
            tags: opt(&d.tags),
            ..Default::default()
        }
    }

    pub fn into_summary(self, source_id: &str) -> crate::MangaSummary {
        crate::MangaSummary {
            source_id: source_id.to_string(),
            key: self.key,
            title: self.title,
            cover_url: non_empty(self.cover),
            in_library: None,
        }
    }

    pub fn into_details(self, source_id: &str) -> crate::MangaDetails {
        crate::MangaDetails {
            source_id: source_id.to_string(),
            key: self.key,
            title: self.title,
            authors: self.authors.unwrap_or_default(),
            artists: self.artists.unwrap_or_default(),
            description: non_empty(self.description),
            tags: self.tags.unwrap_or_default(),
            status: match self.status {
                MangaStatus::Unknown => crate::MangaStatus::Unknown,
                MangaStatus::Ongoing => crate::MangaStatus::Ongoing,
                MangaStatus::Completed => crate::MangaStatus::Completed,
                MangaStatus::Cancelled => crate::MangaStatus::Cancelled,
                MangaStatus::Hiatus => crate::MangaStatus::Hiatus,
            },
            content_rating: match self.content_rating {
                ContentRating::Unknown => crate::ContentRating::Unknown,
                ContentRating::Safe => crate::ContentRating::Safe,
                ContentRating::Suggestive => crate::ContentRating::Suggestive,
                ContentRating::Nsfw => crate::ContentRating::Nsfw,
            },
            viewer: match self.viewer {
                Viewer::Unknown => crate::Viewer::Unknown,
                Viewer::LeftToRight => crate::Viewer::LeftToRight,
                Viewer::RightToLeft => crate::Viewer::RightToLeft,
                Viewer::Vertical => crate::Viewer::Vertical,
                Viewer::Webtoon => crate::Viewer::Webtoon,
            },
            cover_url: non_empty(self.cover),
            url: non_empty(self.url),
            in_library: None,
        }
    }
}

impl From<Chapter> for crate::Chapter {
    fn from(c: Chapter) -> Self {
        crate::Chapter {
            key: c.key,
            title: non_empty(c.title),
            number: c.chapter_number,
            volume: c.volume_number,
            date_uploaded: c.date_uploaded,
            scanlators: c.scanlators.unwrap_or_default(),
            lang: c.language,
            url: c.url,
            thumbnail: c.thumbnail,
            locked: c.locked,
        }
    }
}

impl From<&crate::Chapter> for Chapter {
    fn from(c: &crate::Chapter) -> Self {
        Chapter {
            key: c.key.clone(),
            title: c.title.clone(),
            chapter_number: c.number,
            volume_number: c.volume,
            date_uploaded: c.date_uploaded,
            scanlators: (!c.scanlators.is_empty()).then(|| c.scanlators.clone()),
            url: c.url.clone(),
            language: c.lang.clone(),
            thumbnail: c.thumbnail.clone(),
            locked: c.locked,
        }
    }
}

impl From<Listing> for crate::Listing {
    fn from(l: Listing) -> Self {
        crate::Listing {
            id: l.id,
            name: l.name,
            kind: match l.kind {
                ListingKind::Default => crate::ListingKind::Default,
                ListingKind::List => crate::ListingKind::List,
            },
        }
    }
}

impl From<crate::Listing> for Listing {
    fn from(l: crate::Listing) -> Self {
        Listing {
            id: l.id,
            name: l.name,
            kind: match l.kind {
                crate::ListingKind::Default => ListingKind::Default,
                crate::ListingKind::List => ListingKind::List,
            },
        }
    }
}

impl From<crate::FilterValue> for FilterValue {
    fn from(v: crate::FilterValue) -> Self {
        use crate::FilterValue as F;
        match v {
            F::Text { id, value } => FilterValue::Text { id, value },
            F::Sort {
                id,
                index,
                ascending,
            } => FilterValue::Sort {
                id,
                index,
                ascending,
            },
            F::Check { id, value } => FilterValue::Check { id, value },
            F::Select { id, value } => FilterValue::Select { id, value },
            F::MultiSelect {
                id,
                included,
                excluded,
            } => FilterValue::MultiSelect {
                id,
                included,
                excluded,
            },
            F::Range { id, from, to } => FilterValue::Range { id, from, to },
        }
    }
}

// ---- filters --------------------------------------------------------------------------------

/// Reads a postcard-encoded `Vec<Filter>` (aidoku-rs serialises each filter field by field,
/// with fields depending on its `type`).
pub fn filters_from_postcard(bytes: &[u8]) -> Result<Vec<crate::Filter>, CoreError> {
    let bad = |e: postcard::Error| CoreError::Source(format!("get_filters: {e}"));
    let mut rest = bytes;
    macro_rules! take {
        ($t:ty) => {{
            let (v, r) = postcard::take_from_bytes::<$t>(rest).map_err(bad)?;
            rest = r;
            v
        }};
    }
    let count: usize = {
        let (n, r) = postcard::take_from_bytes::<u64>(rest).map_err(bad)?;
        rest = r;
        n as usize
    };
    let mut out = Vec::with_capacity(count.min(256));
    for _ in 0..count {
        let id = take!(Option<String>).unwrap_or_default();
        let title = take!(Option<String>);
        let hide = take!(Option<bool>).unwrap_or(false);
        let ty = take!(String);
        let kind = match ty.as_str() {
            "text" => FilterKind::Text {
                placeholder: take!(Option<String>),
            },
            "sort" => {
                let can_ascend = take!(Option<bool>).unwrap_or(true);
                let options = take!(Vec<String>);
                let default = take!(Option<(i32, bool)>);
                FilterKind::Sort {
                    can_ascend,
                    options,
                    default_index: default.map(|d| d.0),
                    default_ascending: default.is_some_and(|d| d.1),
                }
            }
            "check" => FilterKind::Check {
                name: take!(Option<String>),
                can_exclude: take!(Option<bool>).unwrap_or(false),
                default_value: take!(Option<bool>),
            },
            "select" => FilterKind::Select {
                is_genre: take!(Option<bool>).unwrap_or(false),
                uses_tag_style: take!(Option<bool>).unwrap_or(false),
                options: take!(Vec<String>),
                ids: take!(Option<Vec<String>>),
                default_value: take!(Option<String>),
            },
            "multi-select" => FilterKind::MultiSelect {
                is_genre: take!(Option<bool>).unwrap_or(false),
                can_exclude: take!(Option<bool>).unwrap_or(false),
                uses_tag_style: take!(Option<bool>).unwrap_or(false),
                options: take!(Vec<String>),
                ids: take!(Option<Vec<String>>),
                default_included: take!(Option<Vec<String>>).unwrap_or_default(),
                default_excluded: take!(Option<Vec<String>>).unwrap_or_default(),
            },
            "note" => FilterKind::Note {
                content: take!(String),
            },
            "range" => FilterKind::Range {
                min: take!(Option<f32>),
                max: take!(Option<f32>),
                decimal: take!(Option<bool>).unwrap_or(false),
            },
            other => {
                return Err(CoreError::Source(format!(
                    "get_filters: unknown filter type {other}"
                )))
            }
        };
        out.push(crate::Filter {
            id: if id.is_empty() {
                title.clone().unwrap_or(ty)
            } else {
                id
            },
            title,
            hide_from_header: hide,
            kind,
        });
    }
    Ok(out)
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct JsonFilter {
    id: Option<String>,
    title: Option<String>,
    #[serde(default)]
    hide_from_header: bool,
    #[serde(rename = "type")]
    ty: String,
    placeholder: Option<String>,
    can_ascend: Option<bool>,
    #[serde(default)]
    options: Vec<String>,
    default: Option<serde_json::Value>,
    name: Option<String>,
    #[serde(default)]
    can_exclude: bool,
    #[serde(default)]
    is_genre: bool,
    #[serde(default)]
    uses_tag_style: bool,
    ids: Option<Vec<String>>,
    #[serde(default)]
    default_included: Vec<String>,
    #[serde(default)]
    default_excluded: Vec<String>,
    text: Option<String>,
    min: Option<f32>,
    max: Option<f32>,
    #[serde(default)]
    decimal: bool,
}

/// Reads a package's `filters.json`.
pub fn filters_from_json(bytes: &[u8]) -> Result<Vec<crate::Filter>, CoreError> {
    let raw: Vec<JsonFilter> = serde_json::from_slice(bytes)
        .map_err(|e| CoreError::InvalidPackage(format!("filters.json: {e}")))?;
    Ok(raw
        .into_iter()
        .map(|f| {
            let kind = match f.ty.as_str() {
                "text" => FilterKind::Text {
                    placeholder: f.placeholder,
                },
                "sort" => FilterKind::Sort {
                    can_ascend: f.can_ascend.unwrap_or(true),
                    options: f.options,
                    default_index: f
                        .default
                        .as_ref()
                        .and_then(|d| d.get("index"))
                        .and_then(|v| v.as_i64())
                        .map(|v| v as i32),
                    default_ascending: f
                        .default
                        .as_ref()
                        .and_then(|d| d.get("ascending"))
                        .and_then(|v| v.as_bool())
                        .unwrap_or(false),
                },
                "check" => FilterKind::Check {
                    name: f.name,
                    can_exclude: f.can_exclude,
                    default_value: f.default.as_ref().and_then(|v| v.as_bool()),
                },
                "select" => FilterKind::Select {
                    is_genre: f.is_genre,
                    uses_tag_style: f.uses_tag_style,
                    options: f.options,
                    ids: f.ids,
                    default_value: f
                        .default
                        .as_ref()
                        .and_then(|v| v.as_str().map(String::from)),
                },
                "multi-select" => FilterKind::MultiSelect {
                    is_genre: f.is_genre,
                    can_exclude: f.can_exclude,
                    uses_tag_style: f.uses_tag_style,
                    options: f.options,
                    ids: f.ids,
                    default_included: f.default_included,
                    default_excluded: f.default_excluded,
                },
                "range" => FilterKind::Range {
                    min: f.min,
                    max: f.max,
                    decimal: f.decimal,
                },
                _ => FilterKind::Note {
                    content: f.text.or(f.title.clone()).unwrap_or_default(),
                },
            };
            crate::Filter {
                id: f
                    .id
                    .or_else(|| f.title.clone())
                    .unwrap_or_else(|| f.ty.clone()),
                title: f.title,
                hide_from_header: f.hide_from_header,
                kind,
            }
        })
        .collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn decodes_postcard_filters() {
        // Encode the way aidoku-rs does: per-field, depending on type.
        let mut b = postcard::to_allocvec(&2u64).unwrap();
        let mut push = |v: Vec<u8>| b.extend(v);
        push(postcard::to_allocvec(&Some("sort")).unwrap());
        push(postcard::to_allocvec(&Some("Sort")).unwrap());
        push(postcard::to_allocvec(&None::<bool>).unwrap());
        push(postcard::to_allocvec("sort").unwrap());
        push(postcard::to_allocvec(&Some(true)).unwrap());
        push(postcard::to_allocvec(&vec!["Latest", "Popular"]).unwrap());
        push(postcard::to_allocvec(&Some((1i32, false))).unwrap());
        push(postcard::to_allocvec(&Some("q")).unwrap());
        push(postcard::to_allocvec(&None::<String>).unwrap());
        push(postcard::to_allocvec(&None::<bool>).unwrap());
        push(postcard::to_allocvec("text").unwrap());
        push(postcard::to_allocvec(&Some("Author")).unwrap());
        let f = filters_from_postcard(&b).unwrap();
        assert_eq!(f.len(), 2);
        assert_eq!(f[0].id, "sort");
        assert!(matches!(
            &f[0].kind,
            FilterKind::Sort { default_index: Some(1), options, .. } if options.len() == 2
        ));
        assert!(matches!(&f[1].kind, FilterKind::Text { placeholder: Some(p) } if p == "Author"));
    }

    #[test]
    fn decodes_json_filters() {
        let j = br#"[{"type":"select","title":"Genre","options":["All","Action"],"ids":["","action"],"default":"action"},
                     {"type":"check","name":"Completed","canExclude":true},
                     {"type":"note","text":"hi"}]"#;
        let f = filters_from_json(j).unwrap();
        assert_eq!(f[0].id, "Genre");
        assert!(
            matches!(&f[0].kind, FilterKind::Select { default_value: Some(d), .. } if d == "action")
        );
        assert!(matches!(
            &f[1].kind,
            FilterKind::Check {
                can_exclude: true,
                ..
            }
        ));
        assert_eq!(f[1].id, "check");
    }
}
