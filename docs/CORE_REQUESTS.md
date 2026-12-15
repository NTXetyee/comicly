# Core API requests

Platform sessions: add what you need from `core/` here instead of editing the core.
The orchestrator implements it, regenerates bindings and replies inline.

| # | Platform | Request | Status |
|---|---|---|---|
| 1 | iOS | Extended `AppSettings` (landscape columns, cover title, badges, default folder, show All, tap on cover, resume button, refresh options). | done (main, 0.1.1) |
| 2 | iOS | `AppSettings.incognito`. Stored now; history/sync honour it once they exist. | done (main, 0.1.1) |
| 3 | iOS | `reorder_folders(ids)`. | done (main, 0.1.1) |
| 4 | Android | Same `AppSettings` fields as iOS #1. | done (main, 0.1.1) |
| 5 | Android | Library settings for T3 — same as iOS #1. | done (main, 0.1.1) |
| 6 | Android | `library_count()` for the "All" folder. | done (main, 0.1.1) |
| 7 | Android | `build-android.sh` on Linux picks the lib by `uname`. | done (main, 0.1.1) |
| 8 | Windows | C# `access_modifier = "public"`. | done (main, 0.1.1) |
| 9 | Android | Refresh on app open, skip titles not started, new-chapter notifications (T3). | done (main, 0.1.2) |
| 10 | Windows | 0.2.0 C# bindings don't compile: `Chapter.chapter` → C# member `Chapter` inside `record Chapter` (CS0542), and `FilterKind::Note { text }` → `Note.Text` clashes with the nested `FilterKind.Text` (CS8866). Please rename, e.g. `Chapter.chapter` → `number` and `Note.text` → `content`. `windows/Core/Comicly.Core.csproj` patches the generated file the same way until then. | done (main, 0.2.1) |
