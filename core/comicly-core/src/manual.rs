//! M3 slice 5: trackers other than the preferred one (design 3.3, M6–M8). They are edited by
//! hand: Comicly shows how far behind they are and sends nothing until the user saves.
//!
//! Each manually tracked title is a row in `manual_track` (tracker, title), apart from the
//! preferred tracker's `tracker_entry`. The remote id is text, because some trackers use
//! UUIDs. MyAnimeList is the first.
//!
//! MyAnimeList: OAuth2 with PKCE (plain only) on a public client, so there is no secret. Its
//! token is a JSON blob {access, refresh, expires_at} that the platform keeps in its secure
//! store. A refreshed blob comes back through `CoreEvent::TrackerTokenChanged`.

use crate::tracker::{self, Tracker, TrackerAccount, TrackerEntry, TrackerSignIn, TrackerStatus};
use crate::{http, Core, CoreError, CoreEvent};
use rusqlite::{params, OptionalExtension};
use serde_json::{json, Value};
use std::sync::{Mutex, OnceLock};

/// A tracker that is edited by hand, as one title sees it (M6).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ManualTracker {
    pub tracker: Tracker,
    /// Signed in (and the token is here).
    pub connected: bool,
    pub account_name: Option<String>,
    /// The title's entry on this tracker, as last saved or refreshed.
    pub entry: Option<ManualEntry>,
    /// Highest chapter read in Comicly (prefills the edit form, M7).
    pub local_progress: u32,
    /// How many chapters the tracker is behind Comicly (0 when not behind or not tracked).
    pub behind: u32,
    /// Highest score this tracker takes (MyAnimeList: 10).
    pub score_max: u32,
    /// The tracker keeps a chapter count (MangaDex doesn't: only status and score).
    pub has_progress: bool,
}

/// The title's entry on a manual tracker.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ManualEntry {
    pub remote_id: String,
    pub title: String,
    pub cover_url: Option<String>,
    pub status: TrackerStatus,
    pub progress: u32,
    pub score: f64,
    /// Chapters the title has (0 when unknown or ongoing).
    pub chapters: u32,
    /// Unix seconds of the last save or refresh.
    pub updated_at: i64,
}

/// A title found on a manual tracker (M8).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ManualSearchResult {
    pub tracker: Tracker,
    pub remote_id: String,
    pub title: String,
    pub alt_titles: Vec<String>,
    pub cover_url: Option<String>,
    /// MANGA, ONE_SHOT, NOVEL, MANHWA… (empty when unknown).
    pub format: String,
    pub chapters: u32,
    pub year: Option<i32>,
    /// The tracker's publishing status (empty when unknown).
    pub publishing_status: String,
    /// Already on the user's list, with this status.
    pub list_status: Option<TrackerStatus>,
    pub list_progress: u32,
    pub list_score: f64,
}

// ---- MyAnimeList ---------------------------------------------------------------------------

/// MyAnimeList's public client for Comicly, registered by the owner on 2026-12-16 as app type
/// "other". It is not a secret; PKCE replaces one. COMICLY_MAL_CLIENT_ID at build time overrides it.
const MAL_CLIENT_ID: &str = match option_env!("COMICLY_MAL_CLIENT_ID") {
    Some(id) => id,
    None => "63b6d105203e84f45a89bf1185dddaf9",
};
pub(crate) const MAL_REDIRECT_URI: &str = "comicly://auth/mal";
/// Also accepted as the redirect, in case the client was registered with a web address.
const MAL_REDIRECT_FALLBACK: &str = "http://localhost/comicly/auth/mal";
const MAL_AUTH: &str = "https://myanimelist.net/v1/oauth2";
const MAL_API: &str = "https://api.myanimelist.net/v2";

/// The PKCE verifier and state of the sign-in in progress.
fn pending() -> &'static Mutex<Option<(String, String)>> {
    static P: OnceLock<Mutex<Option<(String, String)>>> = OnceLock::new();
    P.get_or_init(|| Mutex::new(None))
}

/// 64 random characters from the PKCE alphabet (RFC 7636: 43–128).
fn random_code(len: usize) -> Result<String, CoreError> {
    const ALPHABET: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~";
    let mut bytes = vec![0u8; len];
    getrandom::getrandom(&mut bytes)
        .map_err(|e| CoreError::Tracker(format!("no randomness for the sign-in ({e})")))?;
    Ok(bytes
        .iter()
        .map(|b| ALPHABET[*b as usize % ALPHABET.len()] as char)
        .collect())
}

pub(crate) fn mal_sign_in_url() -> Result<String, CoreError> {
    let verifier = random_code(64)?;
    let state = random_code(16)?;
    // No redirect_uri: MyAnimeList then uses the one registered with the client.
    let url = format!(
        "{MAL_AUTH}/authorize?response_type=code&client_id={MAL_CLIENT_ID}&code_challenge={verifier}&code_challenge_method=plain&state={state}"
    );
    *pending().lock().unwrap() = Some((verifier, state));
    Ok(url)
}

pub(crate) fn mal_is_redirect(url: &str) -> bool {
    let u = url.to_ascii_lowercase();
    u.starts_with(MAL_REDIRECT_URI) || u.starts_with(MAL_REDIRECT_FALLBACK)
}

/// The stored token blob (MyAnimeList, Kitsu).
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct OAuthToken {
    pub access: String,
    pub refresh: String,
    pub expires_at: i64,
}

impl OAuthToken {
    pub(crate) fn parse(blob: &str) -> Option<Self> {
        let v: Value = serde_json::from_str(blob).ok()?;
        Some(OAuthToken {
            access: v["access"].as_str()?.to_string(),
            refresh: v["refresh"].as_str().unwrap_or_default().to_string(),
            expires_at: v["expires_at"].as_i64().unwrap_or(0),
        })
    }

    pub(crate) fn blob(&self) -> String {
        json!({ "access": self.access, "refresh": self.refresh, "expires_at": self.expires_at })
            .to_string()
    }

    pub(crate) fn from_response(v: &Value, tracker: Tracker) -> Result<Self, CoreError> {
        let access = v["access_token"]
            .as_str()
            .filter(|s| !s.is_empty())
            .ok_or_else(|| {
                CoreError::Tracker(format!("{} didn't return a token", tracker.name()))
            })?;
        Ok(OAuthToken {
            access: access.to_string(),
            refresh: v["refresh_token"].as_str().unwrap_or_default().to_string(),
            expires_at: chrono::Utc::now().timestamp() + v["expires_in"].as_i64().unwrap_or(3600),
        })
    }
}

/// Tests answer MyAnimeList calls here: (method, url, form) -> (HTTP status, body).
#[cfg(test)]
pub(crate) type FakeMal = Box<dyn Fn(&str, &str, &[(String, String)]) -> (u16, Value) + Send>;
#[cfg(test)]
pub(crate) fn fake_mal() -> &'static Mutex<Option<FakeMal>> {
    static F: OnceLock<Mutex<Option<FakeMal>>> = OnceLock::new();
    F.get_or_init(|| Mutex::new(None))
}

/// One MyAnimeList call. `form` goes as a urlencoded body (POST/PATCH).
fn mal_call(
    method: &str,
    url: &str,
    bearer: Option<&str>,
    form: &[(String, String)],
) -> Result<(u16, Value), CoreError> {
    #[cfg(test)]
    {
        let _ = bearer;
        let f = fake_mal().lock().unwrap();
        let f = f
            .as_ref()
            .expect("tests must not reach MyAnimeList: set manual::fake_mal()");
        return Ok(f(method, url, form));
    }
    #[allow(unreachable_code)]
    {
        let m = reqwest::Method::from_bytes(method.as_bytes())
            .map_err(|e| CoreError::Tracker(e.to_string()))?;
        let mut req = http::client()
            .request(m, url)
            .header(reqwest::header::USER_AGENT, http::APP_USER_AGENT)
            .header(reqwest::header::ACCEPT, "application/json");
        match bearer {
            Some(t) => req = req.bearer_auth(t),
            None => req = req.header("X-MAL-CLIENT-ID", MAL_CLIENT_ID),
        }
        if !form.is_empty() {
            let body = url::form_urlencoded::Serializer::new(String::new())
                .extend_pairs(form.iter().map(|(k, v)| (k.as_str(), v.as_str())))
                .finish();
            req = req
                .header(
                    reqwest::header::CONTENT_TYPE,
                    "application/x-www-form-urlencoded",
                )
                .body(body);
        }
        let resp = req.send().map_err(http::net_err)?;
        let status = resp.status().as_u16();
        let bytes = resp.bytes().map_err(http::net_err)?;
        let value = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
        Ok((status, value))
    }
}

fn mal_error(status: u16, v: &Value) -> CoreError {
    if status == 401 {
        return CoreError::TrackerSignedOut("MyAnimeList".into());
    }
    let msg = v["message"]
        .as_str()
        .filter(|s| !s.is_empty())
        .or_else(|| v["error"].as_str())
        .map(str::to_string)
        .unwrap_or_else(|| format!("HTTP {status}"));
    CoreError::Tracker(format!("MyAnimeList: {msg}"))
}

fn form(pairs: &[(&str, &str)]) -> Vec<(String, String)> {
    pairs
        .iter()
        .map(|(k, v)| (k.to_string(), v.to_string()))
        .collect()
}

fn token_request(pairs: &[(&str, &str)]) -> Result<OAuthToken, CoreError> {
    let refreshing = pairs.contains(&("grant_type", "refresh_token"));
    let (status, v) = mal_call("POST", &format!("{MAL_AUTH}/token"), None, &form(pairs))?;
    if !(200..300).contains(&status) {
        // A dead refresh token means signing in again. A failed code exchange says why
        // (redirect or PKCE mismatch), which is what a first sign-in needs to show.
        if refreshing && (status == 400 || status == 401) {
            return Err(CoreError::TrackerSignedOut("MyAnimeList".into()));
        }
        let why: Vec<&str> = ["error", "message", "hint"]
            .iter()
            .filter_map(|k| v[*k].as_str())
            .filter(|s| !s.is_empty())
            .collect();
        return Err(CoreError::Tracker(if why.is_empty() {
            format!("MyAnimeList sign-in failed (HTTP {status})")
        } else {
            format!("MyAnimeList sign-in failed: {}", why.join(" · "))
        }));
    }
    OAuthToken::from_response(&v, Tracker::MyAnimeList)
}

/// Reads `code` and `state` from the redirect (`comicly://auth/mal?code=…&state=…`).
pub(crate) fn code_from_redirect(callback: &str) -> Result<(String, Option<String>), CoreError> {
    let url = url::Url::parse(callback.trim())
        .map_err(|_| CoreError::Tracker("the sign-in didn't return a code".into()))?;
    let mut code = None;
    let mut state = None;
    for (k, v) in url.query_pairs() {
        match k.as_ref() {
            "code" if !v.is_empty() => code = Some(v.into_owned()),
            "state" => state = Some(v.into_owned()),
            "error" => {
                return Err(CoreError::Tracker(format!(
                    "MyAnimeList refused the sign-in ({v})"
                )));
            }
            _ => {}
        }
    }
    let code = code.ok_or_else(|| CoreError::Tracker("the sign-in didn't return a code".into()))?;
    Ok((code, state))
}

fn mal_me(access: &str) -> Result<TrackerAccount, CoreError> {
    let (status, v) = mal_call("GET", &format!("{MAL_API}/users/@me"), Some(access), &[])?;
    if !(200..300).contains(&status) {
        return Err(mal_error(status, &v));
    }
    Ok(TrackerAccount {
        tracker: Tracker::MyAnimeList,
        user_id: v["id"]
            .as_i64()
            .ok_or_else(|| CoreError::Tracker("MyAnimeList didn't say who signed in".into()))?,
        name: v["name"].as_str().unwrap_or_default().to_string(),
        avatar_url: v["picture"].as_str().map(str::to_string),
        expires_at: None,
    })
}

pub(crate) fn mal_status(s: &str, rereading: bool) -> Option<TrackerStatus> {
    if rereading {
        return Some(TrackerStatus::Rereading);
    }
    Some(match s {
        "reading" => TrackerStatus::Reading,
        "plan_to_read" => TrackerStatus::Planning,
        "completed" => TrackerStatus::Completed,
        "on_hold" => TrackerStatus::OnHold,
        "dropped" => TrackerStatus::Dropped,
        _ => return None,
    })
}

/// MyAnimeList's status and is_rereading for a Comicly status (rereading is completed + flag).
pub(crate) fn to_mal(s: TrackerStatus) -> (&'static str, bool) {
    match s {
        TrackerStatus::Reading => ("reading", false),
        TrackerStatus::Planning => ("plan_to_read", false),
        TrackerStatus::Completed => ("completed", false),
        TrackerStatus::OnHold => ("on_hold", false),
        TrackerStatus::Dropped => ("dropped", false),
        TrackerStatus::Rereading => ("completed", true),
    }
}

const MAL_FIELDS: &str =
    "alternative_titles,num_chapters,media_type,start_date,status,my_list_status,main_picture";

fn parse_mal_node(n: &Value) -> Option<ManualSearchResult> {
    let id = n["id"].as_i64()?;
    let title = n["title"].as_str().unwrap_or_default().to_string();
    let alt = &n["alternative_titles"];
    let mut alt_titles: Vec<String> = ["en", "ja"]
        .iter()
        .filter_map(|k| alt[*k].as_str())
        .chain(
            alt["synonyms"]
                .as_array()
                .into_iter()
                .flatten()
                .filter_map(Value::as_str),
        )
        .filter(|s| !s.is_empty() && *s != title)
        .map(str::to_string)
        .collect();
    alt_titles.dedup();
    let ls = &n["my_list_status"];
    let list_status = ls["status"]
        .as_str()
        .and_then(|s| mal_status(s, ls["is_rereading"].as_bool().unwrap_or(false)));
    Some(ManualSearchResult {
        tracker: Tracker::MyAnimeList,
        remote_id: id.to_string(),
        title,
        alt_titles,
        cover_url: n["main_picture"]["large"]
            .as_str()
            .or_else(|| n["main_picture"]["medium"].as_str())
            .map(str::to_string),
        format: n["media_type"]
            .as_str()
            .unwrap_or_default()
            .to_ascii_uppercase(),
        chapters: n["num_chapters"].as_u64().unwrap_or(0) as u32,
        year: n["start_date"]
            .as_str()
            .and_then(|d| d.get(..4))
            .and_then(|y| y.parse().ok()),
        publishing_status: n["status"]
            .as_str()
            .unwrap_or_default()
            .to_ascii_uppercase(),
        list_status,
        list_progress: ls["num_chapters_read"].as_u64().unwrap_or(0) as u32,
        list_score: ls["score"].as_f64().unwrap_or(0.0),
    })
}

fn parse_list_status(v: &Value) -> Option<(TrackerStatus, u32, f64)> {
    let status = mal_status(
        v["status"].as_str()?,
        v["is_rereading"].as_bool().unwrap_or(false),
    )?;
    Some((
        status,
        v["num_chapters_read"].as_u64().unwrap_or(0) as u32,
        v["score"].as_f64().unwrap_or(0.0),
    ))
}

/// A title on a list, as the preferred tracker's sync keeps it. The status is stored in
/// AniList's words (`remote_status`), whichever tracker it came from.
pub(crate) fn list_entry(
    r: ManualSearchResult,
    entry_id: i64,
    status: TrackerStatus,
    progress: u32,
    score: f64,
    updated_at: i64,
) -> Option<TrackerEntry> {
    Some(TrackerEntry {
        media_id: r.remote_id.parse().ok()?,
        entry_id,
        title: r.title,
        alt_titles: r.alt_titles,
        cover_url: r.cover_url,
        status,
        remote_status: status.to_anilist().to_string(),
        progress,
        progress_volumes: 0,
        score,
        chapters: r.chapters,
        format: r.format,
        updated_at,
    })
}

// ---- storage ---------------------------------------------------------------------------------

pub(crate) fn load_entry(
    db: &crate::db::Db,
    tracker: Tracker,
    title_id: i64,
) -> Result<Option<ManualEntry>, CoreError> {
    Ok(db
        .conn
        .query_row(
            "SELECT remote_id, title, cover_url, status, progress, score, chapters, updated_at
               FROM manual_track WHERE tracker = ?1 AND title_id = ?2",
            params![tracker.key(), title_id],
            |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, Option<String>>(2)?,
                    r.get::<_, String>(3)?,
                    r.get::<_, u32>(4)?,
                    r.get::<_, f64>(5)?,
                    r.get::<_, u32>(6)?,
                    r.get::<_, i64>(7)?,
                ))
            },
        )
        .optional()?
        .map(
            |(remote_id, title, cover_url, status, progress, score, chapters, updated_at)| {
                ManualEntry {
                    remote_id,
                    title,
                    cover_url,
                    status: TrackerStatus::from_folder_key(&status)
                        .unwrap_or(TrackerStatus::Reading),
                    progress,
                    score,
                    chapters,
                    updated_at,
                }
            },
        ))
}

fn store_entry(
    db: &crate::db::Db,
    tracker: Tracker,
    title_id: i64,
    e: &ManualEntry,
) -> Result<(), CoreError> {
    db.conn.execute(
        "INSERT INTO manual_track (tracker, title_id, remote_id, title, cover_url, status, progress, score, chapters, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
         ON CONFLICT (tracker, title_id) DO UPDATE SET remote_id = excluded.remote_id,
             title = excluded.title, cover_url = excluded.cover_url, status = excluded.status,
             progress = excluded.progress, score = excluded.score, chapters = excluded.chapters,
             updated_at = excluded.updated_at",
        params![
            tracker.key(),
            title_id,
            e.remote_id,
            e.title,
            e.cover_url,
            e.status.folder_key(),
            e.progress,
            e.score,
            e.chapters,
            e.updated_at
        ],
    )?;
    Ok(())
}

fn score_max(tracker: Tracker) -> u32 {
    match tracker {
        Tracker::MyAnimeList | Tracker::Kitsu | Tracker::MangaUpdates | Tracker::MangaDex => 10,
        // Edited by hand, AniList takes the raw 0–100 score (whatever format the user shows).
        // MangaBaka rates 0–100.
        Tracker::AniList | Tracker::MangaBaka => 100,
    }
}

// ---- sign-in, used by tracker.rs -----------------------------------------------------------

impl Core {
    pub(crate) fn mal_sign_in(&self, callback_url: &str) -> Result<TrackerSignIn, CoreError> {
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
        let token = token_request(&[
            ("client_id", MAL_CLIENT_ID),
            ("grant_type", "authorization_code"),
            ("code", &code),
            ("code_verifier", &verifier),
        ])?;
        let account = mal_me(&token.access)?;
        let blob = token.blob();
        tracker::set_token(Tracker::MyAnimeList, Some(blob.clone()));
        {
            let db = self.db.lock().unwrap();
            // Another account than last time: its links don't carry over.
            crate::sync::switch_account(&db, Tracker::MyAnimeList, account.user_id)?;
            tracker::save_account(&db, Some(&account), Tracker::MyAnimeList)?;
        }
        self.emit(CoreEvent::TrackersChanged);
        Ok(TrackerSignIn {
            account,
            token: blob,
        })
    }

    /// A working access token, refreshed when it is about to run out (or `force`).
    fn mal_access(&self, force: bool) -> Result<String, CoreError> {
        self.signed_in(Tracker::MyAnimeList)?;
        let blob = tracker::token(Tracker::MyAnimeList)
            .ok_or_else(|| CoreError::TrackerSignedOut("MyAnimeList".into()))?;
        let token = OAuthToken::parse(&blob)
            .ok_or_else(|| CoreError::TrackerSignedOut("MyAnimeList".into()))?;
        let soon = chrono::Utc::now().timestamp() + 3600;
        if !force && token.expires_at > soon {
            return Ok(token.access);
        }
        // One refresh at a time: MyAnimeList may rotate the refresh token, so a second refresh
        // with the old one would sign the user out.
        static REFRESHING: Mutex<()> = Mutex::new(());
        let _one = REFRESHING.lock().unwrap_or_else(|e| e.into_inner());
        let current = tracker::token(Tracker::MyAnimeList).and_then(|b| OAuthToken::parse(&b));
        if let Some(c) = current.filter(|c| c.access != token.access) {
            return Ok(c.access);
        }
        if token.refresh.is_empty() {
            return Err(CoreError::TrackerSignedOut("MyAnimeList".into()));
        }
        let mut fresh = token_request(&[
            ("client_id", MAL_CLIENT_ID),
            ("grant_type", "refresh_token"),
            ("refresh_token", &token.refresh),
        ])?;
        if fresh.refresh.is_empty() {
            fresh.refresh = token.refresh;
        }
        let blob = fresh.blob();
        tracker::set_token(Tracker::MyAnimeList, Some(blob.clone()));
        self.emit(CoreEvent::TrackerTokenChanged {
            tracker: Tracker::MyAnimeList,
            token: blob,
        });
        Ok(fresh.access)
    }

    /// An authenticated MyAnimeList call; a 401 refreshes the token once and tries again.
    fn mal(&self, method: &str, url: &str, form: &[(String, String)]) -> Result<Value, CoreError> {
        let mut access = self.mal_access(false)?;
        for attempt in 0..2 {
            let (status, v) = mal_call(method, url, Some(&access), form)?;
            if status == 401 && attempt == 0 {
                access = self.mal_access(true)?;
                continue;
            }
            if status == 404 && method == "DELETE" {
                return Ok(Value::Null);
            }
            if !(200..300).contains(&status) {
                return Err(mal_error(status, &v));
            }
            return Ok(v);
        }
        Err(CoreError::TrackerSignedOut("MyAnimeList".into()))
    }

    /// The user's list state for one manga, in the same scale the list pull uses; None when it
    /// isn't on the list. 🌐
    pub(crate) fn mal_state(
        &self,
        manga_id: i64,
    ) -> Result<Option<(TrackerStatus, u32, f64)>, CoreError> {
        let v = self.mal(
            "GET",
            &format!("{MAL_API}/manga/{manga_id}?fields=my_list_status"),
            &[],
        )?;
        Ok(parse_list_status(&v["my_list_status"]))
    }
    /// Decision 25: the list is saved before the first change of the day is sent. Nothing is
    /// sent when the backup fails.
    fn mal_backup(&self) -> Result<(), CoreError> {
        let account = self.signed_in(Tracker::MyAnimeList)?;
        if crate::sync::backed_up_today(Tracker::MyAnimeList, account.user_id) {
            return Ok(());
        }
        let (_, raw) = self.mal_list_raw()?;
        crate::sync::write_backup(self, &account, &raw)?;
        crate::sync::note_backup(Tracker::MyAnimeList, account.user_id);
        Ok(())
    }

    /// The user's whole manga list, parsed, and the raw answer (for backups). 🌐
    pub(crate) fn mal_list_raw(&self) -> Result<(Vec<TrackerEntry>, Value), CoreError> {
        let mut entries = Vec::new();
        let mut url = format!(
            "{MAL_API}/users/@me/mangalist?fields=list_status,num_chapters,alternative_titles,media_type,main_picture,start_date,status&limit=1000&nsfw=true"
        );
        for _ in 0..50 {
            let v = self.mal("GET", &url, &[])?;
            entries.extend(v["data"].as_array().cloned().unwrap_or_default());
            match v["paging"]["next"].as_str() {
                Some(next) if !next.is_empty() => url = next.to_string(),
                _ => break,
            }
        }
        let parsed = entries
            .iter()
            .filter_map(|d| {
                let r = parse_mal_node(&d["node"])?;
                let ls = &d["list_status"];
                let (status, progress, score) = parse_list_status(ls)?;
                let updated = ls["updated_at"]
                    .as_str()
                    .and_then(|t| chrono::DateTime::parse_from_rfc3339(t).ok())
                    .map(|t| t.timestamp())
                    .unwrap_or(0);
                list_entry(r, 0, status, progress, score, updated)
            })
            .collect();
        Ok((parsed, json!({ "data": entries })))
    }

    fn require_manual(&self, tracker: Tracker) -> Result<(), CoreError> {
        if tracker == Tracker::MangaDex {
            Err(CoreError::Tracker("MangaDex isn't offered".into()))
        } else if tracker != self.preferred() {
            Ok(())
        } else {
            Err(CoreError::Tracker(format!(
                "{} is your preferred tracker: it syncs by itself",
                tracker.name()
            )))
        }
    }

    /// Searches any tracker's titles, with the list state of each (manual search, and the
    /// preferred tracker's search when it isn't AniList). 🌐
    pub(crate) fn manual_search_any(
        &self,
        tracker: Tracker,
        query: &str,
    ) -> Result<Vec<ManualSearchResult>, CoreError> {
        match tracker {
            Tracker::AniList => return self.anilist_search_by_hand(query),
            Tracker::Kitsu => return self.kitsu_search(query),
            Tracker::MangaUpdates => return self.mu_search(query),
            Tracker::MangaDex => return self.md_search(query),
            Tracker::MangaBaka => return self.mb_search(query),
            Tracker::MyAnimeList => {}
        }
        // MyAnimeList takes 3 to 64 characters.
        let q: String = query.trim().chars().take(64).collect();
        if q.chars().count() < 3 {
            return Ok(Vec::new());
        }
        let mut url = url::Url::parse(&format!("{MAL_API}/manga")).unwrap();
        url.query_pairs_mut()
            .append_pair("q", &q)
            .append_pair("limit", "15")
            .append_pair("fields", MAL_FIELDS)
            .append_pair("nsfw", "true");
        let v = self.mal("GET", url.as_str(), &[])?;
        Ok(v["data"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|d| parse_mal_node(&d["node"]))
            .collect())
    }

    /// Takes a title off a tracker's list (backs the list up first). 🌐
    pub(crate) fn manual_remove(&self, tracker: Tracker, remote_id: &str) -> Result<(), CoreError> {
        match tracker {
            Tracker::AniList => self.anilist_remove(remote_id),
            Tracker::Kitsu => self.kitsu_remove(remote_id),
            Tracker::MangaUpdates => self.mu_remove(remote_id),
            Tracker::MangaDex => self.md_remove(remote_id),
            Tracker::MangaBaka => self.mb_remove(remote_id),
            Tracker::MyAnimeList => {
                self.mal_backup()?;
                self.mal(
                    "DELETE",
                    &format!("{MAL_API}/manga/{remote_id}/my_list_status"),
                    &[],
                )?;
                Ok(())
            }
        }
    }

    /// Writes status, chapters and score to a manual tracker (backs the list up first).
    pub(crate) fn manual_write(
        &self,
        tracker: Tracker,
        remote_id: &str,
        status: TrackerStatus,
        progress: u32,
        score: f64,
    ) -> Result<(TrackerStatus, u32, f64), CoreError> {
        match tracker {
            Tracker::Kitsu => self.kitsu_save(remote_id, status, progress, score),
            Tracker::MangaUpdates => self.mu_save(remote_id, status, progress, score),
            Tracker::MangaDex => self.md_save(remote_id, status, score),
            Tracker::MangaBaka => self.mb_save(remote_id, status, progress, score),
            Tracker::AniList => self.anilist_save(remote_id, status, progress, score),
            Tracker::MyAnimeList => self.mal_save(remote_id, status, progress, score),
        }
    }

    fn mal_save(
        &self,
        remote_id: &str,
        status: TrackerStatus,
        progress: u32,
        score: f64,
    ) -> Result<(TrackerStatus, u32, f64), CoreError> {
        self.mal_backup()?;
        let (s, rereading) = to_mal(status);
        let v = self.mal(
            "PATCH",
            &format!("{MAL_API}/manga/{remote_id}/my_list_status"),
            &form(&[
                ("status", s),
                ("is_rereading", if rereading { "true" } else { "false" }),
                ("num_chapters_read", &progress.to_string()),
                (
                    "score",
                    &(score.round().clamp(0.0, 10.0) as u32).to_string(),
                ),
            ]),
        )?;
        Ok(parse_list_status(&v).unwrap_or((status, progress, score)))
    }
}

// ---- exported API --------------------------------------------------------------------------

#[uniffi::export]
impl Core {
    /// The trackers edited by hand, as this title sees them (M6): connected or not, the entry
    /// if tracked, and how far behind Comicly it is. No network.
    pub fn manual_trackers(&self, title_id: i64) -> Result<Vec<ManualTracker>, CoreError> {
        let db = self.db.lock().unwrap();
        let local = crate::sync::local_progress(&db, title_id)?.unwrap_or(0);
        let mut out = Vec::new();
        for t in crate::preferred::manual_trackers(crate::preferred::preferred(&db)) {
            let account = tracker::load_account(&db, t)?;
            let connected = account.is_some() && tracker::token(t).is_some();
            let entry = load_entry(&db, t, title_id)?;
            let has_progress = t != Tracker::MangaDex;
            let behind = entry
                .as_ref()
                .filter(|_| has_progress)
                .map(|e| local.saturating_sub(e.progress))
                .unwrap_or(0);
            out.push(ManualTracker {
                tracker: t,
                connected,
                account_name: account.map(|a| a.name),
                entry,
                local_progress: local,
                behind,
                score_max: score_max(t),
                has_progress,
            });
        }
        Ok(out)
    }

    /// Searches a manual tracker (M8). 🌐
    pub fn manual_search(
        &self,
        tracker: Tracker,
        query: String,
    ) -> Result<Vec<ManualSearchResult>, CoreError> {
        self.require_manual(tracker)?;
        self.manual_search_any(tracker, &query)
    }

    /// Tracks a title on a manual tracker. When it is on the list already, it is linked as it
    /// is (nothing sent). Otherwise it is added with `status` (default: Reading when something
    /// was read, else Plan to Read) and the chapters read in Comicly. 🌐
    pub fn manual_track(
        &self,
        title_id: i64,
        tracker: Tracker,
        result: ManualSearchResult,
        status: Option<TrackerStatus>,
    ) -> Result<ManualEntry, CoreError> {
        self.require_manual(tracker)?;
        let local = crate::sync::local_progress(&self.db.lock().unwrap(), title_id)?.unwrap_or(0);
        let (status, progress, score) = match result.list_status {
            Some(s) => (s, result.list_progress, result.list_score),
            None => {
                let status = status.unwrap_or(if local > 0 {
                    TrackerStatus::Reading
                } else {
                    TrackerStatus::Planning
                });
                self.manual_write(tracker, &result.remote_id, status, local, 0.0)?
            }
        };
        let entry = ManualEntry {
            remote_id: result.remote_id,
            title: result.title,
            cover_url: result.cover_url,
            status,
            progress,
            score,
            chapters: result.chapters,
            updated_at: chrono::Utc::now().timestamp(),
        };
        store_entry(&self.db.lock().unwrap(), tracker, title_id, &entry)?;
        self.emit(CoreEvent::TrackersChanged);
        Ok(entry)
    }

    /// Saves status, chapters and score to a manual tracker (M7: sent only now). 🌐
    pub fn manual_save(
        &self,
        title_id: i64,
        tracker: Tracker,
        status: TrackerStatus,
        progress: u32,
        score: f64,
    ) -> Result<ManualEntry, CoreError> {
        self.require_manual(tracker)?;
        let mut entry = load_entry(&self.db.lock().unwrap(), tracker, title_id)?
            .ok_or_else(|| CoreError::Tracker(format!("not tracked on {}", tracker.name())))?;
        let (s, p, sc) = self.manual_write(tracker, &entry.remote_id, status, progress, score)?;
        entry.status = s;
        entry.progress = p;
        entry.score = sc;
        entry.updated_at = chrono::Utc::now().timestamp();
        store_entry(&self.db.lock().unwrap(), tracker, title_id, &entry)?;
        self.emit(CoreEvent::TrackersChanged);
        Ok(entry)
    }

    /// Reads the entry back from the tracker (the sheet does this when it opens). None, and the
    /// link is dropped, when it isn't on the list anymore. 🌐
    pub fn manual_refresh(
        &self,
        title_id: i64,
        tracker: Tracker,
    ) -> Result<Option<ManualEntry>, CoreError> {
        self.require_manual(tracker)?;
        let Some(mut entry) = load_entry(&self.db.lock().unwrap(), tracker, title_id)? else {
            return Ok(None);
        };
        if tracker == Tracker::MangaUpdates {
            let found = self.mu_entry(&entry.remote_id)?;
            let chapters = if found.is_some() {
                self.mu_chapters(&entry.remote_id)
            } else {
                0
            };
            let db = self.db.lock().unwrap();
            return match found {
                Some((s, p, sc)) => {
                    entry.status = s;
                    entry.progress = p;
                    entry.score = sc;
                    if chapters > 0 {
                        entry.chapters = chapters;
                    }
                    entry.updated_at = chrono::Utc::now().timestamp();
                    store_entry(&db, tracker, title_id, &entry)?;
                    Ok(Some(entry))
                }
                None => {
                    db.conn.execute(
                        "DELETE FROM manual_track WHERE tracker = ?1 AND title_id = ?2",
                        params![tracker.key(), title_id],
                    )?;
                    Ok(None)
                }
            };
        }
        if tracker == Tracker::AniList {
            let found = self.anilist_entry(&entry.remote_id)?;
            let db = self.db.lock().unwrap();
            return match found {
                Some(((s, p, sc), chapters, _)) => {
                    entry.status = s;
                    entry.progress = p;
                    entry.score = sc;
                    entry.chapters = chapters;
                    entry.updated_at = chrono::Utc::now().timestamp();
                    store_entry(&db, tracker, title_id, &entry)?;
                    Ok(Some(entry))
                }
                None => {
                    db.conn.execute(
                        "DELETE FROM manual_track WHERE tracker = ?1 AND title_id = ?2",
                        params![tracker.key(), title_id],
                    )?;
                    Ok(None)
                }
            };
        }
        if tracker == Tracker::MangaDex || tracker == Tracker::MangaBaka {
            let found = if tracker == Tracker::MangaDex {
                self.md_entry(&entry.remote_id)?
            } else {
                self.mb_entry(&entry.remote_id)?
            };
            let db = self.db.lock().unwrap();
            return match found {
                Some(((s, p, sc), chapters)) => {
                    entry.status = s;
                    entry.progress = p;
                    entry.score = sc;
                    entry.chapters = chapters;
                    entry.updated_at = chrono::Utc::now().timestamp();
                    store_entry(&db, tracker, title_id, &entry)?;
                    Ok(Some(entry))
                }
                None => {
                    db.conn.execute(
                        "DELETE FROM manual_track WHERE tracker = ?1 AND title_id = ?2",
                        params![tracker.key(), title_id],
                    )?;
                    Ok(None)
                }
            };
        }
        if tracker == Tracker::Kitsu {
            let found = self.kitsu_entry(&entry.remote_id)?;
            let db = self.db.lock().unwrap();
            return match found {
                Some((_, (s, p, sc), chapters)) => {
                    entry.status = s;
                    entry.progress = p;
                    entry.score = sc;
                    entry.chapters = chapters;
                    entry.updated_at = chrono::Utc::now().timestamp();
                    store_entry(&db, tracker, title_id, &entry)?;
                    Ok(Some(entry))
                }
                None => {
                    db.conn.execute(
                        "DELETE FROM manual_track WHERE tracker = ?1 AND title_id = ?2",
                        params![tracker.key(), title_id],
                    )?;
                    Ok(None)
                }
            };
        }
        let v = self.mal(
            "GET",
            &format!(
                "{MAL_API}/manga/{}?fields=my_list_status,num_chapters",
                entry.remote_id
            ),
            &[],
        )?;
        let db = self.db.lock().unwrap();
        match parse_list_status(&v["my_list_status"]) {
            Some((s, p, sc)) => {
                entry.status = s;
                entry.progress = p;
                entry.score = sc;
                entry.chapters = v["num_chapters"].as_u64().unwrap_or(0) as u32;
                entry.updated_at = chrono::Utc::now().timestamp();
                store_entry(&db, tracker, title_id, &entry)?;
                Ok(Some(entry))
            }
            None => {
                db.conn.execute(
                    "DELETE FROM manual_track WHERE tracker = ?1 AND title_id = ?2",
                    params![tracker.key(), title_id],
                )?;
                Ok(None)
            }
        }
    }

    /// Stops tracking a title on a manual tracker; with `remove_from_list` it is also taken
    /// off the list there. 🌐 (only when removing)
    pub fn manual_stop(
        &self,
        title_id: i64,
        tracker: Tracker,
        remove_from_list: bool,
    ) -> Result<(), CoreError> {
        self.require_manual(tracker)?;
        let entry = load_entry(&self.db.lock().unwrap(), tracker, title_id)?;
        if let (true, Some(e)) = (remove_from_list, &entry) {
            self.manual_remove(tracker, &e.remote_id)?;
        }
        self.db.lock().unwrap().conn.execute(
            "DELETE FROM manual_track WHERE tracker = ?1 AND title_id = ?2",
            params![tracker.key(), title_id],
        )?;
        self.emit(CoreEvent::TrackersChanged);
        Ok(())
    }

    /// Whether a URL the sign-in web view is about to open is the tracker's redirect (it then
    /// stops there and passes the URL to `tracker_sign_in`).
    pub fn tracker_is_redirect(&self, tracker: Tracker, url: String) -> bool {
        match tracker {
            Tracker::AniList => url
                .to_ascii_lowercase()
                .starts_with(tracker::ANILIST_REDIRECT_URI),
            Tracker::MyAnimeList => mal_is_redirect(&url),
            Tracker::MangaBaka => crate::mangabaka::is_redirect(&url),
            Tracker::Kitsu | Tracker::MangaUpdates | Tracker::MangaDex => false,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;

    #[test]
    fn reads_code_and_state() {
        let (c, s) = code_from_redirect("comicly://auth/mal?code=abc123&state=xyz").unwrap();
        assert_eq!((c.as_str(), s.as_deref()), ("abc123", Some("xyz")));
        let (c, _) =
            code_from_redirect("http://localhost/comicly/auth/mal?code=q%2Bw&state=1").unwrap();
        assert_eq!(c, "q+w");
        assert!(code_from_redirect("comicly://auth/mal?error=access_denied").is_err());
        assert!(code_from_redirect("comicly://auth/mal").is_err());
        assert!(mal_is_redirect("COMICLY://auth/mal?code=1"));
        assert!(mal_is_redirect("http://localhost/comicly/auth/mal?code=1"));
        assert!(!mal_is_redirect("https://myanimelist.net/login"));
    }

    #[test]
    fn sign_in_url_uses_plain_pkce() {
        let _guard = crate::sync::tests::TRACKER_TESTS
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let url = mal_sign_in_url().unwrap();
        let (verifier, state) = pending().lock().unwrap().clone().unwrap();
        assert_eq!(verifier.len(), 64);
        assert!(url.contains(&format!("code_challenge={verifier}")));
        assert!(url.contains("code_challenge_method=plain"));
        assert!(url.contains(&format!("state={state}")));
        assert!(!url.contains("redirect_uri"));
    }

    #[test]
    fn maps_statuses_and_search_results() {
        assert_eq!(
            mal_status("completed", true),
            Some(TrackerStatus::Rereading)
        );
        assert_eq!(to_mal(TrackerStatus::Rereading), ("completed", true));
        assert_eq!(
            mal_status("plan_to_read", false),
            Some(TrackerStatus::Planning)
        );
        let n = json!({ "id": 2, "title": "Berserk",
            "alternative_titles": { "en": "Berserk", "ja": "ベルセルク", "synonyms": ["Berserk: The Prototype"] },
            "main_picture": { "medium": "m.jpg", "large": "l.jpg" }, "media_type": "manga",
            "num_chapters": 0, "start_date": "1989-08-25", "status": "currently_publishing",
            "my_list_status": { "status": "reading", "num_chapters_read": 300, "score": 9, "is_rereading": false } });
        let r = parse_mal_node(&n).unwrap();
        assert_eq!(r.remote_id, "2");
        assert_eq!(r.alt_titles, vec!["ベルセルク", "Berserk: The Prototype"]);
        assert_eq!(r.cover_url.as_deref(), Some("l.jpg"));
        assert_eq!((r.format.as_str(), r.year), ("MANGA", Some(1989)));
        assert_eq!(
            (r.list_status, r.list_progress, r.list_score),
            (Some(TrackerStatus::Reading), 300, 9.0)
        );
    }

    /// Signs in through a fake MyAnimeList, tracks a title, saves, refreshes the token on a
    /// 401, and stops tracking.
    #[test]
    fn tracks_saves_and_refreshes_on_mal() {
        let _guard = crate::sync::tests::TRACKER_TESTS
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let core = Core::in_memory().unwrap();
        let main = || crate::source::demo::MAIN_ID.to_string();
        core.manga_with_chapters(main(), "demo-1".into()).unwrap();
        let title_id = core
            .add_to_library(main(), "demo-1".into(), vec![])
            .unwrap();
        let read = |n: u32| {
            let ch = crate::Chapter {
                key: format!("demo-1-{n}"),
                title: None,
                number: Some(n as f32),
                volume: None,
                date_uploaded: None,
                scanlators: vec![],
                lang: None,
                url: None,
                thumbnail: None,
                locked: false,
            };
            core.record_progress(main(), "demo-1".into(), ch, 9, 10)
                .unwrap();
        };
        read(1);
        read(2);

        let calls: Arc<Mutex<Vec<String>>> = Arc::default();
        let expired = Arc::new(Mutex::new(false));
        {
            let calls = calls.clone();
            let expired = expired.clone();
            *fake_mal().lock().unwrap() = Some(Box::new(move |method, url, form| {
                let f: std::collections::HashMap<_, _> = form.iter().cloned().collect();
                calls.lock().unwrap().push(format!(
                    "{method} {}",
                    url.split('?').next().unwrap().replace(MAL_API, "")
                ));
                if url.ends_with("/token") {
                    let refresh = f.get("grant_type").map(String::as_str) == Some("refresh_token");
                    if refresh {
                        *expired.lock().unwrap() = false;
                    }
                    return (
                        200,
                        json!({ "access_token": if refresh { "a2" } else { "a1" },
                        "refresh_token": "r1", "expires_in": 2678400 }),
                    );
                }
                if *expired.lock().unwrap() {
                    return (401, json!({ "error": "invalid_token" }));
                }
                if url.contains("/users/@me/mangalist") {
                    return (
                        200,
                        json!({ "data": [{ "node": { "id": 9 } }], "paging": {} }),
                    );
                }
                if url.contains("/users/@me") {
                    return (200, json!({ "id": 7, "name": "ntx" }));
                }
                if method == "PATCH" {
                    return (
                        200,
                        json!({ "status": f["status"], "num_chapters_read": f["num_chapters_read"].parse::<u32>().unwrap(),
                        "score": f["score"].parse::<u32>().unwrap(), "is_rereading": f["is_rereading"] == "true" }),
                    );
                }
                if method == "DELETE" {
                    return (200, Value::Null);
                }
                if url.contains("/manga?") {
                    return (
                        200,
                        json!({ "data": [{ "node": { "id": 2, "title": "Berserk", "num_chapters": 0 } }] }),
                    );
                }
                (404, json!({ "error": "not_found" }))
            }));
        }

        let url = core.tracker_sign_in_url(Tracker::MyAnimeList).unwrap();
        let state = url.split("state=").nth(1).unwrap().to_string();
        let signed = core
            .tracker_sign_in(
                Tracker::MyAnimeList,
                format!("comicly://auth/mal?code=c0&state={state}"),
            )
            .unwrap();
        assert_eq!(signed.account.name, "ntx");
        assert_eq!(OAuthToken::parse(&signed.token).unwrap().access, "a1");
        // The preferred tracker's calls stay AniList's.
        assert!(core.tracker_sync(Tracker::MyAnimeList, true).is_err());

        let found = core
            .manual_search(Tracker::MyAnimeList, "Berserk".into())
            .unwrap();
        assert_eq!(found.len(), 1);
        let entry = core
            .manual_track(title_id, Tracker::MyAnimeList, found[0].clone(), None)
            .unwrap();
        assert_eq!((entry.status, entry.progress), (TrackerStatus::Reading, 2));

        read(3);
        let t = &core.manual_trackers(title_id).unwrap()[0];
        assert!(t.connected);
        assert_eq!((t.local_progress, t.behind, t.score_max), (3, 1, 10));

        // The access token stops working: the save refreshes it and tries again.
        *expired.lock().unwrap() = true;
        let saved = core
            .manual_save(
                title_id,
                Tracker::MyAnimeList,
                TrackerStatus::Rereading,
                3,
                8.6,
            )
            .unwrap();
        assert_eq!(
            (saved.status, saved.progress, saved.score),
            (TrackerStatus::Rereading, 3, 9.0)
        );
        assert_eq!(
            OAuthToken::parse(&tracker::token(Tracker::MyAnimeList).unwrap())
                .unwrap()
                .access,
            "a2"
        );

        core.manual_stop(title_id, Tracker::MyAnimeList, true)
            .unwrap();
        assert!(core.manual_trackers(title_id).unwrap()[0].entry.is_none());
        let calls = calls.lock().unwrap().clone();
        assert!(calls.contains(&"DELETE /manga/2/my_list_status".to_string()));
        // The list was backed up once, before the first change.
        assert_eq!(calls.iter().filter(|c| c.contains("mangalist")).count(), 1);
        assert!(
            calls.iter().position(|c| c.contains("mangalist"))
                < calls.iter().position(|c| c.starts_with("PATCH"))
        );
        assert_eq!(calls.iter().filter(|c| c.ends_with("/token")).count(), 2);

        core.tracker_sign_out(Tracker::MyAnimeList).unwrap();
        assert!(!core.manual_trackers(title_id).unwrap()[0].connected);
        *fake_mal().lock().unwrap() = None;
    }
}
