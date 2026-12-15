# Android status

Branch: `android/m0` · Workflow: `.github/workflows/android.yml` (job **build**)

## M0 — done
- **Project**: Gradle 9.9.4 wrapper, AGP 9.5.3 (built-in Kotlin, Kotlin 2.5.0), Compose BOM 2026.12.00
  (Material 3 1.5.0, adaptive navigation suite 1.5.0), minSdk 26, target/compile 37, id `app.comicly`.
  Modules `:core` (UniFFI Kotlin + `jniLibs`, JNA 5.19.1 `@aar`, generated in CI, git-ignored) and `:app`.
- **Core linked**: `ComiclyApplication` opens `Core(CoreConfig(filesDir))`; all calls go through
  `CoreGateway` on `Dispatchers.IO`; `EventListener` → `SharedFlow`, collected on the main thread.
  If the core fails to open, a clear error screen shows instead of a crash.
- **Navigation** (design 2.2 / ch. 9): `NavigationSuiteScaffold` — short navigation bar with
  Library · Browse · History · Search · Settings below 600 dp; wide navigation rail (menu toggle to
  expand labels + Resume FAB) with Updates and Downloads added at ≥ 600 dp. Edge-to-edge,
  predictive back (`enableOnBackInvokedCallback`, Navigation Compose back stacks).
- **Library (L1/L12)**: folder tab row (`PrimaryScrollableTabRow`) = All + `core.folders()` with
  counts, refreshed on `FoldersChanged`; L12 empty state (Connect a tracker / Browse sources / Import
  a backup). A minimal cover grid is wired for when `library()` returns titles.
- **Empty states**: Browse, History, Search (with search field), Updates, Downloads.
- **Theme**: lime M3 schemes for dark, light and true black from design 6.2 / the md kit; dynamic
  colour off; accent text token (`#4C6700` on light). Colours live only in `ui/theme/Theme.kt`.
  System bar icons follow the app theme. Re-themes live on `SettingsChanged`.
- **Settings**: T1 root (tracker card, incognito, General / Sync & data / Other, search filter);
  list–detail on expanded widths. T2 Appearance (System/Light/Dark segmented, true black, lime accent,
  portrait columns 2–5 via the core). T3 Library + Edit folders (create / rename / delete custom
  folders, tracker folders locked, `CoreError` messages in the dialog or a snackbar). T12 About
  (app version, `coreVersion()`, GPL-3.0, placeholder icon, links). Every other row opens a
  "Coming in M<n>" page.
- **Icon**: adaptive placeholder (lime background, dark "C" arc + spark) with themed monochrome layer.
- **Accessibility**: TalkBack labels on icon buttons, switch rows read as one switch, headings
  marked, all text in sp (font scale), rows grow with text.
- **Tests**: JVM unit tests for `LibraryViewModel`, `FoldersViewModel`, `AppearanceViewModel`
  against a fake core with the same rules; Robolectric UI smoke test (launch + tab switching +
  open Appearance), plus Robolectric screenshot tests rendering L12, T1, T2, T3, T12 on phone
  (412×915) and tablet (1280×800) in dark / light / true black (20 JVM tests, all green). The
  PNGs are in the `android-reports` artifact (`screenshots/`) and printed base64 in the
  "Test summary and screenshots" step log. On-device smoke test `AppLaunchTest` (real core) is
  compiled in CI, not run.
- **CI artifact**: `comicly-android-apks` → `comicly-arm64-v8a.apk`, `comicly-armeabi-v7a.apk`,
  `comicly-x86_64.apk`, `comicly-universal.apk` (debug-signed; QUESTIONS #4).

## M1 Phase A — done (branch `android/m1-a`)
- **F1**: re-tapping the selected tab (bar or rail) pops it to its root (Settings back stack,
  tablet detail pane) and, at the root, scrolls to the top (all tabs).
- **F2**: no large/collapsing titles: `TopLevelScaffold` uses a small `TopAppBar` with the actions;
  the tablet Settings list pane has a small bar too.
- **Decisions**: Donate hidden everywhere (#2); tracker folders always shown (#12); no Android
  setting is platform-inapplicable, so nothing to hide for #13; incognito stays a real toggle (#14).
- **Release signing prepared** (#4): `app/build.gradle.kts` signs release builds with
  `android/release.p12` (PKCS12, alias `comicly`) only when that file and `ANDROID_KEYSTORE_PASSWORD`
  exist; CI then also builds `assembleRelease` and uploads `comicly-android-release-apks`. Until then
  only the debug-signed artifact is produced.
- **Onboarding shell**: first launch shows the pending steps from `CoreGateway.pendingOnboardingSteps()`
  — O1 Welcome (Get started, Import a backup → "Coming in M5", Skip) and O4 Add where to read from
  (clearly marked preview stub, Later), with step dots, back and system back. STUB: steps are kept
  in memory (`InMemoryOnboarding`) until core 0.2.0's `onboarding_state()` lands, so onboarding shows
  again after the process restarts.

## M1 Phase B — in progress (branch `android/m1-b`, core 0.2.0)
- `CoreGateway` is now a thin class over the generated `Core` (all M1 calls on `Dispatchers.IO`).
  Unit tests run the **real core** (host `libcomicly_core.so` via desktop JNA, `Core.inMemory()` with
  the demo source) instead of a fake.
- Onboarding uses `onboarding_state()` / `complete_onboarding_step()`; O4 offers "Add a list by URL" and
  "Install a source file" (system file picker → install_source_package), then the added lists' sources.
- Settings › Source Lists (T9): starts empty (owner decision 21: Comicly ships and names no
  sources) with an empty state; add by URL, remove, refresh, per-list errors, install a source file.
- Browse (B1): installed sources (preferred first) with update / make preferred / uninstall, and
  available sources by language with install. Source page (B2–B4): listings, search, filters
  (Sort, Check, Select, MultiSelect, Text, Note, Range) in a bottom sheet, infinite paging.
- Search (S1): `global_search_streaming`, rows fill in per source as they answer.
- Title page (M1): cover, details, tags, chapters; Add to library uses `default_folder_id` or a
  folder picker; in the library the same sheet edits folders or removes the title.
- Library (L1/L2): covers through Coil with `image_request()` headers, badges, cover title mode,
  portrait/landscape columns, grid/list (Display menu), Resume button (last opened title).
- History (H1): grouped by day, remove, clear all; incognito banner (the core records nothing).
- Per-tab back stacks: the title and source pages open inside Library, Browse, Search and History; F1
  re-tap pops to the tab root.
- Debug builds: Settings › Advanced › Developer › Demo sources (restart to apply).
- Core 0.2.2 runs real Aidoku sources (WASM); errors show as friendly messages.

## Handover (2026-12-15, cloud sessions paused)
**Merged to main:** M0, M1 Phase A + B (sources, browse, search, title page, library, history,
onboarding, decision 21: no sources shipped or named), M2 plan + core-error fallback (`android/m2-prep`).
main's Android workflow is green after the M1 merge.

**In progress — `android/size` (WIP, not merged):** R8 + resource shrinking for release, compressed
native libs, `minified` test build type, R8 mapping artifact, instrumented tests on an emulator.
- Done and verified in CI: release APKs 20.7 → 6.0 MB (arm64), table below; JVM tests green as
  `testMinifiedUnitTest`; release still signed CN=Comicly; mapping uploaded.
- Not yet verified: the emulator run of `CoreBindingsTest` + `AppLaunchTest` on the shrunk build.
  The first attempts crashed the test runner (androidx.tracing removed from the app by R8); the fix
  (`app/proguard-minified-rules.pro`, minified-only keeps for libraries the test APK shares) is pushed,
  but its CI runs hit Maven Central HTTP 429 (rate limit) on `compose-group-mapping`; a re-run of
  run 49562077036 was in progress at handover. CI now fails if the instrumented results are missing
  or failed, so a green run proves the shrunk JNA/UniFFI paths work.
- Re-run result (run 49562077036, head b8a594e): **CoreBindingsTest 4/4 passed on the shrunk build**
  (events, typed errors, streaming-search callback, byte arrays, records/enums: the JNA/UniFFI keep
  rules work). **AppLaunchTest failed**: `NoSuchMethodError mutableIntObjectMapOf` because R8 removed
  `androidx.collection` from the app, and the Compose test library uses the app's copy. Next step:
  add `-keep class androidx.collection.** { *; }` to `app/proguard-minified-rules.pro` (minified-only,
  release unaffected) and re-run.
- Do not merge before the instrumented step is green.

**Open items (not started):**
- W2 true black: show the "True black" switch only when the app is actually dark (Theme Dark, or
  System while the OS is dark) — hide it otherwise and react live (Appearance page,
  `ui/settings/SettingsPages.kt`; use `Theme.isDark()` from `ui/theme/Theme.kt`).
- Multi-file "Install a source file": `OpenMultipleDocuments`, install each via
  `install_source_package`, one summary ("Installed 12 sources, 1 failed: <name>: <error>")
  (`ui/browse/SourceListsPage.kt` `rememberSourceFilePicker`, `BrowseViewModel.installPackage`).
- Core .so (10.2 MB arm64) is now most of the APK; shrinking it is a core/ matter.

## App size (branch `android/size`)
Release builds use R8 + resource shrinking (`app/proguard-rules.pro`: UniFFI bindings, JNA, our
callback implementations) and store native libraries compressed (`jniLibs.useLegacyPackaging`).
A `minified` build type (release R8 setup, debug-signed) is the `testBuildType`: CI runs the
instrumented tests (`CoreBindingsTest`: events, typed errors, streaming search callback, byte arrays,
records/enums; `AppLaunchTest`) on an emulator against shrunk code, and the JVM tests as
`testMinifiedUnitTest` (AGP 9 creates host tests only for the test build type). The R8 mapping is the
`comicly-android-r8-mapping` artifact.

| Release APK | Before | After | dex before → after |
|---|---|---|---|
| arm64-v8a | 20.7 MB | 6.0 MB | 27.4 → 3.3 MB |
| armeabi-v7a | 17.9 MB | 5.5 MB | 27.4 → 3.3 MB |
| x86_64 | 20.4 MB | 6.0 MB | 27.4 → 3.3 MB |
| universal | 39.0 MB | 13.5 MB | 27.4 → 3.3 MB |
The core .so (10.2 MB arm64 unpacked) is now the largest part; shrinking it is a core/ matter
(e.g. `opt-level = "z"`, `panic = "abort"`).

## M2 plan (reader + downloads) — not started
Based on R1–R8, design chapter 9 and the core's `pages()` (0.2.5). UI only after the M2 brief.

**Reader screen** (`ui/reader/`), full screen over the tabs, opened from a chapter row or Resume:
- `ReaderViewModel(sourceId, key, chapter)` loads `pages()` off the main thread, keeps the chapter
  list for next/previous, reports progress to the core (`reader_progress`, expected in the M2 API)
  and lets the core mark read / write history (incognito is the core's job).
- Modes from the per-title setting (R3): paged LTR/RTL (`HorizontalPager`, `reverseLayout` for
  RTL), vertical paged (`VerticalPager`) and long strip (`LazyColumn`, R2). Tablets in landscape show
  two pages (R1 wide) for paged modes.
- Images: Coil with the page's `headers`; zoom with pinch/double-tap (a small transform modifier,
  no extra dependency); preload N pages ahead (setting "Pages to preload"). Text pages render the
  Markdown as plain styled text.
- Chrome (R1): tap the middle zone toggles top/bottom bars (edge-to-edge, system bars hidden with
  `WindowInsetsControllerCompat` while reading); tap zones per setting; slider + page counter;
  previous/next chapter; volume keys turn pages (Android-only setting).
- Sheets: settings (R3) as `ModalBottomSheet` on phones, side sheet on tablets; chapter list (R4);
  page grid (R6); page long-press actions (R7: save/share/copy/reload; compare/upscale wait for M4).
- End of chapter (R5): transition page with the next chapter; tracker lines arrive with M3.
- Reader background follows its own setting (black/white/gray), not the app theme; keep screen on.

**Downloads** (L11 queue, M3/M4 actions): the core owns the queue and CBZ files; Android adds a
`WorkManager` worker that drives the core's download calls with a progress notification
(foreground service type dataSync), and the Downloads tab/sheet lists the queue with pause/cancel.

**Also in M2**: chapter read state on the title page, History rows with chapter labels, Updates (L10)
if the core exposes it, Settings › Reader (T4) and Downloads (T6) wired to core settings.

**Core needs** (will go to CORE_REQUESTS when the M2 API draft lands): `reader_progress` /
mark read, per-title reader settings, download queue API with events, B6 web session
(`CoreError::Challenge` + `set_web_session`, 0.2.8) — Android shows a WebView sheet for the challenge.

## Next (M1)
- Browse: source lists + installed sources, source home/search once the core exposes sources.
- Library: real cover grid (image loading), badges, Display menu, pull to refresh.
- Run `AppLaunchTest` on an emulator in CI (or a nightly job).

Latest green run: https://github.com/ntxetyee/comicly/actions/runs/49455803197 (artifact
`comicly-android-apks`). Install `comicly-arm64-v8a.apk` on a modern phone, or the universal APK.

## Blockers / notes
- Live source test (`LiveSourceTest`) reads COMICLY_LIVE_LIST / COMICLY_LIVE_SOURCE (+ optional
  COMICLY_LIVE_QUERY / COMICLY_LIVE_CHAPTERS) from env or system properties and is skipped without
  them; CI passes repo secrets of the same names in a non-blocking step.
- Google Maven (dl.google.com) is blocked in the agent sandbox, so nothing builds locally; CI is
  the only build. Versions were pinned from Google Maven metadata fetched in CI.
- Core 0.1.1 merged: T2/T3 settings (landscape columns, cover title, default folder, show "All",
  badges, tap on cover, resume button, Wi-Fi only / skip completed refresh, incognito) are live and
  stored in the core; the "All" tab shows `library_count()`. CI calls `build-android.sh` again.
  Core 0.1.2 adds the last three refresh options (refresh on open, skip unstarted, new-chapter
  notifications); every T3 row is now live.
- L6 Edit folders: custom folders reorder by dragging the handle (TalkBack: Move up / Move down
  actions); the order is saved with `reorder_folders`.
- `android.yml` also builds on pushes to `main`.
- Tablet rail has no divider line to the content as in the mockup (NavigationSuiteScaffold draws
  none); cosmetic, revisit in M1.
