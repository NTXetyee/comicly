# Windows: owner feedback from testing a private source list (2026-12-15)

Fixed on branch `windows/feedback-3` (built and unit-tested; owner tests in the app). Status per item below.

| # | Screen | Feedback | Notes |
|---|---|---|---|
| W5 | Onboarding O4 (Sources step) | Pasting the list URL and clicking Add works (sources appear in Browse), but the O4 screen looks unchanged afterwards. A "source added" message seems to flash for a split second and disappear, so it feels like the list wasn't added. | Needs a confirmation that stays: e.g. the added list shown on O4 with its name and source count, and the field cleared. |
| W6 | Title page (M1), tags | All tags are laid out in full (one title had ~90, filling 9 lines between the description and the chapters), which looks cluttered. | Show tags on one line, cut off at the right edge, with a ⏷ dropdown icon at the right end of that line; clicking it expands to all tags (and ⏶ collapses). |
| W7 | Title page (M1), description | Remove the "More" button under the description. | Same pattern as W6: the description stays clamped, and a ⏷ icon sits at the right end of its last visible line (where the text gets cut) to expand it. |
| W8 | Side navigation | When switching tabs (e.g. Downloads → Browse), the lime selection bar plays a sliding animation that looks wrong (the owner's sketch shows it looping out and back in). | Make the bar jump to the new item instantly, with no animation. |
| W9 | Side navigation, folders under Library | The folder sub-items (All, Reading, Plan to Read, Completed, On Hold, Dropped, Rereading, custom folders) are too big and the icons aren't needed. | Remove the icons (grid for All, sync arrows for tracker folders, folder icon for custom ones). Make the rows shorter and the text smaller, so the list is tighter; keep the counts on the right. |
| W10 | Browse | Sources installed during the visit stay in "Available" (Installed ✓ + Open) while "Installed" shows only the one installed earlier, so the page contradicts itself; the "29 sources" count also still includes them. | This is the U20 behaviour from the test pass (QUESTIONS 18: rows stay put until Browse is reopened). Reverse it: an installed source moves to Installed right away and leaves Available; the count drops. Keep the page from jumping some other way (e.g. keep the scroll position anchored to the row that was clicked). Update QUESTIONS 18. |
| W11 | Source page (source A) | Listing shows titles but every cover is a placeholder; owner expected it to work since the survey marked it working. | The survey checks install, search, details, chapters and pages — not covers — so "working" there doesn't cover this. To find out: whether the listing gives cover URLs at all (that site's series lists may have none), or the image host refuses them, or it's the `canvas` stub (the survey flagged this package as using canvas). If listings have no covers, consider filling them from details. Also: make the survey check covers too. **Also source B** (owner confirmed, same symptom; earlier test showed its image host answering 403 to the source's headers — core request 11). **Owner's fallback:** when a source really provides no usable cover, take the cover from the tracker (the preferred tracker if set, otherwise MangaBaka). Cover fallback is shared behaviour, so it belongs in the core (core request); trackers arrive in M3, so check what the core can do before then. |
| W12 | Source page (source C) | Opening that source shows only "The source reported a problem: Invalid filter id" — no titles, no listing tabs. | The survey passed it via a search for "one piece", so the opening browse (no listings → filtered browse with default filters) was never tested. Likely the filter values sent on open (default filter JSON from the app or core) use an id this source doesn't accept. Check what the app/core sends vs. the source's filter definitions; fix where it's built (core if the core builds it). Also make the survey test the page a user lands on (listing or empty-query browse), not only search. |

## Status

| # | Status |
|---|---|
| W5 | Fixed: lists added on O4 stay listed under the field (name and source count); "Added." no longer disappears (clearing the box hid it). |
| W6, W7 | Fixed: tags on one line, description clamped to six lines; a chevron at the right end expands and folds them. "More" removed. |
| W8 | Fixed: items no longer select on click; after navigating, the selection is cleared and set again, so the bar appears without sliding. |
| W9 | Fixed: folder rows without icons, 30 px high, 13 px text. |
| W10 | Fixed: installed sources move to Installed at once (U20 reverted; QUESTIONS 18 updated). |
| W11 | Not fixable in the app. Source A's listing covers are JSON files that the source turns into images with a cover processor Comicly's core doesn't run yet (core request 13); its title page shows the cover. Source B's image host answers 403 with a Cloudflare challenge to Windows and to the core's client (curl alone gets through); getting past that would be circumvention. Tracker/MangaBaka fallback filed as core request 14 (with M3). The survey should also check covers. |
| W12 | Fixed: only filters the user changed are sent (as Aidoku does). Source C read its year filter's default "All" id ("") as a number and failed. |
| Extra site | Owner asked to add one more site: its package in the main community list fails search (JSON parse error) and a second list's finds nothing; a third list's package passes search, details, chapters and pages and was added to the owner's private list (not in this repo). |

**Owner on W11 (source B):** show the bot check to the user. That is the planned browser-check flow (core 0.2.8, B6: `CoreError::Challenge` + `set_web_session`, WebView2 pane): the user passes the check themselves in a WebView2 window with the core's User-Agent, and the core reuses the cookies the site sets. Image requests then need those cookies too (core request 11). Owner is fine with the tracker cover fallback (core request 14) coming with M3.

## After alpha v0.1
- **Incognito icon missing on Windows 10 (friend).** Now drawn as a vector path instead of the Hide glyph (U+ED1A).
  Cause **unconfirmed**: the check ran against this PC's Segoe MDL2 Assets, which has the glyph; Windows 10's copy may
  not. Ask for a Windows 10 screenshot from the next build. New reader icons: paths or old-range glyphs only.
- **W5 confirmed** by the owner.

## M2 slice 1 testing (owner, 2026-12-15)
- **W13 Full screen button.** It only does a plain F11: the window goes full screen but the side navigation, title bar
  and reader header stay. Wanted: the reader alone fills the screen, pages centered (no nav pane, no app chrome).
- **W14 Zoom.** Ctrl + mouse wheel zoom is slow; it should be snappy.
- **W15 Pan.** Right-click drag should pan. Today the only way to move sideways when zoomed is the bottom scroll bar.
- **W16 Click to turn.** A left click on the left or right half of the reader turns the page.
- **W17 Reading mode per title.** Options: left to right, right to left, vertical, automatic (the app decides from what
  the title is: manga, comic, webtoon …), default (the app-wide setting). The owner wrote "left to right for manga,
  right to left for comics"; manga normally read right to left, so automatic follows the source's own reading
  direction (core `effective_reading_mode`), which is right to left for manga.
- **W18** Build everything else the reader screens need from the design (R1–R8, chapter 10): the owner's go to do
  the reader slice now, before the B6 browser check.

## Reader rebuild testing (R1–R8 build, 2026-12-15)
- **W19** Zoom out further: in the long strip the page fills the width at the lowest zoom; the owner wants to
  zoom out below that (smaller pages, more on screen).
- **W20** The mode chip ("Long strip") and the Reader settings button both open the same pane: keep one. Plan:
  the chip only shows the mode (or opens a small mode menu), the settings button opens the pane.
- Found by CI (not owner feedback): the ~16 px band above the reader is the closed startup InfoBar's top margin
  (36,16,36,0) in MainWindow; the frame sits at y = 16. Fix: collapse that InfoBar while it's closed (or in the
  reader). R8 compare works in CI; the tour can't find its Grid by AutomationId (panels have no UIA element).
- **W21** Settings and chapter panes: only as wide as the dark margin beside the page (owner circled ~1/5 of the
  window), and between the top and bottom bars, never over the top bar's buttons.
- **W22** Pressing the Chapters or Reader settings button again closes its pane (toggle).
- ~~W23~~ Esc does leave full screen (owner corrected).
- **W24** No wheel page turning at all: in right to left / left to right the wheel doesn't turn pages (clicks and
  keys do); vertical and long strip scroll as usual.
- **W25** Middle-click autoscroll (press the wheel, move the mouse to scroll) is still missing.
- **W26** Wheel scrolling in the strip feels glitchy: one notch glides, but a second notch before the glide ends
  makes the page jump instead of continuing smoothly.
- **W27** Remove-from-library dialog says "History and your tracker are not changed"; owner: "tracker is changed".
  The design (specs 3.x, M11) says a plain removal never touches the tracker; "Remove here and on AniList" is a
  separate opt-in. Asked the owner which they mean (wording vs. behaviour); trackers themselves arrive in M3.
- **W28** Source page (Browse › source): the listing chips run off the right edge and can't be reached with a
  mouse (no wheel scrolling, no visible scroll bar, no arrows). Needs wheel-to-horizontal scroll plus overflow
  arrows (or wrapping).
- Fixed (2026-12-15): W19 zoom out to 25 %; W20 the chip opens a mode menu, the cog the pane; W21 pane width ~1/5
  of the window (320-420 px) between the bars; W22 the buttons toggle their pane; W24 no wheel page turns; W25
  middle-click autoscroll (hold and move, or click once; any click or Esc stops); W26 recently decoded pages go
  back at full size at once (recycled strip pages shrank to the placeholder and the strip jumped); W28 listing
  row scrolls with the wheel and has arrows; the band above the reader was the closed startup InfoBar's margin.
  W27: the owner answered "removing here updates, removing there flags here" (decision 24, CORE_REQUESTS #16);
  the remove dialog now says the title leaves the tracker list once a tracker is connected.
- W29 (2026-12-15): move Incognito from Settings to the navigation pane, just above Settings. Collapsed: the icon is the button (toggles incognito). Expanded: icon + "Incognito" with a switch.
- W30: the title-bar back button looks more clickable when disabled (it gets a grey box). Disabled: no box, only the arrow greyed out.
- W31: Esc should go back like the back button (outside the reader, where Esc already closes panes / full screen first).
- W32: middle-click autoscroll (W25) still does nothing in the build with the W25 fix.
- W33: wheel scrolling in the strip still glitches (W26 fix did not help); the decoded-page cache was a wrong guess.
- Fixed W29–W31, W33 (2026-12-15):
  W29: Incognito is a navigation item above Settings (a dot on the icon when on; name and switch when the pane is open); the Settings row is gone.
  W30: the disabled back button has a transparent background, so only the greyed arrow shows.
  W31: Esc goes back outside the reader (not while typing); the reader keeps its own Esc order.
  W33: the owner's video, frame by frame, showed WinUI's wheel animation restarting on every notch and leaping 2–3 frames ahead.
  The strip now runs its own wheel animation: each notch moves the target and the view eases towards it.
  A touchpad keeps the system's scrolling. The strip also has its own layout (StripLayout), which sizes pages from their real proportions, so the strip's height no longer changes as pages scroll in and out.
  W32: autoscroll works in my tests in long strip and vertical modes; in paged modes it only pans a zoomed page. Waiting for the owner's retest, with the mode noted.

## Round 2 (2026-12-16, w38)

- **W34** Downloads (L11): needs a "Cancel all" button next to Pause / Resume all. Also seen in the same shot: the "Waiting" section header sits inside the first row's hover/selection box. It should be a separate header.
- **W35** Title page chapter list (M4 multi-select), modelled on a music player's track list: click selects one, Ctrl+click adds or removes one, Shift+click selects a range, and the selected rows share one highlight block. Each row has a play button at the left edge (shown on hover / for the current chapter), which opens that chapter. Actions on the selection (download, delete download, mark read / unread) go in the right-click menu and a command bar.
- **W36** Crash on w38 with no log: WER recorded 0xc000027b (a stowed-exception fail-fast) in CoreMessagingXP.dll. That is what WinUI does when an exception escapes a posted UI callback, such as an `async void` continuation, and it never raises Application.UnhandledException. The dump was gone, so the cause is unknown. **Fixed (w39) by adding crash reporting:** the UI thread's SynchronizationContext and the core-event dispatcher log exceptions before the app ends. `session.log` keeps the trail of screens (the previous run's is in `session-previous.log`). A `running` marker spots runs that ended without closing, and the next start shows "Comicly closed unexpectedly last time" with "Open the log folder". Everything stays local.
- **W37** Library › Updates: Esc / the back button should return to Library. Pages opened from a button on a page (Updates, "Show downloads") now keep the back history. Pages opened from the pane still clear it.

Fixed W34, W35, W37 (w40):
  W34: "Cancel all" (asks first; downloaded chapters stay). The sections are real list group headers, outside the row highlight.
  W35: the chapter list selects like a music player: click, Ctrl+click, Shift+click, Ctrl+A; Esc clears the selection first. When chapters are selected, a bar shows Download, Mark read, Mark unread, Delete download and Clear. The right-click menu acts on the whole selection when the row is in it. A play button sits where the row starts: it appears on hover and always shows on the resume chapter. A double click also opens a chapter. A downloaded chapter now opens even when its source is missing.
  W37: as above.
