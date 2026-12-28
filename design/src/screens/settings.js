const { esc, j, when, trackerLogo, sourceIcon, appLogo, D } = require('../common');

const C = { appearance: '#6E5CE6', library: '#7DA21F', reader: '#F59F0A', upscale: '#B45AF2', downloads: '#2FA9C4', tracking: '#0A84FF', lists: '#E8577E', backups: '#5AA9E6', advanced: '#7C8274', about: '#7DA21F', donate: '#F2496B', incognito: '#3E4338', insights: '#2FB57A' };

const ROOT = [
  { key: 'appearance', title: 'Appearance', icon: 'palette' },
  { key: 'library', title: 'Library', icon: 'library' },
  { key: 'reader', title: 'Reader', icon: 'readerSettings' },
  { key: 'upscale', title: 'Upscaling', icon: 'upscale' },
  { key: 'downloads', title: 'Downloads', icon: 'download' },
  { key: 'tracking', title: 'Tracking', icon: 'tracker' },
  { key: 'lists', title: 'Source Lists', icon: 'sourceList' },
  { key: 'backups', title: 'Backups & Import', icon: 'archive' },
  { key: 'advanced', title: 'Advanced', icon: 'wrench' },
  { key: 'about', title: 'About', icon: 'info' },
];
const R = Object.fromEntries(ROOT.map(r => [r.key, r]));
const nav = (key, extra = {}) => ({ icon: R[key].icon, iconBg: C[key], title: R[key].title, nav: true, ...extra });

function trackerCard(k, f) {
  return { leading: `<span class="tk-av">${trackerLogo('anilist', 44)}</span>`, title: '<b style="font-weight:600">AniList</b> <span class="tk-pref">Preferred tracker</span>', sub: 'Signed in as ntx · synced 2 min ago', nav: true, key: 'tracking' };
}

function rootGroups(k, f, active) {
  const a = key => ({ ...nav(key), active: key === active });
  return [
    { rows: [{ ...trackerCard(k, f), active: active === 'tracking-card' }] },
    { rows: [{ icon: 'incognito', iconBg: C.incognito, title: 'Incognito mode', sub: 'Pauses history and tracker sync', toggle: false }] },
    { header: 'General', rows: [a('appearance'), a('library'), a('reader'), a('upscale'), a('downloads')] },
    { header: 'Sync & data', rows: [a('tracking'), a('lists'), a('backups')] },
    { header: 'Other', rows: [a('advanced'), a('about'), { icon: 'donate', iconBg: C.donate, title: 'Donate', sub: 'Comicly is free and open source', nav: true }] },
  ];
}

// One settings page rendered for any form factor.
function page(k, f, o) {
  const phone = f.type === 'phone' || f.type === 'compact';
  if (k.K === 'win') {
    return k.app(f, { tab: 'settings', title: o.title, breadcrumb: o.root ? null : ['Settings', o.title], body: (o.intro || '') + k.list(o.groups, { settings: true }), overlay: o.overlay && o.overlay(), actions: o.actions });
  }
  if (phone) {
    return k.app(f, { tab: 'settings', title: o.title, large: !!o.root, back: !o.root, grouped: true, body: (o.intro || '') + k.list(o.groups), overlay: o.overlay && o.overlay(), search: o.root ? { placeholder: 'Search settings' } : null, actions: o.actions });
  }
  const left = k.paneHeader('Settings', { large: true }) + `<div class="pane-search">${k.searchField('Search settings')}</div>` + k.list(rootGroups(k, f, o.key || 'appearance'), { compact: true, sidebar: true });
  const right = k.paneHeader(o.root ? R.appearance.title : o.title, { actions: o.actions }) + (o.root ? (o.rootDetail ? o.rootDetail : '') : (o.intro || '') + k.list(o.groups));
  return k.app(f, { tab: 'settings', noNav: true, grouped: true, body: k.split(left, right, { leftW: k.K === 'ios' ? 390 : 400 }), overlay: o.overlay && o.overlay() });
}

const G = {
  appearance: k => [
    { header: 'Theme', rows: [{ custom: k.segmented([{ label: 'System' }, { label: 'Light' }, { label: 'Dark' }], 2, { full: true }) }, { title: 'True black', sub: 'Pure black backgrounds for OLED screens', toggle: false }] },
    { header: 'Accent color', rows: [{ leading: '<span class="swatch" style="background:#9FC131"></span>', title: 'Lime', sub: 'Pantone 14-0452 TCX · #9FC131', check: true }, { leading: '<span class="swatch dash"></span>', title: 'Custom accent', sub: 'Coming in a later version', disabled: true, value: 'Later' }] },
    { header: 'Library grid', rows: [{ title: 'Covers per row (portrait)', value: '3' }, { title: 'Covers per row (landscape)', value: '6' }, { title: 'Title', menu: 'On cover' }] },
  ],
  library: k => [
    { header: 'Folders', rows: [{ title: 'Edit folders', nav: true, sub: '6 tracker folders · 2 custom' }, { title: 'Default folder for new titles', menu: 'Ask every time' }, { title: 'Show "All" folder', toggle: true }] },
    { header: 'Badges', rows: [{ title: 'Unread chapters', toggle: true }, { title: 'Downloaded chapters', toggle: true }, { title: 'Tracker status', toggle: false }, { title: 'Upscaled downloads', toggle: true }] },
    { header: 'Opening titles', rows: [{ title: 'Tap on cover', menu: 'Open details' }, { title: 'Resume button', sub: 'Floating button continues your last read title', toggle: true }] },
    { header: 'Library refresh', footer: 'Refreshing the library also pulls changes from your preferred tracker.', rows: [{ title: 'Refresh when the app opens', toggle: true }, { title: 'New chapter notifications', toggle: true }, { title: 'Only on Wi-Fi', toggle: false }, { title: 'Skip completed titles', toggle: true }, { title: 'Skip titles not started', toggle: false }] },
  ],
  reader: k => [
    { header: 'Defaults', footer: 'Auto picks right-to-left for manga, long strip for manhwa, manhua and webtoons.', rows: [{ title: 'Reading mode', menu: 'Auto' }, { title: 'Page layout', menu: 'Auto (double on wide screens)' }, { title: 'Background', menu: 'Black' }, { title: 'Scaling', menu: 'Fit screen' }] },
    { header: 'Controls', rows: [{ title: 'Tap zones', menu: 'Edge' }, { title: 'Invert tap zones', toggle: false }, { title: 'Volume keys turn pages', toggle: true, sub: 'Android only' }, { title: 'Hide bars on swipe', toggle: true }, { title: 'Double tap to zoom', toggle: true }] },
    { header: 'Pages', rows: [{ title: 'Pages to preload', value: '4' }, { title: 'Crop borders', toggle: false }, { title: 'Split wide images', toggle: true }, { title: 'Gaps in long strip', toggle: false }] },
    { header: 'Progress', rows: [{ title: 'Mark chapter read at', menu: 'Last page' }, { title: 'Keep screen on', toggle: true }, { title: 'Skip duplicate chapters', toggle: true }] },
  ],
  upscale: (k, f) => {
    const dev = { ios: ['iPhone 17 Pro', 'Apple Neural Engine (16-core)', 'Apple GPU · Metal'], md: ['Pixel 10 Pro', 'Tensor G5 TPU · LiteRT NPU delegate', 'Mali GPU · Vulkan'], win: ['Surface Laptop 7', 'Snapdragon X Hexagon NPU · Windows ML', 'Adreno GPU · DirectML'] }[k.K];
    if (f.type === 'tablet' && k.K === 'ios') dev[0] = 'iPad Air (M3)';
    if (f.type === 'tablet' && k.K === 'md') dev[0] = 'Galaxy Tab S10';
    return [
      { header: 'This device', rows: [{ custom: `<div class="accel"><div class="accel-h"><b>${dev[0]}</b><span class="accel-ok">Ready</span></div><div class="accel-r">${k.I('chip', { size: 18 })}<div><b>GPU</b><span>${dev[2]}</span></div><em class="lime-t">Used first</em></div><div class="accel-r">${k.I('cpu', { size: 18 })}<div><b>NPU</b><span>${dev[1]}</span></div><em>Fallback</em></div><div class="accel-r dim">${k.I('close', { size: 18 })}<div><b>No accelerator</b><span>Runs on the CPU: much slower, says so where it’s turned on</span></div></div></div>` }] },
      { header: 'While reading', footer: 'Off by default. Turn it on per title from the reader, or for everything here.', rows: [{ title: 'Upscale while reading', toggle: false }, { title: 'Model', menu: 'animevideov3' }, { title: 'Scale', menu: '2×' }, { title: 'Pages to upscale ahead', value: '3' }, { title: 'Skip images taller than', menu: '4,000 px' }] },
      { header: 'Models', rows: [{ icon: 'upscale', title: 'animevideov3', sub: 'Real-ESRGAN AnimeVideo v3 · 2× · GPU, NPU or CPU · 2.4 MB', check: true }, { icon: 'bolt', title: 'Anime4K', sub: 'Shader upscaler · GPU only · fastest, lighter cleanup', check: false }] },
      { header: 'Download upscaled', rows: [{ title: 'Saved format', menu: 'WebP (lossless)' }, { title: 'Only while charging', toggle: false }, { title: 'Pause in Low Power Mode', toggle: true }] },
      { header: 'Storage', rows: [{ title: 'Upscale cache limit', menu: '500 MB' }, { title: 'Clear upscale cache', sub: '231 MB used', tint: true }] },
    ];
  },
  downloads: (k, f) => [
    { header: 'Downloading', rows: [{ title: 'Only on Wi-Fi', toggle: true }, { title: 'Parallel downloads', value: '3' }, { title: 'Keep downloading in background', toggle: true }] },
    { header: 'Automatic', rows: [{ title: 'Download new chapters', menu: 'Off' }, { title: 'Delete after reading', menu: 'Never' }] },
    { header: 'Storage', rows: [{ title: 'Location', value: k.K === 'ios' ? 'On My iPhone › Comicly' : k.K === 'md' ? 'Internal › Comicly' : 'D:\\Comics\\Comicly', nav: true }, { title: 'Save chapters as CBZ', toggle: true }, { title: 'Used by downloads', value: '1.42 GB' }, { title: 'Used by upscaled downloads', value: '618 MB' }] },
  ],
  tracking: (k, f) => [
    { rows: [{ custom: `<div class="trk-hero">${trackerLogo('anilist', 52)}<div class="trk-h"><small>Preferred tracker</small><b>AniList</b><span>ntx · 214 titles · synced 2 min ago</span></div></div><div class="trk-btns">${k.button('Sync now', { style: 'tinted', small: true, icon: 'sync' })}${k.button('Change', { style: 'glass', small: true })}</div>` }] },
    { header: 'How syncing works', rows: [{ icon: 'down', title: 'Pull from AniList', sub: 'When the app opens, when you refresh the library, and when you open a title' }, { icon: 'up', title: 'Push to AniList', sub: 'Chapters you read, titles you add, status and score changes' }] },
    { header: 'When they disagree', rows: [{ title: 'Different progress', value: 'Keep the higher chapter' }, { title: 'Lowered on AniList (re-read)', value: 'Follow AniList' }, { title: 'Removed on AniList', value: 'Keep here, flag it' }] },
    { header: 'New titles from AniList', footer: 'Comicly searches your preferred source first, then your other installed sources. Unsure matches wait for you in Library › Sync.', rows: [{ title: 'Preferred source', leading: sourceIcon('comix', 28), value: 'Comix', nav: true }, { title: 'Unlinked titles', value: '<span class="warn-t">3</span>', nav: true }] },
    { header: 'Other trackers · manual only', footer: 'Other trackers are never updated automatically. Edit them from a title’s Tracking sheet.', rows: D.TRACKERS.filter(t => t.id !== 'anilist').map(t => ({ leading: trackerLogo(t, 30), title: t.name, sub: t.id === 'mal' ? 'Connected · manual' : t.auth, value: t.id === 'mal' ? 'Connected' : '<span class="lime-t">Connect</span>', nav: t.id === 'mal' })) },
  ],
  trackerAccount: (k, f) => [
    { rows: [{ custom: `<div class="trk-hero">${trackerLogo('anilist', 52)}<div class="trk-h"><small>Signed in</small><b>ntx</b><span>anilist.co/user/ntx</span></div></div>` }] },
    { header: 'Your AniList', rows: [{ title: 'Titles on your lists', value: '214' }, { title: 'Score format', value: '100 points (from AniList)' }, { title: 'Private entries', menu: 'Sync' }] },
    { header: 'Statuses → folders', footer: 'Tracker folders follow AniList statuses and can’t be renamed. Add your own folders on top.', rows: [['Current', 'Reading'], ['Planning', 'Plan to Read'], ['Completed', 'Completed'], ['Paused', 'On Hold'], ['Dropped', 'Dropped'], ['Repeating', 'Rereading']].map(([a, b]) => ({ title: a, value: `→ ${b}` })) },
    { rows: [{ title: 'Match unlinked titles again', tint: true }, { title: 'Sign out of AniList', danger: true }] },
  ],
  lists: (k, f) => [
    { header: 'Your source lists', footer: 'Comicly ships with no sources. You add lists, and install sources from them. Any Aidoku-compatible list works.', rows: [{ icon: 'sourceList', title: 'Comicly Official', sub: 'raw.githubusercontent.com/comicly/sources/…', value: '6 sources' }, { icon: 'sourceList', title: 'Community list', sub: 'example.github.io/sources/index.min.json', value: '41 sources' }] },
    { rows: [{ custom: `<div class="add-url">${k.searchField('Paste a source list URL', { icon: 'link' })}${k.button('Add', { style: 'pri', small: true })}</div>` }] },
    { header: 'Content', rows: [{ title: 'Show adult (18+) sources', toggle: false }, { title: 'Source languages', menu: 'English' }] },
  ],
  backups: (k, f) => [
    { header: 'Comicly backups', footer: 'Backups include library, folders, read history, source links, tracker links and settings. Downloads are not included.', rows: [{ title: 'Create backup now', tint: true }, { title: 'Automatic backups', menu: 'Weekly' }, { title: 'Keep', menu: 'Last 5' }, { title: 'Restore from a backup', nav: true }] },
    { header: 'Import from another app', footer: 'Imported titles are matched to your installed sources. Anything that can’t be matched shows up as unlinked.', rows: [{ icon: 'import', title: 'Mihon / Tachiyomi', sub: '.tachibk or .proto.gz backup', nav: true }, { icon: 'import', title: 'Aidoku', sub: '.aib backup', nav: true }, { icon: 'import', title: 'Paperback', sub: '.pas4 backup', nav: true }] },
  ],
  advanced: (k, f) => [
    { header: 'Storage', rows: [{ title: 'Clear network cache', sub: '118 MB', tint: true }, { title: 'Clear upscale cache', sub: '231 MB', tint: true }, { title: 'Clear read history', tint: true }, { title: 'Remove titles not in library', sub: 'Cached details and covers', tint: true }] },
    { header: 'Logs', rows: [{ title: 'View logs', nav: true }, { title: 'Export logs', nav: true }, { title: 'Verbose source logging', toggle: false }] },
    { header: 'Sync', rows: [{ title: 'Sync queue', value: '0 waiting' }, { title: 'Forget tracker links', sub: 'Titles stay in your library', danger: true }] },
    { rows: [{ title: 'Reset settings', danger: true }, { title: 'Reset everything', danger: true }] },
  ],
  about: (k, f) => [
    { rows: [{ custom: `<div class="about">${appLogo(72)}<b>Comicly</b><span>Version 0.1.0 (1) · sideloaded</span><small>Free and open source · GPL-3.0</small><em class="ph">Placeholder icon</em></div>` }] },
    { rows: [{ icon: 'globe', title: 'Source code on GitHub', nav: true }, { icon: 'donate', title: 'Donate', sub: 'GitHub Sponsors · Ko-fi', nav: true }, { icon: 'refresh', title: 'Check for updates', sub: 'From GitHub Releases', nav: true }] },
    { header: 'Built on', rows: [{ title: 'Aidoku', sub: 'Source format and layout inspiration', nav: true }, { title: 'Real-ESRGAN (animevideov3)', sub: 'BSD-3-Clause', nav: true }, { title: 'Anime4K', sub: 'MIT', nav: true }, { title: 'Open source licenses', nav: true }] },
  ],
};

const T = (id, name, key, desc, extra = {}) => ({ id, name, group: 'Settings', desc, render: (k, f) => page(k, f, { key, title: extra.title || R[key]?.title || name, groups: G[extra.g || key](k, f), ...extra }) });

module.exports = {
  settings: { id: 'T1', name: 'Settings — root', group: 'Settings', desc: 'Preferred tracker card on top, incognito, then General / Sync & data / Other. Tablet and desktop use list–detail.', render: (k, f) => {
    if (k.K === 'win') return k.app(f, { tab: 'settings', title: 'Settings', body: k.list(rootGroups(k, f), { settings: true, root: true }) });
    if (f.type === 'phone') return k.app(f, { tab: 'settings', title: 'Settings', large: true, grouped: true, search: { placeholder: 'Search settings' }, body: k.list(rootGroups(k, f)) });
    return page(k, f, { key: 'appearance', root: true, rootDetail: k.list(G.appearance(k, f)) });
  } },
  setAppearance: T('T2', 'Appearance', 'appearance', 'Theme (System / Light / Dark), true black, accent (lime now; custom accent later), grid density.'),
  setLibrary: T('T3', 'Library settings', 'library', 'Folders, badges, tap behaviour, library refresh (which also pulls from the tracker).'),
  setReader: T('T4', 'Reader defaults', 'reader', 'Default reading mode per content type, layout, controls, preload, progress rules.'),
  setUpscale: T('T5', 'Upscaling', 'upscale', 'Shows this device’s accelerators (GPU first, then NPU, then the CPU with a warning). Models: animevideov3 and Anime4K. Off by default.'),
  setDownloads: T('T6', 'Downloads', 'downloads', 'Network rules, parallelism, automatic downloads, storage location and usage.'),
  setTracking: T('T7', 'Tracking', 'tracking', 'Preferred tracker (two-way sync), sync triggers, conflict rules, match order, and manual-only other trackers.'),
  setTrackerAccount: T('T8', 'Tracker account', 'tracking', 'Preferred tracker detail: account, status → folder mapping, re-match, sign out.', { title: 'AniList', g: 'trackerAccount' }),
  setLists: T('T9', 'Source lists', 'lists', 'Add / remove Aidoku-compatible source lists. Adult sources hidden by default.'),
  setBackups: T('T10', 'Backups & import', 'backups', 'Comicly backups plus import from Mihon/Tachiyomi, Aidoku and Paperback.'),
  setAdvanced: T('T11', 'Advanced', 'advanced', 'Caches, logs, sync queue, resets.'),
  setAbout: T('T12', 'About & donate', 'about', 'Version, GitHub, donations, credits and licenses. Placeholder app icon.'),
  setChangeTracker: { id: 'T13', name: 'Change preferred tracker', group: 'Settings', desc: 'Confirmation when switching the preferred tracker. The old one becomes manual-only.', render: (k, f) => page(k, f, { key: 'tracking', title: 'Tracking', groups: G.tracking(k, f), overlay: () => k.dialog(f, { title: 'Make MyAnimeList your preferred tracker?', text: 'Comicly will pull your MyAnimeList lists into your library and send your reading there from now on. AniList stays connected, but only updates when you edit it by hand.', buttons: [{ label: 'Switch to MyAnimeList', style: 'pri' }, { label: 'Cancel' }] }) }) },
  ROOT, C, rootGroups, page, G,
};
