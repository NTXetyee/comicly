# Comicly — instructions for every session

Comicly is a native manga/manhwa/manhua/webtoon reader for iOS + iPadOS, Android and Windows,
modelled on Aidoku's layout. The full spec is the design document in `design/` (build it with
`cd design && npm ci && npm run build`, or read the sources in `design/src/doc/` and
`design/src/screens/`). Screen IDs (O1, L4, M6, R3, T7 …) refer to that document.

> **Since 2026-12-15: one local session at a time, starting with Windows. Read `docs/HANDOFF.md` first.**
> That session may edit any folder. The ownership table below still describes the boundaries: core
> changes get their own commits, a version bump and a `docs/core-api.md` changelog entry; platform
> code never re-implements core behaviour.

## Who owns what
| Path | Owner | Notes |
|---|---|---|
| `core/` | orchestrator session | Rust core + UniFFI. Platform sessions never edit it; ask for API changes in `docs/CORE_REQUESTS.md`. |
| `ios/` | iOS session | Swift 6, SwiftUI, iOS 17+, iPhone + iPad. |
| `android/` | Android session | Kotlin, Jetpack Compose, Material 3, API 26+, phone + tablet. |
| `windows/` | Windows session | C#, WinUI 3, Windows App SDK, x64 + ARM64. |
| `design/`, `docs/`, `.github/workflows/core.yml` | orchestrator | Platform sessions own their own workflow file. |

## Rules
- Work on your own branch (`ios/<topic>`, `android/<topic>`, `windows/<topic>`). Push often. Never push to `main`; the orchestrator merges.
- Shared behaviour (sync rules, folders, settings, sources, downloads, upscaling scheduling) lives in the core. UI code must not re-implement it. If the core lacks something, add a request to `docs/CORE_REQUESTS.md` and use a clearly marked stub meanwhile.
- Follow the platform's own conventions (chapters 8–10 of the design doc). Same structure everywhere, each platform's own style.
- Theme: dark-first, accent Lime `#9FC131`, text on lime `#11170A`, accent text on light `#4E6B07` (iOS) / `#4C6700` (Android, Windows). Light and true-black modes. Never hard-code colors in views; use theme tokens.
- No telemetry, no analytics, no accounts. Tracker tokens only in Keychain / Keystore / PasswordVault.
- Every screen: dark, light, true black; large text; screen-reader labels.
- Keep your workflow green. A milestone item is done when it builds in CI and matches its mockup.
- Write progress in `docs/status/<platform>.md` (what's done, what's next, blockers) at the end of each work block.
- Questions for the owner go in `docs/QUESTIONS.md` — don't block on them; pick a sensible default, note it, move on.
- Commit messages: imperative, short subject, body explaining why.

## Core bindings
`core/` exports a UniFFI interface (uniffi 0.32.2, pinned for uniffi-bindgen-cs v0.12.1).
See `docs/core-api.md` for the current surface and how each platform builds and links it.
