# Roadmap

Agreed with the owner on 2026-12-29. Order matters inside each version.

## v1.0 (Windows)
Released 2026-12-29.

## v1.1: scrolling never pays for upscaling (first, owner)
Released 2026-12-29 with animevideov3 fixed; the rest below is for a later v1.x.

The original page shows at once, upscaling works in the background, and the sharper page replaces it when it's ready. Scrolling must not lose a
frame to it, also when one graphics card does both.
- **There already:** upscaling is a process of its own with low processor priority; the strip draws on its own thread with high priority.
- **Missing:** the graphics card itself knows no such order. Measured on one card (Radeon 780M, 60 Hz, scrolling with pauses): animevideov3 costs 20
  of 881 refreshes, never two in a row; Anime4K 1 of 563 without pauses; no upscaling 0 of 532.
- **Done (2026-12-29):** animevideov3 runs on the card's queue for calculations: 978 missed refreshes became 0 on the Radeon 780M. Graphics priorities
  and smaller pieces of work brought nothing. Details: `docs/status/windows.md`.
- **Checked by the owner** in the real reader: smooth at any speed.
- **Left:** 60 Hz with the Radeon driving the screen, Intel graphics, and Anime4K (about 1 % missed while it works without a break; needs Direct3D 12 for that queue).
- **Done when** a scroll with upscaling misses no more than one without it, on one card, at 60 Hz and at 165 Hz, with both models.

## v1.x: an installer (owner, 2026-12-29)
Built and tested on 2026-12-29 (`windows/installer/`, details in `docs/status/windows.md`); released with v1.2. The owner agreed to: one page
without choices, a Start menu entry besides the desktop shortcut, and an uninstaller that asks once, unticked, about the library.

One setup file that puts Comicly in Program Files, makes one desktop shortcut and lists it under Windows' installed apps. Uninstalling there leaves
nothing behind.
- **Outside the program folder** Comicly keeps: its data in `%LOCALAPPDATA%\Comicly` (library, cache, browser profile), tracker sign-ins in Credential
  Manager, automatic backups in `Documents\Comicly\Backups`, and downloads, also in a folder the reader picked. The uninstaller has to know all of them.
- **To decide with the owner** (flow first): the uninstaller asks once whether the library, sign-ins and downloads go too; backups in Documents stay unless
  chosen; an update keeps everything; whether there is a Start menu entry as well.
- **Moving over:** someone coming from the zip keeps their library, since the data folder is the same. The zip stays for those who want it.
- **Good to know:** Program Files needs an administrator's OK at setup and at each update. Without code signing SmartScreen still warns.
- **Done when** install, update, repair and uninstall are tested on a clean Windows, with a list of files, registry entries and sign-ins before and after.

## Later v1.x
Bugs found in v1.0; real Aidoku and Paperback backups. Updates: see v2.x.

## v2: one library on all your devices
Released for Windows as v2.0 on 2026-12-31: 2 to 5 and 7, and MangaBaka as the preferred tracker. Still open: 1 and 6.
1. **The phone and tablet apps at Windows level** (core 0.26 or newer, backups and import, JavaScript sources), tested on real devices.
2. **Sync between devices** through a folder the user already syncs; no account, no server. Library, folders, sources, the page last read, and removals.
3. **Your own files:** CBZ, PDF, EPUB.
4. **Custom colors and themes.**
5. **Turkish:** the app in Turkish, and Turkish sources checked and improved.
6. **Marvel and DC:** check whether sources for Western comics work, and what the reader needs for them.
7. **Crop borders automatically** (owner, 2026-12-29), as Aidoku does: the empty margins around a page are cut off, so the picture fills more of the
   screen. In the core, for all platforms; the setting needs a flow first. Watch out for: pages whose art runs into the margin, the long strip (cuts
   must not make pages jump), two pages side by side, and upscaling (crop first, so margins cost no time).

Results per source stay out of this repo (private lab repo).

## v2.x: found in v2.0
Built on branch `windows/v2.1` from 2026-12-31 (core 0.30.0); what was tried and what wasn't is in `docs/status/windows.md`. Android still has to follow.
1. **"Mark as completed" on an ongoing series** (owner, 2026-12-31, "not a bug but not practical"). A series the source calls Ongoing, with every
   chapter so far read, shows the button, as big and bright as Continue. Being up to date isn't being finished: don't offer it while the series is
   ongoing (`TitleViewModel.Offers`: the rule "everything is read" doesn't look at the status). Completed stays reachable through the folders and the
   tracking sheet. Where the button does belong, it should stand back behind Continue.
2. **Crop borders on by default** (owner, 2026-12-31), Windows and Android. It shipped in v2.0 switched off. The default is in the core (`AppSettings`,
   both the `uniffi` default and `Default`). That alone doesn't reach people who have v2.0: `set_settings` writes every setting, so "off" is stored as soon
   as any setting was changed. Plan: store it under a new key and ignore `reader_crop_borders`, so everyone starts with it on, no migration is needed,
   and a later "off" stays off. Who turned it off on purpose in v2.0 has to do so once more. The long strip stays as it is.
3. **Comicly updates itself** (owner, 2026-12-31): it checks GitHub for a new version and installs it. Replaces "a note when a new version is out" from
   v1.x. The owner agreed to this flow on 2026-12-31; build it when they say so:
   - Looks at the latest published release on GitHub soon after the start, at most once a day. Nothing about the reader is sent. Offline: says nothing.
   - A new version is downloaded in the background. Then one quiet line in the sidebar: "Update to v2.2". No dialog, never while reading.
   - One click: an automatic backup, Windows asks for permission (Program Files), Comicly closes, installs, and opens again where the reader was. Not
     clicked: it stays there. It never installs or restarts by itself.
   - Settings > About shows the version, "up to date" or the update, and what's new.
   - One new setting: "Check for updates" (on).
   - Safety: only from this repo's releases over HTTPS, and only if the file matches the SHA-256 GitHub gives for it; downloaded where other programs of
     the reader can't swap it before it runs. Stronger once releases are signed (see SmartScreen).
   - The zip copy can't use the installer: it shows the line too, but opens the release page.
   - The setup needs a silent update that reopens Comicly. Drafts and Android or iOS releases in the same repo must never count as a Windows version.
   - v2.0 can't do this yet, so the version that brings it is installed by hand once.
   - Android: the same check, then Android's own install question. Planned in its own session.
4. **Sync through Google Drive without its app** (owner, 2026-12-31: "we need another way" than installing Google Drive for desktop). The owner
   agreed on 2026-12-31 ("people sign in with drive and the app handles the rest without extra install"):
   - Settings > Sync: "Sign in with Google", in the reader's own browser like the trackers. Signed in is all it takes; the same on the phone.
   - Comicly may see only its own files there (scope `drive.file` or `drive.appdata`), never the rest of the Drive. The sign-in stays in Credential
     Manager / Keystore, never in backups or the sync files.
   - What is shared, and "the newest change wins", stay as they are. Each device already writes only its own file, so the core uploads that one and
     downloads the others'. "Pick a folder" stays for OneDrive and Syncthing.
   - Google's rules (read 2026-12-31): both scopes are non-sensitive, so no verification is required; without brand verification the consent page
     doesn't show Comicly's name and logo. In "Testing" sign-ins end after 7 days, so the project has to be "In production". Desktop apps use a
     127.0.0.1 address with PKCE, not `comicly:` links. A sign-in unused for six months ends: ask again, lose nothing.
   - To find out first: whether the Windows and Android clients of one Google project see the same files (Google's pages don't say).
   - The owner creates the Google Cloud project and its client IDs. Its contact address is visible to users: better not a private one.

## Later
Reading stats, macOS, Linux, web, light novels, dictionary and text recognition.
