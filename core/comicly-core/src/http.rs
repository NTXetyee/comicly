//! Shared HTTP client: reqwest blocking + rustls (ring, Mozilla roots), cookie store, gzip/br.
//! No telemetry: requests go only where the user's lists and sources point.

use crate::CoreError;
use std::sync::OnceLock;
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
        .cookie_store(true)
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
