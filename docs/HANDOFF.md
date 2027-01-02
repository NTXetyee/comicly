# Comicly handoff

## Update 2027-01-03: Windows v2.1 released
**Read this section first**; the sections below it are still right except where this one differs.

- **Released:** Comicly for Windows v2.1 (app 2.1.0, core 0.37.0) <https://github.com/NTXetyee/comicly/releases/tag/windows-v2.1>, tag `windows-v2.1` on
  `03ae048`, built on `windows/v2.1`; `main` is at the same commit. What's in it and what isn't checked: `docs/status/windows.md`.
- **Releases reach people by themselves now:** every installed v2.1 offers the newest published `windows-v…` release whose setup is named
  `Comicly-Setup-v<version>-x64.exe`. So a release is an update for everyone: only from a green run, and never rename the file or the tag scheme.
- **Before publishing check** that the build has the Google button (repository secret `COMICLY_GOOGLE_CLIENT_SECRET`).
- **Next:** the owner's try of the update and of dragging and pinching; then the Komga server (show the flow first).

## Update 2027-01-02: iPhone and iPad v1.9 released
- **Released:** <https://github.com/NTXetyee/comicly/releases/tag/ios-v1.9> (core 0.32.1, built on `ios/v1`), also in the AltStore source. Nobody has used it on a real device.
- **How:** run `ios.yml` by hand with `release_tag`, which makes a draft after every job passed; then `ios/scripts/publish.sh <tag> <worktree of main>` pushes the README and
  website, publishes, and updates the AltStore source in one go.
- **Branch `ios/v1.9.1`** (core 0.34.0) holds `windows/v2.1` and `android/v1.9.1`. Merge it before the next core change: it has iOS's fixes for files after the app's folder
  moved, and for cancelled downloads. State: `docs/status/ios.md`. Waits for the owner: a Google client for iOS (question 43).

## Update 2026-12-31 (evening): Android has what Windows v2.0 has
- **Branch `android/v2`** (core 0.29.1 = 0.29.0 plus the import preview fix): `docs/status/android.md`. Not merged, not released.
- **Android v1.0:** the owner's phone has build 74 of `android/v2` now, and an older build can't open its library, so v1.0 comes from `android/v2`, with their OK.
- **Next:** the owner reads the Turkish and tries the build; test on their phone (they asked for it, when the phone is free): with a test copy beside their app
  (`-Pcomicly.suffix=.v2`), and sync through Google Drive with the PC.

## Update 2026-12-31: Windows v2.0 released
**Read this section first**; the sections below it are still right except where this one differs.

- **Released:** Comicly for Windows v2.0 (app 2.0.0, core 0.29.0) <https://github.com/NTXetyee/comicly/releases/tag/windows-v2.0>, tag `windows-v2.0`,
  built on branch `windows/v2`. What's in it and what isn't checked: `docs/status/windows.md`; the choices made: `docs/tasks/v2-windows.md`.
- **Never open an older Comicly on a v2 library** (v1.2 doubles titles when MangaBaka is the preferred tracker). Test with `COMICLY_DATA_DIR`.
- **Core 0.31.0** is on `windows/v2.1` and holds all of `android/v1.9.1` up to `4279c7c` (both had a 0.30.0). Android: merge this branch before the next core change.
- **v2.1** is being built on `windows/v2.1` (`docs/status/windows.md`). Comicly is registered with Google since 2027-01-02.
- **Next:** what the owner finds in v2.0; sync with a real cloud folder and two PCs; Marvel and DC sources (the owner passes the bot checks); Android.

## Update 2026-12-29 (night): Windows v1.2 released, with a setup program
**Read this section first**; the sections below it are still right except where this one differs.

- **Released:** Comicly for Windows v1.2 (app 1.2.0, core 0.27.0) <https://github.com/NTXetyee/comicly/releases/tag/windows-v1.2>, tag
  `windows-v1.2` on `b5fe924`. New: `Comicly-Setup-v1.2-x64.exe` (`windows/installer/`, `docs/status/windows.md`).
- **A release has two files now:** the setup from the CI artifact `comicly-windows-setup`, unchanged, and the zip, packed as before. CI installs and
  uninstalls that very setup file, so release only from a green run.
- **The README on `main` and the release change at the same moment** (owner: never let them differ). Upload the files to a draft release, prepare the
  merge for `main`, then push `main` and publish the draft in one command, and compare the live page.
- **Never change the `AppId`** in `Comicly.iss`: updates find the installed Comicly by it.

## Update 2026-12-29: Android catches up
- **Branch:** `claude/android-catch-up-0fab41`: Android alpha v0.1 with `windows/m3` merged in (up to Windows v1.1) and a first round of fixes. State, what is missing and
  how to build it on a Windows PC: `docs/status/android.md`. Not merged to `main`.
- **Released:** Android alpha v0.2 (app 0.2.0, version code 68, core 0.26.1), pre-release
  <https://github.com/NTXetyee/comicly/releases/tag/android-alpha-v0.2>, tag on `2a38687`, all CI jobs green. The owner tests it before anything is
  called v1. The signed files of the CI run were tried first (updating from v0.1) and then uploaded as they were, instead of a second build by the
  release job. The README table on `main` still names alpha v0.1.
- **Backups and import** (T10) are built there, with a core fix that Windows needs too (0.26.1: the import preview left out some titles).
- **Next Android release is v1.0, no alpha v0.3** (owner, 2026-12-29): only after the owner's own tests pass and with their OK for it. They test version code 70
  (`c5ca690`, the upscaling lag fixed): real chapters with upscaling, real sources, their own backup, a folder for automatic backups, Send to AniList, a few days of use.
- **Every release (relayed by the Windows session as the owner's rule, 2026-12-29):** the README on `main` and the GitHub release never show different versions.
  Upload to a draft, prepare the README commit for `main`, push it and publish the draft in one command, then check both live pages.
- **iOS** is still on `claude/eloquent-sagan-7k27er` with core 0.24.0 (`006a5d3`, downloads when the app's folder moves), which isn't in this branch.

## Update 2026-12-29 (evening): Windows v1.1 released
**Read this section first**; the sections below it are still right except where this one differs.

- **Released:** Comicly for Windows v1.1 (app 1.1.0, core 0.26.0) <https://github.com/NTXetyee/comicly/releases/tag/windows-v1.1>, tag
  `windows-v1.1` on `94733f8`. One change: animevideov3 upscales on the graphics card's queue for calculations, so scrolling no longer
  waits for it (`docs/status/windows.md`). The owner tried it in the real reader: smooth at any speed.
- **Android** goes on in a session of its own, branch `claude/android-catch-up-0fab41` (core 0.26.0, backups and import). Not merged.

## Update 2026-12-29: Windows v1.0 released
**Read this section first**; the sections below it are still right except where this one differs.

- **Released:** Comicly for Windows v1.0 (app 1.0.0, core 0.26.0), a full GitHub release
  <https://github.com/NTXetyee/comicly/releases/tag/windows-v1.0>, tag `windows-v1.0` on `14b2ca3`. It brings backups and
  import (M5), Anime4K with its Restore step (W16) and the polish round (`docs/status/windows.md`).
- **From here on** tags are `windows-vX.Y` and files `Comicly-vX.Y-win-x64.zip`, no longer "beta". The rest of the release
  recipe stays; `windows/m3` was merged to `main` again.
- **What's next:** `docs/ROADMAP.md`. First in v1.1: scrolling must never pay for upscaling on one graphics card.
- **Owner's own work:** `windows/tools/anime4k/net.py` and `train.py` may have local edits. Leave them out of commits: add files by name,
  not with `git add windows`.

## Update 2026-12-28 (night): beta v0.5.4 released, `windows/m3` merged to `main`
**Read this section first**; the sections below it are still right except where this one differs.

- **Released:** beta v0.5.4 (app 0.5.4, core 0.25.0), GitHub pre-release
  <https://github.com/NTXetyee/comicly/releases/tag/windows-beta-v0.5.4>, tag `windows-beta-v0.5.4` on
  `89e05fc`, CI green. It brings, since v0.5.3:
  - W12: the in-app browser check, tried on real sites and fixed;
  - W13: sources that run plain JavaScript;
  - W14: smooth trackpad scrolling and pinching in the long strip;
  - W15: clicks and arrow keys that fit the mode, and a double click for full screen.
- **Release recipe, one step more:** the README on the repo's main page has a "Latest releases" table. Update it with every
  release, on `main` too.
- **`main`:** the owner had `windows/m3` merged on 2026-12-28. The `ios/` and `android/` folders there are still the ones of
  2026-12-15; the current apps are on `claude/eloquent-sagan-7k27er` (core 0.24.0) and still have to be merged with core 0.25.0.
  Their builds need libclang from 0.25.0 on (see `core.yml`).
- **Waiting for the owner:** sources that still refuse after a passed check (W12), hidden web pages and `canvas` (QUESTIONS #40).
- **After the release, on `windows/m3`:** Anime4K restores before it upscales (W16, core 0.25.1); M5's backups and import (core 0.26.0,
  `docs/status/windows.md`).
- **Open items, in order:** measure scrolling while one GPU both draws and upscales (W10, when the owner's PC is free and plugged
  in); owner feedback on beta v0.5.4; the Not checked lists of W9 to W16 and M5; then the rest of M5 (accessibility, performance, layouts, icon).

## Update 2026-12-24 (afternoon): beta v0.5.3 released
**Read this section first**; the sections below it are still right except where this one differs.

- **Released:** beta v0.5.3 (app 0.5.3, core 0.23.1), GitHub pre-release
  <https://github.com/NTXetyee/comicly/releases/tag/windows-beta-v0.5.3>, tag `windows-beta-v0.5.3` on
  `264b5b9`, CI green. Same recipe as v0.5.1. It brings, since v0.5.2 (released the same morning, W9):
  - W10: animevideov3 runs on the fastest graphics card (beta v0.4 to v0.5.2 took the first one Windows listed), and
    Settings › Upscaling lets the reader pick the card;
  - W11: a right-drag slides on after letting go;
  - a crash fix for opening a chapter and leaving at once (v0.5.1 and v0.5.2);
  - no Visual C++ runtime needed: `core/.cargo/config.toml` and `windows/StripRenderer/.cargo/config.toml` link it in (a
    `RUSTFLAGS` variable would override them), and CI runs `windows/tools/check-runtime.ps1` on both builds.
- **The long strip** is drawn by a native renderer and upscaling runs in its own process (W9 in `docs/status/windows.md`, with
  the Checked / Not checked lists).
- **Build step:** `windows/tools/build-native.ps1` (`-Arch x64` for just this PC) builds `windows/StripRenderer` into
  `windows/Core/runtimes`, next to the core. Run it after any change there; CI does. Without the DLL the strip shows no pages.
  The ARM64 core needs `clang`, which the owner's PC doesn't have: CI builds it.
- **Measuring:** `windows/tools/vm-testing/stripscroll.ps1` (the scroll test) and `drive.ps1` (real input, step by step). When a
  release build is tested, look at which card it upscales on, too.
- **After the release (W12):** the in-app browser check was tried on real sites and fixed; released in v0.5.4.
- **JavaScript for sources (W13):** core 0.25.0, released in v0.5.4. Android and iOS builds need libclang from here on, and
  their branches' core (0.24.0) has to be merged with this one. Hidden web pages (`js::webview_*`) and `canvas` wait for the owner (QUESTIONS #40).
- **Trackpad in the strip (W14):** pinch drew frames in the wrong place and scrolling was uneven, since v0.5.2; fixed in v0.5.4.
  `windows/tools/vm-testing/fingers.ps1` and `trace.py` measure it without a trackpad or the mouse.
- **Clicks and keys in the reader (W15):** no click scrolling and Up / Down in the strip modes, double click for full screen. Released in v0.5.4.
- **Open items, in order:** measure scrolling while one GPU both draws and upscales (W10, when the owner's PC is free); owner
  feedback on beta v0.5.3; the Not checked lists of W9 to W11; then M5.

## Update 2026-12-23: Android caught up with Windows, alpha v0.1 released
**Read this section first**; the sections below it are still right except where this one differs.

## Update 2026-12-25: iPad and iPhone caught up, alpha v0.1
**Read this section first**; the sections below it are still right except where this one differs.

- **Branch:** `claude/eloquent-sagan-7k27er`, from `main` with the Android branch, `windows/m3` and `ios/icon` merged in. It has
  M1 to M4 on iPad and iPhone. Nothing is merged to `main`: the owner merges, or asks for it.
- **Core 0.24.0:** files of downloads and covers are found again after iOS moved the app's folder (`Db::relocate`). Windows and
  Android are on 0.23.1 or older and need nothing from it.
- **Released:** iOS alpha v0.1 (app 0.1.0), GitHub pre-release `ios-alpha-v0.1`, and an AltStore source in the release `altstore`.
  The recipe: raise `MARKETING_VERSION` in `ios/project.yml`, write `docs/releases/<tag>.md`, run the iOS workflow by hand with
  `release_tag`. It tests, publishes and updates the source by itself.
- **How it was tested:** by a cloud session without an iPad. `docs/status/ios.md` has the Checked and Not checked lists, how the
  app differs from Android, and how CI runs.
- **iOS UI in cloud sessions works**, like Android's: the simulator in CI runs the real app and its pictures are in the job
  logs. A round takes about 50 minutes, so test the logic on Linux first (`ios/scripts/linux-check.sh`).
- **Learned on the way:** a Core ML model converted from Python code gives an array, not a picture, unless its output type is
  set on the network itself; only running it on a Mac showed that. A test that needs a real image host fails when that host is
  slow, and can hide a real problem.
- **Android and Windows still have it:** after "Pause all" the button keeps saying "Pause all" until the running chapter has
  stopped, up to a minute or more on a slow connection. iOS fixed it in 0407cd6 (`DownloadQueue.action`); the same rule is in
  `queueAction()` (`DownloadsViewModel.kt`) and `IsPaused` (`DownloadsViewModels.cs`).
- **Open items, in order:** owner feedback on an iPad mini 6; the Not checked list; whether the tab bar stays at the top
  (question 42); then M5.

## Update 2026-12-24 (afternoon): beta v0.5.3 released
**Read this section first**; the sections below it are still right except where this one differs.

- **Released:** beta v0.5.3 (app 0.5.3, core 0.23.1), GitHub pre-release
  <https://github.com/NTXetyee/comicly/releases/tag/windows-beta-v0.5.3>, tag `windows-beta-v0.5.3` on
  `264b5b9`, CI green. Same recipe as v0.5.1. It brings, since v0.5.2 (released the same morning, W9):
  - W10: animevideov3 runs on the fastest graphics card (beta v0.4 to v0.5.2 took the first one Windows listed), and
    Settings › Upscaling lets the reader pick the card;
  - W11: a right-drag slides on after letting go;
  - a crash fix for opening a chapter and leaving at once (v0.5.1 and v0.5.2);
  - no Visual C++ runtime needed: `core/.cargo/config.toml` and `windows/StripRenderer/.cargo/config.toml` link it in (a
    `RUSTFLAGS` variable would override them), and CI runs `windows/tools/check-runtime.ps1` on both builds.
- **The long strip** is drawn by a native renderer and upscaling runs in its own process (W9 in `docs/status/windows.md`, with
  the Checked / Not checked lists).
- **Build step:** `windows/tools/build-native.ps1` (`-Arch x64` for just this PC) builds `windows/StripRenderer` into
  `windows/Core/runtimes`, next to the core. Run it after any change there; CI does. Without the DLL the strip shows no pages.
  The ARM64 core needs `clang`, which the owner's PC doesn't have: CI builds it.
- **Measuring:** `windows/tools/vm-testing/stripscroll.ps1` (the scroll test) and `drive.ps1` (real input, step by step). When a
  release build is tested, look at which card it upscales on, too.
- **Open items, in order:** measure scrolling while one GPU both draws and upscales (W10, when the owner's PC is free); owner
  feedback on beta v0.5.3; the Not checked lists of W9 to W11; then M5.

## Update 2026-12-23: Android caught up with Windows, alpha v0.1 released
**Read this section first**; the sections below it are still right except where this one differs.

- **Branch:** `claude/nice-lamport-517njk`. It started from `windows/m3` and `android/size`, so it holds all the
  Windows work plus Android M2, M3 and M4 on core 0.22.0. No core change. Nothing is merged to `main`: the owner
  merges, or asks for it.
- **Released:** Android alpha v0.1 (app 0.1.0, version code 59, core 0.22.0), GitHub pre-release
  <https://github.com/NTXetyee/comicly/releases/tag/android-alpha-v0.1>, tag `android-alpha-v0.1` on
  `1910d1d`, CI green. The recipe: raise `versionName`, write `docs/releases/<tag>.md`, run the Android workflow by
  hand with `release_tag`. It tests, signs and publishes by itself.
  Get the notes right first: a cloud session may not edit a release afterwards. The page of alpha v0.1 still lacks the
  line about untried sources that `docs/releases/android-alpha-v0.1.md` has; the owner can paste it in.
- **How it was tested:** by a cloud session without a phone. An emulator in CI goes through the whole app and
  photographs every step; `docs/status/android.md` lists what is Checked and what isn't. Real tracker accounts,
  a real phone's GPU and how it feels under a finger are the big open ones.
- **Android UI in cloud sessions works**, unlike Windows UI: the CI emulator runs the real app, so a session can see
  what it built. How to read its pictures is in `docs/status/android.md`.
- **Only on Android so far:** Link titles has a section "In your library, not on X".
- **Open items, in order:** owner feedback on Android alpha v0.1 and Windows beta v0.5.1; the Not checked lists;
  then M5 (backups and import) on both, and iOS from M2 on.

## Update 2026-12-21 (night): beta v0.5.1 released
**Read this section first**; the sections below it are still right except where this one differs.

- **Released:** beta v0.5.1 (app 0.5.1, core 0.22.0), GitHub pre-release
  <https://github.com/NTXetyee/comicly/releases/tag/windows-beta-v0.5.1>, tag `windows-beta-v0.5.1` on
  `c0f2ebc`, CI green. It brings the W8 fixes. Same recipe as v0.5, with two notes: the downloaded
  artifact holds a second zip to unpack, and the release zip is made with Windows' `tar.exe -a -cf`
  (.NET Framework's zip writer, used by PowerShell 5.1, stores backslashes in the paths).
- **Open items, in order:** owner feedback on beta v0.5.1; the Not checked lists of W8 and W7; then M5.

## Update 2026-12-21: beta v0.5 released
**Read this section first**; the sections below it are still right except where this one differs.

- **Released:** beta v0.5 (app 0.5.0, core 0.22.0), GitHub pre-release
  <https://github.com/NTXetyee/comicly/releases/tag/windows-beta-v0.5>, tag `windows-beta-v0.5` on
  `459c73f`, CI green. It brings the full screen fix (W7) and removes the grey band above the reader.
- **New release recipe:** ship the CI build, not a local one. Files built on a personal PC contain its
  user folder's path. Bump the version as before, push, wait for the `windows` workflow, download its
  `comicly-windows-x64` artifact, put the files in a `Comicly` folder, zip it as
  `Comicly-beta-vX-win-x64.zip`, unzip and launch that zip, then tag the commit and `gh release create`.
- **Upscaling (M4):** the owner used it in the reader on an RX 9060 XT ("works and looks really nice").
  Still open: NPU hardware, Download upscaled on a GPU.
- **Open items, in order:** owner feedback on beta v0.5; W7's Not checked list (several monitors, other
  scaling, white background); then M5, starting with backups and import. The owner hasn't decided whether
  1.0 is Windows only or all platforms.

## Update 2026-12-18 (evening): beta v0.4 released
**Read this section first**; the section below it is still right except where this one differs.

- **Released:** beta v0.4 (app 0.4.0, core 0.22.0), GitHub pre-release
  <https://github.com/NTXetyee/comicly/releases/tag/windows-beta-v0.4>, tag `windows-beta-v0.4` on
  `6fbd6ee`, CI green. Same recipe as the alphas (see below); the release name is "beta v0.4".
- **Trackers (M3) done on Windows:** AniList, MyAnimeList, Kitsu, MangaUpdates, MangaBaka (core 0.21.0,
  checked live with the test account). **MangaDex is removed** (decision 30, core 0.22.0): the enum
  value and core code stay; no platform offers it.
- **Upscaling:** decisions 28 and 29: GPU, then NPU within 600 ms a page (whole-page estimate with a
  measured overhead); otherwise the fastest working device with the "slow" warning. Speed work done
  (59f95f6). M4 still needs the owner's run of this build on real GPU/NPU hardware.
- **Open items, in order:** owner feedback on beta v0.4 (upscaling on real hardware first); the
  Not checked lists in `docs/status/windows.md`; QUESTIONS B10, B18, U10, S10; U items (U4, U6, U7,
  U9, U11–U17); then M5. Merging `windows/m3` to `main` is the owner's call.

## Update 2026-12-18: local Windows VM session → any session
**Read this section first**, then `CLAUDE.md`, then `docs/status/windows.md` (newest sections at the top),
then `docs/core-api.md` (changelog). Older sections below are history; where they disagree, this one wins.

**Branch:** everything is on `windows/m3`, pushed, CI green (core and windows workflows, last run on
`fe64627`). It is far ahead of `main` and holds M2, M3 and M4. Nothing is merged to `main` yet: the owner
merges, or asks for it. Never push to `main`.

**Released:** alpha v0.3 (app 0.3.0, core 0.20.0), GitHub pre-release
<https://github.com/NTXetyee/comicly/releases/tag/windows-alpha-v0.3>, tag `windows-alpha-v0.3` on
`fe64627`. How alphas are made: bump `windows/Directory.Build.props` (Version, FileVersion) and
`ReleaseName` in `windows/ViewModels/SettingsViewModels.cs` (and the About test in
`windows/Tests/ViewModelTests.cs`); `dotnet publish windows/Comicly/Comicly.csproj -c Release -r win-x64
-p:Platform=x64 -o publish/release/Comicly`; zip the `Comicly` folder as
`Comicly-alpha-vX-win-x64.zip`; tag; `gh release create <tag> <zip> --prerelease` with notes in the
style of the earlier releases (how to run, New, Good to know). `publish/` is gitignored.

**State by milestone** (details and Checked / Not checked lists in `docs/status/windows.md`):
- **M3 trackers — done on Windows** except MangaDex: AniList, MyAnimeList, Kitsu, MangaUpdates, a
  changeable preferred tracker, onboarding step, Updates feed. Tested live with the owner's test
  accounts (`docs/status/windows-test-2026-12-17.md`). MangaDex's personal-client token is rejected by
  MangaDex itself (logged as B19; no request-side fix). MangaBaka waits for an owner-registered client
  (QUESTIONS #28).
- **M4 upscaling — built, not accepted:** animevideov3 through ONNX Runtime (NPU / DirectML / CPU dev
  switch), Download upscaled (bake after download), Anime4K as HLSL compute shaders on D3D11
  (`windows/tools/anime4k_to_hlsl.py` regenerates them). Only ever run on WARP (no GPU in the VM): M4
  counts as done only after a run on real NPU and GPU hardware. The owner should report speed from v0.3.
- **Owner requests after M4, done and checked:** Export as CBZ (core 0.20.0 `export_cbz`), portrait
  layouts (title page stacks below 760 epx; "Covers per row (portrait)"), UI zoom (Ctrl+wheel,
  Ctrl +/−/0, title-bar indicator).
- **M5 "Polish & 1.0"** is the last milestone and hasn't started: backups/imports, accessibility pass,
  performance budgets, layout review, release workflow; done at a friends-and-us beta.

**Open items, in order:**
1. Feedback on alpha v0.3 from the owner (especially upscaling speed on real hardware).
2. Not checked in the last round: Ctrl+wheel zoom with a real mouse, zoom in light theme, cancelling a
   long CBZ export, Anime4K device loss. See each section's Not checked list.
3. Small things noticed: the installed Demo source shows a blank icon in Browse (not investigated).
4. Android and iOS are far behind (still at M1 on `main`); they catch up one platform at a time later.

**Working on the test VM** (Windows 11, 1920×1080, no GPU, renders through WARP):
- Repo at `C:\src\comicly`; test builds always go to `C:\comicly-test\` (clear it first). Helper scripts
  are in `windows/tools/vm-testing/` (README there); copies outside the repo in
  `C:\Users\dev\comicly-test-tools`.
- Build: `powershell -ExecutionPolicy Bypass -File core/scripts/build-windows.ps1` after any core change,
  then `dotnet build windows/Comicly/Comicly.csproj -c Release -r win-x64 -p:Platform=x64`. Tests:
  `dotnet test --project windows/Tests/Comicly.Tests.csproj -c Release` (99), UI smoke with
  `COMICLY_EXE=C:\comicly-test\Comicly.exe`, core `cargo fmt/clippy -D warnings/test` (78).
- **Disk:** every new core version leaves another copy in `core/target/debug`; on the owner's PC that came to 48 GB in two weeks (2027-01-01).
  `core/scripts/clean-stale.ps1` deletes that folder (not while a Rust build runs), and `build-windows.ps1` calls it when it's over 5 GB. The
  owner's PC has no clang, so `build-windows.ps1` stops at ARM64 there; take the ARM64 DLL from CI, never the old one in the folder. The
  Windows app doesn't need `core/target`: the build copies the DLLs to `windows/Core/runtimes/`. Android's unit tests need `core/target/release`.
  Debug builds carry only file and line since then (`[profile.dev]` in `core/Cargo.toml`): 1.8 GB instead of 3.6 GB for a first build.
- Tracker test accounts exist for all five trackers. The owner signs in (over Remote Desktop, as pasting
  into the VM's remote view doesn't work); sessions never type tracker passwords and use test accounts only.
- Computer-use quirks: a hidden Claude window can catch clicks on the right side of the screen (move
  the app to 0,0 or use `invoke.ps1`); modifiers are dropped on clicks and the wheel (`modclick.ps1`,
  `ctrlkey.ps1`); demo data: `launch.ps1 -Data <name> -Demo`.
- A cloud session can't run the app: it does core work and docs only, and UI changes wait for a
  Windows session (CLAUDE.md, "Definition of done").

## Update 2026-12-16 late: cloud session
Done on `windows/m3` (core **0.13.0**): W6.1 tooltip, MangaUpdates and MangaDex (edited by hand), and the
onboarding tracker step (O2). MangaBaka waits for an owner-registered client (QUESTIONS #28). Nothing was
tried live; the owner's test list is in `docs/status/windows.md` › M3 plan › "Owner, to test live". Next:
MangaBaka, then W6.2 (change the preferred tracker), then M3 acceptance. Still no merge to `main`.

## Update 2026-12-16 evening: local Windows session → cloud session
The owner is travelling. The local Windows session handed its work to a cloud session. **Read this section first**,
then `CLAUDE.md`, then `docs/status/windows.md` (M3 plan and feedback W5/W6), then `docs/core-api.md` (changelog).
The rest of this file (from 2026-12-15) is still right about repos, decisions and how to work.

**Branch:** everything is on `windows/m3`, pushed, CI green (core + windows workflows). It is 86 commits
ahead of `main` and contains the M2 reader too. **Owner: do not merge `windows/m3` into `main` yet ("wait").**
Never push to `main`; no merge and no GitHub release without the owner.

**Core is 0.10.1.** What M3 has so far (details in `docs/status/windows.md` › M3 plan):
- AniList is the preferred tracker: sign-in (built-in client id), two-way sync with backups, automatic
  matching, Sync center (L8), tracking sheet (M6–M8), library badges, entry created on add, unread lowers
  AniList. Checked on the owner's real list. Not yet done: a save from the sheet round-tripped to real AniList.
- MyAnimeList, edited by hand (PKCE, public client id `63b6d105203e84f45a89bf1185dddaf9`, no secret). Checked live.
- Kitsu, edited by hand (core 0.10.0/0.10.1, `core/comicly-core/src/kitsu.rs`). Password grant **with no
  client id/secret** (no secret in the repo, ever). The password is never stored; the token blob goes to
  PasswordVault under `kitsu`. **Not yet working live:** the owner's first try used the username and Kitsu
  answered `invalid_grant`. Kitsu wants the email, so the field now says Email. The owner hasn't retried yet.
  If the email also fails, suspects in order: Kitsu may require the public client id/secret (ask the owner;
  don't commit a secret), the JSON body vs form-encoded body, then the `filter[user_id]` / `filter[manga_id]`
  names on library-entries. The owner chose to keep the password form over a kitsu.app web-page sign-in.
  Kitsu's API is behind Cloudflare for plain curl: don't try to get around it.
- Owner feedback W5 (chapter selection bar, Mark as completed, reader prompt, outside-click, Esc) is fixed.
- Core 0.8.2 fixed "41 updated" on every sync. Core 0.10.0 makes signing in to a manual tracker as another
  account drop the old account's manual links.

**Still to do in M3, in this order unless the owner says otherwise:**
1. Owner feedback W6.1: the Tracking tile's tooltip (`TitlePage.xaml:168`). A disabled button shows no
   tooltip, so a title outside the library gets no "Add to library first" hint, and a library title gets
   the wrong one.
2. MangaUpdates (edited by hand), then MangaDex (personal client), then MangaBaka (needs a client the owner
   registers: ask, don't block). Model each on `kitsu.rs` / `manual.rs`: a fake HTTP hook for tests, a list
   backup before the first write each day (decision 25), tokens only in PasswordVault, and no secrets in the repo.
3. Onboarding tracker step.
4. After all trackers: let the user change the preferred tracker (W6.2; today `require_preferred` = AniList).
5. M3 acceptance against the real trackers. The owner tests in the app; a cloud session can't run the
   Windows app, so rely on `cargo test`/clippy, the Windows CI workflow (build, unit tests, UI smoke), and ask the
   owner to try builds (CI artifacts) when back.

**Local machine state (owner's PC):** the owner asked to wipe Comicly's data. The old data folder is
`%LOCALAPPDATA%\Comicly-old-20261216-174516` (it includes the tracker list backups), and an older backup is
`%LOCALAPPDATA%\Comicly-backup-20261216-m3night`. The Comicly sign-ins were removed from Credential Manager.
The running test build is `pub-m3-kitsu2` (a local publish of `f3bf476`).

**Working in the cloud:**
- No Windows here: the C#/WinUI code can't be built or run locally. Keep C# changes small and careful, and
  push to let `windows.yml` build and test. Core changes: `cd core && cargo fmt --all && cargo test -p comicly-core && cargo clippy -p comicly-core --all-targets -- -D warnings`.
- Core rules still hold: own commit, version bump in `core/Cargo.toml`, changelog in `docs/core-api.md`.
  When the API changes, Windows code must match the generated bindings (`windows/Core/Generated` is
  gitignored and generated in CI).
- Update `docs/status/windows.md` at the end of each block. Commit trailer:
  `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Known flake: one Windows unit test failed once and passed on reruns (2026-12-16); `download_queue_order` in the core too.

## Earlier handoff (2026-12-15)

Until now the work ran as several cloud sessions at once: an orchestrator plus iOS, Android, Windows,
core, sources and lab sessions. From here it continues **locally, one session at a time, starting with
Windows**. This file is the starting point for that session. Read it, then `CLAUDE.md`, then `docs/status/windows.md`.

## 1. What Comicly is
A native manga, manhwa, manhua and webtoon reader for iOS/iPadOS (SwiftUI), Android (Compose) and Windows (WinUI 3),
on a shared Rust core (UniFFI). The layout follows Aidoku. GPL-3.0. No accounts, no telemetry. The full spec is the design doc in
`design/` (`cd design && npm ci && npm run build`, or read `design/src/doc` and `design/src/screens`).
Screen IDs (L1, B2, M1, R3, T7 …) refer to it.

## 2. Repositories
| Repo | Visibility | What |
|---|---|---|
| `NTXetyee/comicly` | public | Everything: `core/`, `ios/`, `android/`, `windows/`, `design/`, `docs/`, CI |
| `NTXetyee/comicly-sources` | private | Owner's personal test list (MangaDex package, built with aidoku-rs). Not linked from the app. |
| `NTXetyee/comicly-lab` | private | Compatibility survey of public Aidoku community sources (`results/latest.md`). Weekly on Mondays, or run it from the Actions tab. |

## 3. Where things stand
**`main`** has M0 and M1 for all three platforms, on core **0.2.7**:
- welcome/onboarding (O1 and O4)
- source lists by URL, plus installing `.aix` source files
- Browse (B1–B3)
- global search (S1/S2)
- title page (M1/M2/M9)
- Library with folders, grid/list (L1/L2)
- History (H1) with incognito
- Settings (T1–T3, T9, T12)
- F1/F2 tab behaviour

CI builds every push. Use the artifacts from the newest green run on `main`. Install steps are in `docs/status/README.md`.

Windows on `main` also has:
- smaller app: zip 97 → 72 MB (AI packages and extra languages dropped)
- CI-signed MSIX with `Install-Comicly.ps1`
- owner feedback W1–W3
- multi-file "Install source files"

**Not merged, waiting on branches.** Merge when you get to them; check each one's CI first.

| Branch | Head | What | State |
|---|---|---|---|
| `android/size` | `dd94f51` | R8 + resource shrinking: arm64 APK 20.7 → 6.0 MB, universal 39 → 13.5 MB. W2 and multi-file install are **not** done on Android yet | Release build and JNA/UniFFI keep rules verified. One instrumented test fails until `-keep class androidx.collection.** { *; }` is added to `app/proguard-minified-rules.pro`; do that and re-run before merging |
| `ios/icon` | see branch | Icon spark gap (W1), W2 true black (UI-tested), multi-file `.aix` install | Icon run green; run 49554612178 failed only `testRetappingSettingsPopsToRoot` (unrelated, possibly flaky). Re-run before merging |
| `core/webview` | `663abb3` | **0.2.8**, migration 4: B6 in-app browser, `CoreError::Challenge(url)`, `set_web_session` | green |
| `core/m2-reader` | `938d0e9` | **0.2.9**, migration 5: reader progress, mark read, resume point, adjacent chapters, reading mode per title | green, contains webview |
| `core/m2-downloads` | `7e25e1a` | **0.2.10**, migration 6: download queue, events, offline `pages()`; `docs/status/core.md` has a "Parked branches" table | contains both above |

Other repos at handoff: `comicly-sources` main `a4dae21` (MangaDex v2 only; README has the publish flow),
`comicly-lab` main `1eaa9dc` (README has manual and weekly runs).

Core merge order is **webview → m2-reader → m2-downloads** (migrations 4, 5, 6). `core/m2-downloads` contains all three,
so merging it alone is enough. Adding `CoreError::Challenge` and the new `CoreEvent` cases breaks exhaustive
switches. Windows and Android already have fallback branches; iOS needs the new cases.

**M2 started on 2026-12-15** (owner's go). `core/m2-downloads` is merged into `windows/m2` together with a clippy fix (core 0.2.11); it reaches `main` when that branch does.
The Windows M2 plan is in `docs/status/windows.md`.

## 4. Decisions you must keep (full list in `docs/QUESTIONS.md`)
- **#21: Comicly ships with no sources and links to none.** That's required for the Open Collective application. No source
  names, list URLs or titles anywhere in the app, its tests, the public repo or its docs. Users add a list URL or a `.aix` file.
- #18/#19: nothing about unofficial sites in the public repo or its CI artifacts. Survey data stays in `comicly-lab`.
- Don't circumvent site protections (no forged tokens, no decrypting responses). User-solved challenges in a WebView are fine (B6).
- #3: iOS unsigned (AltStore/SideStore). #4: Android release key `android/release.p12`, password in the
  `ANDROID_KEYSTORE_PASSWORD` secret. #5: the MSIX is signed in CI with `windows/signing/comicly.pfx`, using the same secret.
- #2/#14: Donate stays hidden until the Open Collective application is approved; then point it at the collective URL.
- #13: settings that don't apply to a platform are hidden, not disabled. #10: iOS hides the folder row while the library is empty. #12: tracker folders show even without a tracker.
- Feedback rules F1 (re-tap a tab: pop to root, then scroll to top), F2 (small titles everywhere), W2 (true black only shows while the app is dark).
- Theme: dark-first, lime `#9FC131`, text on lime `#11170A`; never hard-code colors in views.
- No telemetry, analytics or accounts. Tracker tokens only in Keychain / Keystore / PasswordVault.
- Every commit ends with the `Co-Authored-By` trailer the session gives you.

## 5. Working locally on Windows
**Install once:**
- Git and GitHub CLI: `winget install Git.Git GitHub.cli`, then `gh auth login`.
- Rust: `winget install Rustlang.Rustup`, then `rustup target add x86_64-pc-windows-msvc aarch64-pc-windows-msvc`.
- Visual Studio 2022/2026 Build Tools with **Desktop development with C++**, the **MSVC ARM64** tools and a **Windows 11 SDK**.
  Or install full Visual Studio with the **WinUI application development** workload. That's the easiest way to debug.
- .NET 10 SDK: `winget install Microsoft.DotNet.SDK.10`.

**Clone and build:**
```powershell
gh repo clone NTXetyee/comicly
cd comicly
./core/scripts/build-windows.ps1          # Rust core (x64 + ARM64) and C# bindings into windows/Core
dotnet test --project windows/Tests/Comicly.Tests.csproj -c Release
dotnet run --project windows/Comicly/Comicly.csproj -c Debug -p:Platform=x64
```
The first core build installs `uniffi-bindgen-cs` (pinned `v0.12.1+v0.32.2`, `--locked`) and takes a few minutes.
Re-run `build-windows.ps1` whenever `core/` changes. `windows/Core/Generated` and `runtimes/` are gitignored.

Developer tricks:
- **Demo source:** click the version in Settings › About five times, then turn on Demo sources. Or set `COMICLY_DEMO_SOURCES=1`.
- **UI smoke test:** `dotnet test --project windows/UITests/Comicly.UITests.csproj -c Release` (needs a published build; see `windows.yml`).
- **Testing real sources:** add a source list by URL in the app. Keep list URLs out of the repo (decision 21).

## 6. How to work from now on
- One session at a time. It may touch any folder, but still keep the boundaries clean:
  - core changes go in their own commits, bump `core/Cargo.toml`, update `docs/core-api.md` (changelog), and run `cargo test` + `cargo clippy -D warnings`;
  - platform code never re-implements shared behaviour that belongs in the core.
- Branch per topic (`windows/<topic>`, `core/<topic>`), push, let CI go green, then merge into `main`. The owner merges, or asks the session to.
- Keep `docs/status/<platform>.md` current at the end of each work block. Owner feedback is logged there (W1, W2, …).
  If an item applies to every platform, also add it to `docs/tasks/` so the other platforms pick it up when their turn comes.
- Questions for the owner go in `docs/QUESTIONS.md`.

## 7. Suggested next steps (Windows first)
1. Install the newest `main` build (zip or MSIX), run the M1 test in `docs/status/README.md`, and collect feedback (W4 …).
2. Fix the feedback on `windows/feedback-3`.
3. When the owner says M2 starts: merge `core/m2-downloads` into `main`, then build the Windows reader from the M2 plan.
4. Later, one at a time: Android (merge `android/size`, port W2 and multi-file install if missing), then iOS (merge `ios/icon`, same).

## 8. Cloud leftovers
- The cloud sessions (orchestrator, iOS, Android, Windows, core, sources, lab) are stopped. Archive them from the Claude app when you like.
- The cloud environment "Comicly" allows a list of reader and source hosts from earlier evaluation work, plus three GitHub
  artifact storage hosts. Nothing local depends on it. Trim it in its settings if you won't use cloud sessions again.
