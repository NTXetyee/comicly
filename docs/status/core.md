# Core status

Branch `core/m1`, core **0.2.0** (milestone M1).

## Done
- **Step 1 — API.** Full M1 surface (see `docs/core-api.md`, "M1 surface"): onboarding, source lists
  (Comicly Official pre-added), available/installed sources with install/update/uninstall/sideload,
  preferred source and order, listings, filters (Aidoku model), browse/search, global search (plain and
  streaming), details/chapters, add/remove library, title folders, image requests, history (honours
  incognito). Migration 2 adds the tables; migration 1 is unchanged and an M0 database upgrades in place.
- Backed by a `Source` trait; a deterministic built-in demo source is available through
  `Core::in_memory()` / `CoreConfig.demo_sources`.
- Networking: reqwest blocking + rustls (ring, webpki roots), cookie store. No OpenSSL, no aws-lc.
- Swift, Kotlin and C# bindings generate.

## Next
- Step 2: Aidoku WASM runtime on wasmi (std, net, html, defaults, env imports; js/canvas stubs).
- Step 3: install/update from lists through the runtime; test against Aidoku's example source and Comix.
- Step 4: Android (cargo-ndk) and Windows (x86_64-pc-windows-msvc) cross checks; CI jobs for Android and iOS.

## Blockers
- None. `NTXetyee/comicly-sources` `index.min.json` is not published yet (404), so the default list shows
  an error until it is.
