# Comicly — test builds (M1)

M1 (sources, browse, search, title pages, library and history) is merged into `main` on all three
platforms. Every push to `main` builds them again. Download from the newest green run on `main`. You must
be signed in to GitHub to download artifacts. They are kept for 90 days.

| Platform | Latest builds (main) | Artifact |
|---|---|---|
| iOS / iPadOS | [iOS workflow](https://github.com/NTXetyee/comicly/actions/workflows/ios.yml?query=branch%3Amain) | `Comicly-ipa` → `Comicly.ipa` |
| Android | [Android workflow](https://github.com/NTXetyee/comicly/actions/workflows/android.yml?query=branch%3Amain) | `comicly-android-release-apks` → `arm64-v8a` (most phones) or `universal` |
| Windows | [Windows workflow](https://github.com/NTXetyee/comicly/actions/workflows/windows.yml?query=branch%3Amain) | `comicly-windows-x64` / `-arm64` (zip), or `comicly-windows-x64-msix` / `-arm64-msix` (signed MSIX) |

Open a run, scroll down to **Artifacts** and click the one you need. GitHub downloads it as a zip, so
unzip it once first.

## Installing
**iPhone / iPad.** The .ipa is unsigned (decision 3), so it needs AltStore or SideStore, which re-sign it
with your Apple ID every 7 days.
1. Install AltStore (altstore.io) or SideStore (sidestore.io) and follow their setup.
2. Get `Comicly.ipa` onto the device (AirDrop, Files or iCloud Drive).
3. In AltStore/SideStore: My Apps → **+** → pick `Comicly.ipa`.
4. The first time only: Settings → Privacy & Security → Developer Mode → on.

**Android.** The APKs are now release-signed (CN=Comicly).
1. **If the M0 build is installed, uninstall it first.** It was debug-signed, so it can't be updated in place.
2. Copy the APK to the phone and open it. Allow "Install unknown apps" when asked.

**Windows 10 1809+ / 11.**
- Zip: unzip `comicly-windows-x64` (or `-arm64` on Snapdragon PCs) anywhere and run `Comicly.exe`.
  SmartScreen warns because it's unsigned: **More info → Run anyway**.
- MSIX (installs like a store app, updates in place): unzip `comicly-windows-x64-msix` (or `-arm64-msix`),
  then right-click **Install-Comicly.ps1 → Run with PowerShell**. The first time it asks for administrator
  rights once to trust the Comicly test certificate (`Comicly.cer`, next to the script); after that each
  new build installs over the old one. Comicly then shows in the Start menu.

## M1 test
Comicly ships with no sources (decision 21), so you bring your own.
1. Open the app. The welcome screen shows; continue to **Add sources**.
2. Either **Install a source file** and pick an `.aix` you have, or **Add a list by URL** with any
   Aidoku-compatible list.
3. Browse → install a source if you added a list → open it. Check listings, search and filters.
4. Search tab: search for a title. Results stream in per source.
5. Open a title: details and chapters show. **Add to library** and pick a folder.
6. Library: the title shows with its cover in that folder. Try Grid/List in the display menu.
7. History: the title you opened is listed. Turn on incognito, open another title, and check that
   nothing new is recorded.
8. Check dark, light and true black, large text, and the screen reader.

**Not in M1:** reading chapters (M2), downloads (M2), the Cloudflare/login browser (M2), trackers (M3),
upscaling (M4) and backup import (M5).

## Feedback
Send it in chat, one item per message is fine. Open decisions live in [`docs/QUESTIONS.md`](../QUESTIONS.md).

Per-platform details: [`ios.md`](ios.md), [`android.md`](android.md), [`windows.md`](windows.md).
