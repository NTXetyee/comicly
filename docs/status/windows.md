# Windows — status

Merged to main through `windows/m3` (beta v0.5.4, 2026-12-28) · workflow `.github/workflows/windows.yml` (windows-latest = Windows Server 2025, VS 2026).

## v2.1.1, not released
- **Dragging a zoomed page sideways** jittered (owner, on v2.1: "try zooming in and panning in circles"). The strip moved between pixels up and down but on whole
  ones sideways. Now both ways, and it rests on a whole pixel. Measured with a simulated circle at 300 %: unevenness sideways 0.46 before, 0.18 now (up and
  down 0.17); frames standing still 58 before, 8 now. A zoomed single page follows the mouse once per refresh too (165 a second). **Not checked** by hand.

## v2.1, released 2027-01-03 (branch `windows/v2.1`, core 0.37.0, 2026-12-31)
The four items under "v2.x" in `docs/ROADMAP.md`. Driven in the app with made-up libraries, English and Turkish, dark and light.
- **Mark as completed** only when no more chapters are to come, and plain behind Continue. **Checked:** everything read in a completed and in an ongoing series.
- **Crop borders on by default**, for v2.0's libraries too. **Checked:** the switch in a new library; an "off" from v2.0 by core test.
  Since core 0.32.0 also in the long strip, unless the title is a webtoon. **Checked** there with made-up pages: on, off and scrolling, in a plain chapter and
  in one saved upscaled 2× (that one uses about 950 MB of memory, 1.1 GB with cropping off); hidden for a webtoon. Pages are cut before they are upscaled; a
  chapter saved upscaled is cut afterwards, in memory. **Not checked:** the strip with live upscaling and cropping together, real manga.
- **Dragging with the right button** (owner: "glitchy", 2027-01-02; also in v2.0). The strip was put where each mouse report said, so it drew 125 frames a second
  on a 165 Hz screen. Now it comes after the mouse as after a touchpad: 165. A page above that changes height while dragging no longer pulls the view back.
- **Pinch at the zoom limit** scrolled the strip and slid back: the viewer stretches there like a rubber band and reports it as scrolling. The viewer now goes
  further than the strip, which stops at 25 % and 400 %. **Checked** with simulated mouse and touch: 1,970 px of drift before, 0 now, at both limits; moving with
  two fingers at the limit, zooming back. **Not checked** by hand on the touchpad; zoomed single pages (Windows' own view) are as they were.
- **A read oneshot** that its source numbers 0 counts as one chapter for trackers (core 0.32.0). By core test; **not checked** with a real tracker.
- **Comicly updates itself** (`ViewModels/Services/AppUpdater.cs`, `Services/AppUpdate.cs`, `Comicly.iss` `/UPDATE`). **Checked:** the line in the sidebar,
  Settings > About, the switch; by test (core and Windows): which release counts, checksum, a damaged or swapped file, offline, metered, once a day. The click itself, from an
  installed copy to the next and back to the same page, passes in `installer/test.ps1` on GitHub's runner (run 53148270268). **Checked for real** on 2027-01-03: the owner's installed
  copy went from its test build to v2.1 through the button, with Windows' question: 10 s from the backup to the open window, 192 titles, sync and sign-ins kept,
  the setup file cleared away. **Not checked:** saying no to Windows' question, the zip copy opening the download page. Finding, downloading and checking is the core's since 0.31.0
  (`app_update.rs`, from Android), so both apps share it; `AppUpdater.cs` only says what Windows does with it.
- **Sync through Google Drive** (`google_drive.rs`, `LoopbackReply.cs`). **Checked** with the real Google on 2027-01-02: the owner's sign-in in the browser;
  two made-up libraries on this PC, a title each way (4 s after the start, 1.5 s after "Sync now"); signing out takes the device's file along and keeps
  the titles. The second copy was given the first one's sign-in. By core test against a made-up Drive: no needless traffic, a sign-in that ran out or was
  withdrawn, no permission, a full Drive, names that aren't ours. **Not checked:** two PCs, a phone, signing in again after Google ended it.
  - Google Cloud project `comicly-519520` (the owner's account), in production since 2027-01-02; no verification needed for `drive.appdata`. Support address
    comicly-app@googlegroups.com. Until the branding is verified there, Google's page doesn't show Comicly's name.
  - The client secret never goes into the repo: `~/.comicly/google-client.json` here, the repository secret `COMICLY_GOOGLE_CLIENT_SECRET` on GitHub. **A
    release built without it has no Google button**: check the card before publishing.
  - Android and iOS have clients of their own in the same project. Windows and Android see the same hidden folder (2027-01-02, listed read only).
  - **Before the owner's real sync:** the phone's library (177 titles) and the PC's (155) share 123 by source and key; 20 more are the same series from
    another source. Since core 0.37.0 joining moves those to the other device's source. **Tried on copies** of both: 17 moved in 24 s, 3 stayed because the
    phone's source ends before what was read on the PC. **Done for real** on 2027-01-02 at 23:51, by the
    owner on the installed app: 156 titles became 192, 3 twice as expected, every title linked to the tracker, a backup from before. The phone had not
    fetched the PC's file yet when this was written.
  - The privacy policy (`site/content/privacy.md` on `main`) describes this; change both together.

## v2.0 (core 0.29.0, 2026-12-31)
Plan and the choices made on the way: `docs/tasks/v2-windows.md`. Driven in the app with made-up libraries (`C:\comicly-test`).
- **Crop borders** (reader), **accent colors** (eight and an own one), **your own files** (CBZ, ZIP, picture EPUB, PDF), **sync between devices** through a
  folder, **Turkish** (System, English, Türkçe).
- **Checked:** each feature's main path, cancel, Esc and errors; sync between two running copies (joining, reading then closing at once, removing, the
  folder gone and back); every page in Turkish, dark; most pages in both languages, light and maximized.
- **Fixed on the way:** in the strip modes, changing a reader setting or resizing left later pages black (`26321c2`; also in v1.2).
- **Not checked:** sync through a real cloud folder or with two PCs (the owner: after v2, in v2.x); Turkish on the pages behind a tracker sign-in and in
  notifications (texts are complete by test, not looked at); PDF in the strip modes; very large files; a screen reader.
- **MangaBaka can be the preferred tracker.** Checked in the app with a made-up account: picking it in setup, Settings, the change dialog, the tracking
  sheet (score out of 100), "sign in again". Checked by test against a made-up MangaBaka: a list over several pages, busy, a broken answer, sending
  chapters, scores and status. The first sync with the owner's real account: every title with the status, chapters and score MangaBaka sent.
  Reading a chapter reaches the real account too (seen by the owner).
- **Tracker sign-in in the browser** (AniList, MyAnimeList, MangaBaka). **Checked:** real sign-ins to MangaBaka, AniList and MyAnimeList by the owner; a refusal, another tracker's
  answer, "Open the page again", Cancel, nothing left in Windows. **Not checked:** a PC without a default browser.
- **The language on every title.** **Checked:** library (covers and list), title page, updates, history, a source's page; English light and Turkish dark.
  Search results, downloads and change source: seen by the owner. **Not checked** (built only): link titles, the name on hover. Also fixed: the list view called own files "comicly.files".
- **Dynamic refresh rate** (Windows' setting; the owner saw stutters of 0.3 to 0.5 s). Comicly never asked for the high rate, so the strip got every second
  refresh and Windows changed the rate in the middle of a scroll. Now it asks while something scrolls and 2 s after (`StripRenderer/src/pace.rs`,
  `Services/ScreenRate.cs`). In the reader with the real wheel, 60 Hz at rest: before 60 frames a second and hitches of 33 to 42 ms, now 120 and 9 to 16 ms.
  Measured with `StripRenderer/examples/refresh.rs`. A fixed rate takes the same path as in v1.2. The owner scrolled with it and calls it smooth.
- **Updating a v1.2 library:** checked with the owner's own (core database 15 to 16): no title, folder or read chapter went missing.
- **A library from a newer version stays closed**, with a message. The owner opened v1.2 on a v2 library: it didn't know MangaBaka as the preferred tracker,
  fell back to AniList and added 58 titles again. v1.2 can't be changed; the v2 setup replaces it. No automatic backup is written when the library didn't open.
- **Turkish:** read in the app and approved by the owner (2026-12-30). The setup program and its uninstaller follow the language of Windows too: Turkish, else English.

## v1.2: a setup program (core 0.27.0, 2026-12-29)
`Comicly-Setup-v1.2-x64.exe` (Inno Setup 6, `windows/installer/Comicly.iss`, about 66 MB), and one for ARM64 (built in CI, not released).
Released as v1.2.
- **Install and update:** one page with "Install"; Program Files, a desktop shortcut (first install only) and the Start menu. An update closes Comicly
  first and keeps the library; the same version again repairs.
- **Uninstall** (Windows' "Installed apps"): one question, unticked, whether library, tracker sign-ins and downloads go too. Backups always stay.
- **Comicly does what only it knows** (`Services/Uninstall.cs`): `--close`, and `--clean-up [--data]` for its notification entries, temp files, sign-ins,
  library and every downloaded chapter, also in folders picked earlier (core: `remove_all_downloads`). It works as the user whose desktop it is, also
  when another administrator uninstalls. **Never run `--clean-up --data` on a PC in use:** it deletes the real sign-ins, whatever `COMICLY_DATA_DIR` says.
- **Checked** on GitHub's clean Windows, in every CI run (`installer/test.ps1`, job `installer`): installing and uninstalling by window, updating while
  Comicly is open, repairing, both answers of the uninstaller, Cancel, another administrator, and what is left on the PC afterwards.
- **Left behind on purpose:** three entries Windows keeps by itself for programs it has seen (JumplistData, UFH\SHC, MuiCache).
- **Not checked:** the ARM64 setup (built only), Windows 10, SmartScreen's warning, a PC with several users' libraries (only the desktop's user is cleaned up).
- **Only the setup program changed?** Run the workflow by hand with `app_run` = the id of an earlier run: it skips building the app.

## v1.1: scrolling beside upscaling (2026-12-29)
animevideov3 now runs on the graphics card's queue for calculations (`Services/ComputeQueue.cs`). ONNX Runtime's DirectML takes the queue that
draws, where a tile (29 ms on built-in graphics) held up every frame. If a card refuses, the runtime's own way is used as before.

Measured with `StripRenderer/examples/window.rs`, scrolling 10 s at 165 Hz while pages are upscaled without a break, three times each. Strip and
upscaler both on the Radeon 780M; its picture is shown through the other card:

| | Missed refreshes | Longest frame |
|---|---|---|
| animevideov3 before | 978 (4117 frames drawn) | 30 ms |
| animevideov3 now | 0 (5092 drawn) | 10 ms |
| Anime4K (unchanged) | 68 (5089 drawn) | 12 ms |
| No upscaling | 0 to 35 a scroll | 18 ms |

- **Checked:** the same pixels and speed as before on the Radeon and an RTX 5060; the speed test on both; 134 app and 20 renderer tests.
- **Checked by the owner** in the real reader, with their own library: smooth at any speed. Released as v1.1.
- **Not checked:** the Radeon driving the screen itself; 60 Hz; Intel graphics; ARM64.
- **Tried without a gain, not kept:** a lower graphics priority for the upscaling process with a higher one for the strip; Anime4K handed over pass by
  pass; fewer threads, idle priority or efficiency mode for the upscaling process.
- **Careful when measuring:** without upscaling the count differs a lot between scrolls, so measure "no upscaling" in every round.
- **Left:** Anime4K uses Direct3D 11, which has no queue for calculations. Moving it there means Direct3D 12.

## M5: polish round for v1.0 (2026-12-29)
Released in v1.0. Every screen was walked in dark, light and true black (21 screens, demo data).
- **Names for a screen reader:** 13 icon-and-text buttons had none (Continue, Refresh, New folder, the selection bar of a title). None left on the walked screens.
- **Speed:** a usable window after 1.1 to 1.7 s, the main pages in under 0.1 s, about 420 MB.
- **Light theme:** the tracker and "Needs a source" signs on covers were white on white; also the browser check's address and a sign-in error took the wrong
  theme's color. **Dates** in History and Updates follow Windows' order and say the year when it's another one. "1 sources" is "1 source".

- **200 % text:** 21 screens walked. Titles under covers lost their second line, and the reader's pane broke words; both sizes follow the text now (`TextSize`).
- **One graphics card** (Radeon 780M draws and upscales, plugged in, 60 Hz, pages of real size, real wheel): scrolling without a stop, no upscaling 0 missed
  refreshes of 532, Anime4K 1 of 563 (16 pages upscaled), animevideov3 4 of 560 (none got ready in time); scrolling with pauses, animevideov3 20 of 881 with
  9 pages upscaled, one refresh at a time.

**Checked** in the running app: all of the above. **Not checked:** listening with a screen reader; one graphics card at 165 Hz.

## M5: backups and import (T10, core 0.26.0, 2026-12-29)
Released in v1.0. The owner approved the flow before it was built.
- **Settings › Backups & import:** back up now, automatic backups (on; daily when something changed; `Documents\Comicly\Backups`, the last 7), and one
  "Choose file…" for a backup of any app (the design had a row per app); dropping a file on the page does the same. Preview, Import, Stop, a result that stays.
- **Welcome screen and empty library** have the same way in.
- **Titles without a source** come in marked "Needs a source"; the page lists them with "Find sources", and the title page points to Change source.
- **The tracker** hears nothing until "Send" is pressed there.

**Checked** in the app (UI Automation, simulated taps; dark and light): files built in all four formats by a separate script, a wrong file, Cancel, Stop, the same file
twice, 6,000 titles in under 2 s, creating and restoring a backup, the switch, the welcome screen, the needs-a-source page. Through the core with seven real sources:
backup, restore on empty data, the restored source loads pages. 99 core tests, 133 app tests.
**Fixed on the way (every version so far):** an error from one of Windows' file or folder dialogs closed the app. All eight places now say so instead
(`Pickers.OrExplainAsync`), and folders (backups, downloads) use the standard in-app dialog (`FolderDialog`). Checked: choosing the backup folder, Cancel, the error.
**Checked later the same day:** a backup made by Mihon 0.21.3 itself (in the emulator; now a core test): read chapter, half-read page, category and
history all match; dropping a file; 200 % text (the preview now scrolls into view); every button has a name for a screen reader.
**Owner's first real try (Citrus, 2026-12-29), all fixed:** "Citrus" and "Citrus+" counted as one name; another author's Citrus was linked (now the author and
the chapters read must fit); the right one wasn't found where a source puts the author in the title, "Citrus (Saburo Uta)" (now it is); Send did nothing without a word, since AniList has two titles called Citrus (now they stay listed, to pick under Tracking).
**Checked by the owner with their AniList:** Send wasn't sure (two titles called Citrus) and said to pick it on its page; picked under Tracking, it reached AniList.
**Not checked:** Send adding a title by itself on a real account; real backup files from Aidoku or Paperback; matching against real sources in bulk;
true black, listening with a screen reader; ARM64.
**Not done:** tracker entries of an imported Mihon or Aidoku title are linked on the preferred tracker only.

## W16: owner feedback: Anime4K looks like no upscaling (2026-12-28)
Three screenshots of one page: animevideov3 clearly redraws it, Anime4K looks like "off". Released in v1.0.
- **Cause:** it ran, and right (the original shaders give the same picture), but we shipped only Anime4K's Upscale shader, which keeps a page as
  it is. Every mode Anime4K recommends has a Restore or denoise step first, and that one mends lines and takes out compression noise.
- **Now** its mode A: Restore CNN (M), then Upscale CNN x2 (M); 4× runs Upscale a second time. Pages cached without Restore are upscaled again
  (core 0.25.1: new cache key).

**Checked** outside the app's window, with the app's own code on the Radeon 780M: at 2× at most 1 of 255 levels from the original shaders, also at
the tile borders; 3× and 4× fit the 2×. A 1200×1600 page: 95 ms at 2×, 489 at 3×, 427 at 4× (without decoding and saving). 130 app tests, 89 core tests.
**Not checked:** in the reader; the NVIDIA card. **Known:** faint halos around thin text; still lighter than animevideov3.

## W15: owner feedback: clicks, arrow keys and full screen in the reader (2026-12-28)
Released in beta v0.5.4.
- **Long strip and vertical:** a left click no longer scrolls; it does nothing. A finger's tap shows or hides the bars (it can't hover). The two
  "Click zones" rows of the reader's pane are hidden there, and Settings › Reader says which modes they are for.
- **Arrow keys** there are Up and Down, a step each as Left and Right were; Left and Right do nothing. The page modes keep all four.
- **A double click** (mouse, left) toggles full screen wherever one click turns no page: anywhere in the strip modes, the middle with click zones
  on Edges, everywhere on Off. With Halves every spot turns a page, so two quick clicks stay two turns: waiting to see whether a second click
  comes would make every turn slow.
- **Found on the way:** Windows reports the second of two quick clicks only as a double tap, which the reader ignored, so fast clicking lost page
  turns. Each click counts once now.

**Checked** with mouse and keys in all four modes: click, double click in and out of full screen, the four arrow keys, two and three quick clicks,
catching a slide with a double click (no full screen), Edges' middle, Esc. With simulated fingers: 40 of 40 quick taps turned one step each,
single and double pages, both directions; a tap in the strip toggles the bars. 130 app tests.
**Not checked:** clicking and swapping zones on Off; a pen.
**W14's trackpad fix:** the owner tried it on their own trackpad: "it feels right".

## W14: owner feedback: a trackpad is glitchy in the long strip (2026-12-28)
Reported as the right-drag's slide getting in the way of two-finger scroll and zoom. Fixed in beta v0.5.4. **It wasn't:** a recording of the owner's trackpad (ELAN
precision, 165 Hz, 125 % scaling) has no pointer, wheel or button event at all. Windows gives a trackpad's gestures straight to the
ScrollViewer over the strip, and the strip follows that. Two faults there, both since W9.2 (v0.5.2):
- **Pinch:** the viewer changes the zoom and the place in two steps, with a ViewChanged for each, and the strip drew the first: every third frame
  (31 %) had the new zoom in the old place, about 140 px off and up to 490. The strip now asks once per screen refresh (`OnLedFrame`).
- **Scrolling:** a trackpad gives 139–151 places a second, whatever the screen's rate, so some refreshes repeated one and others skipped one: steps
  uneven by 48 % on the recording. The strip now comes after the viewer on a light spring in the renderer (`View::follow`), 14 ms behind.

| Simulated fingers (`fingers.ps1`), 165 Hz | before | now |
|---|---|---|
| Pinch: frames in the wrong place | 90 of 393 | 0 of 523 |
| Scroll and fling: uneven steps | 17–19 % | 8–13 % |

**Checked** with simulated fingers, which go the same way as a trackpad: slow and steady scroll, fling, pinch out and in, scrolling while zoomed, scrolling
up through pages of very different heights that load above the view (no jump). 20 renderer tests, 130 app tests.
With the mouse: right-drag's slide and catching it, the wheel taking over, zoom, the paged modes: as before (no missed refresh after the
first second, on battery at 165 Hz).
**Not checked:** dragging the scroll bar; other refresh rates. **Known:** a busy moment on the app's own thread (30 ms while pages are built) still holds up a trackpad's scroll, unlike the wheel's.

## W13: sources that need JavaScript (core 0.25.0, 2026-12-28)
Sources that run plain JavaScript work (QuickJS in the core; no change in the app but the licence line in Settings › About). Released in beta v0.5.4.
**Checked** with the app's own steps through the core: four such sources from search to pictures; two of them in the app's window
(open, search, title, chapter). 89 core tests, 130 app tests. The app's folder grows by 1.4 MB.
**Found in the app:** loading a cover threw a source's engine out, so the next search failed. Fixed, with a test.
**Not checked:** ARM64, and memory with many such sources open for long.
**Open:** a handful of sources need a hidden web page (`js::webview_*`): on Windows a WebView2 that is never shown, behind a core callback.

## W12: the browser check on real sites (2026-12-28)
First use of the in-app browser (B6) against real checks, passed by the owner by hand. Per-site results are in the private lab repo. Released in beta v0.5.4.
- **Works:** the check opens, closes by itself once passed, and the source call goes on; the pass is kept for later calls and the reader's pages.
- **Bug, fixed:** a check met by a source's data request (a POST) opened that address as a page: "0" or "Method not allowed", nothing to
  pass, and Reload fetched it again. The browser now goes on to the site's front page (`CheckPages.Judge` / `FrontPage`).
  A check is recognized by its `cf-mitigated` header and status, not only by an English title.
- **Reload** lay on top of the site's name. It is left of the address now, and the check has the keyboard when the browser opens.
- **Refused after the check:** the message says so, instead of "Try again to open it", which went round in circles.

**Checked** in the app: the check, passing it, Cancel, the front page (two sites that failed before load now), the new layout in dark.
**Not checked:** a click on Reload in its new place, light theme, a small window, a screen reader.
**Open:** some sites check only the data request and show a browser no check at all, so there is no pass to get. To try: open the same
request (method, headers, body) in the browser; the core would have to hand it over with `Challenge`.

## W11: a right-drag slides on (owner's request, 2026-12-24)
"Give that movement a momentum ... just like on Android." Released in beta v0.5.3.
- Let go while moving, the page slides on and slows down: Android's own fling (the constants and curve of its OverScroller;
  `StripRenderer/src/glide.rs`). Held still for 40 ms before letting go, it stays where it was put (`DragSpeed`).
- The strip slides on the renderer's thread, like the wheel; a zoomed page in the paged modes once per screen refresh.
- A press catches it, and is only that: no page menu, no page turn. The wheel, keys, zoom and jumps take over from it.
- It stops at the ends of the strip or page, and always on a whole pixel. No setting. (An exception to "no animation unless
  it explains a change", asked for by the owner.)

**Checked** with a real mouse (`drive.ps1 flick:right,…`), strip and a zoomed page: a 3000 px/s flick goes on for 1290 px; caught
with a right click (no menu), a left click (no page turn) and by the next drag (no jump); held still first; a plain right click still
opens the menu; the wheel takes over; a hard flick stops at the top; zoomed, both ways. 1 missed refresh in about 520 frames of the strip.
**Not checked:** keys during a slide; the smoothness of a zoomed page in the paged modes (moves, frames not counted); vertical mode.

**Found on the way: a crash** (v0.5.1 and v0.5.2). Opening a chapter that is ready before its page is on screen, or going back at once,
ended the app: a log line in `ReaderPage.OnNavigatedTo` asked for the focus of a page without a XamlRoot. It also kept the
screen on after leaving. **Checked:** v0.5.2 crashes on opening and leaving quickly; the new build survives 15 times.
This is not the crash of 2026-12-23 (another message, on the way back to the library).

## W10: owner feedback on beta v0.5.2 (2026-12-24)

**W10.1 animevideov3 ran on the built-in Radeon 780M (1.6 s a page) instead of the RTX 5060; scrolling down hitches.**
Fixed in beta v0.5.3.
**Cause.** `Upscaler.FindDevices` took the first GPU in ONNX Runtime's list as the fastest. The list follows the order in
which Windows started the GPUs: after the restart at 12:44 the Radeon came first, the night before the RTX did. So any PC
with two GPUs got one of them by luck, in every version with upscaling (since beta v0.4). Anime4K asks Windows for the high-performance GPU and was right.
**Now** the list is sorted by Windows' own ranking (`DxgiHighPerformanceIndex`), then graphics cards before built-in graphics
(`UpscaleChoice.FastestFirst`). The saved measurement also belongs to the GPU it was taken on, so it is taken again when a laptop
switches its card off or a card is replaced.

**W10.2 Graphics card choice** (owner's request; flow approved 2026-12-24). Settings › Upscaling › This device › Graphics card: Automatic
(the fastest) or a card by name, for both models, kept per PC (`UiPrefs.UpscaleGpu`). Only shown with more than one card. Picking
one measures it, and it upscales from the next page on. A picked card runs even when it is slow; one that isn't there now stays in
the list as "not available" and Automatic runs until it's back.

**Checked** on the owner's laptop in the state that failed: Automatic picks the RTX (about 0.5 s a page; the Radeon 1.5 s). In the app's
window: the row, its list, picking each card (the rows say "Checking…", then the new card and its time), picking twice in a row,
the choice being saved, and a saved card that isn't there; a chapter on Automatic was upscaled on the RTX. Through
the helper process without the window: each card with both models. 115 unit tests.
**Not checked:** the row with a real mouse and keyboard, light and true black; a chapter in the window after picking the Radeon; a
real GPU change. WinUI doesn't run on a hidden Windows desktop (`CreateDesktop`), so tests need a visible window.
**Open: one GPU for both jobs.** W9.2 was measured with the RTX upscaling and the Radeon drawing. Where one GPU does both (most
PCs), scrolling while pages are upscaled is **not measured**. To do when the owner's PC is free: `stripscroll.ps1` with
`COMICLY_UPSCALE_GPU` set to the Radeon's name (it stands in for the setting). If it hitches, first try a lower GPU priority for
the helper process and a higher one for the strip's device.

## W9: owner feedback on beta v0.5.1 (2026-12-24)

Two items: smooth wheel scrolling "in every scrollable space in the app", and long strip "glitchy everytime a new
upscaled page gets loaded". Both built and tested on the owner's laptop (RTX 5060 + Radeon 780M, 2560×1440, 144 Hz,
100 % scaling) with demo sources and generated pages the size of real ones (2900×4124 upscaled, 27 MB). Released as beta v0.5.2.

### W9.2 Long strip with upscaling
**Cause.** Each page went GPU → memory → PNG → disk → decoder → GPU again, inside the app. And WinUI, when its
memory jumps and then stays put for 60 frames, forces a blocking garbage collection on the UI thread
(`TriggerCollectionForOrphanedObjects` in its FxCallbacks.cpp): 20–30 ms, most of it walking some 2000 interface
wrappers. The UI thread also moved the ScrollViewer. Neither model nor speed mattered: Anime4K hitched as often.

**Now.** `windows/StripRenderer` (Rust, Direct3D 11, `comicly_strip.dll`) decodes, keeps, draws and scrolls the pages on
its own threads, into a swap chain. WinUI's ScrollViewer lies over it with text pages, placeholders, retry buttons, the
scroll bar and accessible names (`Views/ReaderPage.Strip.cs` says who leads when). Upscaling runs in a second process
(`Services/UpscaleWorker.cs`) that hands over pixels in shared memory and makes the PNG afterwards; it ends after a
minute without work. The page-turning modes still use WinUI images.

| 50 wheel notches, pages being upscaled | v0.5.1 | now |
|---|---|---|
| Missed refreshes / hitches, 2× | 26 hitches of 25–50 ms (60 notches) | 0 in 4591 frames (both models, down and back) |
| 4× | 124–135 FPS, 31–67 ms hitches | 145 FPS, 1–3 missed in about 800 frames |
| Memory at 2× / 4× | 1.3 / 3.3 GB | 1.3 / 2.2 GB, and 0.45 GB for the second process |

Upscaled files are byte-identical to v0.5.1 (both models, 2×–4×).

**Checked:** wheel over page and margins; Ctrl+wheel, Ctrl+0; right-drag; Page Down, Space, Shift+Space, Home, End;
autoscroll; dragging the scroll bar; maximized, full screen, narrow window; vertical (gaps) and long strip, to paged and
back; black and white background; next / previous chapter; end of chapter; text pages; a broken page and Try again;
page menu (reload, upscale again, compare); upscaling off, on, 4×; pages up to 30 000 px tall; Download upscaled; a
graphics card reset (simulated); very fast spinning; CPU at rest under 1 %. The drawn page and WinUI's layer agree to a pixel.
**Not checked:** a real touchpad or touch screen (only uneven wheel deltas); other display scalings, refresh rates and
several monitors; a PC without a graphics card, an NPU, ARM64 (builds, not run); a real driver reset; a screen reader;
the owner's own library.

### W9.1 Smooth wheel everywhere
**Cause.** Reproduced: the library never had it (its grid was empty when the page looked for scrollers); Updates, History and
Settings lost it over the side margins; dialogs and drop-downs were out of reach.
**Now** a style for every ScrollViewer turns it on (`SmoothScroll.On`, Styles.xaml), hooked at the template's root.
**Checked** over content and margins: Library, Updates, History, source page, title page, Search (its rows go sideways),
Settings and its Library, Reader, Upscaling, Tracking and About pages; the navigation pane; the Add dialog; the default folder
drop-down; the reader's chapter and settings panes; Ctrl+wheel zoom; middle-click scrolling. Appearance, Downloads and Advanced
settings, and Browse with few sources, fit the window: nothing to scroll.
**Not checked:** the library's list layout, a long download queue, Sync Center, source lists, onboarding, tracker dialogs.
**Left:** the first pass through a library of 150 titles still has about two hitches of 30–45 ms (up to 100 ms right after an
update) while its covers are first built; later passes have none. One menu per list instead of one per cover, and
building fewer covers ahead, made no measurable difference and were taken out again.

### Found on the way
- A half-read chapter reopened at page 1 in the strip (v0.5.1 too). **Checked:** reopens on its page; a new one at the top.
- Esc with the page menu open left the reader. **Checked:** closes the menu only (drop-downs and dialogs the same way: built).
- A window narrower than 900 px cut pages off. **Checked:** they fit, and the place is kept.
- The click that ends middle-click scrolling also opened the cover under it. **Checked:** it only ends the scroll.
- The UI tour stopped at outdated steps; it now runs through the reader. Its Downloads step is updated, not run.
- **Crash of 2026-12-23 01:07 on the owner's PC** (v0.5.1, "invalid vector subscript", 18 ms after going from a title back to the
  library; no stack trace). Not reproduced in some 40 round trips on v0.5.1 and 44 on the new build. v0.5.1 walked the whole
  page for scrollers at exactly that moment, and that code is gone; whether it was the cause isn't proven.
- The core workflow's iOS job is cancelled in every run since 2026-12-18: GitHub has no free Mac runner. The other jobs pass.

## Beta v0.5.1 released (2026-12-21)

App 0.5.1, core 0.22.0, <https://github.com/NTXetyee/comicly/releases/tag/windows-beta-v0.5.1> (tag on
c0f2ebc, windows CI green). The zip is the CI build repackaged.
**Checked:** the zip's files are identical to the CI build's; its `Comicly.exe` is 0.5.1.7; unzipped and
launched with fresh data, the UI smoke test passes (onboarding, Library, Settings, History). Not checked:
the W8 fixes in the CI-built copy (same commit), updating from v0.5 with existing data.

## W8: owner feedback on beta v0.5 (2026-12-21)

Reported on a whiteboard, reproduced on the released v0.5 with demo pages (SUMR, 2560×1440, 200 Hz, dark).

1. **Wheel jumps beside the page.** Smooth scrolling was attached to the 900 px page column; over the margins
   the ScrollViewer scrolled by itself (steps up to 74 px, distance lost). It now covers the whole viewer, in
   the paged modes too. **Checked:** steps up to 27 px over the margin; 198–200 FPS there in full screen.
2. **Taskbar over full screen.** From the W7 fix: Windows doesn't see a framed window as full screen. The
   window is now marked with `ITaskbarList2.MarkFullscreenWindow`. **Checked:** taskbar behind the page after
   the button, F11 and opening Start (v0.5 failed with the button and Start); 195–200 FPS over the page.
3. **Return to title** after the last chapter, in the strip and paged modes. **Checked:** from the title page
   (strip) and resumed from Library (right to left); "Mark as completed?" still comes first. Not checked: Updates.
4. **Esc (and F11) dead in the reader.** A click on a page moved focus out of the reader, which only heard keys
   itself. Keys now come from the whole window and a click leaves focus on the page. A tooltip no longer blocks
   Esc on other pages either. **Checked:** Esc after a click, in full screen, with the settings pane open
   (closes only the pane) and in the question. Not checked: the tooltip case.
5. **Covers per row follow the width** (`CoverGrid`, cells up to 200 px), in Library and source pages; Ctrl zoom
   changes it. The two "Covers per row" settings are gone on Windows; the core still has them. **Checked:**
   maximized 7 with the width limit below, more when zoomed out, fewer when zoomed in; windows of
   1700/1200/568 px 7/5/3.
6. **Content width limited** like the Claude app (owner: "Limit the width"): covers, lists and the title page
   stop at 1400 px and stay centred (`Services/ContentWidth.cs`), Settings and Browse keep 1000 px with their
   heading now over the cards. The limit is measured on screen, so Ctrl zoom still changes covers per row.
   **Checked** (dark, 2560×1440): all pages maximized, the wheel over both margins, windows from 2400 to 568 px,
   the title page wide → narrow → wide. Not checked: Search with results, Updates and Downloads with rows.

Also fixed: a loading ring that never stopped under text pages. Unit tests: 111 pass. Not checked: real
chapters, a touchpad over the margins, light theme and white reader background, several monitors, Windows 10.

## Beta v0.5 released (2026-12-21)

App 0.5.0, core 0.22.0, <https://github.com/NTXetyee/comicly/releases/tag/windows-beta-v0.5> (tag on
459c73f, windows CI green). The zip is the CI build repackaged, see the recipe in `docs/HANDOFF.md`.
**Checked:** the release zip unzipped and launched with fresh data: onboarding, Library, Settings, About
"Version beta v0.5 · 0.5.0 (6)", Core 0.22.0. Not checked: full screen in the CI-built copy (same code as
the build measured in W7), updating from v0.4 with existing data.

## W7: long strip slow in full screen (owner feedback, 2026-12-21)

Report: in long strip, scrolling drops to about 15 FPS in full screen, once the bars hide.

Reproduced on SUMR (RX 9060 XT, 2560×1440 at 200 Hz) with demo pages and no upscaling: 200 FPS in a normal
or maximized window, 13 FPS in full screen, on and off, usually 2–4 s into scrolling (all 6 baseline cycles).
Turned off one at a time in full screen: the chip's acrylic, the bars' acrylic, Mica, and a window one pixel
taller or shorter than the screen. All still dropped. Only a window with a normal frame kept its speed, so
the trigger is WinUI's `FullScreenPresenter` (a frameless window). Why Windows slows it down isn't known.

Fix: `Services/FullScreenWindow.cs` keeps a framed window and puts the frame just outside the screen.
Also fixed: a grey 16 px band along the top of the reader (the closed "closed unexpectedly" InfoBar kept its
margin). `COMICLY_INPUT_LOG=1` now logs the reader's FPS every second.

- **Checked** (dark, demo pages): 196–200 FPS in full screen in long strip (22 s), vertical, both paged modes
  (turning pages and scrolling a zoomed page), and long strip with upscaling on and the bars hidden (14 s).
- **Checked:** content reaches all four screen edges; F11, Esc, the button and the back button leave full
  screen; a normal or maximized window comes back as it was; minimize and back stays full screen.
- **Checked:** unit tests, 107 pass.
- Not checked: real chapters, a white reader background, more than one monitor (a one-pixel line could show
  on a monitor above), display scaling other than 100%, a resolution change in full screen, Windows 10,
  other GPUs, and Windows' "Optimizations for windowed games" setting (on for this PC) as a cause.

## Upscaler benchmark on an RX 9060 XT (2026-12-21)

SUMR desktop (Radeon RX 9060 XT, no NPU), build of 795d531 (app 0.4.0, core 0.22.0), one synthetic
1200×1700 line-art page (not the same image as the laptop's), 3 runs after a warm-up, two rounds:

| | 2× | 3× | 4× |
|---|---|---|---|
| animevideov3 | 344 / 366 ms | 408 / 397 ms | 509 / 508 ms |
| Anime4K | 77 / 65 ms | 239 / 247 ms | 198 / 173 ms |

- **Checked:** the probe picks the GPU; page estimates are 381 / 342 ms (animevideov3) and 46 / 41 ms
  (Anime4K), close to the measured 2× times. Every scale is under 600 ms.
- **Checked:** both rounds give identical files. By eye at 2×: the whole animevideov3 page and crops of
  both models show no tile seams, with sharper lines and text than bicubic.
- **Checked:** unit tests, 107 pass. Three in `UpscaleChoiceTests` failed on this PC because they expected
  "11.9 s" and Turkish Windows writes "11,9 s"; the tests now fix their culture. The app is unchanged.
- Not checked: the 3× and 4× images by eye, real pages, and upscaling in the app (T5, reader, Download
  upscaled); the owner is testing that in the app on this PC.

## Beta v0.4 released; MangaDex removed (2026-12-18)

Owner decision 30. Core 0.22.0 leaves MangaDex off the tracking sheet and refuses manual edits for it;
the Windows app drops its Settings card and API-client sign-in, its mentions in onboarding and the
preferred-tracker picker, and deletes a stored MangaDex token on start. App 0.4.0, "beta v0.4",
released as <https://github.com/NTXetyee/comicly/releases/tag/windows-beta-v0.4> (tag on 6fbd6ee,
core and windows CI green). Checked in the app (dark): Settings › Tracking without MangaDex, the
picker text, the tracking sheet's other trackers (MyAnimeList, Kitsu, MangaUpdates, MangaBaka), About
"Version beta v0.4 · 0.4.0 (5)", Core 0.22.0. Not checked: the released zip itself launched (same
build as the checked one), light theme, onboarding's tracker step text.

## MangaBaka in the app (2026-12-18)

Core 0.21.0 and the Settings › Tracking card (2fa6fc8, 990a6ab). The owner signed in to the
MangaBaka test account in the app's sign-in window; then, on the published build, data `manual1`:

- **Checked:** the account is the test account (MangaBaka's userinfo; it has no display name, so the
  card says "Signed in as Anonymous User").
- **Checked:** Track: the search lists MangaBaka series with cover, format, year and chapters; Track
  adds it as Reading at the chapters read in Comicly (Ch. 5), seen on MangaBaka's API.
- **Checked:** Edit: On hold, 7 chapters, score 85 → MangaBaka has paused, 7, rating 85.
- **Checked:** backup: `tracker-backups/mangabaka-first-…json` and `mangabaka-…json` written before
  the first change was sent (the list as it was: empty).
- **Checked:** the sign-in survives a restart; the sheet then reads On hold, 7, 85 from MangaBaka.
- **Checked:** Stop tracking with "Also remove it from my list there": the entry is gone on MangaBaka
  and the sheet offers Track again.
- Not checked: the token refresh in the app (covered by a core test; the token lasts longer than this
  session), sign-out, a sign-in that's cancelled, light theme.

## Upscaling: the fastest device when none meets the limit (owner decision 29, 2026-12-18)

1ede8a3. Within 600 ms a page the order stays GPU, NPU; otherwise the fastest device that works, with
the "slow" warning. The check uses a whole-page estimate: tile × tiles plus decode, tile copies and PNG,
which the probe measures on a line-art page after the GPU and NPU probes (79–89 ms on the dev VM).
UpscaleChoice holds the choice and the wording, with 8 tests on made-up times. Checked on the VM (CPU
case, dark): T5 CPU "about 11.2 s a page · In use", the full warning and the new footnote. Not checked:
a slow GPU or NPU on real hardware, O6 and R3 with the new wording, light theme.

## Upscaling speed outside the model (2026-12-18)

Finding 1 of the GPU run below: most of a page's time was outside the model. The bench now splits
each page into stages (decode, tiles in, model, tiles out, Anime4K, PNG). Measured on the dev VM
(Ryzen 7 7800X3D, CPU path; one synthetic 1200×1700 page, 3 runs after a warm-up), per page:

| | tiles out (averaging) | PNG | decode + tiles in |
|---|---|---|---|
| animevideov3 2× | 172 → 30 ms | 112 → 26 ms | 13 → 10 ms |
| animevideov3 3× | 358 → 56 ms | 245 → 51 ms | 13 → 8 ms |
| animevideov3 4× | 403 → 60 ms | 471 → 103 ms | 12 → 9 ms |
| Anime4K 2× / 3× / 4× | (readback, waits on the GPU) | 89 / 200 / 349 → 22 / 39 / 55 ms | |

- Tiles out: the averaging weights are worked out once per scale instead of for every pixel, and
  rows run on every core, summing in the same order (bit-identical).
- Tiles in: a lookup table instead of a divide per channel, rows in parallel.
- PNG: `FastPng` compresses strips on every core at zlib's default level (Windows' encoder runs on
  one thread). Files within 1–5% of the old size. The row filter setting of Windows' encoder made
  no difference (all five tried).
- Output: all six bench pages (two models × 2×, 3×, 4×) decode to exactly the same pixels as before.

On the owner's PC (RTX 5060 Laptop, plugged in, same synthetic page, 59f95f6, measured by the
owner's session, two runs; all six outputs pixel-identical to the old build's):

| | before | after (run 1 / run 2) |
|---|---|---|
| animevideov3 2× / 3× / 4× | 987 / 1671 / 2339 ms | 500 / 513, 557 / 543, 628 / 615 ms |
| Anime4K 2× / 3× / 4× | 237 / 730 / 1069 ms | 79 / 72, 296 / 275, 287 / 300 ms |

Stages, run 1 (decode / tiles in / model / tiles out / PNG): animevideov3 2× 8 / 5 / 414 / 34 / 38,
3× 8 / 5 / 430 / 51 / 62, 4× 8 / 4 / 435 / 56 / 120. Anime4K (decode / upload / readback / whole
run / PNG): 2× 8 / 7 / 38 / 46 / 25, 3× 7 / 32 / 147 / 239 / 50, 4× 8 / 31 / 152 / 188 / 91.
Probe: animevideov3 tile 8.9–9.0 ms (page estimate 427–432 ms); Anime4K 3.4–3.5 ms (41–42 ms).
The model is now over 80% of a 2× animevideov3 page. No more speed work needed for now.

The 600 ms check now uses tile × tiles + measured overhead (decision 29, section above).

Not checked: real pages; the reader and Download upscaled with
the new encoder in the app (the published build is still the previous one while the MangaBaka sign-in
window is open). Not changed: the 600 ms check (waits for the GPU rerun), Anime4K 3× (runs 4× and
scales down, so it costs more than 4×).

## Upscaling: GPU first, then NPU, then the CPU with a warning (owner decision, 2026-12-18)

Decision 28 in `docs/QUESTIONS.md`. The probe tries the GPU, then the NPU; the CPU is probed and used
only when neither is fast enough (and is exempt from the 600 ms budget). Off by default. Where it is
turned on, plain text says how slow, with this PC's measured time: T5 "Upscale while reading" and
"Saved format" (Download upscaled), O6 under the switch ("Runs on the CPU"), R3 under "Upscale this
title", and the tooltip of "Download upscaled" in the chapter menu and selection bar. The wording:
"Slow on this PC: about 11.9 s a page. There's no GPU or NPU that can upscale, so the CPU does it."
The hidden developer switch now forces the CPU even on a PC with a GPU or NPU and lets Anime4K run in
software. T5 lists GPU, NPU, CPU in that order. Design doc (product, specs 5, O1, O6, T5) updated.
The developer benchmark from `windows/bench-upscaler` (SUMR) is merged; bench.txt is now written after
each result. Also core 0.20.1: an installed source without an icon shows its list entry's (the Demo
source's blank icon in Browse).

Checked (VM, no GPU: the CPU path, developer switch off):
- T5: "animevideov3 runs on the CPU", CPU card "about 11.1 s a page · In use", the warning on both
  cards; dark and light. O1 "Optional AI upscaling on this PC"; O6 "Runs on the CPU" with the
  warning, upscaling off (light, fresh data). R3 shows the warning in place of "Runs on the CPU".
  The chapter menu's "Download upscaled" tooltip shows it.
- The reader stays responsive while the CPU upscales at 4×: pages turn within 0.3 s.
- Installed Demo source shows its icon in Browse.

Measured on the owner's PC (2026-12-18, at 27ee05e, by the owner's session): Ryzen 7 260, RTX 5060
Laptop, Radeon 780M, AMD NPU (VEN_1022 DEV_1502, driver 32.0.203.257), Windows 26H2, plugged in.
Release x64 `--bench-upscaler`, one synthetic 1200×1700 page, average of 3 runs after a warm-up.
- Probe chose the RTX 5060. animevideov3 tile 8.5 ms (page estimate 408 ms); Anime4K tile 6.1 ms
  (estimate 73 ms). NPU: "No NPU found".
- Whole page, decode + upscale + PNG: animevideov3 2× 987 ms, 3× 1671 ms, 4× 2339 ms; Anime4K
  2× 237 ms, 3× 730 ms, 4× 1069 ms. That is 2.4–3.2× the estimate at 2×.
- Output sizes right (2400×3400, 4800×6800), no tile seams, both sharper than plain enlargement.
  animevideov3 has cleaner lines but a faint colour tint around fine black-and-white detail (mean
  channel spread 1.95, 99th percentile 17; Anime4K 0).

Findings from that run (not acted on yet; the owner decides where speed work goes in the order):
1. The 600 ms check uses only the tile estimate, so animevideov3 passes although a real page takes
   longer. Time grows with scale though the model always runs at 4×, so much of it is outside the
   model. Suspects, from reading the code, not profiled: the single-threaded averaging loop in
   `UpscalePixels` and the PNG encode.
2. Windows sees the AMD NPU as a working compute accelerator, but ONNX Runtime doesn't list it; no AMD
   NPU execution provider package is installed (only Microsoft.WinML.AMD.GPU.EP and NVIDIA.TRT-RTX).
   Whether Windows ML supports this NPU generation is unknown.
3. `core/scripts/build-windows.ps1` stops when ARM64 can't build (no clang) before it generates the
   bindings; the x64 steps were run by hand.

Not checked:
- The app's own screens on a GPU, Download upscaled on a GPU, real pages (only a synthetic one).
- The NPU path on real hardware; a GPU too slow for animevideov3 but fine for Anime4K (the warning
  then follows the chosen model).
- The developer switch forcing the CPU on a PC with a GPU.
- Running the benchmark (needs a GPU; SUMR's numbers: animevideov3 ~341 ms, Anime4K ~55 ms a page
  estimated from one tile on an RX 9060 XT).

## Portrait windows and UI zoom (owner request, 2026-12-17) — in alpha v0.3

Portrait (design: compact window, 600 × 900 epx): below 760 epx the title page stacks the details
over the chapters in one scroll (the details become the chapter list's header, so the list stays
virtualized). The library uses "Covers per row (portrait)" (core `grid_columns_portrait`, 2–5,
default 3) whenever the page is taller than it is wide, and Appearance shows both rows as in the
mockup. A source's grid shows 3 per row in portrait. The reader was already single-page there.

UI zoom: Ctrl+wheel, Ctrl+plus, Ctrl+minus and Ctrl+0 scale the pages from 50% to 200% like a
browser; the title bar and navigation pane stay. While it isn't 100% a "125%" button in the title
bar shows it and opens − / + / Reset for the mouse. Kept per device (windows-ui.json). In the
reader the same keys zoom the comic page (Ctrl+wheel already did).

Checked (640 × 1000 and 1368 × 1000 windows, dark):
- Library 3 per row in portrait, 5 in landscape; setting portrait to 4 shows 4.
- Title page stacked in portrait (wheel scrolls it all, Ctrl+A selection bar fits as icons,
  right-click menus), two columns again in landscape. Tracking, Change source, In library menu,
  Browse, source page, Updates, Downloads, History, Search and every Settings page fit in portrait.
- Zoom: Ctrl+plus to 125%, the title-bar button, its + and Reset, Ctrl+0; the level survives a
  restart; context menus near the window bottom open upward at 125%. Reader: Ctrl+plus zooms the
  page, Ctrl+0 resets it, the button hides.

Checked later (2026-12-18): Ctrl+wheel with real input events (`windows/tools/vm-testing/ctrlwheel.ps1`):
one notch is one step both ways, a plain wheel doesn't zoom; light theme at 110% (indicator, flyout,
Settings, Browse).

Not checked:
- Ctrl+minus and the numpad-less plus key on other keyboard layouts.
- Dialogs and menus keep their normal size under zoom (they're separate windows).

## Export as CBZ (owner request, 2026-12-17)

"Export as CBZ…" in a chapter's right-click menu (M3), "Export as CBZ" in the selection bar, and an
export button in the reader's top bar (R1). A save dialog asks where; one chapter is saved as
`Title - Vol. 1 Ch. 5.cbz`, several as `Title - N chapters.zip` with one CBZ per chapter in reading
order. Downloaded chapters come from disk (upscaled pages included), the others from the source;
each CBZ has a ComicInfo.xml. Progress, Cancel and then "Exported · Show in folder" show in one bar
at the bottom right; it closes on its own only when you go to another page. Core 0.20.0.

Checked (in the app, demo source):
- Right-click chapter 5 (downloaded, upscaled) → save dialog suggests the .cbz name → "Exported";
  the file has 6 WebP pages + ComicInfo.xml. "Show in folder" opens Explorer with it selected.
- Ctrl+A on all 5 chapters → "Export as CBZ" → ZIP with 5 CBZs, Ch. 1 to Ch. 5; downloaded ones
  from disk, the rest fetched.
- Reader top bar button → save dialog; Esc in the dialog → nothing written, reader unchanged.
- The result bar no longer covers the reader's slider after you open the reader. Dark theme.
- The menu offers it for locked chapters only when they're downloaded (they can't be fetched).

Not checked:
- Cancel while exporting: demo chapters export in under a second, so there was no time to press it.
  The core test covers a stop half way (no file, no leftovers).
- Ctrl+click selection with the mouse (the VM's input tool drops modifiers; Ctrl+A used).
- A real source with many chapters (speed, a page that fails half way).

## M4 upscaling, part 3: Anime4K (2026-12-17)

Anime4K CNN x2 (M) as HLSL compute shaders on Direct3D 11 (design 5.1), GPU only. The upstream mpv
shaders are ported mechanically by `windows/tools/anime4k_to_hlsl.py` into
`Comicly/Assets/Shaders/Anime4K/` (weights copied, never retyped) and compiled at first use with
Windows' own compiler (under 0.3 s for all 9 passes). Pages run in 512 px tiles with 8 px of overlap;
3× and 4× run the network twice (3× scaled down from 4×). The capability probe gets a fourth path
(the high-performance GPU; Microsoft's software renderer counts as none, except with the developer
switch). Core 0.19.0 passes the model to `PageUpscaler`, so Download upscaled uses the T5 model.
UI: T5 "Model" (with an "Anime4K" row under This device), R3 "Model" per title, R7 "Upscale again
with Anime4K / animevideov3" for one page, About credits Anime4K again. Where only one model can
run, that one is used and the other is disabled with the reason on hover.

Checked (in the app, developer switch: Anime4K on WARP, animevideov3 on the CPU):
- T5 shows "GPU · Anime4K · WARP (software) · about 254 ms a page · Ready"; Model box switches to
  Anime4K and its description follows.
- R3 Model → Anime4K: pages upscaled (1600×2400 from 800×1200), clean edges, no tile seams;
  status "Running on the CPU · WARP (software)". 3× (2400×3600) and 4× (3200×4800, two runs, no
  seams) checked on disk.
- R7 "Upscale again with animevideov3" redoes that page only; the menu then offers Anime4K; the
  compare view names the page's model.
- Download upscaled with Anime4K: 6 pages baked as lossless WebP in about 3 s (animevideov3 on the
  CPU took about 50 s).
- No upscaler (fresh data, no switch): "GPU · Anime4K · No GPU found · Not available"; Model and the
  rest disabled with the reason on hover. 99 Windows tests, 76 core tests, UI smoke test pass.

Not checked:
- A real GPU (QUESTIONS #33): speed against the 600 ms budget and how it looks; WARP is a stand-in.
- A GPU fast enough for Anime4K but not animevideov3 (the "only Anime4K" fallback in R3, T5, O6).
- A lost GPU device mid-page (driver reset): it should fail that page and reopen on the next.

## M4 upscaling, part 2: Download upscaled (2026-12-17)

Core 0.18.0 bakes after a download (design 5.2): the chapter is readable offline at once, then the
core's bake thread upscales each page through the platform's `PageUpscaler` (Windows: the same
Windows ML pipeline as live reading) and saves WebP lossless (libwebp; about a third smaller than
PNG, the pure-Rust encoder came out 25% larger) or PNG; the manifest switches over and the
originals go only when every page is done. Pause, cancel, resume after pause (keeps finished pages),
waits while the device can't upscale, power rules from Windows' PowerManager. Windows: "Download
upscaled" in M3 (chapter menu), M4 (selection bar), the title's Download menu and L4 ("Download
unread upscaled"), each shown only when the device can upscale and it changes something; L11 shows
"Upscaling 4 of 6 pages · 2×" / "Downloaded · waiting to upscale" / "Waiting · then upscaled 2×";
"Upscaled 2×" badge in the chapter row (M1); reader chip "Upscaled 2×" and no live upscaling on such
a chapter; T5 › Download upscaled (Saved format, Only while charging — hidden on a PC without a
battery —, Pause in energy saver). The finished notice counts each chapter once.

Checked (in the app, CPU developer switch, demo source, light and dark):
- M3 Download upscaled on one chapter: downloaded, then "Upscaling 1 of 6 pages · 2×" in L11, then
  6 × `0001.x2.webp` (RIFF/WEBP) in the folder, originals gone, badge "Upscaled 2×", menu then offers
  neither Download nor Download upscaled; reader shows the WebP pages, chip "Upscaled 2×", nothing
  added to the live cache.
- M4 selection bar with two chapters (Download, Download upscaled, Mark read): one upscaling while the
  other downloads; cancelling the one upscaling keeps its downloaded originals and leaves no partial
  files; Pause all mid-bake keeps the 4 pages done, Resume finishes the rest (PNG format that time).
- Title Download menu and L4 "Download unread upscaled" ("3 chapters added to Downloads": two to
  download and upscale, one already downloaded to upscale only); Cancel all empties the queue.
- No upscaler (fresh data folder): no upscaled entries in any menu; T5 section disabled with the reason
  on hover.
- Fixed while there: the title's Download menu offered "Delete downloaded chapters" with nothing
  downloaded; it now shows only when something is.
- 76 core tests (+ clippy), 99 Windows tests pass.

Not checked:
- Real NPU / GPU (QUESTIONS #33); "Only while charging" and energy saver on a laptop (this VM has no
  battery; the core rule is unit-tested); a chapter with pages too tall to upscale (skipped pages keep
  the original — unit-tested only).
- L5 library multi-select has no Download on Windows yet, so no Download upscaled there either.
- The "serious thermal state" pause from the design isn't done (Windows has no simple thermal API).

## M4 upscaling, part 1 (2026-12-17, after the overnight session)

Owner asked to move on to upscaling. Built: core 0.17.0 (upscale settings, per-title choice,
look-ahead order, LRU disk cache, O6 step) and on Windows the real upscaler replacing the preview
stub: Real-ESRGAN AnimeVideo v3 as ONNX (converted from the official weights with
`windows/tools/export_animevideov3.py`, 2.5 MB, BSD-3 notice next to it) through Windows ML
(`Microsoft.WindowsAppSDK.ML`, ONNX Runtime 1.28 + DirectML, about +43 MB). Capability probe in child
processes (`Comicly.exe --probe-upscaler npu|gpu|cpu …`) so a driver that fails hard can't take the
app down; result cached in `upscale-probe.json` until the app changes. 256 px tiles, 16 px overlap,
fixed tile shape for NPUs, 4× model output averaged down to 2× / 3×. Reader: original first, then the
page on screen and N ahead, swapped in as they finish (paged and strip); chip shows `2× · GPU`;
hold for original; R8 compare uses the real result; R3 switch disabled with the reason when the
device can't. New T5 Settings › Upscaling, O6 onboarding step, developer switch "Upscale on the CPU".

Checked (in the app on this VM, light theme, normal window):
- O6 on a fresh data folder: 4 steps, "No NPU or GPU that can upscale" (true here: no NPU; the
  WARP DirectML adapter makes the probe child crash, which the app reports as "The driver stopped
  while testing" and survives).
- T5 unavailable state: rows disabled, reason shown on hover; with the CPU switch: "Ready · CPU,
  about 11.1 s a page", rows enabled.
- Reader with the CPU switch: R3 switch on → chip `2× · CPU`; the page on screen and 3 ahead were
  upscaled 800×1200 → 1600×2400 (about 5–6 s each) into the core's cache; R8 compare shows
  "Original · 800 px | animevideov3 2× · 1600 px"; Esc closes compare and the pane; turning it off
  removes the chip; right to left spread; the choice is still there after leaving and reopening.
- 98 Windows tests, 74 core tests (+ clippy) pass.

Not checked:
- Real NPU / GPU speed and image quality (no accelerator on this VM). QUESTIONS #33.
- Dark theme and a maximized window on T5 / O6; hold-for-original and "Original" scaling with an
  upscaled page; the 10-failed-tiles stop (no way to make tiles fail here).
- 150 ms cross-fade when the upscaled page arrives: not built (the page swaps at once).
- Download upscaled, Anime4K: not built, not shown. QUESTIONS #32.

## Where things stand (2026-12-18, overnight session on `windows/m3`)
- **M3:** sync test plan run on AniList (S1–S9 Checked, S10 needs the owner) and MyAnimeList (S1, S3, S5, S6, S9 Checked). Title-page and F5 pulls added (core 0.15.0). Details and the owner list in `docs/status/windows-test-2026-12-17.md`.
- **L10 Updates feed (M2 gap) built:** core 0.16.0 `refresh_library` / `chapter_updates`; F5 on Library or Updates and the Refresh button pull the tracker and check sources; app-open refresh, metered-network skip and the new-chapters notification follow Settings › Library. Updates groups new chapters by day; click reads, the row button downloads, right-click marks read/unread. Not done: L10's "Mark all read".
- **Fixes from the 2026-12-17 test:** B1, B2, B3–B9, B12–B16, B19–B20, B22–B25, U1–U3, U5, U8 (see the report for which are Checked in the app).
- **Next:** owner answers (B10, B18, U10, S10, MangaBaka, MangaDex); remaining U items (U4, U6, U7, U9, U11–U17); then M4.

## Where things stand (2026-12-15, handoff to local work)
- **Done and on `main`:** M0, M1 (Phase A + B), app-size cut, signed MSIX with `Install-Comicly.ps1`, owner feedback W1–W3, multi-file source install. Last green `windows.yml` runs are linked in the sections below.
- **On `windows/feedback-3` (PR #1, not merged):** fixes for the 2026-12-15 test pass (W4) and the owner's source-list testing (W5–W12, `docs/status/windows-feedback-w5.md`).
- **Alpha v0.1 (owner request, 2026-12-15):** a deliberately simple reader ahead of M2. Tapping a chapter opens its pages (core `pages`) in one vertical, zoomable strip with previous / next chapter, Esc and F11 (full screen). No reading progress, history per chapter, paged modes or downloads yet; those stay M2. About shows "alpha v0.1". Released as a zip of the x64 build on GitHub (tag `windows-alpha-v0.1`).
- **Alpha v0.2 (owner request, 2026-12-16):** the M2 reader (paged and strip modes, progress, resume, settings), downloads, library sort and filter, crash reports, and AniList sign-in, two-way sync and automatic linking (M3 slices 1–3a). Zip of the x64 build on GitHub, tag `windows-alpha-v0.2` on `windows/m3`; app 0.2.0, core 0.5.0.
- **Alpha v0.2.1 (owner request, 2026-12-16):** Change source (M10) as a button on the title page, in its In library menu and in each library title's menu; library Select mode (Ctrl+A selects all, Esc leaves) with Change source for the selection, moving each title to its clear name match on one source (core 0.6.0 `migrate_titles`). Middle click in the reader no longer turns pages (only a left press does). The AniList account row hides when signed out.
- **Open:**
  - **M2** (reader + downloads): plan below; waits for the M2 core API (read state / page position / history chapter, download queue + progress events).
  - **Core 0.2.8** (B6 browser check): `CoreError::Challenge` + `set_web_session` → WebView2 pane; `CoreHost.Translate` has a default branch, so it builds before the explicit case is added.
  - **Trimming** stays off (crash in CsWinRT, see “App size”); retry with a newer CsWinRT / Windows App SDK.
  - **Cross-platform follow-ups passed to the orchestrator:** W1 (iOS icon spark also touches the C), W2 (true black visible in light mode — check iOS/Android).
- **Building locally on Windows:** install rustup (+ `x86_64`/`aarch64-pc-windows-msvc`), VS Build Tools with ARM64, .NET 10 SDK; run `core/scripts/build-windows.ps1`, then
  `dotnet publish windows/Comicly/Comicly.csproj -c Release -r win-x64 -p:Platform=x64 -o publish/win-x64`.
  Tests: `cd windows; dotnet test --project Tests/Comicly.Tests.csproj` (view models against the real core) and
  `COMICLY_EXE=<path>\Comicly.exe dotnet test --project UITests/Comicly.UITests.csproj` (UI; set `COMICLY_UI_TOUR=1` for the screenshot tour).
  Developer options: click the version in Settings › About five times → Settings › Advanced › Demo sources.

## Stack
- C# / .NET 10 (LTS), WinUI 3, **Windows App SDK 2.7.2**, CommunityToolkit.Mvvm 8.4.2,
  CommunityToolkit.WinUI SettingsControls + Segmented 8.3.
- Unpackaged, self-contained (`WindowsPackageType=None`, `WindowsAppSDKSelfContained=true`,
  `SelfContained=true`). Minimum Windows 10 1809. x64 + ARM64.
- Projects:
  - `windows/Core` — generated C# bindings (`Comicly.Core`, public since core 0.1.1) + `runtimes/win-<arch>/native/comicly_core.dll`, both produced in CI by `core/scripts/build-windows.ps1` (gitignored).
  - `windows/ViewModels` — UI-free view models and `CoreHost` (all core calls via `Task.Run`, events re-posted to the UI thread). Plain `net10.0`, so it builds and tests on Linux too.
  - `windows/Comicly` — the WinUI app.
  - `windows/Tests` — xunit v3 view-model tests against the real core (in-memory + on-disk), run on a single-threaded "UI" context.
  - `windows/UITests` — FlaUI smoke test that drives the published exe.

## M0 — done
- **Shell (2.2 / ch. 10):** title bar (`TitleBar` control) with app icon, “Comicly” and the search box (Ctrl+K); `NavigationView` `PaneDisplayMode=Auto` (expanded ≥ 1008, compact ≥ 641, minimal below — hamburger and a search button move into the title bar). Library, Updates, Downloads, Browse, History, Search; Settings in the footer. Ctrl+1…5 = Library, Browse, History, Search, Settings; Alt+← / title-bar back.
- **Folders** under Library from `core.folders()`: “All” (count from `library_count()`, hidden when Settings › Library turns it off), the 6 tracker folders, custom folders. Refresh on `FoldersChanged` / `LibraryChanged`.
- **L12** empty library (Connect a tracker → Coming in M3, Browse sources → Browse, Import a backup → Coming in M5); L1 grid ready for when `library()` returns titles. Empty states for Updates, Downloads, Browse (Add a source list → Coming in M1), History, Search (S2 start: query box + All/Library scope).
- **Theme:** lime tokens from 6.1/6.2 in `App.xaml` (accent fills #9FC131 with #11170A text, accent text #B4D454 dark / #4C6700 light, tinted neutrals), dark / light / true black, high-contrast falls back to system colors. Mica on Windows 11, solid fill on Windows 10; true black turns Mica off. Re-themes live on `SettingsChanged`. No literal colors in views.
- **T1** Settings root with every row (preferred-tracker card, Incognito switch — stored in core, General / Sync & data / Other); unbuilt rows open “Coming in M<n>”.
- **T2** Appearance: theme (System / Light / Dark), true black, accent (Lime; custom = later), covers per row (core `grid_columns_landscape`, 2–10), cover title.
- **T3** Library: create / rename / delete / reorder custom folders (core errors shown in the dialog or an InfoBar), default folder for new titles, show “All”, badges, click on cover, resume button and all five refresh options (core 0.1.2) — every row reads/writes `core.settings()`.
- **Library grid** splits each row into `grid_columns_landscape` covers (2–10, Settings › Appearance › Covers per row) and re-lays out live.
- **T12** About: version 0.1.0 (1), core version, GPL-3.0, placeholder icon, links and credits.
- **App icon:** placeholder lime squircle with a dark “C” and spark (`Assets/Comicly.ico`, `AppLogo.png`).
- **Accessibility:** `AutomationProperties.Name`/`AutomationId` on navigation items, folders, cards and controls; heading levels on page titles and sections; text uses the WinUI type ramp (text scaling respected, no fixed text heights).
- **Tests:** 21 view-model tests (folders, events, settings round-trips and field preservation, folder CRUD/reorder, errors, settings catalog, About). CI gate: UIA smoke test (launch → Settings → Library). A non-blocking screenshot tour (every destination, Ctrl+3, T1 → T12, Coming soon, T3 create folder, T2 light / dark + true black, compact 600 × 900) passes and its screenshots — uploaded as `ui-screenshots` and printed as base64 in the log — were checked against the L12/T1/T2/T3/T12 mockups in light, dark and true black, desktop and compact.
- **Artifacts:** `comicly-windows-x64` and `comicly-windows-arm64` (zip of the self-contained publish folder; unzip and run `Comicly.exe`), uploaded before the UI tests. First green run: https://github.com/NTXetyee/comicly/actions/runs/49464853691

## M1 Phase A (branch `windows/m1-a`)
- **F1:** invoking the destination that is already shown pops its sub-pages back to the root (e.g. Settings › About → Settings); at the root it scrolls the page to the top. Works for folders under Library too.
- **F2:** compact page headers: titles and Settings breadcrumbs use the 20 epx Subtitle style with less top margin.
- **#2:** Donate hidden (Settings root and About).
- **#13:** nothing on Windows is shown disabled for being platform-specific; the portrait-columns setting was never shown (Windows uses `grid_columns_landscape`). Rows that are simply not built yet still open “Coming in M<n>”.
- **Onboarding shell:** first launch shows O1 Welcome (Get started · Import a backup → “arrives in M5” · Skip setup) then O4 Sources (Continue · Later), with step dots and Back. The flow is a list of pending steps from `IOnboardingStore`, so M3/M4 steps slot in and existing users only see new ones. **Stubs until core 0.2.0:** `InMemoryOnboardingStore` (onboarding shows on every launch) and O4's source list is a marked preview with Install disabled.
- **#5:** CI builds an unsigned MSIX per architecture (`comicly-windows-x64-msix`, `comicly-windows-arm64-msix`) next to the zips.
- Elements built in code now take their colors from ThemeResource styles, so they follow the chosen theme even when it differs from the system theme.

### Installing the MSIX
CI signs every MSIX with the Comicly test certificate (`windows/signing/comicly.pfx`, subject `CN=Comicly`,
password from the `ANDROID_KEYSTORE_PASSWORD` secret; RFC 3161 timestamp from DigiCert when that host answers)
and checks that the signer and the package publisher are both `CN=Comicly`. Fork pull requests have no secrets,
so their packages stay unsigned (the log says so). Each build's version is `0.1.<run number>.0`, so installs
update in place. Each MSIX artifact also holds `Comicly.cer` and `Install-Comicly.ps1`: right-click the script →
Run with PowerShell. It trusts the certificate in `LocalMachine\TrustedPeople` once (one elevation prompt) and
then runs `Add-AppxPackage` for the current user.

## M1 Phase B (branch `windows/m1-b`, core 0.2.2)
- **Onboarding** progress comes from the core (`onboarding_state` / `complete_onboarding_step`). O4 (owner decision 21: no sources, no links) offers “Add a list by URL” and “Install a source file” (.aix via the file picker → `install_source_package`), plus Later.
- **Settings › Source Lists (T9):** empty state explaining lists; add by URL (Enter or Add), refresh, remove (asks first); per-list errors show as a warning icon.
- **Browse (B1):** “Install a source file” and “Source lists” in the command bar; installed sources (preferred first) with Update, Make preferred and Uninstall (asks first); “Available from your source lists” with Install. Lists that were never fetched are fetched once per launch.
- **Source page (B2/B3):** listings as toggle buttons, search box, a Filters flyout with every Aidoku filter kind (text, sort with ascending, check / three-state include-exclude, select, multi-select, note, range), infinite scroll.
- **Search (S1/S2):** “In your library” first, then each installed source (preferred first) filling in as it answers; `global_search_streaming` runs on a background thread. All / Library scope.
- **Title page (M1/M2/M9):** cover, title, authors, status, description (More/Less), tags, chapters; Add to library goes straight to the default folder when set, otherwise a folder picker; In library ▾ → Edit folders, Remove (asks first); Open in browser. Opening a title records it in History. Clicking a chapter says reading arrives in M2.
- **Library (L1/L2):** real covers (loaded with `image_request` headers, cached in memory), unread/downloaded badges and cover title from settings, grid or list (Display menu, saved in the core as `library_list_view`), click opens the title.
- **History (H1):** by day, newest first; remove one, clear all (asks first); incognito notice (the core records nothing).
- **Advanced:** hidden Developer section — click the version in About five times — with the “Demo sources” switch (restart). UI tests set `COMICLY_DEMO_SOURCES=1`.
- **Errors:** core errors read as plain sentences (network, source, invalid or duplicate list …); a source that needs the WASM runtime says it arrives in a later update.
- **Tests:** 38 view-model tests against `Core.in_memory()` and its demo source (lists, install/update/uninstall/preferred, listings and paging, filters, streaming global search, title → add to folder → library → history, default folder, incognito, onboarding in the core). The screenshot tour walks onboarding → Browse → demo source → title → add to folder → Library → History → Search.

## M2 plan (reader + downloads) — in progress on `windows/m2` (started 2026-12-15)
Core 0.2.11 merged (migrations 4–6; a 0.2.7 database upgrades cleanly, history kept). Slice order:
1. progress on the alpha reader (`record_progress`, `resume_point`, `adjacent_chapters` instead of the app's own
   chapter order), title page read state + Continue, Library Resume;
2. B6 browser check (WebView2; friendly message when the runtime is missing; image hosts too);
3. reading modes, chrome, keyboard, panes; 4. downloads.
Every slice ends with VM tests, a tour step and a status note.

**Slice 1 done (reading progress):** the reader reports the page on screen (middle of the viewport; the bottom
of the strip = last page) to `record_progress`, at most once a second plus the last page at once and a flush on
leaving or changing chapter; it opens on the saved page; previous / next come from `adjacent_chapters` (the app's
own order guess is gone). Title page: read chapters dimmed, "Page 5 of 12" for chapters in progress, a
Start / Continue button from `resume_point`, right-click Mark as read / unread / previous as read. Library: Tap on
cover = Resume reading works, "Resume reading" in the cover menu, and the floating Resume button (Settings ›
Library) continues the title read last (newest history entry with a chapter). Downloaded pages (`file://`) load from
disk. Tests: 5 new VM tests (order, throttle, read on last page, resume page, mark read, incognito, Library resume);
the tour scrolls a chapter to its end and checks Continue.

**Slice 3a done (reader rebuild, owner feedback W13–W17; moved ahead of B6 on the owner's request):** core 0.2.12
adds the reader settings and a per-title mode choice (Default / Automatic / LTR / RTL / Vertical / Long strip).
The reader now has: paged right-to-left and left-to-right (one spread at a time; two pages side by side in a wide
window or with Page layout = Double, the cover and wide pages alone; scaling fit screen / width / height /
original), vertical (gaps) and long strip; an end-of-chapter page (R5) with what comes next, and turning back from
page 1 opens the previous chapter on its last page; bars that float over the pages and hide while reading (mouse
near the top or bottom brings them back) with a "Ch. 5 · 34 %" chip; a page slider; the per-title mode menu in the
top bar (W17). Input: Ctrl+wheel zooms at once around the pointer (W14); right-drag pans, a still right click
opens Save image / Copy image / Reload page (W15, R7); clicks on the left / right half turn pages, mirrored by
the direction, per Settings › Tap zones (W16, see QUESTIONS #22); the wheel turns pages in paged modes at fit
size; ← → (by direction), Space / Shift+Space, Page Up / Down, Home / End, [ ], F11, Esc. W13: the navigation
pane is hidden in the reader and full screen hides the title bar too. Pages are cached in memory (256 MB) and
preloaded (Settings › Pages to preload); a page that fails shows Try again. Keep screen on while reading.
Background black / gray / white. Tests: spreads, paged turns + end page + chapter edges, per-title mode, reopening
a finished chapter, preload (56 unit tests). Tour: strip, mode menu, paged, end page (not run locally this time:
the owner was using the PC; CI runs it).
**Slice 3b (owner: "R1 to R8, no need for R6"; prepare the upscaling UI now):** R3 pane on the right (mode
tiles for this title plus Default / Automatic; Upscaling; Display: page layout, scaling, background, strip gaps;
Controls: click zones, swap, hide bars, keep screen on), R4 chapter pane (read state, opens a chapter), R7 adds
Share (Windows share sheet) and, with upscaling on, Compare with original / Upscale again with the other model,
R8 compare view (drag the divider; a hidden slider moves it by keyboard and screen reader), hold a page to see
the original, the upscale chip in the top bar and the mini chip. Upscaling is a STUB: plain resize labelled
"preview", choices in memory per title (CORE_REQUESTS #15); paged modes only, the strip shows originals. Text
pages are never paired in a spread. Hidden bars fade but stay reachable by Tab and screen readers.
Owner feedback W19–W28 fixed (see windows-feedback-w5.md); the band above the reader was the closed startup
InfoBar's margin.

**Slice 4 — T4 Settings › Reader:** reading mode default (Auto / the four modes), page layout, background,
scaling, click zones + swap, hide bars, pages to preload (0–10), strip gaps, keep screen on; all core settings
the reader and its R3 pane already use. Left out per decision 13: volume keys and double tap (phone only); crop
borders, split wide images, "mark read at" and skip duplicate chapters wait for the core (CORE_REQUESTS #15 for
crop borders). Read = last page, said under the list.

**Slice 5 — B6 browser check (core 0.2.8):** `CoreHost` runs every source call (listings, filters, browse, details,
pages, reading mode, add to library) through `RetryAfterChallenge`: a `Challenge` opens the in-app browser
(`Services/BrowserCheck`, a `WebView2` in a dialog over the window, with a banner, the host, Reload, Done and
Cancel). When a page loads without a challenge (or on Done) its cookies (`CookieManager`, HttpOnly included) and
`navigator.userAgent` go to `set_web_session`, the dialog closes and the call runs once more; the core decides
whether that worked. `ChallengeGate` keeps it to one browser at a time, and calls challenged on the same host
share it. Closing it fails the call with "<host> asks for a quick browser check. Try again to open it."
Global search shows "Asks for a quick browser check. Open this source to do it." Reader page images detect
checks themselves (`cf-mitigated: challenge`, or 403/429/503 from Cloudflare / DDoS-Guard), open the browser
and retry with the new session (STUB header merge, CORE_REQUESTS #17); covers never open it. A closed image
check isn't asked again for 5 minutes. WebView2 profile: `<data dir>\WebView2` (`WEBVIEW2_USER_DATA_FOLDER`).
Missing runtime: a message and a link to the WebView2 Runtime. Settings › Advanced lists the sites and clears
their cookies (core + the WebView2 profile, on its next open). Unit-tested with a fake browser (gate sharing,
retry once, closed browser); **not yet tried on a real site** (the demo source has no check).
Later: B4 source settings with "Log in through browser" (needs a mode that doesn't close by itself).

**Slice 6 — downloads (core 0.2.10, finishes M2):** the core owns the queue, the worker and the files; the app
shows them. L11 Downloads lists the queue in the core's order, with "Downloading", "Waiting" and "Failed" sections.
Each row has pages done of total with a progress bar, and Cancel / Retry. A row whose error is a challenge URL gets
"Open check" (B6 browser, then retry and resume). Right-click moves a row to the top, up or down (no drag yet).
Pause all / Resume all sits in the header, and the space used is in the footer. Title page: "Download" (unread / all /
delete downloaded), a mark per chapter (downloaded, queued, failed), and Download / Delete download on right-click.
Library right-click: "Download unread" (oldest first), with a tip that links to Downloads. T6 Settings › Downloads:
location (FolderPicker; old downloads stay put), Open, and space used. A Windows notification fires once the queue
empties ("3 chapters of X ready to read offline"); clicking it opens Downloads. The reader reads downloaded
chapters from disk (`file://`, already handled by `ImageLoader`). Unit-tested on the demo source (download, read
from disk, delete; pause, cancel, resume; library "Download unread"). Not built: Wi-Fi only, parallel downloads,
automatic downloads, delete after reading and CBZ (T6 rows). The core has no settings for them (CORE_REQUESTS #18),
so the page leaves them out (QUESTIONS #26). L10 "download from Updates" waits for library refresh (CORE_REQUESTS #12).
Offline: when the source can't be reached, the title page lists the chapters the core stored (`stored_chapters`)
with a note, so downloaded chapters still open; the reader already prefers stored chapters. Not built vs. the
mockups: per-row pause (the core pauses the whole queue), drag to reorder (menu instead), M4 multi-select.
Not yet checked by hand: reading with the network off, the notification on a real install, the queue rows on
screen (the UI smoke test now shoots the title page and L11 after "Download unread").
L3 sort and filter (owner test, 2026-12-16): Display › Sort by (last read, title, unread count, reverse) and
Filter (unread, downloaded), an app-side STUB kept in windows-ui.json until the core has them (CORE_REQUESTS #19).
**M2 features are in on Windows; waiting on the owner's test pass.**
Based on design R1–R8, L10/L11, T4/T6 and chapter 10 (Windows). UI only after the M2 core API lands.

**Reader (R1/R2)** — a full-content `ReaderPage` in the frame (back returns to the title), dark reader background
from its own setting, not the app theme.
- Modes from `MangaDetails.viewer` + Settings › Reader: paged RTL/LTR (custom pager on a `ScrollViewer` with snap points,
  double page on wide windows), vertical, long strip (`ItemsRepeater` + `StackLayout`, virtualized).
- Chrome as in the win kit: top `CommandBar` (back, title/chapter, chapter list, settings, full screen) and a bottom bar
  with prev/next chapter and a page `Slider`; click the middle to toggle, auto-hide. Mini chip with “Ch. 99 · 34 %”.
- Keyboard (ch. 10): ←/→ · Space · PgUp/PgDn pages, [ ] chapters, Home/End, F11 full screen, Esc leaves full screen /
  closes panes, U upscale (M4). Mouse wheel turns pages in paged modes; Ctrl+wheel zooms.
- Pages from `pages(source_id, key, chapter)`: images via the existing `ImageLoader` (page headers come resolved in
  `Page.headers`), decoded to window width, a bigger memory cache plus preloading “Pages to preload” ahead; Markdown
  text pages in a `RichTextBlock`. Canvas/zip chapters show the friendly `Source` error.

**Panes** — R3 reader settings and R4 chapter list as right side panes (`SplitView`, inline on wide, overlay on compact);
R6 page overview as a thumbnail grid flyout from the page counter; R5 end-of-chapter transition page (next chapter
preview; tracker push note waits for M3); R7 right-click `MenuFlyout`: save page (FileSavePicker), copy image, reload
(compare / re-upscale hidden until M4, per #13).

**Progress & history** — mark read / page position / history with chapter through the core (M2 API), honouring
incognito; title page shows read state and a Continue button; Library Resume button and the “Resume reading” cover
action start working.

**Downloads (L10/L11, T6)** — queue, progress and storage owned by the core; Windows shows the queue page, per-title
download actions, Settings › Downloads (location via `FolderPicker`, defaults under `%LOCALAPPDATA%\Comicly`), and an
app notification when a download finishes (`AppNotificationManager`, unpackaged registration).

**B6 browser check (core 0.2.8)** — `CoreError::Challenge` opens an in-app `WebView2` pane on the source URL; when the
page passes, cookies + user agent go to `set_web_session(...)` and the call is retried. `CoreHost.Translate` already has
a default branch, so the new error compiles; it gets its own case and a `ChallengeRequired` kind.

**Tests** — view-model tests on the demo source (6–10 image pages + a text page per chapter): paging, chapter
boundaries, preload window, progress/incognito, downloads; the screenshot tour opens a chapter, turns pages, reaches
the end-of-chapter page and toggles full screen.

**Needs from the core** (to request when the M2 API is drafted): read-state / page-position / history-chapter calls
and events, the download queue API with progress events, and `Challenge` + `set_web_session` (0.2.8).

## M3 plan (trackers, AniList first) — started 2026-12-16 on `windows/m3`
Owner decision 25: AniList only to start, using real accounts, with the list backed up first. Sync is shared
behaviour, so it is built in the core (core 0.3.0+), and the Windows UI sits on top.
- **Slice 1 (core 0.3.0, done; nothing writes to AniList):**
  - AniList implicit-grant sign-in in an in-app WebView2. It stops at `comicly://auth/anilist` and hands the
    fragment to the core, so nothing is registered with Windows.
  - The token goes to PasswordVault (`TokenStore`, resource "Comicly"), and the core keeps it in memory only.
  - Settings › Tracking (T7): Connect, account, "Check list" (read only), "Back up my list" (JSON file),
    Sign out.
  - AniList client id 60281 (registered by the owner 2026-12-16, redirect `comicly://auth/anilist`) is built
    into the core (0.3.1). Owner decision: one built-in id, so users only press Connect and log in.
- **Slice 2 (core 0.4.0, done 2026-12-16):** two-way sync.
  - The core pulls on start and when the window comes back (at most every 5 minutes), and on "Sync now".
  - Every sync first saves the list to `%LOCALAPPDATA%\Comicly\tracker-backups` (the first one is kept for
    good), and nothing is sent before a backup exists.
  - Reading, tracker folder moves and removing a linked title (decision 24) are sent 3 s later.
  - Settings › Tracking: Sync now, Waiting to send, List backups, and Link titles. That page lists AniList
    titles without a source: Link… searches the sources and adds the title to the library in its AniList
    folder with AniList's progress. It also lists titles removed on AniList (Keep / Remove).
  - Linked titles can be re-linked (Change source…) or unlinked without touching AniList.
  - The queries were checked against AniList's live schema without a token (nothing written).
  - Not verified on the owner's real list yet. Adding a title from a source doesn't create an AniList entry
    yet (that needs matching, slice 3). QUESTIONS #27: unread on a linked title doesn't lower AniList.
  - Known flake: core test `download_queue_order` failed once in four runs (the worker can start before
    the pause); not from M3.
- **Slice 3a (core 0.5.0, done 2026-12-16): automatic matching (3.4).** After a sync, unlinked titles are
  searched for in the installed sources and clear matches link by themselves. Progress shows in Settings ›
  Tracking and on Link titles. Adding a title from a source links it to the AniList entry with its name. The
  score is the name alone (no authors or years in the list query), with a strict threshold.
- **Slice 4 (core 0.7.0 + Windows, done 2026-12-16):**
  - Sync center (L8) from the library's sync line, with AniList state, Sync now, Needs your attention, and
    recent activity with Undo.
  - Tracking sheet (M6/M8) from the title page's AniList tile, for status, chapters and score; it can also
    find and track an untracked title, or remove it.
  - Title page rebuilt as the M1 mockup in two columns.
  - Library tracker badge.
  - Unread lowers AniList (QUESTIONS #27).
  - Adding a title creates the AniList entry when the match is confident.
  - Cover fallback (CORE_REQUESTS #14).
  - Checked on the owner's real list (2026-12-16 morning): the Sync center showed 41 real pulled updates
    with Undo; the title page and sheet show "Ch. 56 synced".
  - Not yet done: a sheet save round-trip against real AniList (backup in
    `%LOCALAPPDATA%\Comicly-backup-20261216-m3night`).
- **Slice 5a (core 0.8.0 + Windows, 2026-12-16): MyAnimeList, edited by hand (3.3).**
  - Settings › Tracking › MyAnimeList: Connect (PKCE in the in-app web view) and Sign out.
  - The token is a JSON blob in PasswordVault, stored in parts because Credential Manager caps passwords at
    2560 bytes. The core refreshes it and the app saves the new one (`TrackerTokenChanged`).
  - The tracking sheet lists MyAnimeList with Connect / Track / Edit and "N chapters behind".
    - Track (M8) searches MAL. A title already on the list is linked as it is; otherwise it is added.
    - Edit (M7) re-reads the entry, then prefills status, chapters (Comicly's progress when ahead) and
      score 0–10. It sends only on Save. "Stop tracking", optionally also removing the title from the list.
  - Core tests use a fake MAL. Not checked live yet: it needs the owner to sign in.
- **MyAnimeList checked live (2026-12-16 13:35, owner's account, build `pub-m3-c`):**
  - The owner signed in, so the redirect works.
  - Track on "Bus for Two": search found "Futari Bus", and tracking added it to the MAL list as Reading,
    Ch. 56. The list was backed up first (`myanimelist-2026-12-16.json`, holding the one entry already
    there).
  - Edit read the entry back. Setting score 7 and saving round-tripped. "Stop tracking" with "also remove"
    took it off the list, and the search confirmed it's gone, so the list is back as it was.
  - After restarting Comicly, MyAnimeList was still signed in. The token is 1617 characters, stored in two
    Credential Manager parts.
- **Open bugs:**
  - Fixed in core 0.8.2: the sync line said "41 updated" on every sync, because titles where AniList was
    ahead of the source's chapters were marked again each pull. Checked live: "Everything matches".
  - Fixed: the Settings home page "Preferred tracker" card said "Connect" even while signed in. It now
    shows "AniList · Preferred tracker · Signed in as … · <last sync>" (checked live).
- **Slice 5b (core 0.10.0 + Windows, 2026-12-16): Kitsu, edited by hand.**
  - Settings › Tracking › Kitsu: Connect opens a Comicly dialog (email or username + password; the
    password goes to Kitsu once through the core and is never kept), and Sign out. The token goes to
    Credential Manager under `kitsu`.
  - The tracking sheet lists Kitsu with Connect / Track / Edit, like MyAnimeList. The score steps by 0.5.
  - Core tests use a fake Kitsu. **Not yet checked against the real Kitsu** (build `pub-m3-kitsu`).
    Unverified API details: JSON token request without a client id/secret, and the library-entry filters.
  - First live try (owner): the username was refused ("didn't accept that email or password"). Kitsu's
    password sign-in takes the email, so the field now says Email and the error explains it (core 0.10.1,
    build `pub-m3-kitsu2`). A sign-in through kitsu.app's own web page is possible by reading the site's
    session, but Kitsu doesn't document that; the owner chose to keep the email form.
- **Cloud session, 2026-12-16 evening (owner travelling).** Built and pushed on `windows/m3`; nothing was
  tried against the real trackers (no Windows or tracker access in the cloud). CI: core tests + clippy,
  Windows build, unit tests and UI smoke.
  - **W6.1 fixed:** the Tracking tile's tooltip sits on a wrapper, since WinUI shows none on a disabled
    button: "Add to library first" outside the library, "Tracking" inside it.
  - **MangaUpdates (core 0.11.0), edited by hand.** Settings › Tracking › MangaUpdates: Connect opens the
    password dialog (username, not email; the password is sent once and never kept), Sign out. The session
    token goes to Credential Manager under `mangaupdates`; there is no refresh, so a dead session shows as
    signed out. The sheet lists it with Connect / Track / Edit. Statuses are its five lists (Re-reading
    isn't offered: MangaUpdates has no such list), the score is the user's own 1–10 rating. Every list
    (default and custom) is backed up before the first write each day. API shapes were checked against an
    open-source reader's MangaUpdates client, since mangaupdates.com isn't reachable from the cloud.
  - **MangaDex (core 0.12.0), edited by hand with a personal client.** MangaDex has no app sign-in; each
    user creates a personal API client on mangadex.org (Settings › API clients) and waits for approval.
    The dialog asks for client id, client secret, username and password; the client stays in Credential
    Manager with the token (`mangadex`), never in the repo. MangaDex keeps a status and a 1–10 rating but
    no chapter count, so the edit form hides chapters and the sheet shows only the status. Statuses and
    ratings are backed up before the first write each day. Shapes checked against MangaDex's OpenAPI spec.
  - **Onboarding O2 (core 0.13.0).** A tracker step between Welcome and Sources: AniList as the preferred
    tracker with Connect (same sign-in and first sync as Settings), and a line saying the other trackers
    are edited by hand. Skipped automatically when AniList is signed in already; existing users who aren't
    see it once. O5 is built now (see below).
  - **MangaBaka:** built and checked since (section at the top). Older note: not built. It needs a client the owner registers (QUESTIONS #28). The sheet still says
    "Coming soon".
  - **W6.2 / T13: any preferred tracker (core 0.14.0).** Settings › Tracking's preferred card follows the
    chosen tracker and has **Change**: a picker (AniList, MyAnimeList, Kitsu, MangaUpdates), T13's
    confirmation, a sign-in when that tracker isn't connected, then the switch. The old tracker's linked
    titles become entries edited by hand; AniList gets its own card under "Other trackers" when it isn't
    preferred and can be tracked by hand from the sheet. Sync center, Link titles, the tracking sheet, the
    title page line and the library badges say the preferred tracker's name. QUESTIONS #30.
  - **Sync progress screen (O5, also in Settings).** "Bringing in your <tracker>": lists pulled, folders,
    matching N / total with a bar, Linked · Need a look · Waiting, and a status line; "Continue in the
    background" (it says "Done" when everything is matched). Counts come from the core's
    `tracker_overview`, refreshed on every matching step. In onboarding it comes after O4 when a tracker
    was connected in O2 (O2 now lets the user pick the tracker). In Settings it opens after Connect and
    after a switch, and from the new "Sync progress" row.
- **Owner, to test live when back** (newest green CI build of `windows/m3`):
  1. Kitsu: sign in with the **email** (not yet confirmed working). If it fails, see HANDOFF for suspects.
  2. MangaUpdates: Connect with username + password; Track a title, Edit (status, chapters, score), Stop
     tracking with "also remove". Check `%LOCALAPPDATA%\Comicly\tracker-backups\mangaupdates-*.json`
     appears before the first change.
  3. MangaDex: create a personal API client on mangadex.org first; then Connect with client id/secret,
     username and password; Track, Edit (status, score), Stop tracking. Backup `mangadex-*.json`.
  4. Onboarding: with a fresh data folder the steps are O1 → O2 → O4; pick a tracker and Connect in O2,
     then O5 shows the first sync after O4 (add a source in O4 so matching has somewhere to look).
  7. Change the preferred tracker (Settings › Tracking › Change) to MyAnimeList and back: the progress
     screen, the library folders, AniList under "Other trackers", the sheet. A backup
     `myanimelist-*.json` appears before anything is sent.
  5. W6.1: hover the Tracking tile on a title outside the library, then inside it.
  6. Still open from before: a sheet save round-trip against real AniList.
- **Still to do in M3:**
  - MangaBaka once the owner has registered a client (QUESTIONS #28).
  - M3 acceptance against the real trackers (list above).
  - Android and iOS: the core's new `Tracker` cases and `OnboardingStep.Tracker` need arms there when
    they take this core (their tests assert `[Welcome, Sources]`).

## App size (branch `windows/size`)
| | x64 before | x64 after | ARM64 before | ARM64 after |
|---|---|---|---|---|
| Unpacked | 244.5 MB | 181.5 MB | — | 197.4 MB |
| Zip | 97.2 MB | 72.2 MB | 94.6 MB | 70.4 MB |
| MSIX | 96.2 MB | 71.2 MB | 93.9 MB | 69.7 MB |

- Windows App SDK component packages (WinUI, Foundation, Runtime) instead of the metapackage: no AI/ML, Widgets, Search or DWriteCore payload.
- English resources only; no .pdb in the publish folder. CI prints these sizes in “Report sizes”.
- **Not trimmed:** partial trimming got x64 to 93.6 MB unpacked / 38.4 MB zip, but the app crashes at start (CsWinRT can't find ABI helper types the trimmer removed), also with the CsWinRT AOT optimizer. The largest remaining file is `Microsoft.Windows.SDK.NET.dll` (26 MB), which only trimming would shrink. Revisit with a newer CsWinRT / Windows App SDK.

## Owner feedback
| # | Feedback | Status |
|---|---|---|
| W1 | The spark in the logo touches the “C”; on the other platforms it doesn't. | Fixed, merged to main: icon, window logo and MSIX tiles redrawn from the Android vector (`ic_launcher_foreground.xml`): same arc and spark, with a gap. (The iOS AppIcon also overlaps; passed to the orchestrator.) |
| W2 | True black can be switched on in light mode; it should disappear there. | Fixed, merged to main: the row shows only when the app is dark (Dark, or System while Windows is dark). Cross-platform: passed to the orchestrator for iOS and Android. |
| W3 | Side navigation: grey highlights on tabs I'm not on; the page I'm on doesn't get the lime bar. | Fixed, merged to main: switching tabs re-synced the selection while the old page was still on the back stack, so the previous tab was re-selected (and selection flipped under the click). Selection now syncs after the back stack is cleared; the smoke test checks the selected item. |
| W4 | Full test pass on 2026-12-15 with several source lists added (report: `docs/status/windows-test-2026-12-15.md`, bugs B1–B26, UX items U1–U22). "Fix all." | Branch `windows/feedback-3`, not merged. The report has a status per item: "Checked" ones were seen working in the app, "Built" ones are built and tested but not clicked through. Among the checked: covers (User-Agent, non-image answers), overlapping searches, maximized layout, Turkish-locale library match, developer unlock, source page state on Back, Enter to add a list, 404 message, Browse filters, rows that stay put after install, Library right-click, Search "See all", incognito icon, "Soon" tags. Open: B19 title-bar double-click, B24 wedge (not reproduced), U3 install from O4, U7 library refresh, one image host's 403 (core requests 11, 12), U18 startup time. Design choices in QUESTIONS 16–20. View-model tests 46/46; UI smoke test and tour pass on a Release publish. |
| W5 | Feedback round, 2026-12-16 (M3 test build). Notes only for now; the fixes come once the round is done. | Collecting |
| W5.1 | The chapter list header is a mess while chapters are selected, since the two-column title page. The selection bar ("4 chapters selected · Download · Mark read · …") sits over "62 chapters", and in the narrower right column most actions fall into the "…" menu. The "N chapters selected" text is also cut off at the top. | Fixed: the selection bar takes the header's place (count and Download hide); plain buttons, no "…" overflow. Checked live. |
| W5.2 | Remove the play (▷ "read") buttons from chapter rows. Double-clicking a chapter already opens it. | Fixed: play buttons removed; double click or Enter opens a chapter. Checked live. |
| W5.3 | Clicking anywhere outside the chapter list (empty space in the left column, for example) should clear the chapter selection. Today the selection stays until Esc or Clear selection. Then remove the "Clear selection" button from the selection bar (Esc stays). | Fixed: a press anywhere outside the chapter rows clears the selection: the rest of the page, the navigation pane, the title bar (its empty caption area too) and empty space in the list. Clear selection removed (Esc still clears). Title bar and navigation pane checked live. |
| W5.4 | "Mark as completed" on the title page. When the reader is at the last chapter, a button laid out like Continue does three things: marks every chapter read, moves the series to the Completed folder, and sends that to the preferred tracker (status Completed, progress = last chapter). This is shared behaviour, so it needs one core call (`mark_title_completed`, CORE_REQUESTS). Open question: for an ongoing series the newest chapter isn't the end. Default: show it only when the source says Completed, or when everything is read. Confirm before building. | Fixed: "Mark as completed" under Continue, through the core's `mark_title_completed`. Shows when everything is read and the title isn't in Completed, or when the source says Completed and Continue is at the last chapter. Unit-tested; not clicked on the real library. |
| W5.5 | Leaving the reader on the last page of the last chapter asks "Mark as completed?" with Yes / No / Don't ask again. Yes does what W5.4 does. "Don't ask again" shows a second note: "You can turn this back on in Settings › Reader". Add that toggle to Settings › Reader ("Ask to mark as completed after the last chapter", on by default). | Fixed: going back from the last page of the last chapter asks (library titles not in Completed; skipped when the source says Ongoing / On hiatus). "Don't ask again" notes the setting; Settings › Reader › Ask to mark as completed. Not tried live. |
| W5.6 | The selection bar shows every action whatever is selected. Example: "Delete download" shows with only non-downloaded chapters selected. Show an action only when it applies to at least one selected chapter: Download when one isn't downloaded, Delete download when one is, Mark read when one is unread, Mark unread when one is read. The chapter right-click menu has the same problem: on a downloaded chapter (✓) it offers both Download and Delete download, and both Mark as read and Mark as unread. Apply the same rule there, for the clicked chapter or the selection. | Fixed: selection bar and right-click menu show only actions that apply. Checked live. |
| W5.7 | In the Change source dialog, Esc should work like Cancel. | Fixed: Esc closes it from the search box and the list too, and never reaches the page behind an open dialog or menu. |
| W5.8 | Library selection: a click outside the covers should end it, like the title page. | Fixed: a press anywhere but a cover, the toolbar or a scroll bar ends selecting (header, title bar, navigation pane checked live). |
| W6 | Feedback round, 2026-12-16 evening (Kitsu build `pub-m3-kitsu2`). Notes only for now; the fixes come once the round is done. | Collecting |
| W6.1 | Title page, Tracking tile: for a title not in the library, hovering it should say "Add to library first". It says nothing. The hint only appears once the title *is* in the library, where it's wrong. Cause: the tooltip is fixed text ("Tracking (add the title to your library first)", TitlePage.xaml:168), and WinUI shows no tooltip on a disabled button. Fix: put the tooltip on a wrapper (or keep the tile enabled and explain on click) while not in the library; use a plain "Tracking" tooltip once it is. | Fixed (cloud, 2026-12-16): the tooltip sits on a wrapper bound to the view model: "Add to library first" outside the library, "Tracking" inside. Not tried live. |
| W6.2 | Later, once every tracker is added: let the user change the preferred tracker. Today it is fixed to AniList (decision 25, `require_preferred`). The owner said "preferred source", read here as the preferred tracker. | Built (core 0.14.0): Settings › Tracking › Change (T13), and a tracker choice in onboarding O2; the sync progress screen opens after the switch. Not tested live. |

## M1 follow-ups
- **Several source files at once** (merged to main): “Install source files” in Browse and onboarding O4 uses `PickMultipleFilesAsync`, installs each `.aix` with `install_source_package` and shows one summary, e.g. “Installed 12 sources, 1 failed: broken.aix: …” (success or warning InfoBar in Browse, text in O4).

## Blockers / notes
- None blocking. CI runners' screen is 1024×768 and in light theme, so “desktop” shots are ~1040 wide; the tour scrolls rows into view.
- UIA Invoke/Select on some WinUI peers (SettingsCard, Segmented) fails intermittently on hosted runners; the tour falls back to clicks and is non-blocking. Startup issues found on the way: WinUI needs `EnableMsixTooling=true` even unpackaged (else `ms-appx:///MainWindow.xaml` isn't in the PRI), and an `IconElement` can't be shared between cards.
- crash.log (local only) at `%LOCALAPPDATA%\Comicly\crash.log` records startup exceptions and XAML resource failures.
