//! "Your files": adding the reader's own CBZ, ZIP, EPUB and PDF files to the library. The files stay
//! where they are; see `source/files.rs` for how they are read.

use crate::matching::normalize;
use crate::source::files::{self, Book, PdfReader};
use crate::{Chapter, Core, CoreError, CoreEvent};
use rusqlite::params;
use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::Arc;

/// What became of the files.
#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct AddFilesResult {
    /// Titles that weren't in the library before.
    pub new_titles: u32,
    /// Files added, to new titles and to ones that were there.
    pub added: u32,
    /// Files the library had already.
    pub known: u32,
    /// The title's key when all files belong to one.
    pub only_title: Option<String>,
    pub problems: Vec<FileProblem>,
}

/// A file that couldn't be added, and why, for the reader.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct FileProblem {
    pub name: String,
    pub reason: String,
}

/// The source id of titles made of the reader's own files. It isn't among the installed sources.
#[uniffi::export]
pub fn own_files_source() -> String {
    files::ID.into()
}

/// The picture behind a `comicly-file:` page or cover URL. The platform draws `comicly-pdf:` ones itself:
/// both are `<scheme>///<percent-encoded path>?page=<0-based>`.
#[uniffi::export]
pub fn own_page(url: String) -> Result<Vec<u8>, CoreError> {
    files::page(&url)
}

/// Files Comicly reads, in these folders and below, in the order people count.
fn find(paths: &[String]) -> Vec<PathBuf> {
    fn walk(dir: &Path, depth: u32, found: &mut Vec<PathBuf>) {
        let mut entries: Vec<PathBuf> = std::fs::read_dir(dir)
            .map(|d| d.flatten().map(|e| e.path()).collect())
            .unwrap_or_default();
        entries.sort_by(|a, b| files::natural(&a.to_string_lossy(), &b.to_string_lossy()));
        for p in entries {
            if p.is_dir() {
                if depth < 6 {
                    walk(&p, depth + 1, found);
                }
            } else if files::supported(&p) {
                found.push(p);
            }
        }
    }
    let mut found = Vec::new();
    for p in paths.iter().map(PathBuf::from) {
        if p.is_dir() {
            walk(&p, 0, &mut found);
        } else {
            found.push(p); // Picked by hand: it gets an answer whatever it is.
        }
    }
    let mut seen = std::collections::HashSet::new();
    found.retain(|p| seen.insert(p.clone()));
    found
}

fn series_key(series: &str) -> String {
    let key = normalize(series);
    if key.is_empty() {
        series.trim().to_lowercase()
    } else {
        key
    }
}

#[uniffi::export]
impl Core {
    /// Tells the core how to look into PDFs. Call it once after opening the core.
    pub fn set_pdf_reader(&self, reader: Arc<dyn PdfReader>) {
        *self.pdf.lock().unwrap() = Some(reader);
    }

    /// Adds files, and all files in folders, to the library: files of one series become one title with a
    /// chapter each. A file that was moved keeps its reading when it is added from its new place.
    /// Reads every file once: call it off the UI thread.
    pub fn add_files(
        &self,
        paths: Vec<String>,
        folder_ids: Vec<i64>,
    ) -> Result<AddFilesResult, CoreError> {
        let mut result = AddFilesResult::default();
        let mut series: BTreeMap<String, (String, Vec<Chapter>, Book)> = BTreeMap::new();
        for path in find(&paths) {
            let looked = if files::supported(&path) {
                files::inspect(&path, &self.pdf)
            } else {
                Err(CoreError::File(
                    "Comicly reads CBZ, ZIP, EPUB and PDF files".into(),
                ))
            };
            match looked {
                Ok(book) => {
                    let chapter = files::chapter(&path, &book);
                    series
                        .entry(series_key(&book.series))
                        .or_insert_with(|| (book.series.clone(), Vec::new(), book))
                        .1
                        .push(chapter);
                }
                Err(e) => result.problems.push(FileProblem {
                    name: path
                        .file_name()
                        .map(|n| n.to_string_lossy().into_owned())
                        .unwrap_or_else(|| path.to_string_lossy().into_owned()),
                    reason: e.to_string(),
                }),
            }
        }
        if series.len() == 1 {
            result.only_title = series.keys().next().cloned();
        }
        let mut new = Vec::new();
        for (key, (name, chapters, book)) in series {
            let mut db = self.db.lock().unwrap();
            let known = db.in_library(files::ID, &key)?.is_some();
            let id = db.upsert_title(files::ID, &key, &name, None, None)?;
            // Taken out of the library earlier: only what is still there comes back with it.
            let mut all = db.stored_chapters(id)?;
            if !known {
                all.retain(|c| Path::new(&c.key).exists());
            }
            for c in chapters {
                if all.iter().any(|o| o.key == c.key) {
                    result.known += 1;
                    continue;
                }
                result.added += 1;
                let file = |k: &str| Path::new(k).file_name().map(|n| n.to_owned());
                let moved = all
                    .iter()
                    .position(|o| file(&o.key) == file(&c.key) && !Path::new(&o.key).exists());
                match moved {
                    Some(i) => {
                        rename(&db.conn, id, &all[i].key, &c.key)?;
                        all[i] = c;
                    }
                    None => all.push(c),
                }
            }
            files::sort(&mut all);
            if let Some(first) = all.last() {
                let cover = files::page_url(Path::new(&first.key), 0);
                db.upsert_title(files::ID, &key, &name, Some(&cover), None)?;
            }
            db.set_viewer(id, book.viewer, &book.tags)?;
            db.store_chapters(id, &all)?;
            if !known {
                db.add_to_library(id, &folder_ids)?;
                result.new_titles += 1;
                new.push(id);
            }
        }
        for id in new {
            // An entry on the tracker's list links to it. A file's name is no reason to add one there.
            self.link_added_title(id);
        }
        if result.added > 0 || result.new_titles > 0 {
            self.emit(CoreEvent::LibraryChanged);
            self.emit(CoreEvent::FoldersChanged);
        }
        Ok(result)
    }
}

/// A file has a new place: what was read in it goes along.
fn rename(
    conn: &rusqlite::Connection,
    title_id: i64,
    from: &str,
    to: &str,
) -> Result<(), CoreError> {
    for table in ["chapter_progress", "history", "chapter_update"] {
        conn.execute(
            &format!("UPDATE OR IGNORE {table} SET chapter_key = ?3 WHERE title_id = ?1 AND chapter_key = ?2"),
            params![title_id, from, to],
        )?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    fn archive(path: &Path, entries: &[(&str, &[u8])]) {
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        let mut zip = zip::ZipWriter::new(std::fs::File::create(path).unwrap());
        for (name, bytes) in entries {
            zip.start_file(*name, zip::write::SimpleFileOptions::default())
                .unwrap();
            zip.write_all(bytes).unwrap();
        }
        zip.finish().unwrap();
    }

    struct Pdfs;
    impl PdfReader for Pdfs {
        fn page_count(&self, path: String) -> u32 {
            if path.contains("locked") {
                0
            } else {
                3
            }
        }
    }

    const ID: &str = files::ID;

    fn add(core: &Core, paths: &[&Path]) -> AddFilesResult {
        let paths = paths.iter().map(|p| p.to_string_lossy().into()).collect();
        core.add_files(paths, vec![]).unwrap()
    }

    #[test]
    fn files_become_titles_and_are_read_in_place() {
        let dir = tempfile::tempdir().unwrap();
        let core = Core::in_memory().unwrap();
        let books = dir.path().join("My comics");
        let info = b"<?xml version='1.0'?><ComicInfo><Series>Ashen Crown</Series><Number>2</Number>\
            <Title>Smoke &amp; Fire</Title><Writer>A. Writer, B. Writer</Writer><Summary>It burns.</Summary>\
            <Manga>YesAndRightToLeft</Manga></ComicInfo>";
        archive(
            &books.join("ashen crown c010.cbz"),
            &[
                ("10.png", b"ten"),
                ("2.png", b"two"),
                ("__MACOSX/2.png", b"no"),
                ("notes.txt", b""),
            ],
        );
        archive(
            &books.join("sub/whatever.cbz"),
            &[
                ("ComicInfo.xml", info),
                ("a/1.jpg", b"first"),
                ("a/2.jpg", b"second"),
            ],
        );
        std::fs::write(books.join("Cat Diary.pdf"), b"%PDF").unwrap();
        std::fs::write(books.join("readme.txt"), b"x").unwrap();
        core.set_pdf_reader(Arc::new(Pdfs));

        let r = add(&core, &[&books]);
        assert_eq!((r.new_titles, r.added, r.known), (2, 3, 0));
        assert_eq!(r.only_title, None);
        assert!(r.problems.is_empty(), "{:?}", r.problems);
        let library = core.library(None).unwrap();
        assert_eq!(library.len(), 2);
        assert!(library.iter().all(|t| !t.needs_source));
        let title = library.iter().find(|t| t.unread_count == 2).unwrap();
        let m = core
            .manga_with_chapters(ID.into(), title.key.clone())
            .unwrap();
        assert_eq!(m.details.authors, ["A. Writer", "B. Writer"]);
        assert_eq!(m.details.description.as_deref(), Some("It burns."));
        let numbers: Vec<_> = m.chapters.iter().map(|c| c.number.unwrap()).collect();
        assert_eq!(numbers, [10.0, 2.0]);
        assert_eq!(m.chapters[1].title.as_deref(), Some("Smoke & Fire"));

        // Pages in counting order, without the Mac's leftovers.
        let pages = core
            .pages(ID.into(), title.key.clone(), m.chapters[0].clone())
            .unwrap();
        let bytes: Vec<_> = pages
            .iter()
            .map(|p| own_page(p.url.clone().unwrap()).unwrap())
            .collect();
        assert_eq!(bytes, [b"two".to_vec(), b"ten".to_vec()]);
        // The cover is the first file's first page.
        assert_eq!(own_page(m.details.cover_url.unwrap()).unwrap(), b"first");
        let pdf = library.iter().find(|t| t.unread_count == 1).unwrap();
        let c = core.stored_chapters(ID.into(), pdf.key.clone()).unwrap();
        let pages = core
            .pages(ID.into(), pdf.key.clone(), c[0].clone())
            .unwrap();
        assert_eq!(pages.len(), 3);
        assert!(pages[2]
            .url
            .as_deref()
            .unwrap()
            .starts_with("comicly-pdf:///"));

        // Again: nothing new. A refresh finds nothing either.
        let r = add(&core, &[&books]);
        assert_eq!((r.new_titles, r.added, r.known), (0, 0, 3));
        assert_eq!(core.refresh_library().unwrap().failed, 0);
        assert!(core.titles_without_source().unwrap().is_empty());
    }

    #[test]
    fn a_moved_file_keeps_its_reading() {
        let dir = tempfile::tempdir().unwrap();
        let core = Core::in_memory().unwrap();
        let (old, new) = (
            dir.path().join("a/Tide v01.cbz"),
            dir.path().join("b/Tide v01.cbz"),
        );
        archive(&old, &[("1.png", b"1"), ("2.png", b"2")]);
        let key = add(&core, &[&old]).only_title.unwrap();
        let c = core
            .stored_chapters(ID.into(), key.clone())
            .unwrap()
            .remove(0);
        core.record_progress(ID.into(), key.clone(), c.clone(), 1, 2)
            .unwrap();
        std::fs::create_dir_all(new.parent().unwrap()).unwrap();
        std::fs::rename(&old, &new).unwrap();
        let gone = core
            .pages(ID.into(), key.clone(), c)
            .unwrap_err()
            .to_string();
        assert!(gone.starts_with("The file isn't there any more"), "{gone}");

        assert_eq!(add(&core, &[&new]).added, 1);
        let chapters = core.stored_chapters(ID.into(), key.clone()).unwrap();
        assert_eq!(chapters.len(), 1);
        assert_eq!(chapters[0].key, new.to_string_lossy());
        let progress = core.chapter_progress(ID.into(), key).unwrap();
        assert!(progress[0].read && progress[0].chapter_key == chapters[0].key);
        assert_eq!(core.history(10, 0).unwrap().len(), 1);
    }

    #[test]
    fn what_cannot_be_read_says_why() {
        let dir = tempfile::tempdir().unwrap();
        let core = Core::in_memory().unwrap();
        core.set_pdf_reader(Arc::new(Pdfs));
        let p = |n: &str| dir.path().join(n);
        archive(&p("empty.cbz"), &[("a.txt", b"x")]);
        std::fs::write(p("broken.cbz"), b"PK nonsense").unwrap();
        std::fs::write(p("rar.cbz"), b"Rar!\x1a\x07").unwrap();
        std::fs::write(p("locked.pdf"), b"%PDF").unwrap();
        std::fs::write(p("song.mp3"), b"x").unwrap();
        let names = [
            "empty.cbz",
            "broken.cbz",
            "rar.cbz",
            "locked.pdf",
            "song.mp3",
            "missing.cbz",
        ];
        let paths: Vec<PathBuf> = names.iter().map(|n| p(n)).collect();
        let r = add(
            &core,
            &paths.iter().map(|p| p.as_path()).collect::<Vec<_>>(),
        );
        assert_eq!((r.new_titles, r.added), (0, 0));
        assert_eq!(
            r.problems
                .iter()
                .map(|x| x.name.as_str())
                .collect::<Vec<_>>(),
            names
        );
        let says =
            |i: usize, s: &str| assert!(r.problems[i].reason.contains(s), "{:?}", r.problems[i]);
        says(0, "no pictures");
        says(1, "damaged");
        says(2, "RAR");
        says(3, "password");
        says(4, "CBZ, ZIP, EPUB and PDF");
        says(5, "isn't there");
        assert!(core.library(None).unwrap().is_empty());
    }

    #[test]
    fn epubs_of_pictures_are_read_and_novels_are_not() {
        let dir = tempfile::tempdir().unwrap();
        let core = Core::in_memory().unwrap();
        let container = br#"<container><rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>"#;
        let opf = br#"<package xmlns:dc="x"><metadata><dc:title>Harbor, Vol. 2</dc:title><dc:creator>C. Author</dc:creator>
            <meta name="calibre:series" content="Harbor"/><meta name="calibre:series_index" content="2.0"/></metadata>
            <manifest><item id="b" href="text/2.xhtml"/><item id="a" href="text/1.xhtml"/></manifest>
            <spine page-progression-direction="rtl"><itemref idref="a"/><itemref idref="b"/></spine></package>"#;
        let one = br#"<html><head><title/></head><body><svg><image xlink:href="../img/z.jpg"/></svg></body></html>"#;
        let two = br#"<html><body><img src="../img/a%201.jpg"/></body></html>"#;
        let comic = dir.path().join("Harbor.epub");
        archive(
            &comic,
            &[
                ("META-INF/container.xml", container),
                ("OEBPS/book.opf", opf),
                ("OEBPS/text/1.xhtml", one),
                ("OEBPS/text/2.xhtml", two),
                ("OEBPS/img/a 1.jpg", b"second"),
                ("OEBPS/img/z.jpg", b"first"),
            ],
        );
        let key = add(&core, &[&comic]).only_title.unwrap();
        let m = core.manga_with_chapters(ID.into(), key.clone()).unwrap();
        assert_eq!(
            (m.details.title.as_str(), m.chapters[0].volume),
            ("Harbor", Some(2.0))
        );
        assert_eq!(m.details.viewer, crate::Viewer::RightToLeft);
        let pages = core.pages(ID.into(), key, m.chapters[0].clone()).unwrap();
        let bytes: Vec<_> = pages
            .iter()
            .map(|p| own_page(p.url.clone().unwrap()).unwrap())
            .collect();
        assert_eq!(bytes, [b"first".to_vec(), b"second".to_vec()]);

        let long = format!(
            "<html><body><img src=\"../img/z.jpg\"/><p>{}</p></body></html>",
            "word ".repeat(500)
        );
        let novel = dir.path().join("Novel.epub");
        archive(
            &novel,
            &[
                ("META-INF/container.xml", container),
                ("OEBPS/book.opf", opf),
                ("OEBPS/text/1.xhtml", long.as_bytes()),
                ("OEBPS/text/2.xhtml", long.as_bytes()),
                ("OEBPS/img/z.jpg", b"x"),
            ],
        );
        assert!(add(&core, &[&novel]).problems[0]
            .reason
            .starts_with("This book is text"));
    }
}
