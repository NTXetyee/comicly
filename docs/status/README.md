# Comicly — first builds (M0)

All three platforms finished milestone M0 overnight and are merged into `main`. Every push to `main`
builds them again. Download from the newest green run on `main`. You must be signed in to GitHub,
because the repo is private. Artifacts are kept for 90 days.

| Platform | Latest builds (main) | Artifact | Verified run |
|---|---|---|---|
| iOS / iPadOS | [iOS workflow](https://github.com/NTXetyee/comicly/actions/workflows/ios.yml?query=branch%3Amain) | `Comicly-ipa` → `Comicly.ipa` | [49463317685](https://github.com/NTXetyee/comicly/actions/runs/49463317685) |
| Android | [Android workflow](https://github.com/NTXetyee/comicly/actions/workflows/android.yml?query=branch%3Amain) | `comicly-android-apks` → `comicly-universal.apk` (or arm64-v8a for most phones) | [49459662562](https://github.com/NTXetyee/comicly/actions/runs/49459662562) |
| Windows | [Windows workflow](https://github.com/NTXetyee/comicly/actions/workflows/windows.yml?query=branch%3Amain) | `comicly-windows-x64` / `comicly-windows-arm64` | [49464853691](https://github.com/NTXetyee/comicly/actions/runs/49464853691) (branch run) |

Open a run, scroll down to **Artifacts** and click the one you need. GitHub downloads it as a zip, so
unzip it once first.

## Installing
**iPhone / iPad.** The .ipa is unsigned, so it needs AltStore or SideStore, which re-sign it with your
Apple ID. A free account means re-signing every 7 days.
1. Install AltStore (altstore.io) or SideStore (sidestore.io) and follow their setup.
2. Get `Comicly.ipa` onto the device (AirDrop, Files or iCloud Drive).
3. In AltStore/SideStore, go to My Apps → **+** → pick `Comicly.ipa`.
4. iOS 16+: Settings → Privacy & Security → Developer Mode → on (only the first time).

**Android.** The APK is debug-signed (see question 4 below).
1. Copy `comicly-universal.apk` to the phone and open it.
2. Allow "Install unknown apps" for your file manager or browser when asked.
3. A later release-signed build will need an uninstall first. Data is empty in M0 anyway.

**Windows 10 1809+ / 11.**
1. Unzip `comicly-windows-x64` (or `-arm64` on Snapdragon PCs) anywhere, for example `C:\Apps\Comicly`.
2. Run `Comicly.exe`. SmartScreen will warn because the app is unsigned: **More info → Run anyway**.
3. Nothing gets installed. Delete the folder to remove it.

## What M0 does (and doesn't) do
- Navigation for phone, tablet and desktop sizes. Library, Browse, History and Search are empty states,
  because sources arrive in M1.
- Library folders come from the core: the 6 tracker-status folders, plus custom folders you create, rename,
  delete and reorder in Settings › Library.
- Themes: System, Light or Dark, plus true black. Lime accent.
- Every Appearance and Library setting is saved in the shared Rust core, which is the same on every platform.
- About shows the app and core versions.
- **Not yet:** sources, reader, trackers, downloads, upscaling and backup import (M1–M5).

## Please check while testing
- Does each screen match the design doc (L1/L12, T1, T2, T3, T12, L6)? Note anything that looks off.
- Dark, light and true black; large text; VoiceOver, TalkBack and Narrator.
- Android: drag-to-reorder folders has only been verified in CI screenshots.
- Windows: layout polish is still in progress (`windows/m0-polish`).

## Decisions waiting for you
See [`docs/QUESTIONS.md`](../QUESTIONS.md). The ones that matter soon:
1. **#3 iOS signing:** a paid Apple developer account would remove the 7-day re-signing.
2. **#4 Android keystore:** may I generate a release key and keep it as a repo secret?
3. **#5 Windows:** unpackaged zip only, or also an MSIX with a self-signed cert?
4. **#2 Donations:** which platform?

All the others are UI judgement calls the sessions made. Each has a sensible default already in place.

Per-platform details: [`ios.md`](ios.md), [`android.md`](android.md), [`windows.md`](windows.md).
