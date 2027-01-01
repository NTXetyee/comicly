title: Comicly: free manga, manhwa and webtoon reader for Windows
description: Comicly is a free, open source Windows app for reading manga, manhwa and webtoons. It opens CBZ, ZIP, PDF and EPUB files, upscales pages on your PC and syncs with AniList and MyAnimeList.
path:
lang: en
---
## Comicly in short

Comicly is a free and open source comic reader for Windows 10 and 11. It reads manga, manhwa, manhua and webtoons, opens CBZ, ZIP, PDF and picture EPUB files, sharpens low-resolution pages with upscaling that runs on your own PC, and keeps AniList, MyAnimeList, Kitsu, MangaUpdates or MangaBaka up to date.

| | |
|---|---|
| Price | Free. No ads, no paid version |
| Works on | Windows 10 (1809) and 11, x64. Not yet tested on Windows 10 |
| Also on | Android; iPhone and iPad as an early test version |
| Latest version | 2.0 for Windows, 31 December 2026 |
| Opens | CBZ, ZIP, PDF, picture EPUB |
| Reading modes | Right to left, left to right, vertical, long strip |
| Upscaling | Anime4K and animevideov3, on your PC |
| Trackers | AniList, MyAnimeList, Kitsu, MangaUpdates, MangaBaka |
| Imports backups from | Mihon, Tachiyomi, Aidoku, Paperback |
| Languages | English, Turkish |
| Account | None needed |
| Telemetry | None |
| License | GPL-3.0 |
| Source code | [github.com/NTXetyee/comicly](https://github.com/NTXetyee/comicly) |

## What it does

- **Reads the way the comic was made.** Manga right to left, webtoons as one long strip that scrolls smoothly.
- **Makes soft pages sharper.** Upscaling is optional and runs on your graphics card. No page leaves your PC.
- **Opens your own files.** Drop them on the window. They stay where they are, and nothing is moved or deleted.
- **Keeps your list up to date.** Your tracker's lists come in, and the chapters you read go out.
- **Reads offline.** Download chapters, or export them as CBZ.
- **Fits Windows.** A native WinUI 3 app in light, dark or true black, with the accent color you pick.

## What it doesn't do

- It comes with no comics and no sources. You open your own files or add a source list yourself.
- It doesn't open CBR, RAR or 7Z files, or text novels.
- It isn't on Mac or Linux.
- Syncing a library between two Windows PCs is new in 2.0 and has not been tested much yet.

## Install

1. Download the setup file from the [Comicly 2.0 release page](https://github.com/NTXetyee/comicly/releases/tag/windows-v2.0).
2. Open it and choose **Install**.
3. If Windows says it protected your PC, choose **More info**, then **Run anyway**. The warning appears because the app isn't signed yet.

There is also a zip that runs without installing. For phones and tablets, see the [project page](https://github.com/NTXetyee/comicly#iphone-ipad-and-android).

## Questions

### Is Comicly free?

Yes. It is free, has no ads and is open source under GPL-3.0.

### Is Comicly safe?

The setup file isn't signed, so Windows shows a warning. The full source code is public, and GitHub lists a SHA-256 checksum for each download. Comicly has no telemetry. It connects only to services you use, such as your tracker and the sources you add, and, from version 2.1, to GitHub once a day to look for updates, which you can turn off. The [privacy policy](privacy/) lists what each one gets.

### Can I use my Mihon or Tachiyomi library on Windows?

Mihon is an Android app. Comicly can open a Mihon or Tachiyomi backup on Windows and bring the library in. Titles arrive without a source, and Comicly then helps you find one for each.

### Does upscaling need a strong graphics card?

No, but speed depends on it. Comicly measures your PC and tells you if upscaling will be slow. It uses the graphics card first, then an NPU, then the processor.

### Is this the same as comicly.app?

No. comicly.app is a separate AI comic generator. This Comicly is an open source comic reader and the two are not related.

### Which comic reader should I use on Windows?

It depends on your files and habits. See [manga readers for Windows compared](manga-reader-for-windows/), which also says when another app is the better choice.
