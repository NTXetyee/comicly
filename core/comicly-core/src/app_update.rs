//! New versions of Comicly itself, from this project's own releases on GitHub.
//!
//! Looks at most once a day, sends nothing about the reader, and only takes a file whose SHA-256 is the
//! one GitHub gives for it. Installing is the platform's part: each system has its own way.

use crate::backup::set;
use crate::db_m1::now;
use crate::{http, Core, CoreError};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::time::Duration;

const RELEASES: &str = "https://api.github.com/repos/NTXetyee/comicly/releases?per_page=30";
const FILES: &str = "https://github.com/NTXetyee/comicly/releases/download/";
const CHECKED_AT: &str = "app_update_checked_at";
const FOUND: &str = "app_update_found";
const DAY: i64 = 24 * 60 * 60;

/// Where to ask and where files may come from. A test stands in for GitHub on this very device; no other
/// address is taken.
fn places(stand_in: Option<String>) -> (String, String) {
    let local = stand_in.filter(|f| f.starts_with("http://127.0.0.1:"));
    match local.and_then(|f| url::Url::parse(&f).ok()) {
        Some(u) if u.host_str() == Some("127.0.0.1") => {
            let files = format!("{}/", u.origin().ascii_serialization());
            (u.into(), files)
        }
        _ => (RELEASES.into(), FILES.into()),
    }
}

fn from_env() -> (String, String) {
    places(std::env::var("COMICLY_UPDATE_FEED").ok())
}

/// Whose releases to look at: they share one repository.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum AppPlatform {
    Android,
    Windows,
}

impl AppPlatform {
    fn tag(self) -> &'static str {
        match self {
            AppPlatform::Android => "android-v",
            AppPlatform::Windows => "windows-v",
        }
    }
}

/// A version newer than the one running.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct AppUpdate {
    /// "2.0", without the v.
    pub version: String,
    /// The release page: what's new.
    pub page_url: String,
    pub file_name: String,
    pub file_url: String,
    pub size: u64,
    pub sha256: String,
}

#[derive(Deserialize)]
struct Release {
    tag_name: String,
    html_url: String,
    #[serde(default)]
    draft: bool,
    #[serde(default)]
    prerelease: bool,
    #[serde(default)]
    assets: Vec<Asset>,
}

#[derive(Deserialize)]
struct Asset {
    name: String,
    browser_download_url: String,
    size: u64,
    digest: Option<String>,
}

/// "1.9.1" as numbers; None for anything else ("1.9-beta").
fn numbers(version: &str) -> Option<Vec<u32>> {
    let mut n = version
        .split('.')
        .map(|p| p.parse().ok())
        .collect::<Option<Vec<u32>>>()?;
    while n.last() == Some(&0) {
        n.pop();
    }
    Some(n)
}

fn is_newer(version: &str, than: &str) -> bool {
    matches!((numbers(version), numbers(than)), (Some(a), Some(b)) if a > b)
}

/// The newest release that has the file and says what its SHA-256 is.
fn newest(
    json: &[u8],
    tag: &str,
    running: &str,
    file: &str,
) -> Result<Option<AppUpdate>, CoreError> {
    let releases: Vec<Release> = serde_json::from_slice(json)
        .map_err(|_| CoreError::Network("GitHub gave an answer Comicly can't read".into()))?;
    let mut best: Option<AppUpdate> = None;
    for r in releases.into_iter().filter(|r| !r.draft && !r.prerelease) {
        let Some(version) = r.tag_name.strip_prefix(tag) else {
            continue;
        };
        if !is_newer(version, best.as_ref().map_or(running, |b| &b.version)) {
            continue;
        }
        let name = file.replace("{version}", version);
        let found = r.assets.into_iter().find(|a| a.name == name);
        let Some((a, sha256)) = found.and_then(|a| {
            let sha = a
                .digest
                .as_deref()?
                .strip_prefix("sha256:")?
                .to_ascii_lowercase();
            Some((a, sha))
        }) else {
            continue;
        };
        best = Some(AppUpdate {
            version: version.to_string(),
            page_url: r.html_url,
            file_name: a.name,
            file_url: a.browser_download_url,
            size: a.size,
            sha256,
        });
    }
    Ok(best)
}

fn file_err(e: std::io::Error) -> CoreError {
    CoreError::File(format!("The update can't be saved: {e}"))
}

fn sha256_of(path: &Path) -> std::io::Result<String> {
    let mut hash = Sha256::new();
    std::io::copy(&mut std::fs::File::open(path)?, &mut hash)?;
    Ok(hex(&hash.finalize()))
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

/// Downloads to a name of its own first: what carries the final name was checked.
fn download(update: &AppUpdate, folder: &Path) -> Result<PathBuf, CoreError> {
    let plain = Path::new(&update.file_name)
        .file_name()
        .and_then(|n| n.to_str());
    if plain != Some(update.file_name.as_str()) {
        return Err(CoreError::File(
            "The update has a file name that isn't one".into(),
        ));
    }
    std::fs::create_dir_all(folder).map_err(file_err)?;
    let target = folder.join(&update.file_name);
    if target.is_file() && sha256_of(&target).map_err(file_err)? == update.sha256 {
        return Ok(target);
    }
    let part = folder.join(format!("{}.part", update.file_name));
    let result = fetch(update, &part).and_then(|()| {
        let _ = std::fs::remove_file(&target);
        std::fs::rename(&part, &target).map_err(file_err)
    });
    if result.is_err() {
        let _ = std::fs::remove_file(&part);
    }
    result.map(|()| target)
}

fn fetch(update: &AppUpdate, part: &Path) -> Result<(), CoreError> {
    let mut resp = http::client()
        .get(&update.file_url)
        .header(reqwest::header::USER_AGENT, http::APP_USER_AGENT)
        // The whole file, also on a slow connection.
        .timeout(Duration::from_secs(60 * 60))
        .send()
        .and_then(|r| r.error_for_status())
        .map_err(http::net_err)?;
    let mut out = std::fs::File::create(part).map_err(file_err)?;
    let mut hash = Sha256::new();
    let mut size = 0u64;
    let mut buf = vec![0u8; 64 * 1024];
    loop {
        let n = resp
            .read(&mut buf)
            .map_err(|_| CoreError::Network("the download stopped".into()))?;
        if n == 0 {
            break;
        }
        size += n as u64;
        if size > update.size {
            break;
        }
        hash.update(&buf[..n]);
        out.write_all(&buf[..n]).map_err(file_err)?;
    }
    out.sync_all().map_err(file_err)?;
    if size != update.size || hex(&hash.finalize()) != update.sha256 {
        return Err(CoreError::File(
            "The downloaded update isn't the file that was released. Try again later.".into(),
        ));
    }
    Ok(())
}

impl Core {
    fn known_update(
        &self,
        running: &str,
        file: &str,
    ) -> Result<(i64, Option<AppUpdate>), CoreError> {
        let db = self.db.lock().unwrap();
        let at = db
            .get(CHECKED_AT)?
            .and_then(|v| v.parse().ok())
            .unwrap_or(0);
        let found = db
            .get(FOUND)?
            .and_then(|v| serde_json::from_str::<AppUpdate>(&v).ok())
            .filter(|u| {
                is_newer(&u.version, running)
                    && u.file_name == file.replace("{version}", &u.version)
            });
        Ok((at, found))
    }

    fn check_at(
        &self,
        releases: &str,
        platform: AppPlatform,
        running: &str,
        file: &str,
        now_: bool,
    ) -> Result<Option<AppUpdate>, CoreError> {
        let (at, known) = self.known_update(running, file)?;
        if !now_ {
            if !self.settings()?.check_for_updates {
                return Ok(None);
            }
            // A clock that was set back must not stop the checks.
            if (0..DAY).contains(&(now() - at)) {
                return Ok(known);
            }
        }
        let json = match http::get_app(releases) {
            Ok(json) => json,
            // Offline: what was found before is still true.
            Err(_) if !now_ && known.is_some() => return Ok(known),
            Err(e) => return Err(e),
        };
        let found = newest(&json, platform.tag(), running, file)?;
        let db = self.db.lock().unwrap();
        set(&db, CHECKED_AT, Some(&now().to_string()))?;
        let stored = found.as_ref().and_then(|u| serde_json::to_string(u).ok());
        set(&db, FOUND, stored.as_deref())?;
        Ok(found)
    }
}

#[uniffi::export]
impl Core {
    /// Is there a newer Comicly than `running` ("1.9.1")? None: no. `file_name` is the release's file for
    /// this device; "{version}" in it stands for the version.
    ///
    /// With `now` false, for the check by itself: asks GitHub at most once a day, answers from the last
    /// check in between, and is always None while `AppSettings.check_for_updates` is off. With `now` true
    /// (the reader asked) it always looks. 🌐
    pub fn check_app_update(
        &self,
        platform: AppPlatform,
        running: String,
        file_name: String,
        now: bool,
    ) -> Result<Option<AppUpdate>, CoreError> {
        self.check_at(&from_env().0, platform, &running, &file_name, now)
    }

    /// When GitHub last answered, seconds since 1970.
    pub fn app_update_checked_at(&self) -> Result<Option<i64>, CoreError> {
        let at = self.db.lock().unwrap().get(CHECKED_AT)?;
        Ok(at.and_then(|v| v.parse().ok()))
    }

    /// Downloads an update into `folder` and gives back its path, only if it is the released file (size and
    /// SHA-256). Once it is there, calling again only checks it. Use a folder no other program can write to. 🌐
    pub fn download_app_update(
        &self,
        update: AppUpdate,
        folder: String,
    ) -> Result<String, CoreError> {
        if !update.file_url.starts_with(&from_env().1) {
            return Err(CoreError::File(
                "The update isn't one of Comicly's own releases".into(),
            ));
        }
        Ok(download(&update, Path::new(&folder))?
            .to_string_lossy()
            .into_owned())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;

    const APK: &str = "comicly-arm64-v8a.apk";

    fn release(tag: &str, extra: &str, file: &str, digest: &str) -> String {
        format!(
            r#"{{"tag_name":"{tag}","html_url":"https://x/{tag}"{extra},"assets":[{{"name":"{file}","browser_download_url":"https://x/{tag}/{file}","size":5,"digest":{digest}}}]}}"#
        )
    }

    fn pick(releases: &[String], tag: &str, running: &str, file: &str) -> Option<String> {
        let json = format!("[{}]", releases.join(","));
        newest(json.as_bytes(), tag, running, file)
            .unwrap()
            .map(|u| u.version)
    }

    #[test]
    fn the_newest_release_of_this_platform_counts() {
        let sha = r#""sha256:AB""#;
        let all = [
            release("windows-v2.1", "", "Comicly-Setup-v2.1-x64.exe", sha),
            release("android-v1.9.1", "", APK, sha),
            release("android-v1.10", "", APK, sha),
            release("android-v3.0", r#","draft":true"#, APK, sha),
            release("android-v2.9", r#","prerelease":true"#, APK, sha),
            release("android-v2.8", "", "comicly-x86_64.apk", sha),
            release("android-v2.7", "", APK, "null"),
            release("android-alpha-v9.0", "", APK, sha),
            release("android-v4.0-rc", "", APK, sha),
        ];
        assert_eq!(
            pick(&all, "android-v", "1.9.0", APK).as_deref(),
            Some("1.10")
        );
        assert_eq!(pick(&all, "android-v", "1.10", APK), None);
        assert_eq!(pick(&all, "android-v", "2.0", APK), None);
        assert_eq!(pick(&all, "android-v", "odd", APK), None);
        assert_eq!(
            pick(
                &all,
                "windows-v",
                "2.0.0",
                "Comicly-Setup-v{version}-x64.exe"
            )
            .as_deref(),
            Some("2.1")
        );
        assert!(!is_newer("1.9", "1.9.0") && !is_newer("1.9.0", "1.9"));
        assert!(newest(b"<html>", "android-v", "1", APK).is_err());
    }

    #[test]
    fn only_this_device_can_stand_in_for_github() {
        let ours = (RELEASES.to_string(), FILES.to_string());
        for bad in [
            "https://127.0.0.1:5/feed",
            "http://127.0.0.1:5@example.com/feed",
            "http://127.0.0.1.example.com/feed",
            "http://example.com/",
            "",
        ] {
            assert_eq!(places(Some(bad.into())), ours, "{bad}");
        }
        assert_eq!(places(None), ours);
        assert_eq!(
            places(Some("http://127.0.0.1:5/feed".into())),
            (
                "http://127.0.0.1:5/feed".into(),
                "http://127.0.0.1:5/".into()
            )
        );
    }

    /// Answers every request with `body`, and counts them.
    fn serve(body: Vec<u8>) -> (String, Arc<AtomicUsize>) {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let count = Arc::new(AtomicUsize::new(0));
        let c = count.clone();
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let Ok(mut stream) = stream else { continue };
                let mut buf = [0u8; 4096];
                let _ = stream.read(&mut buf);
                c.fetch_add(1, Ordering::SeqCst);
                let head = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    body.len()
                );
                let _ = stream.write_all(head.as_bytes());
                let _ = stream.write_all(&body);
            }
        });
        (format!("http://{addr}/"), count)
    }

    #[test]
    fn looks_once_a_day_unless_asked_and_not_when_turned_off() {
        let json = format!("[{}]", release("android-v2.0", "", APK, r#""sha256:ab""#));
        let (url, count) = serve(json.into_bytes());
        let core = Core::in_memory().unwrap();
        let check = |url: &str, running: &str, now: bool| {
            core.check_at(url, AppPlatform::Android, running, APK, now)
                .map(|u| u.map(|u| u.version))
        };
        let two = Some("2.0".to_string());
        assert_eq!(core.app_update_checked_at().unwrap(), None);
        assert_eq!(check(&url, "1.9.1", false).unwrap(), two);
        assert!(core.app_update_checked_at().unwrap().unwrap() > now() - 60);
        assert_eq!(check(&url, "1.9.1", false).unwrap(), two);
        assert_eq!(count.load(Ordering::SeqCst), 1);
        // Installed meanwhile.
        assert_eq!(check(&url, "2.0.0", false).unwrap(), None);
        assert_eq!(check(&url, "1.9.1", true).unwrap(), two);
        assert_eq!(count.load(Ordering::SeqCst), 2);

        // A day later without a connection: still known. Asked for: says that it failed.
        set(&core.db.lock().unwrap(), CHECKED_AT, Some("5")).unwrap();
        let nobody = "http://127.0.0.1:1/";
        assert_eq!(check(nobody, "1.9.1", false).unwrap(), two);
        assert!(check(nobody, "1.9.1", true).is_err());

        let mut s = core.settings().unwrap();
        assert!(s.check_for_updates);
        s.check_for_updates = false;
        core.set_settings(s).unwrap();
        assert_eq!(check(&url, "1.9.1", false).unwrap(), None);
        assert_eq!(count.load(Ordering::SeqCst), 2);
        assert_eq!(check(&url, "1.9.1", true).unwrap(), two);
    }

    #[test]
    fn only_the_released_file_is_kept() {
        let (url, count) = serve(b"hello".to_vec());
        let dir = tempfile::tempdir().unwrap();
        let mut update = AppUpdate {
            version: "2.0".into(),
            page_url: String::new(),
            file_name: APK.into(),
            file_url: url,
            size: 5,
            sha256: "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824".into(),
        };
        let path = download(&update, dir.path()).unwrap();
        assert_eq!(std::fs::read(&path).unwrap(), b"hello");
        download(&update, dir.path()).unwrap();
        assert_eq!(count.load(Ordering::SeqCst), 1);

        // Changed on disk: fetched again.
        std::fs::write(&path, b"other").unwrap();
        download(&update, dir.path()).unwrap();
        assert_eq!(std::fs::read(&path).unwrap(), b"hello");

        for (size, sha) in [
            (4, update.sha256.clone()),
            (6, update.sha256.clone()),
            (5, "00".into()),
        ] {
            let empty = tempfile::tempdir().unwrap();
            let bad = AppUpdate {
                size,
                sha256: sha,
                ..update.clone()
            };
            assert!(download(&bad, empty.path()).is_err());
            assert_eq!(std::fs::read_dir(empty.path()).unwrap().count(), 0);
        }
        update.file_name = "../x.apk".into();
        assert!(download(&update, dir.path()).is_err());
        let core = Core::in_memory().unwrap();
        assert!(core.download_app_update(update, "x".into()).is_err());
    }
}
