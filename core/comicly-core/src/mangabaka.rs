//! MangaBaka: edited by hand (design 3.3, M6–M8) or, since 0.29.0, the preferred tracker.
//!
//! Sign-in: OAuth2 authorization code with PKCE (S256) on a public "Native App" client that the
//! owner registered for Comicly (QUESTIONS #28). There is no secret. The redirect is
//! `comicly://auth/mangabaka`; the platform's sign-in web view stops there like for MyAnimeList.
//!
//! Tokens: an access token lasts 7 days; with `offline_access` a refresh token comes too. Each
//! refresh returns a new refresh token and retires the old one, and reusing a retired one revokes
//! every token Comicly holds for the user. So a refresh is never run twice at once, and the new
//! blob is stored before anything else happens (`CoreEvent::TrackerTokenChanged`).
//!
//! The list: one entry per series, `state` (reading, plan_to_read, considering, completed,
//! paused, dropped, rereading), `progress_chapter` and `rating` 0–100. Series search and series
//! records are public. `considering` counts as Plan to Read here and is never overwritten by it,
//! and a half chapter ("12.5") stays when Comicly's whole number says the same.

use crate::manual::{ManualSearchResult, OAuthToken};
use crate::tracker::{self, Tracker, TrackerAccount, TrackerEntry, TrackerSignIn, TrackerStatus};
use crate::{http, Core, CoreError, CoreEvent};
use serde_json::{json, Value};
use std::sync::{Mutex, OnceLock};

/// Comicly's public client on MangaBaka, registered by the owner on 2026-12-18 (Native App,
/// public, no secret). COMICLY_MANGABAKA_CLIENT_ID at build time overrides it.
const CLIENT_ID: &str = match option_env!("COMICLY_MANGABAKA_CLIENT_ID") {
    Some(id) => id,
    None => "gAqgSDSvEPprdRRFOVorrMClziJltNTf",
};
pub(crate) const REDIRECT_URI: &str = "comicly://auth/mangabaka";
const AUTH: &str = "https://mangabaka.org/auth/oauth2";
const ISSUER: &str = "https://mangabaka.org/auth";
const API: &str = "https://api.mangabaka.org";
/// Reading and writing the list; `openid` is required for every API call, `profile` for the
/// account's name, `offline_access` for a refresh token.
const SCOPES: &str = "openid profile library.read library.write offline_access";

/// Tests answer MangaBaka calls here: (method, url, body) -> (HTTP status, body). A token
/// request's form comes as a JSON object.
#[cfg(test)]
pub(crate) type FakeMangaBaka = Box<dyn Fn(&str, &str, &Value) -> (u16, Value) + Send>;
#[cfg(test)]
pub(crate) fn fake_mangabaka() -> &'static Mutex<Option<FakeMangaBaka>> {
    static F: OnceLock<Mutex<Option<FakeMangaBaka>>> = OnceLock::new();
    F.get_or_init(|| Mutex::new(None))
}

/// MangaBaka lets a short burst through and then asks to wait 10 seconds. A long list or a row of
/// changes can run into that, so a call waits it out twice before it gives up.
const BUSY_WAIT: std::time::Duration =
    std::time::Duration::from_secs(if cfg!(test) { 0 } else { 10 });

/// One MangaBaka call, waiting when MangaBaka is busy.
fn call(
    method: &str,
    url: &str,
    bearer: Option<&str>,
    body: Option<&Value>,
) -> Result<(u16, Value), CoreError> {
    for _ in 0..2 {
        let answer = call_once(method, url, bearer, body)?;
        if answer.0 != 429 {
            return Ok(answer);
        }
        std::thread::sleep(BUSY_WAIT);
    }
    call_once(method, url, bearer, body)
}

/// One MangaBaka call. The token endpoint takes a form; the API takes JSON.
fn call_once(
    method: &str,
    url: &str,
    bearer: Option<&str>,
    body: Option<&Value>,
) -> Result<(u16, Value), CoreError> {
    #[cfg(test)]
    {
        let _ = bearer;
        let f = fake_mangabaka().lock().unwrap();
        let f = f
            .as_ref()
            .expect("tests must not reach MangaBaka: set mangabaka::fake_mangabaka()");
        return Ok(f(method, url, body.unwrap_or(&Value::Null)));
    }
    #[allow(unreachable_code)]
    {
        let m = reqwest::Method::from_bytes(method.as_bytes())
            .map_err(|e| CoreError::Tracker(e.to_string()))?;
        let mut req = http::client()
            .request(m, url)
            .header(reqwest::header::USER_AGENT, http::APP_USER_AGENT)
            .header(reqwest::header::ACCEPT, "application/json");
        if let Some(t) = bearer {
            req = req.bearer_auth(t);
        }
        if let Some(b) = body {
            if url.starts_with(AUTH) {
                let form = url::form_urlencoded::Serializer::new(String::new())
                    .extend_pairs(
                        b.as_object()
                            .into_iter()
                            .flatten()
                            .map(|(k, v)| (k.as_str(), v.as_str().unwrap_or_default())),
                    )
                    .finish();
                req = req
                    .header(
                        reqwest::header::CONTENT_TYPE,
                        "application/x-www-form-urlencoded",
                    )
                    .body(form);
            } else {
                req = req
                    .header(reqwest::header::CONTENT_TYPE, "application/json")
                    .body(b.to_string());
            }
        }
        let resp = req.send().map_err(http::net_err)?;
        let status = resp.status().as_u16();
        let bytes = resp.bytes().map_err(http::net_err)?;
        Ok((
            status,
            serde_json::from_slice(&bytes).unwrap_or(Value::Null),
        ))
    }
}

fn api_error(status: u16, v: &Value) -> CoreError {
    if status == 401 {
        return CoreError::TrackerSignedOut("MangaBaka".into());
    }
    if status == 403 {
        // A token without the list scopes (signed in before Comicly asked for them).
        return CoreError::TrackerSignedOut("MangaBaka".into());
    }
    if status == 429 {
        return CoreError::Tracker("MangaBaka is busy. Try again in a minute.".into());
    }
    let msg = v["message"]
        .as_str()
        .or_else(|| v["error_description"].as_str())
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("HTTP {status}"));
    CoreError::Tracker(format!("MangaBaka: {msg}"))
}

// ---- PKCE ----------------------------------------------------------------------------------

/// The PKCE verifier and state of the sign-in in progress.
fn pending() -> &'static Mutex<Option<(String, String)>> {
    static P: OnceLock<Mutex<Option<(String, String)>>> = OnceLock::new();
    P.get_or_init(|| Mutex::new(None))
}

pub(crate) fn random_code(len: usize) -> Result<String, CoreError> {
    const ALPHABET: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~";
    let mut bytes = vec![0u8; len];
    getrandom::getrandom(&mut bytes)
        .map_err(|e| CoreError::Tracker(format!("no randomness for the sign-in ({e})")))?;
    Ok(bytes
        .iter()
        .map(|b| ALPHABET[*b as usize % ALPHABET.len()] as char)
        .collect())
}

/// Base64url without padding (RFC 7636 appendix A).
fn base64url(bytes: &[u8]) -> String {
    const A: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    let mut out = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for chunk in bytes.chunks(3) {
        let n = (chunk[0] as u32) << 16
            | (*chunk.get(1).unwrap_or(&0) as u32) << 8
            | *chunk.get(2).unwrap_or(&0) as u32;
        for i in 0..=chunk.len() {
            out.push(A[(n >> (18 - 6 * i) & 63) as usize] as char);
        }
    }
    out
}

pub(crate) fn challenge(verifier: &str) -> String {
    use sha2::Digest;
    base64url(&sha2::Sha256::digest(verifier.as_bytes()))
}

pub(crate) fn sign_in_url() -> Result<String, CoreError> {
    let verifier = random_code(64)?;
    let state = random_code(16)?;
    let mut url = url::Url::parse(&format!("{AUTH}/authorize")).unwrap();
    url.query_pairs_mut()
        .append_pair("response_type", "code")
        .append_pair("client_id", CLIENT_ID)
        .append_pair("redirect_uri", REDIRECT_URI)
        .append_pair("scope", SCOPES)
        .append_pair("state", &state)
        .append_pair("code_challenge", &challenge(&verifier))
        .append_pair("code_challenge_method", "S256");
    *pending().lock().unwrap() = Some((verifier, state));
    // MangaBaka wants spaces in the scope as %20.
    Ok(url.as_str().replace('+', "%20"))
}

pub(crate) fn is_redirect(url: &str) -> bool {
    url.to_ascii_lowercase().starts_with(REDIRECT_URI)
}

/// Reads `code` and `state` from the redirect, and checks that it came from MangaBaka.
fn code_from_redirect(callback: &str) -> Result<(String, Option<String>), CoreError> {
    let url = url::Url::parse(callback.trim())
        .map_err(|_| CoreError::Tracker("the sign-in didn't return a code".into()))?;
    let (mut code, mut state, mut iss) = (None, None, None);
    for (k, v) in url.query_pairs() {
        match k.as_ref() {
            "code" if !v.is_empty() => code = Some(v.into_owned()),
            "state" => state = Some(v.into_owned()),
            "iss" => iss = Some(v.into_owned()),
            "error" if v == "access_denied" => {
                return Err(CoreError::Tracker("MangaBaka sign-in was cancelled".into()));
            }
            "error" => {
                return Err(CoreError::Tracker(format!(
                    "MangaBaka refused the sign-in ({v})"
                )));
            }
            _ => {}
        }
    }
    if iss.as_deref().is_some_and(|i| i != ISSUER) {
        return Err(CoreError::Tracker(
            "the sign-in didn't come from MangaBaka; start it again".into(),
        ));
    }
    let code = code.ok_or_else(|| CoreError::Tracker("the sign-in didn't return a code".into()))?;
    Ok((code, state))
}

fn token_request(form: Value) -> Result<OAuthToken, CoreError> {
    let refreshing = form["grant_type"] == "refresh_token";
    let (status, v) = call("POST", &format!("{AUTH}/token"), None, Some(&form))?;
    if !(200..300).contains(&status) {
        // A dead or retired refresh token means signing in again.
        if refreshing && (status == 400 || status == 401) {
            return Err(CoreError::TrackerSignedOut("MangaBaka".into()));
        }
        let why = v["error_description"]
            .as_str()
            .or_else(|| v["error"].as_str())
            .filter(|s| !s.is_empty())
            .map(str::to_string)
            .unwrap_or_else(|| format!("HTTP {status}"));
        return Err(CoreError::Tracker(format!(
            "MangaBaka sign-in failed: {why}"
        )));
    }
    OAuthToken::from_response(&v, Tracker::MangaBaka)
}

/// A stable number for the account id (the account record keeps an i64): the id itself when
/// it is a number, else a 60-bit hash of it.
pub(crate) fn user_number(sub: &str) -> i64 {
    if let Ok(n) = sub.parse::<i64>() {
        return n;
    }
    let mut h: u64 = 0xcbf29ce484222325;
    for b in sub.bytes() {
        h = (h ^ b as u64).wrapping_mul(0x100000001b3);
    }
    (h >> 4) as i64
}

fn me(access: &str) -> Result<TrackerAccount, CoreError> {
    let (status, v) = call("GET", &format!("{AUTH}/userinfo"), Some(access), None)?;
    if !(200..300).contains(&status) {
        return Err(api_error(status, &v));
    }
    let sub = match &v["sub"] {
        Value::String(s) if !s.is_empty() => s.clone(),
        Value::Number(n) => n.to_string(),
        _ => {
            return Err(CoreError::Tracker(
                "MangaBaka didn't say who signed in".into(),
            ))
        }
    };
    let name = ["preferred_username", "nickname", "name"]
        .iter()
        .find_map(|k| v[*k].as_str().filter(|s| !s.is_empty()))
        .unwrap_or_default()
        .to_string();
    Ok(TrackerAccount {
        tracker: Tracker::MangaBaka,
        user_id: user_number(&sub),
        name,
        avatar_url: v["picture"].as_str().map(str::to_string),
        expires_at: None,
    })
}

pub(crate) fn mb_status(s: &str) -> Option<TrackerStatus> {
    Some(match s {
        "reading" => TrackerStatus::Reading,
        "plan_to_read" | "considering" => TrackerStatus::Planning,
        "completed" => TrackerStatus::Completed,
        "paused" => TrackerStatus::OnHold,
        "dropped" => TrackerStatus::Dropped,
        "rereading" => TrackerStatus::Rereading,
        _ => return None,
    })
}

pub(crate) fn to_mb(s: TrackerStatus) -> &'static str {
    match s {
        TrackerStatus::Reading => "reading",
        TrackerStatus::Planning => "plan_to_read",
        TrackerStatus::Completed => "completed",
        TrackerStatus::OnHold => "paused",
        TrackerStatus::Dropped => "dropped",
        TrackerStatus::Rereading => "rereading",
    }
}

/// A number that may come as text ("71") or as a number.
fn count(v: &Value) -> u32 {
    v.as_f64()
        .or_else(|| v.as_str().and_then(|s| s.trim().parse::<f64>().ok()))
        .map(|n| n.max(0.0).floor() as u32)
        .unwrap_or(0)
}

/// (status, chapters read, rating 0–100) from a library entry; None without a state.
fn parse_entry(e: &Value) -> Option<(TrackerStatus, u32, f64)> {
    let status = e["state"].as_str().and_then(mb_status)?;
    Some((
        status,
        count(&e["progress_chapter"]),
        e["rating"].as_f64().unwrap_or(0.0),
    ))
}

/// A library item (`entry` with its `series`) as the preferred tracker's sync keeps it. The id
/// is the entry's own, also when MangaBaka has merged that series into another one: the library
/// calls take it, and a changed id would look like a title removed from the list.
fn parse_list_item(item: &Value) -> Option<TrackerEntry> {
    let e = &item["entry"];
    let id = e["series_id"].as_i64()?;
    let (status, progress, score) = parse_entry(e)?;
    let mut series = parse_series(&item["series"]).unwrap_or_else(|| ManualSearchResult {
        title: format!("MangaBaka {id}"),
        ..parse_series(&json!({ "id": id })).expect("has an id")
    });
    series.remote_id = id.to_string();
    let updated = e["updated_at"]
        .as_str()
        .and_then(|t| chrono::DateTime::parse_from_rfc3339(t).ok())
        .map(|t| t.timestamp())
        .unwrap_or(0);
    let entry_id = e["id"].as_i64().unwrap_or(0);
    crate::manual::list_entry(series, entry_id, status, progress, score, updated)
}

pub(crate) fn parse_series(s: &Value) -> Option<ManualSearchResult> {
    let id = s["id"].as_i64()?.to_string();
    let titles: Vec<&Value> = s["titles"].as_array().into_iter().flatten().collect();
    let pick = |lang: &str| {
        titles
            .iter()
            .filter(|t| t["language"] == lang)
            .max_by_key(|t| t["is_primary"].as_bool().unwrap_or(false))
            .and_then(|t| t["title"].as_str())
    };
    let title = pick("en")
        .or_else(|| pick("ja-ro"))
        .or_else(|| titles.first().and_then(|t| t["title"].as_str()))
        .or_else(|| s["title"].as_str())
        .unwrap_or_default()
        .to_string();
    let mut alt_titles: Vec<String> = Vec::new();
    for t in titles.iter().filter_map(|t| t["title"].as_str()) {
        if !t.is_empty() && t != title && !alt_titles.iter().any(|x| x == t) {
            alt_titles.push(t.to_string());
        }
    }
    let status = s["status"].as_str().unwrap_or_default();
    Some(ManualSearchResult {
        tracker: Tracker::MangaBaka,
        remote_id: id,
        title,
        alt_titles,
        cover_url: s["cover"]["x250"]["x1"]
            .as_str()
            .or_else(|| s["cover"]["x250"].as_str())
            .or_else(|| s["cover"]["raw"]["url"].as_str())
            .or_else(|| s["cover"]["raw"].as_str())
            .map(str::to_string),
        format: match s["type"].as_str() {
            Some("manga") => "MANGA",
            Some("manhwa") => "MANHWA",
            Some("manhua") => "MANHUA",
            Some("novel") => "NOVEL",
            Some("oel") => "OEL",
            _ => "",
        }
        .to_string(),
        chapters: count(&s["total_chapters"]),
        year: s["published"]["start_date"]
            .as_str()
            .and_then(|d| d.get(..4))
            .and_then(|y| y.parse().ok()),
        publishing_status: match status {
            "completed" => "FINISHED",
            "releasing" => "RELEASING",
            "hiatus" => "HIATUS",
            "cancelled" => "CANCELLED",
            "upcoming" => "NOT_YET_RELEASED",
            _ => "",
        }
        .to_string(),
        list_status: None,
        list_progress: 0,
        list_score: 0.0,
    })
}

impl Core {
    pub(crate) fn mb_sign_in(&self, callback_url: &str) -> Result<TrackerSignIn, CoreError> {
        let (code, state) = code_from_redirect(callback_url)?;
        let (verifier, expected) = pending()
            .lock()
            .unwrap()
            .take()
            .ok_or_else(|| CoreError::Tracker("start the sign-in again".into()))?;
        if state.as_deref() != Some(expected.as_str()) {
            return Err(CoreError::Tracker(
                "the sign-in didn't match; start it again".into(),
            ));
        }
        let token = token_request(json!({
            "grant_type": "authorization_code",
            "code": code,
            "redirect_uri": REDIRECT_URI,
            "client_id": CLIENT_ID,
            "code_verifier": verifier,
        }))?;
        let account = me(&token.access)?;
        let blob = token.blob();
        tracker::set_token(Tracker::MangaBaka, Some(blob.clone()));
        {
            let db = self.db.lock().unwrap();
            crate::sync::switch_account(&db, Tracker::MangaBaka, account.user_id)?;
            tracker::save_account(&db, Some(&account), Tracker::MangaBaka)?;
        }
        self.emit(CoreEvent::TrackersChanged);
        Ok(TrackerSignIn {
            account,
            token: blob,
        })
    }

    /// A working access token, refreshed a day before it runs out (or `force`).
    fn mb_access(&self, force: bool) -> Result<String, CoreError> {
        self.signed_in(Tracker::MangaBaka)?;
        let signed_out = || CoreError::TrackerSignedOut("MangaBaka".into());
        let current = tracker::token(Tracker::MangaBaka)
            .and_then(|b| OAuthToken::parse(&b))
            .ok_or_else(signed_out)?;
        if !force && current.expires_at > chrono::Utc::now().timestamp() + 86_400 {
            return Ok(current.access);
        }
        // One refresh at a time: the refresh token rotates, and a second refresh with the old
        // one would revoke every token Comicly has.
        static REFRESHING: Mutex<()> = Mutex::new(());
        let _one = REFRESHING.lock().unwrap_or_else(|e| e.into_inner());
        let now = tracker::token(Tracker::MangaBaka).and_then(|b| OAuthToken::parse(&b));
        if let Some(c) = now.filter(|c| c.access != current.access) {
            return Ok(c.access);
        }
        if current.refresh.is_empty() {
            return Err(signed_out());
        }
        let mut fresh = token_request(json!({
            "grant_type": "refresh_token",
            "refresh_token": current.refresh,
            "client_id": CLIENT_ID,
        }))?;
        if fresh.refresh.is_empty() {
            fresh.refresh = current.refresh.clone();
        }
        // Kept at once: the old refresh token is already retired.
        let blob = fresh.blob();
        tracker::set_token(Tracker::MangaBaka, Some(blob.clone()));
        self.emit(CoreEvent::TrackerTokenChanged {
            tracker: Tracker::MangaBaka,
            token: blob,
        });
        Ok(fresh.access)
    }

    /// An authenticated MangaBaka call; a 401 refreshes the token once and tries again. A 404
    /// comes back as `Value::Null`.
    fn mb(&self, method: &str, url: &str, body: Option<&Value>) -> Result<Value, CoreError> {
        let mut access = self.mb_access(false)?;
        for attempt in 0..2 {
            let (status, v) = call(method, url, Some(&access), body)?;
            if status == 401 && attempt == 0 {
                access = self.mb_access(true)?;
                continue;
            }
            if status == 404 {
                return Ok(Value::Null);
            }
            if !(200..300).contains(&status) {
                return Err(api_error(status, &v));
            }
            return Ok(v);
        }
        Err(CoreError::TrackerSignedOut("MangaBaka".into()))
    }

    /// A series record (public).
    fn mb_series(&self, id: &str) -> Option<ManualSearchResult> {
        match call("GET", &format!("{API}/v2/series/{id}"), None, None) {
            Ok((200, v)) => parse_series(&v["data"]),
            _ => None,
        }
    }

    /// Searches MangaBaka (public), with the user's list state for each result. 🌐
    pub(crate) fn mb_search(&self, query: &str) -> Result<Vec<ManualSearchResult>, CoreError> {
        let q: String = query.trim().chars().take(100).collect();
        if q.chars().count() < 2 {
            return Ok(Vec::new());
        }
        let mut url = url::Url::parse(&format!("{API}/v2/series/search")).unwrap();
        url.query_pairs_mut()
            .append_pair("q", &q)
            .append_pair("limit", "15");
        let (status, v) = call("GET", url.as_str(), None, None)?;
        if !(200..300).contains(&status) {
            return Err(api_error(status, &v));
        }
        let mut results: Vec<ManualSearchResult> = v["data"]
            .as_array()
            .into_iter()
            .flatten()
            .filter(|s| s["state"].as_str().unwrap_or("active") == "active")
            .filter_map(parse_series)
            .collect();
        if results.is_empty() {
            return Ok(results);
        }
        // List state in one call; best effort.
        let mut batch = url::Url::parse(&format!("{API}/v1/my/library/batch")).unwrap();
        for r in &results {
            batch
                .query_pairs_mut()
                .append_pair("series_id", &r.remote_id);
        }
        if let Ok(v) = self.mb("GET", batch.as_str(), None) {
            for e in v["data"].as_array().into_iter().flatten() {
                let id = e["series_id"].as_i64().map(|i| i.to_string());
                if let (Some(id), Some((s, p, sc))) = (id, parse_entry(e)) {
                    if let Some(r) = results.iter_mut().find(|r| r.remote_id == id) {
                        r.list_status = Some(s);
                        r.list_progress = p;
                        r.list_score = sc;
                    }
                }
            }
        }
        Ok(results)
    }

    /// The user's (status, chapters, rating) for a series and its chapter count, or None when
    /// it isn't on the list. 🌐
    #[allow(clippy::type_complexity)]
    pub(crate) fn mb_entry(
        &self,
        series_id: &str,
    ) -> Result<Option<((TrackerStatus, u32, f64), u32)>, CoreError> {
        let Some(state) = self.mb_state(series_id)? else {
            return Ok(None);
        };
        let chapters = self.mb_series(series_id).map(|s| s.chapters).unwrap_or(0);
        Ok(Some((state, chapters)))
    }

    /// The user's (status, chapters, rating) for a series, None when it isn't on the list. 🌐
    #[allow(clippy::type_complexity)]
    pub(crate) fn mb_state(
        &self,
        series_id: &str,
    ) -> Result<Option<(TrackerStatus, u32, f64)>, CoreError> {
        let v = self.mb("GET", &format!("{API}/v1/my/library/{series_id}"), None)?;
        Ok(parse_entry(&v["data"]))
    }

    /// Decision 25: the whole list is saved before the first change of the day is sent.
    /// Nothing is sent when the backup fails.
    fn mb_backup(&self) -> Result<(), CoreError> {
        let account = self.signed_in(Tracker::MangaBaka)?;
        if crate::sync::backed_up_today(Tracker::MangaBaka, account.user_id) {
            return Ok(());
        }
        let (_, raw) = self.mb_list_raw()?;
        crate::sync::write_backup(self, &account, &raw)?;
        crate::sync::note_backup(Tracker::MangaBaka, account.user_id);
        Ok(())
    }

    /// The user's whole library, parsed, and the raw answer (for backups). Oldest first, so an
    /// entry added or changed meanwhile doesn't push another one off a page. An answer that
    /// ends early is an error: the missing titles would look removed. 🌐
    pub(crate) fn mb_list_raw(&self) -> Result<(Vec<TrackerEntry>, Value), CoreError> {
        let mut items: Vec<Value> = Vec::new();
        let mut url = format!("{API}/v2/my/library?limit=100&sort_by=created_at_asc");
        for _ in 0..1000 {
            let v = self.mb("GET", &url, None)?;
            let Some(page) = v["data"].as_array() else {
                return Err(CoreError::Tracker(
                    "MangaBaka didn't send the whole list. Try again in a minute.".into(),
                ));
            };
            items.extend(page.iter().cloned());
            match v["pagination"]["next"].as_str() {
                Some(next) if !next.is_empty() && next != url => url = next.to_string(),
                _ => break,
            }
        }
        let mut seen = std::collections::HashSet::new();
        let parsed = items
            .iter()
            .filter_map(parse_list_item)
            .filter(|e| seen.insert(e.media_id))
            .collect();
        Ok((parsed, json!({ "data": items })))
    }

    /// Sets status, chapters and rating (0–100), adding the series when it isn't listed. Only
    /// what differs is sent. 🌐
    pub(crate) fn mb_save(
        &self,
        series_id: &str,
        status: TrackerStatus,
        progress: u32,
        score: f64,
    ) -> Result<(TrackerStatus, u32, f64), CoreError> {
        self.mb_backup()?;
        let url = format!("{API}/v1/my/library/{series_id}");
        let rating = score.round().clamp(0.0, 100.0) as u32;
        let mut body = json!({
            "state": to_mb(status),
            "progress_chapter": progress.min(10_000),
            "rating": rating,
        });
        let listed = self.mb("GET", &url, None)?;
        match parse_entry(&listed["data"]) {
            Some((s, p, r)) => {
                let fields = body.as_object_mut().expect("an object");
                if s == status {
                    fields.remove("state");
                }
                if p == progress {
                    fields.remove("progress_chapter");
                }
                if r.round() as u32 == rating {
                    fields.remove("rating");
                }
                if !fields.is_empty() {
                    self.mb("PATCH", &url, Some(&body))?;
                }
            }
            None => {
                let listed = !listed["data"].is_null();
                self.mb(if listed { "PATCH" } else { "POST" }, &url, Some(&body))?;
            }
        }
        Ok((status, progress, rating as f64))
    }

    /// Takes the series off the user's MangaBaka list. 🌐
    pub(crate) fn mb_remove(&self, series_id: &str) -> Result<(), CoreError> {
        self.mb_backup()?;
        self.mb("DELETE", &format!("{API}/v1/my/library/{series_id}"), None)?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;

    #[test]
    fn pkce_maps_statuses_and_series() {
        // Checked against Python: base64.urlsafe_b64encode(hashlib.sha256(v).digest()).
        assert_eq!(
            challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWZOEjXk"),
            "F48zWf2TyV9rECwrMie4mRL3vUXo8lg5CiiT429reII"
        );
        assert_eq!(base64url(b"f"), "Zg");
        assert_eq!(base64url(b"fo"), "Zm8");
        assert_eq!(base64url(b"foo"), "Zm9v");
        for s in [
            TrackerStatus::Reading,
            TrackerStatus::Planning,
            TrackerStatus::Completed,
            TrackerStatus::OnHold,
            TrackerStatus::Dropped,
            TrackerStatus::Rereading,
        ] {
            assert_eq!(mb_status(to_mb(s)), Some(s));
        }
        assert_eq!(mb_status("considering"), Some(TrackerStatus::Planning));
        assert_eq!(user_number("12345"), 12345);
        assert!(user_number("u_abc") > 0);

        let s = parse_series(&json!({
            "id": 1995, "state": "active", "type": "manga", "status": "hiatus",
            "total_chapters": "147",
            "published": { "start_date": "2020-04-28" },
            "titles": [
                { "language": "ja", "title": "Sousou", "is_primary": true },
                { "language": "en", "title": "Frieren", "is_primary": true }
            ],
            "cover": { "x250": { "x1": "https://cdn/x250.jpg" }, "raw": { "url": "https://raw" } }
        }))
        .unwrap();
        assert_eq!(
            (
                s.remote_id.as_str(),
                s.title.as_str(),
                s.chapters,
                s.year,
                s.format.as_str()
            ),
            ("1995", "Frieren", 147, Some(2020), "MANGA")
        );
        assert_eq!(s.alt_titles, vec!["Sousou".to_string()]);
        assert_eq!(s.cover_url.as_deref(), Some("https://cdn/x250.jpg"));

        let url = sign_in_url().unwrap();
        assert!(url.starts_with("https://mangabaka.org/auth/oauth2/authorize?"));
        assert!(url.contains("code_challenge_method=S256"));
        assert!(
            url.contains("scope=openid%20profile%20library.read%20library.write%20offline_access")
        );
        assert!(url.contains("redirect_uri=comicly%3A%2F%2Fauth%2Fmangabaka"));
        assert!(code_from_redirect("comicly://auth/mangabaka?error=access_denied").is_err());
        assert!(
            code_from_redirect("comicly://auth/mangabaka?code=a&state=b&iss=https://evil").is_err()
        );
    }

    /// Signs in through a fake MangaBaka (PKCE checked), tracks a title, saves after a 401
    /// (one refresh, rotated token kept), refreshes and removes it; backed up before the first
    /// write.
    #[test]
    fn signs_in_tracks_saves_and_removes_on_mangabaka() {
        let _guard = crate::sync::tests::TRACKER_TESTS
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let core = Core::in_memory().unwrap();
        let main = || crate::source::demo::MAIN_ID.to_string();
        core.manga_with_chapters(main(), "demo-1".into()).unwrap();
        let title_id = core
            .add_to_library(main(), "demo-1".into(), vec![])
            .unwrap();
        core.mark_read(main(), "demo-1".into(), vec!["demo-1-1".into()], true)
            .unwrap();

        let calls: Arc<Mutex<Vec<String>>> = Arc::default();
        let entry: Arc<Mutex<Option<Value>>> = Arc::default();
        let challenge_sent: Arc<Mutex<String>> = Arc::default();
        let expired = Arc::new(Mutex::new(false));
        {
            let (calls, entry, challenge_sent, expired) = (
                calls.clone(),
                entry.clone(),
                challenge_sent.clone(),
                expired.clone(),
            );
            *fake_mangabaka().lock().unwrap() = Some(Box::new(move |method, url, body| {
                if url == format!("{AUTH}/token") {
                    let grant = body["grant_type"].as_str().unwrap();
                    calls.lock().unwrap().push(format!("TOKEN {grant}"));
                    assert_eq!(body["client_id"], CLIENT_ID);
                    assert!(body.get("client_secret").is_none());
                    if grant == "authorization_code" {
                        let verifier = body["code_verifier"].as_str().unwrap();
                        if challenge(verifier) != *challenge_sent.lock().unwrap() {
                            return (401, json!({ "error": "invalid_request" }));
                        }
                        assert_eq!(body["redirect_uri"], REDIRECT_URI);
                        return (
                            200,
                            json!({ "access_token": "b1", "refresh_token": "r1", "expires_in": 604800 }),
                        );
                    }
                    // Rotation: only the current refresh token works.
                    if body["refresh_token"] != "r1" {
                        return (400, json!({ "error": "invalid_grant" }));
                    }
                    *expired.lock().unwrap() = false;
                    return (
                        200,
                        json!({ "access_token": "b2", "refresh_token": "r2", "expires_in": 604800 }),
                    );
                }
                let path = url.replace(API, "");
                calls
                    .lock()
                    .unwrap()
                    .push(format!("{method} {}", path.split('?').next().unwrap()));
                if path.starts_with("/v2/series/search?") {
                    return (
                        200,
                        json!({ "data": [{ "id": 77, "state": "active", "total_chapters": 30,
                            "titles": [{ "language": "en", "title": "Demo", "is_primary": true }] }] }),
                    );
                }
                if path == "/v2/series/77" {
                    return (
                        200,
                        json!({ "data": { "id": 77, "total_chapters": "30",
                            "titles": [{ "language": "en", "title": "Demo" }] } }),
                    );
                }
                if url.ends_with("/oauth2/userinfo") {
                    return (200, json!({ "sub": "4242", "preferred_username": "ntx" }));
                }
                if *expired.lock().unwrap() {
                    return (401, json!({ "status": 401, "message": "Unauthorized" }));
                }
                if path.starts_with("/v1/my/library/batch") {
                    return (200, json!({ "status": 200, "data": [] }));
                }
                if path.starts_with("/v2/my/library") {
                    return (
                        200,
                        json!({ "status": 200, "pagination": { "next": null }, "data": [] }),
                    );
                }
                if path == "/v1/my/library/77" {
                    let mut e = entry.lock().unwrap();
                    return match method {
                        "GET" => match e.clone() {
                            Some(v) => (200, json!({ "status": 200, "data": v })),
                            None => (404, json!({ "status": 404, "message": "Not found" })),
                        },
                        "POST" | "PATCH" => {
                            let mut v = e.clone().unwrap_or(json!({ "series_id": 77 }));
                            for (k, val) in body.as_object().unwrap() {
                                v[k] = val.clone();
                            }
                            *e = Some(v);
                            (
                                if method == "POST" { 201 } else { 200 },
                                json!({ "data": true }),
                            )
                        }
                        "DELETE" => {
                            *e = None;
                            (200, json!({ "data": true }))
                        }
                        _ => unreachable!(),
                    };
                }
                (404, json!({ "status": 404, "message": "Not found" }))
            }));
        }

        // Sign in: the page gets the challenge; the redirect brings the code and the state.
        let url = core.tracker_sign_in_url(Tracker::MangaBaka).unwrap();
        let q: std::collections::HashMap<String, String> = url::Url::parse(&url)
            .unwrap()
            .query_pairs()
            .into_owned()
            .collect();
        *challenge_sent.lock().unwrap() = q["code_challenge"].clone();
        assert!(
            core.tracker_is_redirect(Tracker::MangaBaka, "comicly://auth/mangabaka?code=x".into())
        );
        let redirect = format!(
            "comicly://auth/mangabaka?code=c1&state={}&iss=https%3A%2F%2Fmangabaka.org%2Fauth",
            q["state"]
        );
        let signed = core
            .tracker_sign_in(Tracker::MangaBaka, redirect.clone())
            .unwrap();
        assert_eq!(
            (signed.account.name.as_str(), signed.account.user_id),
            ("ntx", 4242)
        );
        // The same redirect twice doesn't sign in again.
        assert!(core.tracker_sign_in(Tracker::MangaBaka, redirect).is_err());

        let found = core
            .manual_search(Tracker::MangaBaka, "Demo".into())
            .unwrap();
        assert_eq!((found[0].remote_id.as_str(), found[0].chapters), ("77", 30));
        let tracked = core
            .manual_track(title_id, Tracker::MangaBaka, found[0].clone(), None)
            .unwrap();
        assert_eq!(
            (tracked.status, tracked.progress),
            (TrackerStatus::Reading, 1)
        );
        assert_eq!(entry.lock().unwrap().as_ref().unwrap()["state"], "reading");
        let first_write = calls
            .lock()
            .unwrap()
            .iter()
            .position(|c| c == "POST /v1/my/library/77")
            .unwrap();
        let backup = calls
            .lock()
            .unwrap()
            .iter()
            .position(|c| c == "GET /v2/my/library")
            .unwrap();
        assert!(backup < first_write);

        // The access token stops working: one refresh, the rotated token is kept, then PATCH.
        *expired.lock().unwrap() = true;
        struct Tokens(Mutex<Vec<String>>);
        impl crate::EventListener for Tokens {
            fn on_event(&self, e: CoreEvent) {
                if let CoreEvent::TrackerTokenChanged { token, .. } = e {
                    self.0.lock().unwrap().push(token);
                }
            }
        }
        let tokens = Arc::new(Tokens(Mutex::default()));
        core.subscribe(tokens.clone());
        let saved = core
            .manual_save(
                title_id,
                Tracker::MangaBaka,
                TrackerStatus::Completed,
                30,
                85.4,
            )
            .unwrap();
        assert_eq!(
            (saved.status, saved.progress, saved.score),
            (TrackerStatus::Completed, 30, 85.0)
        );
        let blob = OAuthToken::parse(&tracker::token(Tracker::MangaBaka).unwrap()).unwrap();
        assert_eq!((blob.access.as_str(), blob.refresh.as_str()), ("b2", "r2"));
        assert_eq!(tokens.0.lock().unwrap().len(), 1);
        assert_eq!(
            calls
                .lock()
                .unwrap()
                .iter()
                .filter(|c| c.as_str() == "TOKEN refresh_token")
                .count(),
            1
        );
        assert_eq!(entry.lock().unwrap().as_ref().unwrap()["rating"], 85);

        let refreshed = core
            .manual_refresh(title_id, Tracker::MangaBaka)
            .unwrap()
            .unwrap();
        assert_eq!((refreshed.progress, refreshed.chapters), (30, 30));

        core.manual_stop(title_id, Tracker::MangaBaka, true)
            .unwrap();
        assert!(entry.lock().unwrap().is_none());
        assert!(core
            .manual_trackers(title_id)
            .unwrap()
            .iter()
            .any(|t| t.tracker == Tracker::MangaBaka && t.entry.is_none()));
        *fake_mangabaka().lock().unwrap() = None;
        core.tracker_sign_out(Tracker::MangaBaka).unwrap();
    }
}
