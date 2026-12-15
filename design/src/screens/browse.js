const { esc, j, when, trackerLogo, sourceIcon, cover, coverGrid, D } = require('../common');

const srcRow = (k, s, extra = {}) => ({ leading: sourceIcon(s, 34), title: `${s.name}${extra.pref ? ` <span class="pref-b">${k.I('star', { size: 11, filled: true })} Preferred</span>` : ''}`, sub: `${s.lang} · v${s.version} · ${s.host}`, ...extra });
const thumb = (k, id, w = 44) => cover(D.BY[id], { w, radius: 6, kit: k.K });
const gcols = (k, f) => f.type === 'phone' ? 3 : f.type === 'compact' ? 3 : k.K === 'win' ? 7 : 6;

function browseBody(k, f) {
  const S = D.SRC;
  return k.list([
    { header: 'Installed', rows: [srcRow(k, S.comix, { pref: true, nav: true }), srcRow(k, S.mangadex, { nav: true })] },
    { header: 'Updates', rows: [srcRow(k, S.mangadex, { sub: 'v1.4.2 → v1.4.3 · Comicly Official', trailing: k.button('Update', { style: 'tinted', small: true }) })] },
    { header: 'Available · Comicly Official', footer: '1 adult source hidden · change in Settings › Source Lists', rows: [S.example1, S.example2, S.example3].map(s => srcRow(k, s, { trailing: k.button('Get', { style: 'glass', small: true }) })) },
  ]);
}

function sourceHome(k, f) {
  const c = gcols(k, f);
  const feat = `<div class="feat">${['ashen', 'orchard', 'ninth'].slice(0, f.type === 'phone' || f.type === 'compact' ? 1 : 3).map(id => { const m = D.BY[id]; return `<div class="feat-c"><img src="covers/${id}.svg" class="feat-bg"><div class="feat-in">${cover(m, { w: f.type === 'phone' || f.type === 'compact' ? 92 : 100, radius: 8, kit: k.K })}<div class="feat-t"><small>Trending #${id === 'ashen' ? 1 : id === 'orchard' ? 2 : 3}</small><b>${m.title}</b><span>${m.tags.join(' · ')}</span><span>${m.status} · ${m.ch} chapters</span></div></div></div>`; }).join('')}</div>`;
  const row = ids => `<div class="hrow">${ids.map(id => cover(D.BY[id], { w: f.type === 'phone' ? 112 : 128, radius: 8, below: true, sub: `Ch. ${D.BY[id].ch}`, kit: k.K })).join('')}</div>`;
  return feat + k.sectionTitle('Latest updates', true) + row(['janitor', 'dragon', 'kaiju', 'velvet', 'iron', 'neon', 'bakery', 'carto', 'spring', 'wolves']) + k.sectionTitle('Popular this week', true) + coverGrid(['frost', 'spring', 'neon', 'carto', 'wolves', 'bakery', 'ocean'].slice(0, c * 1), { cols: c, kit: k.K, gap: 10, cover: { overlay: k.K !== 'win', below: k.K === 'win', radius: 8 }, pad: k.K === 'win' ? '0 36px' : '0 16px' });
}

function filterSheet(k, f) {
  const body = k.list([
    { header: 'Sort', rows: [{ custom: k.chips([{ label: 'Popular' }, { label: 'Latest' }, { label: 'Rating' }, { label: 'Title' }, { label: 'Newest' }], [0], { wrap: true, pad: false }) }] },
    { header: 'Type', rows: [{ custom: k.chips([{ label: 'Manga' }, { label: 'Manhwa' }, { label: 'Manhua' }, { label: 'Webtoon' }], [1, 3], { wrap: true, pad: false }) }] },
    { header: 'Status', rows: [{ custom: k.chips([{ label: 'Ongoing' }, { label: 'Completed' }, { label: 'Hiatus' }], [0], { wrap: true, pad: false }) }] },
    { header: 'Genres · tap twice to exclude', rows: [{ custom: k.chips([{ label: 'Action' }, { label: 'Romance', icon: 'close' }, { label: 'Fantasy' }, { label: 'Comedy' }, { label: 'Drama' }, { label: 'Horror' }, { label: 'Isekai' }, { label: 'Sports' }, { label: 'Mystery' }, { label: 'Slice of Life' }], [0, 2], { wrap: true, pad: false, exclude: [1] }) }] },
    { rows: [{ custom: `<div class="two-btn">${k.button('Reset', { style: 'glass' })}${k.button('Show 248 results', { style: 'pri' })}</div>` }] },
  ]);
  return k.sheet(f, { title: 'Filters', body, height: f.type === 'phone' ? 700 : 640, trailing: false });
}

function webview(k, f) {
  const page = `<div class="cf"><div class="cf-bar">${k.I('lock', { size: 13 })} comix.st</div><div class="cf-body"><div class="cf-box"><b>comix.st</b><p>Verify you are human by completing the action below.</p><div class="cf-check"><span class="cf-cb"></span>Verify you are human<em>Cloudflare</em></div><small>comix.st needs to review the security of your connection before proceeding.</small></div></div></div>`;
  return k.sheet(f, { title: 'Comix', leading: 'close', trailing: { icon: 'refresh' }, height: f.type === 'phone' ? 790 : 660, body: k.banner({ tone: 'tint', icon: 'shield', title: 'Comix needs a quick browser check', text: 'Complete it and Comicly continues automatically. Cookies are kept for this source only.' }) + page });
}

module.exports = {
  browse: { id: 'B1', name: 'Browse — sources', group: 'Browse', desc: 'Installed sources (preferred source pinned), updates, and sources available from added source lists. Ships with no sources.', render: (k, f) => k.app(f, { tab: 'browse', title: 'Browse', large: true, actions: [{ icon: 'globe', label: 'Languages' }, { icon: 'sourceList', label: 'Source lists' }], search: { placeholder: 'Search sources' }, body: browseBody(k, f), grouped: true }) },
  sourceHome: { id: 'B2', name: 'Source home (Comix)', group: 'Browse', desc: 'Source landing page with listings (Popular / Latest / New / Completed), featured items and grids. Content comes from the WASM source.', render: (k, f) => k.app(f, { tab: 'browse', title: 'Comix', back: true, actions: [{ icon: 'search', label: 'Search' }, { icon: 'filter', label: 'Filters' }, { icon: 'web', label: 'Open in browser' }, { icon: 'more', label: 'More' }], header: k.tabsRow([{ label: 'Home' }, { label: 'Popular' }, { label: 'Latest' }, { label: 'New' }, { label: 'Completed' }], 0), body: sourceHome(k, f) }) },
  sourceSearch: { id: 'B3', name: 'Source search & filters', group: 'Browse', desc: 'Search inside one source with its own filters (sort, type, status, include/exclude genres).', render: (k, f) => k.app(f, { tab: 'browse', title: 'Comix', back: true, search: { placeholder: 'Search Comix', value: 'blade' }, actions: [{ icon: 'filter', label: 'Filters' }], body: coverGrid(['ninth', 'iron', 'ashen', 'neon', 'frost', 'janitor'], { cols: gcols(k, f), kit: k.K, gap: 10, cover: { overlay: k.K !== 'win', below: k.K === 'win', radius: 8 }, pad: k.K === 'win' ? '0 36px' : '0 16px' }), overlay: filterSheet(k, f) }) },
  sourceSettings: { id: 'B4', name: 'Source settings', group: 'Browse', desc: 'Per-source info and options: preferred source, language, image quality, content rating, login via browser, cookies, uninstall.', render: (k, f) => k.app(f, { tab: 'browse', title: 'Comix', back: true, grouped: true, body: k.list([
    { rows: [{ custom: `<div class="src-hero">${sourceIcon('comix', 60)}<div><b>Comix</b><span>comix.st · English · v1.0.0</span><span>From Comicly Official</span></div></div>` }] },
    { header: 'Matching', footer: 'Titles that come from your tracker are searched here first.', rows: [{ title: 'Preferred source', toggle: true }] },
    { header: 'Options (from the source)', rows: [{ title: 'Language', menu: 'English' }, { title: 'Image quality', menu: 'Original' }, { title: 'Content rating', menu: 'Safe + Suggestive' }, { title: 'Hide titles already in library', toggle: false }] },
    { header: 'Account & network', rows: [{ title: 'Log in through browser', nav: true, sub: 'Some sources unlock more chapters when signed in' }, { title: 'Clear cookies', tint: true }] },
    { rows: [{ title: 'Uninstall Comix', danger: true }] },
  ]) }) },
  sourceLists: { id: 'B5', name: 'Add a source list', group: 'Browse', desc: 'Paste a list URL. Any Aidoku-compatible list works. Comicly Official hosts Comix.', render: (k, f) => k.app(f, { tab: 'browse', title: 'Source Lists', back: true, grouped: true, actions: [{ icon: 'add', label: 'Add' }], body: k.list(require('./settings').G.lists(k, f)) }) },
  webview: { id: 'B6', name: 'Browser check (Cloudflare)', group: 'Browse', desc: 'In-app browser for challenges and logins. Closes itself once the source works again.', render: (k, f) => k.app(f, { tab: 'browse', title: 'Comix', back: true, body: sourceHome(k, f), overlay: webview(k, f) }) },
  gcols, srcRow,
};
