<p align="center">
  <img src="windows/Comicly/Assets/AppLogo.png" width="96" alt="Comicly logo">
</p>

<h1 align="center">Comicly</h1>

<p align="center">
  <b>A real app for reading manga, manhwa and webtoons, on Windows, Android, iPhone and iPad.</b><br>
  Smooth scrolling, sharper pages with built-in upscaling, and your tracker kept up to date.<br>
  Free and open source. No Comicly account, no ads, no telemetry.
</p>

<p align="center">
  <a href="https://github.com/NTXetyee/comicly/releases/tag/windows-v2.1.1"><b>Download for Windows</b></a>
  · <a href="https://ntxetyee.github.io/comicly/">Website</a>
  · <a href="https://github.com/NTXetyee/comicly/releases/tag/android-v1.9"><b>Download for Android</b></a>
  · <a href="#iphone-ipad-and-android">iPhone and iPad (new, please test)</a>
  · <a href="https://github.com/NTXetyee/comicly/issues">Report a problem</a>
</p>

![The library in Comicly, with comic covers in a grid](docs/images/library-dark.webp)

**Long strips scroll smoothly.**

![Scrolling through a comic in the reader](docs/images/scroll.webp)

**Upscaling, close up:** the same panel before and after.

![The same panel, original and upscaled](docs/images/upscaling.webp)

<details>
<summary>Light theme</summary>

![The library in the light theme](docs/images/library-light.webp)

</details>

<sub>Comic in the pictures: [Pepper&Carrot](https://www.peppercarrot.com) by David Revoy, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
Pages are shown inside the app; one panel is cropped and upscaled.</sub>

## What it does

- **Reads the way the comic was made:** right to left, left to right, vertical or one long strip.
- **Makes soft pages sharper.** Optional upscaling runs on your own PC, phone or tablet, with Anime4K or animevideov3. Nothing is uploaded.
- **Opens your own files:** CBZ, ZIP, PDF and picture EPUBs. On Windows, drop them on the window and they stay where they are; on Android, iPhone and iPad, Comicly keeps a copy.
- **Keeps your tracker up to date:** AniList, MyAnimeList, Kitsu, MangaUpdates or MangaBaka. Your lists come in, the chapters you read go out.
- **Brings your library along:** open a backup from Mihon, Tachiyomi, Aidoku or Paperback.
- **Reads offline:** download chapters, or export them as CBZ.
- **Looks how you like:** light, dark or true black, with your own accent color. In English and Turkish.
- **Syncs between your devices.** On Windows, sign in with Google and it's done; Comicly sees only its own files in your Drive. Or use a folder you already sync, such as OneDrive or iCloud Drive. Off until you turn it on.
- **Updates itself on Windows:** one click when a new version is out.

**Comicly comes with no content and no sources.** Read your own files, or add a source list yourself.

## Install on Windows

For Windows 10 (1809) or 11, x64. Windows 10 hasn't been tested yet.

1. Download the setup file from [Comicly v2.1.1](https://github.com/NTXetyee/comicly/releases/tag/windows-v2.1.1).
2. Open it and click **Install**.

**Windows may show a blue "Windows protected your PC" warning.** Comicly isn't signed yet, because signing certificates cost money.
If you downloaded it from this page, click **More info → Run anyway**. The code is all here, and the release page lists each file's SHA-256.

Rather not install? Take the zip from the same page, unzip it anywhere and run `Comicly.exe`.

## iPhone, iPad and Android

Both have nearly everything the Windows app has. The iPhone and iPad app was only tried on simulators so far, so [tell us](https://github.com/NTXetyee/comicly/issues) what feels wrong on a real one.

| | Version | Needs |
|---|---|---|
| **iPhone and iPad** | [v1.9](https://github.com/NTXetyee/comicly/releases/tag/ios-v1.9) | iOS or iPadOS 17, [AltStore](https://altstore.io) |
| **Android** | [v1.9](https://github.com/NTXetyee/comicly/releases/tag/android-v1.9) | Android 8 or newer |

- **iPhone and iPad:** in AltStore, open **Sources**, tap **+** and paste
  `https://github.com/NTXetyee/comicly/releases/download/altstore/source.json`. New versions show up there too.
- **Android:** download `comicly-arm64-v8a.apk` on the phone or tablet and open it. If it won't install, take `comicly-universal.apk`.

## Found a problem or have an idea?

[Open an issue](https://github.com/NTXetyee/comicly/issues). Say what you did, what happened and which version you have (Settings › About).

## For developers

One Rust core (library, sources, sync, downloads) with a native app on each platform: WinUI 3, SwiftUI and Jetpack Compose.
The layout is modelled on [Aidoku](https://github.com/Aidoku/Aidoku).

- Design document: `design/` (`cd design && npm ci && npm run build`)
- Core API: `docs/core-api.md`
- Roadmap: `docs/ROADMAP.md`
- Milestones: `docs/tasks/`, progress: `docs/status/`

License: GPL-3.0-only.
