//! Sync between devices through Google Drive without its app: the reader signs in to Google in their own
//! browser, and Comicly keeps its files in the hidden folder Drive has for each app (scope `drive.appdata`).
//! It can't see anything else in the Drive.
//!
//! The rounds are those of `device_sync.rs`: this only carries the files. What the others wrote is fetched
//! into a folder in the app's data (`drive-sync`), a round runs over that folder as over any other, and what
//! it wrote there is sent up.
//!
//! Sign-in: OAuth2 authorization code with PKCE on a "Desktop app" client; the platform listens on 127.0.0.1
//! for the answer. The refresh token doesn't change, so the platform stores what `google_drive_finish_sign_in`
//! returns and nothing later. Signing out only forgets it here: revoking would sign out every other device too.
//!
//! Android signs in with Google's own window instead, as Google asks there: the app gets short-lived access
//! tokens from the system and hands each one over (`google_drive_connect`, `google_drive_use_access_token`).

use crate::device_sync::{signed_out, DIR, EXTENSION};
use crate::mangabaka::{challenge, random_code};
use crate::manual::OAuthToken;
use crate::{backup, http, Core, CoreError};
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

/// Comicly's client for this system in the owner's Google Cloud project ("comicly-519520", made on 2027-01-02).
/// Not a secret. Each system needs its own; empty = the app doesn't offer it.
const CLIENT_ID: &str = match option_env!("COMICLY_GOOGLE_CLIENT_ID") {
    Some(id) => id,
    None if cfg!(windows) => {
        "729917013244-obt4ehm2nb3iclgl7og52bjffsfi4htp.apps.googleusercontent.com"
    }
    None => "",
};
/// Desktop clients have one too. Google's docs call it optional and say that an app can't keep it secret, but
/// its server refuses a sign-in without it. It is given at build time, only to keep it out of the public code.
const CLIENT_SECRET: &str = match option_env!("COMICLY_GOOGLE_CLIENT_SECRET") {
    Some(s) => s,
    None => "",
};
const SCOPE: &str = "https://www.googleapis.com/auth/drive.appdata";
const AUTH: &str = "https://accounts.google.com/o/oauth2/v2/auth";
const TOKEN: &str = "https://oauth2.googleapis.com/token";
const FILES: &str = "https://www.googleapis.com/drive/v3/files";
const UPLOAD: &str = "https://www.googleapis.com/upload/drive/v3/files";
const ABOUT: &str =
    "https://www.googleapis.com/drive/v3/about?fields=user(emailAddress,displayName)";
const BUSY_WAIT: std::time::Duration =
    std::time::Duration::from_secs(if cfg!(test) { 0 } else { 3 });

/// Tests are Google here: (method, url, body) -> (HTTP status, answer).
#[cfg(test)]
pub(crate) type FakeGoogle =
    std::sync::Arc<dyn Fn(&str, &str, &[u8]) -> (u16, Vec<u8>) + Send + Sync>;

#[derive(Default)]
pub(crate) struct Session {
    token: Mutex<Option<OAuthToken>>,
    /// (verifier, state, redirect) of the sign-in in progress.
    pending: Mutex<Option<(String, String, String)>>,
    #[cfg(test)]
    pub(crate) fake: Mutex<Option<FakeGoogle>>,
}

enum Body<'a> {
    None,
    Form(&'a [(&'a str, &'a str)]),
    Bytes(&'a str, Vec<u8>),
}

struct Remote {
    id: String,
    sha256: String,
    modified: String,
}

fn failed(e: impl std::fmt::Display) -> CoreError {
    CoreError::Backup(e.to_string())
}

fn answer_error(status: u16, body: &[u8]) -> CoreError {
    let v: Value = serde_json::from_slice(body).unwrap_or(Value::Null);
    let reason = v["error"]["errors"][0]["reason"]
        .as_str()
        .unwrap_or_default();
    if status == 401 {
        return signed_out();
    }
    match reason {
        "storageQuotaExceeded" => failed("Your Google Drive is full"),
        "userRateLimitExceeded" | "rateLimitExceeded" | "dailyLimitExceeded" => {
            failed("Google Drive is busy")
        }
        "insufficientPermissions" | "insufficientScopes" => signed_out(),
        _ if status == 429 || status >= 500 => failed("Google Drive is busy"),
        _ => failed(format!(
            "Google Drive didn't accept that: {}",
            v["error"]["message"]
                .as_str()
                .or_else(|| v["error_description"].as_str())
                .map(str::to_string)
                .unwrap_or_else(|| format!("HTTP {status}"))
        )),
    }
}

fn sha256(bytes: &[u8]) -> String {
    use sha2::{Digest, Sha256};
    Sha256::digest(bytes)
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect()
}

/// Where a file from the Drive belongs in the folder; None for a name that isn't one of ours.
fn place(dir: &Path, name: &str) -> Option<PathBuf> {
    let plain = !name.starts_with('.')
        && name
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_'));
    match Path::new(name).extension().and_then(|e| e.to_str()) {
        Some(e) if plain && e == EXTENSION => Some(dir.join(name)),
        Some("aix") if plain => Some(dir.join("sources").join(name)),
        _ => None,
    }
}

fn files_in(dir: &Path) -> Vec<PathBuf> {
    [dir.to_path_buf(), dir.join("sources")]
        .iter()
        .filter_map(|d| std::fs::read_dir(d).ok())
        .flatten()
        .flatten()
        .map(|e| e.path())
        .filter(|p| {
            p.file_name()
                .and_then(|n| n.to_str())
                .is_some_and(|n| place(dir, n).is_some_and(|q| q == *p))
        })
        .collect()
}

fn name_of(path: &Path) -> String {
    path.file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .unwrap_or_default()
}

/// Whether this build can sign in to Google Drive. Show nothing about it when not.
#[uniffi::export]
pub fn google_drive_available() -> bool {
    !CLIENT_ID.is_empty() && (!cfg!(windows) || !CLIENT_SECRET.is_empty())
}

/// Where the sign-in comes back to in an iOS app: an address of its own that Google makes from the client's ID
/// ("com.googleusercontent.apps.123-abc:/google"). None when this build can't sign in.
#[uniffi::export]
pub fn google_drive_app_redirect() -> Option<String> {
    app_redirect(CLIENT_ID)
}

fn app_redirect(client: &str) -> Option<String> {
    let id = client.strip_suffix(".apps.googleusercontent.com")?;
    (!id.is_empty()).then(|| format!("com.googleusercontent.apps.{id}:/google"))
}

#[uniffi::export]
impl Core {
    /// The page to open in the reader's browser. `redirect_uri` is where the platform listens
    /// ("http://127.0.0.1:50123/"), or `google_drive_app_redirect()` on iOS.
    pub fn google_drive_sign_in_url(&self, redirect_uri: String) -> Result<String, CoreError> {
        let verifier = random_code(64)?;
        let state = random_code(16)?;
        let mut url = url::Url::parse(AUTH).unwrap();
        url.query_pairs_mut()
            .append_pair("response_type", "code")
            .append_pair("client_id", CLIENT_ID)
            .append_pair("redirect_uri", &redirect_uri)
            .append_pair("scope", SCOPE)
            .append_pair("state", &state)
            .append_pair("code_challenge", &challenge(&verifier))
            .append_pair("code_challenge_method", "S256");
        *self.drive.pending.lock().unwrap() = Some((verifier, state, redirect_uri));
        Ok(url.into())
    }

    /// Takes the address the browser came back with, signs in and turns syncing through Google Drive on.
    /// Returns what to keep in the platform's safe place and to hand to `google_drive_use_token` at every
    /// start. Call `sync_devices` next. Signing in again to the same account keeps everything as it is. 🌐
    pub fn google_drive_finish_sign_in(
        &self,
        callback_url: String,
        device_name: String,
    ) -> Result<String, CoreError> {
        let (verifier, expected, redirect) = self
            .drive
            .pending
            .lock()
            .unwrap()
            .take()
            .ok_or_else(|| failed("Start the sign-in again"))?;
        let url = url::Url::parse(&callback_url).map_err(|_| failed("Start the sign-in again"))?;
        let q: BTreeMap<String, String> = url.query_pairs().into_owned().collect();
        if q.get("state") != Some(&expected) {
            return Err(failed("Start the sign-in again"));
        }
        let Some(code) = q.get("code").filter(|c| !c.is_empty()) else {
            return Err(failed(
                "Google Drive wasn't connected: Comicly wasn't allowed to use it",
            ));
        };
        let v = self.token_request(&[
            ("grant_type", "authorization_code"),
            ("code", code),
            ("redirect_uri", &redirect),
            ("code_verifier", &verifier),
        ])?;
        // Google lets people untick what an app asks for.
        if v["scope"]
            .as_str()
            .is_some_and(|s| !s.split(' ').any(|s| s == SCOPE))
        {
            return Err(failed(
                "Google Drive wasn't connected: Comicly wasn't allowed to use it",
            ));
        }
        let token = read_token(&v)?;
        let blob = token.blob();
        self.drive_connect(token, &device_name)?;
        Ok(blob)
    }

    /// For a system that signs in by itself and only gives access tokens (Android): turns syncing through Google
    /// Drive on. Signing in again to the same account keeps everything as it is. 🌐
    pub fn google_drive_connect(
        &self,
        access_token: String,
        device_name: String,
    ) -> Result<(), CoreError> {
        self.drive_connect(only_access(access_token), &device_name)
    }

    /// A fresh access token, before every `sync_devices` and before `set_device_sync(None, …)`. None: the system
    /// has none any more, so the next round fails and `needs_sign_in` becomes true.
    pub fn google_drive_use_access_token(&self, access_token: Option<String>) {
        *self.drive.token.lock().unwrap() = access_token.map(only_access);
    }

    /// The stored sign-in, at every start; None forgets it.
    pub fn google_drive_use_token(&self, token: Option<String>) {
        *self.drive.token.lock().unwrap() = token.and_then(|t| OAuthToken::parse(&t));
    }
}

/// Good until Google refuses it: then only the app can get another.
fn only_access(access: String) -> OAuthToken {
    OAuthToken {
        access,
        refresh: String::new(),
        expires_at: i64::MAX,
    }
}

impl Core {
    fn drive_connect(&self, token: OAuthToken, device_name: &str) -> Result<(), CoreError> {
        let (status, about) = self.google("GET", ABOUT, Some(&token.access), &Body::None)?;
        if status != 200 {
            return Err(answer_error(status, &about));
        }
        let about: Value = serde_json::from_slice(&about).unwrap_or(Value::Null);
        let account = [
            &about["user"]["emailAddress"],
            &about["user"]["displayName"],
        ]
        .iter()
        .find_map(|v| v.as_str().filter(|s| !s.is_empty()))
        .unwrap_or("Google")
        .to_string();
        // Turning on throws away an older session's file first, so the new token comes after.
        self.sync_through(None, Some(account), device_name)?;
        *self.drive.token.lock().unwrap() = Some(token);
        Ok(())
    }
}

fn read_token(v: &Value) -> Result<OAuthToken, CoreError> {
    let access = v["access_token"]
        .as_str()
        .filter(|s| !s.is_empty())
        .ok_or_else(|| failed("Start the sign-in again"))?;
    Ok(OAuthToken {
        access: access.into(),
        refresh: v["refresh_token"].as_str().unwrap_or_default().into(),
        expires_at: chrono::Utc::now().timestamp() + v["expires_in"].as_i64().unwrap_or(3600),
    })
}

impl Core {
    pub(crate) fn drive_folder(&self) -> PathBuf {
        self.data_dir.join("drive-sync")
    }

    /// Brings the others' files here. Nothing is taken for gone unless the whole list came.
    pub(crate) fn drive_fetch(&self, own: &str) -> Result<(), CoreError> {
        let dir = self.drive_folder().join(DIR);
        std::fs::create_dir_all(dir.join("sources")).map_err(failed)?;
        let there = self.drive_list(own)?;
        let mut have = self.drive_have()?;
        for (name, file) in there.iter().filter(|(n, _)| *n != own) {
            let Some(path) = place(&dir, name) else {
                continue;
            };
            if have.get(name) == Some(&file.sha256) && path.exists() {
                continue;
            }
            let bytes = self.drive_call(
                "GET",
                &format!("{FILES}/{}?alt=media", file.id),
                &Body::None,
            )?;
            // It can have been written again since the list: then the next round has it.
            if sha256(&bytes) != file.sha256 {
                continue;
            }
            let part = path.with_extension("part");
            std::fs::write(&part, bytes)
                .and_then(|_| std::fs::rename(&part, &path))
                .map_err(failed)?;
            have.insert(name.clone(), file.sha256.clone());
        }
        for path in files_in(&dir) {
            let name = name_of(&path);
            if name.ends_with(EXTENSION) && name != own && !there.contains_key(&name) {
                let _ = std::fs::remove_file(&path);
            }
        }
        have.retain(|n, _| there.contains_key(n));
        self.drive_note(&have)
    }

    /// Sends up what the round wrote: this device's file, and sources that are in no list.
    pub(crate) fn drive_send(&self, own: &str) -> Result<(), CoreError> {
        let dir = self.drive_folder().join(DIR);
        let there = self.drive_list(own)?;
        let mut have = self.drive_have()?;
        for path in files_in(&dir) {
            let name = name_of(&path);
            if name.ends_with(EXTENSION) && name != own {
                continue;
            }
            let bytes = std::fs::read(&path).map_err(failed)?;
            let hash = sha256(&bytes);
            let remote = there.get(&name);
            // Our own file has to be there as it is here. A source another device replaced since comes with
            // the next round instead.
            if remote.is_some_and(|r| r.sha256 == hash)
                || (name != own && remote.is_some() && have.get(&name) == Some(&hash))
            {
                have.insert(name, hash);
                continue;
            }
            match remote {
                Some(r) => self.drive_call(
                    "PATCH",
                    &format!("{UPLOAD}/{}?uploadType=media", r.id),
                    &Body::Bytes("application/octet-stream", bytes),
                )?,
                None => {
                    let edge = format!("comicly{}", random_code(24)?.replace(['~', '.'], "-"));
                    let mut body = format!(
                        "--{edge}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{}\r\n--{edge}\r\nContent-Type: application/octet-stream\r\n\r\n",
                        json!({ "name": name, "parents": ["appDataFolder"] })
                    )
                    .into_bytes();
                    body.extend(bytes);
                    body.extend(format!("\r\n--{edge}--\r\n").into_bytes());
                    self.drive_call(
                        "POST",
                        &format!("{UPLOAD}?uploadType=multipart"),
                        &Body::Bytes(&format!("multipart/related; boundary={edge}"), body),
                    )?
                }
            };
            have.insert(name, hash);
        }
        self.drive_note(&have)
    }

    /// Syncing is turned off here: the others shouldn't wait for this device. Best effort.
    pub(crate) fn drive_leave(&self, own: &str) {
        if self.drive.token.lock().unwrap().is_some() {
            if let Ok(there) = self.drive_list(own) {
                if let Some(r) = there.get(own) {
                    let _ = self.drive_call("DELETE", &format!("{FILES}/{}", r.id), &Body::None);
                }
            }
        }
        *self.drive.token.lock().unwrap() = None;
        let _ = std::fs::remove_dir_all(self.drive_folder());
    }

    /// The hash of each file as it was last fetched or sent.
    fn drive_have(&self) -> Result<BTreeMap<String, String>, CoreError> {
        Ok(self
            .db
            .lock()
            .unwrap()
            .get("device_sync_drive")?
            .and_then(|v| serde_json::from_str(&v).ok())
            .unwrap_or_default())
    }

    fn drive_note(&self, have: &BTreeMap<String, String>) -> Result<(), CoreError> {
        backup::set(
            &self.db.lock().unwrap(),
            "device_sync_drive",
            Some(&json!(have).to_string()),
        )
    }

    /// Our files in the Drive by name. Drive allows two of one name (two starts at once): the newest counts,
    /// and an older one of our own goes.
    fn drive_list(&self, own: &str) -> Result<BTreeMap<String, Remote>, CoreError> {
        let mut found: BTreeMap<String, Remote> = BTreeMap::new();
        let mut page = String::new();
        loop {
            let mut url = url::Url::parse(FILES).unwrap();
            url.query_pairs_mut()
                .append_pair("spaces", "appDataFolder")
                .append_pair("pageSize", "1000")
                .append_pair(
                    "fields",
                    "nextPageToken,files(id,name,sha256Checksum,modifiedTime)",
                );
            if !page.is_empty() {
                url.query_pairs_mut().append_pair("pageToken", &page);
            }
            let v: Value =
                serde_json::from_slice(&self.drive_call("GET", url.as_str(), &Body::None)?)
                    .map_err(|_| failed("Google Drive is busy"))?;
            for f in v["files"].as_array().into_iter().flatten() {
                let text = |k: &str| f[k].as_str().unwrap_or_default().to_string();
                let (name, new) = (
                    text("name"),
                    Remote {
                        id: text("id"),
                        sha256: text("sha256Checksum"),
                        modified: text("modifiedTime"),
                    },
                );
                let older = match found.get(&name) {
                    Some(old) if old.modified >= new.modified => Some(new),
                    _ => found.insert(name.clone(), new),
                };
                if let Some(old) = older.filter(|_| name == own) {
                    let _ = self.drive_call("DELETE", &format!("{FILES}/{}", old.id), &Body::None);
                }
            }
            match v["nextPageToken"].as_str() {
                Some(next) if !next.is_empty() => page = next.into(),
                _ => return Ok(found),
            }
        }
    }

    /// One call to Drive: refreshes the sign-in when it ran out, and waits once when Google is busy.
    fn drive_call(&self, method: &str, url: &str, body: &Body) -> Result<Vec<u8>, CoreError> {
        let (mut refreshed, mut waited) = (false, false);
        loop {
            let access = self.drive_access(refreshed)?;
            let (status, answer) = self.google(method, url, Some(&access), body)?;
            match status {
                200..=299 => return Ok(answer),
                404 if method == "DELETE" => return Ok(answer),
                401 if !refreshed => refreshed = true,
                _ => {
                    let e = answer_error(status, &answer);
                    if waited || !e.to_string().ends_with("busy") {
                        return Err(e);
                    }
                    waited = true;
                    std::thread::sleep(BUSY_WAIT);
                }
            }
        }
    }

    fn drive_access(&self, refused: bool) -> Result<String, CoreError> {
        let mut token = self.drive.token.lock().unwrap();
        let t = token.as_ref().ok_or_else(signed_out)?;
        if !refused && t.expires_at > chrono::Utc::now().timestamp() + 60 {
            return Ok(t.access.clone());
        }
        let refresh = t.refresh.clone();
        if refresh.is_empty() {
            *token = None;
            return Err(signed_out());
        }
        match self.token_request(&[("grant_type", "refresh_token"), ("refresh_token", &refresh)]) {
            Ok(v) => {
                let mut fresh = read_token(&v)?;
                if fresh.refresh.is_empty() {
                    fresh.refresh = refresh;
                }
                let access = fresh.access.clone();
                *token = Some(fresh);
                Ok(access)
            }
            Err(e) => {
                if matches!(e, CoreError::TrackerSignedOut(_)) {
                    *token = None; // It won't work again: don't ask Google every few minutes.
                }
                Err(e)
            }
        }
    }

    fn token_request(&self, form: &[(&str, &str)]) -> Result<Value, CoreError> {
        let mut form = form.to_vec();
        form.push(("client_id", CLIENT_ID));
        if !CLIENT_SECRET.is_empty() {
            form.push(("client_secret", CLIENT_SECRET));
        }
        let (status, answer) = self.google("POST", TOKEN, None, &Body::Form(&form))?;
        let v: Value = serde_json::from_slice(&answer).unwrap_or(Value::Null);
        if v["error"] == "invalid_grant" {
            return Err(signed_out());
        }
        if status != 200 {
            return Err(answer_error(status, &answer));
        }
        Ok(v)
    }

    fn google(
        &self,
        method: &str,
        url: &str,
        bearer: Option<&str>,
        body: &Body,
    ) -> Result<(u16, Vec<u8>), CoreError> {
        let (kind, bytes) = match body {
            Body::None => (None, Vec::new()),
            Body::Form(f) => (
                Some("application/x-www-form-urlencoded"),
                url::form_urlencoded::Serializer::new(String::new())
                    .extend_pairs(f.iter())
                    .finish()
                    .into_bytes(),
            ),
            Body::Bytes(kind, b) => (Some(*kind), b.clone()),
        };
        #[cfg(test)]
        {
            let _ = (bearer, kind);
            let f = self.drive.fake.lock().unwrap().clone();
            return Ok(f.expect("tests must not reach Google")(method, url, &bytes));
        }
        #[allow(unreachable_code)]
        {
            let m = reqwest::Method::from_bytes(method.as_bytes()).map_err(failed)?;
            let mut req = http::client()
                .request(m, url)
                .header(reqwest::header::USER_AGENT, http::APP_USER_AGENT);
            if let Some(t) = bearer {
                req = req.bearer_auth(t);
            }
            if let Some(k) = kind {
                req = req.header(reqwest::header::CONTENT_TYPE, k).body(bytes);
            }
            let resp = req.send().map_err(http::net_err)?;
            let status = resp.status().as_u16();
            Ok((status, resp.bytes().map_err(http::net_err)?.to_vec()))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::source::demo::MAIN_ID;
    use crate::CoreConfig;
    use std::sync::Arc;

    /// (id, name, content, written)
    type Stored = (String, String, Vec<u8>, u32);

    /// A Drive in memory, and what it answers wrongly on purpose.
    #[derive(Default)]
    struct Drive {
        files: Mutex<Vec<Stored>>,
        clock: Mutex<u32>,
        calls: Mutex<Vec<String>>,
        /// Access tokens that ran out, refresh tokens that were withdrawn, a full Drive.
        stale: Mutex<Vec<String>>,
        withdrawn: Mutex<bool>,
        full: Mutex<bool>,
        no_consent: Mutex<bool>,
    }

    impl Drive {
        fn tick(&self) -> u32 {
            let mut c = self.clock.lock().unwrap();
            *c += 1;
            *c
        }

        fn put(&self, name: &str, content: &[u8]) {
            let t = self.tick();
            let f = (format!("id{t}"), name.to_string(), content.to_vec(), t);
            self.files.lock().unwrap().push(f);
        }

        fn names(&self) -> Vec<String> {
            let mut n: Vec<String> = self
                .files
                .lock()
                .unwrap()
                .iter()
                .map(|f| f.1.clone())
                .collect();
            n.sort();
            n
        }

        fn count(&self, what: &str) -> usize {
            let calls = self.calls.lock().unwrap();
            calls.iter().filter(|c| c.starts_with(what)).count()
        }

        fn answer(&self, method: &str, url: &str, body: &[u8]) -> (u16, Vec<u8>) {
            self.calls.lock().unwrap().push(format!("{method} {url}"));
            let ok = |v: Value| (200, v.to_string().into_bytes());
            let error = |code: u16, reason: &str| {
                let e = json!({ "error": { "message": reason, "errors": [{ "reason": reason }] } });
                (code, e.to_string().into_bytes())
            };
            if url == TOKEN {
                let form = String::from_utf8_lossy(body).into_owned();
                if form.contains("refresh_token=") && *self.withdrawn.lock().unwrap() {
                    return (400, br#"{"error":"invalid_grant"}"#.to_vec());
                }
                let scope = if *self.no_consent.lock().unwrap() {
                    ""
                } else {
                    SCOPE
                };
                return ok(
                    json!({ "access_token": format!("a{}", self.tick()), "refresh_token": "r",
                    "expires_in": 3600, "scope": scope }),
                );
            }
            if self.stale.lock().unwrap().pop().is_some() {
                return error(401, "authError");
            }
            if url == ABOUT {
                return ok(json!({ "user": { "emailAddress": "reader@example.com" } }));
            }
            let mut files = self.files.lock().unwrap();
            let id = url
                .split('?')
                .next()
                .and_then(|u| u.rsplit('/').next())
                .unwrap()
                .to_string();
            if method == "GET" && url.contains("alt=media") {
                return (200, files.iter().find(|f| f.0 == id).unwrap().2.clone());
            }
            if method == "GET" {
                assert!(url.contains("spaces=appDataFolder"));
                let list: Vec<Value> = files
                    .iter()
                    .map(|f| {
                        json!({ "id": f.0, "name": f.1, "sha256Checksum": sha256(&f.2),
                        "modifiedTime": format!("2027-01-01T00:00:00.{:03}Z", f.3) })
                    })
                    .collect();
                return ok(json!({ "files": list }));
            }
            if method == "DELETE" {
                files.retain(|f| f.0 != id);
                return (204, vec![]);
            }
            if *self.full.lock().unwrap() {
                return error(403, "storageQuotaExceeded");
            }
            let t = self.tick();
            if method == "PATCH" {
                let f = files.iter_mut().find(|f| f.0 == id).unwrap();
                (f.2, f.3) = (body.to_vec(), t);
                return ok(json!({}));
            }
            // multipart: the metadata, then the content up to the last boundary.
            let find = |b: &[u8], what: &[u8]| b.windows(what.len()).position(|w| w == what);
            let first = find(body, b"\r\n").unwrap();
            let edge = [b"\r\n", &body[..first], b"--"].concat();
            let meta = find(body, b"\r\n\r\n").unwrap() + 4;
            let meta_end = meta + find(&body[meta..], b"\r\n").unwrap();
            let v: Value = serde_json::from_slice(&body[meta..meta_end]).unwrap();
            assert_eq!(v["parents"][0], "appDataFolder");
            let from = meta_end + find(&body[meta_end..], b"\r\n\r\n").unwrap() + 4;
            let to = from + find(&body[from..], &edge).unwrap();
            let name = v["name"].as_str().unwrap().to_string();
            files.push((format!("id{t}"), name, body[from..to].to_vec(), t));
            ok(json!({}))
        }
    }

    struct Devices {
        dir: tempfile::TempDir,
        drive: Arc<Drive>,
    }

    impl Devices {
        fn new() -> Self {
            Self {
                dir: tempfile::tempdir().unwrap(),
                drive: Arc::default(),
            }
        }

        fn device(&self, name: &str) -> Arc<Core> {
            let data = self.dir.path().join(name);
            std::fs::create_dir_all(&data).unwrap();
            let core = Core::new(CoreConfig {
                data_dir: data.to_string_lossy().into(),
                demo_sources: true,
            })
            .unwrap();
            let drive = self.drive.clone();
            *core.drive.fake.lock().unwrap() = Some(Arc::new(move |m, u, b| drive.answer(m, u, b)));
            core
        }
    }

    fn sign_in(core: &Core, name: &str) -> Result<String, CoreError> {
        let url = core
            .google_drive_sign_in_url("http://127.0.0.1:50123/".into())
            .unwrap();
        let url = url::Url::parse(&url).unwrap();
        let q: BTreeMap<String, String> = url.query_pairs().into_owned().collect();
        assert_eq!(
            (q["scope"].as_str(), q["code_challenge_method"].as_str()),
            (SCOPE, "S256")
        );
        core.google_drive_finish_sign_in(
            format!("http://127.0.0.1:50123/?state={}&code=c", q["state"]),
            name.into(),
        )
    }

    fn add(core: &Core, n: usize) {
        let k = format!("demo-{n}");
        core.manga_with_chapters(MAIN_ID.into(), k.clone()).unwrap();
        core.add_to_library(MAIN_ID.into(), k, vec![]).unwrap();
    }

    fn titles(core: &Core) -> usize {
        core.library(None).unwrap().len()
    }

    #[test]
    fn two_devices_meet_in_the_drive() {
        let d = Devices::new();
        let (a, b) = (d.device("a"), d.device("b"));
        add(&a, 1);
        add(&b, 2);
        let token = sign_in(&a, "PC").unwrap();
        let s = a.device_sync_state().unwrap();
        assert_eq!(s.google_account.as_deref(), Some("reader@example.com"));
        assert!(s.folder.is_none() && !s.needs_sign_in);
        a.sync_devices().unwrap();
        sign_in(&b, "Phone").unwrap();
        assert_eq!(b.sync_devices().unwrap().titles_added, 1);
        assert_eq!(a.sync_devices().unwrap().titles_added, 1);
        assert_eq!((titles(&a), titles(&b)), (2, 2));
        assert_eq!(a.device_sync_state().unwrap().others[0].name, "Phone");
        assert_eq!(d.drive.names().len(), 2);

        // Nothing changed: nothing is fetched or sent.
        b.sync_devices().unwrap();
        a.sync_devices().unwrap();
        let moved = |d: &Drive| d.count("PATCH") + d.count("POST https://www") + d.drive_gets();
        let before = moved(&d.drive);
        a.sync_devices().unwrap();
        b.sync_devices().unwrap();
        assert_eq!(moved(&d.drive), before);

        // After a restart with the stored sign-in, and with an access token that ran out.
        drop(a);
        let a = d.device("a");
        a.google_drive_use_token(Some(token));
        d.drive.stale.lock().unwrap().push(String::new());
        add(&a, 3);
        a.sync_devices().unwrap();
        assert_eq!(b.sync_devices().unwrap().titles_added, 1);

        // Leaving takes this device's file away and nothing else.
        a.set_device_sync(None, "PC".into()).unwrap();
        assert_eq!(d.drive.names().len(), 1);
        assert!(a.device_sync_state().unwrap().google_account.is_none());
        assert_eq!(titles(&a), 3);
        assert_eq!(a.sync_devices().unwrap(), Default::default());
        b.sync_devices().unwrap();
        assert!(b.device_sync_state().unwrap().others.is_empty());
        assert_eq!(titles(&b), 3);
    }

    impl Drive {
        fn drive_gets(&self) -> usize {
            let calls = self.calls.lock().unwrap();
            calls.iter().filter(|c| c.contains("alt=media")).count()
        }
    }

    #[test]
    fn an_ios_app_gets_an_address_from_its_client() {
        assert_eq!(
            app_redirect("12-ab.apps.googleusercontent.com").as_deref(),
            Some("com.googleusercontent.apps.12-ab:/google")
        );
        assert_eq!(app_redirect(""), None);
        assert_eq!(app_redirect(".apps.googleusercontent.com"), None);
    }

    /// Android: the system signs in and only hands over access tokens.
    #[test]
    fn a_phone_syncs_with_access_tokens_alone() {
        let d = Devices::new();
        let (pc, phone) = (d.device("pc"), d.device("phone"));
        add(&pc, 1);
        add(&phone, 2);
        sign_in(&pc, "PC").unwrap();
        pc.sync_devices().unwrap();
        phone
            .google_drive_connect("t1".into(), "Phone".into())
            .unwrap();
        assert_eq!(phone.sync_devices().unwrap().titles_added, 1);
        assert_eq!(pc.sync_devices().unwrap().titles_added, 1);

        // It ran out: nobody but the app can get another, and Google isn't asked for one.
        let asked = d.drive.count(&format!("POST {TOKEN}"));
        d.drive.stale.lock().unwrap().push(String::new());
        assert!(matches!(
            phone.sync_devices(),
            Err(CoreError::TrackerSignedOut(_))
        ));
        assert!(phone.device_sync_state().unwrap().needs_sign_in);
        assert_eq!(d.drive.count(&format!("POST {TOKEN}")), asked);
        phone.google_drive_use_access_token(Some("t2".into()));
        phone.sync_devices().unwrap();
        assert!(!phone.device_sync_state().unwrap().needs_sign_in);

        // Signing out takes this phone's file along, and only that.
        phone.set_device_sync(None, "Phone".into()).unwrap();
        assert_eq!(d.drive.names().len(), 1);
        assert_eq!(titles(&phone), 2);
    }

    #[test]
    fn a_sign_in_that_was_withdrawn_is_asked_for_again_and_loses_nothing() {
        let d = Devices::new();
        let a = d.device("a");
        add(&a, 1);
        sign_in(&a, "PC").unwrap();
        a.sync_devices().unwrap();
        d.drive.stale.lock().unwrap().push(String::new());
        *d.drive.withdrawn.lock().unwrap() = true;
        assert!(matches!(
            a.sync_devices(),
            Err(CoreError::TrackerSignedOut(_))
        ));
        assert!(a.device_sync_state().unwrap().needs_sign_in);
        // Google isn't asked over and over with it.
        let asked = d.drive.calls.lock().unwrap().len();
        assert!(a.sync_devices().is_err());
        assert_eq!(d.drive.calls.lock().unwrap().len(), asked);
        *d.drive.withdrawn.lock().unwrap() = false;
        let last = a.device_sync_state().unwrap().last_at;
        sign_in(&a, "PC").unwrap();
        let s = a.device_sync_state().unwrap();
        assert!(!s.needs_sign_in && s.last_at == last && last.is_some());
        a.sync_devices().unwrap();
        assert_eq!(d.drive.names().len(), 1);
    }

    #[test]
    fn what_goes_wrong_is_said_and_made_up_for() {
        let d = Devices::new();
        let a = d.device("a");
        add(&a, 1);
        // Not from our own question, said no, and unticked.
        a.google_drive_sign_in_url("http://127.0.0.1:1/".into())
            .unwrap();
        let no = |u: &str| {
            a.google_drive_finish_sign_in(u.into(), "PC".into())
                .unwrap_err()
                .to_string()
        };
        assert_eq!(
            no("http://127.0.0.1:1/?state=x&code=c"),
            "Start the sign-in again"
        );
        *d.drive.no_consent.lock().unwrap() = true;
        assert!(sign_in(&a, "PC")
            .unwrap_err()
            .to_string()
            .contains("wasn't allowed"));
        assert!(a.device_sync_state().unwrap().google_account.is_none());
        *d.drive.no_consent.lock().unwrap() = false;

        // Names that aren't ours never become files; a half-written one harms nothing.
        d.drive.put("..\\..\\evil.comiclysync", b"x");
        d.drive.put("../evil.aix", b"x");
        d.drive.put("0123.comiclysync", b"not a sync file");
        sign_in(&a, "PC").unwrap();
        *d.drive.full.lock().unwrap() = true;
        assert_eq!(
            a.sync_devices().unwrap_err().to_string(),
            "Your Google Drive is full"
        );
        *d.drive.full.lock().unwrap() = false;
        a.sync_devices().unwrap();
        let there: Vec<PathBuf> = files_in(&a.drive_folder().join(DIR));
        assert_eq!(there.len(), 2, "{there:?}");
        assert_eq!(titles(&a), 1);

        // Two files of our own name: the older goes.
        let own = d
            .drive
            .names()
            .into_iter()
            .find(|n| n.len() > 20 && !n.contains("evil"))
            .unwrap();
        d.drive.put(&own, b"older or newer, only one stays");
        a.sync_devices().unwrap();
        assert_eq!(d.drive.names().iter().filter(|n| **n == own).count(), 1);
        let b = d.device("b");
        sign_in(&b, "Phone").unwrap();
        assert_eq!(b.sync_devices().unwrap().titles_added, 1);
    }
}
