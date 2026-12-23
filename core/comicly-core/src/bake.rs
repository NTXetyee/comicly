//! "Download upscaled" (design 5.2, M4): after a chapter downloads, its pages are upscaled in the
//! background with the platform's upscaler and saved in place of the originals (WebP lossless by
//! default). The chapter is readable offline the whole time; the originals go only when every
//! page is done. Baking waits while downloads are paused, while the device can't upscale, and
//! under the power rules in Settings › Upscaling.

use crate::db_m1::now;
use crate::downloads::{dir_size, Ctl, Manifest};
use crate::upscale::BakeFormat;
use crate::{Chapter, Core, CoreError, CoreEvent};
use rusqlite::{params, OptionalExtension};
use std::path::Path;
use std::sync::{Arc, Weak};
use std::time::{Duration, Instant};

/// What the platform's upscaler did with one page.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum BakeOutcome {
    /// The upscaled page as PNG.
    Done {
        png: Vec<u8>,
    },
    /// Left as it is on purpose (taller than the limit, too large): the original stays.
    Skipped,
    /// The device can't upscale right now (no NPU or GPU, driver gone): try again later.
    Unavailable,
    Failed {
        reason: String,
    },
}

/// The platform's upscaler (Windows ML, Core ML, LiteRT), used for "Download upscaled".
/// Called from the core's bake thread, one page at a time; it may block for seconds.
#[uniffi::export(with_foreign)]
pub trait PageUpscaler: Send + Sync {
    /// Upscales one page image as downloaded (JPEG, PNG, WebP …) by `scale` with `model` (the one in
    /// Settings › Upscaling). Pages taller than `skip_taller_than` source pixels (0 = no limit) come
    /// back `Skipped`. A model this device can't run may fall back to the other one.
    fn upscale(
        &self,
        image: Vec<u8>,
        model: crate::upscale::UpscaleModel,
        scale: u32,
        skip_taller_than: u32,
    ) -> BakeOutcome;
}

/// A downloaded chapter saved upscaled, for the "Upscaled 2×" badge (M1) and the filter (M5).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ChapterUpscaled {
    pub chapter_key: String,
    pub scale: u32,
}

#[uniffi::export]
impl Core {
    /// Registers the platform's upscaler; baking starts once one is set.
    pub fn set_page_upscaler(&self, upscaler: Arc<dyn PageUpscaler>) {
        *self.page_upscaler.lock().unwrap() = Some(upscaler);
        self.downloads_ctl.wake.notify_all();
    }

    pub fn clear_page_upscaler(&self) {
        *self.page_upscaler.lock().unwrap() = None;
    }

    /// Tells the core about power, for "Only while charging" and "Pause in battery saver".
    /// Call at start and whenever it changes.
    pub fn set_power_state(&self, on_battery: bool, battery_saver: bool) {
        {
            let mut s = self.downloads_ctl.state.lock().unwrap();
            s.on_battery = on_battery;
            s.battery_saver = battery_saver;
        }
        self.downloads_ctl.wake.notify_all();
        self.emit(CoreEvent::DownloadsChanged);
    }

    /// "Download upscaled" (L4, M3, M4): queues chapters to download and then upscale at the
    /// scale in Settings › Upscaling. Chapters already downloaded are only upscaled; chapters
    /// already saved upscaled are skipped; a chapter already queued gets upscaled too.
    pub fn enqueue_upscaled_downloads(
        &self,
        source_id: String,
        manga_key: String,
        chapters: Vec<Chapter>,
    ) -> Result<(), CoreError> {
        {
            let db = self.db.lock().unwrap();
            let scale = db_upscale_scale(&db)?;
            let id = db
                .title_id(&source_id, &manga_key)?
                .ok_or(CoreError::TitleNotFound)?;
            for c in &chapters {
                let downloaded: Option<(u32, u32)> = db
                    .conn
                    .query_row(
                        "SELECT upscaled, page_count FROM downloaded
                         WHERE title_id = ?1 AND chapter_key = ?2",
                        params![id, c.key],
                        |r| Ok((r.get(0)?, r.get(1)?)),
                    )
                    .optional()?;
                let (state, pages) = match downloaded {
                    Some((u, _)) if u > 0 => continue,
                    Some((_, pages)) => ("bake", Some(pages)),
                    None => ("queued", None),
                };
                db.ensure_chapter(id, c)?;
                db.conn.execute(
                    "INSERT INTO download (title_id, chapter_key, state, sort, added_at, upscale,
                         page_count)
                     VALUES (?1, ?2, ?3, (SELECT COALESCE(MAX(sort), 0) + 1 FROM download), ?4,
                         ?5, ?6)
                     ON CONFLICT (title_id, chapter_key) DO UPDATE SET upscale = excluded.upscale",
                    params![id, c.key, state, now(), scale, pages],
                )?;
            }
        }
        self.emit(CoreEvent::DownloadsChanged);
        self.downloads_ctl.wake.notify_all();
        Ok(())
    }

    /// A title's chapters saved upscaled.
    pub fn upscaled_chapters(
        &self,
        source_id: String,
        manga_key: String,
    ) -> Result<Vec<ChapterUpscaled>, CoreError> {
        let db = self.db.lock().unwrap();
        let Some(id) = db.title_id(&source_id, &manga_key)? else {
            return Ok(Vec::new());
        };
        let mut st = db.conn.prepare(
            "SELECT chapter_key, upscaled FROM downloaded WHERE title_id = ?1 AND upscaled > 0",
        )?;
        let rows = st.query_map([id], |r| {
            Ok(ChapterUpscaled {
                chapter_key: r.get(0)?,
                scale: r.get(1)?,
            })
        })?;
        Ok(rows.collect::<Result<_, _>>()?)
    }
}

fn db_upscale_scale(db: &crate::db::Db) -> Result<u32, CoreError> {
    Ok(db
        .get("upscale_scale")?
        .and_then(|v| v.parse::<u32>().ok())
        .unwrap_or(2)
        .clamp(2, 4))
}

// ---- worker -------------------------------------------------------------------------------------

pub(crate) fn start_worker(core: &Arc<Core>) {
    let weak: Weak<Core> = Arc::downgrade(core);
    let ctl = core.downloads_ctl.clone();
    std::thread::Builder::new()
        .name("comicly-bake".into())
        .spawn(move || worker(weak, ctl))
        .ok();
}

/// True while baking has to wait (paused, no upscaler, power rules).
fn blocked(core: &Core, ctl: &Ctl) -> bool {
    let (paused, on_battery, saver) = {
        let s = ctl.state.lock().unwrap();
        (s.paused, s.on_battery, s.battery_saver)
    };
    if paused || core.page_upscaler.lock().unwrap().is_none() {
        return true;
    }
    let Ok(settings) = core.upscale_settings() else {
        return true;
    };
    (settings.only_while_charging && on_battery) || (settings.pause_in_battery_saver && saver)
}

enum Outcome {
    Done,
    /// Paused, power rules, cancelled or the core is closing.
    Stopped,
    /// The device can't upscale now; the chapter keeps waiting.
    Unavailable,
    Failed(String),
}

fn worker(weak: Weak<Core>, ctl: Arc<Ctl>) {
    let mut retry_at: Option<Instant> = None;
    loop {
        if ctl.state.lock().unwrap().stop {
            return;
        }
        let Some(core) = weak.upgrade() else { return };
        let next = if blocked(&core, &ctl) || retry_at.is_some_and(|t| Instant::now() < t) {
            None
        } else {
            let db = core.db.lock().unwrap();
            db.queue_rows()
                .ok()
                .and_then(|rows| rows.into_iter().find(|r| r.3 == "bake"))
        };
        let Some((id, title_id, key, _, _, _, scale)) = next else {
            drop(core);
            let s = ctl.state.lock().unwrap();
            if s.stop {
                return;
            }
            let _ = ctl.wake.wait_timeout(s, Duration::from_secs(5));
            continue;
        };
        {
            let mut s = ctl.state.lock().unwrap();
            s.baking = Some((id, 0, None));
            s.bake_cancel = false;
        }
        core.emit(CoreEvent::DownloadsChanged);
        let outcome = bake_chapter(&core, &ctl, id, title_id, &key, scale.clamp(2, 4));
        ctl.state.lock().unwrap().baking = None;
        match outcome {
            Outcome::Done | Outcome::Stopped => retry_at = None,
            Outcome::Unavailable => retry_at = Some(Instant::now() + Duration::from_secs(60)),
            Outcome::Failed(msg) => {
                let _ = core.db.lock().unwrap().conn.execute(
                    "UPDATE download SET state = 'failed', error = ?2 WHERE id = ?1",
                    params![id, msg],
                );
            }
        }
        core.emit(CoreEvent::DownloadsChanged);
    }
}

fn baked_name(index: usize, scale: u32, format: BakeFormat) -> String {
    let ext = match format {
        BakeFormat::WebpLossless => "webp",
        BakeFormat::Png => "png",
    };
    format!("{:04}.x{scale}.{ext}", index + 1)
}

/// Removes upscaled files a cancelled bake left behind.
fn remove_partial(dir: &Path, scale: u32) {
    let marker = format!(".x{scale}.");
    if let Ok(rd) = std::fs::read_dir(dir) {
        for e in rd.flatten() {
            if e.file_name().to_string_lossy().contains(&marker) {
                let _ = std::fs::remove_file(e.path());
            }
        }
    }
}

fn bake_chapter(
    core: &Arc<Core>,
    ctl: &Ctl,
    id: i64,
    title_id: i64,
    key: &str,
    scale: u32,
) -> Outcome {
    let info = {
        let db = core.db.lock().unwrap();
        db.downloaded_path(title_id, key)
            .and_then(|p| Ok((p, db.title_keys(title_id)?)))
    };
    let (dir, (source_id, manga_key, _)) = match info {
        Ok((Some(dir), t)) => (dir, t),
        Ok((None, _)) => {
            // Deleted meanwhile: nothing to upscale.
            let _ = core
                .db
                .lock()
                .unwrap()
                .conn
                .execute("DELETE FROM download WHERE id = ?1", [id]);
            return Outcome::Stopped;
        }
        Err(e) => return Outcome::Failed(e.to_string()),
    };
    let manifest_path = dir.join("manifest.json");
    let Some(mut manifest) = std::fs::read(&manifest_path)
        .ok()
        .and_then(|b| serde_json::from_slice::<Manifest>(&b).ok())
    else {
        return Outcome::Failed("The downloaded chapter is missing its pages".into());
    };
    let settings = match core.upscale_settings() {
        Ok(s) => s,
        Err(e) => return Outcome::Failed(e.to_string()),
    };
    let total = manifest.pages.iter().filter(|p| p.file.is_some()).count() as u32;
    // Image pages only (text pages aren't upscaled), shown from the start.
    if let Some(b) = ctl.state.lock().unwrap().baking.as_mut() {
        b.2 = Some(total);
    }
    core.emit(CoreEvent::DownloadProgress {
        id,
        pages_done: 0,
        page_count: total,
    });
    let mut done = 0u32;
    let mut last_emit = Instant::now() - Duration::from_secs(1);
    let mut replaced: Vec<String> = Vec::new();
    for (i, page) in manifest.pages.iter_mut().enumerate() {
        let Some(original) = page.file.clone() else {
            continue;
        };
        {
            let s = ctl.state.lock().unwrap();
            if s.bake_cancel {
                drop(s);
                remove_partial(&dir, scale);
                return Outcome::Stopped;
            }
            if s.stop {
                return Outcome::Stopped;
            }
        }
        if blocked(core, ctl) {
            return Outcome::Stopped; // keeps the pages done so far; resumes there
        }
        let name = baked_name(i, scale, settings.bake_format);
        let target = dir.join(&name);
        if original == name {
            // Baked earlier (the manifest already points at it).
        } else if target.exists() {
            replaced.push(original);
            page.file = Some(name);
        } else {
            let Ok(bytes) = std::fs::read(dir.join(&original)) else {
                return Outcome::Failed(format!("Page {} is missing", i + 1));
            };
            let upscaler = core.page_upscaler.lock().unwrap().clone();
            let Some(upscaler) = upscaler else {
                return Outcome::Stopped;
            };
            match upscaler.upscale(bytes, settings.model, scale, settings.skip_taller_than) {
                BakeOutcome::Done { png } => {
                    let out = match settings.bake_format {
                        BakeFormat::Png => Ok(png),
                        BakeFormat::WebpLossless => webp_lossless(&png),
                    };
                    let out = match out {
                        Ok(o) => o,
                        Err(e) => return Outcome::Failed(format!("Page {}: {e}", i + 1)),
                    };
                    let part = dir.join(format!("{name}.part"));
                    if std::fs::write(&part, &out)
                        .and_then(|_| std::fs::rename(&part, &target))
                        .is_err()
                    {
                        let _ = std::fs::remove_file(&part);
                        return Outcome::Failed(format!("Couldn't save page {}", i + 1));
                    }
                    replaced.push(original);
                    page.file = Some(name);
                }
                BakeOutcome::Skipped => {}
                BakeOutcome::Unavailable => return Outcome::Unavailable,
                BakeOutcome::Failed { .. } => {
                    return Outcome::Failed(format!("Couldn't upscale page {}", i + 1));
                }
            }
        }
        done += 1;
        {
            let mut s = ctl.state.lock().unwrap();
            if let Some(b) = s.baking.as_mut() {
                b.1 = done;
                b.2 = Some(total);
            }
        }
        if last_emit.elapsed() >= Duration::from_millis(250) || done == total {
            last_emit = Instant::now();
            core.emit(CoreEvent::DownloadProgress {
                id,
                pages_done: done,
                page_count: total,
            });
        }
    }
    if ctl.state.lock().unwrap().bake_cancel {
        remove_partial(&dir, scale);
        return Outcome::Stopped;
    }

    // Point the manifest at the upscaled pages, then drop the originals.
    let tmp = dir.join("manifest.json.tmp");
    if std::fs::write(&tmp, serde_json::to_vec(&manifest).unwrap_or_default())
        .and_then(|_| std::fs::rename(&tmp, &manifest_path))
        .is_err()
    {
        let _ = std::fs::remove_file(&tmp);
        return Outcome::Failed("Couldn't save the upscaled chapter".into());
    }
    for f in &replaced {
        let _ = std::fs::remove_file(dir.join(f));
    }
    let any_upscaled = manifest
        .pages
        .iter()
        .any(|p| p.file.as_deref().is_some_and(|f| f.contains(".x")));
    {
        let db = core.db.lock().unwrap();
        let _ = db.conn.execute(
            "UPDATE downloaded SET upscaled = ?3, bytes = ?4
             WHERE title_id = ?1 AND chapter_key = ?2",
            params![
                title_id,
                key,
                if any_upscaled { scale } else { 0 },
                dir_size(&dir) as i64
            ],
        );
        let _ = db.conn.execute("DELETE FROM download WHERE id = ?1", [id]);
    }
    core.emit(CoreEvent::ChapterDownloaded {
        source_id,
        manga_key,
        chapter_key: key.to_string(),
    });
    core.emit(CoreEvent::LibraryChanged);
    Outcome::Done
}

/// PNG → WebP lossless (libwebp, method 2: about a third smaller than PNG, fast).
pub(crate) fn webp_lossless(png_bytes: &[u8]) -> Result<Vec<u8>, String> {
    let mut dec = png::Decoder::new(std::io::Cursor::new(png_bytes));
    dec.set_transformations(png::Transformations::EXPAND | png::Transformations::STRIP_16);
    let mut reader = dec.read_info().map_err(|_| "not a PNG".to_string())?;
    let mut buf = vec![0; reader.output_buffer_size()];
    let info = reader
        .next_frame(&mut buf)
        .map_err(|_| "not a PNG".to_string())?;
    buf.truncate(info.buffer_size());
    let (width, height) = (info.width, info.height);
    let (rgb, alpha) = match info.color_type {
        png::ColorType::Rgb => (buf, false),
        png::ColorType::Rgba => (buf, true),
        png::ColorType::Grayscale => (buf.iter().flat_map(|&g| [g, g, g]).collect(), false),
        png::ColorType::GrayscaleAlpha => (
            buf.iter()
                .step_by(2)
                .zip(buf.iter().skip(1).step_by(2))
                .flat_map(|(&g, &a)| [g, g, g, a])
                .collect(),
            true,
        ),
        png::ColorType::Indexed => return Err("unexpected PNG".into()),
    };
    use libwebp_sys as w;
    // SAFETY: plain libwebp calls on buffers that outlive them; every allocation is freed.
    unsafe {
        let mut cfg = std::mem::MaybeUninit::<w::WebPConfig>::uninit();
        if w::WebPConfigInitInternal(
            cfg.as_mut_ptr(),
            w::WebPPreset::WEBP_PRESET_DEFAULT,
            75.0,
            w::WEBP_ENCODER_ABI_VERSION as i32,
        ) == 0
        {
            return Err("WebP encoder unavailable".into());
        }
        let mut cfg = cfg.assume_init();
        w::WebPConfigLosslessPreset(&mut cfg, 2);
        let mut pic = std::mem::zeroed::<w::WebPPicture>();
        if w::WebPPictureInitInternal(&mut pic, w::WEBP_ENCODER_ABI_VERSION as i32) == 0 {
            return Err("WebP encoder unavailable".into());
        }
        pic.use_argb = 1;
        pic.width = width as i32;
        pic.height = height as i32;
        let ok = if alpha {
            w::WebPPictureImportRGBA(&mut pic, rgb.as_ptr(), (width * 4) as i32)
        } else {
            w::WebPPictureImportRGB(&mut pic, rgb.as_ptr(), (width * 3) as i32)
        };
        if ok == 0 {
            w::WebPPictureFree(&mut pic);
            return Err("image too large".into());
        }
        let mut writer = std::mem::zeroed::<w::WebPMemoryWriter>();
        w::WebPMemoryWriterInit(&mut writer);
        pic.writer = Some(w::WebPMemoryWrite);
        pic.custom_ptr = &mut writer as *mut _ as *mut std::ffi::c_void;
        let ok = w::WebPEncode(&cfg, &mut pic);
        let out = if ok != 0 && !writer.mem.is_null() {
            Ok(std::slice::from_raw_parts(writer.mem, writer.size).to_vec())
        } else {
            Err("couldn't encode WebP".to_string())
        };
        w::WebPMemoryWriterClear(&mut writer);
        w::WebPPictureFree(&mut pic);
        out
    }
}
