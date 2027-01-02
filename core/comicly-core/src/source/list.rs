//! Source lists in Aidoku's format.
//!
//! Current format (`aidoku package` output):
//! `{"name": "...", "sources": [{"id", "name", "version", "iconURL", "downloadURL", "languages",
//! "contentRating", "baseURL"?}]}`. The legacy array format
//! (`[{"id", "lang", "name", "version", "file", "icon", "nsfw"}]`) is read too.
//! Relative URLs resolve against the list's URL.

use super::SourceManifest;
#[cfg(feature = "sources")]
use crate::{CoreError, SourceContentRating};
#[cfg(feature = "sources")]
use serde::Deserialize;

#[derive(Debug, Clone, PartialEq)]
pub struct ListEntry {
    pub manifest: SourceManifest,
    pub icon_url: Option<String>,
    pub download_url: String,
}

#[derive(Debug, Clone, PartialEq)]
pub struct ParsedList {
    pub name: Option<String>,
    pub entries: Vec<ListEntry>,
}

#[cfg(feature = "sources")]
#[derive(Deserialize)]
#[serde(untagged)]
enum Raw {
    Current(RawList),
    /// A bare array of current-format items (no list name).
    CurrentArray(Vec<RawItem>),
    Legacy(Vec<LegacyItem>),
}

#[cfg(feature = "sources")]
#[derive(Deserialize)]
struct RawList {
    name: Option<String>,
    sources: Vec<RawItem>,
}

#[cfg(feature = "sources")]
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct RawItem {
    id: String,
    name: String,
    version: u32,
    #[serde(rename = "iconURL")]
    icon_url: Option<String>,
    #[serde(rename = "downloadURL")]
    download_url: String,
    #[serde(default)]
    languages: Vec<String>,
    #[serde(default)]
    content_rating: Option<u8>,
    #[serde(rename = "baseURL")]
    base_url: Option<String>,
}

#[cfg(feature = "sources")]
#[derive(Deserialize)]
struct LegacyItem {
    id: String,
    name: String,
    version: u32,
    lang: Option<String>,
    file: String,
    icon: Option<String>,
    #[serde(default)]
    nsfw: Option<u8>,
}

#[cfg(feature = "sources")]
pub fn rating(v: u8) -> SourceContentRating {
    match v {
        1 => SourceContentRating::ContainsNsfw,
        2 => SourceContentRating::PrimarilyNsfw,
        _ => SourceContentRating::Safe,
    }
}

#[cfg(feature = "sources")]
fn resolve(base: &str, rel: &str) -> String {
    match url::Url::parse(base).and_then(|b| b.join(rel)) {
        Ok(u) => u.to_string(),
        Err(_) => rel.to_string(),
    }
}

#[cfg(feature = "sources")]
pub fn parse(list_url: &str, body: &[u8]) -> Result<ParsedList, CoreError> {
    let raw: Raw = serde_json::from_slice(body)
        .map_err(|e| CoreError::InvalidSourceList(format!("not an Aidoku source list: {e}")))?;
    let current: Option<&[RawItem]> = match &raw {
        Raw::Current(l) => Some(&l.sources),
        Raw::CurrentArray(items) => Some(items),
        Raw::Legacy(_) => None,
    };
    let entries = match (current, &raw) {
        (Some(items), _) => items
            .iter()
            .map(|s| ListEntry {
                manifest: SourceManifest {
                    id: s.id.clone(),
                    name: s.name.clone(),
                    version: s.version,
                    languages: s.languages.clone(),
                    content_rating: rating(s.content_rating.unwrap_or(0)),
                    base_url: s.base_url.clone(),
                },
                icon_url: s.icon_url.as_deref().map(|i| resolve(list_url, i)),
                download_url: resolve(list_url, &s.download_url),
            })
            .collect(),
        (None, Raw::Legacy(items)) => items
            .iter()
            .map(|s| ListEntry {
                manifest: SourceManifest {
                    id: s.id.clone(),
                    name: s.name.clone(),
                    version: s.version,
                    languages: s.lang.iter().cloned().collect(),
                    content_rating: rating(s.nsfw.unwrap_or(0)),
                    base_url: None,
                },
                icon_url: s
                    .icon
                    .as_deref()
                    .map(|i| resolve(list_url, &format!("icons/{i}"))),
                download_url: resolve(list_url, &format!("sources/{}", s.file)),
            })
            .collect(),
        (None, _) => Vec::new(),
    };
    Ok(ParsedList {
        name: match raw {
            Raw::Current(l) => l.name,
            _ => None,
        },
        entries,
    })
}

#[cfg(all(test, feature = "sources"))]
mod tests {
    use super::*;

    #[test]
    fn parses_current_format() {
        let body =
            br#"{"name":"Example List","sources":[{"id":"en.example","name":"Example","version":3,
            "iconURL":"icons/en.example-v3.png","downloadURL":"sources/en.example-v3.aix",
            "languages":["en"],"contentRating":1,"baseURL":"https://example.com"}]}"#;
        let l = parse("https://example.com/repo/index.min.json", body).unwrap();
        assert_eq!(l.name.as_deref(), Some("Example List"));
        let e = &l.entries[0];
        assert_eq!(e.manifest.id, "en.example");
        assert_eq!(e.manifest.content_rating, SourceContentRating::ContainsNsfw);
        assert_eq!(
            e.download_url,
            "https://example.com/repo/sources/en.example-v3.aix"
        );
        assert_eq!(
            e.icon_url.as_deref(),
            Some("https://example.com/repo/icons/en.example-v3.png")
        );
    }

    #[test]
    fn parses_legacy_format() {
        let body = br#"[{"id":"en.x","lang":"en","name":"X","version":2,"file":"en.x-v2.aix","icon":"en.x.png","nsfw":0}]"#;
        let l = parse("https://example.com/index.min.json", body).unwrap();
        assert_eq!(l.name, None);
        assert_eq!(
            l.entries[0].download_url,
            "https://example.com/sources/en.x-v2.aix"
        );
    }

    #[test]
    fn parses_bare_array_of_current_items() {
        let body = br#"[{"id":"en.y","name":"Y","version":1,"iconURL":"i.png","downloadURL":"sources/y.aix","languages":["en"],"contentRating":0}]"#;
        let l = parse("https://example.com/index.min.json", body).unwrap();
        assert_eq!(l.entries[0].manifest.id, "en.y");
        assert_eq!(
            l.entries[0].download_url,
            "https://example.com/sources/y.aix"
        );
    }

    #[test]
    fn rejects_garbage() {
        assert!(matches!(
            parse("https://example.com/", b"<html>"),
            Err(CoreError::InvalidSourceList(_))
        ));
    }
}
