# Comicly handoff (2026-12-15)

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

**M2 (reader, downloads, in-app browser) is on hold** by the owner's decision. Don't start it until the owner says so.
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
