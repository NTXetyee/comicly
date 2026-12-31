# Comicly

A native manga, manhwa, manhua and webtoon reader for iOS/iPadOS, Android and Windows, laid out
like Aidoku. Rust core (library, folders, sources, sync, downloads) with native UI per platform:
SwiftUI, Jetpack Compose and WinUI 3.

## Latest releases

| Platform | Version | Needs |
|---|---|---|
| **Windows** | [v2.0](https://github.com/NTXetyee/comicly/releases/tag/windows-v2.0) | Windows 10 (1809) or 11, x64 |
| **iPhone and iPad** | [Alpha v0.1](https://github.com/NTXetyee/comicly/releases/tag/ios-alpha-v0.1) | iOS or iPadOS 17, [AltStore](https://altstore.io) |
| **Android** | [Alpha v0.2](https://github.com/NTXetyee/comicly/releases/tag/android-alpha-v0.2) | Android 8 or newer |

- **Windows:** download the setup file, open it and click **Install**. The app isn't signed, so SmartScreen may warn:
  **More info → Run anyway**. Rather not install? Take the zip, unzip it anywhere and run `Comicly.exe`.
- **iPhone and iPad:** in AltStore, open **Sources**, tap **+** and paste
  `https://github.com/NTXetyee/comicly/releases/download/altstore/source.json`. New versions show up there too.
- **Android:** download `comicly-arm64-v8a.apk` on the phone or tablet and open it. If it won't install, take
  `comicly-universal.apk`.

The iPhone, iPad and Android apps are early test versions. Each release page says what's new and what to look out for; older versions are under
[all releases](https://github.com/NTXetyee/comicly/releases). Comicly comes with no sources: you add a source list yourself.

## For developers

- Design document: `design/` (`cd design && npm ci && npm run build`)
- Core API: `docs/core-api.md`
- Milestones: `docs/tasks/`, progress: `docs/status/`

License: GPL-3.0-only.
