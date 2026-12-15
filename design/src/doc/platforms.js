// Conventions intro page per platform chapter (8 iOS, 9 Android, 10 Windows)
module.exports = {
  ios: {
    title: 'iOS & iPadOS',
    lead: 'SwiftUI on iOS 26’s Liquid Glass, with a graceful iOS 17–18 look. iPhone uses a floating tab bar with Search as its own tab; iPad turns it into a sidebar with folders, Updates and Downloads.',
    boxes: [
      ['Navigation', ['TabView with Tab(role: .search); .tabViewStyle(.sidebarAdaptable) on iPad', 'NavigationStack per tab, inline (small) titles everywhere — no large or collapsing titles', 'Toolbar items in glass groups; more than two collapse into a ••• menu on iPhone']],
      ['Sheets & menus', ['Bottom sheets with medium/large detents; form sheets on iPad', 'Context menus with a cover preview on long-press', 'Confirmation dialogs for destructive actions']],
      ['iPad', ['Library grid adapts to window size (Stage Manager, Split View)', 'Settings as a split view (list + detail)', 'Reader shows two pages side by side in landscape', 'Keyboard shortcuts with the ⌘ overlay; pointer hover effects']],
      ['iOS 17–18 fallback', ['Same layout, standard materials instead of Liquid Glass', 'Classic tab bar; Search as a regular tab', 'No feature is iOS 26-only except visual style']],
    ],
    forms: 'iPhone 402 × 874 pt (iPhone 17 Pro) · iPad 1180 × 820 pt landscape (iPad Air 11″)',
  },
  android: {
    title: 'Android',
    lead: 'Jetpack Compose with Material 3 Expressive. Phones get a five-item navigation bar and folder tabs; tablets get a navigation rail with Updates, Downloads and a Resume button, plus list-detail layouts.',
    boxes: [
      ['Navigation', ['NavigationSuiteScaffold: bar on compact, rail on medium/expanded widths', 'Top app bars: small everywhere — no large or collapsing app bars', 'Predictive back gesture everywhere']],
      ['Sheets & menus', ['ModalBottomSheet for actions and options; centered at max 640 dp on tablets', 'Long-press opens a bottom sheet with the title header', 'Dropdown menus for overflow actions']],
      ['Tablets & foldables', ['Window size classes drive grid columns and two-pane layouts', 'Settings as list-detail (ListDetailPaneScaffold)', 'Reader side sheet for settings; two pages in landscape', 'Keyboard, mouse and stylus hover supported']],
      ['System', ['Edge-to-edge with transparent system bars', 'Per-app language and themed (monochrome) icon', 'WorkManager for downloads and baking, with progress notifications']],
    ],
    forms: 'Phone 412 × 915 dp (Pixel 9 class) · Tablet 1280 × 800 dp landscape',
  },
  windows: {
    title: 'Windows',
    lead: 'WinUI 3 with Fluent 2 and a Mica backdrop. A left NavigationView with folders, a title-bar search box, right-click menus with shortcuts and a full keyboard reader. Narrow windows collapse the pane.',
    boxes: [
      ['Navigation', ['NavigationView: expanded ≥ 1008 epx, compact ≥ 641 epx, minimal (hamburger) below', 'Title-bar search (Ctrl+K) across library, sources and tracker', 'Breadcrumb headers inside Settings and sources']],
      ['Dialogs & menus', ['ContentDialog for forms and confirmations', 'MenuFlyout on right-click with keyboard accelerators', 'Side panes for reader settings and tracking']],
      ['Input', ['Mouse, keyboard, touch and pen', 'Reader: arrows / space / PageUp-Down, [ ] chapters, U upscale, F11 full screen', 'Ctrl+click and Shift+click multi-select in grids']],
      ['System', ['Mica on Windows 11, solid fill on Windows 10', 'Toast notifications for finished downloads and bakes', 'x64 and ARM64; NPU via Windows ML on Copilot+ PCs']],
    ],
    forms: 'Desktop 1440 × 900 epx · Compact window 600 × 900 epx',
  },
};
