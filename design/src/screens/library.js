const { esc, j, when, trackerLogo, sourceIcon, cover, coverGrid, D } = require('../common');

const LIB = ['ashen', 'ninth', 'janitor', 'lantern', 'dragon', 'orchard', 'iron', 'kaiju', 'ramen', 'velvet', 'neon', 'doom', 'ocean', 'bakery', 'wolves', 'spring', 'frost', 'carto'];
const BADGES = { ashen: { unread: 15, dl: 4 }, ninth: { unread: 13 }, janitor: { unread: 5, upscaled: true }, lantern: { unread: 27, unlinked: true }, dragon: { unread: 3 }, orchard: { unread: 4, dl: 2 }, neon: { unread: 37 }, doom: { unread: 58, flag: true }, wolves: { unread: 25 }, spring: { unread: 58 }, frost: { unlinked: true } };
const items = (ids, sel) => ids.map(id => ({ m: D.BY[id], badges: BADGES[id] || {}, ...(sel ? { selected: sel.includes(id) } : {}) }));

function cols(k, f) {
  if (f.type === 'phone') return 3;
  if (f.type === 'compact') return 3;
  if (k.K === 'ios') return 6;
  if (k.K === 'md') return 7;
  return 7;
}
const syncLine = (k, f) => `${trackerLogo('anilist', 16)}<span>Synced with AniList · 2 min ago</span>`;

function folderBar(k, f, sel = 0) {
  const fs = D.FOLDERS.slice(0, 8).map(fd => ({ label: fd.name, count: D.folderCount(fd.id), icon: fd.tracker ? null : 'folder' }));
  if (k.K === 'md') return k.tabsRow(fs, sel, { scroll: true });
  if (k.K === 'ios' && f.type !== 'phone') return '';
  if (k.K === 'win' && f.type === 'desktop') return '';
  return `<div style="padding:2px 0 14px">${k.chips(fs, [sel])}</div>`;
}

function libraryGrid(k, f, o = {}) {
  const ids = o.ids || LIB;
  const c = cols(k, f);
  const grid = coverGrid(items(ids, o.sel), { cols: c, kit: k.K, gap: f.type === 'phone' ? 9 : 14, rowGap: k.K === 'win' ? 18 : (f.type === 'phone' ? 10 : 16), cover: { overlay: k.K !== 'win', below: k.K === 'win', radius: k.K === 'md' ? 10 : k.K === 'win' ? 6 : 10 }, pad: k.K === 'win' ? '0 36px' : f.type === 'phone' ? '0 12px' : '0 24px' });
  return grid;
}

const ACT = {
  library: [{ icon: 'bell', label: 'Updates' }, { icon: 'tune', label: 'Display' }, { icon: 'more', label: 'More' }],
};

module.exports = {
  // L1
  library: { id: 'L1', name: 'Library — grid', group: 'Library', desc: 'Home tab. Library folders (tracker statuses + custom folders), cover grid, unread/download badges, sync status line. Pull to refresh = library refresh + tracker pull.', render: (k, f) => k.app(f, {
    tab: 'library', folder: 'reading', title: 'Library', large: true, subtitle: syncLine(k, f), actions: ACT.library,
    search: { placeholder: 'Search library' }, header: folderBar(k, f, 0), body: libraryGrid(k, f), fab: { icon: 'play', label: 'Resume' },
  }) },
  // L2
  libraryList: { id: 'L2', name: 'Library — list layout', group: 'Library', desc: 'Same library as a list: cover, title, source, progress and tracker state. Chosen in the Display menu.', render: (k, f) => {
    const rows = LIB.slice(0, 11).map(id => { const m = D.BY[id]; const b = BADGES[id] || {}; return k.row({ leading: cover(m, { w: f.type === 'phone' ? 46 : 52, radius: 6, kit: k.K }), title: esc(m.title), sub: `${sourceIcon(m.id === 'lantern' || m.id === 'frost' ? 'mangadex' : 'comix', 14)} ${m.id === 'lantern' ? '<span class="warn-t">Not linked to a source</span>' : `Ch. ${m.read} of ${m.ch}`} · ${trackerLogo('anilist', 14)} ${m.folder === 'reading' ? 'Reading' : 'On hold'}`, value: b.unread ? `<span class="pill-unread">${b.unread}</span>` : '' }); });
    return k.app(f, { tab: 'library', folder: 'reading', title: 'Library', large: true, subtitle: syncLine(k, f), actions: ACT.library, search: { placeholder: 'Search library' }, header: folderBar(k, f, 0), body: k.list([{ rows }], { plain: true, dense: true }) });
  } },
  LIB, BADGES, items, cols, syncLine, folderBar, libraryGrid, ACT,
};
