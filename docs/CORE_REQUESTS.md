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
| 11 | Windows | Images: (a) some image hosts answer 403 to the User-Agent and Referer from `image_request`, while the core fetched the listing fine. Cause not established (cookies, or plain hotlink protection); if it is cookies, `image_request` could add those from the core's cookie store (its doc comment mentions them), or the core could offer `load_image(source_id, url) -> bytes`. (b) When a source sets a browser User-Agent, some image hosts redirect to an HTML page; with the Comicly User-Agent they serve the image. Windows now retries once with the Comicly User-Agent when the answer isn't an image; should the core do this for every platform? No protection circumvention. | open |
| 12 | Windows | Library refresh (new chapters for library titles) for the Library "Updates" action and the Updates page (U7 in `docs/status/windows-test-2026-12-15.md`). Settings already store the refresh options. | open |
| 13 | Windows | Cover image processors (W11 in `docs/status/windows-feedback-w5.md`). Some sources give listing covers that aren't images (one gives a per-series JSON URL) and export `process_cover_image`, which Aidoku calls with the response to get the real image; that needs the image objects of the `canvas` module, which Comicly only stubs. Could the core run a source's cover processor, e.g. `load_cover(source_id, url) -> bytes`? Until then those listings show placeholders (the title page uses the details cover, which is a plain image). | open |
| 14 | Windows | Cover fallback (owner request, W11): when a source gives no usable cover (none, or its image host refuses the request), use the cover from the preferred tracker, or MangaBaka when no tracker is set. Shared behaviour, so in the core; probably with the M3 tracker work. Seen with one source whose image host answers 403 + `cf-mitigated: challenge` to Windows' HTTP stack and to the core's client alike (not something to get around). | open |
| 15 | Windows | Upscale settings (R3, owner request to prepare the UI now): per title on/off, model (animevideov3 / Anime4K) and scale (2–4×), plus app-wide "show original while held" and Settings › Upscaling (T5). Windows keeps them in memory for the run (stub in `ReaderViewModel`) and enlarges pages with a plain resize (`UpscalePreview`, labelled "preview") until the upscaler and its scheduling exist. Also "Crop borders" for R3. | open |
| 16 | Windows | Removal sync (owner decision 24, W27): removing a title from the library also removes it from the user's tracker list by default; a title removed on the tracker stays here and gets flagged. Replaces the design's "removal never touches the tracker" / opt-in "Remove here and on AniList". For the M3 sync rules. | open |
| 17 | Windows | B6 for image hosts: reader pages carry the headers `pages()` gave before a browser check, so after `set_web_session` they are stale. Windows merges the new cookies and user agent into those headers (STUB in `ImageLoader.WithSession`). Wanted: a way to get fresh headers for a page URL after a session changes (e.g. `refresh_image_headers(url, headers) -> headers`, or `image_request` without a source id), so the app never builds Cookie / User-Agent itself. | open |
