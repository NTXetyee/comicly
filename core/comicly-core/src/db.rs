//! SQLite storage. Only the core opens the database; native code never does.

use crate::{AppSettings, CoreError, Folder, FolderKind, LibraryItem, Theme};
use rusqlite::{params, Connection, OptionalExtension};
use std::path::Path;

/// Numbered migrations. Never edit one that has shipped; append a new one.
const MIGRATIONS: &[&str] = &[
    // 1: folders, titles, library, settings
    r#"
    CREATE TABLE folder (
        id INTEGER PRIMARY KEY,
        name TEXT NOT NULL,
        kind TEXT NOT NULL CHECK (kind IN ('tracker_status', 'custom')),
        status_key TEXT UNIQUE,
        sort INTEGER NOT NULL
    );
    CREATE UNIQUE INDEX folder_name ON folder (name COLLATE NOCASE);
    CREATE TABLE title (
        id INTEGER PRIMARY KEY,
        source_id TEXT NOT NULL,
        source_key TEXT NOT NULL,
        name TEXT NOT NULL,
        cover_url TEXT,
        UNIQUE (source_id, source_key)
    );
    CREATE TABLE library_entry (
        title_id INTEGER PRIMARY KEY REFERENCES title (id) ON DELETE CASCADE,
        added_at INTEGER NOT NULL,
        unread_count INTEGER NOT NULL DEFAULT 0,
        downloaded_count INTEGER NOT NULL DEFAULT 0
    );
    CREATE TABLE folder_entry (
        folder_id INTEGER NOT NULL REFERENCES folder (id) ON DELETE CASCADE,
        title_id INTEGER NOT NULL REFERENCES title (id) ON DELETE CASCADE,
        PRIMARY KEY (folder_id, title_id)
    );
    CREATE TABLE setting (key TEXT PRIMARY KEY, value TEXT NOT NULL);
    INSERT INTO folder (name, kind, status_key, sort) VALUES
        ('Reading', 'tracker_status', 'reading', 0),
        ('Plan to Read', 'tracker_status', 'planning', 1),
        ('Completed', 'tracker_status', 'completed', 2),
        ('On Hold', 'tracker_status', 'on_hold', 3),
        ('Dropped', 'tracker_status', 'dropped', 4),
        ('Rereading', 'tracker_status', 'rereading', 5);
    "#,
];

pub struct Db {
    conn: Connection,
}

impl Db {
    pub fn open(path: &Path) -> Result<Self, CoreError> {
        let conn = Connection::open(path)?;
        conn.pragma_update(None, "journal_mode", "WAL")?;
        Self::init(conn)
    }

    pub fn open_in_memory() -> Result<Self, CoreError> {
        Self::init(Connection::open_in_memory()?)
    }

    fn init(mut conn: Connection) -> Result<Self, CoreError> {
        conn.pragma_update(None, "foreign_keys", "ON")?;
        let version: usize = conn.pragma_query_value(None, "user_version", |r| r.get(0))?;
        let tx = conn.transaction()?;
        for (i, m) in MIGRATIONS.iter().enumerate().skip(version) {
            tx.execute_batch(m)?;
            tx.pragma_update(None, "user_version", i + 1)?;
        }
        tx.commit()?;
        Ok(Self { conn })
    }

    pub fn folders(&self) -> Result<Vec<Folder>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT f.id, f.name, f.kind, f.status_key,
                    (SELECT COUNT(*) FROM folder_entry e WHERE e.folder_id = f.id)
             FROM folder f ORDER BY f.kind = 'custom', f.sort, f.id",
        )?;
        let rows = st.query_map([], |r| {
            Ok(Folder {
                id: r.get(0)?,
                name: r.get(1)?,
                kind: if r.get::<_, String>(2)? == "custom" {
                    FolderKind::Custom
                } else {
                    FolderKind::TrackerStatus
                },
                status_key: r.get(3)?,
                title_count: r.get(4)?,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    fn check_name(&self, name: &str, except: Option<i64>) -> Result<String, CoreError> {
        let name = name.trim();
        if name.is_empty() {
            return Err(CoreError::InvalidName);
        }
        let clash: Option<i64> = self
            .conn
            .query_row(
                "SELECT id FROM folder WHERE name = ?1 COLLATE NOCASE",
                [name],
                |r| r.get(0),
            )
            .optional()?;
        match clash {
            Some(id) if Some(id) != except => Err(CoreError::DuplicateName),
            _ => Ok(name.to_string()),
        }
    }

    fn custom_folder(&self, id: i64) -> Result<(), CoreError> {
        let kind: Option<String> = self
            .conn
            .query_row("SELECT kind FROM folder WHERE id = ?1", [id], |r| r.get(0))
            .optional()?;
        match kind.as_deref() {
            None => Err(CoreError::FolderNotFound),
            Some("custom") => Ok(()),
            Some(_) => Err(CoreError::FolderLocked),
        }
    }

    pub fn create_folder(&self, name: &str) -> Result<Folder, CoreError> {
        let name = self.check_name(name, None)?;
        self.conn.execute(
            "INSERT INTO folder (name, kind, sort) VALUES (?1, 'custom', (SELECT COALESCE(MAX(sort), 0) + 1 FROM folder))",
            [&name],
        )?;
        Ok(Folder {
            id: self.conn.last_insert_rowid(),
            name,
            kind: FolderKind::Custom,
            status_key: None,
            title_count: 0,
        })
    }

    pub fn rename_folder(&self, id: i64, name: &str) -> Result<(), CoreError> {
        self.custom_folder(id)?;
        let name = self.check_name(name, Some(id))?;
        self.conn.execute(
            "UPDATE folder SET name = ?1 WHERE id = ?2",
            params![name, id],
        )?;
        Ok(())
    }

    pub fn delete_folder(&self, id: i64) -> Result<(), CoreError> {
        self.custom_folder(id)?;
        self.conn
            .execute("DELETE FROM folder WHERE id = ?1", [id])?;
        Ok(())
    }

    pub fn library(&self, folder_id: Option<i64>) -> Result<Vec<LibraryItem>, CoreError> {
        let mut st = self.conn.prepare(
            "SELECT t.id, t.name, t.cover_url, t.source_id, l.unread_count, l.downloaded_count
             FROM library_entry l JOIN title t ON t.id = l.title_id
             WHERE ?1 IS NULL OR EXISTS (SELECT 1 FROM folder_entry e WHERE e.title_id = t.id AND e.folder_id = ?1)
             ORDER BY t.name COLLATE NOCASE",
        )?;
        let rows = st.query_map([folder_id], |r| {
            Ok(LibraryItem {
                title_id: r.get(0)?,
                name: r.get(1)?,
                cover_url: r.get(2)?,
                source_id: r.get(3)?,
                unread_count: r.get(4)?,
                downloaded_count: r.get(5)?,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    fn get(&self, key: &str) -> Result<Option<String>, CoreError> {
        Ok(self
            .conn
            .query_row("SELECT value FROM setting WHERE key = ?1", [key], |r| {
                r.get(0)
            })
            .optional()?)
    }

    pub fn settings(&self) -> Result<AppSettings, CoreError> {
        let d = AppSettings::default();
        Ok(AppSettings {
            theme: match self.get("theme")?.as_deref() {
                Some("light") => Theme::Light,
                Some("dark") => Theme::Dark,
                Some("system") => Theme::System,
                _ => d.theme,
            },
            true_black: self
                .get("true_black")?
                .map(|v| v == "1")
                .unwrap_or(d.true_black),
            grid_columns_portrait: self
                .get("grid_columns_portrait")?
                .and_then(|v| v.parse().ok())
                .unwrap_or(d.grid_columns_portrait),
        })
    }

    pub fn set_settings(&self, s: &AppSettings) -> Result<(), CoreError> {
        let theme = match s.theme {
            Theme::System => "system",
            Theme::Light => "light",
            Theme::Dark => "dark",
        };
        let cols = s.grid_columns_portrait.clamp(2, 5).to_string();
        let tb = if s.true_black { "1" } else { "0" };
        for (k, v) in [
            ("theme", theme),
            ("true_black", tb),
            ("grid_columns_portrait", cols.as_str()),
        ] {
            self.conn.execute(
                "INSERT INTO setting (key, value) VALUES (?1, ?2) ON CONFLICT (key) DO UPDATE SET value = excluded.value",
                params![k, v],
            )?;
        }
        Ok(())
    }
}
