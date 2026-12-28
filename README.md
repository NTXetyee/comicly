# Comicly

A native manga, manhwa, manhua and webtoon reader for iOS/iPadOS, Android and Windows, laid out
like Aidoku. Rust core (library, folders, sources, sync, downloads) with native UI per platform:
SwiftUI, Jetpack Compose and WinUI 3.

## Latest releases

| Platform | Version | Needs |
|---|---|---|
| **Windows** | [Beta v0.5.4](https://github.com/NTXetyee/comicly/releases/tag/windows-beta-v0.5.4) | Windows 10 (1809) or 11, x64 |
| **iPhone and iPad** | [Alpha v0.1](https://github.com/NTXetyee/comicly/releases/tag/ios-alpha-v0.1) | iOS or iPadOS 17, [AltStore](https://altstore.io) |
| **Android** | No release yet | |

- **Windows:** download the zip, unzip it anywhere and run `Comicly.exe`. The app isn't signed, so SmartScreen may warn:
  **More info → Run anyway**.
- **iPhone and iPad:** in AltStore, open **Sources**, tap **+** and paste
  `https://github.com/NTXetyee/comicly/releases/download/altstore/source.json`. New versions show up there too.

These are early test versions. Each release page says what's new and what to look out for; older versions are under
[all releases](https://github.com/NTXetyee/comicly/releases). Comicly comes with no sources: you add a source list yourself.

## For developers

- Design document: `design/` (`cd design && npm ci && npm run build`)
- Core API: `docs/core-api.md`
- Milestones: `docs/tasks/`, progress: `docs/status/`

License: GPL-3.0-only.
