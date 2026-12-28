//! M3: Kitsu, a tracker edited by hand (design 3.3, M6–M8), like MyAnimeList in `manual.rs`.
//!
//! Kitsu signs in with the user's email (or username) and password (OAuth2 password grant).
//! The password goes to Kitsu once and is never stored; the token blob
//! {access, refresh, expires_at} goes to the platform's secure store like MyAnimeList's.
//! Kitsu's docs say the client id and secret can be left out, so no secret is in the code.
//!
//! The API is JSON:API. A title's list entry is a "library entry" with its own id, looked up
//! by user and manga each time (only the manga id is stored as `remote_id`).

use crate::manual::{ManualSearchResult, OAuthToken};
use crate::tracker::{self, Tracker, TrackerAccount, TrackerEntry, TrackerSignIn, TrackerStatus};
use crate::{http, Core, CoreError, CoreEvent};
use serde_json::{json, Value};
use std::sync::Mutex;
#[cfg(test)]
use std::sync::OnceLock;

const KITSU: &str = "https://kitsu.app";
const API: &str = "https://kitsu.app/api/edge";
const JSON_API: &str = "application/vnd.api+json";

/// Tests answer Kitsu calls here: (method, url, body) -> (HTTP status, body).
#[cfg(test)]
pub(crate) type FakeKitsu = Box<dyn Fn(&str, &str, &Value) -> (u16, Value) + Send>;
#[cfg(test)]
pub(crate) fn fake_kitsu() -> &'static Mutex<Option<FakeKitsu>> {
    static F: OnceLock<Mutex<Option<FakeKitsu>>> = OnceLock::new();
    F.get_or_init(|| Mutex::new(None))
}

/// One Kitsu call. Token requests send plain JSON, the API sends JSON:API.
fn call(
    method: &str,
    url: &str,
    bearer: Option<&str>,
    body: Option<&Value>,
) -> Result<(u16, Value), CoreError> {
    #[cfg(test)]
    {
        let _ = bearer;
        let f = fake_kitsu().lock().unwrap();
        let f = f
            .as_ref()
            .expect("tests must not reach Kitsu: set kitsu::fake_kitsu()");
        return Ok(f(method, url, body.unwrap_or(&Value::Null)));
    }
    #[allow(unreachable_code)]
    {
        let m = reqwest::Method::from_bytes(method.as_bytes())
            .map_err(|e| CoreError::Tracker(e.to_string()))?;
        let oauth = url.contains("/api/oauth/");
        let kind = if oauth { "application/json" } else { JSON_API };
        let mut req = http::client()
            .request(m, url)
            .header(reqwest::header::USER_AGENT, http::APP_USER_AGENT)
            .header(reqwest::header::ACCEPT, kind);
        if let Some(t) = bearer {
            req = req.bearer_auth(t);
        }
        if let Some(b) = body {
            req = req
                .header(reqwest::header::CONTENT_TYPE, kind)
                .body(b.to_string());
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
        return CoreError::TrackerSignedOut("Kitsu".into());
    }
    let msg = v["errors"][0]["detail"]
        .as_str()
        .or_else(|| v["errors"][0]["title"].as_str())
        .or_else(|| v["error_description"].as_str())
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("HTTP {status}"));
    CoreError::Tracker(format!("Kitsu: {msg}"))
}

fn token_request(body: Value) -> Result<OAuthToken, CoreError> {
    let refreshing = body["grant_type"] == "refresh_token";
    let (status, v) = call(
        "POST",
        &format!("{KITSU}/api/oauth/token"),
        None,
        Some(&body),
    )?;
    if !(200..300).contains(&status) {
        if refreshing && (status == 400 || status == 401) {
            return Err(CoreError::TrackerSignedOut("Kitsu".into()));
        }
        if v["error"] == "invalid_grant" {
            // Kitsu's password sign-in takes the account's email, not the username.
            let by_name = body["username"].as_str().is_some_and(|u| !u.contains('@'));
            return Err(CoreError::Tracker(if by_name {
                "Kitsu didn't accept that. Kitsu signs in with your account's email address, not the username.".into()
            } else {
                "Kitsu didn't accept that email or password".into()
            }));
        }
        let why = v["error_description"]
            .as_str()
            .or_else(|| v["error"].as_str())
            .filter(|s| !s.is_empty())
            .map(str::to_string)
            .unwrap_or_else(|| format!("HTTP {status}"));
        return Err(CoreError::Tracker(format!("Kitsu sign-in failed: {why}")));
    }
    OAuthToken::from_response(&v, Tracker::Kitsu)
}

fn me(access: &str) -> Result<TrackerAccount, CoreError> {
    let (status, v) = call(
        "GET",
        &format!("{API}/users?filter[self]=true&fields[users]=name,avatar"),
        Some(access),
        None,
    )?;
    if !(200..300).contains(&status) {
        return Err(api_error(status, &v));
    }
    let user = &v["data"][0];
    let user_id = user["id"]
        .as_str()
        .and_then(|id| id.parse::<i64>().ok())
        .ok_or_else(|| CoreError::Tracker("Kitsu didn't say who signed in".into()))?;
    let avatar = &user["attributes"]["avatar"];
    Ok(TrackerAccount {
        tracker: Tracker::Kitsu,
        user_id,
        name: user["attributes"]["name"]
            .as_str()
            .unwrap_or_default()
            .to_string(),
        avatar_url: avatar["small"]
            .as_str()
            .or_else(|| avatar["original"].as_str())
            .map(str::to_string),
        expires_at: None,
    })
}

/// Kitsu's status with `reconsuming` (a re-read is "current" + reconsuming).
pub(crate) fn kitsu_status(s: &str, reconsuming: bool) -> Option<TrackerStatus> {
    Some(match s {
        "current" if reconsuming => TrackerStatus::Rereading,
        "current" => TrackerStatus::Reading,
        "planned" => TrackerStatus::Planning,
        "completed" => TrackerStatus::Completed,
        "on_hold" => TrackerStatus::OnHold,
        "dropped" => TrackerStatus::Dropped,
        _ => return None,
    })
}

pub(crate) fn to_kitsu(s: TrackerStatus) -> (&'static str, bool) {
    match s {
        TrackerStatus::Reading => ("current", false),
        TrackerStatus::Planning => ("planned", false),
        TrackerStatus::Completed => ("completed", false),
        TrackerStatus::OnHold => ("on_hold", false),
        TrackerStatus::Dropped => ("dropped", false),
        TrackerStatus::Rereading => ("current", true),
    }
}

/// Comicly's 0–10 score (half points) as Kitsu's ratingTwenty (2–20, null for none).
pub(crate) fn rating_twenty(score: f64) -> Value {
    if score <= 0.0 {
        Value::Null
    } else {
        json!(((score * 2.0).round() as i64).clamp(2, 20))
    }
}

/// A library entry's (status, progress, score).
pub(crate) fn parse_entry(attrs: &Value) -> Option<(TrackerStatus, u32, f64)> {
    let status = kitsu_status(
        attrs["status"].as_str()?,
        attrs["reconsuming"].as_bool().unwrap_or(false),
    )?;
    Some((
        status,
        attrs["progress"].as_u64().unwrap_or(0) as u32,
        attrs["ratingTwenty"]
            .as_f64()
            .map(|r| r / 2.0)
            .unwrap_or(0.0),
    ))
}

pub(crate) fn parse_manga(m: &Value) -> Option<ManualSearchResult> {
    let id = m["id"].as_str()?.to_string();
    let a = &m["attributes"];
    let title = a["canonicalTitle"].as_str().unwrap_or_default().to_string();
    let mut alt_titles: Vec<String> = Vec::new();
    for t in a["titles"]
        .as_object()
        .into_iter()
        .flat_map(|o| o.values())
        .chain(a["abbreviatedTitles"].as_array().into_iter().flatten())
        .filter_map(Value::as_str)
    {
        if !t.is_empty() && t != title && !alt_titles.iter().any(|x| x == t) {
            alt_titles.push(t.to_string());
        }
    }
    let poster = &a["posterImage"];
    Some(ManualSearchResult {
        tracker: Tracker::Kitsu,
        remote_id: id,
        title,
        alt_titles,
        cover_url: poster["medium"]
            .as_str()
            .or_else(|| poster["small"].as_str())
            .or_else(|| poster["original"].as_str())
            .map(str::to_string),
        format: a["subtype"]
            .as_str()
            .unwrap_or_default()
            .to_ascii_uppercase(),
        chapters: a["chapterCount"].as_u64().unwrap_or(0) as u32,
        year: a["startDate"]
            .as_str()
            .and_then(|d| d.get(..4))
            .and_then(|y| y.parse().ok()),
        publishing_status: a["status"]
            .as_str()
            .unwrap_or_default()
            .to_ascii_uppercase(),
        list_status: None,
        list_progress: 0,
        list_score: 0.0,
    })
}

impl Core {
    /// Signs in to Kitsu with email (or username) and password. The password is sent to Kitsu
    /// and forgotten; the token comes back for the platform's secure store. 🌐
    pub(crate) fn kitsu_sign_in(
        &self,
        username: &str,
        password: &str,
    ) -> Result<TrackerSignIn, CoreError> {
        if username.trim().is_empty() || password.is_empty() {
            return Err(CoreError::Tracker(
                "enter your Kitsu email and password".into(),
            ));
        }
        let token = token_request(json!({
            "grant_type": "password",
            "username": username.trim(),
            "password": password,
        }))?;
        let account = me(&token.access)?;
        let blob = token.blob();
        tracker::set_token(Tracker::Kitsu, Some(blob.clone()));
        {
            let db = self.db.lock().unwrap();
            crate::sync::switch_account(&db, Tracker::Kitsu, account.user_id)?;
            tracker::save_account(&db, Some(&account), Tracker::Kitsu)?;
        }
        self.emit(CoreEvent::TrackersChanged);
        Ok(TrackerSignIn {
            account,
            token: blob,
        })
    }

    /// A working access token, refreshed a day before it runs out (or `force`).
    fn kitsu_access(&self, force: bool) -> Result<String, CoreError> {
        self.signed_in(Tracker::Kitsu)?;
        let signed_out = || CoreError::TrackerSignedOut("Kitsu".into());
        let token = tracker::token(Tracker::Kitsu)
            .and_then(|b| OAuthToken::parse(&b))
            .ok_or_else(signed_out)?;
        if !force && token.expires_at > chrono::Utc::now().timestamp() + 86_400 {
            return Ok(token.access);
        }
        // One refresh at a time (a second one with a rotated refresh token would fail).
        static REFRESHING: Mutex<()> = Mutex::new(());
        let _one = REFRESHING.lock().unwrap_or_else(|e| e.into_inner());
        let current = tracker::token(Tracker::Kitsu).and_then(|b| OAuthToken::parse(&b));
        if let Some(c) = current.filter(|c| c.access != token.access) {
            return Ok(c.access);
        }
        if token.refresh.is_empty() {
            return Err(signed_out());
        }
        let mut fresh = token_request(json!({
            "grant_type": "refresh_token",
            "refresh_token": token.refresh,
        }))?;
        if fresh.refresh.is_empty() {
            fresh.refresh = token.refresh;
        }
        let blob = fresh.blob();
        tracker::set_token(Tracker::Kitsu, Some(blob.clone()));
        self.emit(CoreEvent::TrackerTokenChanged {
            tracker: Tracker::Kitsu,
            token: blob,
        });
        Ok(fresh.access)
    }

    /// An authenticated Kitsu call; a 401 refreshes the token once and tries again.
    fn kitsu(&self, method: &str, url: &str, body: Option<&Value>) -> Result<Value, CoreError> {
        let mut access = self.kitsu_access(false)?;
        for attempt in 0..2 {
            let (status, v) = call(method, url, Some(&access), body)?;
            if status == 401 && attempt == 0 {
                access = self.kitsu_access(true)?;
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
        Err(CoreError::TrackerSignedOut("Kitsu".into()))
    }

    fn kitsu_user(&self) -> Result<i64, CoreError> {
        Ok(self.signed_in(Tracker::Kitsu)?.user_id)
    }

    /// Searches Kitsu's manga, with the user's list state for each result. 🌐
    pub(crate) fn kitsu_search(&self, query: &str) -> Result<Vec<ManualSearchResult>, CoreError> {
        let q: String = query.trim().chars().take(100).collect();
        if q.chars().count() < 2 {
            return Ok(Vec::new());
        }
        let mut url = url::Url::parse(&format!("{API}/manga")).unwrap();
        url.query_pairs_mut()
            .append_pair("filter[text]", &q)
            .append_pair("page[limit]", "15");
        let v = self.kitsu("GET", url.as_str(), None)?;
        let mut results: Vec<ManualSearchResult> = v["data"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(parse_manga)
            .collect();
        if results.is_empty() {
            return Ok(results);
        }
        // Which of them are on the user's list already (best effort: the search stands alone).
        let ids: Vec<&str> = results.iter().map(|r| r.remote_id.as_str()).collect();
        let mut url = url::Url::parse(&format!("{API}/library-entries")).unwrap();
        url.query_pairs_mut()
            .append_pair("filter[user_id]", &self.kitsu_user()?.to_string())
            .append_pair("filter[manga_id]", &ids.join(","))
            .append_pair("include", "manga")
            .append_pair("fields[manga]", "id")
            .append_pair("page[limit]", "20");
        if let Ok(v) = self.kitsu("GET", url.as_str(), None) {
            for e in v["data"].as_array().into_iter().flatten() {
                let manga = e["relationships"]["manga"]["data"]["id"].as_str();
                let Some(r) = results
                    .iter_mut()
                    .find(|r| Some(r.remote_id.as_str()) == manga)
                else {
                    continue;
                };
                if let Some((s, p, sc)) = parse_entry(&e["attributes"]) {
                    r.list_status = Some(s);
                    r.list_progress = p;
                    r.list_score = sc;
                }
            }
        }
        Ok(results)
    }

    /// The user's library entry for a manga: (entry id, (status, progress, score), chapters). 🌐
    #[allow(clippy::type_complexity)]
    pub(crate) fn kitsu_entry(
        &self,
        manga_id: &str,
    ) -> Result<Option<(String, (TrackerStatus, u32, f64), u32)>, CoreError> {
        let mut url = url::Url::parse(&format!("{API}/library-entries")).unwrap();
        url.query_pairs_mut()
            .append_pair("filter[user_id]", &self.kitsu_user()?.to_string())
            .append_pair("filter[manga_id]", manga_id)
            .append_pair("include", "manga")
            .append_pair("fields[manga]", "chapterCount");
        let v = self.kitsu("GET", url.as_str(), None)?;
        let Some(e) = v["data"].as_array().and_then(|d| d.first()) else {
            return Ok(None);
        };
        let Some(id) = e["id"].as_str() else {
            return Ok(None);
        };
        let chapters = v["included"]
            .as_array()
            .into_iter()
            .flatten()
            .find(|m| m["id"].as_str() == Some(manga_id))
            .and_then(|m| m["attributes"]["chapterCount"].as_u64())
            .unwrap_or(0) as u32;
        Ok(parse_entry(&e["attributes"]).map(|state| (id.to_string(), state, chapters)))
    }

    /// Decision 25: the list is saved before the first change of the day is sent. Nothing is
    /// sent when the backup fails.
    fn kitsu_backup(&self) -> Result<(), CoreError> {
        let account = self.signed_in(Tracker::Kitsu)?;
        if crate::sync::backed_up_today(Tracker::Kitsu, account.user_id) {
            return Ok(());
        }
        let (_, raw) = self.kitsu_list_raw()?;
        crate::sync::write_backup(self, &account, &raw)?;
        crate::sync::note_backup(Tracker::Kitsu, account.user_id);
        Ok(())
    }

    /// The user's whole manga library, parsed, and the raw answer (for backups). 🌐
    pub(crate) fn kitsu_list_raw(&self) -> Result<(Vec<TrackerEntry>, Value), CoreError> {
        let user = self.kitsu_user()?;
        let mut entries = Vec::new();
        let mut included = Vec::new();
        let mut url = format!(
            "{API}/library-entries?filter[user_id]={user}&filter[kind]=manga&include=manga&fields[manga]=canonicalTitle,titles,abbreviatedTitles,posterImage,chapterCount,subtype,startDate,status&page[limit]=500"
        );
        for _ in 0..200 {
            let v = self.kitsu("GET", &url, None)?;
            entries.extend(v["data"].as_array().cloned().unwrap_or_default());
            included.extend(v["included"].as_array().cloned().unwrap_or_default());
            match v["links"]["next"].as_str() {
                Some(next) if !next.is_empty() => url = next.to_string(),
                _ => break,
            }
        }
        let parsed = entries
            .iter()
            .filter_map(|e| {
                let manga_id = e["relationships"]["manga"]["data"]["id"].as_str()?;
                let manga = included
                    .iter()
                    .find(|m| m["id"].as_str() == Some(manga_id) && m["type"] != "users")?;
                let r = parse_manga(manga)?;
                let a = &e["attributes"];
                let (status, progress, score) = parse_entry(a)?;
                let updated = a["updatedAt"]
                    .as_str()
                    .and_then(|t| chrono::DateTime::parse_from_rfc3339(t).ok())
                    .map(|t| t.timestamp())
                    .unwrap_or(0);
                let entry_id = e["id"].as_str().and_then(|i| i.parse().ok()).unwrap_or(0);
                crate::manual::list_entry(r, entry_id, status, progress, score, updated)
            })
            .collect();
        Ok((parsed, json!({ "data": entries, "included": included })))
    }

    /// Adds or updates the title's library entry. 🌐
    pub(crate) fn kitsu_save(
        &self,
        manga_id: &str,
        status: TrackerStatus,
        progress: u32,
        score: f64,
    ) -> Result<(TrackerStatus, u32, f64), CoreError> {
        self.kitsu_backup()?;
        let (s, reconsuming) = to_kitsu(status);
        let attributes = json!({
            "status": s,
            "reconsuming": reconsuming,
            "progress": progress,
            "ratingTwenty": rating_twenty(score),
        });
        let v = match self.kitsu_entry(manga_id)? {
            Some((id, _, _)) => self.kitsu(
                "PATCH",
                &format!("{API}/library-entries/{id}"),
                Some(&json!({ "data": { "type": "libraryEntries", "id": id, "attributes": attributes } })),
            )?,
            None => self.kitsu(
                "POST",
                &format!("{API}/library-entries"),
                Some(&json!({ "data": {
                    "type": "libraryEntries",
                    "attributes": attributes,
                    "relationships": {
                        "user": { "data": { "type": "users", "id": self.kitsu_user()?.to_string() } },
                        "media": { "data": { "type": "manga", "id": manga_id } },
                    },
                } })),
            )?,
        };
        Ok(parse_entry(&v["data"]["attributes"]).unwrap_or((
            status,
            progress,
            if score > 0.0 {
                (score * 2.0).round().clamp(2.0, 20.0) / 2.0
            } else {
                0.0
            },
        )))
    }

    /// Takes the title off the user's Kitsu list. 🌐
    pub(crate) fn kitsu_remove(&self, manga_id: &str) -> Result<(), CoreError> {
        self.kitsu_backup()?;
        if let Some((id, _, _)) = self.kitsu_entry(manga_id)? {
            self.kitsu("DELETE", &format!("{API}/library-entries/{id}"), None)?;
        }
        Ok(())
    }
}

#[uniffi::export]
impl Core {
    /// Signs in to a tracker that takes a password: Kitsu (email) or MangaUpdates (username). The
    /// password is sent to the tracker once and never stored. Returns the token for the
    /// platform's secure store, like `tracker_sign_in`. 🌐
    pub fn tracker_sign_in_password(
        &self,
        tracker: Tracker,
        username: String,
        password: String,
    ) -> Result<TrackerSignIn, CoreError> {
        match tracker {
            Tracker::Kitsu => self.kitsu_sign_in(&username, &password),
            Tracker::MangaUpdates => self.mu_sign_in(&username, &password),
            Tracker::MangaDex => Err(CoreError::Tracker(
                "MangaDex signs in with your API client too (tracker_sign_in_client)".into(),
            )),
            other => Err(CoreError::Tracker(format!(
                "{} signs in on its own page",
                other.name()
            ))),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;

    #[test]
    fn maps_statuses_scores_and_manga() {
        assert_eq!(
            kitsu_status("current", true),
            Some(TrackerStatus::Rereading)
        );
        assert_eq!(
            kitsu_status("planned", false),
            Some(TrackerStatus::Planning)
        );
        assert_eq!(to_kitsu(TrackerStatus::Rereading), ("current", true));
        assert_eq!(rating_twenty(0.0), Value::Null);
        assert_eq!(rating_twenty(7.5), json!(15));
        assert_eq!(rating_twenty(0.3), json!(2));
        assert_eq!(
            parse_entry(&json!({ "status": "on_hold", "progress": 12, "ratingTwenty": 17 })),
            Some((TrackerStatus::OnHold, 12, 8.5))
        );
        let m = json!({ "id": "11", "type": "manga", "attributes": {
            "canonicalTitle": "Yagate Kimi ni Naru",
            "titles": { "en": "Bloom Into You", "en_jp": "Yagate Kimi ni Naru", "ja_jp": "やがて君になる" },
            "abbreviatedTitles": ["Bloom Into You"],
            "posterImage": { "small": "s.jpg", "medium": "m.jpg" },
            "subtype": "manga", "chapterCount": 45, "startDate": "2015-04-27", "status": "finished" } });
        let r = parse_manga(&m).unwrap();
        assert_eq!(r.remote_id, "11");
        assert_eq!(r.alt_titles, vec!["Bloom Into You", "やがて君になる"]);
        assert_eq!(r.cover_url.as_deref(), Some("m.jpg"));
        assert_eq!(
            (r.format.as_str(), r.chapters, r.year),
            ("MANGA", 45, Some(2015))
        );
        assert_eq!(r.publishing_status, "FINISHED");
    }

    /// Signs in through a fake Kitsu, tracks a title (POST), saves (PATCH after a 401 and a
    /// token refresh), refreshes and removes it; the list is backed up before the first write.
    #[test]
    fn signs_in_tracks_saves_and_removes_on_kitsu() {
        let _guard = crate::sync::tests::TRACKER_TESTS
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let core = Core::in_memory().unwrap();
        let main = || crate::source::demo::MAIN_ID.to_string();
        core.manga_with_chapters(main(), "demo-1".into()).unwrap();
        let title_id = core
            .add_to_library(main(), "demo-1".into(), vec![])
            .unwrap();
        core.mark_read(
            main(),
            "demo-1".into(),
            vec!["demo-1-1".into(), "demo-1-2".into()],
            true,
        )
        .unwrap();

        let calls: Arc<Mutex<Vec<String>>> = Arc::default();
        let entry: Arc<Mutex<Option<Value>>> = Arc::default();
        let expired = Arc::new(Mutex::new(false));
        {
            let (calls, entry, expired) = (calls.clone(), entry.clone(), expired.clone());
            *fake_kitsu().lock().unwrap() = Some(Box::new(move |method, url, body| {
                let path = url.replace(API, "").replace(KITSU, "");
                let kind =
                    path.contains("filter[kind]=manga") || path.contains("filter%5Bkind%5D=manga");
                let label = if kind {
                    "BACKUP".to_string()
                } else {
                    format!("{method} {}", path.split('?').next().unwrap())
                };
                calls.lock().unwrap().push(label);
                if path.starts_with("/api/oauth/token") {
                    if body["grant_type"] == "password" {
                        if body["password"] != "right" {
                            return (400, json!({ "error": "invalid_grant" }));
                        }
                        return (
                            200,
                            json!({ "access_token": "k1", "refresh_token": "r1", "expires_in": 2591963 }),
                        );
                    }
                    *expired.lock().unwrap() = false;
                    return (
                        200,
                        json!({ "access_token": "k2", "refresh_token": "r2", "expires_in": 2591963 }),
                    );
                }
                if *expired.lock().unwrap() {
                    return (401, json!({ "errors": [{ "title": "Invalid token" }] }));
                }
                if path.starts_with("/users?") {
                    return (
                        200,
                        json!({ "data": [{ "id": "42", "attributes": { "name": "ntx" } }] }),
                    );
                }
                if path.starts_with("/manga?") {
                    return (
                        200,
                        json!({ "data": [{ "id": "11", "attributes": { "canonicalTitle": "Demo", "chapterCount": 0 } }] }),
                    );
                }
                if method == "GET" && path.starts_with("/library-entries?") {
                    if path.contains("filter[kind]=manga")
                        || path.contains("filter%5Bkind%5D=manga")
                    {
                        return (200, json!({ "data": [], "links": {} }));
                    }
                    let data: Vec<Value> = entry
                        .lock()
                        .unwrap()
                        .iter()
                        .map(|a| json!({ "id": "900", "attributes": a, "relationships": { "manga": { "data": { "id": "11" } } } }))
                        .collect();
                    return (
                        200,
                        json!({ "data": data, "included": [{ "id": "11", "attributes": { "chapterCount": 30 } }] }),
                    );
                }
                if method == "POST" || method == "PATCH" {
                    let a = body["data"]["attributes"].clone();
                    *entry.lock().unwrap() = Some(a.clone());
                    return (
                        if method == "POST" { 201 } else { 200 },
                        json!({ "data": { "id": "900", "attributes": a } }),
                    );
                }
                if method == "DELETE" {
                    *entry.lock().unwrap() = None;
                    return (204, Value::Null);
                }
                (404, json!({ "errors": [{ "title": "Not found" }] }))
            }));
        }

        assert!(core
            .tracker_sign_in_password(Tracker::Kitsu, "me@example.com".into(), "wrong".into())
            .is_err());
        let by_name = core
            .tracker_sign_in_password(Tracker::Kitsu, "ntx".into(), "wrong".into())
            .unwrap_err()
            .to_string();
        assert!(by_name.contains("email address"), "{by_name}");
        let signed = core
            .tracker_sign_in_password(Tracker::Kitsu, "me@example.com".into(), "right".into())
            .unwrap();
        assert_eq!(
            (signed.account.user_id, signed.account.name.as_str()),
            (42, "ntx")
        );
        assert_eq!(OAuthToken::parse(&signed.token).unwrap().access, "k1");
        assert!(!signed.token.contains("right"));

        let found = core.manual_search(Tracker::Kitsu, "Demo".into()).unwrap();
        assert_eq!((found.len(), found[0].list_status), (1, None));
        let tracked = core
            .manual_track(title_id, Tracker::Kitsu, found[0].clone(), None)
            .unwrap();
        assert_eq!(
            (tracked.status, tracked.progress),
            (TrackerStatus::Reading, 2)
        );
        let t = core
            .manual_trackers(title_id)
            .unwrap()
            .into_iter()
            .find(|t| t.tracker == Tracker::Kitsu)
            .unwrap();
        assert!(t.connected && t.entry.is_some());

        // Now on the list: search says so.
        let again = core.manual_search(Tracker::Kitsu, "Demo".into()).unwrap();
        assert_eq!(again[0].list_status, Some(TrackerStatus::Reading));

        *expired.lock().unwrap() = true;
        let saved = core
            .manual_save(title_id, Tracker::Kitsu, TrackerStatus::Rereading, 2, 7.5)
            .unwrap();
        assert_eq!((saved.status, saved.score), (TrackerStatus::Rereading, 7.5));
        assert_eq!(
            OAuthToken::parse(&tracker::token(Tracker::Kitsu).unwrap())
                .unwrap()
                .access,
            "k2"
        );
        let refreshed = core
            .manual_refresh(title_id, Tracker::Kitsu)
            .unwrap()
            .unwrap();
        assert_eq!((refreshed.chapters, refreshed.progress), (30, 2));

        core.manual_stop(title_id, Tracker::Kitsu, true).unwrap();
        let calls = calls.lock().unwrap().clone();
        assert!(calls.contains(&"POST /library-entries".to_string()));
        assert!(calls.contains(&"PATCH /library-entries/900".to_string()));
        assert!(calls.contains(&"DELETE /library-entries/900".to_string()));
        let backup = calls.iter().position(|c| c == "BACKUP").expect("backed up");
        assert!(Some(backup) < calls.iter().position(|c| c == "POST /library-entries"));
        assert_eq!(calls.iter().filter(|c| *c == "BACKUP").count(), 1);

        core.tracker_sign_out(Tracker::Kitsu).unwrap();
        *fake_kitsu().lock().unwrap() = None;
    }
}
