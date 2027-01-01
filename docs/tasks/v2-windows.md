# v2 on Windows: the approved plans

Agreed with the owner on 2026-12-30, on branch `windows/v2`. Order of work: 1 to 5. Nothing goes to `main` or into a release without the owner's OK.
What isn't covered here: take the simplest choice that is easy to undo and write it under "Decided on the way".

1. **Crop borders.** A switch "Crop borders" in the reader's settings and in Settings › Reader, off at first. Cuts empty white or black margins, never
   into the drawing. Page files stay unchanged.
2. **Custom colors.** One row in Settings › Appearance: 8 ready accent colors plus one's own. Lime stays the standard. Light, Dark and True black stay.
3. **Your own files.** "Add files…" in the library, or dropping them on the window: CBZ, ZIP, PDF and picture EPUBs become titles. Comicly reads them
   where they are and never moves or deletes them. Text novels not yet.
4. **Sync between devices** through a folder the reader already syncs (OneDrive, Google Drive, Syncthing). New page Settings › Sync: pick a folder,
   done. Library, folders, sources, the page last read and removals; the newest change wins. Never sign-ins. A backup is made first. Tests only with
   made-up libraries.
5. **Turkish.** "Language" in Settings › Appearance: System, English, Türkçe. The whole Windows app. Read and approved by the owner on 2026-12-30.

6. **MangaBaka as the preferred tracker** (owner, 2026-12-30). One more choice next to AniList, MyAnimeList, Kitsu and MangaUpdates, in setup and in
   Settings › Tracking › Change. AniList stays the one picked at first.

7. **Tracker sign-in in the reader's own browser** (owner, 2026-12-30), where they are signed in already and have their password manager. AniList,
   MyAnimeList and MangaBaka. Kitsu and MangaUpdates have no sign-in page for apps, so they keep Comicly's password dialog.

8. **The language on every title** (owner, 2026-12-30): a small badge ("TR") on covers, and beside the second line in rows.

## Decided on the way
- **Language:** a source's language, or for a source with several the one all chapters of the title are in, else "Multi". Regional kinds count as one
  ("pt-BR" is PT). Own files show one only when they say it themselves. The full name shows on hover and is read by screen readers. No switch for it.
- **Sign-in:** the page inside the app is gone; there is one way. Windows knows `comicly:` links only while a sign-in waits, for that copy of Comicly.
  The link goes to the waiting app through a pipe only this Windows user can open. Bot checks of sources stay inside the app: the pass has to end up there.
- **MangaBaka:** only what differs is sent, so "considering" (Plan to Read here) and half chapters stay as they are there until the reader changes them.
  A list that ends early is an error, never "titles removed". When MangaBaka is busy, Comicly waits 10 seconds and tries again, twice.
- **Crop borders** leaves the long strip alone: its pictures are one drawing cut into pages of one width, and cutting each by itself would make them jump
  in size. The switch is hidden there. A side never loses more than a quarter; black only counts as a margin on both opposite sides.
- **Your own files:** files of one series become one title with a chapter each (from the name, or from ComicInfo.xml and the EPUB's own data). A moved file
  keeps its reading when it's added again. A title links to an entry that is already on the tracker's list, but none is added there because of a file's name.
  CBR (RAR) isn't read and says so. The title page has "Folder" where others have "Browser".
- **Turkish:** the English text stays in the code and is the key: `L.T("…")`, `L.F($"… {n} …")` in C#, `{l:T Text='…'}` in XAML (a backtick for an
  apostrophe). The Turkish is one table, `windows/Strings/tr.json`; a missing text shows in English and fails `LanguageTests`. The choice is this PC's own
  (`windows-ui.json`) and applies on restart, with a button for it. "System" follows the language of Windows, not its region. Dates and numbers follow
  the picked language. The reader is "sen". Terms to look at first: title = seri, tracker = takip servisi, upscaling = üst ölçekleme, Browse = Keşfet.
  Messages of the core are translated in the app (`"core"` in the table); what a source sends stays as it is. The setup program follows the language of Windows as well, without asking.
- **Sync:** a round runs after the start, about 20 seconds after a change, when a file arrives in the folder, every ten minutes and when the window closes.
  Whoever joins loses nothing: titles removed elsewhere earlier come back with that library, and folders of both sides are kept. Settings, upscaling
  choices and own files aren't shared. A title removed on another device isn't deleted from the tracker by this one. Before a round that takes away ten
  titles or more, a backup is written.
- **Accent colors:** text and buttons get readable shades of whatever was picked; Lime looks exactly as before.
