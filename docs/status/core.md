# Core status

Core **0.2.4** on `core/m2-pages`. 0.2.0 (API), 0.2.2 (runtime) and 0.2.3 (size) are merged.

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

- **Live test passes against Comicly Official + en.mangadex v1**: refresh list, install, 4 listings,
  10 filters, search 1.4 s, details + 14 chapters 0.6 s, 16 pages 0.4 s, cover/page headers, library,
  history.
- **M2 groundwork:** `pages()` through the `Source` trait (WASM, demo), with per-page headers.

## Not done / known gaps
- ~~No real source tested yet.~~ Done, see above. Old note: `NTXetyee/comicly-sources` `index.min.json` is still 404 (the first source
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
- Run the live test as soon as MangaDex is published in Comicly Official; fix whatever it hits.
