//! M1 storage: source lists, installed sources, titles, library membership, history, onboarding.

use crate::db::Db;
use crate::source::{self, list::ListEntry, SourceManifest};
use crate::{CoreError, HistoryEntry, OnboardingStep, SourceInfo, SourceList};
use rusqlite::{params, OptionalExtension};
use std::collections::HashMap;

pub fn now() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

fn join_langs(l: &[String]) -> String {
    l.join(",")
}

fn split_langs(s: &str) -> Vec<String> {
    s.split(',')
        .filter(|x| !x.is_empty())
        .map(String::from)
        .collect()
}

fn host_of(url: &str) -> String {
    url::Url::parse(url)
        .ok()
        .and_then(|u| u.host_str().map(String::from))
        .unwrap_or_else(|| url.to_string())
}

/// (name, cover_url, url) of a stored title.
pub type TitleRow = (String, Option<String>, Option<String>);

/// An installed source's stored row (without the package).
#[derive(Debug, Clone)]
pub struct InstalledRow {
    pub manifest: SourceManifest,
    pub icon_url: Option<String>,
    pub list_url: Option<String>,
    pub preferred: bool,
}

impl Db {
    // ---- onboarding -------------------------------------------------------------------------

    pub fn step_done(&self, step: OnboardingStep) -> Result<bool, CoreError> {
        Ok(self.get(&step_key(step))?.as_deref() == Some("1"))
    }

    pub fn complete_step(&self, step: OnboardingStep) -> Result<(), CoreError> {
        self.conn.execute(
            "INSERT INTO setting (key, value) VALUES (?1, '1') ON CONFLICT (key) DO UPDATE SET value = '1'",
            [step_key(step)],
        )?;
        Ok(())
    }

    // ---- source lists -----------------------------------------------------------------------

    pub fn source_lists(&self) -> Result<Vec<SourceList>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT l.url, l.name, l.last_refreshed, l.error,
                    (SELECT COUNT(*) FROM source_list_entry e WHERE e.list_url = l.url)
             FROM source_list l ORDER BY l.sort, l.url",
        )?;
        let rows = st.query_map([], |r| {
            let url: String = r.get(0)?;
            let name: Option<String> = r.get(1)?;
            Ok(SourceList {
                name: name.unwrap_or_else(|| host_of(&url)),
                url,
                last_refreshed: r.get(2)?,
                error: r.get(3)?,
                source_count: r.get(4)?,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    pub fn source_list(&self, url: &str) -> Result<Option<SourceList>, CoreError> {
        Ok(self.source_lists()?.into_iter().find(|l| l.url == url))
    }

    pub fn add_source_list(&self, url: &str) -> Result<(), CoreError> {
        let n = self.conn.execute(
            "INSERT OR IGNORE INTO source_list (url, sort)
             VALUES (?1, (SELECT COALESCE(MAX(sort), 0) + 1 FROM source_list))",
            params![url],
        )?;
        if n == 0 {
            return Err(CoreError::DuplicateSourceList);
        }
        Ok(())
    }

    pub fn remove_source_list(&self, url: &str) -> Result<bool, CoreError> {
        Ok(self
            .conn
            .execute("DELETE FROM source_list WHERE url = ?1", [url])?
            > 0)
    }

    pub fn source_list_urls(&self) -> Result<Vec<String>, CoreError> {
        let mut st = self
            .conn
            .prepare("SELECT url FROM source_list ORDER BY sort, url")?;
        let rows = st.query_map([], |r| r.get(0))?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    /// Stores a fetched list's entries (replacing old ones) or records the fetch error.
    pub fn store_list(
        &mut self,
        url: &str,
        result: Result<&source::list::ParsedList, String>,
    ) -> Result<(), CoreError> {
        let tx = self.conn.transaction()?;
        match result {
            Ok(list) => {
                tx.execute("DELETE FROM source_list_entry WHERE list_url = ?1", [url])?;
                for e in &list.entries {
                    let m = &e.manifest;
                    tx.execute(
                        "INSERT OR REPLACE INTO source_list_entry
                         (list_url, id, name, version, icon_url, download_url, languages, content_rating, base_url)
                         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
                        params![
                            url,
                            m.id,
                            m.name,
                            m.version,
                            e.icon_url,
                            e.download_url,
                            join_langs(&m.languages),
                            source::rating_to_i64(m.content_rating),
                            m.base_url
                        ],
                    )?;
                }
                tx.execute(
                    "UPDATE source_list SET name = COALESCE(?2, name), last_refreshed = ?3, error = NULL WHERE url = ?1",
                    params![url, list.name, now()],
                )?;
            }
            Err(e) => {
                tx.execute(
                    "UPDATE source_list SET error = ?2 WHERE url = ?1",
                    params![url, e],
                )?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    /// Every list entry, newest version per source id, with the list it came from.
    pub fn list_entries(&self) -> Result<Vec<(String, ListEntry)>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT e.list_url, e.id, e.name, e.version, e.icon_url, e.download_url, e.languages,
                    e.content_rating, e.base_url
             FROM source_list_entry e JOIN source_list l ON l.url = e.list_url
             ORDER BY e.id, e.version DESC, l.sort",
        )?;
        let rows = st.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                ListEntry {
                    manifest: SourceManifest {
                        id: r.get(1)?,
                        name: r.get(2)?,
                        version: r.get(3)?,
                        languages: split_langs(&r.get::<_, String>(6)?),
                        content_rating: source::rating_from_i64(r.get(7)?),
                        base_url: r.get(8)?,
                    },
                    icon_url: r.get(4)?,
                    download_url: r.get(5)?,
                },
            ))
        })?;
        let mut out: Vec<(String, ListEntry)> = Vec::new();
        for row in rows {
            let row = row?;
            if out.last().map(|(_, e)| &e.manifest.id) != Some(&row.1.manifest.id) {
                out.push(row);
            }
        }
        Ok(out)
    }

    pub fn list_entry(&self, id: &str) -> Result<Option<(String, ListEntry)>, CoreError> {
        Ok(self
            .list_entries()?
            .into_iter()
            .find(|(_, e)| e.manifest.id == id))
    }

    // ---- installed sources ------------------------------------------------------------------

    pub fn installed(&self) -> Result<Vec<InstalledRow>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT id, name, version, languages, content_rating, icon_url, base_url, list_url, preferred
             FROM installed_source ORDER BY preferred DESC, sort, id",
        )?;
        let rows = st.query_map([], |r| {
            Ok(InstalledRow {
                manifest: SourceManifest {
                    id: r.get(0)?,
                    name: r.get(1)?,
                    version: r.get(2)?,
                    languages: split_langs(&r.get::<_, String>(3)?),
                    content_rating: source::rating_from_i64(r.get(4)?),
                    base_url: r.get(6)?,
                },
                icon_url: r.get(5)?,
                list_url: r.get(7)?,
                preferred: r.get::<_, i64>(8)? != 0,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    pub fn installed_row(&self, id: &str) -> Result<Option<InstalledRow>, CoreError> {
        Ok(self.installed()?.into_iter().find(|r| r.manifest.id == id))
    }

    /// `Some(None)` = installed without a package (built-in); `None` = not installed.
    pub fn package(&self, id: &str) -> Result<Option<Option<Vec<u8>>>, CoreError> {
        Ok(self
            .conn
            .query_row(
                "SELECT package FROM installed_source WHERE id = ?1",
                [id],
                |r| r.get(0),
            )
            .optional()?)
    }

    /// Installs or replaces a source, keeping its position and preferred flag on update.
    pub fn install(
        &self,
        m: &SourceManifest,
        icon_url: Option<&str>,
        list_url: Option<&str>,
        package: Option<&[u8]>,
    ) -> Result<(), CoreError> {
        self.conn.execute(
            "INSERT INTO installed_source
                 (id, name, version, languages, content_rating, icon_url, base_url, list_url, sort, installed_at, package)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8,
                     (SELECT COALESCE(MAX(sort), 0) + 1 FROM installed_source), ?9, ?10)
             ON CONFLICT (id) DO UPDATE SET name = excluded.name, version = excluded.version,
                 languages = excluded.languages, content_rating = excluded.content_rating,
                 icon_url = COALESCE(excluded.icon_url, icon_url), base_url = excluded.base_url,
                 list_url = COALESCE(excluded.list_url, list_url), package = excluded.package",
            params![
                m.id,
                m.name,
                m.version,
                join_langs(&m.languages),
                source::rating_to_i64(m.content_rating),
                icon_url,
                m.base_url,
                list_url,
                now(),
                package
            ],
        )?;
        Ok(())
    }

    pub fn uninstall(&self, id: &str) -> Result<bool, CoreError> {
        self.conn
            .execute("DELETE FROM source_default WHERE source_id = ?1", [id])?;
        Ok(self
            .conn
            .execute("DELETE FROM installed_source WHERE id = ?1", [id])?
            > 0)
    }

    pub fn set_preferred(&mut self, id: Option<&str>) -> Result<(), CoreError> {
        let tx = self.conn.transaction()?;
        tx.execute("UPDATE installed_source SET preferred = 0", [])?;
        if let Some(id) = id {
            if tx.execute(
                "UPDATE installed_source SET preferred = 1 WHERE id = ?1",
                [id],
            )? == 0
            {
                return Err(CoreError::SourceNotInstalled(id.into()));
            }
        }
        tx.commit()?;
        Ok(())
    }

    pub fn reorder_sources(&mut self, ids: &[String]) -> Result<(), CoreError> {
        let mut current: Vec<String> = self
            .installed()?
            .into_iter()
            .map(|r| r.manifest.id)
            .collect();
        let mut given = ids.to_vec();
        current.sort();
        given.sort();
        if current != given {
            let missing = ids
                .iter()
                .find(|i| !current.contains(i))
                .cloned()
                .unwrap_or_default();
            return Err(CoreError::SourceNotInstalled(missing));
        }
        let tx = self.conn.transaction()?;
        for (i, id) in ids.iter().enumerate() {
            tx.execute(
                "UPDATE installed_source SET sort = ?1 WHERE id = ?2",
                params![i as i64, id],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    /// Installed and available sources merged into `SourceInfo`s.
    pub fn source_infos(&self, installed_only: bool) -> Result<Vec<SourceInfo>, CoreError> {
        let entries = self.list_entries()?;
        let by_id: HashMap<&str, &(String, ListEntry)> = entries
            .iter()
            .map(|e| (e.1.manifest.id.as_str(), e))
            .collect();
        let installed = self.installed()?;
        let info = |m: &SourceManifest, icon: Option<String>| SourceInfo {
            id: m.id.clone(),
            name: m.name.clone(),
            lang: source::primary_lang(&m.languages),
            languages: m.languages.clone(),
            version: m.version,
            icon_url: icon,
            content_rating: m.content_rating,
            base_url: m.base_url.clone(),
            installed: false,
            update_available: false,
            preferred: false,
            list_url: None,
        };
        if installed_only {
            return Ok(installed
                .iter()
                .map(|r| {
                    let avail = by_id.get(r.manifest.id.as_str());
                    SourceInfo {
                        installed: true,
                        preferred: r.preferred,
                        list_url: r.list_url.clone(),
                        update_available: avail
                            .is_some_and(|(_, e)| e.manifest.version > r.manifest.version),
                        // An install without its own icon (the seeded demo, some .aix files)
                        // shows the list entry's icon.
                        ..info(
                            &r.manifest,
                            r.icon_url
                                .clone()
                                .or_else(|| avail.and_then(|(_, e)| e.icon_url.clone())),
                        )
                    }
                })
                .collect());
        }
        let inst: HashMap<&str, &InstalledRow> = installed
            .iter()
            .map(|r| (r.manifest.id.as_str(), r))
            .collect();
        let mut out: Vec<SourceInfo> = entries
            .iter()
            .map(|(list, e)| {
                let i = inst.get(e.manifest.id.as_str());
                SourceInfo {
                    installed: i.is_some(),
                    preferred: i.is_some_and(|r| r.preferred),
                    update_available: i.is_some_and(|r| e.manifest.version > r.manifest.version),
                    list_url: Some(list.clone()),
                    ..info(&e.manifest, e.icon_url.clone())
                }
            })
            .collect();
        out.sort_by(|a, b| {
            a.lang
                .cmp(&b.lang)
                .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
        });
        Ok(out)
    }

    // ---- titles and library -----------------------------------------------------------------

    pub fn upsert_title(
        &self,
        source_id: &str,
        key: &str,
        name: &str,
        cover_url: Option<&str>,
        url: Option<&str>,
    ) -> Result<i64, CoreError> {
        self.conn.execute(
            "INSERT INTO title (source_id, source_key, name, cover_url, url) VALUES (?1, ?2, ?3, ?4, ?5)
             ON CONFLICT (source_id, source_key) DO UPDATE SET
                 name = CASE WHEN excluded.name != '' THEN excluded.name ELSE name END,
                 cover_url = COALESCE(excluded.cover_url, cover_url),
                 url = COALESCE(excluded.url, url)",
            params![source_id, key, name, cover_url, url],
        )?;
        Ok(self.conn.query_row(
            "SELECT id FROM title WHERE source_id = ?1 AND source_key = ?2",
            params![source_id, key],
            |r| r.get(0),
        )?)
    }

    /// (name, cover_url, url) of a known title.
    pub fn title_by_key(&self, source_id: &str, key: &str) -> Result<Option<TitleRow>, CoreError> {
        Ok(self
            .conn
            .query_row(
                "SELECT name, cover_url, url FROM title WHERE source_id = ?1 AND source_key = ?2",
                params![source_id, key],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
            )
            .optional()?)
    }

    /// Library title id for a source title, if it is in the library.
    pub fn in_library(&self, source_id: &str, key: &str) -> Result<Option<i64>, CoreError> {
        Ok(self
            .conn
            .query_row(
                "SELECT t.id FROM title t JOIN library_entry l ON l.title_id = t.id
                 WHERE t.source_id = ?1 AND t.source_key = ?2",
                params![source_id, key],
                |r| r.get(0),
            )
            .optional()?)
    }

    fn title_exists(&self, title_id: i64) -> Result<bool, CoreError> {
        Ok(self
            .conn
            .query_row("SELECT 1 FROM title WHERE id = ?1", [title_id], |_| Ok(()))
            .optional()?
            .is_some())
    }

    fn check_folders(&self, ids: &[i64]) -> Result<(), CoreError> {
        for id in ids {
            let ok = self
                .conn
                .query_row("SELECT 1 FROM folder WHERE id = ?1", [id], |_| Ok(()))
                .optional()?
                .is_some();
            if !ok {
                return Err(CoreError::FolderNotFound);
            }
        }
        Ok(())
    }

    pub fn add_to_library(&mut self, title_id: i64, folder_ids: &[i64]) -> Result<(), CoreError> {
        self.check_folders(folder_ids)?;
        let tx = self.conn.transaction()?;
        tx.execute(
            "INSERT OR IGNORE INTO library_entry (title_id, added_at) VALUES (?1, ?2)",
            params![title_id, now()],
        )?;
        for f in folder_ids {
            tx.execute(
                "INSERT OR IGNORE INTO folder_entry (folder_id, title_id) VALUES (?1, ?2)",
                params![f, title_id],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    pub fn remove_from_library(&mut self, title_id: i64) -> Result<(), CoreError> {
        let tx = self.conn.transaction()?;
        let n = tx.execute("DELETE FROM library_entry WHERE title_id = ?1", [title_id])?;
        tx.execute("DELETE FROM folder_entry WHERE title_id = ?1", [title_id])?;
        tx.execute("DELETE FROM import_hold WHERE title_id = ?1", [title_id])?;
        tx.execute("DELETE FROM import_link WHERE title_id = ?1", [title_id])?;
        tx.commit()?;
        if n == 0 {
            return Err(CoreError::TitleNotFound);
        }
        Ok(())
    }

    pub fn title_folders(&self, title_id: i64) -> Result<Vec<i64>, CoreError> {
        if !self.title_exists(title_id)? {
            return Err(CoreError::TitleNotFound);
        }
        let mut st = self.conn.prepare(
            "SELECT e.folder_id FROM folder_entry e JOIN folder f ON f.id = e.folder_id
             WHERE e.title_id = ?1 ORDER BY f.kind = 'custom', f.sort, f.id",
        )?;
        let rows = st.query_map([title_id], |r| r.get(0))?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    pub fn set_title_folders(&mut self, title_id: i64, ids: &[i64]) -> Result<(), CoreError> {
        let in_lib = self
            .conn
            .query_row(
                "SELECT 1 FROM library_entry WHERE title_id = ?1",
                [title_id],
                |_| Ok(()),
            )
            .optional()?
            .is_some();
        if !in_lib {
            return Err(CoreError::TitleNotFound);
        }
        self.check_folders(ids)?;
        let tx = self.conn.transaction()?;
        tx.execute("DELETE FROM folder_entry WHERE title_id = ?1", [title_id])?;
        for f in ids {
            tx.execute(
                "INSERT OR IGNORE INTO folder_entry (folder_id, title_id) VALUES (?1, ?2)",
                params![f, title_id],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    // ---- history ----------------------------------------------------------------------------

    pub fn record_history(
        &self,
        title_id: i64,
        chapter_key: Option<&str>,
        chapter_label: Option<&str>,
    ) -> Result<(), CoreError> {
        self.conn.execute(
            "INSERT INTO history (title_id, chapter_key, chapter_label, read_at) VALUES (?1, ?2, ?3, ?4)
             ON CONFLICT (title_id) DO UPDATE SET
                 chapter_key = COALESCE(excluded.chapter_key, chapter_key),
                 chapter_label = COALESCE(excluded.chapter_label, chapter_label),
                 read_at = excluded.read_at",
            params![title_id, chapter_key, chapter_label, now()],
        )?;
        Ok(())
    }

    pub fn history(&self, limit: u32, offset: u32) -> Result<Vec<HistoryEntry>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT h.id, t.id, t.name, t.source_id, t.source_key, t.cover_url, h.chapter_key,
                    h.chapter_label, h.read_at
             FROM history h JOIN title t ON t.id = h.title_id
             ORDER BY h.read_at DESC, h.id DESC LIMIT ?1 OFFSET ?2",
        )?;
        let rows = st.query_map(params![limit, offset], |r| {
            Ok(HistoryEntry {
                id: r.get(0)?,
                title_id: r.get(1)?,
                title: r.get(2)?,
                source_id: r.get(3)?,
                key: r.get(4)?,
                cover_url: r.get(5)?,
                chapter_key: r.get(6)?,
                chapter_label: r.get(7)?,
                last_read_at: r.get(8)?,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    pub fn remove_history(&self, id: i64) -> Result<(), CoreError> {
        self.conn
            .execute("DELETE FROM history WHERE id = ?1", [id])?;
        Ok(())
    }

    pub fn clear_history(&self) -> Result<(), CoreError> {
        self.conn.execute("DELETE FROM history", [])?;
        Ok(())
    }

    // ---- per-source key/value store (Aidoku "defaults") -----------------------------------
    // Used by the WASM runtime.

    #[cfg(feature = "sources")]
    pub fn source_defaults(&self, source_id: &str) -> Result<Vec<(String, String)>, CoreError> {
        let mut st = self
            .conn
            .prepare("SELECT key, value FROM source_default WHERE source_id = ?1")?;
        let rows = st.query_map([source_id], |r| Ok((r.get(0)?, r.get(1)?)))?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    pub fn set_source_default(
        &self,
        source_id: &str,
        key: &str,
        value: Option<&str>,
    ) -> Result<(), CoreError> {
        match value {
            Some(v) => self.conn.execute(
                "INSERT INTO source_default (source_id, key, value) VALUES (?1, ?2, ?3)
                 ON CONFLICT (source_id, key) DO UPDATE SET value = excluded.value",
                params![source_id, key, v],
            )?,
            None => self.conn.execute(
                "DELETE FROM source_default WHERE source_id = ?1 AND key = ?2",
                params![source_id, key],
            )?,
        };
        Ok(())
    }
}

impl Db {
    // ---- web sessions (B6) ------------------------------------------------------------------

    pub fn web_sessions(&self) -> Result<Vec<crate::WebSession>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT host, cookies, user_agent, updated_at FROM web_session ORDER BY host",
        )?;
        let rows = st.query_map([], |r| {
            let cookies: String = r.get(1)?;
            Ok(crate::WebSession {
                host: r.get(0)?,
                cookies: serde_json::from_str(&cookies).unwrap_or_default(),
                user_agent: r.get(2)?,
                updated_at: r.get(3)?,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    pub fn set_web_session(
        &self,
        host: &str,
        cookies: &[String],
        user_agent: Option<&str>,
    ) -> Result<(), CoreError> {
        self.conn.execute(
            "INSERT INTO web_session (host, cookies, user_agent, updated_at) VALUES (?1, ?2, ?3, ?4)
             ON CONFLICT (host) DO UPDATE SET cookies = excluded.cookies,
                 user_agent = excluded.user_agent, updated_at = excluded.updated_at",
            params![
                host,
                serde_json::to_string(cookies).unwrap_or_else(|_| "[]".into()),
                user_agent,
                now()
            ],
        )?;
        Ok(())
    }

    pub fn clear_web_sessions(&self, host: Option<&str>) -> Result<(), CoreError> {
        match host {
            Some(h) => self
                .conn
                .execute("DELETE FROM web_session WHERE host = ?1", [h])?,
            None => self.conn.execute("DELETE FROM web_session", [])?,
        };
        Ok(())
    }
}

fn step_key(step: OnboardingStep) -> String {
    let k = match step {
        OnboardingStep::Welcome => "welcome",
        OnboardingStep::Sources => "sources",
        OnboardingStep::Tracker => "tracker",
        OnboardingStep::Upscaling => "upscaling",
    };
    format!("onboarding.{k}")
}
