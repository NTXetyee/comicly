# Core status

Main has core **0.2.7** (M1). M2 work is parked on three stacked branches, not merged (owner paused M2).

## Parked branches (merged 2026-12-15 into `windows/m2`, then 0.2.11)
No longer parked: `core/m2-downloads` (with the two below it) is merged into `windows/m2` for Windows M2, plus
0.2.11 (clippy 1.98 fix, no API change). It reaches `main` with that branch. The table stays for the record.

| # | Branch | Core | Migration | Contains |
|---|---|---|---|---|
| 1 | `core/webview` | 0.2.8 | 4 (`web_session`) | B6 in-app browser support: `CoreError::Challenge(url)`, `set_web_session` / `web_sessions` / `clear_web_sessions`; cookie + UA reuse for source and image requests |
| 2 | `core/m2-reader` | 0.2.9 | 5 (`chapter`, `chapter_progress`, title viewer/mode) | M2 reader: stored chapters, `record_progress`, `mark_read`, `resume_point`, `adjacent_chapters`, reading mode per title, real `unread_count` |
| 3 | `core/m2-downloads` | 0.2.10 | 6 (`download`, `downloaded`) | M2 downloads: queue + worker, offline `pages()`, `downloaded_count`, download events |

Each branch contains the one before it, so merging `core/m2-downloads` alone brings all three; merge them one
by one to keep the history readable. The migrations must land in this order (4 → 5 → 6). Breaking for the apps:
exhaustive matches on `CoreError` (new `Challenge`) and `CoreEvent` (new download events) need the new cases.
All three were current with main (no core/ changes on main since) and green in CI when parked. Details per
version are in `docs/core-api.md` (changelog, "B6", "M2 reader", "M2 downloads").

## Done
- **Step 1: API.** Full M1 surface (see `docs/core-api.md`, "M1 surface"): onboarding, source lists
  (none pre-added, owner decision 21), available/installed sources with install/update/uninstall/sideload,
  preferred source and order, listings, filters (Aidoku model), browse/search, global search (plain and
  streaming), details/chapters, add/remove library, title folders, image requests, history (honours
  incognito). Migration 2 adds the tables; migration 1 is unchanged and an M0 database upgrades in place.
  Backed by a `Source` trait; a deterministic demo source comes with `Core::in_memory()` /
  `CoreConfig.demo_sources`.
- **Step 2: WASM runtime.** Aidoku sources (current aidoku-rs API, `.aix` packages) run on wasmi.
  Host imports std, net, html (scraper), defaults, env are ported from the aidoku-rs test runner
  (MIT, `core/NOTICE`). `js`, `canvas` and unknown imports are stubs that log and return error codes.
  Networking: shared reqwest blocking client (rustls + ring, webpki roots, `SSL_CERT_FILE` extra roots),
  cookie store, gzip/brotli, per-source rate limits, Safari-like UA. Defaults are seeded from
  settings.json and persisted per source.
- **Step 3: wiring.** Install/update/uninstall from lists, browse, search, details, chapters and
  image_request go through the runtime. Tested end to end with Aidoku's example source (fixture in
  `comicly-core/tests/fixtures`, MIT) and with list install/update over a local HTTP server.
- **Step 4: targets.** `core.yml` has Android (cargo-ndk, arm64-v8a/armeabi-v7a/x86_64), iOS
  (aarch64-apple-ios and -sim on macOS), Windows (x64 build, ARM64 check) jobs, and generates
  Swift, Kotlin and C# bindings.

- **Live test** passed against a real list and source (search 1.4 s, details + chapters 0.6 s, pages 0.4 s,
  headers, library, history). It now reads the list and source from env vars and names none.
- **M2 groundwork:** `pages()` through the `Source` trait (WASM, demo), with per-page headers.

- **B6 (0.2.8):** challenge detection (`CoreError::Challenge(url)`) and web sessions (cookies + UA from the
  apps' WebView, persisted, applied to source and image requests). Tested end to end with a small test source
  (`tests/fixtures/net-test-source`, built with aidoku-rs) against a local fake Cloudflare server.

- **M2 reader core (0.2.9):** stored chapters, page progress, read/unread, unread counts, resume point,
  previous/next chapter (skipping other scanlators' versions), reading mode per title (override → source
  viewer → right to left). Migration 5.

- **M2 downloads (0.2.10):** queue (enqueue, pause/resume, cancel, retry, reorder), one background worker,
  3 images at a time with retries, atomic chapter folders with a manifest, offline `pages()` from disk,
  downloaded counts and sizes, events. Challenges pause the queue. Migration 6.

## Not done / known gaps
- Sources that need JavaScript, a WebView (e.g. Cloudflare challenges) or canvas fail on the affected
  calls. HTML mutation imports (`set_text`, `remove`, …) return errors, as in the upstream runner.
- Home layouts (`get_home`), source settings UI, page lists (M2) are not exposed yet.
- Android and Windows builds could not run in this container (no NDK / Windows SDK; dl.google.com is
  blocked), so they are verified in CI only.
- Binary size (`core/size`, 0.2.3), Linux x86_64 release `.so`, raw / fully stripped:
  | Step | Raw | Stripped |
  |---|---|---|
  | 0.2.2 baseline | 14.47 MB | 12.28 MB |
  | wasmi without `wat`/`memory64` | 13.45 MB | 11.51 MB |
  | reqwest without http2, brotli, charset | 12.38 MB | 10.63 MB |
  | chrono-tz replaced by a built-in zone table | 10.48 MB | 8.73 MB |
  | (not applied) `panic = "abort"` | 9.52 MB | 8.08 MB |
  `panic = "abort"` is not applied: UniFFI turns Rust panics into exceptions the apps can catch; with abort
  a host-side bug while running a source would crash the app. `opt-level = "s"` made it bigger.
  The zone table covers fixed-offset zones, US/EU DST rules, abbreviations and numeric offsets; other
  zones are read as UTC. Remaining big parts: SQLite (~0.7 MB), wasmi + wasmparser (~0.8 MB),
  rustls + ring (~1 MB).

## Next
- Fix the gaps the compat survey finds (js stubs, Madara-style sources, JSON-vs-HTML responses).
