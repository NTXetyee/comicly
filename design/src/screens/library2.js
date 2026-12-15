const { esc, j, when, trackerLogo, sourceIcon, cover, coverGrid, D } = require('../common');
const L = require('./library');

const base = (k, f, extra = {}) => k.app(f, { tab: 'library', folder: 'reading', title: 'Library', large: true, subtitle: L.syncLine(k, f), actions: L.ACT.library, search: { placeholder: 'Search library' }, header: L.folderBar(k, f, 0), body: L.libraryGrid(k, f), fab: extra.fab === false ? null : { icon: 'play', label: 'Resume' }, ...extra });
const thumb = (k, id, w = 44) => cover(D.BY[id], { w, radius: 6, kit: k.K });

function displaySheet(k, f) {
  const body = k.list([
    { header: 'Layout', rows: [{ custom: k.segmented([{ label: 'Grid', icon: 'grid' }, { label: 'List', icon: 'list' }], 0, { full: true }) }, { custom: `<div class="sl-row"><span>Covers per row</span>${k.slider(0.35)}<b>3</b></div>` }] },
    { header: 'Sort by', rows: [{ title: 'Last read', check: true, trailing: k.I('down', { size: 16 }) }, { title: 'Latest chapter', check: false }, { title: 'Unread count', check: false }, { title: 'Title', check: false }, { title: 'Date added', check: false }, { title: 'Tracker score', check: false }] },
    { header: 'Filter', rows: [{ custom: k.chips([{ label: 'Unread', icon: 'check' }, { label: 'Downloaded' }, { label: 'Upscaled' }, { label: 'Completed' }, { label: 'Unlinked', icon: 'unlink' }, { label: 'Not on AniList' }], [0], { wrap: true, pad: false }) }] },
  ]);
  return k.sheet(f, { title: 'Display & filter', body, trailing: 'Done', height: f.type === 'phone' ? 640 : 620, anchor: 'tr' });
}

function syncSheet(k, f) {
  const body = k.list([
    { rows: [{ custom: `<div class="trk-hero">${trackerLogo('anilist', 46)}<div class="trk-h"><small>Preferred tracker</small><b>AniList · in sync</b><span>Pulled 2 min ago · pushed 14 min ago · 0 waiting</span></div></div><div class="trk-btns">${k.button('Sync now', { style: 'pri', small: true, icon: 'sync' })}</div>` }] },
    { header: 'Needs your attention', rows: [
      { leading: thumb(k, 'doom', 38), title: 'Seven Days to Doomsday', sub: '<span class="danger-t">Removed on AniList</span> · still in your library', trailing: k.button('Review', { style: 'glass', small: true }) },
      { leading: thumb(k, 'lantern', 38), title: 'The Lantern Keeper', sub: '<span class="warn-t">Not linked to a source</span> · no confident match', trailing: k.button('Link', { style: 'tinted', small: true }) },
      { leading: thumb(k, 'frost', 38), title: 'Return of the Frost Sovereign', sub: '<span class="warn-t">Not linked to a source</span> · 2 possible matches', trailing: k.button('Link', { style: 'tinted', small: true }) },
    ] },
    { header: 'Recent activity', rows: [
      { icon: 'up', title: 'Ashen Crown → Ch. 97', sub: 'Sent to AniList · 14 min ago' },
      { icon: 'down', title: 'Neon Ronin → On Hold', sub: 'Changed on AniList · 2 min ago' },
      { icon: 'add', title: 'Spring at Koen High added', sub: 'From AniList · linked to Comix · 2 min ago' },
      { icon: 'check', title: 'Blade of the Ninth Sky kept at Ch. 418', sub: 'AniList had 415 · higher chapter kept · 1 h ago' },
    ] },
  ]);
  return k.sheet(f, { title: 'Sync', body, height: f.type === 'phone' ? 760 : 680, trailing: 'Done' });
}

function linkSheet(k, f) {
  const m = D.BY.lantern;
  const res = (src, items, note) => ({ header: `${sourceIcon(src, 18)} ${D.SRC[src].name}${note ? ` <span class="gh-note">${note}</span>` : ''}`, rows: items.map(([t, sub, conf, best]) => ({ leading: thumb(k, best ? 'lantern' : 'bakery', 40), title: t, sub, trailing: k.button(best ? 'Link' : 'Link', { style: best ? 'pri' : 'glass', small: true }), value: conf ? `<span class="conf">${conf}</span>` : '' })) });
  const body = `<div class="lk-head">${thumb(k, 'lantern', 54)}<div><small>From AniList · Reading · Ch. 12</small><b>${m.title}</b><span>${m.author} · 2021</span></div></div>` + k.list([
    res('comix', [['The Lantern Keeper', '39 chapters · Ongoing', '96%', true], ['Lantern Keeper (Official)', '12 chapters · Ongoing', '71%', false]], 'Preferred source · searched first'),
    res('mangadex', [['The Lantern Keeper', '38 chapters · Ongoing', '93%', false]], 'Searched next'),
    { rows: [{ custom: `<div class="add-url">${k.searchField('Search with a different title')}</div>` }, { title: 'Read the title on AniList', nav: true }, { title: 'Leave unlinked for now', tint: true }] },
  ]);
  return k.sheet(f, { title: 'Link a source', body, height: f.type === 'phone' ? 760 : 660, trailing: false });
}

function updatesList(k, f) {
  const day = (h, ids) => ({ header: h, rows: ids.map(([id, n, t, dl]) => ({ leading: thumb(k, id, 42), title: esc(D.BY[id].title), sub: `Ch. ${n} · ${t}`, trailing: dl === 'done' ? `<span class="lime-t inl">${k.I('downloaded', { size: 20 })}</span>` : dl === 'up' ? `<span class="lime-t inl">${k.I('upscale', { size: 20 })}</span>` : `<span class="muted inl">${k.I('download', { size: 20 })}</span>` })) });
  return k.list([
    day('Today', [['ashen', 112, 'Return', 'done'], ['ninth', 431, 'Ninth Heaven Gate', null], ['orchard', 103, 'First Frost', 'up'], ['janitor', 156, 'Floor 100', null]]),
    day('Yesterday', [['ashen', 111, 'Embers', 'done'], ['dragon', 91, 'Sealed Delivery', null], ['ninth', 430, 'The Long Road', null]]),
    day('Dec 12', [['iron', 132, 'Petal Storm', 'done'], ['velvet', 70, 'Final Round', null], ['ninth', 429, 'Old Wounds', null]]),
  ]);
}

function downloadsList(k, f) {
  const r = (id, t, sub, p, tr) => ({ leading: thumb(k, id, 40), title: t, sub: `${sub}${p !== undefined ? `<div style="margin-top:7px">${k.progressBar(p)}</div>` : ''}`, trailing: tr });
  return k.list([
    { header: 'Downloading', rows: [r('ashen', 'Ashen Crown · Ch. 110', '14 of 32 pages · 2.1 MB/s', 0.44, k.I('pause', { size: 20 })), r('ashen', 'Ashen Crown · Ch. 111', 'Waiting', 0, k.I('close', { size: 18 }))] },
    { header: 'Downloading & upscaling', rows: [r('ninth', 'Blade of the Ninth Sky · Ch. 431', `Upscaling 8 of 40 · animevideov3 2× · ${k.K === 'ios' ? 'Neural Engine' : 'NPU'}`, 0.2, k.I('pause', { size: 20 })), r('ninth', 'Blade of the Ninth Sky · Ch. 430', 'Downloaded · waiting to upscale', 0, k.I('close', { size: 18 }))] },
    { header: 'Waiting', rows: [r('orchard', 'Starlit Orchard · Ch. 100–103', '4 chapters', undefined, k.I('close', { size: 18 })), r('janitor', 'Level 99 Janitor · Ch. 152–156', '5 chapters · Wi-Fi only', undefined, k.I('close', { size: 18 }))] },
  ]) + `<div class="foot-note">Downloads use 1.42 GB · upscaled downloads 618 MB</div>`;
}

module.exports = {
  libDisplay: { id: 'L3', name: 'Display & filter', group: 'Library', desc: 'Layout, density, sort and filters (incl. Unlinked, Upscaled, Not on tracker). Sheet on phones, popover/flyout on larger screens.', render: (k, f) => base(k, f, { overlay: displaySheet(k, f), fab: false }) },
  libContext: { id: 'L4', name: 'Title actions (long-press / right-click)', group: 'Library', desc: 'Continue, move to folder, mark read, download unread (plain or upscaled), tracking, change source, share, remove.', render: (k, f) => base(k, f, { fab: false, overlay: k.contextMenu(f, { at: f.type === 'phone' ? null : { x: k.K === 'win' ? 640 : 560, y: 250 }, preview: k.K === 'ios' ? `<div class="ctx-prev">${cover(D.BY.ashen, { w: 150, radius: 0, kit: k.K })}<div><b>Ashen Crown</b><span>Ch. 98 next · 15 unread</span><span>${sourceIcon('comix', 14)} Comix · ${trackerLogo('anilist', 14)} Reading</span></div></div>` : null, header: { id: 'ashen', title: 'Ashen Crown', sub: 'Ch. 98 next · 15 unread' }, items: [
    { icon: 'play', label: 'Continue reading', sub2: 'Chapter 98', kb: 'Enter' }, { sep: true },
    { icon: 'folder', label: 'Move to folder', sub: true }, { icon: 'check', label: 'Mark all as read' },
    { icon: 'download', label: 'Download unread (15)' }, { icon: 'upscale', label: 'Download unread upscaled' }, { sep: true },
    { icon: 'tracker', label: 'Tracking', value: 'Reading' }, { icon: 'migrate', label: 'Change source' }, { icon: 'share', label: 'Share' }, { sep: true },
    { icon: 'trash', label: 'Remove from library', danger: true, kb: 'Del' },
  ] }) }) },
  libSelect: { id: 'L5', name: 'Multi-select', group: 'Library', desc: 'Bulk actions on several titles: move, mark read, download, download upscaled, remove.', render: (k, f) => k.app(f, { tab: 'library', folder: 'reading', title: '3 selected', large: false, leading: [{ label: 'Done', primary: false }], actions: [{ label: 'Select all' }], selection: 3, header: L.folderBar(k, f, 0), body: L.libraryGrid(k, f, { sel: ['ashen', 'janitor', 'dragon'] }), bottomBar: k.selectionBar([{ icon: 'folder', label: 'Move' }, { icon: 'check', label: 'Mark read' }, { icon: 'download', label: 'Download' }, { icon: 'upscale', label: 'Upscaled' }, { icon: 'trash', label: 'Remove', danger: true }]) }) },
  libFolders: { id: 'L6', name: 'Edit folders', group: 'Library', desc: 'Tracker folders mirror the preferred tracker’s statuses (locked). Custom folders can be added, renamed and reordered.', render: (k, f) => {
    const rows1 = D.FOLDERS.filter(x => x.tracker).map(x => ({ leading: trackerLogo('anilist', 26), title: x.name, value: `${D.folderCount(x.id)}`, trailing: k.I('lock', { size: 15 }) }));
    const rows2 = D.FOLDERS.filter(x => !x.tracker).map(x => ({ icon: 'folder', title: x.name, value: `${D.folderCount(x.id)}`, trailing: k.I('grip', { size: 18 }) }));
    const body = k.list([{ header: 'From AniList', footer: 'These follow your AniList statuses. Moving a title between them changes its status on AniList.', rows: rows1 }, { header: 'Your folders', footer: 'A title can be in one tracker folder and any number of your folders.', rows: [...rows2, { icon: 'folderPlus', title: 'New folder', tint: true }] }]);
    return k.app(f, { tab: 'library', title: 'Folders', back: true, grouped: true, body, actions: [{ label: 'Edit' }], noSidebar: false });
  } },
  libSearch: { id: 'L7', name: 'Library search', group: 'Library', desc: 'Filters the current library as you type; one tap to search all sources instead.', render: (k, f) => k.app(f, { tab: 'library', folder: 'reading', title: 'Library', large: false, search: { placeholder: 'Search library', value: 'dra', focused: true, cancel: true }, header: k.chips([{ label: 'All folders' }, { label: 'Reading' }], [0]), body: L.libraryGrid(k, f, { ids: ['dragon', 'doom'] }) + `<div style="padding:18px 16px 0">${k.list([{ rows: [{ icon: 'search', title: 'Search all sources for “dra”', nav: true, tint: true }] }])}</div>`, keyboard: f.type === 'phone' }) },
  libSync: { id: 'L8', name: 'Sync center', group: 'Library', desc: 'Opened from the sync line under “Library”. Status, Sync now, items needing attention (removed on tracker, unlinked) and recent pull/push activity.', render: (k, f) => base(k, f, { fab: false, overlay: syncSheet(k, f) }) },
  libLink: { id: 'L9', name: 'Link a source (matching)', group: 'Library', desc: 'For a title that came from the tracker: preferred source results first, then other sources, with match confidence.', render: (k, f) => base(k, f, { fab: false, overlay: linkSheet(k, f) }) },
  updates: { id: 'L10', name: 'Updates (new chapters)', group: 'Library', desc: 'New chapters across the library, grouped by day. Download straight from the list.', render: (k, f) => k.app(f, { tab: f.type === 'phone' ? 'library' : 'updates', title: 'Updates', back: f.type === 'phone', large: f.type !== 'phone', actions: [{ icon: 'refresh', label: 'Refresh' }, { icon: 'check', label: 'Mark all read' }], body: updatesList(k, f) }) },
  downloads: { id: 'L11', name: 'Download queue', group: 'Library', desc: 'Downloads and upscale baking in one queue, with per-item pause/cancel and storage totals.', render: (k, f) => k.app(f, { tab: f.type === 'phone' ? 'library' : 'downloads', title: 'Downloads', back: f.type === 'phone', large: f.type !== 'phone', actions: [{ icon: 'pause', label: 'Pause all' }, { icon: 'more', label: 'More' }], body: downloadsList(k, f) }) },
  libEmpty: { id: 'L12', name: 'Empty library', group: 'Library', desc: 'First run without a tracker. Offers tracker, browsing, or importing a backup. The app works fully without any account.', render: (k, f) => k.app(f, { tab: 'library', title: 'Library', large: true, actions: [{ icon: 'tune', label: 'Display' }], folders: [], body: k.emptyState({ icon: 'library', title: 'Your library is empty', text: 'Connect a tracker to bring your lists over, or browse sources and add titles yourself.', action: 'Connect a tracker', action2: 'Browse sources', link: 'Import a backup' }) }) },
};
