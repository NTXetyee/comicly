//! Shared HTTP client: reqwest blocking + rustls (ring, Mozilla roots), cookie store, gzip.
//! No telemetry: requests go only where the user's lists and sources point.
//!
//! Web sessions (B6): when a site answers with a Cloudflare challenge, the apps solve it in a
//! WebView and hand the core that WebView's cookies and User-Agent for the host. They go into the
//! shared cookie store, and the UA is forced for requests to that host (Cloudflare ties its
//! clearance cookie to the UA).

use crate::CoreError;
use reqwest::cookie::{CookieStore, Jar};
use reqwest::header::HeaderValue;
use std::collections::HashMap;
use std::sync::{Arc, OnceLock, RwLock};
use std::time::Duration;

/// Browser-like UA; many sites reject unknown clients. Sources may override it per request.
pub const SOURCE_USER_AGENT: &str = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Mobile/15E148 Safari/604.1";
/// UA for Comicly's own requests (source lists and packages).
pub const APP_USER_AGENT: &str = concat!("Comicly/", env!("CARGO_PKG_VERSION"));

pub fn client() -> &'static reqwest::blocking::Client {
    static CLIENT: OnceLock<reqwest::blocking::Client> = OnceLock::new();
    CLIENT.get_or_init(|| build().expect("HTTP client"))
}

fn build() -> reqwest::Result<reqwest::blocking::Client> {
    let mut b = reqwest::blocking::Client::builder()
        .user_agent(SOURCE_USER_AGENT)
        .cookie_provider(cookies().clone())
        .connect_timeout(Duration::from_secs(15))
        .timeout(Duration::from_secs(60));
    // Extra roots from SSL_CERT_FILE (corporate / test proxies). The Mozilla roots stay.
    if let Ok(path) = std::env::var("SSL_CERT_FILE") {
        if let Ok(pem) = std::fs::read(path) {
            if let Ok(certs) = reqwest::Certificate::from_pem_bundle(&pem) {
                for c in certs {
                    b = b.add_root_certificate(c);
                }
            }
        }
    }
    b.build()
}

pub fn net_err(e: reqwest::Error) -> CoreError {
    CoreError::Network(e.without_url().to_string())
}

/// GET with Comicly's own UA; errors on non-2xx.
pub fn get_app(url: &str) -> Result<Vec<u8>, CoreError> {
    let resp = client()
        .get(url)
        .header(reqwest::header::USER_AGENT, APP_USER_AGENT)
        .send()
        .map_err(net_err)?;
    let status = resp.status();
    if !status.is_success() {
        return Err(CoreError::Network(format!(
            "HTTP {} for {url}",
            status.as_u16()
        )));
    }
    Ok(resp.bytes().map_err(net_err)?.to_vec())
}

/// The client's cookie store. Wraps a `Jar` so it can be cleared.
pub struct Cookies(RwLock<Jar>);

impl CookieStore for Cookies {
    fn set_cookies(&self, headers: &mut dyn Iterator<Item = &HeaderValue>, url: &url::Url) {
        self.0.read().unwrap().set_cookies(headers, url)
    }
    fn cookies(&self, url: &url::Url) -> Option<HeaderValue> {
        self.0.read().unwrap().cookies(url)
    }
}

pub fn cookies() -> &'static Arc<Cookies> {
    static COOKIES: OnceLock<Arc<Cookies>> = OnceLock::new();
    COOKIES.get_or_init(|| Arc::new(Cookies(RwLock::new(Jar::default()))))
}

/// A WebView session for one host: cookies (Set-Cookie style strings) and the WebView's UA.
#[derive(Debug, Clone, PartialEq)]
pub struct WebSession {
    pub cookies: Vec<String>,
    pub user_agent: Option<String>,
}

fn sessions() -> &'static RwLock<HashMap<String, WebSession>> {
    static S: OnceLock<RwLock<HashMap<String, WebSession>>> = OnceLock::new();
    S.get_or_init(|| RwLock::new(HashMap::new()))
}

/// The session key for a URL: its host without a leading "www.".
pub fn session_host(url: &str) -> Option<String> {
    let u = url::Url::parse(url).ok()?;
    let h = u.host_str()?.to_ascii_lowercase();
    Some(h.strip_prefix("www.").unwrap_or(&h).to_string())
}

/// The session whose host is `url`'s host or a parent of it.
fn session_for(url: &url::Url) -> Option<WebSession> {
    let host = url.host_str()?.to_ascii_lowercase();
    let map = sessions().read().unwrap();
    map.iter()
        .filter(|(k, _)| host == **k || host.ends_with(&format!(".{k}")))
        .max_by_key(|(k, _)| k.len())
        .map(|(_, v)| v.clone())
}

/// Installs a WebView session: its cookies go into the cookie store, its UA is used for the host.
pub fn set_session(host: &str, url: &url::Url, session: WebSession) {
    {
        let jar = cookies().0.read().unwrap();
        for c in &session.cookies {
            jar.add_cookie_str(c, url);
        }
    }
    sessions()
        .write()
        .unwrap()
        .insert(host.to_string(), session);
}

/// Forgets sessions (all, or one host) and clears the cookie store, then restores the cookies of
/// the sessions that remain.
pub fn clear_sessions(host: Option<&str>) {
    let mut map = sessions().write().unwrap();
    match host {
        Some(h) => {
            map.remove(h);
        }
        None => map.clear(),
    }
    let jar = Jar::default();
    for (h, s) in map.iter() {
        if let Ok(u) = url::Url::parse(&format!("https://{h}/")) {
            for c in &s.cookies {
                jar.add_cookie_str(c, &u);
            }
        }
    }
    *cookies().0.write().unwrap() = jar;
}

/// The WebView UA to force for a request URL, if a session covers it.
pub fn session_user_agent(url: &url::Url) -> Option<String> {
    session_for(url).and_then(|s| s.user_agent)
}

/// Cookie and User-Agent headers to send when an app loads `url` itself (covers, pages).
pub fn image_headers(url: &str) -> Vec<(String, String)> {
    let Ok(u) = url::Url::parse(url) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    if let Some(c) = cookies()
        .cookies(&u)
        .and_then(|v| v.to_str().ok().map(String::from))
    {
        out.push(("Cookie".to_string(), c));
    }
    if let Some(ua) = session_user_agent(&u) {
        out.push(("User-Agent".to_string(), ua));
    }
    out
}

/// Whether a response is a Cloudflare (or similar) browser challenge.
pub fn is_challenge(status: u16, headers: &reqwest::header::HeaderMap, body: &[u8]) -> bool {
    if headers
        .get("cf-mitigated")
        .is_some_and(|v| v.as_bytes().eq_ignore_ascii_case(b"challenge"))
    {
        return true;
    }
    if !matches!(status, 403 | 429 | 503) {
        return false;
    }
    let server = headers
        .get("server")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("")
        .to_ascii_lowercase();
    let head = String::from_utf8_lossy(&body[..body.len().min(16 * 1024)]).to_ascii_lowercase();
    (server.contains("cloudflare") || server.contains("ddos-guard"))
        && (head.contains("challenge-platform")
            || head.contains("just a moment")
            || head.contains("cf-chl")
            || head.contains("checking your browser")
            || head.contains("ddos-guard"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sessions_and_challenges() {
        let url = url::Url::parse("https://sessions-test.example/a").unwrap();
        set_session(
            "sessions-test.example",
            &url,
            WebSession {
                cookies: vec!["cf_clearance=abc; Path=/".into()],
                user_agent: Some("WebViewUA/1".into()),
            },
        );
        let h = image_headers("https://cdn.sessions-test.example/p.jpg");
        assert!(h.contains(&("User-Agent".into(), "WebViewUA/1".into())));
        let h = image_headers("https://sessions-test.example/x");
        assert!(h
            .iter()
            .any(|(k, v)| k == "Cookie" && v.contains("cf_clearance=abc")));
        assert_eq!(
            session_host("https://www.Example.com/x").as_deref(),
            Some("example.com")
        );
        clear_sessions(Some("sessions-test.example"));
        assert!(image_headers("https://sessions-test.example/x").is_empty());

        let mut headers = reqwest::header::HeaderMap::new();
        headers.insert("server", HeaderValue::from_static("cloudflare"));
        assert!(is_challenge(
            403,
            &headers,
            b"<title>Just a moment...</title>"
        ));
        assert!(!is_challenge(403, &headers, b"<p>Forbidden</p>"));
        assert!(!is_challenge(
            200,
            &headers,
            b"<title>Just a moment...</title>"
        ));
        let mut h2 = reqwest::header::HeaderMap::new();
        h2.insert("cf-mitigated", HeaderValue::from_static("challenge"));
        assert!(is_challenge(200, &h2, b""));
    }
}
