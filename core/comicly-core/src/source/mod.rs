//! Sources: the `Source` trait every backend implements (the Aidoku WASM runtime, the built-in
//! demo source), source lists and packages.

pub mod demo;
pub mod files;
pub mod komga;
pub mod list;
#[cfg(feature = "sources")]
pub mod package;

use crate::{
    CoreError, Filter, FilterValue, ImageRequest, Listing, MangaDetails, MangaPage,
    SourceContentRating,
};
use std::sync::Arc;

/// Static description of a source, from a package's `source.json` or a list entry.
#[derive(Debug, Clone, PartialEq)]
pub struct SourceManifest {
    pub id: String,
    pub name: String,
    pub version: u32,
    pub languages: Vec<String>,
    pub content_rating: SourceContentRating,
    pub base_url: Option<String>,
}

/// A loaded, ready-to-call source. Calls may block on the network; the core never holds the
/// database lock while calling one. Implementations serialise their own calls if needed.
pub trait Source: Send + Sync {
    #[allow(dead_code)]
    fn manifest(&self) -> &SourceManifest;
    fn listings(&self) -> Result<Vec<Listing>, CoreError>;
    fn filters(&self) -> Result<Vec<Filter>, CoreError>;
    /// Search (also used for "browse without a listing"). `query` None = no text query.
    fn search(
        &self,
        query: Option<&str>,
        page: u32,
        filters: &[FilterValue],
    ) -> Result<MangaPage, CoreError>;
    fn listing(&self, listing: &Listing, page: u32) -> Result<MangaPage, CoreError>;
    /// Details and/or chapters for a title. `known` carries what the core already knows
    /// (at least `key`), because Aidoku sources update a manga in place.
    fn manga(
        &self,
        known: &MangaDetails,
        details: bool,
        chapters: bool,
    ) -> Result<(MangaDetails, Option<Vec<crate::Chapter>>), CoreError>;
    fn image_request(&self, url: &str) -> Result<ImageRequest, CoreError>;
    /// Pages of a chapter, with the headers needed to load each image.
    fn pages(
        &self,
        manga: &MangaDetails,
        chapter: &crate::Chapter,
    ) -> Result<Vec<crate::Page>, CoreError>;
    /// What came with the last chapters of a title about how far they were read elsewhere. Given once.
    fn places(&self, _manga_key: &str) -> Vec<komga::Place> {
        Vec::new()
    }
}

pub type DynSource = Arc<dyn Source>;

/// Builds an empty `MangaDetails` for a key, used as the starting point for `Source::manga`.
pub fn bare_manga(source_id: &str, key: &str) -> MangaDetails {
    MangaDetails {
        source_id: source_id.to_string(),
        key: key.to_string(),
        title: String::new(),
        authors: Vec::new(),
        artists: Vec::new(),
        description: None,
        tags: Vec::new(),
        status: crate::MangaStatus::Unknown,
        content_rating: crate::ContentRating::Unknown,
        viewer: crate::Viewer::Unknown,
        cover_url: None,
        url: None,
        in_library: None,
    }
}

pub fn rating_to_i64(r: SourceContentRating) -> i64 {
    match r {
        SourceContentRating::Safe => 0,
        SourceContentRating::ContainsNsfw => 1,
        SourceContentRating::PrimarilyNsfw => 2,
    }
}

pub fn rating_from_i64(v: i64) -> SourceContentRating {
    match v {
        1 => SourceContentRating::ContainsNsfw,
        2 => SourceContentRating::PrimarilyNsfw,
        _ => SourceContentRating::Safe,
    }
}

/// "en", or "multi" for multi-language sources.
pub fn primary_lang(langs: &[String]) -> String {
    match langs {
        [one] => one.clone(),
        [] => "multi".into(),
        _ => "multi".into(),
    }
}

/// Reads a source list's file.
#[cfg(feature = "sources")]
pub use list::parse as read_list;

/// What a package says about itself, once it is clear that it runs.
#[cfg(feature = "sources")]
pub fn read_package(bytes: &[u8]) -> Result<SourceManifest, CoreError> {
    let pkg = package::parse(bytes)?;
    crate::runtime::WasmSource::new(&pkg, None)?;
    Ok(pkg.manifest)
}

/// Instantiates a packaged (WASM) source. `db` persists its defaults.
#[cfg(feature = "sources")]
pub fn load(
    bytes: &[u8],
    db: Arc<std::sync::Mutex<crate::db::Db>>,
) -> Result<DynSource, CoreError> {
    let pkg = package::parse(bytes)?;
    Ok(Arc::new(crate::runtime::WasmSource::new(&pkg, Some(db))?))
}

// Without the `sources` feature there is nothing that could read or run one.
#[cfg(not(feature = "sources"))]
pub use none::*;

#[cfg(not(feature = "sources"))]
mod none {
    use super::*;

    const NONE: &str = "This version of Comicly has no sources";

    pub fn read_list(_: &str, _: &[u8]) -> Result<list::ParsedList, CoreError> {
        Err(CoreError::InvalidSourceList(NONE.into()))
    }

    pub fn read_package(_: &[u8]) -> Result<SourceManifest, CoreError> {
        Err(CoreError::InvalidPackage(NONE.into()))
    }

    pub fn load(_: &[u8], _: Arc<std::sync::Mutex<crate::db::Db>>) -> Result<DynSource, CoreError> {
        Err(CoreError::InvalidPackage(NONE.into()))
    }
}

/// What the App Store version must not do.
#[cfg(all(test, not(feature = "sources")))]
mod without_sources {
    use crate::{Core, CoreError};

    #[test]
    fn nothing_brings_a_source_in() {
        assert!(!crate::sources_included());
        let core = Core::in_memory().unwrap();
        let steps = core.onboarding_state().unwrap().pending_steps;
        assert!(!steps.contains(&crate::OnboardingStep::Sources));
        // Not even asked for: the answer would be a network error.
        assert!(matches!(
            core.add_source_list("http://127.0.0.1:1/index.json".into()),
            Err(CoreError::InvalidSourceList(_))
        ));
        assert!(matches!(
            core.install_source_package(b"PK".to_vec()),
            Err(CoreError::InvalidPackage(_))
        ));
    }

    #[test]
    fn a_library_that_had_sources_opens_without_them() {
        let core = Core::in_memory().unwrap();
        let m = super::SourceManifest {
            id: "en.example".into(),
            name: "Example".into(),
            version: 1,
            languages: vec!["en".into()],
            content_rating: crate::SourceContentRating::Safe,
            base_url: None,
        };
        core.db
            .lock()
            .unwrap()
            .install(&m, None, None, Some(b"package"))
            .unwrap();
        assert!(matches!(
            core.browse("en.example".into(), None, None, vec![], 1),
            Err(CoreError::InvalidPackage(_))
        ));
        assert!(core.library(None).is_ok());
    }
}
