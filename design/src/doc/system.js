// Chapters 6 (Design system) and 7 (Architecture)
const { appLogo, trackerLogo } = require('../common');

// WCAG contrast
const lum = (hex) => { const c = hex.replace('#', '').match(/../g).map(x => parseInt(x, 16) / 255).map(v => v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4); return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]; };
const cr = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return ((x + 0.05) / (y + 0.05)).toFixed(1); };

const LIME = [['50', '#F4F9E6'], ['100', '#E6F2C4'], ['200', '#D3EE8C'], ['300', '#C9E86A'], ['400', '#B2D44A'], ['500', '#9FC131'], ['600', '#7F9C22'], ['700', '#4E6B07'], ['800', '#3C5008'], ['900', '#26301A'], ['950', '#11170A']];

module.exports = (P) => {
  const pages = [];
  pages.push(P.opener('6', 'Design system', 'One lime accent, three native design languages. Tokens, type, icons and components — and how each platform maps them.', 'Design system'));
  const sw = (name, hex, sub) => `<div class="sw"><i style="background:${hex}"></i><b>${name}</b><span>${hex}${sub ? ' · ' + sub : ''}</span></div>`;
  pages.push(P.page('Design system', 'Color', `
    <div class="kicker">6.1 · Color</div>
    <h2>Lime 14-0452 TCX, made to work on screens</h2>
    <p style="max-width:1150px">The brand color is Pantone 14-0452 TCX “Lime Green”, rendered as <b>#9FC131</b> (Pantone doesn’t publish an official sRGB value for TCX colors; this is the common conversion). It is bright and light, so it is used as a <b>fill</b> with dark text on it, never as text on light backgrounds. Darker steps of the same hue carry text and icons in light mode.</p>
    <div style="display:grid;grid-template-columns:repeat(11,1fr);gap:12px;margin:14px 0 8px">${LIME.map(([n, h]) => sw('Lime ' + n, h, n === '500' ? 'brand' : '')).join('')}</div>
    <div class="cols c2" style="margin-top:16px;gap:30px">
      <table class="tbl sm"><tr><th>Pairing</th><th style="width:90px">Contrast</th><th>Use</th></tr>
        <tr><td><span class="pill v1">#11170A on #9FC131</span></td><td><b>${cr('#11170A', '#9FC131')} : 1</b></td><td>Filled buttons, selected chips, FAB, badges</td></tr>
        <tr><td><code>#9FC131</code> on <code>#0B0D09</code></td><td><b>${cr('#9FC131', '#0B0D09')} : 1</b></td><td>Accent text, icons, links on dark</td></tr>
        <tr><td><code>#B2D44A</code> on <code>#191C15</code></td><td><b>${cr('#B2D44A', '#191C15')} : 1</b></td><td>Tinted text on dark cards (iOS)</td></tr>
        <tr><td><code>#4E6B07</code> on <code>#FFFFFF</code></td><td><b>${cr('#4E6B07', '#FFFFFF')} : 1</b></td><td>Accent text and icons on light (iOS)</td></tr>
        <tr><td><code>#4C6700</code> on <code>#FAFAF1</code></td><td><b>${cr('#4C6700', '#FAFAF1')} : 1</b></td><td>Accent text on light (Android, Windows)</td></tr>
        <tr><td><code>#9FC131</code> on <code>#FFFFFF</code></td><td><b class="danger-t">${cr('#9FC131', '#FFFFFF')} : 1</b></td><td>Never for text — fills only</td></tr>
      </table>
      <div>
        <h3 style="margin-top:0">Supporting colors</h3>
        <div style="display:grid;grid-template-columns:repeat(5,1fr);gap:12px">${sw('Unread', '#9FC131', 'badge')}${sw('Downloaded', '#3A4530')}${sw('Warning', '#F2B33D', 'unlinked')}${sw('Danger', '#FF6B5E', 'dark')}${sw('Upscaled', '#7FD8C4', 'badge')}</div>
        <h3>Tracker brand colors (logos only)</h3>
        <div style="display:flex;gap:14px;align-items:center">${['anilist', 'mal', 'mangaupdates', 'kitsu', 'mangabaka', 'mangadex'].map(t => trackerLogo(t, 34)).join('')}</div>
        <p class="note" style="margin-top:10px">Tracker colors appear only inside their own logos and account rows, so the interface stays lime.</p>
      </div>
    </div>`));
  const tok = [
    ['Background', '#0B0D09', '#000000', '#F1F2EC', 'systemBackground (tinted)', 'surface', 'Mica / LayerFill'],
    ['Grouped / card', '#191C15', '#121410', '#FFFFFF', 'secondarySystemGroupedBackground', 'surfaceContainer(Low/High)', 'CardBackgroundFill'],
    ['Primary text', '#F3F6EE', '#F3F6EE', '#12150F', 'label', 'onSurface', 'TextFillColorPrimary'],
    ['Secondary text', '62 % label', '62 % label', '60 % label', 'secondaryLabel', 'onSurfaceVariant', 'TextFillColorSecondary'],
    ['Accent fill', '#9FC131', '#9FC131', '#9FC131', '.tint / AccentColor', 'primary', 'AccentFillColorDefault'],
    ['On accent', '#11170A', '#11170A', '#11170A', '—', 'onPrimary (#1C2600)', 'TextOnAccentFillColorPrimary'],
    ['Accent text', '#B2D44A', '#B2D44A', '#4E6B07', 'tint (adjusted)', 'primary / #4C6700 light', 'AccentTextFillColorPrimary'],
    ['Accent container', '18 % lime', '18 % lime', '22 % lime', 'tint.opacity(0.18)', 'primaryContainer #3C5008 / #CCEB7C', 'SubtleFill + accent'],
    ['Separator', '10 % white', '10 % white', '13 % ink', 'separator', 'outlineVariant', 'DividerStrokeColorDefault'],
    ['Danger', '#FF6B5E', '#FF6B5E', '#E5372B', 'systemRed', 'error', 'SystemFillColorCritical'],
  ];
  pages.push(P.page('Design system', 'Tokens', `
    <div class="kicker">6.2 · Themes & tokens</div>
    <h2>Dark first, plus light and true black</h2>
    <p style="max-width:1200px">Every platform maps the same semantic tokens to its own system roles. Themes: <b>System</b> (default, follows the OS), <b>Dark</b>, <b>Light</b>, and a <b>True black</b> switch for OLED screens. Neutrals are slightly green-tinted so lime sits comfortably on them. Custom accent colors come later — every color is a token, never a literal in code.</p>
    <table class="tbl sm" style="margin-top:10px"><tr><th style="width:150px">Token</th><th>Dark</th><th>True black</th><th>Light</th><th>iOS (SwiftUI)</th><th>Android (M3)</th><th>Windows (WinUI)</th></tr>
      ${tok.map(r => `<tr><td><b>${r[0]}</b></td>${r.slice(1, 4).map(v => `<td>${v.startsWith('#') ? `<span class="inl"><i style="display:inline-block;width:14px;height:14px;border-radius:4px;background:${v};box-shadow:inset 0 0 0 1px rgba(255,255,255,.2);vertical-align:-2px;margin-right:6px"></i></span><code>${v}</code>` : v}</td>`).join('')}${r.slice(4).map(v => `<td><code>${v}</code></td>`).join('')}</tr>`).join('')}
    </table>
    <div class="cols c3" style="margin-top:16px;gap:20px">
      <div class="box"><h3>iOS</h3><p>Asset-catalog colors with Any / Dark variants; true black swaps the background set. Liquid Glass materials stay system materials — we only tint them.</p></div>
      <div class="box"><h3>Android</h3><p>A full M3 scheme generated from #9FC131 (Material Theme Builder, “fidelity” variant). Dynamic color is <b>off</b> by default so the app stays lime; an option to follow wallpaper colors can come with custom accents.</p></div>
      <div class="box"><h3>Windows</h3><p>Override <code>SystemAccentColor</code> and its Light/Dark steps in App.xaml resources. Mica backdrop on Windows 11, solid <code>LayerFill</code> on Windows 10; true black disables Mica.</p></div>
    </div>`));
  const typeRows = [
    ['Large title / Display', '34 / 41 Bold', '32 / 40 Regular (headlineLarge)', '40 / 52 Semibold (Title Large)'],
    ['Title', '22 / 28 Bold (title2)', '22 / 28 Medium (titleLarge)', '28 / 36 Semibold (Title)'],
    ['Headline / Subtitle', '17 / 22 Semibold', '16 / 24 Medium (titleMedium)', '20 / 28 Semibold (Subtitle)'],
    ['Body', '17 / 22 Regular', '16 / 24 Regular (bodyLarge)', '14 / 20 Regular (Body)'],
    ['Secondary / Caption', '15 / 20 · 13 / 18', '14 / 20 · 12 / 16', '12 / 16 (Caption)'],
    ['Cover title', '13 / 16 Semibold, 2 lines', '13 / 16 Medium, 2 lines', '13 / 18 Semibold, 2 lines'],
  ];
  pages.push(P.page('Design system', 'Type & icons', `
    <div class="kicker">6.3 · Typography & iconography</div>
    <h2>System fonts, system icons</h2>
    <div class="cols c3" style="margin-top:10px;gap:24px">
      <div class="box"><h3>iOS · SF Pro + SF Symbols</h3><p style="font-family:Inter;font-size:26px;font-weight:700;color:#F4F7EE;margin:6px 0">Ashen Crown</p><p>Dynamic Type everywhere. SF Symbols with hierarchical rendering. <span class="note">(Mockups use Inter and Lucide as stand-ins.)</span></p></div>
      <div class="box"><h3>Android · Roboto Flex + Material Symbols</h3><p style="font-family:Roboto;font-size:26px;font-weight:500;color:#F4F7EE;margin:6px 0">Ashen Crown</p><p>M3 Expressive type scale, font scale up to 200 %. Material Symbols Rounded, filled when selected.</p></div>
      <div class="box"><h3>Windows · Segoe UI Variable + Fluent icons</h3><p style="font-family:Selawik;font-size:26px;font-weight:600;color:#F4F7EE;margin:6px 0">Ashen Crown</p><p>WinUI type ramp, text scaling respected. Segoe Fluent Icons / Fluent System Icons. <span class="note">(Mockups use Selawik.)</span></p></div>
    </div>
    <table class="tbl sm" style="margin-top:16px"><tr><th style="width:200px">Role</th><th>iOS (pt)</th><th>Android (sp)</th><th>Windows (epx)</th></tr>${typeRows.map(r => `<tr><td><b>${r[0]}</b></td><td>${r[1]}</td><td>${r[2]}</td><td>${r[3]}</td></tr>`).join('')}</table>
    <h3>Icon vocabulary (same concept, native glyph)</h3>
    <table class="tbl sm"><tr><th>Concept</th><th>SF Symbol</th><th>Material Symbol</th><th>Fluent</th></tr>
      ${[['Library', 'books.vertical.fill', 'collections_bookmark', 'Library'], ['Browse', 'globe', 'explore', 'Globe'], ['History', 'clock.fill', 'history', 'History'], ['Search', 'magnifyingglass', 'search', 'Search'], ['Settings', 'gear', 'settings', 'Settings'], ['Upscale', 'sparkles', 'wand_stars', 'Sparkle'], ['Download upscaled', 'arrow.down.circle + sparkles', 'download + wand', 'ArrowDownload + Sparkle'], ['Tracker sync', 'arrow.triangle.2.circlepath', 'sync', 'ArrowSync'], ['Unlinked', 'link.badge.plus', 'link_off', 'LinkDismiss']].map(r => `<tr><td><b>${r[0]}</b></td><td><code>${r[1]}</code></td><td><code>${r[2]}</code></td><td><code>${r[3]}</code></td></tr>`).join('')}
    </table>`));
  const comp = [
    ['Tab / destination bar', 'TabView (floating Liquid Glass tab bar), Tab(role: .search)', 'NavigationBar / NavigationRail (NavigationSuiteScaffold)', 'NavigationView'],
    ['Folders', 'Scrollable pill row (glass)', 'PrimaryScrollableTabRow', 'NavigationViewItem children'],
    ['Cover grid', 'LazyVGrid, adaptive columns', 'LazyVerticalGrid, Adaptive', 'ItemsRepeater + UniformGridLayout'],
    ['Lists & settings', 'List(.insetGrouped)', 'Grouped ListItem (expressive segmented cards)', 'SettingsCard / SettingsExpander'],
    ['Action sheet', '.sheet with detents', 'ModalBottomSheet', 'ContentDialog / Flyout'],
    ['Long-press / right-click', '.contextMenu(preview:)', 'Bottom sheet with title header', 'MenuFlyout with accelerators'],
    ['Primary button', '.buttonStyle(.glassProminent)', 'Button (filled)', 'Button Style=AccentButtonStyle'],
    ['Search', '.searchable', 'SearchBar / DockedSearchBar', 'AutoSuggestBox'],
    ['Toast', 'Glass capsule overlay', 'Snackbar', 'InfoBar / TeachingTip'],
    ['Reader chrome', 'Glass top & bottom bars', 'Surface bars + Slider', 'CommandBar overlay + Slider'],
    ['Multi-select', 'EditMode + bottom toolbar', 'Contextual top bar + bottom actions', 'SelectionMode=Multiple + floating CommandBar'],
  ];
  pages.push(P.page('Design system', 'Components', `
    <div class="kicker">6.4 · Components</div>
    <h2>One component list, three native implementations</h2>
    <table class="tbl sm" style="margin-top:8px"><tr><th style="width:200px">Component</th><th>iOS / iPadOS (SwiftUI)</th><th>Android (Compose M3)</th><th>Windows (WinUI 3)</th></tr>${comp.map(r => `<tr><td><b>${r[0]}</b></td><td>${r[1]}</td><td>${r[2]}</td><td>${r[3]}</td></tr>`).join('')}</table>
    <div class="cols c3" style="margin-top:16px;gap:20px">
      <div class="box"><h3>Cover card</h3><p>2 : 3 ratio, 10 pt radius (iOS), 12 dp (Android), 6 epx (Windows). Badges top-left: unread count (lime), downloaded, upscaled, unlinked (amber), flag (red). Title below, max 2 lines.</p></div>
      <div class="box"><h3>Grid columns</h3><p>Phones 3 columns (2–5 adjustable). Tablets ~150 pt cover width, adaptive. Windows uses cover size Small/Medium/Large from Display options. List view on every platform.</p></div>
      <div class="box"><h3>Spacing</h3><p>4-pt grid. Page margins 16 (phone) / 24 (tablet) / 36 (Windows content). Touch targets ≥ 44 pt / 48 dp; Windows controls 32 epx high.</p></div>
    </div>`));
  // theme demos
  pages.push(P.page('Design system', 'Themes', `
    <div class="kicker">6.5 · Themes in use</div>
    <h2>Dark, true black and light</h2>
    <div class="mk-row" style="gap:20px;margin-top:22px;justify-content:space-between">
      ${P.mock('L1', 'iphone', { zoom: 0.56, theme: 'dark', cap: 'iPhone · Dark' })}${P.mock('L1', 'iphone', { zoom: 0.56, theme: 'black', cap: 'iPhone · True black' })}${P.mock('M1', 'iphone', { zoom: 0.56, theme: 'light', cap: 'iPhone · Light' })}
      ${P.mock('L1', 'aphone', { zoom: 0.545, theme: 'dark', cap: 'Android · Dark' })}${P.mock('L1', 'aphone', { zoom: 0.545, theme: 'black', cap: 'Android · True black' })}${P.mock('M1', 'aphone', { zoom: 0.545, theme: 'light', cap: 'Android · Light' })}
    </div>`));
  pages.push(P.page('Design system', 'Themes', `
    <div class="kicker">6.5 · Themes in use (tablet & desktop)</div>
    <div class="mk-row" style="gap:24px;margin-top:40px;justify-content:space-between">
      ${P.mock('L1', 'win', { zoom: 0.5, theme: 'light', cap: 'Windows · Light' })}${P.mock('M1', 'ipad', { zoom: 0.61, theme: 'light', cap: 'iPad · Light' })}
    </div>
    <div class="cols c4" style="gap:18px;margin-top:34px">
      <div class="box lime"><h3>Reader background</h3><p>Follows its own setting (black / white / gray / auto), not the app theme.</p></div>
      <div class="box"><h3>Covers</h3><p>Never tinted or dimmed by the theme; only the reader’s optional dimming affects pages.</p></div>
      <div class="box"><h3>True black</h3><p>Turns off glass and Mica blur behind lists to save power on OLED screens.</p></div>
      <div class="box"><h3>Lime</h3><p>Fills look the same in every theme; only text on light backgrounds switches to the dark lime steps.</p></div>
    </div>`));
  pages.push(P.page('Design system', 'Themes', `
    <div class="kicker">6.5 · Themes in use (more)</div>
    <div class="mk-row" style="gap:24px;margin-top:40px;justify-content:space-between">
      ${P.mock('T1', 'atab', { zoom: 0.565, theme: 'light', cap: 'Android tablet · Light' })}${P.mock('R1', 'win', { zoom: 0.502, theme: 'black', cap: 'Windows reader · True black' })}
    </div>`));
  pages.push(P.page('Design system', 'Icon, motion, accessibility', `
    <div class="kicker">6.6 · App icon, motion & accessibility</div>
    <div class="cols" style="grid-template-columns:1fr 1.3fr;gap:40px;margin-top:6px">
      <div>
        <h2>Placeholder icon</h2>
        <div style="display:flex;gap:22px;align-items:flex-end;margin:16px 0">${appLogo(160, 36)}${appLogo(96, 22)}${appLogo(60, 14)}${appLogo(32, 8)}</div>
        <p>A lime squircle with a bold “C” arc and a small spark (upscaling). Good enough to tell the app apart on a home screen; the real icon and brand come later. Delivered as an iOS 26 Icon Composer file (light / dark / tinted), an Android adaptive icon (foreground + monochrome) and Windows MSIX tile assets.</p>
      </div>
      <div>
        <h2>Motion</h2>
        <table class="tbl sm"><tr><th>Moment</th><th>Behaviour</th></tr>
          <tr><td><b>Cover → title page</b></td><td>Zoom transition from the cover (iOS <code>matchedTransitionSource</code>, Compose shared element, WinUI ConnectedAnimation)</td></tr>
          <tr><td><b>Upscaled page ready</b></td><td>150 ms cross-fade from original; no motion if Reduce Motion is on</td></tr>
          <tr><td><b>Sync</b></td><td>Sync line spinner; a toast only when something changed</td></tr>
          <tr><td><b>Page turns</b></td><td>Native paging physics; curl animation is not planned</td></tr>
        </table>
        <h2 style="margin-top:22px">Accessibility</h2>
        <ul><li>VoiceOver / TalkBack / Narrator labels for every control; covers read as “Title, 12 unread, downloaded”.</li><li>Dynamic Type / font scale / text scaling up to the largest accessibility sizes; grids drop to 2 columns, then a list.</li><li>All text ≥ 4.5 : 1; lime is never the only signal (badges carry numbers or icons).</li><li>Full keyboard support on iPad and Windows, focus rings in lime.</li><li>Reduce Motion and Reduce Transparency respected (glass and Mica become solid).</li></ul>
      </div>
    </div>`));

  // ---------------- Chapter 7: architecture
  pages.push(P.opener('7', 'Architecture', 'A shared Rust core does the thinking; three native apps do the drawing. Everything a user sees is native, everything that must behave the same is shared.', 'Architecture'));
  pages.push(P.page('Architecture', 'Layers', `
    <div class="kicker">7.1 · Layers</div>
    <h2>Native UI on top of one Rust core</h2>
    <div class="arch" style="margin-top:10px">
      <div class="layer" style="grid-template-columns:repeat(3,1fr)"><div class="ab ui"><b>iOS / iPadOS app · Swift 6 + SwiftUI</b>Observation view models · NavigationStack · TabView sidebarAdaptable · BackgroundTasks · WKWebView</div><div class="ab ui"><b>Android app · Kotlin + Jetpack Compose</b>ViewModels + StateFlow · Navigation 3 · Material 3 adaptive · WorkManager · WebView</div><div class="ab ui"><b>Windows app · C# 13 + WinUI 3</b>.NET 9 · CommunityToolkit.Mvvm · Windows App SDK · WebView2 · MSIX</div></div>
      <div class="layer" style="grid-template-columns:repeat(3,1fr)"><div class="ab bind"><b>UniFFI → Swift</b>XCFramework (arm64 device + sim)</div><div class="ab bind"><b>UniFFI → Kotlin</b>.so per ABI via cargo-ndk, AAR</div><div class="ab bind"><b>uniffi-bindgen-cs → C#</b>comicly_core.dll (x64 + ARM64)</div></div>
      <div class="layer" style="grid-template-columns:repeat(5,1fr)">
        ${[['library', 'titles, chapters, folders, read state, history, search index'], ['sync', 'tracker clients, sync engine, queue, conflict rules, matching'], ['sources', 'wasmi runtime, host functions, source lists, installs, cookie jars'], ['downloads', 'queue, CBZ writer, storage, bake jobs'], ['upscale', 'scheduler, tiling, cache, look-ahead, cancellation']].map(([a, b]) => `<div class="ab core"><b>core::${a}</b>${b}</div>`).join('')}
      </div>
      <div class="layer" style="grid-template-columns:repeat(4,1fr)">${[['net', 'reqwest + rustls, rate limits, retries'], ['db', 'SQLite (rusqlite), migrations, FTS5'], ['backup', 'Comicly backups; Mihon, Aidoku, Paperback import'], ['runtime', 'tokio, event bus, logging (tracing)']].map(([a, b]) => `<div class="ab core"><b>core::${a}</b>${b}</div>`).join('')}</div>
      <div class="layer" style="grid-template-columns:repeat(4,1fr)">${[['Secure storage', 'Keychain · Android Keystore + EncryptedDataStore · PasswordVault'], ['Inference', 'Core ML + Metal · LiteRT + Vulkan · Windows ML + D3D'], ['Web views', 'Browser checks & OAuth (ASWebAuthenticationSession · Custom Tabs · WebAuthenticationBroker/WebView2)'], ['System', 'Files, notifications, background work, share sheets']].map(([a, b]) => `<div class="ab plat"><b>${a}</b>${b}</div>`).join('')}</div>
    </div>
    <p class="note" style="margin-top:10px">Blue = native UI · Amber = generated bindings · Lime = shared Rust core · Purple = platform services the core calls through callback interfaces (traits implemented in Swift/Kotlin/C#).</p>`));
  pages.push(P.page('Architecture', 'Responsibilities', `
    <div class="kicker">7.2 · What lives where</div>
    <h2>Shared logic once, native experience three times</h2>
    <div class="cols c2" style="margin-top:8px;gap:30px">
      <div class="box lime"><h3>Rust core (one implementation)</h3><ul><li>Database schema, migrations, all queries</li><li>Tracker API clients, sync engine, conflict rules, matching</li><li>WASM source runtime and source list handling</li><li>Download queue, CBZ files, storage paths, bake jobs</li><li>Upscale scheduling, tiling, stitching, disk cache</li><li>Backups and imports</li><li>Settings model and validation</li><li>HTTP: rate limiting, cookies, retries, user agents</li></ul></div>
      <div class="box"><h3>Native apps (three implementations)</h3><ul><li>Every screen, navigation, gestures, animation</li><li>Image decoding and display, reader paging/zoom</li><li>The <code>Upscaler</code> interface: model loading and inference on NPU / GPU, Anime4K shaders</li><li>Secure token storage, OAuth browser sessions, web views</li><li>Background execution (BGTaskScheduler, WorkManager, Windows background tasks) for downloads and bakes</li><li>Notifications, share, file pickers, widgets later</li></ul></div>
    </div>
    <h3>Core API shape</h3>
    <div class="box" style="font-family:'JetBrains Mono';font-size:12.5px;line-height:1.55;color:#C8CFBC;white-space:pre">// Rust, exported with #[uniffi::export] — async functions become async/await, suspend, Task
Core::open(config: CoreConfig, platform: Arc&lt;dyn Platform&gt;) -&gt; Arc&lt;Core&gt;
core.library(filter: LibraryFilter) -&gt; Vec&lt;LibraryItem&gt;      core.title(id) -&gt; TitleDetail
core.chapters(title_id, opts) -&gt; Vec&lt;Chapter&gt;               core.pages(chapter_id) -&gt; Vec&lt;PageRef&gt;
core.reader_progress(chapter_id, page, total)                core.mark_read(ids, read: bool)
core.sync_now(reason: SyncReason)                            core.tracker(kind).sign_in(...) / link(...) / update(...)
core.sources().install(url) / search(query) / list(id, page)  core.downloads().enqueue(ids, upscaled: bool)
core.upscale().request(page, priority) / cancel(before)      core.backup().export(path) / import(path, format)
core.subscribe(listener: Arc&lt;dyn EventListener&gt;)  // LibraryChanged, TitleChanged, SyncProgress, DownloadProgress, PageUpscaled, Toast</div>`));
  const tables = [
    ['title', 'id, source_id, source_key, name, alt_names, authors, cover_url, status, type, description, tags, last_fetched'],
    ['chapter', 'id, title_id, key, number, volume, name, scanlator, lang, date, url'],
    ['read_state', 'chapter_id, read, last_page, total_pages, read_at'],
    ['library_entry', 'title_id, added_at, last_read_at, unread_count (cached), flags'],
    ['folder · folder_entry', 'id, name, kind (tracker_status | custom), status_key, sort · folder_id, title_id'],
    ['tracker_account', 'kind, user_id, user_name, is_preferred, score_format, token_ref (secure store key)'],
    ['tracker_link', 'title_id, kind, remote_id, remote_status, progress, last_synced_progress, score, start, finish, updated_at, manual'],
    ['sync_queue · sync_log', 'id, kind, op, payload, attempts, next_try · id, at, title_id, message, undo'],
    ['source · source_list', 'id, version, lang, nsfw, list_id, settings · id, url, name, last_checked'],
    ['history', 'chapter_id, title_id, page, read_at'],
    ['download', 'chapter_id, state, upscaled, model, bytes, path, error'],
    ['upscale_cache', 'key (source, chapter, page, model, scale), path, bytes, last_used'],
  ];
  pages.push(P.page('Architecture', 'Data model', `
    <div class="kicker">7.3 · Data model</div>
    <h2>One SQLite database per device</h2>
    <div class="cols" style="grid-template-columns:1.5fr 1fr;gap:30px;margin-top:8px">
      <table class="tbl sm"><tr><th style="width:190px">Table</th><th>Columns (main)</th></tr>${tables.map(([a, b]) => `<tr><td><b>${a}</b></td><td><code style="background:none;padding:0;font-size:12px">${b}</code></td></tr>`).join('')}</table>
      <div>
        <div class="box"><h3>Storage layout</h3><div class="kv"><span>Database</span><b>app data / comicly.db (WAL)</b><span>Sources</span><b>app data / sources / {id}/</b><span>Downloads</span><b>user-visible folder / Source / Title / Chapter.cbz</b><span>Upscale cache</span><b>cache dir, LRU, default 500 MB</b><span>Models</span><b>bundled in the app (≈ 3 MB each)</b><span>Tokens</span><b>platform secure storage only</b></div></div>
        <div style="height:14px"></div>
        <div class="box lime"><h3>Rules</h3><ul><li>All writes go through the core; native code never opens the database.</li><li>Migrations are numbered and tested with fixtures from every previous version.</li><li>Every sync change writes a <code>sync_log</code> row with an undo payload (Sync center, L8).</li></ul></div>
      </div>
    </div>`));
  pages.push(P.page('Architecture', 'Repository & CI', `
    <div class="kicker">7.4 · Repository, builds & releases</div>
    <h2>One monorepo, built on GitHub machines</h2>
    <div class="cols" style="grid-template-columns:1fr 1.5fr;gap:30px;margin-top:8px">
      <div class="box" style="font-family:'JetBrains Mono';font-size:13px;line-height:1.6;white-space:pre;color:#C8CFBC">comicly/
├─ core/          Rust workspace
│  ├─ comicly-core/   library, sync, …
│  ├─ comicly-ffi/    UniFFI exports
│  └─ fixtures/       sources, HTTP replays
├─ ios/           Xcode project, SwiftUI
├─ android/       Gradle, Compose
├─ windows/       WinUI 3 solution
├─ models/        conversion scripts
├─ design/        this document (HTML → PDF)
├─ docs/          ADRs, API notes
└─ .github/workflows/</div>
      <div>
        <table class="tbl sm"><tr><th>Workflow</th><th>Runner</th><th>Does</th></tr>
          <tr><td><b>core.yml</b></td><td>ubuntu-latest</td><td>fmt, clippy, tests (incl. source fixtures & sync rule tests)</td></tr>
          <tr><td><b>ios.yml</b></td><td>macos-26 (Xcode 26)</td><td>Build Rust XCFramework, SwiftUI app, unit/UI tests on simulator, unsigned .ipa</td></tr>
          <tr><td><b>android.yml</b></td><td>ubuntu-latest</td><td>cargo-ndk (arm64, armv7, x86_64), Gradle build, tests, signed APKs</td></tr>
          <tr><td><b>windows.yml</b></td><td>windows-latest</td><td>Rust x64 + ARM64, bindgen-cs, MSBuild, tests, MSIX + zip</td></tr>
          <tr><td><b>release.yml</b></td><td>all three</td><td>On tag <code>v*</code>: build everything, attach to a draft GitHub Release with checksums</td></tr>
          <tr><td><b>design.yml</b></td><td>ubuntu-latest</td><td>Rebuild this PDF when /design changes</td></tr>
        </table>
        <div style="height:14px"></div>
        <div class="box lime"><h3>Branches</h3><p><code>main</code> is always buildable. Each platform session works on its own branch (<code>ios/…</code>, <code>android/…</code>, <code>windows/…</code>); the orchestrator owns <code>core/</code>, reviews and merges. Core API changes land first, then platforms follow.</p></div>
      </div>
    </div>`));
  pages.push(P.page('Architecture', 'Security & performance', `
    <div class="kicker">7.5 · Security, privacy & performance</div>
    <div class="cols c2" style="gap:30px;margin-top:6px">
      <div><h2>Security & privacy</h2><ul>
        <li><b>No telemetry, no analytics, no Comicly servers.</b> The only network traffic is to sources, trackers and source lists the user added.</li>
        <li>Tracker tokens and MangaDex client secrets are stored only in Keychain / Android Keystore / Windows PasswordVault, never in backups by default (backups can include an encrypted token bundle if the user sets a password).</li>
        <li>OAuth uses the system browser session (ASWebAuthenticationSession, Custom Tabs, WebAuthenticationBroker) with PKCE where the tracker supports it.</li>
        <li>Sources run in a WASM sandbox: memory and fuel limits per call, network only through the host, 30 s timeout.</li>
        <li>Source lists are fetched over HTTPS; a list can pin a signing key later.</li>
        <li>Crash logs stay on device; the user can export and share them from Settings › Advanced.</li>
      </ul></div>
      <div><h2>Performance budgets</h2>
        <table class="tbl sm"><tr><th>Metric</th><th>Budget</th></tr>
          <tr><td>Cold start to library (500 titles)</td><td>&lt; 700 ms on a 2022 phone</td></tr>
          <tr><td>Library scroll</td><td>120 Hz on ProMotion / 90 Hz where available, no dropped frames</td></tr>
          <tr><td>Open title page from cache</td><td>&lt; 150 ms</td></tr>
          <tr><td>Next page in reader (prefetched)</td><td>&lt; 16 ms</td></tr>
          <tr><td>Upscale one page (2×, NPU)</td><td>~150 ms target, measured per device</td></tr>
          <tr><td>Full tracker pull (500 entries)</td><td>&lt; 5 s, off the main thread</td></tr>
          <tr><td>Memory in reader</td><td>&lt; 400 MB with 5 decoded pages</td></tr>
          <tr><td>App size</td><td>&lt; 40 MB (iOS / Android), models included</td></tr>
        </table></div>
    </div>`));
  return pages;
};
