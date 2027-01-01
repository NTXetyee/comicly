# Comicly — instructions for every session

Comicly is a native manga/manhwa/manhua/webtoon reader for iOS + iPadOS, Android and Windows,
modelled on Aidoku's layout. The full spec is the design document in `design/` (build it with
`cd design && npm ci && npm run build`, or read the sources in `design/src/doc/` and
`design/src/screens/`). Screen IDs (O1, L4, M6, R3, T7 …) refer to that document.

> **Since 2026-12-15: one local session at a time, starting with Windows. Read `docs/HANDOFF.md` first.**
> That session may edit any folder. The ownership table below still describes the boundaries: core
> changes get their own commits, a version bump and a `docs/core-api.md` changelog entry; platform
> code never re-implements core behaviour.

## Who owns what
| Path | Owner | Notes |
|---|---|---|
| `core/` | orchestrator session | Rust core + UniFFI. Platform sessions never edit it; ask for API changes in `docs/CORE_REQUESTS.md`. |
| `ios/` | iOS session | Swift 6, SwiftUI, iOS 17+, iPhone + iPad. |
| `android/` | Android session | Kotlin, Jetpack Compose, Material 3, API 26+, phone + tablet. |
| `windows/` | Windows session | C#, WinUI 3, Windows App SDK, x64 + ARM64. |
| `design/`, `docs/`, `.github/workflows/core.yml` | orchestrator | Platform sessions own their own workflow file. |

## Rules
- Work on your own branch (`ios/<topic>`, `android/<topic>`, `windows/<topic>`). Push often. Never push to `main`; the orchestrator merges.
- Shared behaviour (sync rules, folders, settings, sources, downloads, upscaling scheduling) lives in the core. UI code must not re-implement it. If the core lacks something, add a request to `docs/CORE_REQUESTS.md` and use a clearly marked stub meanwhile.
- Follow the platform's own conventions (chapters 8–10 of the design doc). Same structure everywhere, each platform's own style.
- Theme: dark-first, accent Lime `#9FC131`, text on lime `#11170A`, accent text on light `#4E6B07` (iOS) / `#4C6700` (Android, Windows). Light and true-black modes. Never hard-code colors in views; use theme tokens.
- No telemetry, no analytics, no accounts. Tracker tokens only in Keychain / Keystore / PasswordVault.
- Every screen: dark, light, true black; large text; screen-reader labels.
- Keep your workflow green. A milestone item is done when it builds in CI and matches its mockup.
- Write progress in `docs/status/<platform>.md` (what's done, what's next, blockers) at the end of each work block.
- Questions for the owner go in `docs/QUESTIONS.md` — don't block on them; pick a sensible default, note it, move on.
- Commit messages: imperative, short subject, body explaining why.
- **Disk:** core builds leave old copies in `core/target`, about 600 MB with every version. After core work, run
  `core/scripts/clean-stale.ps1`. When a worktree's branch is finished and its changes are committed and pushed, remove it with
  `git worktree remove <path>`, never `--force`. Tell the owner if `core/target` is over 15 GB.

## UI work: how it is done
These rules come from the owner's feedback rounds (W1–W37, W5.x, W6.x). For UI work they replace the
design doc's "definition of done"; a green CI run and a matching mockup are not enough.

### Before building
- Write the flow first, in a few lines: what the user is trying to do, the clicks it takes, what the
  screen leaves out, and which existing app it behaves like. Wait for the owner's OK on anything new
  (a screen, a dialog, a setting, a new control). Fixes to logged feedback need no OK.
- The mockups show layout, not behaviour. Where behaviour isn't written down, follow the rules below
  and the platform's own apps (File Explorer, Settings, a music player's track list), not a guess.
- **Look for quality-of-life improvements as part of the task,** also when the request doesn't mention them.
  Go through the flow as someone who reads every day and ask what would save a step, remember a choice,
  prevent a mistake or answer "what now?". For example: search on a long list, "New folder…" inside the
  dialog that needs a folder, another cover when a source has none.
  - Build it without asking when it adds no new screen, dialog, setting or control and stays within the
    screen or flow you are working on. This also holds while items from the last round are Not checked:
    such an improvement doesn't count as a new feature, but it goes on the Checked / Not checked list too.
  - Suggest anything else to the owner, best first and at most three, each with what it saves the reader.
    The rules below limit what gets built without an OK. They are no reason to keep an idea to yourself.

### Interaction rules
- **One way to do each thing.** No two controls that open the same pane or run the same action.
- **No button for what a standard gesture already does** (double click or Enter opens, Esc cancels,
  a click outside ends a selection).
- **Remove before adding.** When something is confusing, first try taking a control, a label, an icon
  or a step away. Don't answer a problem with a new button, banner, dialog or setting.
- **No new setting or confirmation dialog without the owner's OK.** Confirm only what can't be undone.
- **Menus and action bars show only what applies** to the clicked item or the selection. Never both
  halves of a pair (Download / Delete download, Mark read / Mark unread) unless both apply.
- **Esc always backs out one step:** closes the menu, dialog or pane, then clears the selection, then
  goes back. It never reaches the page behind an open dialog.
- **A click on empty space ends a selection** and closes light-dismiss panes.
- **A button that opens a pane closes it when pressed again.**
- **Standard selection:** click, Ctrl+click, Shift+click, Ctrl+A; one highlight block.
- **Mouse first on Windows.** Everything reachable with a mouse alone: the wheel scrolls anything that
  overflows (sideways rows too), right-click gives the item's menu, nothing needs Shift+wheel or a
  hidden scroll bar.
- **No placeholder UI.** Nothing that leads to "Coming soon". If it doesn't work yet, it isn't shown.
- **Results stay visible.** After an action the screen shows the new state where the user is looking
  (the added list in the list, the installed source under Installed). No message that flashes and goes.
- **The page never contradicts itself** and never moves under the pointer: counts, sections and states
  update together; layout doesn't jump on click.
- **Disabled looks disabled** (less prominent than enabled) and says why on hover.
- **Dense lists stay dense.** No decorative icons on rows; long tag lists and descriptions are clamped
  with one expander.
- **No animation unless it explains a change.** Selection indicators jump; scrolling and zoom answer at once.
- **Copy says what happened in the user's words.** No parser errors, milestone names or internals.

### Fixing feedback
- Reproduce the problem in the running app before changing code. If it can't be reproduced, say so and
  ask for a recording; don't ship a guess as a fix.
- One report is a pattern. Look for the same problem on every other screen and fix those in the same
  round; list where you looked.

### Definition of done (UI)
- The session launched the build and used the change with mouse and keyboard, as a user would: the main
  path, cancel and Esc, click outside, empty and error states, normal and maximized window, dark and light.
- Then a walk through the screens around it, looking for anything inconvenient, and fixing or logging it.
- The report names the quality-of-life improvements that were built and the ones suggested, or says that
  none were found.
- Report each item as **Checked** (seen working in the app) or **Not checked** (built only, with the
  reason). Never "fixed" or "done" for something that wasn't run.
- **Test builds always go to the same folder** (`C:\comicly-test\`, overwriting the last build), so the
  exe path never changes and approvals given for it once keep holding. No new folder per build.
- Drive the app through `windows/UITests` (UI Automation, screenshots) where that reaches; use
  computer use for what it can't (how things look and feel, drag, hover, wheel).
- **Windows UI is not built in sessions that can't run the app.** Cloud sessions do core work
  (`cargo test`, clippy) and docs; UI changes wait for a session on a Windows machine.
- No new feature while items from the last round are Not checked. Small quality-of-life improvements that
  need no OK (see "Before building") are exempt.

## Core bindings
`core/` exports a UniFFI interface (uniffi 0.32.2, pinned for uniffi-bindgen-cs v0.12.1).
See `docs/core-api.md` for the current surface and how each platform builds and links it.
