//! Per-source request rate limit (`net::set_rate_limit`): at most `permits` requests per
//! `period`. Requests over the limit wait.

use std::collections::VecDeque;
use std::sync::Mutex;
use std::time::{Duration, Instant};

pub struct RateLimit {
    permits: usize,
    period: Duration,
    sent: Mutex<VecDeque<Instant>>,
}

impl RateLimit {
    /// unit: 0 seconds, 1 minutes, 2 hours. Returns None for a non-positive limit.
    pub fn new(permits: i32, period: i32, unit: i32) -> Option<std::sync::Arc<Self>> {
        if permits <= 0 || period <= 0 {
            return None;
        }
        let secs = period as u64
            * match unit {
                1 => 60,
                2 => 3600,
                _ => 1,
            };
        Some(std::sync::Arc::new(Self {
            permits: permits as usize,
            period: Duration::from_secs(secs),
            sent: Mutex::new(VecDeque::new()),
        }))
    }

    /// Blocks until a request may be sent, then records it.
    pub fn acquire(&self, _url: &url::Url) {
        loop {
            let wait = {
                let mut sent = self.sent.lock().unwrap();
                let now = Instant::now();
                while sent
                    .front()
                    .is_some_and(|t| now.duration_since(*t) >= self.period)
                {
                    sent.pop_front();
                }
                if sent.len() < self.permits {
                    sent.push_back(now);
                    return;
                }
                self.period - now.duration_since(*sent.front().unwrap())
            };
            std::thread::sleep(wait);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn limits_requests() {
        let r = RateLimit::new(2, 1, 0).unwrap();
        let u = url::Url::parse("https://example.com").unwrap();
        let start = Instant::now();
        r.acquire(&u);
        r.acquire(&u);
        assert!(start.elapsed() < Duration::from_millis(200));
        r.acquire(&u);
        assert!(start.elapsed() >= Duration::from_millis(900));
        assert!(RateLimit::new(0, 1, 0).is_none());
    }
}
