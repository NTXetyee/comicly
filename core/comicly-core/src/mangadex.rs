//! M3: MangaDex, a tracker edited by hand (design 3.3, M6–M8), through the user's own
//! personal API client.
//!
//! MangaDex has no public sign-in for apps: each user registers a personal client on
//! mangadex.org (Settings › API clients) and gets a client id and secret. Comicly signs in with
//! those plus the username and password (OAuth2 password grant). The password goes to MangaDex
//! once and is never stored. The token blob {access, refresh, expires_at, client_id,
//! client_secret} goes to the platform's secure store, because a refresh needs the client too.
//! Nothing of this is in the code or the repository.
//!
//! MangaDex keeps a reading status and a 1–10 rating per manga. It has no chapter count for a
//! title (progress is per chapter, by chapter id), so `ManualTracker.has_progress` is false and
//! the chapters stay local.

use crate::manual::{ManualSearchResult, OAuthToken};
use crate::tracker::{self, Tracker, TrackerAccount, TrackerSignIn, TrackerStatus};
use crate::{http, Core, CoreError, CoreEvent};
use serde_json::{json, Value};
use std::sync::Mutex;
#[cfg(test)]
use std::sync::OnceLock;

const AUTH: &str = "https://auth.mangadex.org/realms/mangadex/protocol/openid-connect/token";
const API: &str = "https://api.mangadex.org";
const COVERS: &str = "https://uploads.mangadex.org/covers";

/// Tests answer MangaDex calls here: (method, url, body) -> (HTTP status, body). A token
/// request's form comes as a JSON object.
#[cfg(test)]
pub(crate) type FakeMangaDex = Box<dyn Fn(&str, &str, &Value) -> (u16, Value) + Send>;
#[cfg(test)]
pub(crate) fn fake_mangadex() -> &'static Mutex<Option<FakeMangaDex>> {
    static F: OnceLock<Mutex<Option<FakeMangaDex>>> = OnceLock::new();
    F.get_or_init(|| Mutex::new(None))
}

/// One MangaDex call. The token endpoint takes a form; the API takes JSON.
fn call(
    method: &str,
    url: &str,
    bearer: Option<&str>,
    body: Option<&Value>,
) -> Result<(u16, Value), CoreError> {
    #[cfg(test)]
    {
        let _ = bearer;
        let f = fake_mangadex().lock().unwrap();
        let f = f
            .as_ref()
            .expect("tests must not reach MangaDex: set mangadex::fake_mangadex()");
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
            if url == AUTH {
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
        return CoreError::TrackerSignedOut("MangaDex".into());
    }
    let msg = v["errors"][0]["detail"]
        .as_str()
        .or_else(|| v["errors"][0]["title"].as_str())
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("HTTP {status}"));
    CoreError::Tracker(format!("MangaDex: {msg}"))
}

/// The token blob, with the personal client a refresh needs.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct MdToken {
    pub token: OAuthToken,
    pub client_id: String,
    pub client_secret: String,
}

impl MdToken {
    pub(crate) fn parse(blob: &str) -> Option<Self> {
        let v: Value = serde_json::from_str(blob).ok()?;
        Some(MdToken {
            token: OAuthToken::parse(blob)?,
            client_id: v["client_id"].as_str()?.to_string(),
            client_secret: v["client_secret"].as_str().unwrap_or_default().to_string(),
        })
    }

    pub(crate) fn blob(&self) -> String {
        json!({
            "access": self.token.access,
            "refresh": self.token.refresh,
            "expires_at": self.token.expires_at,
            "client_id": self.client_id,
            "client_secret": self.client_secret,
        })
        .to_string()
    }
}

fn token_request(form: Value) -> Result<OAuthToken, CoreError> {
    let refreshing = form["grant_type"] == "refresh_token";
    let (status, v) = call("POST", AUTH, None, Some(&form))?;
    if !(200..300).contains(&status) {
        if refreshing && (status == 400 || status == 401) {
            return Err(CoreError::TrackerSignedOut("MangaDex".into()));
        }
        return Err(CoreError::Tracker(match v["error"].as_str() {
            Some("invalid_grant") => "MangaDex didn't accept that username or password".into(),
            Some("invalid_client") | Some("unauthorized_client") => {
                "MangaDex didn't accept that client id or secret. Check them in your MangaDex settings (API clients); a new client must be approved first.".into()
            }
            _ => {
                let why = v["error_description"]
                    .as_str()
                    .or_else(|| v["error"].as_str())
                    .filter(|s| !s.is_empty())
                    .map(str::to_string)
                    .unwrap_or_else(|| format!("HTTP {status}"));
                format!("MangaDex sign-in failed: {why}")
            }
        }));
    }
    OAuthToken::from_response(&v, Tracker::MangaDex)
}

/// A stable number for MangaDex's user UUID (the account record keeps an i64): its first 60 bits.
pub(crate) fn user_number(uuid: &str) -> Option<i64> {
    let hex: String = uuid
        .chars()
        .filter(|c| c.is_ascii_hexdigit())
        .take(15)
        .collect();
    (hex.len() == 15)
        .then(|| i64::from_str_radix(&hex, 16).ok())
        .flatten()
}

fn me(access: &str) -> Result<TrackerAccount, CoreError> {
    let (status, v) = call("GET", &format!("{API}/user/me"), Some(access), None)?;
    if !(200..300).contains(&status) {
        return Err(api_error(status, &v));
    }
    let user_id = v["data"]["id"]
        .as_str()
        .and_then(user_number)
        .ok_or_else(|| CoreError::Tracker("MangaDex didn't say who signed in".into()))?;
    Ok(TrackerAccount {
        tracker: Tracker::MangaDex,
        user_id,
        name: v["data"]["attributes"]["username"]
            .as_str()
            .unwrap_or_default()
            .to_string(),
        avatar_url: None,
        expires_at: None,
    })
}

pub(crate) fn md_status(s: &str) -> Option<TrackerStatus> {
    Some(match s {
        "reading" => TrackerStatus::Reading,
        "plan_to_read" => TrackerStatus::Planning,
        "completed" => TrackerStatus::Completed,
        "on_hold" => TrackerStatus::OnHold,
        "dropped" => TrackerStatus::Dropped,
        "re_reading" => TrackerStatus::Rereading,
        _ => return None,
    })
}

pub(crate) fn to_md(s: TrackerStatus) -> &'static str {
    match s {
        TrackerStatus::Reading => "reading",
        TrackerStatus::Planning => "plan_to_read",
        TrackerStatus::Completed => "completed",
        TrackerStatus::OnHold => "on_hold",
        TrackerStatus::Dropped => "dropped",
        TrackerStatus::Rereading => "re_reading",
    }
}

/// The first title in a {lang: text} map, English first.
fn localized(map: &Value) -> Option<&str> {
    map["en"]
        .as_str()
        .or_else(|| map.as_object()?.values().find_map(Value::as_str))
}

pub(crate) fn parse_manga(m: &Value) -> Option<ManualSearchResult> {
    let id = m["id"].as_str()?.to_string();
    let a = &m["attributes"];
    let title = localized(&a["title"]).unwrap_or_default().to_string();
    let mut alt_titles: Vec<String> = Vec::new();
    for t in a["altTitles"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|o| o.as_object())
        .flat_map(|o| o.values())
        .filter_map(Value::as_str)
    {
        if !t.is_empty() && t != title && !alt_titles.iter().any(|x| x == t) {
            alt_titles.push(t.to_string());
        }
    }
    let cover = m["relationships"]
        .as_array()
        .into_iter()
        .flatten()
        .find(|r| r["type"] == "cover_art")
        .and_then(|r| r["attributes"]["fileName"].as_str())
        .map(|f| format!("{COVERS}/{id}/{f}.256.jpg"));
    let status = a["status"].as_str().unwrap_or_default();
    Some(ManualSearchResult {
        tracker: Tracker::MangaDex,
        remote_id: id,
        title,
        alt_titles,
        cover_url: cover,
        // MangaDex has no format; the original language says manga, manhwa or manhua.
        format: match a["originalLanguage"].as_str() {
            Some("ja") => "MANGA".into(),
            Some("ko") => "MANHWA".into(),
            Some("zh") | Some("zh-hk") => "MANHUA".into(),
            _ => String::new(),
        },
        chapters: if status == "completed" {
            a["lastChapter"]
                .as_str()
                .and_then(|c| c.parse::<f64>().ok())
                .map(|c| c.floor() as u32)
                .unwrap_or(0)
        } else {
            0
        },
        year: a["year"].as_i64().map(|y| y as i32),
        publishing_status: match status {
            "completed" => "FINISHED",
            "ongoing" => "RELEASING",
            "hiatus" => "HIATUS",
            "cancelled" => "CANCELLED",
            _ => "",
        }
        .to_string(),
        list_status: None,
        list_progress: 0,
        list_score: 0.0,
    })
}

impl Core {
    /// Signs in to MangaDex with the user's personal client and their username and password.
    /// The password is forgotten; the token and the client come back for the secure store. 🌐
    pub(crate) fn md_sign_in(
        &self,
        client_id: &str,
        client_secret: &str,
        username: &str,
        password: &str,
    ) -> Result<TrackerSignIn, CoreError> {
        let (client_id, client_secret) = (client_id.trim(), client_secret.trim());
        if client_id.is_empty() || client_secret.is_empty() {
            return Err(CoreError::Tracker(
                "enter your MangaDex API client id and secret".into(),
            ));
        }
        if username.trim().is_empty() || password.is_empty() {
            return Err(CoreError::Tracker(
                "enter your MangaDex username and password".into(),
            ));
        }
        let token = token_request(json!({
            "grant_type": "password",
            "username": username.trim(),
            "password": password,
            "client_id": client_id,
            "client_secret": client_secret,
        }))?;
        // B19 (2026-12-17): MangaDex can hand out a token that names no account ("Invalid token
        // sub format"); say that in the user's words.
        let account = me(&token.access).map_err(|e| match e {
            CoreError::Tracker(m) if m.contains("token sub") => CoreError::Tracker(
                "MangaDex signed you in but didn't say which account. Try again later, or make a new personal API client on MangaDex.".into(),
            ),
            e => e,
        })?;
        let blob = MdToken {
            token,
            client_id: client_id.to_string(),
            client_secret: client_secret.to_string(),
        }
        .blob();
        tracker::set_token(Tracker::MangaDex, Some(blob.clone()));
        {
            let db = self.db.lock().unwrap();
            crate::sync::switch_account(&db, Tracker::MangaDex, account.user_id)?;
            tracker::save_account(&db, Some(&account), Tracker::MangaDex)?;
        }
        self.emit(CoreEvent::TrackersChanged);
        Ok(TrackerSignIn {
            account,
            token: blob,
        })
    }

    /// A working access token (they last 15 minutes), refreshed a minute before it runs out.
    fn md_access(&self, force: bool) -> Result<String, CoreError> {
        self.signed_in(Tracker::MangaDex)?;
        let signed_out = || CoreError::TrackerSignedOut("MangaDex".into());
        let current = tracker::token(Tracker::MangaDex)
            .and_then(|b| MdToken::parse(&b))
            .ok_or_else(signed_out)?;
        if !force && current.token.expires_at > chrono::Utc::now().timestamp() + 60 {
            return Ok(current.token.access);
        }
        static REFRESHING: Mutex<()> = Mutex::new(());
        let _one = REFRESHING.lock().unwrap_or_else(|e| e.into_inner());
        let now = tracker::token(Tracker::MangaDex).and_then(|b| MdToken::parse(&b));
        if let Some(c) = now.filter(|c| c.token.access != current.token.access) {
            return Ok(c.token.access);
        }
        if current.token.refresh.is_empty() {
            return Err(signed_out());
        }
        let mut fresh = token_request(json!({
            "grant_type": "refresh_token",
            "refresh_token": current.token.refresh,
            "client_id": current.client_id,
            "client_secret": current.client_secret,
        }))?;
        if fresh.refresh.is_empty() {
            fresh.refresh = current.token.refresh.clone();
        }
        let access = fresh.access.clone();
        let blob = MdToken {
            token: fresh,
            ..current
        }
        .blob();
        tracker::set_token(Tracker::MangaDex, Some(blob.clone()));
        self.emit(CoreEvent::TrackerTokenChanged {
            tracker: Tracker::MangaDex,
            token: blob,
        });
        Ok(access)
    }

    /// An authenticated MangaDex call; a 401 refreshes the token once and tries again.
    fn md(&self, method: &str, url: &str, body: Option<&Value>) -> Result<Value, CoreError> {
        let mut access = self.md_access(false)?;
        for attempt in 0..2 {
            let (status, v) = call(method, url, Some(&access), body)?;
            if status == 401 && attempt == 0 {
                access = self.md_access(true)?;
                continue;
            }
            if status == 404 && method == "DELETE" {
                return Ok(Value::Null);
            }
            if !(200..300).contains(&status) {
                return Err(api_error(status, &v));
            }
            return Ok(v);
        }
        Err(CoreError::TrackerSignedOut("MangaDex".into()))
    }

    /// The user's ratings for these manga.
    fn md_ratings(&self, ids: &[&str]) -> Result<Value, CoreError> {
        let mut url = url::Url::parse(&format!("{API}/rating")).unwrap();
        for id in ids {
            url.query_pairs_mut().append_pair("manga[]", id);
        }
        Ok(self.md("GET", url.as_str(), None)?["ratings"].clone())
    }

    /// Searches MangaDex, with the user's status and rating for each result. 🌐
    pub(crate) fn md_search(&self, query: &str) -> Result<Vec<ManualSearchResult>, CoreError> {
        let q: String = query.trim().chars().take(100).collect();
        if q.chars().count() < 2 {
            return Ok(Vec::new());
        }
        let mut url = url::Url::parse(&format!("{API}/manga")).unwrap();
        url.query_pairs_mut()
            .append_pair("title", &q)
            .append_pair("limit", "15")
            .append_pair("includes[]", "cover_art");
        let v = self.md("GET", url.as_str(), None)?;
        let mut results: Vec<ManualSearchResult> = v["data"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(parse_manga)
            .collect();
        if results.is_empty() {
            return Ok(results);
        }
        // List state, best effort: one call for every status, one for the ratings.
        if let Ok(all) = self.md("GET", &format!("{API}/manga/status"), None) {
            let ids: Vec<&str> = results.iter().map(|r| r.remote_id.as_str()).collect();
            let ratings = self.md_ratings(&ids).unwrap_or(Value::Null);
            for r in results.iter_mut() {
                if let Some(s) = all["statuses"][&r.remote_id].as_str().and_then(md_status) {
                    r.list_status = Some(s);
                    r.list_score = ratings[&r.remote_id]["rating"].as_f64().unwrap_or(0.0);
                }
            }
        }
        Ok(results)
    }

    /// The user's (status, score) for a manga and its chapter count, or None when it has no
    /// status. 🌐
    #[allow(clippy::type_complexity)]
    pub(crate) fn md_entry(
        &self,
        manga_id: &str,
    ) -> Result<Option<((TrackerStatus, u32, f64), u32)>, CoreError> {
        let v = self.md("GET", &format!("{API}/manga/{manga_id}/status"), None)?;
        let Some(status) = v["status"].as_str().and_then(md_status) else {
            return Ok(None);
        };
        let score = self.md_ratings(&[manga_id])?[manga_id]["rating"]
            .as_f64()
            .unwrap_or(0.0);
        let chapters = self
            .md("GET", &format!("{API}/manga/{manga_id}"), None)
            .ok()
            .and_then(|m| parse_manga(&m["data"]))
            .map(|m| m.chapters)
            .unwrap_or(0);
        Ok(Some(((status, 0, score), chapters)))
    }

    /// Decision 25: every status and rating is saved before the first change of the day is
    /// sent. Nothing is sent when the backup fails.
    fn md_backup(&self) -> Result<(), CoreError> {
        let account = self.signed_in(Tracker::MangaDex)?;
        if crate::sync::backed_up_today(Tracker::MangaDex, account.user_id) {
            return Ok(());
        }
        let statuses = self.md("GET", &format!("{API}/manga/status"), None)?["statuses"].clone();
        let ids: Vec<&str> = statuses
            .as_object()
            .into_iter()
            .flatten()
            .map(|(k, _)| k.as_str())
            .collect();
        let mut ratings = serde_json::Map::new();
        for chunk in ids.chunks(100) {
            if let Value::Object(m) = self.md_ratings(chunk)? {
                ratings.extend(m);
            }
        }
        crate::sync::write_backup(
            self,
            &account,
            &json!({ "statuses": statuses, "ratings": ratings }),
        )?;
        crate::sync::note_backup(Tracker::MangaDex, account.user_id);
        Ok(())
    }

    /// Sets the status and the rating (MangaDex keeps no chapter count). 🌐
    pub(crate) fn md_save(
        &self,
        manga_id: &str,
        status: TrackerStatus,
        score: f64,
    ) -> Result<(TrackerStatus, u32, f64), CoreError> {
        self.md_backup()?;
        self.md(
            "POST",
            &format!("{API}/manga/{manga_id}/status"),
            Some(&json!({ "status": to_md(status) })),
        )?;
        let score = if score > 0.0 {
            score.round().clamp(1.0, 10.0)
        } else {
            0.0
        };
        let rating = format!("{API}/rating/{manga_id}");
        if score > 0.0 {
            self.md("POST", &rating, Some(&json!({ "rating": score as i64 })))?;
        } else {
            self.md("DELETE", &rating, None)?;
        }
        Ok((status, 0, score))
    }

    /// Clears the manga's status and rating on MangaDex. 🌐
    pub(crate) fn md_remove(&self, manga_id: &str) -> Result<(), CoreError> {
        self.md_backup()?;
        self.md(
            "POST",
            &format!("{API}/manga/{manga_id}/status"),
            Some(&json!({ "status": null })),
        )?;
        self.md("DELETE", &format!("{API}/rating/{manga_id}"), None)?;
        Ok(())
    }
}

#[uniffi::export]
impl Core {
    /// Signs in to a tracker through the user's own API client (MangaDex: a personal client
    /// from mangadex.org's settings). The password is sent once and never stored; the returned
    /// token, which holds the client id and secret for refreshing, goes to the secure store. 🌐
    pub fn tracker_sign_in_client(
        &self,
        tracker: Tracker,
        client_id: String,
        client_secret: String,
        username: String,
        password: String,
    ) -> Result<TrackerSignIn, CoreError> {
        match tracker {
            Tracker::MangaDex => self.md_sign_in(&client_id, &client_secret, &username, &password),
            other => Err(CoreError::Tracker(format!(
                "{} doesn't sign in with an API client",
                other.name()
            ))),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;

    const MANGA: &str = "a1c7c817-4e59-43b7-9365-09675a149a6f";

    #[test]
    fn maps_statuses_users_and_manga() {
        assert_eq!(md_status("re_reading"), Some(TrackerStatus::Rereading));
        assert_eq!(to_md(TrackerStatus::Planning), "plan_to_read");
        assert_eq!(
            user_number("f9c33607-9180-4ba6-b85c-e4b5faee7192"),
            Some(0xf9c3360791804ba)
        );
        assert_eq!(user_number("nope"), None);
        let m = json!({ "id": MANGA, "attributes": {
            "title": { "en": "Bloom Into You" },
            "altTitles": [{ "ja": "やがて君になる" }, { "en": "Bloom Into You" }, { "ja-ro": "Yagate Kimi ni Naru" }],
            "originalLanguage": "ja", "year": 2015, "status": "completed", "lastChapter": "45" },
            "relationships": [{ "type": "author", "id": "x" }, { "type": "cover_art", "attributes": { "fileName": "c.jpg" } }] });
        let r = parse_manga(&m).unwrap();
        assert_eq!(r.alt_titles, vec!["やがて君になる", "Yagate Kimi ni Naru"]);
        assert_eq!(
            r.cover_url.as_deref(),
            Some(&*format!("{COVERS}/{MANGA}/c.jpg.256.jpg"))
        );
        assert_eq!(
            (
                r.format.as_str(),
                r.chapters,
                r.year,
                r.publishing_status.as_str()
            ),
            ("MANGA", 45, Some(2015), "FINISHED")
        );
        let blob = MdToken {
            token: OAuthToken {
                access: "a".into(),
                refresh: "r".into(),
                expires_at: 5,
            },
            client_id: "personal-client-x".into(),
            client_secret: "s".into(),
        };
        assert_eq!(MdToken::parse(&blob.blob()), Some(blob));
    }

    /// Signs in through a fake MangaDex with a personal client, tracks a title, saves after a
    /// 401 (refresh with the client), refreshes and removes it; backed up before the first write.
    #[test]
    fn signs_in_tracks_saves_and_removes_on_mangadex() {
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
        let status: Arc<Mutex<Option<String>>> = Arc::default();
        let rating: Arc<Mutex<Option<i64>>> = Arc::default();
        let expired = Arc::new(Mutex::new(false));
        {
            let (calls, status, rating, expired) = (
                calls.clone(),
                status.clone(),
                rating.clone(),
                expired.clone(),
            );
            *fake_mangadex().lock().unwrap() = Some(Box::new(move |method, url, body| {
                if url == AUTH {
                    calls
                        .lock()
                        .unwrap()
                        .push(format!("TOKEN {}", body["grant_type"].as_str().unwrap()));
                    if body["client_secret"] != "sec" {
                        return (401, json!({ "error": "invalid_client" }));
                    }
                    if body["grant_type"] == "password" {
                        if body["password"] != "right" {
                            return (401, json!({ "error": "invalid_grant" }));
                        }
                        return (
                            200,
                            json!({ "access_token": "m1", "refresh_token": "r1", "expires_in": 900 }),
                        );
                    }
                    assert_eq!(body["client_id"], "personal-client-x");
                    *expired.lock().unwrap() = false;
                    return (
                        200,
                        json!({ "access_token": "m2", "refresh_token": "r2", "expires_in": 900 }),
                    );
                }
                let path = url.replace(API, "");
                calls
                    .lock()
                    .unwrap()
                    .push(format!("{method} {}", path.split('?').next().unwrap()));
                if *expired.lock().unwrap() {
                    return (401, json!({ "errors": [{ "title": "unauthorized" }] }));
                }
                if path == "/user/me" {
                    return (
                        200,
                        json!({ "data": { "id": "f9c33607-9180-4ba6-b85c-e4b5faee7192", "attributes": { "username": "ntx" } } }),
                    );
                }
                if path.starts_with("/manga?") {
                    return (
                        200,
                        json!({ "data": [{ "id": MANGA, "attributes": { "title": { "en": "Demo" }, "status": "ongoing" } }] }),
                    );
                }
                if path == "/manga/status" {
                    let mut all = serde_json::Map::new();
                    if let Some(s) = status.lock().unwrap().clone() {
                        all.insert(MANGA.into(), json!(s));
                    }
                    return (200, json!({ "result": "ok", "statuses": all }));
                }
                if path == format!("/manga/{MANGA}/status") {
                    if method == "POST" {
                        *status.lock().unwrap() = body["status"].as_str().map(str::to_string);
                        return (200, json!({ "result": "ok" }));
                    }
                    return (
                        200,
                        json!({ "result": "ok", "status": *status.lock().unwrap() }),
                    );
                }
                if path == format!("/manga/{MANGA}") {
                    return (
                        200,
                        json!({ "data": { "id": MANGA, "attributes": { "title": { "en": "Demo" }, "status": "completed", "lastChapter": "30" } } }),
                    );
                }
                if path.starts_with("/rating?") {
                    let mut all = serde_json::Map::new();
                    if let Some(r) = *rating.lock().unwrap() {
                        all.insert(MANGA.into(), json!({ "rating": r }));
                    }
                    return (200, json!({ "result": "ok", "ratings": all }));
                }
                if path == format!("/rating/{MANGA}") {
                    if method == "POST" {
                        *rating.lock().unwrap() = body["rating"].as_i64();
                        return (200, json!({ "result": "ok" }));
                    }
                    return if rating.lock().unwrap().take().is_some() {
                        (200, json!({ "result": "ok" }))
                    } else {
                        (404, json!({ "errors": [{ "title": "not found" }] }))
                    };
                }
                (404, json!({ "errors": [{ "title": "not found" }] }))
            }));
        }

        let sign_in = |secret: &str, password: &str| {
            core.tracker_sign_in_client(
                Tracker::MangaDex,
                "personal-client-x".into(),
                secret.into(),
                "ntx".into(),
                password.into(),
            )
        };
        let bad_client = sign_in("nope", "right").unwrap_err().to_string();
        assert!(bad_client.contains("client id or secret"), "{bad_client}");
        let bad_password = sign_in("sec", "wrong").unwrap_err().to_string();
        assert!(
            bad_password.contains("username or password"),
            "{bad_password}"
        );
        let signed = sign_in("sec", "right").unwrap();
        assert_eq!(signed.account.name, "ntx");
        assert_eq!(signed.account.user_id, 0xf9c3360791804ba);
        let blob = MdToken::parse(&signed.token).unwrap();
        assert_eq!(
            (blob.token.access.as_str(), blob.client_secret.as_str()),
            ("m1", "sec")
        );
        assert!(!signed.token.contains("right"));

        let t = core
            .manual_trackers(title_id)
            .unwrap()
            .into_iter()
            .find(|t| t.tracker == Tracker::MangaDex)
            .unwrap();
        assert!(t.connected && !t.has_progress);

        let found = core
            .manual_search(Tracker::MangaDex, "Demo".into())
            .unwrap();
        assert_eq!((found.len(), found[0].list_status), (1, None));
        let tracked = core
            .manual_track(title_id, Tracker::MangaDex, found[0].clone(), None)
            .unwrap();
        assert_eq!(
            (tracked.status, tracked.progress),
            (TrackerStatus::Reading, 0)
        );
        assert_eq!(status.lock().unwrap().as_deref(), Some("reading"));
        let again = core
            .manual_search(Tracker::MangaDex, "Demo".into())
            .unwrap();
        assert_eq!(again[0].list_status, Some(TrackerStatus::Reading));

        *expired.lock().unwrap() = true;
        let saved = core
            .manual_save(
                title_id,
                Tracker::MangaDex,
                TrackerStatus::Rereading,
                9,
                7.6,
            )
            .unwrap();
        assert_eq!(
            (saved.status, saved.progress, saved.score),
            (TrackerStatus::Rereading, 0, 8.0)
        );
        assert_eq!(*rating.lock().unwrap(), Some(8));
        assert_eq!(
            MdToken::parse(&tracker::token(Tracker::MangaDex).unwrap())
                .unwrap()
                .token
                .access,
            "m2"
        );
        // The behind count stays 0: MangaDex keeps no chapter count.
        let t = core
            .manual_trackers(title_id)
            .unwrap()
            .into_iter()
            .find(|t| t.tracker == Tracker::MangaDex)
            .unwrap();
        assert_eq!(t.behind, 0);

        let refreshed = core
            .manual_refresh(title_id, Tracker::MangaDex)
            .unwrap()
            .unwrap();
        assert_eq!(
            (refreshed.status, refreshed.score, refreshed.chapters),
            (TrackerStatus::Rereading, 8.0, 30)
        );

        core.manual_stop(title_id, Tracker::MangaDex, true).unwrap();
        assert!(status.lock().unwrap().is_none());
        assert!(rating.lock().unwrap().is_none());
        let calls = calls.lock().unwrap().clone();
        let first_write = calls
            .iter()
            .position(|c| c == &format!("POST /manga/{MANGA}/status"))
            .unwrap();
        let backup = calls.iter().position(|c| c == "GET /manga/status").unwrap();
        assert!(backup < first_write);
        assert_eq!(
            calls.iter().filter(|c| *c == "TOKEN refresh_token").count(),
            1
        );

        core.tracker_sign_out(Tracker::MangaDex).unwrap();
        *fake_mangadex().lock().unwrap() = None;
    }
}
