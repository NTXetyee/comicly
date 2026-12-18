//! M3 trackers, slice 1: AniList sign-in, the signed-in account and a read-only list pull.
//!
//! Tokens never touch the database: the platform keeps them in its secure store (Keychain,
//! Keystore, PasswordVault) and hands them to the core at start with `tracker_use_token`. The
//! core keeps them in memory only. The account's public part (user id, name, avatar) is stored so
//! Settings can show it offline.
//!
//! Writing to the tracker (the sync queue) lives in `sync.rs`.

use crate::{http, Core, CoreError};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

/// Trackers Comicly can sign in to. Decision 25: AniList first, the others later.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum Tracker {
    AniList,
    /// Edited by hand (slice 5, `manual.rs`).
    MyAnimeList,
    /// Edited by hand; signs in with email/username and password (`kitsu.rs`).
    Kitsu,
    /// Edited by hand; signs in with username and password (`mangaupdates.rs`).
    MangaUpdates,
    /// Edited by hand; signs in through the user's own API client (`mangadex.rs`).
    MangaDex,
    /// Edited by hand; OAuth with PKCE like MyAnimeList (`mangabaka.rs`).
    MangaBaka,
}

impl Tracker {
    pub(crate) fn key(self) -> &'static str {
        match self {
            Tracker::AniList => "anilist",
            Tracker::MyAnimeList => "myanimelist",
            Tracker::Kitsu => "kitsu",
            Tracker::MangaUpdates => "mangaupdates",
            Tracker::MangaDex => "mangadex",
            Tracker::MangaBaka => "mangabaka",
        }
    }

    pub(crate) fn from_key(key: &str) -> Option<Self> {
        match key {
            "anilist" => Some(Tracker::AniList),
            "myanimelist" => Some(Tracker::MyAnimeList),
            "kitsu" => Some(Tracker::Kitsu),
            "mangaupdates" => Some(Tracker::MangaUpdates),
            "mangadex" => Some(Tracker::MangaDex),
            "mangabaka" => Some(Tracker::MangaBaka),
            _ => None,
        }
    }

    /// Signs in with a password in a Comicly dialog (`tracker_sign_in_password`), not a web page.
    pub(crate) fn signs_in_with_password(self) -> bool {
        matches!(
            self,
            Tracker::Kitsu | Tracker::MangaUpdates | Tracker::MangaDex
        )
    }

    pub(crate) fn name(self) -> &'static str {
        match self {
            Tracker::AniList => "AniList",
            Tracker::MyAnimeList => "MyAnimeList",
            Tracker::Kitsu => "Kitsu",
            Tracker::MangaUpdates => "MangaUpdates",
            Tracker::MangaDex => "MangaDex",
            Tracker::MangaBaka => "MangaBaka",
        }
    }
}

/// The signed-in account (public data only).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TrackerAccount {
    pub tracker: Tracker,
    pub user_id: i64,
    pub name: String,
    pub avatar_url: Option<String>,
    /// Unix seconds when the token stops working (AniList: a year after sign-in), if known.
    pub expires_at: Option<i64>,
}

/// What `tracker_sign_in` gives back: the account, and the token for the platform's secure store.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TrackerSignIn {
    pub account: TrackerAccount,
    pub token: String,
}

/// List status on the tracker, in Comicly's terms (design 3.3).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum TrackerStatus {
    Reading,
    Planning,
    Completed,
    OnHold,
    Dropped,
    Rereading,
}

impl TrackerStatus {
    pub(crate) fn from_anilist(s: &str) -> Option<Self> {
        Some(match s {
            "CURRENT" => TrackerStatus::Reading,
            "PLANNING" => TrackerStatus::Planning,
            "COMPLETED" => TrackerStatus::Completed,
            "PAUSED" => TrackerStatus::OnHold,
            "DROPPED" => TrackerStatus::Dropped,
            "REPEATING" => TrackerStatus::Rereading,
            _ => return None,
        })
    }

    pub(crate) fn to_anilist(self) -> &'static str {
        match self {
            TrackerStatus::Reading => "CURRENT",
            TrackerStatus::Planning => "PLANNING",
            TrackerStatus::Completed => "COMPLETED",
            TrackerStatus::OnHold => "PAUSED",
            TrackerStatus::Dropped => "DROPPED",
            TrackerStatus::Rereading => "REPEATING",
        }
    }

    pub(crate) fn from_folder_key(key: &str) -> Option<Self> {
        Some(match key {
            "reading" => TrackerStatus::Reading,
            "planning" => TrackerStatus::Planning,
            "completed" => TrackerStatus::Completed,
            "on_hold" => TrackerStatus::OnHold,
            "dropped" => TrackerStatus::Dropped,
            "rereading" => TrackerStatus::Rereading,
            _ => return None,
        })
    }

    /// The tracker folder's `status_key` (Folder.status_key).
    pub fn folder_key(self) -> &'static str {
        match self {
            TrackerStatus::Reading => "reading",
            TrackerStatus::Planning => "planning",
            TrackerStatus::Completed => "completed",
            TrackerStatus::OnHold => "on_hold",
            TrackerStatus::Dropped => "dropped",
            TrackerStatus::Rereading => "rereading",
        }
    }
}

/// One title on the user's tracker list.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TrackerEntry {
    /// The tracker's id for the title (AniList media id).
    pub media_id: i64,
    /// The tracker's id for this list entry (AniList MediaList id; deleting needs it).
    pub entry_id: i64,
    pub title: String,
    /// Other names (romaji, English, native, synonyms) for matching.
    pub alt_titles: Vec<String>,
    pub cover_url: Option<String>,
    pub status: TrackerStatus,
    /// The status in AniList's words (CURRENT, PLANNING…), whichever tracker the list is on.
    pub remote_status: String,
    pub progress: u32,
    pub progress_volumes: u32,
    /// Score in the user's own format, as AniList reports it.
    pub score: f64,
    /// Chapters the title has (0 when unknown or ongoing).
    pub chapters: u32,
    /// AniList's format: MANGA, NOVEL or ONE_SHOT (empty when unknown).
    pub format: String,
    /// Unix seconds of the entry's last change on the tracker.
    pub updated_at: i64,
}

/// AniList's public client for Comicly (registered by the owner, redirect `comicly://auth/anilist`).
/// The implicit grant needs no secret, so the id isn't one; every user signs in through it.
/// COMICLY_ANILIST_CLIENT_ID at build time overrides it (forks, test clients).
const ANILIST_CLIENT_ID: &str = match option_env!("COMICLY_ANILIST_CLIENT_ID") {
    Some(id) => id,
    None => "60281",
};
/// Registered as the client's redirect URL. The apps catch it in their sign-in web view (Windows)
/// or as their URL scheme (iOS, Android).
pub const ANILIST_REDIRECT_URI: &str = "comicly://auth/anilist";
const ANILIST_GRAPHQL: &str = "https://graphql.anilist.co";

fn tokens() -> &'static Mutex<HashMap<Tracker, String>> {
    static T: OnceLock<Mutex<HashMap<Tracker, String>>> = OnceLock::new();
    T.get_or_init(|| Mutex::new(HashMap::new()))
}

pub(crate) fn token(tracker: Tracker) -> Option<String> {
    tokens().lock().unwrap().get(&tracker).cloned()
}

pub(crate) fn set_token(tracker: Tracker, token: Option<String>) {
    let mut t = tokens().lock().unwrap();
    match token {
        Some(v) => t.insert(tracker, v),
        None => t.remove(&tracker),
    };
}

pub(crate) fn sign_in_url(tracker: Tracker) -> Result<String, CoreError> {
    match tracker {
        Tracker::AniList => {
            let id = ANILIST_CLIENT_ID;
            if id.is_empty() {
                return Err(CoreError::Tracker(
                    "AniList sign-in isn't set up in this build".into(),
                ));
            }
            Ok(format!(
                "https://anilist.co/api/v2/oauth/authorize?client_id={id}&response_type=token"
            ))
        }
        Tracker::MyAnimeList => crate::manual::mal_sign_in_url(),
        Tracker::MangaBaka => crate::mangabaka::sign_in_url(),
        Tracker::Kitsu | Tracker::MangaUpdates | Tracker::MangaDex => {
            Err(CoreError::Tracker(format!(
                "{} signs in with a password (tracker_sign_in_password)",
                tracker.name()
            )))
        }
    }
}

/// Reads the token from the redirect the sign-in page ended on
/// (`comicly://auth/anilist#access_token=…&token_type=Bearer&expires_in=31536000`).
/// A bare token (pasted from AniList's pin page) works too.
pub(crate) fn token_from_redirect(callback: &str) -> Result<(String, Option<i64>), CoreError> {
    let callback = callback.trim();
    let Some((_, fragment)) = callback.split_once('#') else {
        if !callback.is_empty() && !callback.contains(['/', ':', '?', '&', ' ']) {
            return Ok((callback.to_string(), None));
        }
        return Err(CoreError::Tracker(
            "the sign-in didn't return a token".into(),
        ));
    };
    let mut token = None;
    let mut expires_in = None;
    for pair in fragment.split('&') {
        let (k, v) = pair.split_once('=').unwrap_or((pair, ""));
        let v = url::form_urlencoded::parse(format!("v={v}").as_bytes())
            .next()
            .map(|(_, v)| v.into_owned())
            .unwrap_or_default();
        match k {
            "access_token" if !v.is_empty() => token = Some(v),
            "expires_in" => expires_in = v.parse::<i64>().ok(),
            "error" => {
                return Err(CoreError::Tracker(format!(
                    "AniList refused the sign-in ({v})"
                )));
            }
            _ => {}
        }
    }
    let token =
        token.ok_or_else(|| CoreError::Tracker("the sign-in didn't return a token".into()))?;
    Ok((
        token,
        expires_in.map(|s| chrono::Utc::now().timestamp() + s),
    ))
}

/// Tests answer GraphQL calls here instead of AniList: (query, variables) -> response body.
#[cfg(test)]
pub(crate) type FakeAniList = Box<dyn Fn(&str, &Value) -> Value + Send>;
#[cfg(test)]
pub(crate) fn fake() -> &'static Mutex<Option<FakeAniList>> {
    static F: OnceLock<Mutex<Option<FakeAniList>>> = OnceLock::new();
    F.get_or_init(|| Mutex::new(None))
}

/// A GraphQL call. Waits out a 429 once (Retry-After, at most a minute), as AniList asks.
pub(crate) fn graphql(
    token: Option<&str>,
    query: &str,
    variables: Value,
) -> Result<Value, CoreError> {
    #[cfg(test)]
    {
        let _ = token;
        let f = fake().lock().unwrap();
        let f = f
            .as_ref()
            .expect("tests must not reach AniList: set tracker::fake()");
        return parse_response(200, f(query, &variables));
    }
    #[allow(unreachable_code)]
    let body = json!({ "query": query, "variables": variables });
    for attempt in 0..2 {
        let mut req = http::client()
            .post(ANILIST_GRAPHQL)
            .header(reqwest::header::USER_AGENT, http::APP_USER_AGENT)
            .header(reqwest::header::ACCEPT, "application/json")
            .header(reqwest::header::CONTENT_TYPE, "application/json")
            .body(body.to_string());
        if let Some(t) = token {
            req = req.bearer_auth(t);
        }
        let resp = req.send().map_err(http::net_err)?;
        let status = resp.status().as_u16();
        if status == 429 && attempt == 0 {
            let wait = resp
                .headers()
                .get("retry-after")
                .and_then(|v| v.to_str().ok())
                .and_then(|v| v.parse::<u64>().ok())
                .unwrap_or(30)
                .min(60);
            std::thread::sleep(Duration::from_secs(wait));
            continue;
        }
        let bytes = resp.bytes().map_err(http::net_err)?;
        let value: Value = serde_json::from_slice(&bytes)
            .map_err(|e| CoreError::Tracker(format!("AniList sent an unreadable answer ({e})")))?;
        return parse_response(status, value);
    }
    Err(CoreError::Tracker(
        "AniList is busy; try again in a minute".into(),
    ))
}

fn parse_response(status: u16, value: Value) -> Result<Value, CoreError> {
    if let Some(err) = value["errors"].as_array().and_then(|e| e.first()) {
        let message = err["message"].as_str().unwrap_or("unknown error");
        let code = err["status"].as_u64().unwrap_or(status as u64);
        return Err(
            if code == 401 || message.eq_ignore_ascii_case("invalid token") {
                CoreError::TrackerSignedOut("AniList".into())
            } else {
                CoreError::Tracker(format!("AniList: {message}"))
            },
        );
    }
    if !(200..300).contains(&status) {
        return Err(if status == 401 {
            CoreError::TrackerSignedOut("AniList".into())
        } else {
            CoreError::Tracker(format!("AniList answered HTTP {status}"))
        });
    }
    Ok(value["data"].clone())
}

const VIEWER: &str = "query { Viewer { id name avatar { medium } } }";

pub(crate) fn viewer(
    tracker: Tracker,
    token: &str,
    expires_at: Option<i64>,
) -> Result<TrackerAccount, CoreError> {
    let data = graphql(Some(token), VIEWER, json!({}))?;
    parse_viewer(tracker, &data, expires_at)
}

fn parse_viewer(
    tracker: Tracker,
    data: &Value,
    expires_at: Option<i64>,
) -> Result<TrackerAccount, CoreError> {
    let v = &data["Viewer"];
    Ok(TrackerAccount {
        tracker,
        user_id: v["id"]
            .as_i64()
            .ok_or_else(|| CoreError::Tracker("AniList didn't say who signed in".into()))?,
        name: v["name"].as_str().unwrap_or_default().to_string(),
        avatar_url: v["avatar"]["medium"].as_str().map(str::to_string),
        expires_at,
    })
}

// Everything a list entry holds, so the backup can restore it (dates, notes, rereads, privacy,
// custom lists), plus what sync and matching need.
pub(crate) const LIST: &str = r#"query ($userId: Int) {
  MediaListCollection(userId: $userId, type: MANGA) {
    lists { name isCustomList entries {
      id status progress progressVolumes score updatedAt repeat priority private notes
      hiddenFromStatusLists customLists
      startedAt { year month day } completedAt { year month day }
      media { id chapters volumes format synonyms coverImage { large }
        title { userPreferred romaji english native } }
    } }
  }
}"#;

/// The user's whole manga list, parsed, and the raw answer (for backups). One call (AniList
/// returns every list in it).
pub(crate) fn list_raw(account: &TrackerAccount) -> Result<(Vec<TrackerEntry>, Value), CoreError> {
    let token = token(account.tracker)
        .ok_or_else(|| CoreError::TrackerSignedOut(account.tracker.name().into()))?;
    let data = graphql(Some(&token), LIST, json!({ "userId": account.user_id }))?;
    Ok((parse_list(&data), data))
}

fn parse_list(data: &Value) -> Vec<TrackerEntry> {
    let mut out = Vec::new();
    let mut seen = std::collections::HashSet::new();
    let lists = data["MediaListCollection"]["lists"]
        .as_array()
        .cloned()
        .unwrap_or_default();
    for list in lists {
        for e in list["entries"].as_array().cloned().unwrap_or_default() {
            let m = &e["media"];
            let Some(media_id) = m["id"].as_i64() else {
                continue;
            };
            // A title in a custom list shows up once per list; keep the first.
            if !seen.insert(media_id) {
                continue;
            }
            let remote_status = e["status"].as_str().unwrap_or_default().to_string();
            let Some(status) = TrackerStatus::from_anilist(&remote_status) else {
                continue;
            };
            let t = &m["title"];
            let title = ["userPreferred", "romaji", "english", "native"]
                .iter()
                .find_map(|k| t[*k].as_str().filter(|s| !s.is_empty()))
                .unwrap_or_default()
                .to_string();
            let mut alt_titles: Vec<String> = ["romaji", "english", "native"]
                .iter()
                .filter_map(|k| t[*k].as_str())
                .chain(
                    m["synonyms"]
                        .as_array()
                        .into_iter()
                        .flatten()
                        .filter_map(Value::as_str),
                )
                .filter(|s| !s.is_empty() && *s != title)
                .map(str::to_string)
                .collect();
            alt_titles.dedup();
            out.push(TrackerEntry {
                media_id,
                entry_id: e["id"].as_i64().unwrap_or(0),
                title,
                alt_titles,
                cover_url: m["coverImage"]["large"].as_str().map(str::to_string),
                status,
                remote_status,
                progress: e["progress"].as_u64().unwrap_or(0) as u32,
                progress_volumes: e["progressVolumes"].as_u64().unwrap_or(0) as u32,
                score: e["score"].as_f64().unwrap_or(0.0),
                chapters: m["chapters"].as_u64().unwrap_or(0) as u32,
                format: m["format"].as_str().unwrap_or_default().to_string(),
                updated_at: e["updatedAt"].as_i64().unwrap_or(0),
            });
        }
    }
    out
}

/// The list as JSON, for a backup file the user keeps (taken before anything pushes). Holds
/// AniList's own answer unchanged, so every field of every entry is in it.
pub(crate) fn export_json(account: &TrackerAccount, raw: &Value) -> String {
    serde_json::to_string_pretty(&json!({
        "tracker": account.tracker.key(),
        "user": account.name,
        "user_id": account.user_id,
        "exported_at": chrono::Utc::now().timestamp(),
        "list": raw,
    }))
    .unwrap_or_default()
}

// ---- exported API --------------------------------------------------------------------------

#[uniffi::export]
impl Core {
    /// The page to open for signing in (in a web view that stops at `tracker_redirect_uri`).
    pub fn tracker_sign_in_url(&self, tracker: Tracker) -> Result<String, CoreError> {
        sign_in_url(tracker)
    }

    /// Where the sign-in page sends the user back to, with the token in the fragment.
    pub fn tracker_redirect_uri(&self, tracker: Tracker) -> String {
        match tracker {
            Tracker::AniList => ANILIST_REDIRECT_URI.to_string(),
            Tracker::MyAnimeList => crate::manual::MAL_REDIRECT_URI.to_string(),
            Tracker::MangaBaka => crate::mangabaka::REDIRECT_URI.to_string(),
            Tracker::Kitsu | Tracker::MangaUpdates | Tracker::MangaDex => String::new(),
        }
    }

    /// Finishes a sign-in from the URL the sign-in page redirected to (or a pasted token).
    /// Checks the token with the tracker, stores the account's public part and returns the
    /// token for the platform's secure store. 🌐
    pub fn tracker_sign_in(
        &self,
        tracker: Tracker,
        callback_url: String,
    ) -> Result<TrackerSignIn, CoreError> {
        if tracker == Tracker::MangaBaka {
            return self.mb_sign_in(&callback_url);
        }
        if tracker == Tracker::MyAnimeList {
            return self.mal_sign_in(&callback_url);
        }
        if tracker.signs_in_with_password() {
            return Err(CoreError::Tracker(format!(
                "{} signs in with a password",
                tracker.name()
            )));
        }
        let (token, expires_at) = token_from_redirect(&callback_url)?;
        let account = viewer(tracker, &token, expires_at)?;
        set_token(tracker, Some(token.clone()));
        {
            let db = self.db.lock().unwrap();
            crate::sync::switch_account(&db, tracker, account.user_id)?;
            save_account(&db, Some(&account), tracker)?;
        }
        self.emit(crate::CoreEvent::TrackersChanged);
        Ok(TrackerSignIn { account, token })
    }

    /// Gives the core the token from the platform's secure store (at every start). Kept in
    /// memory only. No network: a bad token shows up as `TrackerSignedOut` on the next call.
    pub fn tracker_use_token(&self, tracker: Tracker, token: String) {
        set_token(tracker, Some(token).filter(|t| !t.trim().is_empty()));
    }

    /// Forgets the account and its token here. The list on the tracker is untouched; the
    /// platform deletes the token from its secure store.
    pub fn tracker_sign_out(&self, tracker: Tracker) -> Result<(), CoreError> {
        set_token(tracker, None);
        save_account(&self.db.lock().unwrap(), None, tracker)?;
        self.emit(crate::CoreEvent::TrackersChanged);
        Ok(())
    }

    /// The signed-in account (stored, so it shows offline), or none.
    pub fn tracker_account(&self, tracker: Tracker) -> Result<Option<TrackerAccount>, CoreError> {
        load_account(&self.db.lock().unwrap(), tracker)
    }

    /// The user's whole list on the tracker, read only (slice 1). 🌐
    pub fn tracker_list(&self, tracker: Tracker) -> Result<Vec<TrackerEntry>, CoreError> {
        self.require_preferred(tracker)?;
        let account = self.signed_in(tracker)?;
        Ok(self.pull_list(&account)?.0)
    }

    /// The user's list as JSON, for a backup file the app saves where the user picks. 🌐
    pub fn tracker_export(&self, tracker: Tracker) -> Result<String, CoreError> {
        self.require_preferred(tracker)?;
        let account = self.signed_in(tracker)?;
        let (_, raw) = self.pull_list(&account)?;
        Ok(export_json(&account, &raw))
    }
}

impl Core {
    pub(crate) fn signed_in(&self, tracker: Tracker) -> Result<TrackerAccount, CoreError> {
        let name = tracker.name();
        let account = load_account(&self.db.lock().unwrap(), tracker)?
            .ok_or_else(|| CoreError::TrackerSignedOut(name.into()))?;
        if token(tracker).is_none() {
            return Err(CoreError::TrackerSignedOut(name.into()));
        }
        Ok(account)
    }
}

// ---- stored account (public part) ------------------------------------------------------------

pub(crate) fn save_account(
    db: &crate::db::Db,
    account: Option<&TrackerAccount>,
    tracker: Tracker,
) -> Result<(), CoreError> {
    let key = format!("tracker_account_{}", tracker.key());
    match account {
        Some(a) => {
            let v = json!({ "user_id": a.user_id, "name": a.name, "avatar_url": a.avatar_url, "expires_at": a.expires_at });
            db.conn.execute(
                "INSERT INTO setting (key, value) VALUES (?1, ?2) ON CONFLICT (key) DO UPDATE SET value = excluded.value",
                rusqlite::params![key, v.to_string()],
            )?;
        }
        None => {
            db.conn
                .execute("DELETE FROM setting WHERE key = ?1", [key])?;
        }
    }
    Ok(())
}

pub(crate) fn load_account(
    db: &crate::db::Db,
    tracker: Tracker,
) -> Result<Option<TrackerAccount>, CoreError> {
    let Some(raw) = db.get(&format!("tracker_account_{}", tracker.key()))? else {
        return Ok(None);
    };
    let v: Value = serde_json::from_str(&raw).unwrap_or(Value::Null);
    Ok(v["user_id"].as_i64().map(|user_id| TrackerAccount {
        tracker,
        user_id,
        name: v["name"].as_str().unwrap_or_default().to_string(),
        avatar_url: v["avatar_url"].as_str().map(str::to_string),
        expires_at: v["expires_at"].as_i64(),
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_token_from_the_redirect() {
        let (t, exp) = token_from_redirect(
            "comicly://auth/anilist#access_token=abc.def-123&token_type=Bearer&expires_in=31536000",
        )
        .unwrap();
        assert_eq!(t, "abc.def-123");
        assert!(exp.unwrap() > chrono::Utc::now().timestamp() + 31_000_000);
        assert_eq!(
            token_from_redirect("  pasted.token  ").unwrap().0,
            "pasted.token"
        );
        assert!(token_from_redirect("comicly://auth/anilist#error=access_denied").is_err());
        assert!(token_from_redirect("comicly://auth/anilist").is_err());
    }

    #[test]
    fn parses_viewer_and_list() {
        let viewer = json!({ "Viewer": { "id": 42, "name": "reader", "avatar": { "medium": "https://img/a.png" } } });
        let a = parse_viewer(Tracker::AniList, &viewer, Some(5)).unwrap();
        assert_eq!(
            (a.user_id, a.name.as_str(), a.expires_at),
            (42, "reader", Some(5))
        );

        let list = json!({ "MediaListCollection": { "lists": [
            { "entries": [
                { "status": "CURRENT", "progress": 97, "progressVolumes": 0, "score": 8.5, "updatedAt": 1700000000,
                  "media": { "id": 1, "chapters": null, "synonyms": ["Crown"],
                    "coverImage": { "large": "https://img/1.jpg" },
                    "title": { "userPreferred": "Ashen Crown", "romaji": "Haiiro no Kanmuri", "english": "Ashen Crown", "native": null } } },
                { "status": "REPEATING", "progress": 3, "score": 0, "updatedAt": 1,
                  "media": { "id": 2, "chapters": 40, "title": { "userPreferred": "Two" } } }
            ] },
            { "entries": [
                { "status": "CURRENT", "progress": 97, "media": { "id": 1, "title": { "userPreferred": "Ashen Crown" } } },
                { "status": "SOMETHING_NEW", "progress": 1, "media": { "id": 3, "title": { "userPreferred": "Three" } } }
            ] }
        ] } });
        let entries = parse_list(&list);
        assert_eq!(entries.len(), 2);
        assert_eq!(entries[0].status, TrackerStatus::Reading);
        assert_eq!(entries[0].alt_titles, vec!["Haiiro no Kanmuri", "Crown"]);
        assert_eq!(entries[0].progress, 97);
        assert_eq!(entries[1].status, TrackerStatus::Rereading);
        assert_eq!(entries[1].chapters, 40);
        let backup: Value = serde_json::from_str(&export_json(&a, &list)).unwrap();
        assert_eq!(
            backup["list"]["MediaListCollection"]["lists"][0]["entries"][0]["status"],
            "CURRENT"
        );
        assert_eq!(backup["user_id"], 42);
    }

    #[test]
    fn maps_errors() {
        assert!(matches!(
            parse_response(
                400,
                json!({ "errors": [{ "message": "Invalid token", "status": 400 }] })
            ),
            Err(CoreError::TrackerSignedOut(_))
        ));
        assert!(matches!(
            parse_response(
                200,
                json!({ "errors": [{ "message": "Not Found.", "status": 404 }] })
            ),
            Err(CoreError::Tracker(_))
        ));
        assert_eq!(
            parse_response(200, json!({ "data": { "x": 1 } })).unwrap()["x"],
            1
        );
    }
}
