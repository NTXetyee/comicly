# Windows — status

Branches `windows/m0` (merged to main), `windows/m0-polish` · workflow `.github/workflows/windows.yml` (windows-latest = Windows Server 2025, VS 2026).

## Stack
- C# / .NET 10 (LTS), WinUI 3, **Windows App SDK 2.7.2**, CommunityToolkit.Mvvm 8.4.2,
  CommunityToolkit.WinUI SettingsControls + Segmented 8.3.
- Unpackaged, self-contained (`WindowsPackageType=None`, `WindowsAppSDKSelfContained=true`,
  `SelfContained=true`). Minimum Windows 10 1809. x64 + ARM64.
- Projects:
  - `windows/Core` — generated C# bindings (`Comicly.Core`, public since core 0.1.1) + `runtimes/win-<arch>/native/comicly_core.dll`, both produced in CI by `core/scripts/build-windows.ps1` (gitignored).
  - `windows/ViewModels` — UI-free view models and `CoreHost` (all core calls via `Task.Run`, events re-posted to the UI thread). Plain `net10.0`, so it builds and tests on Linux too.
  - `windows/Comicly` — the WinUI app.
  - `windows/Tests` — xunit v3 view-model tests against the real core (in-memory + on-disk), run on a single-threaded "UI" context.
  - `windows/UITests` — FlaUI smoke test that drives the published exe.

## M0 — done
- **Shell (2.2 / ch. 10):** title bar (`TitleBar` control) with app icon, “Comicly” and the search box (Ctrl+K); `NavigationView` `PaneDisplayMode=Auto` (expanded ≥ 1008, compact ≥ 641, minimal below — hamburger and a search button move into the title bar). Library, Updates, Downloads, Browse, History, Search; Settings in the footer. Ctrl+1…5 = Library, Browse, History, Search, Settings; Alt+← / title-bar back.
- **Folders** under Library from `core.folders()`: “All” (count from `library_count()`, hidden when Settings › Library turns it off), the 6 tracker folders, custom folders. Refresh on `FoldersChanged` / `LibraryChanged`.
- **L12** empty library (Connect a tracker → Coming in M3, Browse sources → Browse, Import a backup → Coming in M5); L1 grid ready for when `library()` returns titles. Empty states for Updates, Downloads, Browse (Add a source list → Coming in M1), History, Search (S2 start: query box + All/Library scope).
- **Theme:** lime tokens from 6.1/6.2 in `App.xaml` (accent fills #9FC131 with #11170A text, accent text #B4D454 dark / #4C6700 light, tinted neutrals), dark / light / true black, high-contrast falls back to system colors. Mica on Windows 11, solid fill on Windows 10; true black turns Mica off. Re-themes live on `SettingsChanged`. No literal colors in views.
- **T1** Settings root with every row (preferred-tracker card, Incognito switch — stored in core, General / Sync & data / Other); unbuilt rows open “Coming in M<n>”.
- **T2** Appearance: theme (System / Light / Dark), true black, accent (Lime; custom = later), covers per row (core `grid_columns_landscape`, 2–10), cover title.
- **T3** Library: create / rename / delete / reorder custom folders (core errors shown in the dialog or an InfoBar), default folder for new titles, show “All”, badges, click on cover, resume button and all five refresh options (core 0.1.2) — every row reads/writes `core.settings()`.
- **Library grid** splits each row into `grid_columns_landscape` covers (2–10, Settings › Appearance › Covers per row) and re-lays out live.
- **T12** About: version 0.1.0 (1), core version, GPL-3.0, placeholder icon, links and credits.
- **App icon:** placeholder lime squircle with a dark “C” and spark (`Assets/Comicly.ico`, `AppLogo.png`).
- **Accessibility:** `AutomationProperties.Name`/`AutomationId` on navigation items, folders, cards and controls; heading levels on page titles and sections; text uses the WinUI type ramp (text scaling respected, no fixed text heights).
- **Tests:** 21 view-model tests (folders, events, settings round-trips and field preservation, folder CRUD/reorder, errors, settings catalog, About). CI gate: UIA smoke test (launch → Settings → Library). A non-blocking screenshot tour (every destination, Ctrl+3, T1 → T12, Coming soon, T3 create folder, T2 light / dark + true black, compact 600 × 900) passes and its screenshots — uploaded as `ui-screenshots` and printed as base64 in the log — were checked against the L12/T1/T2/T3/T12 mockups in light, dark and true black, desktop and compact.
- **Artifacts:** `comicly-windows-x64` and `comicly-windows-arm64` (zip of the self-contained publish folder; unzip and run `Comicly.exe`), uploaded before the UI tests. First green run: https://github.com/NTXetyee/comicly/actions/runs/49464853691

## M1 Phase A (branch `windows/m1-a`)
- **F1:** invoking the destination that is already shown pops its sub-pages back to the root (e.g. Settings › About → Settings); at the root it scrolls the page to the top. Works for folders under Library too.
- **F2:** compact page headers: titles and Settings breadcrumbs use the 20 epx Subtitle style with less top margin.
- **#2:** Donate hidden (Settings root and About).
- **#13:** nothing on Windows is shown disabled for being platform-specific; the portrait-columns setting was never shown (Windows uses `grid_columns_landscape`). Rows that are simply not built yet still open “Coming in M<n>”.
- **Onboarding shell:** first launch shows O1 Welcome (Get started · Import a backup → “arrives in M5” · Skip setup) then O4 Sources (Continue · Later), with step dots and Back. The flow is a list of pending steps from `IOnboardingStore`, so M3/M4 steps slot in and existing users only see new ones. **Stubs until core 0.2.0:** `InMemoryOnboardingStore` (onboarding shows on every launch) and O4's source list is a marked preview with Install disabled.
- **#5:** CI builds an unsigned MSIX per architecture (`comicly-windows-x64-msix`, `comicly-windows-arm64-msix`) next to the zips.
- Elements built in code now take their colors from ThemeResource styles, so they follow the chosen theme even when it differs from the system theme.

### Installing the MSIX
The package's publisher is `CN=Comicly`; sign it with a certificate that has exactly that subject. Once, in an elevated PowerShell:
```
$cert = New-SelfSignedCertificate -Type Custom -Subject "CN=Comicly" -KeyUsage DigitalSignature `
  -FriendlyName "Comicly test signing" -CertStoreLocation Cert:\CurrentUser\My `
  -TextExtension @("2.5.29.37={text}1.3.6.1.5.5.7.3.3", "2.5.29.19={text}")
Export-Certificate -Cert $cert -FilePath Comicly.cer
Import-Certificate -FilePath Comicly.cer -CertStoreLocation Cert:\LocalMachine\TrustedPeople
```
Then for each build: `signtool sign /fd SHA256 /a /n Comicly Comicly_*.msix` (signtool ships with the Windows SDK) and double-click the .msix.

## M1 Phase B (branch `windows/m1-b`, core 0.2.2)
- **Onboarding** progress comes from the core (`onboarding_state` / `complete_onboarding_step`). O4 (owner decision 21: no sources, no links) offers “Add a list by URL” and “Install a source file” (.aix via the file picker → `install_source_package`), plus Later.
- **Settings › Source Lists (T9):** empty state explaining lists; add by URL (Enter or Add), refresh, remove (asks first); per-list errors show as a warning icon.
- **Browse (B1):** “Install a source file” and “Source lists” in the command bar; installed sources (preferred first) with Update, Make preferred and Uninstall (asks first); “Available from your source lists” with Install. Lists that were never fetched are fetched once per launch.
- **Source page (B2/B3):** listings as toggle buttons, search box, a Filters flyout with every Aidoku filter kind (text, sort with ascending, check / three-state include-exclude, select, multi-select, note, range), infinite scroll.
- **Search (S1/S2):** “In your library” first, then each installed source (preferred first) filling in as it answers; `global_search_streaming` runs on a background thread. All / Library scope.
- **Title page (M1/M2/M9):** cover, title, authors, status, description (More/Less), tags, chapters; Add to library goes straight to the default folder when set, otherwise a folder picker; In library ▾ → Edit folders, Remove (asks first); Open in browser. Opening a title records it in History. Clicking a chapter says reading arrives in M2.
- **Library (L1/L2):** real covers (loaded with `image_request` headers, cached in memory), unread/downloaded badges and cover title from settings, grid or list (Display menu, saved in the core as `library_list_view`), click opens the title.
- **History (H1):** by day, newest first; remove one, clear all (asks first); incognito notice (the core records nothing).
- **Advanced:** hidden Developer section — click the version in About five times — with the “Demo sources” switch (restart). UI tests set `COMICLY_DEMO_SOURCES=1`.
- **Errors:** core errors read as plain sentences (network, source, invalid or duplicate list …); a source that needs the WASM runtime says it arrives in a later update.
- **Tests:** 38 view-model tests against `Core.in_memory()` and its demo source (lists, install/update/uninstall/preferred, listings and paging, filters, streaming global search, title → add to folder → library → history, default folder, incognito, onboarding in the core). The screenshot tour walks onboarding → Browse → demo source → title → add to folder → Library → History → Search.

## Next (M2)
- Reader, downloads; chapter read state on the title page; Resume button and “Resume reading” cover action.
- Display & filter flyout (L1), library refresh.
- MSIX + self-signed cert (QUESTIONS #5) once the owner decides.

## Blockers / notes
- None blocking. CI runners' screen is 1024×768 and in light theme, so “desktop” shots are ~1040 wide; the tour scrolls rows into view.
- UIA Invoke/Select on some WinUI peers (SettingsCard, Segmented) fails intermittently on hosted runners; the tour falls back to clicks and is non-blocking. Startup issues found on the way: WinUI needs `EnableMsixTooling=true` even unpackaged (else `ms-appx:///MainWindow.xaml` isn't in the PRI), and an `IconElement` can't be shared between cards.
- crash.log (local only) at `%LOCALAPPDATA%\Comicly\crash.log` records startup exceptions and XAML resource failures.
