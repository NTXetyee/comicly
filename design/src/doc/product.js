// Chapter 1 (Product) and 2 (Navigation & flows)
const { trackerLogo, sourceIcon, appLogo, D } = require('../common');
const S = require('../screens');

const flow = (nodes) => `<div class="flow">${nodes.map((n, i) => `${i ? '<span class="fa">→</span>' : ''}<div class="fn ${n[2] ? 'k' : ''}"><b>${n[0]}</b>${n[1] || ''}</div>`).join('')}</div>`;
const lane = (label, nodes) => `<div class="lane"><span>${label}</span>${flow(nodes)}</div>`;

const decisions = [
  ['Name', 'Comicly'],
  ['Reference app', 'Aidoku — Comicly is our own take on it. We reuse its structure and its source format, not its code.'],
  ['Platforms', 'iOS + iPadOS, Android, Windows first. macOS, Linux and Web later.'],
  ['Content', 'Manga, manhwa, manhua and webtoons now. Everything else (local files, novels, Western comics) over time.'],
  ['License', 'Free and open source (GPL-3.0). The repository stays private until it works for us and friends.'],
  ['Money', 'Donations only.'],
  ['Language', 'English UI and documentation.'],
  ['Distribution', 'Sideloaded for now (IPA, APK, Windows installer). A store edition — shipped without sources, or with MangaDex only — is an open question for later.'],
  ['Sources', 'External, user-added, but integrated (no separate extension app). Aidoku-compatible WASM source format. First source: Comix (comix.st).'],
  ['Architecture', 'Shared Rust core + fully native UI: Swift/SwiftUI, Kotlin/Jetpack Compose, C#/WinUI 3.'],
  ['Layout', 'Aidoku’s structure (Library, Browse, History, Search, Settings) in each platform’s own style.'],
  ['Theme', 'Dark-first, Lime (Pantone 14-0452 TCX ≈ #9FC131) accent, light and true-black modes. Custom accents later.'],
  ['App icon', 'Placeholder for now.'],
  ['Trackers', 'AniList, MyAnimeList, MangaUpdates, Kitsu, MangaBaka. (MangaDex was dropped on 2026-12-18: it rejects sign-ins from personal API clients.)'],
  ['Accounts', 'No Comicly account. Sync goes through the tracker, and a tracker is optional.'],
  ['Preferred tracker', 'One tracker syncs both ways. Others are edited manually on the title page, always.'],
  ['Matching', 'A title added on the tracker is searched on the preferred source first, then on the other sources.'],
  ['Organisation', 'Library folders instead of categories. Tracker statuses become folders automatically, plus custom folders.'],
  ['Conflicts', 'Keep the higher chapter. Follow the tracker when progress is lowered there. Removed on tracker → keep and flag.'],
  ['Sync timing', 'Pull on app open, on library refresh and when a title page opens. No background timer.'],
  ['Device data', 'Page position, reader settings, source links and downloads stay on each device for now.'],
  ['Import', 'Mihon/Tachiyomi, Aidoku and Paperback backups.'],
  ['Upscaling', 'On device: GPU first, then NPU, then the CPU (slow, with a warning). Models: animevideov3 and Anime4K. Off by default. Live while reading plus “Download upscaled”.'],
  ['Builds', 'GitHub Actions macOS / Windows / Linux runners.'],
  ['Team', 'This session orchestrates; one Claude session each for iOS, Android and Windows.'],
];

module.exports = (P) => {
  const pages = [];
  pages.push(P.opener('1', 'Product', 'What Comicly is, the decisions behind it, and what ships in version 1.', 'Product'));
  pages.push(P.page('Product', 'Vision & principles', `
    <div class="kicker">1.1 · Vision</div>
    <h1>A reader that doesn’t try to own you.</h1>
    <p class="lead">Comicly is a fast, native reader for manga, manhwa, manhua and webtoons on iPhone, iPad, Android and Windows. Your tracker — AniList, MyAnimeList and friends — stays the place where your reading life lives. Comicly reads from it, writes to it, and is happy to share you with other apps.</p>
    <div style="height:26px"></div>
    <div class="cols c3">
      <div class="box lime"><h3>1 · The tracker is the hub</h3><p>Pick one preferred tracker. Changes made there show up in Comicly; chapters read and titles added in Comicly go there. Other trackers are edited by hand on the title page. No Comicly account, ever.</p></div>
      <div class="box"><h3>2 · Native on every platform</h3><p>SwiftUI on Apple platforms, Jetpack Compose on Android, WinUI 3 on Windows — each following its own platform’s rules. Shared logic lives once in a Rust core so sync, sources and downloads behave the same everywhere.</p></div>
      <div class="box"><h3>3 · Bring your own sources</h3><p>Comicly ships empty. Users add source lists; sources are Aidoku-compatible WASM modules that run the same on all platforms. The first official source is Comix.</p></div>
      <div class="box"><h3>4 · Sharper pages, on device</h3><p>Optional AI upscaling runs on the device’s NPU, falls back to the GPU, and switches itself off rather than burning the CPU. Live while reading, or baked into downloads.</p></div>
      <div class="box"><h3>5 · Aidoku’s shape</h3><p>Library, Browse, History, Search and Settings — the layout Aidoku users already know, adapted to tab bars, navigation rails and navigation panes.</p></div>
      <div class="box"><h3>6 · Respect the reader</h3><p>No telemetry, no account, no ads. Everything works offline once downloaded. Every sync action is visible and reversible in the Sync center.</p></div>
    </div>`));
  pages.push(P.page('Product', 'Decisions', `
    <div class="kicker">1.2 · Decision log</div>
    <h2>What we agreed before drawing anything</h2>
    <div class="cols c2" style="gap:30px;margin-top:10px">
      <table class="tbl sm"><tr><th style="width:150px">Topic</th><th>Decision</th></tr>${decisions.slice(0, 13).map(([a, b]) => `<tr><td><b>${a}</b></td><td>${b}</td></tr>`).join('')}</table>
      <table class="tbl sm"><tr><th style="width:150px">Topic</th><th>Decision</th></tr>${decisions.slice(13).map(([a, b]) => `<tr><td><b>${a}</b></td><td>${b}</td></tr>`).join('')}</table>
    </div>`));
  const v1 = [
    ['Library', 'Grid and list, folders (tracker + custom), badges, filters & sort, multi-select, Updates feed, Download queue, Sync center'],
    ['Sources', 'Aidoku-compatible WASM runtime, source lists, install / update / uninstall, per-source settings, browser checks, adult toggle'],
    ['Browse & search', 'Source home & listings, source search with filters, global search across library + sources + tracker'],
    ['Title page', 'Details, chapters, filters, multi-select, tracking sheet, manual trackers, add to folders, change source (migration), remove'],
    ['Reader', 'Paged RTL/LTR, vertical, long strip, double page on wide screens, page overview, page actions, end-of-chapter sync confirmation'],
    ['Tracking', 'AniList, MyAnimeList, MangaUpdates, Kitsu, MangaBaka; preferred two-way sync; others manual'],
    ['Upscaling', 'animevideov3 + Anime4K, NPU → GPU → off, live with look-ahead, Download upscaled, compare view, cache'],
    ['Data', 'Downloads (CBZ), Comicly backups, import from Mihon/Tachiyomi, Aidoku, Paperback, history'],
    ['Onboarding', 'Welcome, preferred tracker, sign-in, sources, first sync & matching, upscaling'],
  ];
  const later = ['macOS (shares the iOS SwiftUI code)', 'Linux and Web clients', 'Custom accent colors and app icons', 'Store editions (no sources / MangaDex only)', 'Cross-device sync of page position, settings and source links', 'Local files (CBZ / CBR / PDF / EPUB)', 'Light novels and Western comics', 'Reading stats / insights, dictionary & OCR', 'Real app icon and brand'];
  pages.push(P.page('Product', 'Scope', `
    <div class="kicker">1.3 · Scope</div>
    <h2>Version 1 ships all of this</h2>
    <div class="cols" style="grid-template-columns:1.6fr 1fr;gap:36px;margin-top:8px">
      <table class="tbl"><tr><th style="width:150px">Area</th><th>Included in v1</th></tr>${v1.map(([a, b]) => `<tr><td><b>${a}</b></td><td>${b}</td></tr>`).join('')}</table>
      <div><div class="box"><h3>Later</h3><ul>${later.map(x => `<li>${x}</li>`).join('')}</ul></div>
      <div style="height:16px"></div>
      <div class="box lime"><h3>Platform targets</h3><div class="kv"><span>iOS / iPadOS</span><b>17.0+ · Liquid Glass on 26+</b><span>Android</span><b>8.0 (API 26)+ · Compose, Material 3</b><span>Windows</span><b>10 1809+ · WinUI 3 / App SDK</b><span>NPU on Windows</span><b>11 24H2+ via Windows ML</b></div></div></div>
    </div>`));
  pages.push(P.page('Product', 'Distribution', `
    <div class="kicker">1.4 · Distribution & licensing</div>
    <h2>Sideloaded first, store-friendly by design</h2>
    <div class="cols c3" style="margin-top:14px">
      <div class="box"><h3>iOS / iPadOS</h3><p>Unsigned <code>.ipa</code> from GitHub Releases, installed with AltStore / SideStore or signed by the user. TestFlight once a developer account exists. Because sideloaded apps can’t use JIT, the WASM source runtime is an interpreter (see 4.1).</p></div>
      <div class="box"><h3>Android</h3><p>Signed <code>.apk</code> on GitHub Releases (works with Obtainium). Split per ABI plus a universal APK. Updates can be checked from Settings › About.</p></div>
      <div class="box"><h3>Windows</h3><p>MSIX package plus an unpackaged <code>.zip</code>/installer for people who don’t want to trust a certificate. x64 and ARM64 builds — ARM64 matters for Snapdragon NPUs.</p></div>
    </div>
    <div style="height:20px"></div>
    <div class="cols c2">
      <div class="box lime"><h3>Why Comicly ships with no sources</h3><p>App stores reject readers that come with sources for unlicensed sites. Shipping empty and letting users add source lists keeps one codebase valid for both sideloaded and future store builds. A store edition can simply hide the “Add source list” entry or pre-add an official-API source such as MangaDex.</p></div>
      <div class="box"><h3>License & credits</h3><p>Comicly is GPL-3.0. We use Aidoku’s source <i>format</i> and its layout as inspiration. If any Aidoku code is reused, it stays GPL-3.0 and is credited. Real-ESRGAN (BSD-3-Clause) and Anime4K (MIT) are credited in Settings › About. The repository stays private until it works for us and friends.</p></div>
    </div>`));

  // Chapter 2 — Navigation & flows
  pages.push(P.opener('2', 'Navigation & flows', 'How the app is organised on each platform, every screen in one table, and the flows that matter most.', 'Navigation'));
  pages.push(P.page('Navigation', 'Structure', `
    <div class="kicker">2.1 · Information architecture</div>
    <h2>Five destinations, everywhere</h2>
    <p class="lead" style="font-size:16px">The top level is always Library, Browse, History, Search and Settings. Bigger screens add Updates and Downloads as direct destinations and show library folders in the navigation.</p>
    <div class="cols c3" style="margin-top:16px;gap:20px">
      ${[['Library', ['Folders (tracker statuses + custom)', 'Grid / list, Display & filter', 'Title page → Reader', 'Updates (bell) · Downloads', 'Sync center (sync line)', 'Edit folders, multi-select']], ['Browse', ['Installed sources (preferred pinned)', 'Source home & listings', 'Source search & filters', 'Source settings · browser check', 'Available sources from lists', 'Source lists']], ['History', ['By day, page-level progress', 'Resume / open title', 'Remove entries, clear all']], ['Search', ['Library + every source + tracker', 'Rows fill in as sources answer', 'Scopes: All, Library, a source, tracker']], ['Settings', ['Preferred tracker card', 'Appearance, Library, Reader', 'Upscaling, Downloads', 'Tracking, Source lists, Backups & import', 'Advanced, About & donate']], ['Title page (from anywhere)', ['Details, chapters, quick actions', 'Tracking sheet (preferred + manual)', 'Add to library / folders', 'Change source, remove', 'Reader with settings, chapters, pages']]].map(([h, items]) => `<div class="box"><h3>${h}</h3><ul>${items.map(i => `<li>${i}</li>`).join('')}</ul></div>`).join('')}
    </div>`));
  pages.push(P.page('Navigation', 'Per platform', `
    <div class="kicker">2.2 · Navigation per platform</div>
    <h2>Same structure, native containers</h2>
    <table class="tbl" style="margin-top:10px"><tr><th style="width:190px">Form factor</th><th>Top-level navigation</th><th>Folders</th><th>Sheets & menus</th><th>Search</th></tr>
      <tr><td><b>iPhone</b></td><td>Floating Liquid Glass tab bar: Library · Browse · History · Settings, Search as its own tab (UISearchTab / Tab(role: .search))</td><td>Pill row under the search field</td><td>Bottom sheets with detents, context menus with preview</td><td>Search tab, searchable() on lists</td></tr>
      <tr><td><b>iPad</b></td><td>Sidebar-adaptable tab bar (TabView .sidebarAdaptable): sidebar with Library, Updates, Downloads, Browse, History, Search, Settings</td><td>Nested under Library in the sidebar</td><td>Form sheets, popovers, side panel in reader</td><td>Sidebar item + ⌘F</td></tr>
      <tr><td><b>Android phone</b></td><td>Material 3 navigation bar with five destinations</td><td>Scrollable tab row (PrimaryScrollableTabRow)</td><td>Modal bottom sheets; long-press opens an action sheet</td><td>Search destination + SearchBar</td></tr>
      <tr><td><b>Android tablet</b></td><td>Navigation rail with Resume FAB; adds Updates and Downloads</td><td>Tab row</td><td>Centered bottom sheets (max 640 dp), side sheet in reader, dropdown menus</td><td>Rail item</td></tr>
      <tr><td><b>Windows</b></td><td>NavigationView (left, expanded ≥ 1008 epx, compact ≥ 641, minimal below)</td><td>Child items under Library</td><td>ContentDialog, MenuFlyout on right-click, side pane in reader</td><td>Title-bar AutoSuggestBox (Ctrl+K) + Search page</td></tr>
    </table>
    <div class="cols c2" style="margin-top:20px">
      <div class="box"><h3>Back & deep links</h3><p>Every title, source and chapter has a <code>comicly://</code> link (<code>comicly://title/{source}/{id}</code>, <code>comicly://read/{source}/{id}/{chapter}</code>, <code>comicly://add-list?url=…</code>). Android also accepts them as intents, Windows as protocol activation.</p></div>
      <div class="box"><h3>Keyboard (iPad + Windows)</h3><p>⌘/Ctrl+K search · ⌘/Ctrl+1…5 destinations · R resume · ←/→ pages · [ ] chapters · U toggle upscaling · F11 / ⌃⌘F full screen · Del remove · Ctrl+A select all.</p></div>
    </div>`));
  // Screen inventory (2 pages)
  const L = S.list;
  const half = Math.ceil(L.length / 2);
  const inv = (arr) => `<table class="tbl xs"><tr><th style="width:44px">ID</th><th style="width:220px">Screen</th><th>What it does</th></tr>${arr.map(s => `<tr><td><b>${s.id}</b></td><td><b>${s.name}</b></td><td>${s.desc}</td></tr>`).join('')}</table>`;
  pages.push(P.page('Navigation', 'Screen inventory', `<div class="kicker">2.3 · Screen inventory (1 of 2)</div><h2 style="font-size:22px">Every screen, drawn for every form factor</h2>${inv(L.slice(0, half))}`, { tight: true }));
  pages.push(P.page('Navigation', 'Screen inventory', `<div class="kicker">2.3 · Screen inventory (2 of 2)</div><div style="height:6px"></div>${inv(L.slice(half))}`, { tight: true }));
  pages.push(P.page('Navigation', 'Key flows', `
    <div class="kicker">2.4 · Key flows</div>
    <h2>The paths that make Comicly different</h2>
    <div style="height:8px"></div>
    ${lane('First launch', [['O1 Welcome', 'or import a backup'], ['O2 Preferred tracker', 'or skip'], ['O3 Sign in', 'OAuth / credentials'], ['O4 Sources', 'user adds a list URL or file'], ['O5 First sync', 'lists → folders, matching', true], ['O6 Upscaling', 'off by default']])}
    ${lane('Read & sync', [['Open title', 'pull this title (M1)', true], ['Read chapter', 'reader R1/R2'], ['Last page', 'mark read'], ['Push progress', 'preferred tracker only', true], ['R5 confirms', 'manual trackers shown']])}
    ${lane('Added on tracker', [['Pull', 'app open / refresh'], ['New entry', 'status → folder'], ['Search preferred source', 'Comix first', true], ['Other sources', 'in user order'], ['Linked or Unlinked', 'L8 / L9 to resolve']])}
    ${lane('Download upscaled', [['M3 / M4 / L4', '“Download upscaled”'], ['Download', 'queue L11'], ['Bake', 'NPU → GPU', true], ['Save', 'upscaled CBZ'], ['Read offline', 'no live work needed']])}
    ${lane('Change source', [['M10', 'pick another source'], ['Match chapters', 'by number'], ['Move progress', 'read marks, folders'], ['Keep tracking', 'links untouched', true], ['Optional', 'delete old downloads']])}
    ${lane('Import', [['T10', 'pick backup file'], ['Parse', 'Mihon / Aidoku / Paperback'], ['Match sources', 'installed sources'], ['Folders', 'categories → folders'], ['Offer push', 'missing on tracker → ask', true]])}`));
  return pages;
};
