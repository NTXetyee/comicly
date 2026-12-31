//! Upscaling (design chapter 5, M4): settings, per-title choice, look-ahead order and the disk
//! cache. Inference is native (each platform's `Upscaler`: Windows ML / DirectML, Core ML, LiteRT);
//! the core decides what to upscale next and keeps the results.

use crate::db::Db;
use crate::db_m1::now;
use crate::{Core, CoreError};
use rusqlite::{params, OptionalExtension};
use std::path::PathBuf;

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum UpscaleModel {
    /// Real-ESRGAN AnimeVideo v3: NPU first, then GPU.
    AnimeVideoV3,
    /// Anime4K shaders: GPU only, fastest, lighter cleanup (its mode A: Restore, then Upscale).
    Anime4K,
}

impl UpscaleModel {
    fn key(self) -> &'static str {
        match self {
            UpscaleModel::AnimeVideoV3 => "animevideov3",
            UpscaleModel::Anime4K => "anime4k",
        }
    }

    /// The model in a cached page's key. It changes when a model's result does, so pages from before are upscaled again.
    fn cache_key(self) -> &'static str {
        match self {
            UpscaleModel::Anime4K => "anime4k-a",
            m => m.key(),
        }
    }

    fn parse(s: &str) -> Option<Self> {
        match s {
            "animevideov3" => Some(UpscaleModel::AnimeVideoV3),
            "anime4k" => Some(UpscaleModel::Anime4K),
            _ => None,
        }
    }
}

/// How "Download upscaled" saves pages (T5 › Download upscaled › Saved format).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum BakeFormat {
    /// About a third smaller than PNG, same pixels.
    WebpLossless,
    Png,
}

/// Settings › Upscaling (T5).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct UpscaleSettings {
    /// "Upscale while reading" for every title without its own choice. Off by default.
    pub while_reading: bool,
    pub model: UpscaleModel,
    /// 2, 3 or 4.
    pub scale: u32,
    /// Pages upscaled ahead of the one on screen (0–10).
    pub pages_ahead: u32,
    /// Pages taller than this (in source pixels) are shown as they are. 0 = no limit.
    pub skip_taller_than: u32,
    /// Disk cache limit in MB (at least 50).
    pub cache_limit_mb: u32,
    /// "Download upscaled" bakes only while the device is charging.
    pub only_while_charging: bool,
    /// "Download upscaled" waits while battery saver (Low Power Mode, Energy saver) is on.
    pub pause_in_battery_saver: bool,
    pub bake_format: BakeFormat,
    /// Holding a page shows the original (R3).
    pub show_original_while_held: bool,
}

impl Default for UpscaleSettings {
    fn default() -> Self {
        Self {
            while_reading: false,
            model: UpscaleModel::AnimeVideoV3,
            scale: 2,
            pages_ahead: 3,
            skip_taller_than: 4000,
            cache_limit_mb: 500,
            only_while_charging: false,
            pause_in_battery_saver: true,
            bake_format: BakeFormat::WebpLossless,
            show_original_while_held: true,
        }
    }
}

/// A title's upscaling choice (R3): its own when set, else the settings' defaults.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TitleUpscale {
    pub on: bool,
    pub model: UpscaleModel,
    pub scale: u32,
}

/// One upscaled page in the cache.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct UpscaleKey {
    pub source_id: String,
    pub manga_key: String,
    pub chapter_key: String,
    pub page: u32,
    pub model: UpscaleModel,
    pub scale: u32,
    /// The page was cut by `page_crop` before it was upscaled.
    #[uniffi(default = false)]
    pub cropped: bool,
}

impl UpscaleKey {
    fn text(&self) -> String {
        format!(
            "{}\u{1f}{}\u{1f}{}\u{1f}{}\u{1f}{}\u{1f}{}{}",
            self.source_id,
            self.manga_key,
            self.chapter_key,
            self.page,
            self.model.cache_key(),
            self.scale,
            if self.cropped { "\u{1f}cropped" } else { "" }
        )
    }

    /// File name: FNV-1a of the key, so any characters in keys are fine.
    fn file_name(&self) -> String {
        let mut h: u64 = 0xcbf2_9ce4_8422_2325;
        for b in self.text().bytes() {
            h ^= b as u64;
            h = h.wrapping_mul(0x0000_0100_0000_01b3);
        }
        format!("{h:016x}.png")
    }
}

/// Look-ahead (design 5, pipeline): the page on screen first, then `ahead` pages in reading order.
pub(crate) fn order(current: u32, count: u32, ahead: u32, forward: bool) -> Vec<u32> {
    if count == 0 || current >= count {
        return Vec::new();
    }
    let mut v = vec![current];
    for i in 1..=ahead {
        let next = if forward {
            current.checked_add(i).filter(|&p| p < count)
        } else {
            current.checked_sub(i)
        };
        match next {
            Some(p) => v.push(p),
            None => break,
        }
    }
    v
}

impl Db {
    fn upscale_settings(&self) -> Result<UpscaleSettings, CoreError> {
        let d = UpscaleSettings::default();
        let num = |k: &str, def: u32| -> Result<u32, CoreError> {
            Ok(self.get(k)?.and_then(|v| v.parse().ok()).unwrap_or(def))
        };
        let flag = |k: &str, def: bool| -> Result<bool, CoreError> {
            Ok(self.get(k)?.map(|v| v == "1").unwrap_or(def))
        };
        Ok(UpscaleSettings {
            while_reading: flag("upscale_while_reading", d.while_reading)?,
            model: self
                .get("upscale_model")?
                .and_then(|v| UpscaleModel::parse(&v))
                .unwrap_or(d.model),
            scale: num("upscale_scale", d.scale)?,
            pages_ahead: num("upscale_pages_ahead", d.pages_ahead)?,
            skip_taller_than: num("upscale_skip_taller_than", d.skip_taller_than)?,
            cache_limit_mb: num("upscale_cache_limit_mb", d.cache_limit_mb)?,
            only_while_charging: flag("upscale_only_while_charging", d.only_while_charging)?,
            pause_in_battery_saver: flag("upscale_pause_in_saver", d.pause_in_battery_saver)?,
            bake_format: match self.get("upscale_bake_format")?.as_deref() {
                Some("png") => BakeFormat::Png,
                Some("webp") => BakeFormat::WebpLossless,
                _ => d.bake_format,
            },
            show_original_while_held: flag(
                "upscale_show_original_while_held",
                d.show_original_while_held,
            )?,
        })
    }

    fn set_upscale_settings(&self, s: &UpscaleSettings) -> Result<(), CoreError> {
        let b = |v: bool| if v { "1" } else { "0" }.to_string();
        let pairs = [
            ("upscale_while_reading", b(s.while_reading)),
            ("upscale_model", s.model.key().to_string()),
            ("upscale_scale", s.scale.clamp(2, 4).to_string()),
            ("upscale_pages_ahead", s.pages_ahead.min(10).to_string()),
            ("upscale_skip_taller_than", s.skip_taller_than.to_string()),
            (
                "upscale_cache_limit_mb",
                s.cache_limit_mb.max(50).to_string(),
            ),
            ("upscale_only_while_charging", b(s.only_while_charging)),
            ("upscale_pause_in_saver", b(s.pause_in_battery_saver)),
            (
                "upscale_bake_format",
                match s.bake_format {
                    BakeFormat::WebpLossless => "webp",
                    BakeFormat::Png => "png",
                }
                .to_string(),
            ),
            (
                "upscale_show_original_while_held",
                b(s.show_original_while_held),
            ),
        ];
        for (k, v) in pairs {
            self.conn.execute(
                "INSERT INTO setting (key, value) VALUES (?1, ?2) ON CONFLICT (key) DO UPDATE SET value = excluded.value",
                params![k, v],
            )?;
        }
        Ok(())
    }
}

#[uniffi::export]
impl Core {
    pub fn upscale_settings(&self) -> Result<UpscaleSettings, CoreError> {
        self.db.lock().unwrap().upscale_settings()
    }

    /// Saves Settings › Upscaling (scale clamped to 2–4, pages ahead to 0–10, cache to ≥ 50 MB)
    /// and trims the cache to the new limit. Emits SettingsChanged.
    pub fn set_upscale_settings(&self, settings: UpscaleSettings) -> Result<(), CoreError> {
        self.db.lock().unwrap().set_upscale_settings(&settings)?;
        self.trim_upscale_cache()?;
        self.emit(crate::CoreEvent::SettingsChanged);
        Ok(())
    }

    /// The title's own choice (R3), else the settings' defaults.
    pub fn title_upscale(
        &self,
        source_id: String,
        manga_key: String,
    ) -> Result<TitleUpscale, CoreError> {
        let db = self.db.lock().unwrap();
        let s = db.upscale_settings()?;
        let own = match db.title_id(&source_id, &manga_key)? {
            Some(id) => db
                .conn
                .query_row(
                    "SELECT on_, model, scale FROM title_upscale WHERE title_id = ?1",
                    [id],
                    |r| {
                        Ok((
                            r.get::<_, bool>(0)?,
                            r.get::<_, String>(1)?,
                            r.get::<_, u32>(2)?,
                        ))
                    },
                )
                .optional()?,
            None => None,
        };
        Ok(match own {
            Some((on, model, scale)) => TitleUpscale {
                on,
                model: UpscaleModel::parse(&model).unwrap_or(s.model),
                scale: scale.clamp(2, 4),
            },
            None => TitleUpscale {
                on: s.while_reading,
                model: s.model,
                scale: s.scale,
            },
        })
    }

    /// Sets the title's own choice (R3). The title must be known (opened before).
    pub fn set_title_upscale(
        &self,
        source_id: String,
        manga_key: String,
        upscale: TitleUpscale,
    ) -> Result<(), CoreError> {
        let db = self.db.lock().unwrap();
        let id = db
            .title_id(&source_id, &manga_key)?
            .ok_or(CoreError::TitleNotFound)?;
        db.conn.execute(
            "INSERT INTO title_upscale (title_id, on_, model, scale) VALUES (?1, ?2, ?3, ?4)
             ON CONFLICT (title_id) DO UPDATE SET on_ = excluded.on_, model = excluded.model, scale = excluded.scale",
            params![id, upscale.on, upscale.model.key(), upscale.scale.clamp(2, 4)],
        )?;
        Ok(())
    }

    /// Pages to upscale, in order: the one on screen, then `ahead` more in reading direction.
    pub fn upscale_order(&self, current: u32, count: u32, ahead: u32, forward: bool) -> Vec<u32> {
        order(current, count, ahead, forward)
    }

    /// The cached upscaled page's file, if there is one (and marks it used).
    pub fn upscale_cached(&self, key: UpscaleKey) -> Result<Option<String>, CoreError> {
        let db = self.db.lock().unwrap();
        let path: Option<String> = db
            .conn
            .query_row(
                "SELECT path FROM upscale_cache WHERE key = ?1",
                [key.text()],
                |r| r.get(0),
            )
            .optional()?;
        match path {
            Some(p) if std::path::Path::new(&p).exists() => {
                db.conn.execute(
                    "UPDATE upscale_cache SET last_used = ?2 WHERE key = ?1",
                    params![key.text(), now()],
                )?;
                Ok(Some(p))
            }
            Some(_) => {
                db.conn
                    .execute("DELETE FROM upscale_cache WHERE key = ?1", [key.text()])?;
                Ok(None)
            }
            None => Ok(None),
        }
    }

    /// Stores an upscaled page (PNG bytes) and returns its file. Older pages are dropped when the
    /// cache passes its limit (least recently used first).
    pub fn upscale_store(&self, key: UpscaleKey, png: Vec<u8>) -> Result<String, CoreError> {
        let dir = self.upscale_dir();
        std::fs::create_dir_all(&dir)
            .map_err(|e| CoreError::Database(format!("upscale cache: {e}")))?;
        let path = dir.join(key.file_name());
        std::fs::write(&path, &png)
            .map_err(|e| CoreError::Database(format!("upscale cache: {e}")))?;
        let p = path.to_string_lossy().to_string();
        self.db.lock().unwrap().conn.execute(
            "INSERT INTO upscale_cache (key, path, bytes, last_used) VALUES (?1, ?2, ?3, ?4)
             ON CONFLICT (key) DO UPDATE SET path = excluded.path, bytes = excluded.bytes, last_used = excluded.last_used",
            params![key.text(), p, png.len() as i64, now()],
        )?;
        self.trim_upscale_cache()?;
        Ok(p)
    }

    /// Like `upscale_store`, for a page the platform already wrote to a file: the file is moved into
    /// the cache, so a large page doesn't pass through the app's memory.
    pub fn upscale_store_file(&self, key: UpscaleKey, file: String) -> Result<String, CoreError> {
        let failed = |e: std::io::Error| CoreError::Database(format!("upscale cache: {e}"));
        let dir = self.upscale_dir();
        std::fs::create_dir_all(&dir).map_err(failed)?;
        let path = dir.join(key.file_name());
        // A move only works on one drive; the temp folder can be on another.
        if std::fs::rename(&file, &path).is_err() {
            std::fs::copy(&file, &path).map_err(failed)?;
            let _ = std::fs::remove_file(&file);
        }
        let bytes = std::fs::metadata(&path).map_err(failed)?.len();
        let p = path.to_string_lossy().to_string();
        self.db.lock().unwrap().conn.execute(
            "INSERT INTO upscale_cache (key, path, bytes, last_used) VALUES (?1, ?2, ?3, ?4)
             ON CONFLICT (key) DO UPDATE SET path = excluded.path, bytes = excluded.bytes, last_used = excluded.last_used",
            params![key.text(), p, bytes as i64, now()],
        )?;
        self.trim_upscale_cache()?;
        Ok(p)
    }

    /// Bytes the upscale cache uses now (T5 "Clear upscale cache · 231 MB used").
    pub fn upscale_cache_size(&self) -> Result<u64, CoreError> {
        let n: i64 = self.db.lock().unwrap().conn.query_row(
            "SELECT COALESCE(SUM(bytes), 0) FROM upscale_cache",
            [],
            |r| r.get(0),
        )?;
        Ok(n.max(0) as u64)
    }

    pub fn clear_upscale_cache(&self) -> Result<(), CoreError> {
        self.db
            .lock()
            .unwrap()
            .conn
            .execute("DELETE FROM upscale_cache", [])?;
        let dir = self.upscale_dir();
        if dir.exists() {
            std::fs::remove_dir_all(&dir)
                .map_err(|e| CoreError::Database(format!("upscale cache: {e}")))?;
        }
        Ok(())
    }
}

impl Core {
    fn upscale_dir(&self) -> PathBuf {
        self.data_dir.join("upscale-cache")
    }

    fn trim_upscale_cache(&self) -> Result<(), CoreError> {
        let db = self.db.lock().unwrap();
        let limit = db.upscale_settings()?.cache_limit_mb as i64 * 1024 * 1024;
        let mut total: i64 = db.conn.query_row(
            "SELECT COALESCE(SUM(bytes), 0) FROM upscale_cache",
            [],
            |r| r.get(0),
        )?;
        if total <= limit {
            return Ok(());
        }
        let victims: Vec<(String, String, i64)> = {
            let mut st = db
                .conn
                .prepare("SELECT key, path, bytes FROM upscale_cache ORDER BY last_used, key")?;
            let rows = st.query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?;
            rows.collect::<Result<_, _>>()?
        };
        for (key, path, bytes) in victims {
            if total <= limit {
                break;
            }
            let _ = std::fs::remove_file(&path);
            db.conn
                .execute("DELETE FROM upscale_cache WHERE key = ?1", [&key])?;
            total -= bytes;
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn order_starts_on_screen_then_reading_direction() {
        assert_eq!(order(5, 10, 3, true), vec![5, 6, 7, 8]);
        assert_eq!(order(8, 10, 3, true), vec![8, 9]);
        assert_eq!(order(2, 10, 3, false), vec![2, 1, 0]);
        assert_eq!(order(0, 0, 3, true), Vec::<u32>::new());
    }
}
