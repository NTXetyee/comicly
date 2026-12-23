//! M3: MangaUpdates, a tracker edited by hand (design 3.3, M6–M8), like Kitsu in `kitsu.rs`.
//!
//! MangaUpdates signs in with the account's username and password (`PUT /account/login`) and
//! answers with a session token. The password goes to MangaUpdates once and is never stored;
//! the token blob {access} goes to the platform's secure store. There is no client id or
//! secret. The session token has no refresh: a 401 means signing in again.
//!
//! A title's list entry is the series on one of the user's lists: the list says the status
//! (0 reading, 1 wish, 2 complete, 3 unfinished, 4 on hold) and `status.chapter` the progress.
//! The score is the user's own rating of the series (1–10), a separate call.

use crate::manual::{ManualSearchResult, OAuthToken};
use crate::tracker::{self, Tracker, TrackerAccount, TrackerEntry, TrackerSignIn, TrackerStatus};
use crate::{http, Core, CoreError, CoreEvent};
use serde_json::{json, Value};
#[cfg(test)]
use std::sync::{Mutex, OnceLock};

const API: &str = "https://api.mangaupdates.com/v1";

/// The default lists' ids.
const READING: i64 = 0;
const WISH: i64 = 1;
const COMPLETE: i64 = 2;
const UNFINISHED: i64 = 3;
const ON_HOLD: i64 = 4;

/// Tests answer MangaUpdates calls here: (method, url, body) -> (HTTP status, body).
#[cfg(test)]
pub(crate) type FakeMangaUpdates = Box<dyn Fn(&str, &str, &Value) -> (u16, Value) + Send>;
#[cfg(test)]
pub(crate) fn fake_mangaupdates() -> &'static Mutex<Option<FakeMangaUpdates>> {
    static F: OnceLock<Mutex<Option<FakeMangaUpdates>>> = OnceLock::new();
    F.get_or_init(|| Mutex::new(None))
}

/// One MangaUpdates call, JSON both ways.
fn call(
    method: &str,
    url: &str,
    bearer: Option<&str>,
    body: Option<&Value>,
) -> Result<(u16, Value), CoreError> {
    #[cfg(test)]
    {
        let _ = bearer;
        let f = fake_mangaupdates().lock().unwrap();
        let f = f
            .as_ref()
            .expect("tests must not reach MangaUpdates: set mangaupdates::fake_mangaupdates()");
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
            req = req
                .header(reqwest::header::CONTENT_TYPE, "application/json")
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
        return CoreError::TrackerSignedOut("MangaUpdates".into());
    }
    let msg = v["reason"]
        .as_str()
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("HTTP {status}"));
    CoreError::Tracker(format!("MangaUpdates: {msg}"))
}

/// Status of a series on list `list_id`. Custom lists (id 100+) count as reading.
pub(crate) fn mu_status(list_id: i64) -> TrackerStatus {
    match list_id {
        WISH => TrackerStatus::Planning,
        COMPLETE => TrackerStatus::Completed,
        UNFINISHED => TrackerStatus::Dropped,
        ON_HOLD => TrackerStatus::OnHold,
        _ => TrackerStatus::Reading,
    }
}

/// The list for a status. MangaUpdates has no re-reading list; a re-read goes to Reading.
pub(crate) fn to_mu(s: TrackerStatus) -> i64 {
    match s {
        TrackerStatus::Reading | TrackerStatus::Rereading => READING,
        TrackerStatus::Planning => WISH,
        TrackerStatus::Completed => COMPLETE,
        TrackerStatus::Dropped => UNFINISHED,
        TrackerStatus::OnHold => ON_HOLD,
    }
}

/// A series id as MangaUpdates sends it (a number, sometimes as text).
fn id_of(v: &Value) -> Option<String> {
    v.as_i64()
        .map(|i| i.to_string())
        .or_else(|| v.as_str().filter(|s| !s.is_empty()).map(str::to_string))
}

/// A search result's record.
pub(crate) fn parse_series(r: &Value) -> Option<ManualSearchResult> {
    let id = id_of(&r["series_id"])?;
    let title = r["title"].as_str().unwrap_or_default().to_string();
    let mut alt_titles: Vec<String> = Vec::new();
    for t in r["associated"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|a| a["title"].as_str())
    {
        if !t.is_empty() && t != title && !alt_titles.iter().any(|x| x == t) {
            alt_titles.push(t.to_string());
        }
    }
    let image = &r["image"]["url"];
    Some(ManualSearchResult {
        tracker: Tracker::MangaUpdates,
        remote_id: id,
        title,
        alt_titles,
        cover_url: image["original"]
            .as_str()
            .or_else(|| image["thumb"].as_str())
            .filter(|s| !s.is_empty())
            .map(str::to_string),
        format: r["type"]
            .as_str()
            .unwrap_or_default()
            .to_ascii_uppercase()
            .replace(' ', "_"),
        // Only a finished series has a chapter count that means "the end".
        chapters: if r["completed"].as_bool() == Some(true) {
            r["latest_chapter"].as_u64().unwrap_or(0) as u32
        } else {
            0
        },
        year: r["year"]
            .as_str()
            .and_then(|y| y.get(..4))
            .and_then(|y| y.parse().ok())
            .or_else(|| r["year"].as_i64().map(|y| y as i32)),
        publishing_status: match r["completed"].as_bool() {
            Some(true) => "FINISHED".into(),
            Some(false) => "RELEASING".into(),
            None => String::new(),
        },
        list_status: None,
        list_progress: 0,
        list_score: 0.0,
    })
}

/// A list entry's (status, progress).
pub(crate) fn parse_list_entry(v: &Value) -> Option<(TrackerStatus, u32)> {
    let list = v["list_id"].as_i64()?;
    Some((
        mu_status(list),
        v["status"]["chapter"].as_u64().unwrap_or(0) as u32,
    ))
}

/// One result of a list search: `{record: {series, list_id, status}, metadata: {series,
/// user_rating}}` (the record alone is accepted too).
pub(crate) fn parse_list_item(v: &Value, list_id: i64) -> Option<TrackerEntry> {
    let record = if v["record"].is_object() {
        &v["record"]
    } else {
        v
    };
    let series = &record["series"];
    let id = id_of(&series["id"]).or_else(|| id_of(&v["metadata"]["series"]["series_id"]))?;
    let title = series["title"]
        .as_str()
        .or_else(|| v["metadata"]["series"]["title"].as_str())
        .unwrap_or_default()
        .to_string();
    let status = mu_status(record["list_id"].as_i64().unwrap_or(list_id));
    let progress = record["status"]["chapter"].as_u64().unwrap_or(0) as u32;
    let score = v["metadata"]["user_rating"].as_f64().unwrap_or(0.0);
    let r = ManualSearchResult {
        tracker: Tracker::MangaUpdates,
        remote_id: id,
        title,
        alt_titles: Vec::new(),
        cover_url: None,
        format: String::new(),
        chapters: 0,
        year: None,
        publishing_status: String::new(),
        list_status: None,
        list_progress: 0,
        list_score: 0.0,
    };
    let updated = record["time_added"]["timestamp"].as_i64().unwrap_or(0);
    crate::manual::list_entry(r, 0, status, progress, score, updated)
}

impl Core {
    /// Signs in to MangaUpdates with username and password. The password is sent to
    /// MangaUpdates and forgotten; the session token comes back for the secure store. 🌐
    pub(crate) fn mu_sign_in(
        &self,
        username: &str,
        password: &str,
    ) -> Result<TrackerSignIn, CoreError> {
        if username.trim().is_empty() || password.is_empty() {
            return Err(CoreError::Tracker(
                "enter your MangaUpdates username and password".into(),
            ));
        }
        let (status, v) = call(
            "PUT",
            &format!("{API}/account/login"),
            None,
            Some(&json!({ "username": username.trim(), "password": password })),
        )?;
        let token = v["context"]["session_token"]
            .as_str()
            .filter(|t| !t.is_empty());
        let Some(token) = token.filter(|_| (200..300).contains(&status)) else {
            if (400..500).contains(&status) {
                return Err(CoreError::Tracker(
                    "MangaUpdates didn't accept that username or password".into(),
                ));
            }
            let why = v["reason"]
                .as_str()
                .filter(|s| !s.is_empty())
                .map(str::to_string)
                .unwrap_or_else(|| format!("HTTP {status}"));
            return Err(CoreError::Tracker(format!(
                "MangaUpdates sign-in failed: {why}"
            )));
        };
        let account = me(token, v["context"]["uid"].as_i64())?;
        let blob = OAuthToken {
            access: token.to_string(),
            refresh: String::new(),
            expires_at: 0,
        }
        .blob();
        tracker::set_token(Tracker::MangaUpdates, Some(blob.clone()));
        {
            let db = self.db.lock().unwrap();
            crate::sync::switch_account(&db, Tracker::MangaUpdates, account.user_id)?;
            tracker::save_account(&db, Some(&account), Tracker::MangaUpdates)?;
        }
        self.emit(CoreEvent::TrackersChanged);
        Ok(TrackerSignIn {
            account,
            token: blob,
        })
    }

    /// An authenticated MangaUpdates call. A 401 signs out (there is no refresh). Some calls
    /// answer 404 for "not on a list"; they get (404, body) back.
    fn mu(&self, method: &str, url: &str, body: Option<&Value>) -> Result<(u16, Value), CoreError> {
        self.signed_in(Tracker::MangaUpdates)?;
        let access = tracker::token(Tracker::MangaUpdates)
            .and_then(|b| OAuthToken::parse(&b))
            .map(|t| t.access)
            .ok_or_else(|| CoreError::TrackerSignedOut("MangaUpdates".into()))?;
        let (status, v) = call(method, url, Some(&access), body)?;
        if status == 404 {
            return Ok((status, v));
        }
        if !(200..300).contains(&status) {
            return Err(api_error(status, &v));
        }
        Ok((status, v))
    }

    fn mu_ok(&self, method: &str, url: &str, body: Option<&Value>) -> Result<Value, CoreError> {
        let (status, v) = self.mu(method, url, body)?;
        if status == 404 {
            return Err(api_error(status, &v));
        }
        Ok(v)
    }

    /// Searches MangaUpdates, with the user's list state for each result. 🌐
    pub(crate) fn mu_search(&self, query: &str) -> Result<Vec<ManualSearchResult>, CoreError> {
        let q: String = query.trim().chars().take(100).collect();
        if q.chars().count() < 2 {
            return Ok(Vec::new());
        }
        let v = self.mu_ok(
            "POST",
            &format!("{API}/series/search"),
            Some(&json!({ "search": q, "perpage": 15, "filter_types": ["drama cd", "novel"] })),
        )?;
        let mut results: Vec<ManualSearchResult> = v["results"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|r| parse_series(&r["record"]))
            .collect();
        // Which of them are on the user's lists (best effort, the first few: one call each).
        for r in results.iter_mut().take(5) {
            if let Ok(Some((s, p, sc))) = self.mu_entry(&r.remote_id) {
                r.list_status = Some(s);
                r.list_progress = p;
                r.list_score = sc;
            }
        }
        Ok(results)
    }

    /// The user's entry for a series: (status, progress, score), None when on no list. 🌐
    pub(crate) fn mu_entry(
        &self,
        series_id: &str,
    ) -> Result<Option<(TrackerStatus, u32, f64)>, CoreError> {
        let (status, v) = self.mu("GET", &format!("{API}/lists/series/{series_id}"), None)?;
        if status == 404 {
            return Ok(None);
        }
        let Some((s, p)) = parse_list_entry(&v) else {
            return Ok(None);
        };
        Ok(Some((s, p, self.mu_rating(series_id)?)))
    }

    /// The user's rating of a series (0 when none).
    fn mu_rating(&self, series_id: &str) -> Result<f64, CoreError> {
        let (status, v) = self.mu("GET", &format!("{API}/series/{series_id}/rating"), None)?;
        Ok(if status == 404 {
            0.0
        } else {
            v["rating"].as_f64().unwrap_or(0.0)
        })
    }

    /// Chapters a finished series has (0 when ongoing or unknown). 🌐
    pub(crate) fn mu_chapters(&self, series_id: &str) -> u32 {
        match self.mu("GET", &format!("{API}/series/{series_id}"), None) {
            Ok((200..=299, v)) if v["completed"].as_bool() == Some(true) => {
                v["latest_chapter"].as_u64().unwrap_or(0) as u32
            }
            _ => 0,
        }
    }

    /// Decision 25: every list is saved before the first change of the day is sent. Nothing is
    /// sent when the backup fails.
    fn mu_backup(&self) -> Result<(), CoreError> {
        let account = self.signed_in(Tracker::MangaUpdates)?;
        if crate::sync::backed_up_today(Tracker::MangaUpdates, account.user_id) {
            return Ok(());
        }
        let (_, raw) = self.mu_list_raw()?;
        crate::sync::write_backup(self, &account, &raw)?;
        crate::sync::note_backup(Tracker::MangaUpdates, account.user_id);
        Ok(())
    }

    /// Every list's series, parsed, and the raw answer (for backups). The list search gives the
    /// series id and name, the list, the chapter and (in `metadata`) the user's rating. 🌐
    pub(crate) fn mu_list_raw(&self) -> Result<(Vec<TrackerEntry>, Value), CoreError> {
        let lists = self.mu_ok("GET", &format!("{API}/lists"), None)?;
        let mut ids: Vec<i64> = lists
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|l| l["list_id"].as_i64())
            .collect();
        for d in [READING, WISH, COMPLETE, UNFINISHED, ON_HOLD] {
            if !ids.contains(&d) {
                ids.push(d);
            }
        }
        let mut saved = Vec::new();
        let mut parsed = Vec::new();
        let mut seen = std::collections::HashSet::new();
        for id in ids {
            let mut entries = Vec::new();
            for page in 1..=200 {
                let v = self.mu_ok(
                    "POST",
                    &format!("{API}/lists/{id}/search"),
                    Some(&json!({ "page": page, "perpage": 100 })),
                )?;
                let got = v["results"].as_array().cloned().unwrap_or_default();
                let n = got.len();
                entries.extend(got);
                let total = v["total_hits"].as_u64().unwrap_or(0) as usize;
                if n == 0 || entries.len() >= total {
                    break;
                }
            }
            for e in &entries {
                if let Some(t) = parse_list_item(e, id) {
                    if seen.insert(t.media_id) {
                        parsed.push(t);
                    }
                }
            }
            saved.push(json!({ "list_id": id, "entries": entries }));
        }
        Ok((parsed, json!({ "lists": lists, "series": saved })))
    }

    /// Puts the series on the status's list with the progress, and sets the rating. 🌐
    pub(crate) fn mu_save(
        &self,
        series_id: &str,
        status: TrackerStatus,
        progress: u32,
        score: f64,
    ) -> Result<(TrackerStatus, u32, f64), CoreError> {
        self.mu_backup()?;
        let id: i64 = series_id
            .parse()
            .map_err(|_| CoreError::Tracker(format!("MangaUpdates: bad series id {series_id}")))?;
        let item = json!([{
            "series": { "id": id },
            "list_id": to_mu(status),
            "status": { "chapter": progress },
        }]);
        let on_list = self.mu_entry_list(series_id)?.is_some();
        let path = if on_list {
            "lists/series/update"
        } else {
            "lists/series"
        };
        self.mu_ok("POST", &format!("{API}/{path}"), Some(&item))?;
        let score = if score > 0.0 {
            score.round().clamp(1.0, 10.0)
        } else {
            0.0
        };
        let rating_url = format!("{API}/series/{series_id}/rating");
        if score > 0.0 {
            self.mu_ok("PUT", &rating_url, Some(&json!({ "rating": score })))?;
        } else if on_list {
            // No score: clear an old rating (404 when there was none).
            self.mu("DELETE", &rating_url, None)?;
        }
        Ok((mu_status(to_mu(status)), progress, score))
    }

    /// The list the series is on, without the rating call.
    fn mu_entry_list(&self, series_id: &str) -> Result<Option<i64>, CoreError> {
        let (status, v) = self.mu("GET", &format!("{API}/lists/series/{series_id}"), None)?;
        Ok(if status == 404 {
            None
        } else {
            v["list_id"].as_i64()
        })
    }

    /// Takes the series off the user's lists. 🌐
    pub(crate) fn mu_remove(&self, series_id: &str) -> Result<(), CoreError> {
        self.mu_backup()?;
        let id: i64 = series_id
            .parse()
            .map_err(|_| CoreError::Tracker(format!("MangaUpdates: bad series id {series_id}")))?;
        if self.mu_entry_list(series_id)?.is_some() {
            self.mu_ok(
                "POST",
                &format!("{API}/lists/series/delete"),
                Some(&json!([id])),
            )?;
        }
        Ok(())
    }
}

fn me(token: &str, uid: Option<i64>) -> Result<TrackerAccount, CoreError> {
    let (status, v) = call("GET", &format!("{API}/account/profile"), Some(token), None)?;
    if !(200..300).contains(&status) {
        return Err(api_error(status, &v));
    }
    let user_id = v["user_id"]
        .as_i64()
        .or(uid)
        .ok_or_else(|| CoreError::Tracker("MangaUpdates didn't say who signed in".into()))?;
    Ok(TrackerAccount {
        tracker: Tracker::MangaUpdates,
        user_id,
        name: v["username"].as_str().unwrap_or_default().to_string(),
        avatar_url: v["avatar"]["url"]
            .as_str()
            .filter(|s| !s.is_empty())
            .map(str::to_string),
        expires_at: None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;

    #[test]
    fn maps_lists_and_series() {
        assert_eq!(mu_status(1), TrackerStatus::Planning);
        assert_eq!(mu_status(3), TrackerStatus::Dropped);
        assert_eq!(mu_status(101), TrackerStatus::Reading);
        assert_eq!(to_mu(TrackerStatus::Rereading), READING);
        assert_eq!(to_mu(TrackerStatus::OnHold), ON_HOLD);
        assert_eq!(
            parse_list_entry(&json!({ "list_id": 2, "status": { "volume": 3, "chapter": 45 } })),
            Some((TrackerStatus::Completed, 45))
        );
        let r = json!({ "series_id": 55099564912_i64, "title": "Yagate Kimi ni Naru",
            "associated": [{ "title": "Bloom Into You" }, { "title": "Yagate Kimi ni Naru" }],
            "image": { "url": { "original": "o.jpg", "thumb": "t.jpg" } },
            "type": "Manga", "year": "2015", "completed": true, "latest_chapter": 45 });
        let s = parse_series(&r).unwrap();
        assert_eq!(s.remote_id, "55099564912");
        assert_eq!(s.alt_titles, vec!["Bloom Into You"]);
        assert_eq!(s.cover_url.as_deref(), Some("o.jpg"));
        assert_eq!(
            (s.format.as_str(), s.chapters, s.year),
            ("MANGA", 45, Some(2015))
        );
        assert_eq!(s.publishing_status, "FINISHED");
        let ongoing = parse_series(
            &json!({ "series_id": 1, "title": "X", "completed": false, "latest_chapter": 9 }),
        )
        .unwrap();
        assert_eq!(
            (ongoing.chapters, ongoing.publishing_status.as_str()),
            (0, "RELEASING")
        );
    }

    /// Signs in through a fake MangaUpdates, tracks a title (add), saves (update + rating),
    /// refreshes and removes it; the lists are backed up once, before the first write.
    #[test]
    fn signs_in_tracks_saves_and_removes_on_mangaupdates() {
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
        // (list id, chapter), rating
        let entry: Arc<Mutex<Option<(i64, u64)>>> = Arc::default();
        let rating: Arc<Mutex<Option<f64>>> = Arc::default();
        {
            let (calls, entry, rating) = (calls.clone(), entry.clone(), rating.clone());
            *fake_mangaupdates().lock().unwrap() = Some(Box::new(move |method, url, body| {
                let path = url.replace(API, "");
                calls.lock().unwrap().push(format!("{method} {path}"));
                if path == "/account/login" {
                    if body["password"] != "right" {
                        return (
                            401,
                            json!({ "status": "exception", "reason": "Invalid credentials" }),
                        );
                    }
                    return (
                        200,
                        json!({ "status": "success", "context": { "session_token": "s1", "uid": 77 } }),
                    );
                }
                if path == "/account/profile" {
                    return (
                        200,
                        json!({ "user_id": 77, "username": "ntx", "avatar": { "url": "a.png" } }),
                    );
                }
                if path == "/series/search" {
                    return (
                        200,
                        json!({ "results": [{ "record": { "series_id": 123, "title": "Demo", "completed": true, "latest_chapter": 30 } }] }),
                    );
                }
                if path == "/lists" {
                    return (
                        200,
                        json!([{ "list_id": 0, "title": "Reading List" }, { "list_id": 101, "title": "Mine" }]),
                    );
                }
                if path.ends_with("/search") && path.starts_with("/lists/") {
                    return (200, json!({ "total_hits": 0, "results": [] }));
                }
                if path == "/lists/series/123" {
                    return match *entry.lock().unwrap() {
                        Some((l, c)) => (
                            200,
                            json!({ "list_id": l, "series": { "id": 123 }, "status": { "chapter": c } }),
                        ),
                        None => (
                            404,
                            json!({ "status": "exception", "reason": "Not on list" }),
                        ),
                    };
                }
                if path == "/lists/series" || path == "/lists/series/update" {
                    let it = &body[0];
                    *entry.lock().unwrap() = Some((
                        it["list_id"].as_i64().unwrap(),
                        it["status"]["chapter"].as_u64().unwrap(),
                    ));
                    return (200, json!({ "status": "success" }));
                }
                if path == "/lists/series/delete" {
                    assert_eq!(body, &json!([123]));
                    *entry.lock().unwrap() = None;
                    return (200, json!({ "status": "success" }));
                }
                if path == "/series/123/rating" {
                    return match method {
                        "PUT" => {
                            *rating.lock().unwrap() = body["rating"].as_f64();
                            (200, json!({ "status": "success" }))
                        }
                        "DELETE" => {
                            let had = rating.lock().unwrap().take();
                            if had.is_some() {
                                (200, json!({}))
                            } else {
                                (404, json!({}))
                            }
                        }
                        _ => match *rating.lock().unwrap() {
                            Some(r) => (200, json!({ "rating": r })),
                            None => (404, json!({ "reason": "No rating" })),
                        },
                    };
                }
                if path == "/series/123" {
                    return (
                        200,
                        json!({ "series_id": 123, "completed": true, "latest_chapter": 30 }),
                    );
                }
                (404, json!({ "reason": "Not found" }))
            }));
        }

        let wrong = core
            .tracker_sign_in_password(Tracker::MangaUpdates, "ntx".into(), "wrong".into())
            .unwrap_err()
            .to_string();
        assert!(wrong.contains("username or password"), "{wrong}");
        let signed = core
            .tracker_sign_in_password(Tracker::MangaUpdates, "ntx".into(), "right".into())
            .unwrap();
        assert_eq!(
            (signed.account.user_id, signed.account.name.as_str()),
            (77, "ntx")
        );
        assert_eq!(OAuthToken::parse(&signed.token).unwrap().access, "s1");
        assert!(!signed.token.contains("right"));

        let found = core
            .manual_search(Tracker::MangaUpdates, "Demo".into())
            .unwrap();
        assert_eq!((found.len(), found[0].list_status), (1, None));
        let tracked = core
            .manual_track(title_id, Tracker::MangaUpdates, found[0].clone(), None)
            .unwrap();
        assert_eq!(
            (tracked.status, tracked.progress, tracked.chapters),
            (TrackerStatus::Reading, 2, 30)
        );
        assert_eq!(*entry.lock().unwrap(), Some((READING, 2)));

        let again = core
            .manual_search(Tracker::MangaUpdates, "Demo".into())
            .unwrap();
        assert_eq!(again[0].list_status, Some(TrackerStatus::Reading));

        let saved = core
            .manual_save(
                title_id,
                Tracker::MangaUpdates,
                TrackerStatus::OnHold,
                2,
                7.6,
            )
            .unwrap();
        assert_eq!((saved.status, saved.score), (TrackerStatus::OnHold, 8.0));
        assert_eq!(*rating.lock().unwrap(), Some(8.0));
        assert_eq!(*entry.lock().unwrap(), Some((ON_HOLD, 2)));

        let refreshed = core
            .manual_refresh(title_id, Tracker::MangaUpdates)
            .unwrap()
            .unwrap();
        assert_eq!(
            (
                refreshed.status,
                refreshed.progress,
                refreshed.score,
                refreshed.chapters
            ),
            (TrackerStatus::OnHold, 2, 8.0, 30)
        );

        core.manual_stop(title_id, Tracker::MangaUpdates, true)
            .unwrap();
        assert!(entry.lock().unwrap().is_none());
        let calls = calls.lock().unwrap().clone();
        assert!(calls.contains(&"POST /lists/series".to_string()));
        assert!(calls.contains(&"POST /lists/series/update".to_string()));
        assert!(calls.contains(&"POST /lists/series/delete".to_string()));
        // Every list (the defaults and the custom one) was saved once, before the first add.
        let backup = calls
            .iter()
            .position(|c| c == "POST /lists/0/search")
            .expect("backed up");
        assert!(calls.contains(&"POST /lists/101/search".to_string()));
        assert!(calls.contains(&"POST /lists/4/search".to_string()));
        assert!(Some(backup) < calls.iter().position(|c| c == "POST /lists/series"));
        assert_eq!(
            calls
                .iter()
                .filter(|c| *c == "POST /lists/0/search")
                .count(),
            1
        );

        // A dead session signs out instead of failing quietly.
        *fake_mangaupdates().lock().unwrap() = Some(Box::new(|_, _, _| {
            (401, json!({ "reason": "Unauthorized" }))
        }));
        assert!(matches!(
            core.manual_search(Tracker::MangaUpdates, "Demo".into()),
            Err(CoreError::TrackerSignedOut(_))
        ));

        core.tracker_sign_out(Tracker::MangaUpdates).unwrap();
        *fake_mangaupdates().lock().unwrap() = None;
    }
}
