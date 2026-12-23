//! M2 storage: stored chapters, reading progress, reading mode per title.

use crate::db::Db;
use crate::db_m1::now;
use crate::{Chapter, ChapterProgress, CoreError, ReadingMode, TitleReadingMode, Viewer};
use rusqlite::{params, OptionalExtension};

fn mode_to_i64(m: ReadingMode) -> i64 {
    match m {
        ReadingMode::LeftToRight => 1,
        ReadingMode::RightToLeft => 2,
        ReadingMode::Vertical => 3,
        ReadingMode::Webtoon => 4,
    }
}

fn mode_from_i64(v: i64) -> Option<ReadingMode> {
    Some(match v {
        1 => ReadingMode::LeftToRight,
        2 => ReadingMode::RightToLeft,
        3 => ReadingMode::Vertical,
        4 => ReadingMode::Webtoon,
        _ => return None,
    })
}

/// The reading mode a source's viewer suggests.
pub fn viewer_mode(v: Viewer) -> Option<ReadingMode> {
    match v {
        Viewer::Unknown => None,
        Viewer::LeftToRight => Some(ReadingMode::LeftToRight),
        Viewer::RightToLeft => Some(ReadingMode::RightToLeft),
        Viewer::Vertical => Some(ReadingMode::Vertical),
        Viewer::Webtoon => Some(ReadingMode::Webtoon),
    }
}

/// What "Automatic" reads a title as: the source's viewer when it gives one, else long strip for
/// titles tagged as Korean / Chinese comics or webtoons (design T4: "Auto picks right-to-left for
/// manga, long strip for manhwa, manhua and webtoons"). None = no hint (right to left).
pub fn suggested_mode(viewer: Viewer, tags: &[String]) -> Option<ReadingMode> {
    viewer_mode(viewer).or_else(|| {
        let strip = [
            "manhwa",
            "manhua",
            "webtoon",
            "webtoons",
            "long strip",
            "long-strip",
        ];
        tags.iter()
            .any(|t| strip.contains(&t.trim().to_lowercase().as_str()))
            .then_some(ReadingMode::Webtoon)
    })
}

/// Stored in `title.reading_mode`: NULL = Default, 5 = Automatic, 1–4 a fixed mode.
const AUTOMATIC: i64 = 5;

fn choice_from_i64(v: Option<i64>) -> TitleReadingMode {
    match v {
        None => TitleReadingMode::Default,
        Some(AUTOMATIC) => TitleReadingMode::Automatic,
        Some(n) => match mode_from_i64(n) {
            Some(ReadingMode::LeftToRight) => TitleReadingMode::LeftToRight,
            Some(ReadingMode::RightToLeft) => TitleReadingMode::RightToLeft,
            Some(ReadingMode::Vertical) => TitleReadingMode::Vertical,
            Some(ReadingMode::Webtoon) => TitleReadingMode::Webtoon,
            None => TitleReadingMode::Default,
        },
    }
}

fn choice_to_i64(c: TitleReadingMode) -> Option<i64> {
    match c {
        TitleReadingMode::Default => None,
        TitleReadingMode::Automatic => Some(AUTOMATIC),
        TitleReadingMode::LeftToRight => Some(mode_to_i64(ReadingMode::LeftToRight)),
        TitleReadingMode::RightToLeft => Some(mode_to_i64(ReadingMode::RightToLeft)),
        TitleReadingMode::Vertical => Some(mode_to_i64(ReadingMode::Vertical)),
        TitleReadingMode::Webtoon => Some(mode_to_i64(ReadingMode::Webtoon)),
    }
}

impl Db {
    pub fn title_id(&self, source_id: &str, key: &str) -> Result<Option<i64>, CoreError> {
        Ok(self
            .conn
            .query_row(
                "SELECT id FROM title WHERE source_id = ?1 AND source_key = ?2",
                params![source_id, key],
                |r| r.get(0),
            )
            .optional()?)
    }

    /// Replaces a title's stored chapters (source order, newest first). Progress is kept.
    /// For a library title that had chapters stored already, chapters not seen before are noted
    /// for the Updates feed (L10); returns how many.
    pub fn store_chapters(
        &mut self,
        title_id: i64,
        chapters: &[Chapter],
    ) -> Result<u32, CoreError> {
        let tx = self.conn.transaction()?;
        let before: std::collections::HashSet<String> = {
            let mut st = tx.prepare("SELECT key FROM chapter WHERE title_id = ?1")?;
            let keys = st.query_map([title_id], |r| r.get(0))?;
            keys.collect::<Result<_, _>>()?
        };
        let in_library = tx
            .query_row(
                "SELECT 1 FROM library_entry WHERE title_id = ?1",
                [title_id],
                |_| Ok(()),
            )
            .optional()?
            .is_some();
        let mut found = 0;
        // Every key new means the source changed its keys (an update), not a batch of new chapters.
        if in_library && chapters.iter().any(|c| before.contains(&c.key)) {
            let now = crate::db_m1::now();
            let mut st = tx.prepare(
                "INSERT OR IGNORE INTO chapter_update (title_id, chapter_key, found_at) VALUES (?1, ?2, ?3)",
            )?;
            for c in chapters.iter().filter(|c| !before.contains(&c.key)) {
                found += st.execute(params![title_id, c.key, now])? as u32;
            }
        }
        tx.execute("DELETE FROM chapter WHERE title_id = ?1", [title_id])?;
        {
            let mut st = tx.prepare(
                "INSERT OR IGNORE INTO chapter (title_id, key, sort, name, number, volume, date_uploaded,
                     scanlators, lang, url, thumbnail, locked)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)",
            )?;
            for (i, c) in chapters.iter().enumerate() {
                st.execute(params![
                    title_id,
                    c.key,
                    i as i64,
                    c.title,
                    c.number,
                    c.volume,
                    c.date_uploaded,
                    c.scanlators.join("\n"),
                    c.lang,
                    c.url,
                    c.thumbnail,
                    c.locked as i64
                ])?;
            }
        }
        tx.commit()?;
        Ok(found)
    }

    pub fn stored_chapters(&self, title_id: i64) -> Result<Vec<Chapter>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT key, name, number, volume, date_uploaded, scanlators, lang, url, thumbnail, locked
             FROM chapter WHERE title_id = ?1 ORDER BY sort",
        )?;
        let rows = st.query_map([title_id], |r| {
            let scan: String = r.get(5)?;
            Ok(Chapter {
                key: r.get(0)?,
                title: r.get(1)?,
                number: r.get::<_, Option<f64>>(2)?.map(|v| v as f32),
                volume: r.get::<_, Option<f64>>(3)?.map(|v| v as f32),
                date_uploaded: r.get(4)?,
                scanlators: scan
                    .split('\n')
                    .filter(|s| !s.is_empty())
                    .map(String::from)
                    .collect(),
                lang: r.get(6)?,
                url: r.get(7)?,
                thumbnail: r.get(8)?,
                locked: r.get::<_, i64>(9)? != 0,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    pub fn progress(&self, title_id: i64) -> Result<Vec<ChapterProgress>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT chapter_key, read, page, page_count, updated_at FROM chapter_progress
             WHERE title_id = ?1 ORDER BY updated_at DESC, chapter_key",
        )?;
        let rows = st.query_map([title_id], |r| {
            Ok(ChapterProgress {
                chapter_key: r.get(0)?,
                read: r.get::<_, i64>(1)? != 0,
                page: r.get(2)?,
                page_count: r.get(3)?,
                updated_at: r.get(4)?,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    /// Records the page shown. A chapter once read stays read.
    pub fn set_progress(
        &self,
        title_id: i64,
        chapter_key: &str,
        page: u32,
        page_count: u32,
    ) -> Result<(), CoreError> {
        let read = page_count > 0 && page + 1 >= page_count;
        self.conn.execute(
            "INSERT INTO chapter_progress (title_id, chapter_key, read, page, page_count, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)
             ON CONFLICT (title_id, chapter_key) DO UPDATE SET read = MAX(read, excluded.read),
                 page = excluded.page, page_count = excluded.page_count, updated_at = excluded.updated_at",
            params![title_id, chapter_key, read as i64, page, page_count, now()],
        )?;
        Ok(())
    }

    pub fn mark_read(
        &mut self,
        title_id: i64,
        keys: &[String],
        read: bool,
    ) -> Result<(), CoreError> {
        let tx = self.conn.transaction()?;
        for k in keys {
            if read {
                tx.execute(
                    "INSERT INTO chapter_progress (title_id, chapter_key, read, page, updated_at)
                     VALUES (?1, ?2, 1, 0, ?3)
                     ON CONFLICT (title_id, chapter_key) DO UPDATE SET read = 1, updated_at = excluded.updated_at",
                    params![title_id, k, now()],
                )?;
            } else {
                tx.execute(
                    "DELETE FROM chapter_progress WHERE title_id = ?1 AND chapter_key = ?2",
                    params![title_id, k],
                )?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    /// Stores what "Automatic" reads the title as (from the source's viewer and the title's tags).
    pub fn set_viewer(
        &self,
        title_id: i64,
        viewer: Viewer,
        tags: &[String],
    ) -> Result<(), CoreError> {
        let v = suggested_mode(viewer, tags).map(mode_to_i64);
        self.conn.execute(
            "UPDATE title SET viewer = ?2 WHERE id = ?1",
            params![title_id, v],
        )?;
        Ok(())
    }

    /// (the user's choice for the title, what Automatic suggests)
    pub fn reading_modes(
        &self,
        title_id: i64,
    ) -> Result<(TitleReadingMode, Option<ReadingMode>), CoreError> {
        let (o, v): (Option<i64>, Option<i64>) = self.conn.query_row(
            "SELECT reading_mode, viewer FROM title WHERE id = ?1",
            [title_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )?;
        Ok((choice_from_i64(o), v.and_then(mode_from_i64)))
    }

    pub fn set_reading_mode(&self, title_id: i64, mode: TitleReadingMode) -> Result<(), CoreError> {
        self.conn.execute(
            "UPDATE title SET reading_mode = ?2 WHERE id = ?1",
            params![title_id, choice_to_i64(mode)],
        )?;
        Ok(())
    }
}
