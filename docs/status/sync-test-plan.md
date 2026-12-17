# Sync test plan (M3 acceptance)

Design: "Sync test plan passes against real AniList and MAL test accounts" (`design/src/doc/delivery.js`),
rules from 3.2 Conflict rules (`design/src/doc/specs.js`). Run on the Windows test build in
`C:\comicly-test\` with the demo source and the test accounts only. The owner makes the edits on the
tracker's website; Comicly side is driven by the session; each tracker value is read back from the
tracker's public API where it has one.

Test titles: **The Crimson Blade** (demo source, 12 chapters; AniList 208355, MAL 149621) and
**Legends of Esperia: The Silent Blade** (AniList 141777), a near-miss name for the demo's "The Silent Blade".

Start state: test lists empty; The Crimson Blade in the library, not tracked.

| # | Rule | Owner does on the tracker | Then in Comicly | Pass when |
|---|---|---|---|---|
| S1 | Added on tracker → add to library, matched | Add The Crimson Blade, Reading, progress 6 | Sync now | Title linked to the demo title, in Reading, chapters 1–6 read; Sync center logs it |
| S2 | Added on tracker, unsure match | Add Legends of Esperia: The Silent Blade, Planning | Sync now | Not silently linked: waits in Link titles / Need a look; Link title can link or leave it |
| S3 | Tracker higher → keep higher | Set The Crimson Blade progress 9 | Sync now (and: open the title page) | Chapters 1–9 read |
| S4 | Local higher → push | (nothing) | Mark chapter 10 read | Tracker shows 10 |
| S5 | Lowered on tracker → follow (re-read) | Set progress 4 | Sync now | Chapters 5–12 unread, history kept |
| S6 | Status changed on tracker | Set status Paused / On hold | Sync now | Title in On Hold folder |
| S7 | Status changed locally | (nothing) | Move title to Completed | Tracker shows Completed (and finish date) |
| S8 | Score differs → last writer wins | Set score 7 | Sync now, open the sheet | Sheet shows 7 |
| S9 | Removed on tracker → keep and flag | Delete the entry | Sync now | Title stays, flagged; Sync center offers "Keep (stop tracking)" / "Remove from library" |
| S10 | Signed out / token revoked → queue and ask | Revoke Comicly's access in the tracker's app settings | Mark a chapter read, Sync now | "Sign in to … again" banner; after signing in, the queued change reaches the tracker |

AniList runs S1–S10 as preferred tracker. MyAnimeList runs S1, S3, S5, S6, S9 as preferred tracker
(Settings › Tracking › Change), then AniList is made preferred again. Results go in the day's test report.
