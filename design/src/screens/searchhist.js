const { esc, j, when, trackerLogo, sourceIcon, cover, coverGrid, D } = require('../common');
const thumb = (k, id, w = 44) => cover(D.BY[id], { w, radius: 6, kit: k.K });

function resultsRow(k, f, title, ids, note) {
  const w = f.type === 'phone' ? 104 : 120;
  return k.sectionTitle(title, note || true) + (ids.length ? `<div class="hrow">${ids.map(id => cover(D.BY[id], { w, radius: 8, below: true, sub: id === 'ashen' ? 'In library' : `${D.BY[id].ch} ch.`, kit: k.K })).join('')}</div>` : `<div class="noresult">No results</div>`);
}

function historyRows(k, f) {
  const r = (id, ch, page, time, prog) => ({ leading: cover(D.BY[id], { w: f.type === 'phone' ? 46 : 50, radius: 6, kit: k.K, progress: prog }), title: esc(D.BY[id].title), sub: `Ch. ${ch} · page ${page} · ${time}`, trailing: k.iconBtn('play', { small: true }) });
  return k.list([
    { header: 'Today', rows: [r('ashen', 97, '36 of 36', '10:42', 1), r('ninth', 418, '22 of 40', '09:15', .55), r('orchard', 99, '12 of 60', '08:03', .2)] },
    { header: 'Yesterday', rows: [r('janitor', 151, '18 of 18', '23:40', 1), r('dragon', 88, '30 of 31', '21:12', .95), r('iron', 132, '41 of 41', '19:55', 1)] },
    { header: 'Saturday, Dec 12', rows: [r('velvet', 66, '20 of 24', '16:30', .8), r('kaiju', 29, '19 of 19', '14:02', 1), r('lantern', 12, '8 of 22', '11:47', .35)] },
  ]);
}

const histApp = (k, f, overlay) => k.app(f, { tab: 'history', title: 'History', large: true, actions: [{ icon: 'trash', label: 'Clear history' }], search: { placeholder: 'Search history' }, body: historyRows(k, f), overlay });

module.exports = {
  search: { id: 'S1', name: 'Global search — results', group: 'Search', desc: 'Searches the library, every installed source (preferred source first) and the preferred tracker in parallel. Rows fill in as sources answer.', render: (k, f) => k.app(f, { tab: 'search', title: 'Search', large: f.type !== 'phone', search: { placeholder: 'Titles, authors, tags', value: 'ashen', focused: false }, header: k.chips([{ label: 'All' }, { label: 'Library' }, { label: 'Comix' }, { label: 'MangaDex' }, { label: 'AniList' }], [0]), body:
    resultsRow(k, f, 'In your library', ['ashen'], ' ') + resultsRow(k, f, `${sourceIcon('comix', 20)} Comix`, ['ashen', 'doom', 'iron', 'wolves', 'neon', 'frost']) + resultsRow(k, f, `${sourceIcon('mangadex', 20)} MangaDex`, ['ashen', 'bakery', 'carto', 'spring', 'ocean']) + resultsRow(k, f, `${trackerLogo('anilist', 20)} On AniList`, ['ashen', 'doom', 'velvet', 'kaiju']) }) },
  searchHome: { id: 'S2', name: 'Search — start', group: 'Search', desc: 'Recent searches and where to search. Typing starts S1.', render: (k, f) => k.app(f, { tab: 'search', title: 'Search', large: true, search: { placeholder: 'Titles, authors, tags', focused: true }, body: k.list([
    { header: 'Search in', rows: [{ custom: k.chips([{ label: 'All sources' }, { label: 'Comix' }, { label: 'MangaDex' }, { label: 'Library' }, { label: 'AniList' }], [0], { wrap: true, pad: false }) }] },
    { header: 'Recent', rows: ['ashen crown', 'blade ninth sky', 'kaiju', 'lantern keeper', 'romance webtoon'].map(t => ({ icon: 'history', title: t, trailing: k.I('close', { size: 16 }) })) },
    { rows: [{ title: 'Clear recent searches', tint: true }] },
  ]) }) },
  history: { id: 'H1', name: 'History', group: 'History', desc: 'Reading history by day with page progress. Tap resumes at the exact page (stored on this device).', render: (k, f) => histApp(k, f) },
  historyMenu: { id: 'H2', name: 'History item actions', group: 'History', desc: 'Resume, open title, remove one entry, or everything for that title. Clearing all asks first.', render: (k, f) => histApp(k, f, k.contextMenu(f, { at: f.type === 'phone' ? { x: 70, y: 300 } : { x: k.K === 'win' ? 700 : 600, y: 230 }, header: { id: 'ninth', title: 'Blade of the Ninth Sky', sub: 'Ch. 418 · page 22 of 40' }, items: [{ icon: 'play', label: 'Resume', sub2: 'Ch. 418 · page 22' }, { icon: 'read', label: 'Open title' }, { sep: true }, { icon: 'close', label: 'Remove this entry' }, { icon: 'trash', label: 'Remove all for this title', danger: true }] })) },
};
