# Windows hands-on test — 2026-12-15

Debug x64 build of `main` (`ac6efc7`, core 0.2.7), Windows 11, 125 % scaling, dark theme.
Fresh app data. A personal test source list was added (served locally, since the list repo is private) and one source
installed from it and again from its `.aix`. Every destination, dialog, menu and setting was clicked through at
normal, maximized and compact (640 px) window sizes, in Light, Dark and true black.

Severity: **High** = broken or blocks a main flow · **Med** = wrong or confusing · **Low** = polish.

## Bugs

| # | Sev | Where | What happens | Notes / likely cause |
|---|---|---|---|---|
| B1 | High | Everywhere covers show (source grid, title page, Library, Search) | No cover ever loads; the placeholder stays. | The image host answers **HTTP 400 when a request has no `User-Agent`** (checked with curl: no UA → 400, any UA → 200). `ImageLoader`'s `HttpClient` sends none, and every failure is swallowed. Set a default UA (e.g. `Comicly/<version> (Windows)`) and log failures. |
| B2 | High | Title-bar search (Enter) while on another page | Search page opens with the source listed **twice**, both "Searching…" forever (> 35 s); spinner never stops, even after later searches. The same query typed in the Search page box finishes in ~3 s with one row. Reproducible. | Looks like the search runs twice (navigation + query hand-off) and the two streams collide. |
| B3 | High | Maximized window: Browse, Settings and every page using `SettingsMaxWidth` | Content column starts mid-window and runs off the right edge; chevrons, More, Connect and toggles are cut off. Survives re-navigation. Fine at normal size. | `StackPanel MaxWidth=1000 HorizontalAlignment=Stretch` inside a `ScrollViewer`; the column is arranged wider than the viewport. |
| B4 | Med | Settings › About | Clicking the version 5 times (fast or slow) never unlocks the Developer section, and gives no feedback. | The version `TextBlock` has `IsTextSelectionEnabled="True"`, which eats mouse `Tapped`. |
| B5 | Med | Back from a title to its source page | Search text, filters, listing (back to the first one) and scroll position are all reset. | Source page isn't cached / state isn't restored. |
| B6 | Med | Onboarding O4 and Settings › Source Lists | Enter in the URL box does nothing; only the Add button works (status doc says Enter adds). | |
| B7 | Med | Adding a list that returns HTTP 404 | Says "Couldn't reach the server. Check your connection and try again." — but the server answered. | Map 4xx to "No source list at this address". |
| B8 | Med | Library › Display menu, Browse › More menu (normal window size) | Flyout opens above and to the right of its button, detached and partly outside the window. When maximized it is clipped at the screen edge. | Check `Placement` (use `BottomEdgeAlignedRight`). |
| B9 | Med | "Connect a tracker" (Library empty state) → Settings › Tracking | Navigation still highlights Library › All; Settings is not selected. | Same family as W3. |
| B10 | Med | After title-bar search | The previous nav item (e.g. History) stays grey-highlighted together with Search. | |
| B11 | Med | Title page of a title whose source was uninstalled | Only "This source isn't installed any more" and "Unknown status"; no saved details, no "In library" menu (can't remove it), no way to reinstall. Dead end. | |
| B12 | Low | Floating "Ctrl+K" tooltip | The title-bar search tooltip pops up at the mouse position after closing flyouts/dialogs and after navigation, and stays until the mouse moves; it covers content. | |
| B13 | Low | Onboarding O1 | The title-bar search box is shown and looks enabled, but clicking and typing do nothing. | Hide it during onboarding. |
| B14 | Low | O4 URL box | After an empty-Add error, typing a URL leaves the red "Paste the address of a source list first." visible. | Clear on text change. |
| B15 | Low | Title page | "More" shows even when the description already fits; More/Less changes nothing. | |
| B16 | Low | Title page | "N chapters" header and chapter rows are indented differently. | |
| B17 | Low | Browse after uninstall | The earlier "Installed 1 source." success banner is still shown after uninstalling. | Close it on the next action. |
| B18 | Low | Search | "1 results". | Plural. |
| B19 | Low | Title bar | Search box jumps ~10 px sideways whenever the back arrow appears/disappears. | Double-clicking the title bar near the box focuses it and clears its text instead of restoring the window. |
| B20 | — | Browse | Source icon looked like a generated "initials" badge. | Not a bug: that list's icon file is an initials badge. |
| B21 | Low | Settings › Source Lists errors | Shown in an InfoBar at the top, far from the field, and include parser internals ("expected value at line 1 column 1"). | |
| B22 | Low | Settings › Library footer | "Refresh arrives with sources in M1; these choices are saved now." — M1 has shipped and there is still no refresh. | Update the copy. |
| B23 | Low | About | "Placeholder icon" chip is still shown although the icon is final (W1). About › Check for updates breadcrumb skips "About". | |

### Second pass with additional third-party lists (≈ 220 sources)

| # | Sev | Where | What happens | Notes / likely cause |
|---|---|---|---|---|
| B24 | High | Later in the session | The app got wedged: Browse › "Source lists" and Settings › Source Lists › Add silently did nothing (no CPU, no network) until restart. | Cause unknown. Not simply B2: list add and installs still worked after B2. It followed uninstall/reinstall with a search still pending, opening an orphaned title and a click on "Install source files". To reproduce. |
| B25 | High | Search › "In your library" (Turkish Windows locale) | A lowercase query containing "i" doesn't find a title written in capitals (e.g. "line" vs "LINE"); queries without "i" work. | `Contains(query, CurrentCultureIgnoreCase)`: in tr-TR, `i` ≠ `I`. Use ordinal/invariant ignore-case everywhere for matching. |

Covers from other sources load fine (their image hosts accept requests without a User-Agent), which confirms B1 is about the missing User-Agent.

## Inconvenient or confusing interactions

| # | Where | Problem | Suggestion |
|---|---|---|---|
| U1 | Library empty state (L12) | The lime primary button is "Connect a tracker", which only leads to "Coming in M3"; the working action "Browse sources" is secondary. | Make Browse sources primary until trackers exist. |
| U2 | Onboarding O1 | "Import a backup" is a full-width button that only says "arrives in M5"; the feature list promises tracker sync and AI upscaling that don't exist yet. | Hide or mark unbuilt items. |
| U3 | Onboarding O4 | After adding a list: "Added. Install its sources from Browse." You can't pick sources right there. | Show the list's sources with Install buttons inline. |
| U4 | Settings root | 6 rows (Reader, Upscaling, Downloads, Tracking, Backups, Check for updates) look exactly like working rows but open "Coming in M…" pages. Sort and filter in Library does the same. | Add a "Soon" tag or don't navigate. |
| U5 | Nav: Library | Clicking "Library" toggles its folder list open/closed each time, so going to Library often hides the folders. | Navigate on click; expand/collapse only via the chevron. |
| U6 | Library | Right-clicking a title does nothing. Removing or moving it needs the title page. | Context menu: Open, Edit folders, Remove. |
| U7 | Library header | "Updates" button just jumps to the Updates tab (duplicate of the nav item). Updates says new chapters appear "after a library refresh" but there is no refresh anywhere. | Make it "Refresh" or remove it. |
| U8 | Source page filters | Nothing shows that filters are active once the flyout closes. | Badge/count on the Filters button. |
| U9 | Search results | Each source's results are a horizontal strip cut off at the window edge, no arrows or "See all"; needs Shift+wheel. | Add scroll buttons or "See all". |
| U10 | Search | Title-bar box and Search page box are separate and don't stay in sync. Placeholder says "titles, sources, settings" but settings are never searchable and there are no suggestions. | One query; fix the placeholder. |
| U11 | Title page | "0 chapters" with no explanation when a source has none in your language. | Empty state text. |
| U12 | Title page | Clicking a chapter adds an InfoBar that pushes the chapter list down. | Use a TeachingTip/tooltip. |
| U13 | Add to library dialog | No way to create a folder from it. | "New folder…" in the dialog. |
| U14 | Incognito | No indicator outside Settings and History. | Small icon in the title bar. |
| U15 | Source Lists | URL box doesn't stretch; long URLs are cut. Refresh gives no feedback (no spinner, no "Updated"). | |
| U16 | Install source files | Re-installing the same version says "Installed 1 source." | Say "already installed" or "reinstalled". |
| U17 | Settings › Appearance | "Custom accent" is shown as a disabled row with "Later" (decision #13 prefers hiding). | Hide until built. |
| U19 | Browse › Available | 220+ sources in one flat alphabetical list: no search box, no language or 18+ filter, no grouping by list; same-named sources from two lists look identical. Finding one source means scrolling for a long time. | Search box + language/content filters + list name on each row. |
| U20 | Browse › Install | Installing moves the row into "Installed" and the list reflows, so the next row slides under the mouse; a quick second click installs the wrong source. | Keep the row in place with an "Installed" state, or animate. |
| U21 | Source list URL box | Grows with the text and pushes the Add button sideways; spell-check underlines the URL. | Fixed-width stretch, spell-check off. |
| U22 | Search | Sources with no results each take a full "No results" row between sources that have results. | Move empty/failed sources to a collapsed line at the end. |
| U18 | Startup | ~5 s to first window (Debug build; check Release). | |

## Worked as expected
Onboarding flow and Back; adding a list (valid / empty / invalid / duplicate / not-a-list) error texts; installing from a
list and from a `.aix` file (file picker); Make preferred / Stop preferring / Uninstall with confirm; source listings,
search, filters, infinite scroll; title page add-to-library → folder picker → counts update; Edit folders; History
(record, open, clear confirm); incognito stops history; Library grid/list, covers per row, title below cover; folder
create / rename with duplicate and empty-name validation (case-insensitive); theme System/Light/Dark, true black
hidden in Light (W2); Ctrl+1/2/K shortcuts; F1 re-tap Settings pops to root; compact window with hamburger and search
button.

## Fix status (branch `windows/feedback-3`)

"Checked" means seen working in the app (normal and maximized window, 125 % scaling) after the fix; "Built" means fixed and built, not clicked through.

| Item | Status |
|---|---|
| B1 covers | Checked. Two causes: (1) requests without a User-Agent were refused, so the app sends `Comicly/<version> (Windows)` when the source sets none; (2) when a source sets a browser User-Agent, one image host redirects to an HTML page, which was cached and failed to decode (WIC 0x88982F50), so whole result sets stayed blank. Now only real image bytes are kept, and a non-image answer is retried once with the Comicly User-Agent. Still open: another host answers 403 to the source's headers (core request 11). |
| B2 search twice / hang | Checked. Superseded searches stop at each await; the scope selector only re-runs on a real change. Test: overlapping searches. |
| B3 maximized layout | Checked maximized on Settings, Appearance, Library settings, Source Lists and Advanced; About and Browse settings have the same change but weren't viewed maximized. |
| B4 developer unlock | Checked. |
| B5 source page state on Back | Checked (query and scroll kept). |
| B6 Enter adds a list | Checked in Settings; built in onboarding O4. |
| B7 404 message | Checked. |
| B8 menu placement | Built (`BottomEdgeAlignedRight`). |
| B9 nav after Connect a tracker | Built (opens inside Settings). |
| B10 double highlight after search | No direct change; not seen again after the B2 fix. |
| B11 uninstalled-source title | Built and tested: library state (Remove works), "Source not installed", Go to Browse. |
| B12 Ctrl+K tip | Built (root-grid accelerator tips hidden; shortcut in the placeholder). |
| B13 search box in onboarding | Built (hidden during onboarding). |
| B14 stale error | Checked in Settings; built in O4. |
| B15 More/Less | Checked: hidden for a short description, shown and working for a long one. |
| B16 chapter header inset | Built. |
| B17 stale install banner | Built (closes on the next action). |
| B18 "1 results" | Checked. |
| B19 search box jump | Checked (back button keeps its place). Double-click on the title bar near the box: open. |
| B20 | Not a bug. |
| B21 list errors | Checked (plain text, under the field). |
| B22 Library footer | Built. |
| B23 About chip, breadcrumb | Checked. |
| B24 app wedged | Not reproduced after the fixes (picker cancel → Source lists works). Cause unknown; open. |
| B25 Turkish "i" | Checked. Test with tr-TR culture. |
| U1 | Built (Browse sources primary; QUESTIONS 16). |
| U2 | Built: unbuilt welcome features say "Coming in a later update"; Import a backup stays (decision 17). |
| U3 install from O4 | Open (design change). |
| U4 | Checked ("Soon"; QUESTIONS 17). |
| U5 | Checked (clicking Library keeps the folders open; the chevron still collapses them). |
| U6 | Checked (Open, Remove from library). |
| U7 | Open: needs library refresh in the core (core request 12). |
| U8 | Built ("Filters (n)"). |
| U9 | Checked ("See all"; QUESTIONS 19). |
| U10 | Built (title-bar box shows the Search query; placeholder no longer promises settings). |
| U11 | Checked. |
| U12 | Built (tip instead of InfoBar). |
| U13 | Built (new folder in the picker). |
| U14 | Checked (title-bar icon). |
| U15 | Checked (URL box stretches; Refresh says what it did). |
| U16 | Built ("Reinstalled …"). |
| U17 | Built (hidden, decision 13). |
| U18 startup time | Open (not measured in Release). |
| U19 | Checked (find, language, 18+; QUESTIONS 18). |
| U20 | Checked (row stays, Installed + Open). |
| U21 | Checked. |
| U22 | Built (empty sources go last as one line). |

UI smoke test and screenshot tour pass against a Release x64 publish; view-model tests 46/46.
