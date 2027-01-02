//! Sources: the `Source` trait every backend implements (the Aidoku WASM runtime, the built-in
//! demo source), source lists and packages.

pub mod demo;
pub mod files;
pub mod komga;
pub mod list;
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

/// Instantiates a packaged (WASM) source. `db` persists its defaults.
pub fn load(
    pkg: &package::Package,
    db: Option<Arc<std::sync::Mutex<crate::db::Db>>>,
) -> Result<DynSource, CoreError> {
    Ok(Arc::new(crate::runtime::WasmSource::new(pkg, db)?))
}

/// Checks that a package instantiates before it is installed.
pub fn runtime_check(pkg: &package::Package) -> Result<(), CoreError> {
    load(pkg, None).map(|_| ())
}
