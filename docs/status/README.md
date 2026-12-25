# Comicly — test builds

| Platform | State | Get it |
|---|---|---|
| Windows | beta v0.5.1 (M1–M4) | [Releases](https://github.com/NTXetyee/comicly/releases) → newest `windows-beta-…` |
| Android | alpha v0.1 (M1–M4) | [Releases](https://github.com/NTXetyee/comicly/releases/tag/android-alpha-v0.1) → `comicly-arm64-v8a.apk` |
| iOS / iPadOS | alpha v0.1 (M1–M4) | [Releases](https://github.com/NTXetyee/comicly/releases/tag/ios-alpha-v0.1), or the AltStore source below |

Builds between releases are artifacts of the workflows
([Android](https://github.com/NTXetyee/comicly/actions/workflows/android.yml): `comicly-android-release-apks`,
[Windows](https://github.com/NTXetyee/comicly/actions/workflows/windows.yml): `comicly-windows-x64` / `-arm64`,
[iOS](https://github.com/NTXetyee/comicly/actions/workflows/ios.yml): `Comicly-ipa`).
They need a GitHub sign-in and are kept for 90 days.

Open a run, scroll down to **Artifacts** and click the one you need. GitHub downloads it as a zip, so
unzip it once first.

## Installing
**iPhone / iPad.** The .ipa is unsigned (decision 3), so it needs AltStore or SideStore, which re-sign it
with your Apple ID every 7 days.
1. Install AltStore (altstore.io) or SideStore (sidestore.io) and follow their setup.
2. In AltStore/SideStore: Sources → **+** → paste
   `https://github.com/NTXetyee/comicly/releases/download/altstore/source.json`, then install Comicly from that source.
   New versions show up there too.
3. Or without the source: download `Comicly.ipa` on the device, then My Apps → **+** → pick it.
4. The first time only: Settings → Privacy & Security → Developer Mode → on.

**Android 8+.** The APKs are signed with the Comicly key (CN=Comicly).
1. On the phone, open the release and download `comicly-arm64-v8a.apk` (nearly every phone and tablet), or
   `comicly-universal.apk` if that one won't install.
2. Open it and allow the browser or Files to install apps. If Play Protect doesn't know the app: **Install anyway**.
3. A new version installs over the old one and keeps the library. Only the very first builds (M0) and debug
   builds have another key and must be uninstalled first.

**Windows 10 1809+ / 11.**
- Zip: unzip `comicly-windows-x64` (or `-arm64` on Snapdragon PCs) anywhere and run `Comicly.exe`.
  SmartScreen warns because it's unsigned: **More info → Run anyway**.
- MSIX (installs like a store app, updates in place): unzip `comicly-windows-x64-msix` (or `-arm64-msix`),
  then right-click **Install-Comicly.ps1 → Run with PowerShell**. The first time it asks for administrator
  rights once to trust the Comicly test certificate (`Comicly.cer`, next to the script); after that each
  new build installs over the old one. Comicly then shows in the Start menu.

## A first round
Comicly ships with no sources (decision 21), so you bring your own.
1. Go through the welcome steps. In **Add sources**, add a list by URL (any Aidoku-compatible list) or install an
   `.aix` file you have.
2. Browse → install a source → open it. Check listings, search and filters.
3. Open a title, **Add to library**, then read: page turns, zoom, the four reading modes, the end of a chapter.
4. Download a few chapters, go offline, read them.
5. Settings › Tracking: connect a tracker, then read a chapter and look at the Sync center.
6. Settings › Upscaling: see what the device can do, switch it on, long-press a page → **Compare**.
7. Check dark, light and true black, large text, and the screen reader.

Not there yet: backups and import (M5).

## Feedback
Send it in chat, one item per message is fine. Open decisions live in [`docs/QUESTIONS.md`](../QUESTIONS.md).

Per-platform details: [`ios.md`](ios.md), [`android.md`](android.md), [`windows.md`](windows.md).
