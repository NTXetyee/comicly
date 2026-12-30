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
5. **Turkish.** "Language" in Settings › Appearance: System, English, Türkçe. The whole Windows app; the owner reads it over before a release.

## Decided on the way
