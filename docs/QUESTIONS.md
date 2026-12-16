# Questions for the owner

Sessions don't block on these. Each has the default we're using until you decide.
Format: question · default in use · who asked · date.

| # | Question | Default in use | From | Date |
|---|---|---|---|---|
| 1 | Store edition (App Store / Play Store): none, empty, or MangaDex-only? | Not now; sideload only | design doc | 2026-12-15 |
| 2 | Donation platform | GitHub Sponsors link placeholder in About | design doc | 2026-12-15 |
| 3 | iOS signing for test builds: do you have a paid Apple developer account, or do we ship an unsigned .ipa for AltStore/SideStore to sign? | Unsigned .ipa from CI | orchestrator | 2026-12-15 |
| 4 | Android release signing: OK for me to generate a keystore and store it as a repo secret? Until then CI builds are signed with a debug key (fine for testing, can't upgrade to a later release-signed build without reinstall). | Debug-signed APK | orchestrator | 2026-12-15 |
| 5 | Windows: MSIX needs a signing certificate to install. OK to use a self-signed test cert (you install it once), or prefer the unpackaged zip only? | Unpackaged zip only for now (MSIX later) | orchestrator | 2026-12-15 |
| 6 | Android compile/target SDK is 37 (AndroidX 2026.12 requires compileSdk 37). Robolectric tests run on SDK 35. | 37 | android | 2026-12-15 |
| 7 | "Source code on GitHub" in About links to `github.com/ntxetyee/comicly`. Keep, or a future org URL? | Current repo URL | android | 2026-12-15 |
| 8 | Settings root shows "No preferred tracker" (not the AniList card from the mockup) until trackers land in M3. | Not-connected card → Tracking "Coming in M3" | android | 2026-12-15 |
| 9 | iPad sidebar: design shows folders nested under Library. SwiftUI's sidebar can't nest tabs under a tab, so iOS shows "Library" (= All) followed by a "Folders" section with each folder. OK? | Library = All, then a Folders section | iOS | 2026-12-15 |
| 10 | L12 mock shows no folder pills on an empty library, but M0 asks for the folder row from `core.folders()`. iOS shows the pill row above the empty state. Hide it while the library is empty? | Show the pill row | iOS | 2026-12-15 |
| 11 | Repository URL in About: `https://github.com/ntxetyee/comicly` (private for now). Donate opens a "Coming" page until #2 is decided. | As stated | iOS | 2026-12-15 |
| 12 | Windows: the L12 mockup shows no folders under Library, but the core always seeds the six tracker folders. Show them before a tracker is connected? | Shown (All + 6 tracker folders + custom), as `core.folders()` returns them | windows | 2026-12-15 |
| 13 | Windows: "Covers per row (portrait)" is a phone setting; the Windows mock (6.4) says cover size Small/Medium/Large. Keep both on Windows? | T2 shows the core's columns setting (works) plus a disabled "Cover size" row for M1 | windows | 2026-12-15 |
| 14 | Windows: Incognito mode and Donate on T1 have no milestone. | Incognito → "Coming in M3" (needs history + sync); Donate opens About, whose Donate row says "Coming in a later version" | windows | 2026-12-15 |
| 15 | Windows: Windows App SDK 2.7.2 (latest stable) + .NET 10 LTS, minimum Windows 10 1809. MSIX skipped for M0 (unpackaged zip only, see #5). | As stated | windows | 2026-12-15 |
| 16 | Windows: the L12 empty library had "Connect a tracker" as the lime button, but it only opens "Coming in M3". | "Browse sources" is primary until trackers exist; Connect a tracker is secondary and opens Settings › Tracking | windows | 2026-12-15 |
| 17 | Windows: Settings rows that open "Coming in M…" pages looked like working rows. | They show a small "Soon"; Library › Sort and filter says "(soon)"; welcome features not built yet say "Coming in a later update" (Import a backup stays, per decision 17) | windows | 2026-12-15 |
| 18 | Windows: Browse with several lists has hundreds of sources. | Find box, language and 18+ filters, and the list name on each row when there is more than one list. An installed source moves to Installed right away (owner, W10; the earlier "stay in the row until Browse reopens" was confusing) | windows | 2026-12-15 |
| 19 | Windows: Search results per source are a sideways strip. | Each source with results gets "See all" (opens that source with the query); sources with no results go to the end as one line | windows | 2026-12-15 |
| 20 | Windows: the title-bar back arrow appeared and disappeared, moving the search box. | Always shown, disabled at the root (WinUI's usual title bar) | windows | 2026-12-15 |
| 22 | Windows reader (W16): clicks on the left / right half turn pages, so there is no middle tap to show the bars (R1). | Bars come back when the mouse moves near the top or bottom edge; Settings › Tap zones "Edges" gives a middle third that toggles them. No double-click zoom (Ctrl+wheel instead). | windows | 2026-12-15 |
| 23 | Reader "Automatic" (W17): the owner wrote "left to right for manga, right to left for comics". The design and the core follow the source: manga right to left, webtoon / manhwa / manhua tags → long strip, else the source's own direction. | Kept the design's rule; "Long strip" stays a mode of its own next to "Vertical" (gaps between pages vs none). Per-title choice: Default (Settings › Reader), Automatic, Right to left, Left to right, Vertical, Long strip. | windows | 2026-12-15 |
| 26 | T6 Settings › Downloads: Wi-Fi only, parallel downloads, background, automatic downloads, delete after reading and CBZ need core settings (CORE_REQUESTS #18). Hide those rows until the core has them, or show them disabled as "coming soon"? | Hidden (decision 13: settings that don't work yet aren't shown). Windows T6 shows location and space used only. | Windows | 2026-12-16 |
| 28 | MangaBaka (M3, last tracker) needs an OAuth client that the owner registers with MangaBaka (decision 25: Claude can do it on the owner's computer with the owner signed in). Which redirect should it use: `comicly://auth/mangabaka` like AniList and MAL? And is MangaBaka's client public (PKCE, no secret) or does it come with a secret? | Not built yet; the tracking sheet lists MangaBaka as "Coming soon". Default once the client exists: PKCE in the in-app web view with redirect `comicly://auth/mangabaka`, public client id built in (like MAL), no secret in the repo. | Windows | 2026-12-16 |
| 29 | MangaDex (M3) has no sign-in for apps, only personal API clients each user registers on mangadex.org (Settings › API clients, approved by MangaDex). | Built that way (core 0.12.0): the user enters their own client id and secret with username and password; the client is kept in Credential Manager with the token, never in the repo. MangaDex keeps no chapter count, so Comicly tracks status and score there. If MangaDex later offers public clients, switch to them. | Windows | 2026-12-16 |

## Owner decisions (2026-12-15)
| # | Decision |
|---|---|
| 1 | ~~Google Play edition later with MangaDex as the only source.~~ Superseded by #21: no source edition. Play listing (if any) ships empty like the others. No App Store edition for now (no Apple developer account). |
| 2 | Open Collective (Open Source Collective host) once the repo is public. Donate stays hidden until then. |
| 3 | iOS stays unsigned (AltStore/SideStore). |
| 4 | Orchestrator generates an Android release keystore and stores it as repo secrets; CI signs release APKs. |
| 5 | CI produces an unsigned MSIX next to the zip; the owner signs it. |
| 6, 7, 8, 9, 11, 15 | Defaults accepted. About links stay on the current repo URL. |
| 10 | iOS hides the folder row while the library is empty. |
| 12 | Tracker folders are shown even without a tracker. |
| 13 | Settings that don't apply to a platform are hidden there, not shown disabled. |
| 19 | `comicly` is public (free unlimited CI, Open Collective eligible); `comicly-sources` was made private on 2026-12-15 (see #21). Nothing about unofficial sites goes in either repo or their CI artifacts. |
| 20 | Owner approved (2026-12-15) the source compatibility survey: running public Aidoku community .aix packages against the sites on everythingmoe.com on CI runners of a private `comicly-lab` repo. Results stay in that private repo. |
| 18 | Comicly Official holds only official/legal sources (MangaDex first). Unofficial sites are only surveyed for compatibility via public Aidoku community lists, in a private repo (see #19), never in the public ones. Users can add any list by URL themselves. |
| 17 | Backup import stays in M5; the welcome screen's "Import a backup" says "coming in M5" until then. |
| 16 | First official source is MangaDex. Comix is parked: its API requires forged signed tokens and decrypting responses, which Comicly won't do. Revisit only if Comix offers an official API. |
| 21 | **Comicly ships with no sources and links to none** (Open Collective requires that the project gives no direct access to copyrighted material). No pre-added list; onboarding O4 and Settings › Source Lists let the user paste a list URL or install a source file (.aix). No mention of any list or source site in the apps, the public repos or the docs' install guides. Supersedes the "Comicly Official pre-added" part of #18 and the MangaDex edition in #1. `comicly-sources` stops being linked from the project and goes private (owner sets it). |
| 14 | Incognito becomes functional with history (M1) and sync (M3); Donate waits for #2. |
| 24 | (W27, 2026-12-15) **Removing a title in Comicly removes it on the tracker too (default); removing it on the tracker flags it here** (keep + flag, as specs 3.x). Supersedes the design's "default removal never touches the tracker" / opt-in "Remove here and on AniList". For the M3 sync rules in the core (CORE_REQUESTS #16). |
| 25 | (2026-12-15, before M3) Finish M2 first (Windows: T4 Settings › Reader, B6 browser check, downloads L10/L11), then M3. M3 starts with **AniList only**, the other trackers after. Tracker developer apps: Claude creates them on the owner's computer (browser pane), the owner signs in and confirms; client IDs/secrets never go in the repo. Sync is tested against the owner's **real** accounts: back up the tracker lists before the first write and keep writes to what the user does. |
| 27 | (M3 slice 2, 2026-12-16) **Marking chapters unread on a linked title doesn't lower AniList**, so the next sync marks them read again (3.2: the higher chapter wins; a lower value is only followed when it changes on AniList). Default: keep it that way; lowering AniList by hand there is the way to restart. Should unread here lower AniList too? **Owner (2026-12-16): it should.** Done in core 0.7.0: unread lowers the tracker to the highest chapter still read; undo in the Sync center. |
