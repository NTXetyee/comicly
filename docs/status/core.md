# Core status

Branch `core/m1-runtime` (off main), core **0.2.2** (milestone M1). Step 1 (0.2.0) is merged.

## Done
- **Step 1: API.** Full M1 surface (see `docs/core-api.md`, "M1 surface"): onboarding, source lists
  (Comicly Official pre-added), available/installed sources with install/update/uninstall/sideload,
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

## Not done / known gaps
- **No real source tested yet.** `NTXetyee/comicly-sources` `index.min.json` is still 404 (the first source
  will be `en.mangadex`; Comix is dropped). A live test is ready:
  `cargo test --test live -- --ignored --nocapture` (refresh lists, install `en.mangadex`, search, details +
  chapters, add to a folder, history). `COMICLY_LIVE_LIST` / `COMICLY_LIVE_SOURCE` / `COMICLY_LIVE_QUERY`
  point it elsewhere. Running it against Aidoku's community MangaDex build was blocked by this session's
  auto-mode permissions (it downloads and runs a third-party package); it needs the owner's approval or a CI run.
- Sources that need JavaScript, a WebView (e.g. Cloudflare challenges) or canvas fail on the affected
  calls. HTML mutation imports (`set_text`, `remove`, …) return errors, as in the upstream runner.
- Home layouts (`get_home`), source settings UI, page lists (M2) are not exposed yet.
- Android and Windows builds could not run in this container (no NDK / Windows SDK; dl.google.com is
  blocked), so they are verified in CI only.
- Release `libcomicly_core.so` is about 14.5 MB on Linux x86_64 (8.1 MB before the runtime).
  `opt-level = "s"` doesn't help (15.0 MB with LTO), so the release profile stays as is.

## Next
- Run the live test as soon as MangaDex is published in Comicly Official; fix whatever it hits.
- If size matters: drop chrono-tz in favour of a small zone table, or feature-gate brotli/http2.
