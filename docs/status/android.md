# Android status

Released: [alpha v0.2](https://github.com/NTXetyee/comicly/releases/tag/android-alpha-v0.2) (2026-12-29; before it alpha v0.1, 2026-12-23)  
Branch: `claude/android-catch-up-0fab41` · Workflow: `.github/workflows/android.yml` · Core 0.26.1

Android has what Windows beta v0.5.1 has (M1–M4), plus the round below. Alpha v0.1 was built in a cloud session
without a phone; since 2026-12-29 the work runs on a PC with an emulator and a real phone.

## v1.9 released, v1.9.1 in work (2026-12-31, branch `android/v1.9.1`, core 0.30.0)
**v1.9** is public (tag `android-v1.9`, from `android/v2`). Order set by the owner: v1.9.1 gets Google sign-in for sync once Windows and the core have it, v2.0 after the
owner has tried sync between phone and PC.

**Comicly updates itself** (in v1.9.1, `appupdate/`). The core looks at this repo's releases once a day and downloads the file for this phone, on Wi-Fi by itself, on mobile data
after a tap. A dot on the Settings tab, one line at the top of Settings and in About; a tap makes a backup and opens Android's own question. Only release builds look: others
carry another key. The switch is in About.
**Checked** on an emulator (Android 17) with signed builds numbered 1.8.9: both found and installed the public v1.9, the first one with a comic in the library, which stayed;
the permission for installing apps, refused and given. On the owner's phone: v1.9.1 over v1.9 keeps the library, "Check for updates" says it is the newest.
**Not checked:** an update on a real phone, mobile data (by test only), Android 8 to 16. To try it again: a branch with `versionCode = 1` and an old `versionName`, built and signed by GitHub.

**Google Drive without its app** (core 0.33.0, `devicesync/GoogleDrive.kt`). Google's own window on the device (Play services), not the browser: Google's policies want a client for each
platform and no loopback address on Android. The client belongs to package `app.comicly` and the release key, so only signed builds show the button. Comicly stores no sign-in; before every
round it asks Play services for access. Signing out keeps the consent, because taking it back would sign out the other devices.
**Checked** on the owner's phone with the signed build 84: signing in to a real account, the first round. By core test: a PC and a phone in one made-up Drive, access that ran out, signing out.
**Not checked:** a round between the phone and the owner's PC (the Windows session saw the phone's file through the Windows client, so the folder is shared), access that runs out on a phone, a phone without Play services.

**Owner feedback, 2027-01-02:** crop borders did nothing, because manga is read as a long strip there: it works in a strip now unless the title is a webtoon (`crop_fits`), is on by default, and the
reader shows the switch. A read oneshot that its source numbers 0 was sent to the tracker as nothing read. **Checked** both on the owner's phone with the title it was reported for.
Said to be fine by the owner: upscaling on real chapters, fast scrolling in long strips, swiping between folders, Turkish. Still to try: own files, Share.

**Titles on white covers** (found by the iOS session): the shade faded in evenly, so the first of two lines was hard to read. It is 60% black where the text starts now, one `coverShade()` for
lists and library. **Checked** in rendered pictures with a white cover: 5.7:1 (`CoverShadeTest`). **Not checked:** on a phone.

## Catching up with Windows v2.0 (2026-12-31, branch `android/v2`, core 0.29.1)
The owner approved the plan: 2 to 7 of the list as they were approved for Windows (`docs/tasks/v2-windows.md`), in Android's style. The build that may become v1.0 stays on
`claude/android-catch-up-0fab41`.
- **MangaBaka** as the preferred tracker, scores out of 100.
- **The language on every title:** a badge on covers, before the second line in rows. The rows of Change source already name the language.
- **Crop borders** (off at first, not in the long strip). Unlike Windows, no copy is cut: the file stays whole and the reader shows a part (`PageLoad.Ready.part`), the
  upscaled page the same part. Switching is instant and nothing is upscaled twice; the margins are upscaled too, though.
- **Accent colors:** eight ready ones and one's own (`ui/theme/Accent.kt`, shades from the core).
- **Turkish:** `res/values-tr`, taken from `windows/Strings/tr.json` where the English is the same (616 texts), the rest (about 390) written in the same voice. **The owner hasn't
  read the new ones yet.** Messages of the core: `res/raw-tr/core_messages.json`. The language is Android's own per-app setting from 13 on.
- **Your own files:** "+" in the library, or "Open with" / Share from another app. The core reads by path and Android only lends a file, so Comicly keeps a copy in
  `files/own-files`; it goes when the title leaves the library, and the dialog says so. PDFs are drawn by Android's `PdfRenderer`.

**Checked** on an emulator (Android 17), used by tapping: five trackers in setup; CBZ, PDF, picture EPUB and a broken file from the phone's own picker; reading them; Open with (sent by
adb); crop on and off behind the open sheet, turned, and with animevideov3 at 2×, Compare included; violet; Turkish picked in Settings, after a restart, in Settings, library, title and
reader; removing a file's title.
**By test or picture only:** language badges, one's own color, light theme, two pages side by side when cropped, deleting the copies, the language before Android 13.
**Not checked:** a real MangaBaka account; real comics; large files; Share from a real app; TalkBack.
**Checked** with the signed build 74 on the emulator: updating from build 71 keeps a library of 6,003 titles. It is on the owner's phone since 2026-12-31. There is no way
back from it to an older build without losing the library's data, so v1.0 has to come from this branch if they keep it.
**Sync between devices** (`devicesync/`, Settings › Sync between devices; the owner said to build it): the core syncs a folder by path, so it gets a private copy of the picked
one; a round fetches the others' files, lets the core work, and hands over this device's file. Rounds run when the app opens, a minute after a change (Windows: 20 s; each
time the whole file is uploaded), every ten minutes, and as a WorkManager job when the app is left. On the owner's phone Google Drive's app says other apps may pick its folders,
OneDrive's says no.
**Checked** on the emulator with two copies of the app and a folder on the device: titles, a page read (leaving one copy, opening the other: page 6), a removal, renaming, turning off, a deleted
folder. **By test:** half a file, no connection, joining again.
**Not checked:** Google Drive itself (delays, no connection, its own copies of a file), sync between a phone and Windows.

**On the owner's phone (Galaxy S24 Ultra, 2026-12-31):** the signed build 76 (with sync) went over build 74, starts and keeps its 154 titles.
**Checked** there in a separate copy with small made-up comics: Open with for CBZ, PDF, EPUB and a broken file; two chapters in one title; crop; upscaling
while turning pages (2 of 205 frames late); making a folder; swiping between folders (5 of 303 late); violet; Turkish in settings; sync with a folder on the phone, and joining it again as a
new device (the folder came back). Found and fixed after that: the Scale button looked enabled while upscaling was off (`MenuRow`; built and unit-tested, not seen in the app yet).
**Not checked** there: Google Drive, phone and Windows together, real chapters, MangaBaka with an account, Share, TalkBack.

## Catching up with Windows v1.0, round 1 (2026-12-29)
`windows/m3` is merged in (core 0.26.0). Nothing new to see in the app; these are fixes:
- **Anime4K looked like no upscaling** (Windows' W16, the same cause): only its Upscale shader was shipped. Now mode A, Restore then Upscale.
- **Browser check** (Windows' W12): a check met by a data request goes on to the site's front page instead of showing "Method not
  allowed", and a site that refuses after the check says so.
- **Covers could hold up the screen.** They asked the core for their headers on the main thread, and the core answers only when the source is done
  loading. It happens on the network threads now (`SourceImages`), and a host that refuses the source's browser name is asked once more, as pages do.
- **Reader:** each of several quick taps turns a page; a tap that stops a sliding page only stops it; "Return to title" opens the
  title's page in the tab the reader was opened from.

**Checked** on a Galaxy S24 Ultra (Android 17, Adreno 750): Anime4K against the original shaders at 2×, 3× and 4× (at most 2 of 255 apart);
the browser check with the phone's own WebView and a small site on the phone (check, data address, refusing site); the core, the
Keystore, the speed test (animevideov3 about 1.4 s a page, so it warns that it's slow); the welcome steps, Browse, covers, a title, the reader.
**Checked** on an emulator (Android 17, 16 KB memory pages): the whole walk through the app; three taps 60 ms apart turn three pages; "Return to
title" from History, and Back from there; a tap that stops a sliding page only stops it, and turns the page once it is still; Anime4K while
reading, side by side with the original (sharper, with the faint halos Windows has too).
**Unit tests only:** the retry of refused covers.
**Not checked:** a real source: covers while it loads, a JavaScript source, a real browser check; upscaling and scrolling in the reader on the phone.
**Known:** animevideov3 is slow even on this phone (over the 600 ms limit).

## Backups and import (T10, core 0.26.1, 2026-12-29)
The owner approved the flow before it was built.
- **Settings › Backups & import:** back up now (Android's save dialog), automatic backups (on, daily when something changed, the last 7) and one
  "Open a backup" for Comicly, Mihon/Tachiyomi, Aidoku and Paperback: preview, Import, Stop, a result that stays. An import goes on when the page is left.
- **Automatic backups** are written inside the app. Once the user picks a folder the newest is copied there, since the core can't write to such a
  folder (CORE_REQUESTS 21); a folder that is gone is reported there and tried again every hour.
- **Welcome screen and empty library** have the same way in.
- **Titles without a source:** a mark on the cover and "Needs a source" in the list, "Find sources" on the page, and Change source on the page of a
  title from another app. Resume and History open that page instead of a reader that can't load anything.
- **The tracker** hears nothing until "Send" is pressed on that page.

**Checked** in the app on an emulator (Android 17, demo sources), used by tapping: the welcome screen with a backup made by Mihon itself; the mark, Resume,
History, a chapter tap and Change source of a title without a source; Aidoku and Paperback files made by a script, a wrong file, Cancel, the same file twice;
"Find sources"; 6,000 titles in about 10 s while in another tab and turning the screen, and Stop; saving a backup; a folder for automatic backups, one that holds
today's backup already, and one that was deleted; the whole library restored from Comicly's own file on empty data; dark, light, 200 % text, tablet size.
**Checked** with the signed files of alpha v0.2 on the emulator: updating from the public v0.1 keeps a folder and the theme; then an import and a backup.
**Fixed on the way:** a newly picked folder got this morning's backup instead of the library as it is, and could have replaced a file from before a
reinstall; the preview left out titles on sources that the file doesn't list (core 0.26.1, Windows too); tab names broke in the middle with large text;
"Chapter 5 · Chapter 5".
**Checked** on the Galaxy S24 Ultra with the signed alpha v0.2 (installed over Wi-Fi): the Mihon file on the welcome screen, saving a backup to Downloads.
**Not checked:** a folder for automatic backups on a real phone; Send with a real account; real files from Aidoku or Paperback; matching against real sources; TalkBack; an import while the
app is in the background for long (Android may end it; what was added by then stays).

## Owner feedback on alpha v0.2: swiping between library folders (2026-12-30)
Each folder is a page beside the next one: the page follows the finger, the tabs and the line under them move along, and each folder keeps its own place.
Tapping a tab works as before. Swiping rests while titles are selected, since a selection belongs to one folder. All folders are loaded, the open one first.

**Checked** on an emulator with the signed build 71, installed over alpha v0.2, and a library of 6,000 made-up titles: swiping both ways, stopping at the first folder, a tab
tapped, the place kept (another folder, a title and back), a selection, pull to refresh, the back gesture from the screen's edge, covers and list, the turned screen; 5 % late frames.
**By test and picture only:** the last folder, right-to-left languages, light theme.
**Other screens looked at:** Browse, a source's listings, Search and the settings have filter chips, not tabs with pages, so nothing to swipe there.
**Not checked:** on a real phone.

## Owner feedback on alpha v0.2: turning and scrolling lag while upscaling (2026-12-29)
**Cause:** both models used the graphics chip in the same line as drawing, and a tile of animevideov3 takes 22 to 27 ms there, three refreshes at 120 Hz. Pages were
also prepared on every core, as important as the screen's own threads.
**Now** animevideov3 holds the next tile back while a page moves (`ScreenMotion`; a finger on the screen counts already, so the running tile ends first), Anime4K has an
OpenGL context of low priority, and preparing pages gets up to four threads that give way (`Workers`).

Galaxy S24 Ultra at 120 Hz, a 1200×1700 page upscaled over and over at 2× (`android/tools/scroll-beside-upscaling.sh`). Frame time in ms, 90th / 99th percentile; a frame has 8.3:

| | alpha v0.2 | now | no upscaling |
|---|---|---|---|
| animevideov3, long strip | 19.3 / 22.7 | 4.7 / 8.2 | 4.7 to 4.9 / 7.5 to 8.9 |
| animevideov3, page turns | 20.2 / 23.9 | 12.3 / 21.9 | 12.8 to 13.5 / 22.1 to 23.2 |
| Anime4K, long strip | 5.9 / 10.1 | 3.8 / 6.3 | as above |
| Anime4K, page turns | 7.0 / 10.4 | 4.8 / 7.4 | as above |
| Pages in 9 s with nothing moving, animevideov3 / Anime4K | 6 / 24 | 6 / 22 | |

- **Tried, not kept:** LiteRT's low priority for animevideov3. As smooth, but the chip then slows down: 81 ms a tile instead of 22, also with nothing else to do.
- **While a page moves without a pause** animevideov3 gets nothing done; it goes on 0.2 s after the last movement (0.4 s after a finger left).
- **Page turns** begin with a slow frame with and without upscaling: the chip has just woken up.
- **Not checked:** other phones, chips from Arm; a real chapter; Compose's test rule drives the app's drawing clock, so never measure with it.

### Missing next to Windows v1.0, in order
1. animevideov3's speed: about 1.4 s a page on the S24 Ultra.
2. Small: "Export chapter as CBZ" in the reader, the sync line in the library, a way to the automatic tracker list backups, error texts that
   tell "not found" from "no connection", QuickJS in the licences, the upscaling sign in the reader.

## Checked, on an emulator with the demo sources
The app ran shrunk, as it is released, on Android 14 as a phone and as a tablet. Every picture was looked at.
- **Start:** onboarding, installing a source. On Android 8 only the launch, the core and the Keystore.
- **Browse, title, library:** a source's covers, adding with the folder picker, Continue, selecting chapters,
  Updates (empty), History, Search over sources and library, Display, selecting in the library, badges, Resume.
- **Reader:** all four modes, turning by tap and swipe, the page menu, the chapter list, the end page, the next chapter,
  coming back to the page that was left, both from Continue and from the chapter list. Two pages side by side on a tablet.
- **Downloads:** queueing, the finished mark, reading without a network, waiting for a connection and going on by
  itself, going on in the background with the progress and "finished" notifications.
- **Change source:** one title to a second source, with its read chapters. For several titles at once the search and
  the review, not the move itself.
- **Trackers without an account:** the tracking sheet, the settings page, the password form, the browser opening for
  sign-in, and saying no there.
- **Upscaling on the processor:** the speed test, turning it on, Compare, a chapter downloaded upscaled.
- **Upscaled pictures** against references: animevideov3 against the ONNX original (largest difference 1 of 255),
  Anime4K against the upstream shader (largest difference 2 of 255), both at 2×, 3× and 4×.
- **Settings:** every page opens; light and dark in the app. True black, large text and right-to-left phone languages
  only in Robolectric screenshots.

## Checked by unit tests only, with the real core or a stand-in for the tracker
Two-way sync, the sync center with undo, Link titles, the preferred tracker's switch, moving several titles to
another source, exporting chapters, sorting and filters, zooming, a page or chapter that fails to load, the browser
check's decision when to show.

## Not checked
- **Real tracker accounts:** signing in, syncing, editing an entry. Sessions never sign in; needs the owner.
- **A real phone:** how page turns, zoom, scrolling and the Compare handle feel; haptics; battery.
- **Upscaling in the reader on a real graphics chip:** how it looks and what it costs while scrolling.
- **Real sites:** any source from a real source list (the walk uses the demo sources), a browser check passed by hand,
  unusual image hosts.
- TalkBack, a keyboard or D-pad, foldables, the SD card, a file picked with the phone's own picker, Save image and
  Share into other apps, tapping a notification, pulling to refresh, more than a few hundred titles.
- Android 15 and newer on a device: the time limit on background downloads is handled, but never reached in a test.

## How it behaves, where Android differs from Windows
- **Reader.** Tapping the left or right third turns the page, the middle shows or hides the bars; swiping turns
  too. Tap zones are only Edges and Off: with "Halves" nothing would be left to bring the bars back. In long strip
  any tap toggles the bars. Edge taps act at once; double-tap zoom works in the middle, where a single tap waits
  for the second. The system bars hide while reading.
- "Hide bars" off means the bars go only by a tap, not by themselves. Right to left mirrors the whole bottom bar.
- Swiping past the end page opens the next chapter, swiping back before the first page the previous one, only when
  the swipe starts there.
- Long-pressing a page opens Save, Share, Copy, Reload and Compare. "Show original while held" isn't there (it's
  the same gesture), nor "Upscale again with".
- Volume keys turn pages: Settings › Reader, off by default, kept on the device and not in the core.
- **Selecting** (chapters, library): a long press starts it, the bar shows what applies, Back ends it.
- **Updates and Downloads** are pages of the Library tab on phones, rail tabs on tablets.
- **Downloads** run in the core; a WorkManager foreground service keeps the process alive while there is a queue.
  Without a network the queue waits and goes on by itself. Android asks for the notification permission at the first
  download. Only pauses the app made itself are lifted by themselves.
- **Trackers** sign in in the phone's browser and return through `comicly://auth/…`. A link counts only while a
  sign-in waits for it. Tokens are encrypted with a Keystore key and stay out of backups.
- **Upscaling** uses LiteRT (animevideov3, on the GPU, else the processor) and OpenGL ES 3.1 compute shaders
  (Anime4K). The first start after an update measures the phone in a process of its own, so a driver that crashes
  can't take the app along. Decisions 28, 29, 31 and 32 apply as on Windows. No NPU: see QUESTIONS 34.

## How it is built
- `CoreGateway` is the only door to the core; calls run on `Dispatchers.IO`. Unit tests use the real core with its
  demo sources.
- Build types: `debug`, `release` (R8), `minified` (R8 with the debug key; the one that is tested).
- The models come from `windows/Comicly/Assets/Models`, converted by `android/tools/onnx_to_litert.py`; the shaders
  from upstream Anime4K by `android/tools/anime4k_to_gles.py`. `android/tools/upscale_references.py` makes the
  pictures `UpscaleOutputTest` compares with.

### On a Windows PC
In Git Bash, with LLVM in `C:/Program Files/LLVM`, `cargo install cargo-ndk`, and Java 21 as `JAVA_HOME`:
`ANDROID_NDK_HOME=C:/Users/<you>/AppData/Local/Android/Sdk/ndk/<version> LIBCLANG_PATH="C:/Program Files/LLVM/bin" ABIS="x86_64 arm64-v8a" core/scripts/build-android.sh`,
then `./gradlew -Pcomicly.forks=5 testMinifiedUnitTest assembleMinified assembleMinifiedAndroidTest` in `android/`. `android/tools/emulator-tests.sh` runs the
device tests. **Never run it, or `WalkthroughTest`, on someone's own phone:** it changes the screen size and switches the network off. Every device
test clears the app's data first.

## CI
`.github/workflows/android.yml` runs on every push that touches `android/`, `core/` or the workflow.
- **core**: the core for four ABIs and its bindings, cached while `core/` stays the same.
- **test**: unit tests and Robolectric screenshots on the shrunk build, with the real core, and lint.
- **apks**, **test-build**: the signed APKs with their sizes, and the build the emulators use.
- **emulator**: phone (API 34, all device tests), tablet (API 34, the walkthrough), oldest (API 26: launch, core and
  Keystore), graphics (API 34 with OpenGL ES 3.1, only `Anime4KOutputTest`). `WalkthroughTest` uses the app like a
  reader and photographs every step. The pictures are in the job's log as base64 (`SHOT name` … `ENDSHOT`).
- **release**: run the workflow by hand with `release_tag` = `android-alpha-vX.Y`. It needs
  `docs/releases/<tag>.md`, waits for the other jobs, and publishes the signed APKs as a pre-release. Raise
  `versionName` in `android/app/build.gradle.kts` first; the version code is the run number.
- Building in a cloud session needs `dl.google.com` in the environment's allowed hosts.

## App size
The `SIZE` lines of the **apks** job.

| APK | Download | Installed files | Code (dex) | Core library |
|---|---|---|---|---|
| `comicly-arm64-v8a.apk` (nearly every phone) | 15.8 MB | 31.7 MB | 4.7 MB | 12.3 MB |
| `comicly-armeabi-v7a.apk` (old 32-bit phones) | 14.5 MB | 25.2 MB | 4.7 MB | 9.1 MB |
| `comicly-x86_64.apk` (emulators, Chromebooks) | 16.9 MB | 34.7 MB | 4.7 MB | 12.3 MB |
| `comicly-universal.apk` (all of them) | 34.4 MB | 74.0 MB | 4.7 MB | 33.6 MB |

## Known gaps
- A failed download is tried again on the Downloads page, not from the title's chapter list (as on Windows).
- Tracker error texts come from the core and some name internals (CORE_REQUESTS 20).
- Not ported from Windows: the upscaling chip in the reader's top bar.
