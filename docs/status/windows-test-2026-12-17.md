# Windows hands-on test — 2026-12-17

Release x64 publish of `windows/m3` at `2740983` (app alpha 0.2.1, core 0.14.0) in `C:\comicly-test\`, on the Comicly
dev VM: Windows 11 Pro, 1920 × 1080 at 125 %, **no GPU (WARP)**. Fresh data folders, demo source unlocked through
About (version clicked five times) and Settings › Advanced. No tracker was signed in to; nothing was written to any
real tracker account.

How it was driven: computer use (mouse, keyboard, hover, screenshots) for everything below, UI Automation for one
hit-test check, and a small `SendInput` script for Ctrl/Shift+click (the computer-use tool's own modifier clicks did
not reach the app, see "Test setup notes"). Window at normal size (1368 × 1030 px) and maximized; light (System) and
Dark. Not covered: true black, large text, Narrator, compact width.

Automated: `windows/UITests` smoke test **passes**. The screenshot tour (`COMICLY_UI_TOUR=1`) **fails** at the
Incognito step: `Assert.EndsWith` expected the toggle's name to end in "on", got "Incognito mode, off" (UIA Toggle
didn't take, the known hosted-runner flake in `windows.md` › Blockers, seen here locally too).

## Items from `docs/status/windows.md`

| Item | Result | Notes |
|---|---|---|
| W6.1 Tracking tile tooltip, title outside the library | **Checked** | Hovering the disabled tile shows "Add to library first". |
| W6.1 Tracking tile tooltip, title in the library | **Checked** | Shows "Tracking". |
| W5.1 Selection bar takes the header's place | **Checked** | Count replaces "N chapters", no "…" overflow. At normal window size with all four actions the count wraps one syllable per line (B1). |
| W5.2 No play buttons; double click opens | **Checked** | Double click opens the reader. Enter not tried. |
| W5.3 Click outside clears the chapter selection | **Checked** | Left column, empty space below the list, title bar; Esc clears too. |
| W5.4 "Mark as completed" on the title page | **Checked** | Shown when Continue was at the last chapter of a source-Completed title. Click: every chapter read, Reading → Completed, button gone. The tracker part is Not checked (no tracker signed in). |
| W5.5 Reader prompt on leaving the last page | **Checked** | Yes (title moved to Completed), "Don't ask again" (second note names Settings › Reader; no prompt next time), Esc (= No, leaves the reader). |
| W5.5 Settings › Reader › Ask to mark as completed | **Checked** | Off after "Don't ask again"; turning it on brings the prompt back. |
| W5.6 Selection bar shows only what applies | **Checked** | Read-only selection: Mark unread only. Downloaded + not downloaded: Download, Mark read, Delete download. |
| W5.6 Chapter right-click menu shows only what applies | **Checked** | Read chapter: Mark as unread / Mark previous as read / Download. After download: Delete download instead of Download. |
| W5.7 Esc in Change source dialog | **Not checked** | Not reached this round. |
| W5.8 Library selection ends on an outside click | **Checked** | Empty grid area, navigation pane, title bar. Ctrl+A selects all; Esc ends selecting. Once, Esc right after Ctrl+A didn't end it; not reproduced on the second try. |
| Standard selection on chapters (Ctrl/Shift+click) | **Checked** | With real modifier input: Ctrl+click adds, Shift+click selects the range from the anchor. Shift+Down extends. |
| O1 Welcome | **Checked** | Get started, Back. "Import a backup" → U1. |
| O2 Tracker step | **Checked** up to sign-in | Choosing a tracker updates the card. Connect opens: AniList/MAL → web sign-in dialog; Kitsu/MangaUpdates → password dialog. Esc closes the password dialog. |
| O2 Connect, sign-in and first sync | **Not checked** | Needs a tracker account. |
| O4 Sources step | **Checked** | Continue / Later; the demo source arrived after the restart. |
| O5 First sync screen | **Not checked** | Only shows after a sign-in in O2. |
| Settings › Tracking, signed out | **Checked** | Preferred card, Change (T13) picker → confirmation → Kitsu sign-in → Cancel keeps AniList. MangaDex form has client id/secret/username/password. MAL web sign-in opens. Signed-out problems: B3–B6. |
| Tracking sheet (M6) from the title page, signed out | **Checked** | Other trackers with Connect; Connect opens the dialog over the sheet and Esc goes back to the sheet. |
| AniList sign-in (Settings › Tracking) and first sync | **Checked** (second round, test account) | The owner signed in with the AniList test account in the web dialog. Sync progress: 0 titles pulled (empty test list), 6 folders, done. The card then reads "Signed in as … · syncs both ways", "Synced at … Everything matches", sign-in valid one year. Token in PasswordVault (two entries; no secret in files). |
| AniList list backups | **Checked** | `tracker-backups/` holds a dated backup and a first backup kept for good. "Save backup…" not run this round. |
| AniList Track / Edit / Stop tracking, sheet round-trip | **Checked** | Demo title tracked from the sheet (search by name, pick, Track). Chapters 1–3 marked read → AniList Reading, progress 3 (read back from AniList's public API). Sheet edit to 5 chapters, score 7 → AniList 5 / 7, Comicly marks chapters 1–5 read. Chapter 5 marked unread → AniList 4. Remove from AniList… (one confirmation) → entry gone on AniList, title stays in the library as "Not on AniList". The title line ("AniList · Ch. N synced") followed each change. |
| MyAnimeList sign-in (Settings › Tracking, AniList preferred) | **Checked** | The owner signed in in the web dialog; the row reads "Signed in as … · edit it on a title's tracking sheet". |
| MyAnimeList Track / Edit / Stop tracking from the sheet | **Checked** | Track opens "Track on MyAnimeList" (search, pick, status Automatic) → added with Comicly's 4 read chapters; MAL's public list showed Reading, 4. Edit to 6 chapters, score 8 → MAL 6 / 8. Stop tracking… with "Also remove it from my list there" → entry gone on MAL, row back to "Not tracked". |
| Kitsu sign-in (email + password dialog) | **Checked** | The owner signed in; the row reads "Signed in as … · edit it on a title's tracking sheet". |
| Kitsu Track / Edit / Stop tracking from the sheet | **Checked** | Kitsu has no entry for the demo title (its own API returns the same two unrelated results), so an unrelated result was tracked on the test account: added with Comicly's 4 read chapters. Edit to 7 chapters, score 9 → Kitsu progress 7, rating 18/20 (read back from Kitsu's public API). Stop tracking… with "Also remove it from my list there" → Kitsu library empty. |
| MangaUpdates sign-in (username + password dialog) | **Checked** | First try with a pasted password was refused (B18); the same password typed by hand signed in. The row reads "Signed in as … · edit it on a title's tracking sheet". |
| MangaUpdates Track / Edit / Stop tracking | **Checked** | Search found the demo title first. Track → added as Reading with Comicly's 4 chapters. Edit to 7 chapters, score 9 → the owner saw Reading, 7, 9 on mangaupdates.com (MangaUpdates lists aren't publicly readable, so no API read-back). Stop tracking… with "Also remove it from my list there" → row back to "Not tracked"; the owner saw the entry gone on the site. |
| MangaDex sign-in | **Not checked** (blocked by MangaDex) | Fails with "MangaDex: Invalid token sub format" (B19). MangaDex accepts the personal client and password and issues a token, but the token's user id (`sub`) is empty, and MangaDex's own `/user/me` rejects it (400, "Invalid token sub format"). Reproduced outside Comicly with a script sending the same request: no scope → scope "groups profile email", no user id; scope "openid" → same, no user id; scope "openid basic" → invalid_scope. So no request-side fix in Comicly; the personal client's tokens are broken on MangaDex's side. To report to MangaDex, or retry later / with a new client. |
| Preferred tracker switch (T13), AniList → Kitsu → AniList, both signed in | **Checked** | Change → picker (MangaDex not offered, with the reason) → "Make Kitsu your preferred tracker?" → Switch → "Bringing in your Kitsu" (0 titles, 6 folders, done). The banner, card, sheet ("isn't on your Kitsu", "Status on Kitsu") and title line all name Kitsu; AniList moves to "edited by hand". With Kitsu preferred, Track added the entry with Comicly's 4 chapters and marking chapter 5 read reached Kitsu by itself (progress 5, read back from Kitsu). Remove from Kitsu… → Kitsu library empty. Switched back to AniList the same way. Each tracker has a dated and a first backup in `tracker-backups/`. Right after Track the title line said "Kitsu · not started" for a few seconds while Kitsu already had 4 (B20). |
| MangaDex Track / Edit / Stop tracking; O5 | **Not checked** | MangaDex blocked as above; O5 needs a fresh onboarding with a sign-in. |
| Downloads: notification when the queue empties | **Checked** | "Downloads finished — 1 chapter of The Silent Blade ready to read offline". |
| Reader panes (R3 / R4) | **Checked** | Button closes its pane on second press; Esc closes the pane only; a click on the page closes it without turning the page. |
| Reading with the network off, B6 on a real site | **Not checked** | Not attempted. |

## Bugs

Severity: **High** = broken or blocks a main flow · **Med** = wrong or confusing · **Low** = polish.

| # | Sev | Where | What happens | Notes |
|---|---|---|---|---|
| B1 | Med | Title page, chapter selection bar, normal window (~1370 px wide) | With Download, Mark read, Mark unread and Delete download all shown, "5 chapters selected" wraps to one or two letters per line ("5 / cha / pte / rs / sel / ect / ed") and the header grows. Fine when maximized. | The count column gets whatever the four buttons leave. Breaks "never moves under the pointer". |
| B2 | Med | Library › Reading (any empty folder) | After the only Reading title moved to Completed, the folder says "Your library is empty" with Browse sources / Connect a tracker, while All shows 1 and Completed 1. | Folder-empty state should say the folder is empty. Breaks "the page never contradicts itself". |
| B3 | Med | Settings › Tracking, signed out, "Back up my list" › Save backup… | Opens a Save As picker for an AniList list that was never pulled. The picker opened minimized behind the app (only a "Save As" taskbar button). | Hide or disable the row while signed out. Check why the picker isn't in front. |
| B4 | Med | Settings › Tracking, signed out, Sync progress | "Bringing in your AniList: Lists pulled 0 titles, Folders created 6, Linked 0 / Need a look 0 / Waiting 0" with "Continue in the background", though nothing is syncing. | Breaks "never contradicts itself". |
| B5 | Low | Settings › Tracking, signed out, Link titles | Says "Every AniList title has a source" with no list. | Same. |
| B6 | Low | Settings › Tracking, signed out, Sync now / Send now | No visible result. The first press of Sync now also collapsed the expanded AniList card. | Hide while signed out; the collapse is "layout jumps on click". |
| B7 | Low | T13 confirmation while AniList isn't connected | "AniList stays connected, but only updates when you edit it by hand." | Copy should follow the actual state. |
| B8 | Low | W5.5 prompt with no tracker signed in | "…move it to Completed and update your tracker?" | Drop the tracker part when none is connected. |
| B9 | Low | Web sign-in dialogs (MAL; AniList the same code) | Esc does nothing once the web page has focus (two presses); only Cancel closes it. | Breaks "Esc always backs out one step". WebView2 eats the key; handle it in the dialog. |
| B10 | Low | Title page after Mark as completed | Every chapter is read, but the button still says "Continue · Vol. 1 Chapter 5". | Maybe "Read again" or Start from chapter 1. |
| B11 | Low | Settings › About | Five quick clicks on the version (double-click speed) don't unlock the developer options; five slow ones do. The InfoBar that appears pushes the page down. | Count each click, or say how many are left. |
| B12 | Low | Title bar search | After a search, the title-bar box keeps "blade" on every other page and in the reader. | |
| B13 | Low | After closing the Add to library dialog with Esc | The "Add to library" tooltip pops up at the button and stays until the mouse moves. | Same family as the earlier floating tooltip (B12 of 2026-12-15). |
| B14 | Low | Settings › Tracking, AniList signed in, right after the first sync | "Link titles" still says "Sync to bring your AniList list in" though a sync just finished. | Page contradicts itself. |
| B15 | Low | Start after a Windows restart with the app open | "Comicly closed unexpectedly last time" banner; crash.log shows no exception, Windows ended the process. | Don't call a system shutdown a crash (handle session end). |
| B16 | Med | Tracking sheet for a title not on AniList (search box focused) | The first Esc clears the search box; further Esc presses do nothing, even with the box empty. Only Close closes the sheet. | Breaks "Esc always backs out one step". |
| B17 | Low | Kitsu / MAL edit dialog | The dialog title is the Comicly title ("Kitsu · The Crimson Blade"); nothing shows which tracker entry it is linked to, which matters when the tracker's match has another name. | Show the linked entry's name. |
| B18 | Med | Password sign-in dialogs (seen on MangaUpdates) | A password pasted over Remote Desktop was refused ("didn't accept that username or password"); the same password typed by hand worked, and it works on the site. Likely cause, not proven (the pasted value is gone): a stray space or line end came with the paste. The username is trimmed, the password isn't (`TrackingSettingsPage.SignInPasswordAsync`). Also, the core maps every 4xx from MangaUpdates to the same message (`mangaupdates.rs` `mu_sign_in`), so a block or rate limit would read the same. | Owner decision: trim leading/trailing whitespace from pasted passwords (sites such as MangaUpdates' own form may do so), or keep them exact. Show MangaUpdates' reason for non-401 refusals. |
| B19 | Low | MangaDex sign-in when MangaDex's token has no user id | The dialog shows MangaDex's raw message "MangaDex: Invalid token sub format" (`mangadex.rs` `api_error` passes `errors[0].detail` through). The cause is on MangaDex's side (see the MangaDex row above), but the copy should say it in the user's words, e.g. that MangaDex signed in but wouldn't say which account, and to try again later or make a new API client. | Copy says what happened in the user's words. |
| B20 | Low | Title page right after Track on the preferred tracker | The line under the title says "<tracker> · not started" for a few seconds while the tracker already has the chapters read in Comicly, then changes to "Ch. N synced". | Page contradicts itself; show the sent state at once or a neutral "sending…". |

## Inconvenient or confusing interactions

| # | Where | Problem | Rule it breaks |
|---|---|---|---|
| U1 | Onboarding O1 "Import a backup"; Library empty state "Import a backup" | Says "Importing backups arrives in M5." | No placeholder UI; copy without milestone names. |
| U2 | Settings root: Upscaling, Backups & Import ("Soon"); Advanced: "Caches, logs and resets arrive in a later update."; title page Upscale tile (disabled); tracking sheet "MangaBaka · Coming soon"; Tracking footer "MangaBaka comes later"; O1 "Coming in a later update" | Unbuilt features are still on screen. | No placeholder UI. |
| U3 | Title page Upscale tile | Disabled with no hover text. | Disabled says why on hover. |
| U4 | Title page | "Change source" is a button under Start reading and also in the In library menu. | One way to do each thing. |
| U5 | Library toolbar "Updates" | Opens the Updates page, the same as the navigation item. Updates' empty state mentions "a library refresh" that doesn't exist (U7 of 2026-12-15, still open). | One way to do each thing. |
| U6 | Library selection toolbar | "Select all" button next to Ctrl+A; the Select toggle turns into "N selected". The only action is "Change source of N…" (cut off). | No button for what a standard gesture does; dense toolbar. |
| U7 | Library menu on a never-opened title | "Resume reading" next to "Open". | Menus show only what applies. |
| U8 | Library floating "Continue The Silent Blade" | Shown in Reading for a title that is in Completed with everything read. | Results stay where the user is looking / page doesn't contradict itself. |
| U9 | Reader | Two back arrows (title bar and reader top bar). The reading-mode menu in the top bar and the mode tiles in the R3 pane set the same thing. Chapter pane has both its toggle button and an X. | One way to do each thing. |
| U10 | Search | The page's own search box and the title-bar box both hold the query. | One way to do each thing. |
| U11 | Source grid (Browse › Demo) and History rows | Right-click does nothing. Titles already in the library aren't marked in the source grid. | Right-click gives the item's menu. |
| U12 | Onboarding | O2 has Skip and Continue, O4 has Later and Continue; with nothing connected or added each pair does the same. Esc doesn't go back a step. Tracker card repeats the chosen tracker's name. | One way; Esc backs out one step; remove before adding. |
| U13 | Settings › Tracking, signed out | Long AniList sync explanation at the top, and the expanded card offers Sync now, Send now, Link titles, Sync progress, Save backup that can't do anything yet. Every tracker row has the same decorative icon. | Remove before adding; dense lists, no decorative icons. |
| U14 | Tracking sheet, signed out | Other trackers have a Connect button there, but the preferred one only gets text ("Connect AniList in Settings › Tracking"). | One way to do each thing (inconsistent). |
| U15 | T13 Change preferred tracker | Picker, then a confirmation, then the sign-in: three dialogs; the switch can be undone. | Confirm only what can't be undone (owner OK'd T13; flagging for review). |
| U16 | Chapter selection | Each selected row is its own rounded block with a lime bar, with gaps between rows. | One highlight block. |
| U17 | Settings › Reader | "Keep screen on" sits under a "Progress" heading. Accent color is a one-item list (Lime). | Remove before adding. |
| U18 | Settings › Appearance | The True black row appears when Dark is picked and pushes the rest down. | Layout doesn't jump on click (minor; W2 wants it hidden in light). |
| U19 | Tracking sheet, AniList vs MyAnimeList | The same act has two names and two shapes: AniList "Remove from AniList…" (removes there), MAL "Stop tracking…" with an "Also remove it from my list there" box. AniList's sheet Save stays disabled until something changes; MAL's edit dialog has Save enabled at once. MAL's Track and Edit open a second dialog in place of the sheet. | One way to do each thing; disabled looks disabled. |

## Can't judge on this VM (no GPU, WARP)
- Scrolling smoothness in the long strip and the chapter list, Ctrl+wheel zoom latency, and pane open/close animation
  speed. Everything answered, but WARP timing says nothing about a real GPU.
- Cover image quality (the demo covers are flat generated tiles).

## Test setup notes (not app bugs)
- The Claude desktop window sat over the right third of the screen without showing in screenshots and caught clicks
  there. That first looked like a dead Connect button in O2 and a dead Settings toggle; with the Comicly window moved
  clear (and a second fresh run of O2) both work. The window was kept at 1368 px wide for the rest of the pass, so
  "maximized" checks were looked at, but nothing in the right third was clicked while maximized.
- Ctrl/Shift+click sent by the computer-use tool arrived without the modifier (the app saw plain clicks). The same
  clicks sent with `SendInput` and a held key worked, so the selection results above use those.
- Windows Copilot popped up once over the app during the pass; unrelated to Comicly.
- `C:\comicly-test\` couldn't be emptied first (the session's safety check blocks deleting that folder's contents), so
  this build was published over the previous one. Every file the publish writes was replaced; any file from an older
  build that this one no longer ships is still there.

## Sync test plan, AniList as preferred (night of 2026-12-17)

Plan: `docs/status/sync-test-plan.md`. S1–S4 with the owner's edits on anilist.co; from S5 on, while the owner slept,
the tracker-side edits were made by a test script with the AniList test account's own token (read from the Windows
vault, never printed), the same mutations anilist.co sends. Every tracker value was read back from AniList.

| # | Result | Notes |
|---|---|---|
| S1 Added on tracker | **Checked** | Linked to the demo title, Reading, chapters 1–6 read; logged in the Sync center. |
| S2 Unsure match | **Checked** | Esperia waited under Link titles (Plan to Read), not linked to the demo's "The Silent Blade". Link… then linked it by hand to the demo title (S2's second half): Plan to Read, Comicly's 5 read chapters sent, AniList shows 5. |
| S3 Tracker higher | **Checked** | After a sync, chapters 1–9 read; Sync center "→ Ch. 9 · Changed on AniList · you were at Ch. 6" with Undo. Opening the title page did **not** fetch the entry and F5 did nothing: two of the design's four sync triggers were missing (see Fixed: G1). |
| S4 Local higher | **Checked** | Marked chapter 10 read; AniList progress 10. |
| S5 Lowered on tracker | **Checked** | AniList 10 → 4; the app-start sync unread chapters 5–12. |
| S6 Status changed on tracker | **Checked** | AniList → Paused (and progress 5): opening the title page alone (new trigger) moved it to On Hold and read 1–5. |
| S7 Status changed here | **Checked** | Folder On Hold → Completed; AniList COMPLETED. AniList then fills progress to its chapter count (29) by itself; the title page showed "AniList · Ch. 29 synced" with chapters 6–12 still unread until the next pull (B21). |
| S8 Score changed on tracker | **Checked** | Score 7 on AniList; the sheet shows 7 "As on AniList". |
| S9 Removed on tracker | **Checked** | Entry deleted on AniList; opening the title page flagged it ("Removed on AniList"), title kept; Sync center "1 title was removed on AniList · Review…" → Keep cleared it. |
| S10 Access revoked | **Checked** (2026-12-18, owner at the VM) | Comicly revoked on NtxTestAccount (AniList › Settings › Apps; the token then gets HTTP 400). Without any click the library said "AniList · Last sync didn't finish: Sign in to AniList again". Marked Ch. 4 of a tracked title read: title page "AniList · waiting to send"; Sync now → "Sign in to AniList again", "1 change waiting". Signed out and connected again (owner typed the password): the pull ran ("2 titles, 2 linked"), then "Synced at 6:32 PM: 1 sent", nothing waiting; AniList shows progress 4, updated 6:32 PM. Found B26 and B27. |
| MyAnimeList S1, S3, S5, S6, S9 | **Checked** | MAL made preferred (T13); MAL edits by the same kind of script with the MAL test token. S1: entry added on MAL (Reading 12) came in with the switch's first sync, linked, all 12 read. S5: MAL 12 → 4, opening the title page unread 5–12. S3: MAL → 9, 1–9 read. S6: MAL On Hold → On Hold folder. S9: deleted on MAL → "Removed on MyAnimeList", kept, Review → Keep. Switched back to AniList (2 titles, both linked). |

## Fixed overnight (2026-12-17/18)

All on `windows/m3`; built, published to `C:\comicly-test\` and used in the app unless marked Not checked.
Window normal (1368 px) unless noted; dark theme.

| # | Fix | Result |
|---|---|---|
| G1 | Missing sync triggers: core 0.15.0 `tracker_pull_title` (title page opens → fetch just that entry, same rules as a full pull); F5 in the library runs the full pull | **Checked**: title page (S6, S9, MAL S3–S9); F5 ("Synced at 4:03 AM: 1 updated" after an AniList change). |
| B1 | Chapter selection bar | **Checked**: "3 selected" on one line; normal window shows icon-only actions with tooltips, maximized shows labels. |
| B2 | Empty folder said "Your library is empty" | **Checked**: Dropped shows "This folder is empty". |
| B3–B6 | Signed-out Tracking page offered sync rows that did nothing | **Checked** in a fresh data folder (the vault keeps sign-ins per folder): signed out, the preferred tracker is a plain card with Change and Connect; signed in, the expander with its rows as before. |
| B7 | T13 text when the old tracker isn't connected | **Not checked** (same reason). Unit-tested copy. |
| B8 | Mark as completed prompt names a tracker only when one is signed in | **Not checked** in the app. |
| B9 | Esc in the web sign-in dialogs | **Not checked**: needs a signed-out web tracker (AniList/MAL); the page script passes Esc back unless the page used it. |
| B13, B23 | Tooltips popping up away from the pointer after a dialog or menu closes | **Checked**: tracking sheet opened, pointer moved away, Esc: no tooltip. Focus coming back from a popup is now programmatic (app-wide). |
| B22, U8 | Floating Continue button in folders without that title | **Checked**: none in Dropped (empty) or Completed (title elsewhere); shown in All. |
| U5 | Library toolbar "Updates" duplicated the navigation item | **Checked**: removed. |
| L10 | Updates feed (new): core 0.16.0 library refresh | **Checked** with three chapters removed from the test database: Refresh → "Checked 3 titles at 4:20 AM: 3 new chapters", grouped under Today; read one dimmed, downloaded one marked; row download button downloaded; right-click shows Read, Open title, Mark read, Download (only what applies); Mark read dimmed the row; click opened the reader at that chapter, Esc back. Light theme empty state checked. Not checked: the Windows notification (needs a refresh with the window in the background), metered-network skip, refresh on app open. |
| U17 | Accent color section with one choice | **Checked**: section gone; Settings row reads "Theme, true black, library grid". "Keep screen on" stays under Progress, where the mockup (T4) has it. |
| U16 | Chapter selection as one block | **Not done**: WinUI's list item draws each selected row as its own inset rounded block inside the item; margins don't change it. Needs a custom item template; tried and reverted. |
| U4, U6 | Two ways to change source; Select all button | **Left as is**: Change source in three places was the owner's alpha 0.2.1 request; Select all is the mouse path to Ctrl+A ("mouse first") and is in L5. |
| Onboarding | Placeholders removed | **Checked** in a fresh folder: Welcome has one button and no upscaling line; three steps; the empty library has no "Import a backup" link. |
| B12 | Title-bar search kept its text everywhere | **Checked**: searched "blade", went to Library, the box was empty. |
| B14 + new | "2 titles on your AniList" next to "Every AniList title has a source"; "Sync to bring your list in" after a sync | **Checked**: both counts read the stored list ("1 title on your AniList" / "1 AniList title needs a source"). |
| B15 | Windows restart counted as a crash | **Checked**: sent the app Windows' end-session messages, then killed it; next start had no banner (a plain kill still shows it). |
| B16 | Esc in dialog search boxes | **Checked** (tracking sheet: first Esc clears, second closes). Same helper on Change source, the manual tracker search and Link to a source. |
| B19 | Raw "Invalid token sub format" (core 0.15.1) | **Not checked** (MangaDex sign-in still blocked on MangaDex's side). |
| B20 | "<tracker> · not started" right after Track | **Checked**: "AniList · waiting to send", then "AniList · Ch. 11 synced". |
| Link dialog | Body was wider than the dialog, cut off on the right | **Checked**: text and Search fit. |
| U1–U3 | Placeholder UI | **Checked** in Settings (no Upscaling / Backups rows), title page (no Upscale tile). About (no Check for updates), Advanced, onboarding, Library settings footer (now says what Refresh does). |

### For the owner
- **B10** (Continue on a fully read title): pick the behaviour: open chapter 1 again ("Read again"), or hide the button.
  The reading order is the core's, so this wants a small core rule; not done.
- **B18** (pasted passwords): trim leading/trailing spaces from passwords, or keep them exact? Not changed.
- **U10** (search text in two boxes): an earlier round chose to mirror the query into the title bar; kept.
- Library refresh settings: now used (core 0.16.0 and the Updates page), so the earlier question is gone.
- L10 "Mark all read" (in the mockup): not built. It marks every listed chapter read and sends progress to the
  tracker in one go; say if you want it (and whether it asks first).

### New bugs
| # | Sev | Where | What happens |
|---|---|---|---|
| B21 | Low | Title page after moving to Completed | AniList fills progress to its own chapter count (29); the line says "Ch. 29 synced" while chapters 6–12 stay unread until the next pull. Pushing Completed could apply the returned progress at once. |
| B22 | Low | Library › an empty folder | The floating "Continue The Crimson Blade" button shows in folders the title isn't in (same family as U8). |
| B23 | Low | Title page after closing the tracking sheet | A "Tracking" tooltip pops up and stays over the cover, away from the pointer, until the next hover (B13 family). |
| B24 | Low | Sync center after tracking a title again that had been removed on AniList | "Sent to AniList · lowered from 29": the 29 is the deleted entry's old value; the new entry started empty. |
| B25 | Low | Link titles with MyAnimeList preferred | Said "Every AniList title has a source" and "your AniList progress". **Fixed** (built; MAL is no longer preferred on the test data, so not re-run). |
| B26 | Medium | Settings › Tracking and the Settings root after the token was revoked (S10) | The AniList card still says "Signed in as NtxTestAccount · syncs both ways" and "Sign-in valid until 12/17/2027" next to "Sign in to AniList again". The page contradicts itself. **Fixed, Checked** (2026-12-18, a stored token replaced with an invalid one): the card says "NtxTestAccount · the sign-in stopped working", no "valid until"; Settings says "the sign-in stopped working: sign in again"; the Sync center line too. |
| B27 | Medium | Same (S10) | Nothing offers to sign in again: the only way is Sign out (a confirmation) and Connect. The Sync center's banner button only opens Tracking settings. Signing out also hides "Waiting to send", so the queued change seems gone until the sync after signing in sends it. Wanted: a "Sign in again" action on the card that keeps the account and the queue. **Fixed, Checked**: "Sign in again" (accent) replaces Sign out while the sign-in is broken and runs Connect in place. With Ch. 5 waiting, one click signed in again (AniList remembered the session in Comicly's sign-in window and approved at once), then "Synced at 6:51 PM: 1 sent"; AniList shows progress 5. |
