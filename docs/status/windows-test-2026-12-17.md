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
