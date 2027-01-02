# iPhone and iPad status

Released: [v1.9](https://github.com/NTXetyee/comicly/releases/tag/ios-v1.9) (2027-01-02, core 0.32.1); before it [alpha v0.1](https://github.com/NTXetyee/comicly/releases/tag/ios-alpha-v0.1) (2026-12-25, core 0.24.0)  
Branch: `ios/v1.9.1`, from `ios/v1` (v1.9) with `android/v1.9.1` merged in · Workflow: `.github/workflows/ios.yml` · Core 0.34.0

## Komga servers (branch `ios/komga`, core 0.38.0, after v1.9.1)
The owner's decision for the App Store version (2027-01-02): own files and Komga servers, no sources. They approved the flow: Browse › + › Add Komga server, and telling the server what was read.
- **Core:** `source/komga.rs`, `servers.rs`; the calls are listed in `docs/core-api.md`. Tested against a real Komga 1.30.3: sign-in, libraries, search, title, pages, covers, reading both ways.
- **iOS:** `Features/Servers/`. Each library of a server is a source under the server's address in Browse. The sign-in is in the Keychain (`app.comicly.servers`) and given to the core before the
  first screen. iOS loads plain http only from IP addresses, names without a dot and `.local` names; others are refused with the reason.
- **Test:** `testKomgaServer` with `ios/scripts/fake-komga.py` passes on an iPad mini simulator (run 53341765659). **Not tried:** a server over the home network from a real iPad, the system's
  question about the local network.
- **The store version's core:** `SOURCES=no core/scripts/build-apple.sh` (`--no-default-features`) has no source lists, packages or interpreters; `sources_included()` says so to the app.
  The app follows it (`App/Edition.swift`): no sources step on the welcome screens, a Komga server as what Browse asks for, no Source lists or Advanced in Settings, no update link, no
  credits for what isn't in it. `.github/workflows/ios-store.yml` builds it and runs `testStoreVersion`. Not run yet when this was written.
  **Next:** signing and upload from CI, once the owner has the Apple account.
- **Known, small:** after the sidebar was open, "Library" in the bar at the top is the chosen tab without the accent color.

## v1.9.1 (branch `ios/v1.9.1`, not released: needs the owner's OK)
### From the owner's iPad mini 6 (2027-01-02, v1.9 from AltStore: the first real device)
Their library from the PC came over with a backup. What they said about it:
- **Library and its folders were two things in the sidebar,** and a folder opened there became a tab of its own in the bar at the top, with a red number. A folder is a page of Library
  now, wherever it is picked (`Navigator.libraryFolder`).
- **Settings at the top right** of Library, Updates and Browse on an iPad, besides the sidebar (they asked for both). It opens over the page, so Back leads there again.
- **The backgrounds stayed green with another accent color:** the theme's grays lean toward lime. They turn toward the picked color, equally light (`Theme/Tint.swift`). Windows and
  Android have the same green grays.
- In the sidebar the library and its folders are rows of the app's own at the top, no tabs (`SidebarLibrary`): a folder's tab would always come into the bar. The Library tab is hidden
  from the sidebar only while it is open; hidden for good, it was missing in the bar too. SwiftUI can't close the sidebar, so `Sidebar.closeOverPage` asks the system's tab bar
  controller. Six ways were tried in a small app on a simulator first (branch `spike/ios-sidebar`, throwaway).
- **Swiping between folders was instant:** the folders are pages side by side that follow the finger; the pills stay above them.
- For the App Store (docs/QUESTIONS.md, decision 1): `PrivacyInfo.xcprivacy` and a link to the privacy policy in Settings › About.
- **Sign-ins outlived the app:** iOS keeps the Keychain of a deleted app. A start without a library (first install, or installed again) clears Comicly's entries; an update doesn't.
- To do for the store: signing and upload from CI, the bundle ID next to AltStore's.
### Before that
- **A PDF from another app could be called "damaged" when it arrived while Comicly was starting.** The core got its PDF reader late in the start (v1.9 has this too). It gets it
  first now; `StartTests` opens one before the start is through.
- **Several files opened with Comicly at once:** only the first was added when they came one by one. All of them are now, and the library shows once.
- **Questions that no button asks** (remove a title, uninstall a source, delete a folder, remove a list, sign out) are alerts in the middle with Cancel: on an iPad they
  hung from the top of the page and pointed at nothing. "Cancel all" and "Clear history" point at their button.
- **Contrast** (Apple's accessibility check, in the `large` job's log as `AUDIT`): gray text in the light theme is 5.2:1 instead of 4.3:1, text above and below lists has the theme's
  gray instead of the system's (3.3:1), and read chapters are about 3:1 instead of 2:1. Darker than the design document's tokens; iOS only.
- **The reader was black while a page's picture was being decoded:** the spinner went away when the file had come, not when the page was drawn. Seen on a slow simulator; large
  pages on an old device would show it too.
- **The reader's bars in the light theme over black:** the chapter's name was 4.0:1, now 4.8:1 (measured on the iPhone's picture), since less shows through the glass. The
  slider's track was still hard to see, so it has one of its own behind the system's (seen in run 53266840734).
- **Screens that contradicted themselves:** moving several titles, changing a source and linking a title said "not found" when a source couldn't be searched; they name the source now.
  Moving several titles with no other source installed says so. The sync center no longer says "in sync" above the error of a sync that failed.
- **Moving several titles:** a tap beside the sheet threw away the matches picked by hand; the review page stays now (Back leads out). Closing the last page without Done left the
  moved titles selected.
- The sign-in form of Kitsu and MangaUpdates opens with the keyboard up, and Return goes from the name to the password to signing in.
- **Tests that tap through what was only looked at before** (pass since run 53266840734, where every job is green): `testMoveTitles`, and with a stand-in for the tracker (`App/UITracker.swift`,
  `-ui-tracker`) `testSyncCenter` (sending, undo, linking a title, keeping a removed one) and `testTrackingSheet` (find, change, Kitsu by hand, stop).
- **A title on a light cover:** the shade under it began where the text did, so on a white cover the first of two lines was about 1.8:1. It fades in above the text now (5.7:1,
  calculated). Every fourth test cover is white to show it (not seen on a simulator yet when this was written). Android's shade starts 24 dp higher but is as thin there.
- **Downloads** said "No downloads" above "Downloads use 151 KB" once the queue was empty. It says that nothing is downloading and where the chapters are. Windows and Android show
  "No downloads" next to the size too.
- The stand-in tracker can't mark a title as tracked in the real library, so `mini-28-linked` shows a linked title under "not on AniList" too. The real core does.
- Titled sections are `ListSection` (`Theme/Components.swift`), which has the theme's gray; `Section("…")` has the system's fainter one.
- Sync through Google (hidden, see below), and the system's alerts have the accent color.

## v1.9: what Windows v2.1 and Android v1.9 have (2027-01-02, branch `ios/v1`)
The features and choices are the ones approved for Windows and Android (`docs/tasks/v2-windows.md`), in iOS's own style. **Nobody has used it on a real iPhone or iPad yet.**
- **Anime4K looked like no upscaling** (Windows' W16, the same cause): only its Upscale shader was shipped. Now mode A, Restore then Upscale.
- **Backups and import** (T10), titles without a source, the same way in on the welcome screen. Automatic backups are in Comicly's folder in the Files app until a folder is picked.
- **Your own files:** "+" in the library, or "Open with" from another app. Comicly keeps a copy under its data folder (core 0.31.2 finds it again after an update moved that).
- **Sync between devices** through a folder (`DeviceSync/`), like Android: the core works on a copy of its own, since a picked folder's path can change. On `ios/v1.9.1` also by signing in to
  Google, hidden until the build gets the ID of an iOS client (`COMICLY_GOOGLE_CLIENT_ID`) in the owner's Google project.
- **Crop borders**, **accent colors** (own one: the system's color picker), **the language on every title**, **MangaBaka** as preferred tracker, **swiping between folders**
  (the page doesn't follow the finger), "Mark as completed" only at a series' end.
- **Turkish:** `ios/tools/turkish/make.py` makes it from Windows' and Android's tables and `ios.json` (147 texts of iOS's own, **not read by the owner yet**). CI fails when a text
  has none. The language is the system's own setting for the app; Settings › Appearance leads there.
- **Found on the way:** two quick changes of a setting could save the older one; downloads and upscaled pages went into the device's iCloud backup; upscaling on the graphics chip
  waits while a page moves, as on Android (not measured).

**Checked** on simulators (iPad mini 6, iPad Air, iPhone 17 Pro; iOS 26.5), used step by step: a PDF handed over by another app, its page, reading, crop on and off, removing it; swiping between folders; Turkish on an iPhone; a Comicly
backup: preview, import, the library after it; every settings page; violet; large text; two pages side by side when cropped.
**By test:** two devices syncing through a folder (titles, removals, renaming, the folder gone and back), CBZ files, backups in a picked folder, messages of the core in Turkish.
A library made by alpha v0.1's core opens with everything in it.
**Not checked:** anything on a real device; picking files and folders in the system's own dialogs; iCloud Drive; a backup of another app on iOS; what a real phone does with the
background round of a sync; VoiceOver.

What follows is the state of alpha v0.1.

iPad and iPhone have what Android alpha v0.1 has (M1–M4). The size that comes first is an **iPad mini 6 held upright**, in
manga direction, touch only, on iPadOS 26 (decision 40). It was built in a cloud session without an iPad, so "Checked"
means seen on a simulator in CI, never on real hardware.

## Checked
**Used on a simulated iPad mini 6 (iPadOS 26.5), step by step, with a picture of each (`WalkthroughTests`, `LooksTests`):**
- Reader, right to left: tapping and swiping both ways, quick taps, a wide page, zoom, the chapter list (opens at your
  chapter), settings, a page's menu, a page of text, the end page, on to the next chapter and back.
- Long strip: scrolling, zoom, the end and on to the next chapter. A page that fails, with Try again.
- Library: adding with a folder, display options, selecting, Mark read. Title page: selecting chapters, downloading, the menu.
- Change source for one title, search, installing a source, all settings pages, the welcome steps, the sidebar.
- Held sideways: title, library, settings, reader with two pages. The same on an iPad Air 11-inch; the main path on an
  iPhone 17 Pro.
- Light, true black and very large text: title, folders, reader, its settings, library, settings.

**By unit tests, with the real core (125):** chapter order, progress, resume point, spreads, page cache, library, updates, search,
the download queue and its pauses, tracker flows with a stand-in for the tracker, moving titles between sources.

**Upscaling:** both upscalers against the reference pictures the Android app uses: Anime4K on a simulator's graphics chip,
animevideov3 on a simulator and on a Mac's processor (`ios/tools/upscale-on-mac`). No pixel is more than 3 of 255 off.

**The release:** both files downloaded as anyone would. Size, checksum, version, build number and icon address in the AltStore
source match the app file.

Changed after alpha v0.1, so in the next version: texts that said "this iPad" on an iPhone say "this device".

## Not checked
- **A real iPad.** How turning, zooming and scrolling feel, how fast it is, and battery.
- **Upscaling on a real graphics chip and Neural Engine**, and so how long a page takes. No Mac in CI has either.
- **Downloads after leaving the app** and with the screen locked, above all after AltStore gave the app another bundle ID.
- **Installing with AltStore**, and the source file it reads: written after what other sources look like.
- **Signing in to real trackers**, and syncing with them. The screens are drawn with a stand-in.
- **Real sources** and a site's browser check. Only the built-in demo source was used.
- VoiceOver, Split View and Stage Manager, a keyboard, an Apple Pencil.
- "Pause all" turning into "Resume all" at once on a slow connection: by unit tests, also against a server that never answers,
  not by a tap on screen.
- Moving several titles, linking titles, the sync center and the tracking sheet: by tests that tap through them, with a stand-in for the
  tracker. Not with a real account.

## How it behaves, where iPad differs from Android
- **Reader.** Tapping the left or right third turns the page, the middle shows or hides the bars; swiping turns too. Settings
  and chapters open as popovers next to their button. A long press opens the system's context menu with the page lifted.
  Turning the iPad shows two pages and keeps the place. In the strip modes any tap toggles the bars.
- "Halves" (Windows' tap zones) counts as the sides here, as on Android.
- **Tabs.** The bar of an upright iPad mini has room for three names (442 pt; a fourth goes behind an arrow), so it has Library,
  Updates, Browse and Search. History, Downloads, Settings and the folders are in the sidebar, which the bar's first button
  opens. On iPhone, Updates and Downloads are pages of Library.
- **Settings** show list and page side by side from 900 pt on: every iPad on its side, not the mini upright.
- **Selecting** (library, chapters, Updates) starts from the context menu; Done ends it.
- **Downloads** run in the core. On iPadOS 26 a continued processing task keeps the app running and shows the progress;
  otherwise, or when iPadOS refuses it, the app has half a minute after it is left. Then the queue is held and goes on when
  the app is opened (`DownloadKeeper`, `DownloadPause`).
- **Trackers** sign in in the system's sign-in window (`ASWebAuthenticationSession`), which hands the address straight back:
  no URL scheme is registered. Tokens are in the Keychain, only on this device.
- **Upscaling** (decision 39): while reading, animevideov3 on the graphics chip or the Neural Engine, whichever tested faster,
  or Anime4K on the graphics chip; downloads always animevideov3 on the Neural Engine.
- **Updating the app keeps downloads:** iOS gives the app's folder a new path with every update, which core 0.24.0 handles.

## How it is built
- **Logic and screens are apart.** Models, layout maths, page files, download rules and tracker flows are files that import no
  Apple framework. `ios/scripts/linux-check.sh` compiles them on Linux against the real core and runs their tests in
  seconds, and checks the syntax of everything else. Run it before every push.
- **Pages** are UIKit (`PagedPages.swift`, `StripPages.swift`); bars, panes and all other screens are SwiftUI.
- **Core ML models:** `ios/tools/onnx_to_coreml.py` makes them from the ONNX file the Windows app ships, one per scale.
  **Anime4K.metal** comes from `ios/tools/anime4k_to_metal.py`. Neither is edited by hand.
- UI tests start the app with `-ui-testing`: an in-memory core with the demo source, pages and covers drawn on the device.

## CI
- **logic**: `linux-check.sh` on Linux, says within minutes whether the logic compiles and its tests pass.
- All Mac jobs run on **Intel Macs** (`macos-26-intel`, the same Xcode and simulators). The Apple silicon runners had no free
  machines on 2026-12-25: jobs waited 15 minutes and were dropped. At most five Mac jobs run at once.
- Xcode 26 ships without the Metal compiler. `.github/actions/ios-setup` downloads it once and keeps it in the cache.
- **core**: the XCFramework, cached while `core/` stays the same. **build**: compiles app and tests once.
- **test**: `unit`, `upscale` (the upscalers against reference pictures), `mini`, `mini-reader` and `mini-strip` (`WalkthroughTests`
  uses the app on an iPad mini 6), `mini-looks` (every settings page, light, true black, large text), `large` (iPad Air on its
  side), `iphone`. `unit` also runs `GalleryTests`, which draws the tracker screens with a stand-in tracker.
- `ios/scripts/run-tests.sh` runs them. The log says every minute how far it is, and when nothing happens for 40 seconds it
  shows what the app is doing (`LOOK`).
- The pictures are in each job's log as base64 (`SHOT name` … `ENDSHOT`).
- **ipa**: the unsigned app. **release**: run the workflow by hand with `release_tag` = `ios-alpha-vX.Y`. It needs
  `docs/releases/<tag>.md`, waits for the other jobs, publishes `Comicly.ipa` as a pre-release and adds it to the AltStore
  source. Raise `MARKETING_VERSION` in `ios/project.yml` first; the build number is the run number.
- **AltStore source:** <https://github.com/NTXetyee/comicly/releases/download/altstore/source.json>, an asset of the release
  `altstore`, so the address stays the same whatever happens to branches.
