const { esc, j, when, trackerLogo, sourceIcon, cover, D } = require('../common');
const thumb = (k, id, w = 44) => cover(D.BY[id], { w, radius: 6, kit: k.K });

function chapterRows(k, f, m, o = {}) {
  const chs = D.chapters(m, o.n || 14, { dl: true });
  return chs.map((c, i) => {
    const dl = c.dl === 'done' ? `<span class="ch-dl ok">${k.I('downloaded', { size: 20 })}</span>` : c.dl === 'upscaled' ? `<span class="ch-dl up">${k.I('upscale', { size: 20 })}</span>` : c.dl === 'queued' ? `<span class="ch-dl q"><svg width="20" height="20" viewBox="0 0 20 20"><circle cx="10" cy="10" r="8" fill="none" stroke="currentColor" stroke-opacity=".25" stroke-width="2.5"/><path d="M10 2 A8 8 0 0 1 17.6 12.5" fill="none" stroke="#9FC131" stroke-width="2.5" stroke-linecap="round"/></svg></span>` : `<span class="ch-dl">${k.I('download', { size: 20 })}</span>`;
    const sel = o.sel ? `<span class="ch-sel ${o.sel.includes(i) ? 'on' : ''}">${o.sel.includes(i) ? k.I('check', { size: 13 }) : ''}</span>` : '';
    const isNext = c.num === m.read + 1;
    return { leading: sel || undefined, title: `<span class="${c.read ? 'ch-read' : ''}">${isNext ? '<i class="ch-dot"></i>' : ''}Ch. ${c.num} · ${esc(c.title)}</span>`, sub: `<span class="${c.read ? 'ch-read' : ''}">${c.date} · ${c.group}${isNext ? ' · <span class="lime-t">page 14 of 36</span>' : ''}${c.dl === 'upscaled' ? ' · <span class="lime-t">Upscaled 2×</span>' : ''}</span>`, trailing: o.sel ? '' : dl, cls: 'chrow' };
  });
}

function header(k, f, m, o = {}) {
  const phone = f.type === 'phone' || f.type === 'compact';
  const inLib = o.inLib !== false;
  const w = phone ? 112 : 190;
  const acts = [
    inLib ? { icon: 'inLib', label: 'Reading', on: true } : { icon: 'addLib', label: 'Add', on: false },
    { icon: 'tracker', label: inLib ? 'AniList' : 'Tracking', on: inLib, logo: inLib },
    { icon: 'upscale', label: 'Upscale', on: false },
    { icon: 'web', label: 'Browser', on: false },
  ];
  const actRow = `<div class="mact-row">${acts.map(a => `<span class="mact ${a.on ? 'on' : ''}">${a.logo ? `<span class="mact-l">${trackerLogo('anilist', 20)}<i class="mact-ok">${k.I('check', { size: 10 })}</i></span>` : k.I(a.icon, { size: 20, filled: a.on })}<b>${a.label}</b></span>`).join('')}</div>`;
  const meta = `<div class="mh-meta"><h2>${esc(m.title)}</h2><div class="mh-a">${esc(m.author)}</div><div class="mh-s">${k.I(m.status === 'Completed' ? 'checkCircle' : 'refresh', { size: 13 })} ${m.status} · ${m.type}</div><div class="mh-src">${sourceIcon(o.src || 'comix', 16)} ${D.SRC[o.src || 'comix'].name}${inLib ? ` · ${trackerLogo('anilist', 16)} Ch. ${m.read} synced` : ''}</div></div>`;
  const desc = `<p class="mh-desc">${o.desc || 'Exiled after the fall of the Ember Throne, the last heir walks a road of ash to reclaim a crown that burns everyone who wears it. A dark fantasy of debts, oaths and the people we become to keep them.'} <b class="lime-t">More</b></p>`;
  const tags = `<div class="mh-tags">${m.tags.map(t => `<span>${t}</span>`).join('')}</div>`;
  const cta = inLib ? k.button(`Continue · Chapter ${m.read + 1}`, { style: 'pri', full: true, icon: 'play' }) : k.button('Start reading · Chapter 1', { style: 'pri', full: true, icon: 'play' });
  return `<div class="mh ${phone ? 'ph' : 'wide'}"><div class="mh-bg" style="background-image:url(covers/${m.id}.svg)"></div><div class="mh-top">${cover(m, { w, radius: 10, kit: k.K })}${meta}</div>${actRow}${desc}${tags}<div class="mh-cta">${cta}</div></div>`;
}

function chapterHeader(k, f, m) {
  return `<div class="ch-h"><b>${m.ch} chapters</b><span class="ch-hb">${k.I('sort', { size: 19 })}${k.I('filter', { size: 19 })}${k.I('select', { size: 19 })}</span></div>`;
}

function details(k, f, o = {}) {
  const m = D.BY[o.id || 'ashen'];
  const phone = f.type === 'phone' || f.type === 'compact';
  const rows = k.list([{ rows: chapterRows(k, f, m, o) }], { plain: true, chapters: true });
  const acts = [{ icon: 'share', label: 'Share' }, { icon: 'more', label: 'More' }];
  if (o.sel) {
    const bar = k.selectionBar([{ icon: 'check', label: 'Read' }, { icon: 'eyeOff', label: 'Unread' }, { icon: 'download', label: 'Download' }, { icon: 'upscale', label: 'Upscaled' }, { icon: 'trash', label: 'Delete', danger: true }]);
    if (phone) return k.app(f, { tab: 'library', title: `${o.sel.length} selected`, leading: [{ label: 'Done' }], actions: [{ label: 'Select all' }], body: chapterHeader(k, f, m) + rows, bottomBar: bar, overlay: o.overlay });
    return k.app(f, { tab: 'library', title: `${o.sel.length} selected`, leading: [{ label: 'Done' }], actions: [{ label: 'Select all' }], body: k.split(header(k, f, m, o), chapterHeader(k, f, m) + rows, { leftW: k.K === 'win' ? 440 : 420, detail: true }), bottomBar: bar, overlay: o.overlay });
  }
  if (phone) return k.app(f, { tab: 'library', title: o.inLib === false ? '' : '', back: true, transparent: true, actions: acts, body: header(k, f, m, o) + chapterHeader(k, f, m) + rows, overlay: o.overlay, bodyTop: true });
  return k.app(f, { tab: 'library', back: true, title: m.title, actions: [{ icon: 'refresh', label: 'Refresh' }, ...acts], body: k.split(header(k, f, m, o), chapterHeader(k, f, m) + rows, { leftW: k.K === 'win' ? 440 : 420, detail: true }), overlay: o.overlay });
}

function trackingSheet(k, f) {
  const field = (l, v) => `<div class="tf"><small>${l}</small><b>${v}</b></div>`;
  const pref = `<div class="tcard pref"><div class="tc-h">${trackerLogo('anilist', 32)}<div><b>AniList</b><span>Preferred · syncs automatically</span></div><span class="sync-ok">${k.I('check', { size: 14 })} Synced</span></div><div class="tc-f">${field('Status', 'Reading')}${field('Chapter', '97 / 112')}${field('Score', '87')}${field('Started', 'Oct 3, 2025')}</div></div>`;
  const other = (t, state, btn, warn) => `<div class="tcard"><div class="tc-h">${trackerLogo(t, 32)}<div><b>${D.TR[t].name}</b><span>${state}</span></div>${btn}</div>${warn ? `<div class="tc-w">${k.I('warning', { size: 14 })} ${warn}</div>` : ''}</div>`;
  const body = `<div class="tsheet">${pref}<div class="t-sub">Other trackers · edited by hand</div>${other('mal', 'Manual · Reading · Ch. 90', k.button('Edit', { style: 'glass', small: true }), '7 chapters behind your progress')}${other('mangaupdates', 'Not tracked', k.button('Track', { style: 'tinted', small: true }))}${other('mangabaka', 'Not tracked', k.button('Track', { style: 'tinted', small: true }))}${other('mangadex', 'Not tracked', k.button('Track', { style: 'tinted', small: true }))}${other('kitsu', 'Not connected', k.button('Connect', { style: 'glass', small: true }))}</div>`;
  return k.sheet(f, { title: 'Tracking', body, trailing: 'Done', height: f.type === 'phone' ? 760 : 680 });
}

function trackerEdit(k, f) {
  const body = `<div class="tsheet">${`<div class="tc-h big">${trackerLogo('mal', 40)}<div><b>MyAnimeList</b><span>Manual · changes are sent when you tap Save</span></div></div>`}${k.list([
    { rows: [{ title: 'Status', menu: 'Reading' }, { custom: `<div class="stepper"><div><small>Chapters read</small><b>97</b><span>of 112</span></div><div class="stp">${k.iconBtn('minimize', { small: true })}${k.iconBtn('add', { small: true })}</div></div><div class="hint">${k.I('sync', { size: 14 })} Set from your Comicly progress (was 90)</div>` }, { title: 'Score', menu: '9 / 10' }, { title: 'Started', value: 'Oct 3, 2025' }, { title: 'Finished', value: '—' }] },
    { rows: [{ title: 'Stop tracking on MyAnimeList', danger: true }] },
  ])}</div>`;
  return k.sheet(f, { title: 'Ashen Crown', leading: 'close', trailing: 'Save', body, height: f.type === 'phone' ? 680 : 620 });
}

function trackerSearch(k, f) {
  const r = (id, t, sub, on) => ({ leading: thumb(k, id, 42), title: t, sub, trailing: on ? `<span class="lime-t">${k.I('checkCircle', { size: 22, filled: true })}</span>` : '' });
  const body = `<div class="pane-search">${k.searchField('Search MyAnimeList', { value: 'Ashen Crown' })}</div>` + k.list([{ header: `${trackerLogo('mal', 18)} Results on MyAnimeList`, rows: [r('ashen', 'Ashen Crown', 'Manga · 2022 · Publishing · 112 ch.', true), r('doom', 'Ashen Crown: Embers', 'One-shot · 2023 · Finished', false), r('wolves', 'The Ashen King', 'Manga · 2019 · Finished · 41 ch.', false)] }]);
  return k.sheet(f, { title: 'Track on MyAnimeList', leading: 'close', trailing: 'Track', body, height: f.type === 'phone' ? 620 : 560 });
}

function folderSheet(k, f) {
  const body = k.list([
    { header: `${trackerLogo('anilist', 16)} Status on AniList`, footer: 'Picking a status adds the title to your AniList list with that status.', rows: ['Reading', 'Plan to Read', 'Completed', 'On Hold', 'Dropped'].map((x, i) => ({ title: x, check: i === 1 })) },
    { header: 'Your folders', rows: [{ icon: 'folder', title: 'Favorites', toggle: false }, { icon: 'folder', title: 'Weekend binge', toggle: true }, { icon: 'folderPlus', title: 'New folder', tint: true }] },
  ]);
  return k.sheet(f, { title: 'Add to library', leading: 'close', trailing: 'Add', body, height: f.type === 'phone' ? 640 : 600 });
}

function sourceSheet(k, f) {
  const r = (s, sub, cur) => ({ leading: sourceIcon(s, 34), title: D.SRC[s].name + (cur ? ' <span class="pref-b">Current</span>' : ''), sub, trailing: cur ? '' : k.button('Switch', { style: 'tinted', small: true }) });
  const body = k.list([
    { header: 'Reading from', rows: [r('comix', '112 chapters · updated today', true)] },
    { header: 'Also found on', rows: [r('mangadex', '109 chapters · updated 2 days ago · 98% match'), r('example1', '110 chapters · updated yesterday · 91% match')] },
    { header: 'When switching', footer: 'Tracking always moves with the title.', rows: [{ title: 'Keep read chapters', toggle: true }, { title: 'Keep folders', toggle: true }, { title: 'Delete old downloads', toggle: false }] },
  ]);
  return k.sheet(f, { title: 'Change source', leading: 'close', trailing: false, body, height: f.type === 'phone' ? 700 : 620 });
}

module.exports = {
  manga: { id: 'M1', name: 'Title details', group: 'Title', desc: 'Cover, metadata, source + tracker state, quick actions (folder, tracking, upscale, browser), description, tags, Continue button and chapter list. Opening it pulls this title from the tracker.', render: (k, f) => details(k, f) },
  mangaNew: { id: 'M2', name: 'Title details — not in library', group: 'Title', desc: 'Same page for a title found in Browse/Search. “Add” puts it in the library and on the preferred tracker.', render: (k, f) => details(k, f, { id: 'spring', inLib: false, desc: 'Transfer student Haru joins Koen High in spring and lands the seat next to the student council president, who has a secret she would rather nobody saw.' }) },
  chapterMenu: { id: 'M3', name: 'Chapter actions', group: 'Title', desc: 'Long-press / right-click on a chapter.', render: (k, f) => details(k, f, { overlay: k.contextMenu(f, { at: f.type === 'phone' ? { x: 90, y: 470 } : { x: k.K === 'win' ? 900 : 720, y: 300 }, header: { id: 'ashen', title: 'Ch. 110 · Old Wounds', sub: 'Dec 2 · Comix Official' }, items: [{ icon: 'check', label: 'Mark as read' }, { icon: 'checkCircle', label: 'Mark previous as read' }, { icon: 'bookmark', label: 'Bookmark' }, { sep: true }, { icon: 'download', label: 'Download' }, { icon: 'upscale', label: 'Download upscaled' }, { sep: true }, { icon: 'share', label: 'Share link' }, { icon: 'web', label: 'Open in browser' }] }) }) },
  chapterSelect: { id: 'M4', name: 'Chapter multi-select', group: 'Title', desc: 'Bulk mark read/unread, download, download upscaled, delete downloads.', render: (k, f) => details(k, f, { sel: [1, 2, 3, 4] }) },
  chapterFilter: { id: 'M5', name: 'Chapter filter & sort', group: 'Title', desc: 'Filter by unread/downloaded/upscaled/bookmarked and scanlator; sort; title vs number display.', render: (k, f) => details(k, f, { overlay: k.sheet(f, { title: 'Chapters', trailing: 'Done', height: f.type === 'phone' ? 660 : 600, body: k.list([
    { header: 'Show', rows: [{ title: 'Unread', check: true }, { title: 'Downloaded', check: false }, { title: 'Upscaled', check: false }, { title: 'Bookmarked', check: false }] },
    { header: 'Sort', rows: [{ title: 'Source order', check: true }, { title: 'Chapter number', check: false }, { title: 'Upload date', check: false }] },
    { header: 'Groups', rows: [{ title: 'Comix Official', toggle: true }, { title: 'Lantern Scans', toggle: true }] },
  ]) }) }) },
  tracking: { id: 'M6', name: 'Tracking sheet', group: 'Title', desc: 'Preferred tracker card (automatic, read-only summary) and other trackers (manual Edit / Track / Connect), with an out-of-date hint.', render: (k, f) => details(k, f, { overlay: trackingSheet(k, f) }) },
  trackerEdit: { id: 'M7', name: 'Edit a manual tracker', group: 'Title', desc: 'Status, chapters (prefilled with Comicly progress), score, dates. Nothing is sent until Save.', render: (k, f) => details(k, f, { overlay: trackerEdit(k, f) }) },
  trackerSearch: { id: 'M8', name: 'Track on another tracker', group: 'Title', desc: 'Find the matching entry on a non-preferred tracker.', render: (k, f) => details(k, f, { overlay: trackerSearch(k, f) }) },
  addToLibrary: { id: 'M9', name: 'Add to library', group: 'Title', desc: 'Pick the tracker status (= tracker folder) plus any of your folders. Also used for “Move to folder”.', render: (k, f) => details(k, f, { id: 'spring', inLib: false, desc: 'Transfer student Haru joins Koen High in spring and lands the seat next to the student council president, who has a secret she would rather nobody saw.', overlay: folderSheet(k, f) }) },
  changeSource: { id: 'M10', name: 'Change source', group: 'Title', desc: 'Switch the source a title reads from (single-title migration). Progress, folders and tracking carry over.', render: (k, f) => details(k, f, { overlay: sourceSheet(k, f) }) },
  removeTitle: { id: 'M11', name: 'Remove from library', group: 'Title', desc: 'Removing never touches the tracker unless you choose so.', render: (k, f) => details(k, f, { overlay: k.dialog(f, { title: 'Remove Ashen Crown?', text: 'It stays on your AniList list. 4 downloaded chapters will be deleted from this device.', buttons: [{ label: 'Remove from library', style: 'danger' }, { label: 'Remove here and on AniList' }, { label: 'Cancel' }] }) }) },
  chapterRows, details,
};
