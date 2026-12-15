//! Aidoku `.aix` packages: a zip with `Payload/source.json`, `Payload/main.wasm` and optional
//! `Payload/filters.json`, `Payload/settings.json`, `Payload/icon.png`.

use super::{list::rating, SourceManifest};
use crate::{CoreError, Listing, ListingKind};
use serde::Deserialize;
use std::io::{Cursor, Read};

#[derive(Debug, Clone)]
pub struct Package {
    pub manifest: SourceManifest,
    /// Listings declared statically in source.json.
    pub listings: Vec<Listing>,
    pub wasm: Vec<u8>,
    /// Raw filters.json, if present.
    pub filters_json: Option<Vec<u8>>,
    /// Raw settings.json, if present.
    pub settings_json: Option<Vec<u8>>,
}

#[derive(Deserialize)]
struct SourceJson {
    info: Info,
    #[serde(default)]
    listings: Vec<RawListing>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Info {
    id: String,
    name: String,
    version: u32,
    #[serde(default)]
    languages: Vec<String>,
    /// Legacy single language.
    lang: Option<String>,
    content_rating: Option<u8>,
    /// Legacy rating.
    nsfw: Option<u8>,
    url: Option<String>,
    #[serde(default)]
    urls: Vec<String>,
}

#[derive(Deserialize)]
struct RawListing {
    id: Option<String>,
    name: Option<String>,
    #[serde(default)]
    kind: Option<u8>,
}

pub fn parse_source_json(bytes: &[u8]) -> Result<(SourceManifest, Vec<Listing>), CoreError> {
    let sj: SourceJson = serde_json::from_slice(bytes)
        .map_err(|e| CoreError::InvalidPackage(format!("source.json: {e}")))?;
    let mut languages = sj.info.languages;
    if languages.is_empty() {
        languages.extend(sj.info.lang);
    }
    let manifest = SourceManifest {
        id: sj.info.id,
        name: sj.info.name,
        version: sj.info.version,
        languages,
        content_rating: rating(sj.info.content_rating.or(sj.info.nsfw).unwrap_or(0)),
        base_url: sj.info.url.or_else(|| sj.info.urls.into_iter().next()),
    };
    let listings = sj
        .listings
        .into_iter()
        .filter_map(|l| {
            let id = l.id.clone().or_else(|| l.name.clone())?;
            Some((id.clone(), l.name.unwrap_or(id), l.kind))
        })
        .map(|(id, name, kind)| Listing {
            id,
            name,
            kind: if kind == Some(1) {
                ListingKind::List
            } else {
                ListingKind::Default
            },
        })
        .collect();
    Ok((manifest, listings))
}

pub fn parse(bytes: &[u8]) -> Result<Package, CoreError> {
    let mut zip = zip::ZipArchive::new(Cursor::new(bytes))
        .map_err(|e| CoreError::InvalidPackage(format!("not a zip archive: {e}")))?;
    let mut read = |name: &str| -> Result<Option<Vec<u8>>, CoreError> {
        match zip.by_name(name) {
            Ok(mut f) => {
                let mut buf = Vec::with_capacity(f.size() as usize);
                f.read_to_end(&mut buf)
                    .map_err(|e| CoreError::InvalidPackage(format!("{name}: {e}")))?;
                Ok(Some(buf))
            }
            Err(zip::result::ZipError::FileNotFound) => Ok(None),
            Err(e) => Err(CoreError::InvalidPackage(format!("{name}: {e}"))),
        }
    };
    let source_json = read("Payload/source.json")?
        .ok_or_else(|| CoreError::InvalidPackage("missing Payload/source.json".into()))?;
    let wasm = read("Payload/main.wasm")?
        .ok_or_else(|| CoreError::InvalidPackage("missing Payload/main.wasm".into()))?;
    let filters_json = read("Payload/filters.json")?;
    let settings_json = read("Payload/settings.json")?;
    let (manifest, listings) = parse_source_json(&source_json)?;
    Ok(Package {
        manifest,
        listings,
        wasm,
        filters_json,
        settings_json,
    })
}

#[cfg(test)]
pub(crate) fn build_test_package(source_json: &str, wasm: &[u8]) -> Vec<u8> {
    use std::io::Write;
    let mut buf = Cursor::new(Vec::new());
    {
        let mut w = zip::ZipWriter::new(&mut buf);
        let o = zip::write::SimpleFileOptions::default();
        w.start_file("Payload/source.json", o).unwrap();
        w.write_all(source_json.as_bytes()).unwrap();
        w.start_file("Payload/main.wasm", o).unwrap();
        w.write_all(wasm).unwrap();
        w.finish().unwrap();
    }
    buf.into_inner()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_package() {
        let pkg = build_test_package(
            r#"{"info":{"id":"en.example-source","name":"Example Source","version":1,"url":"https://aidoku.app","contentRating":0,"languages":["en"]},"listings":[{"id":"test","name":"Test"}]}"#,
            b"\0asm\x01\0\0\0",
        );
        let p = parse(&pkg).unwrap();
        assert_eq!(p.manifest.id, "en.example-source");
        assert_eq!(p.manifest.base_url.as_deref(), Some("https://aidoku.app"));
        assert_eq!(p.listings[0].id, "test");
        // Current packages may give listings only an id, and urls instead of url.
        let (m, l) = parse_source_json(
            br#"{"info":{"id":"en.x","name":"X","version":29,"urls":["https://x.example"],"contentRating":1,"languages":["en"]},
                "listings":[{"id":"Trending Webtoon"},{"id":"Trending Manga"}]}"#,
        )
        .unwrap();
        assert_eq!(m.base_url.as_deref(), Some("https://x.example"));
        assert_eq!(l[1].id, "Trending Manga");
        assert_eq!(l[1].name, "Trending Manga");
        assert_eq!(p.wasm.len(), 8);
    }

    #[test]
    fn rejects_non_zip() {
        assert!(matches!(parse(b"nope"), Err(CoreError::InvalidPackage(_))));
    }
}
