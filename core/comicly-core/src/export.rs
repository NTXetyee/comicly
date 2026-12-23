//! "Export as CBZ": chapters saved as files other readers open. One chapter becomes a CBZ; several
//! become one ZIP with a CBZ per chapter. Downloaded chapters are read from disk (upscaled pages
//! included); the others are fetched from the source. Each CBZ carries a ComicInfo.xml.

use crate::downloads::{fetch_image, Manifest};
use crate::model::Chapter;
use crate::reader::label;
use crate::{Core, CoreError};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipWriter};

/// Progress of an export, from the core's worker; return false to stop (nothing is left behind).
#[uniffi::export(with_foreign)]
pub trait ExportProgress: Send + Sync {
    fn progress(&self, pages_done: u32, page_count: u32) -> bool;
}

/// Where one page comes from.
enum PageSource {
    File(PathBuf),
    Remote(String, std::collections::HashMap<String, String>),
}

struct ChapterPages {
    chapter: Chapter,
    pages: Vec<PageSource>,
}

#[uniffi::export]
impl Core {
    /// The file name to suggest when saving: "Title - Vol. 1 Ch. 5.cbz" for one chapter,
    /// "Title - 3 chapters.zip" for several.
    pub fn export_file_name(
        &self,
        source_id: String,
        manga_key: String,
        chapter_keys: Vec<String>,
    ) -> Result<String, CoreError> {
        let (title, chapters) = self.export_chapters(&source_id, &manga_key, &chapter_keys)?;
        Ok(match chapters.as_slice() {
            [one] => format!("{}.cbz", file_safe(&format!("{title} - {}", label(one)))),
            many => format!(
                "{}.zip",
                file_safe(&format!("{title} - {} chapters", many.len()))
            ),
        })
    }

    /// Writes the chapters to `dest`: a CBZ for one chapter, a ZIP of CBZs for several, in
    /// reading order. Returns false when `progress` stopped it. Blocks; call it off the UI thread.
    pub fn export_cbz(
        &self,
        source_id: String,
        manga_key: String,
        chapter_keys: Vec<String>,
        dest: String,
        progress: Arc<dyn ExportProgress>,
    ) -> Result<bool, CoreError> {
        let (title, chapters) = self.export_chapters(&source_id, &manga_key, &chapter_keys)?;
        if chapters.is_empty() {
            return Err(CoreError::Database("no chapters to export".into()));
        }
        // Page lists first, so progress knows the total.
        let title_id = self.db.lock().unwrap().title_id(&source_id, &manga_key)?;
        let mut all = Vec::new();
        for c in chapters {
            let local = match title_id {
                Some(id) => self.db.lock().unwrap().downloaded_path(id, &c.key)?,
                None => None,
            };
            let pages = match local.and_then(|dir| local_pages(&dir)) {
                Some(p) => p,
                None => self
                    .remote_pages(&source_id, &manga_key, &c)?
                    .into_iter()
                    .filter_map(|p| p.url.map(|u| PageSource::Remote(u, p.headers)))
                    .collect(),
            };
            all.push(ChapterPages { chapter: c, pages });
        }
        let total: u32 = all.iter().map(|c| c.pages.len() as u32).sum();
        let mut done = 0u32;
        if !progress.progress(0, total) {
            return Ok(false);
        }

        let dest = PathBuf::from(dest);
        let part = dest.with_extension("part");
        let result = (|| -> Result<bool, CoreError> {
            if let [one] = all.as_slice() {
                let file = std::fs::File::create(&part).map_err(io)?;
                return write_cbz(file, &title, one, &mut done, total, progress.as_ref())
                    .map(|w| w.is_some());
            }
            let mut zip = ZipWriter::new(std::fs::File::create(&part).map_err(io)?);
            let mut names = std::collections::HashSet::new();
            for c in &all {
                let mut name = file_safe(&format!("{title} - {}", label(&c.chapter)));
                let base = name.clone();
                let mut n = 2;
                while !names.insert(name.clone()) {
                    name = format!("{base} ({n})");
                    n += 1;
                }
                let Some(cbz) = write_cbz(
                    std::io::Cursor::new(Vec::new()),
                    &title,
                    c,
                    &mut done,
                    total,
                    progress.as_ref(),
                )?
                else {
                    return Ok(false);
                };
                zip.start_file(format!("{name}.cbz"), stored())
                    .map_err(zip_err)?;
                zip.write_all(&cbz.into_inner()).map_err(io)?;
            }
            zip.finish().map_err(zip_err)?;
            Ok(true)
        })();
        match result {
            Ok(true) => {
                let _ = std::fs::remove_file(&dest);
                std::fs::rename(&part, &dest).map_err(io)?;
                Ok(true)
            }
            other => {
                let _ = std::fs::remove_file(&part);
                other
            }
        }
    }
}

impl Core {
    /// The title's name and the chapters asked for, in reading order (volume, then number).
    fn export_chapters(
        &self,
        source_id: &str,
        manga_key: &str,
        keys: &[String],
    ) -> Result<(String, Vec<Chapter>), CoreError> {
        let db = self.db.lock().unwrap();
        let Some(id) = db.title_id(source_id, manga_key)? else {
            return Err(CoreError::Database("title not found".into()));
        };
        let title = db.title_keys(id)?.2;
        let stored = db.stored_chapters(id)?;
        let mut chapters: Vec<Chapter> = stored
            .into_iter()
            .filter(|c| keys.contains(&c.key))
            .collect();
        // Sources list newest first; a stable sort keeps their order where numbers are missing.
        chapters.reverse();
        chapters.sort_by(|a, b| {
            let k = |c: &Chapter| (c.volume.unwrap_or(f32::MIN), c.number.unwrap_or(f32::MIN));
            k(a).partial_cmp(&k(b)).unwrap_or(std::cmp::Ordering::Equal)
        });
        Ok((title, chapters))
    }
}

/// A downloaded chapter's image files, from its manifest; None if it can't be read.
fn local_pages(dir: &Path) -> Option<Vec<PageSource>> {
    let manifest: Manifest =
        serde_json::from_slice(&std::fs::read(dir.join("manifest.json")).ok()?).ok()?;
    Some(
        manifest
            .pages
            .into_iter()
            .filter_map(|p| p.file.map(|f| PageSource::File(dir.join(f))))
            .collect(),
    )
}

/// One CBZ: pages as 001.jpg, 002.png … (stored: images are compressed already) and ComicInfo.xml.
/// None when progress stopped it.
fn write_cbz<W: Write + std::io::Seek>(
    out: W,
    series: &str,
    c: &ChapterPages,
    done: &mut u32,
    total: u32,
    progress: &dyn ExportProgress,
) -> Result<Option<W>, CoreError> {
    let mut zip = ZipWriter::new(out);
    let width = c.pages.len().to_string().len().max(3);
    for (i, p) in c.pages.iter().enumerate() {
        let (bytes, ext) = match p {
            PageSource::File(path) => (
                std::fs::read(path).map_err(io)?,
                path.extension()
                    .and_then(|e| e.to_str())
                    .unwrap_or("jpg")
                    .to_string(),
            ),
            PageSource::Remote(url, headers) => {
                let (b, e) = fetch_image(url, headers)?;
                (b, e.to_string())
            }
        };
        zip.start_file(format!("{:0width$}.{ext}", i + 1), stored())
            .map_err(zip_err)?;
        zip.write_all(&bytes).map_err(io)?;
        *done += 1;
        if !progress.progress(*done, total) {
            return Ok(None);
        }
    }
    zip.start_file("ComicInfo.xml", SimpleFileOptions::default())
        .map_err(zip_err)?;
    zip.write_all(comic_info(series, &c.chapter, c.pages.len()).as_bytes())
        .map_err(io)?;
    Ok(Some(zip.finish().map_err(zip_err)?))
}

/// ComicInfo.xml (the ComicRack format most readers understand).
fn comic_info(series: &str, c: &Chapter, pages: usize) -> String {
    let mut s = String::from("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ComicInfo xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xmlns:xsd=\"http://www.w3.org/2001/XMLSchema\">\n");
    let mut field =
        |name: &str, value: String| s.push_str(&format!("  <{name}>{}</{name}>\n", xml(&value)));
    field("Series", series.to_string());
    if let Some(t) = &c.title {
        field("Title", t.clone());
    }
    if let Some(n) = c.number {
        field("Number", crate::reader::num(n));
    }
    if let Some(v) = c.volume {
        field("Volume", crate::reader::num(v));
    }
    if !c.scanlators.is_empty() {
        field("Translator", c.scanlators.join(", "));
    }
    if let Some(l) = &c.lang {
        field("LanguageISO", l.clone());
    }
    field("PageCount", pages.to_string());
    s.push_str("</ComicInfo>\n");
    s
}

fn xml(s: &str) -> String {
    s.replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
        .replace('"', "&quot;")
}

/// A name every file system accepts: no reserved characters, no trailing dots or spaces.
fn file_safe(s: &str) -> String {
    let cleaned: String = s
        .chars()
        .map(|c| {
            if "<>:\"/\\|?*".contains(c) || c.is_control() {
                ' '
            } else {
                c
            }
        })
        .collect();
    let cleaned = cleaned.split_whitespace().collect::<Vec<_>>().join(" ");
    let trimmed = cleaned.trim_end_matches(['.', ' ']);
    let short: String = trimmed.chars().take(150).collect();
    if short.is_empty() {
        "Chapter".into()
    } else {
        short
    }
}

fn stored() -> SimpleFileOptions {
    SimpleFileOptions::default().compression_method(CompressionMethod::Stored)
}

fn io(e: std::io::Error) -> CoreError {
    CoreError::Database(e.to_string())
}

fn zip_err(e: zip::result::ZipError) -> CoreError {
    CoreError::Database(e.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_are_file_safe() {
        assert_eq!(file_safe("A: B/C? - Vol. 1 Ch. 5"), "A B C - Vol. 1 Ch. 5");
        assert_eq!(file_safe("x. "), "x");
        assert_eq!(file_safe("???"), "Chapter");
        assert_eq!(xml("a<b>&\"c\""), "a&lt;b&gt;&amp;&quot;c&quot;");
    }
}
