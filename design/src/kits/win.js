// Windows kit — WinUI 3 / Fluent 2 (Mica, NavigationView, SettingsCard, ContentDialog, MenuFlyout).
const { esc, j, when, st, icon: ic, cover, appLogo, D } = require('../common');
const K = 'win';
const I = (n, o = {}) => ic(K, n, o);

const NAV = [
  { id: 'library', label: 'Library', icon: 'library' },
  { id: 'updates', label: 'Updates', icon: 'bell', badge: 12 },
  { id: 'downloads', label: 'Downloads', icon: 'download' },
  { id: 'browse', label: 'Browse', icon: 'browse' },
  { id: 'history', label: 'History', icon: 'history' },
  { id: 'search', label: 'Search', icon: 'search' },
];

function titleBar(f, o = {}) {
  const compact = f.type === 'compact';
  return `<div class="w-tb">${o.back || compact ? `<span class="w-tbb">${I('left', { size: 16 })}</span>` : ''}${compact ? `<span class="w-tbb">${I('list', { size: 16 })}</span>` : ''}${appLogo(18, 4)}<span class="w-tbt">Comicly</span>${o.noSearch ? '<span style="flex:1"></span>' : compact ? `<span style="flex:1"></span><span class="w-tbb">${I('search', { size: 15 })}</span>` : `<span style="flex:1"></span><span class="w-tbs">${I('search', { size: 14 })}<span>Search titles, sources, settings</span><kbd>Ctrl+K</kbd></span><span style="flex:1"></span>`}<span class="w-cap">${I('minimize', { size: 14 })}</span><span class="w-cap">${I('maximize', { size: 12 })}</span><span class="w-cap x">${I('close', { size: 14 })}</span></div>`;
}
function statusBar() { return ''; }
function frame(f, inner, o = {}) {
  return `<div class="dev win ${f.type} t-${o.theme || 'dark'}" style="width:${f.w}px;height:${f.h}px;${o.bg ? `background:${o.bg}` : ''}">${o.noTitle ? '' : titleBar(f, { noSearch: o.noSearch, back: o.back })}${inner}</div>`;
}
function navPane(f, o) {
  const lib = o.tab === 'library';
  const fold = lib && o.folders !== undefined ? o.folders : D.FOLDERS.slice(0, 8);
  const item = (t, on, sub) => `<div class="w-ni ${on ? 'on' : ''} ${sub ? 'sub' : ''}">${on ? '<i class="w-pill"></i>' : ''}${t.trk ? `<span class="w-fi">${t.trk}</span>` : I(t.icon, { size: 18, filled: on && !sub })}<span>${t.label}</span>${t.badge ? `<em class="w-nb">${t.badge}</em>` : t.count !== undefined ? `<em>${t.count}</em>` : ''}${t.chev ? I(t.chev, { size: 12 }) : ''}</div>`;
  const folders = lib ? fold.map(fd => item({ label: fd.name, count: D.folderCount(fd.id), trk: fd.tracker ? I('tracker', { size: 14 }) : I('folder', { size: 14 }) }, o.folder === fd.id, true)).join('') : '';
  return `<div class="w-nav"><div class="w-ni ham">${I('list', { size: 18 })}</div>${item({ ...NAV[0], chev: lib ? 'up' : 'down' }, lib && !o.folder)}${folders}${NAV.slice(1).map(n => item(n, o.tab === n.id)).join('')}<div style="flex:1"></div>${item({ id: 'settings', label: 'Settings', icon: 'settings' }, o.tab === 'settings')}</div>`;
}
function cmdBar(acts) {
  if (!acts || !acts.length) return '';
  return `<div class="w-cmd">${acts.map(a => `<span class="w-cb ${a.primary ? 'pri' : ''}">${a.icon ? I(a.icon, { size: 16 }) : ''}${a.label && (a.icon !== 'more') ? `<span>${esc(a.label)}</span>` : ''}</span>`).join('')}</div>`;
}

function app(f, o) {
  const compact = f.type === 'compact';
  const left = compact || o.noTabs ? 0 : 300;
  const crumbs = o.breadcrumb ? `<div class="w-crumb">${o.breadcrumb.map((c, i) => `<span class="${i === o.breadcrumb.length - 1 ? 'cur' : ''}">${esc(c)}</span>`).join(I('right', { size: 14 }))}</div>` : '';
  const head = o.noNav ? '' : `<div class="w-ph">${o.back && !o.breadcrumb ? `<span class="w-back">${I('left', { size: 16 })}</span>` : ''}${crumbs || (o.title ? `<div class="w-pt"><h1>${esc(o.title)}</h1>${o.subtitle ? `<div class="w-pst">${o.subtitle}</div>` : ''}</div>` : '<span style="flex:1"></span>')}${o.leading && o.leading.length ? o.leading.map(l => `<span class="w-btn sm">${esc(l.label || '')}</span>`).join('') : ''}${cmdBar(o.actions)}</div>`;
  const search = o.search ? `<div class="w-searchrow">${searchField(o.search.placeholder, o.search)}</div>` : '';
  const content = `<div class="w-content" style="left:${left}px">${head}${search}${o.header ? `<div class="w-hdr">${o.header}</div>` : ''}<div class="w-body">${o.body || ''}</div></div>`;
  const bottom = o.bottomBar ? `<div class="w-bottombar" style="left:${left}px">${o.bottomBar}</div>` : '';
  const fab = o.fab ? `<div class="w-fab">${I(o.fab.icon, { size: 16, filled: true })}<span>${esc(o.fab.label)}</span><kbd>R</kbd></div>` : '';
  const overlay = o.overlay ? `<div class="ovl w-ovl">${o.overlay}</div>` : '';
  return frame(f, j(!compact && !o.noTabs ? navPane(f, o) : '', content, fab, bottom, overlay), { theme: o.theme, back: o.back });
}

function searchField(ph, o = {}) {
  return `<div class="w-search ${o.focused ? 'foc' : ''}"><span class="${o.value ? 'v' : ''}">${esc(o.value || ph)}</span>${o.value ? I('close', { size: 14 }) : ''}${I(o.icon || 'search', { size: 15 })}</div>`;
}
function toggle(on) { return `<span class="w-tg"><span class="w-tgl">${on ? 'On' : 'Off'}</span><span class="w-sw ${on ? 'on' : ''}"><i></i></span></span>`; }
function combo(v) { return `<span class="w-combo">${esc(v)}${I('down', { size: 12 })}</span>`; }

function row(r, o = {}) {
  if (r.custom) return `<div class="w-card custom">${r.custom}</div>`;
  const lead = r.leading ? r.leading : r.icon ? `<span class="w-ricon">${I(r.icon, { size: 20 })}</span>` : '';
  let trail = '';
  if (r.toggle !== undefined) trail = toggle(r.toggle);
  else if (r.check !== undefined) trail = r.check ? `<span class="w-chk">${I('check', { size: 16 })}</span>` : '';
  else trail = j(r.value !== undefined ? `<span class="w-rval">${r.value}</span>` : '', r.trailing || '', r.menu ? combo(r.menu) : '', r.nav || r.chevron ? `<span class="w-chev">${I('right', { size: 14 })}</span>` : '');
  return `<div class="w-card ${r.active ? 'act' : ''} ${r.danger ? 'danger' : ''} ${r.tint ? 'tint' : ''} ${r.disabled ? 'dis' : ''} ${r.sub ? 'two' : ''}">${lead}<div class="w-rmain"><div class="w-rt">${r.title}</div>${r.sub ? `<div class="w-rs">${r.sub}</div>` : ''}</div>${trail}</div>`;
}
function list(groups, o = {}) {
  return `<div class="w-list ${o.settings ? 'cards' : 'joined'} ${o.plain ? 'plain' : ''}">${groups.map(g => `<div class="w-grp">${g.header ? `<div class="w-gh">${g.header}</div>` : ''}<div class="w-gc">${g.rows.map(r => typeof r === 'string' ? r : row(r, o)).join('')}</div>${g.footer ? `<div class="w-gf">${g.footer}</div>` : ''}</div>`).join('')}</div>`;
}
function button(label, o = {}) {
  const map = { pri: 'acc', tinted: 'std', glass: 'std', plain: 'link', danger: 'std danger' };
  return `<span class="w-btn ${map[o.style || 'glass'] || 'std'} ${o.small ? 'sm' : ''} ${o.full ? 'full' : ''}">${o.icon ? I(o.icon, { size: 16 }) : ''}${label ? `<span>${esc(label)}</span>` : ''}</span>`;
}
const iconBtn = (n) => `<span class="w-btn std sq">${I(n, { size: 16 })}</span>`;
function segmented(opts, sel, o = {}) { return `<div class="w-seg ${o.full ? 'full' : ''}">${opts.map((x, i) => `<span class="${i === sel ? 'on' : ''}">${x.icon ? I(x.icon, { size: 16 }) : ''}${x.label ?? x}</span>`).join('')}</div>`; }
function chips(items, sel = [], o = {}) {
  return `<div class="w-chips ${o.wrap ? 'wrap' : ''}" style="${o.pad === false ? '' : 'padding:0 36px'}">${items.map((x, i) => `<span class="w-chip ${sel.includes(i) ? 'on' : ''} ${(o.exclude || []).includes(i) ? 'ex' : ''}">${x.icon ? I(x.icon, { size: 14 }) : ''}${esc(x.label ?? x)}${x.count !== undefined ? `<em>${x.count}</em>` : ''}</span>`).join('')}</div>`;
}
function tabsRow(items, sel) { return `<div class="w-selector">${items.map((x, i) => `<span class="${i === sel ? 'on' : ''}">${esc(x.label ?? x)}${x.count !== undefined ? `<em>${x.count}</em>` : ''}</span>`).join('')}</div>`; }
function slider(v) { return `<div class="w-slider"><i style="width:${v * 100}%"></i><b style="left:${v * 100}%"></b></div>`; }
function progressBar(v) { return `<div class="w-prog"><i style="width:${v * 100}%"></i></div>`; }
function sectionTitle(t, action) { return `<div class="w-sect"><h3>${t}</h3>${action ? `<span>${action === true ? 'See all' : action}</span>` : ''}</div>`; }
function badge(t, tone = '') { return `<span class="w-badge ${tone}">${t}</span>`; }
function banner(o) { return `<div class="w-info ${o.tone || ''}"><span class="w-ii">${I(o.icon || 'info', { size: 16, filled: true })}</span><div><b>${o.title}</b> ${o.text || ''}</div>${o.action ? button(o.action, { small: true }) : ''}${I('close', { size: 14 })}</div>`; }
function card(html, o = {}) { return `<div class="w-card block" style="${o.style || ''}">${html}</div>`; }
function emptyState(o) { return `<div class="w-empty"><span class="w-empty-i">${I(o.icon, { size: 40 })}</span><h3>${o.title}</h3><p>${o.text}</p><div class="w-empty-b">${o.action ? button(o.action, { style: 'pri' }) : ''}${o.action2 ? button(o.action2) : ''}</div>${o.link ? `<span class="w-link">${esc(o.link)}</span>` : ''}</div>`; }
function paneHeader(t, o = {}) { return `<div class="w-paneh ${o.large ? 'lg' : ''}">${o.large ? `<h1>${esc(t)}</h1>` : `<b>${esc(t)}</b>`}${cmdBar(o.actions)}</div>`; }
function split(left, right, o = {}) { return `<div class="w-split"><div class="w-spl" style="width:${o.leftW || 420}px">${left}</div><div class="w-spr">${right}</div></div>`; }

// overlays
function sheet(f, o) {
  if (o.side) return `<div class="w-sidepane" style="width:${o.width || 380}px"><div class="w-sph"><b>${esc(o.title)}</b>${I('close', { size: 16 })}</div><div class="w-spb">${o.body}</div></div>`;
  const w = o.width || 600;
  const h = Math.min(o.height || 600, f.h - 110);
  const left = f.type === 'compact' ? 20 : (f.w - w) / 2 + 150;
  const ww = f.type === 'compact' ? f.w - 40 : w;
  const prim = o.trailing ? (typeof o.trailing === 'string' ? o.trailing : 'OK') : null;
  return `<div class="scrim w"></div><div class="w-dlg" style="left:${left}px;width:${ww}px;top:${(f.h - h) / 2 + 20}px;height:${h}px"><div class="w-dlgh"><b>${esc(o.title || '')}</b>${o.leading === false ? '' : `<span class="w-x">${I('close', { size: 16 })}</span>`}</div><div class="w-dlgc">${o.body}</div><div class="w-dlgf">${prim ? button(prim, { style: 'pri' }) : ''}${button(prim ? 'Cancel' : 'Close')}</div></div>`;
}
function menuHtml(items, o = {}) {
  return `<div class="w-menu" style="width:${o.width || 280}px">${items.map(it => {
    if (it.sep) return '<div class="w-msep"></div>';
    if (it.title) return `<div class="w-mtitle">${esc(it.title)}</div>`;
    return `<div class="w-mi ${it.danger ? 'danger' : ''}"><span class="w-mic">${it.check ? I('check', { size: 16 }) : it.icon ? I(it.icon, { size: 16 }) : ''}</span><span class="w-ml">${esc(it.label)}</span>${it.value ? `<span class="w-mv">${esc(it.value)}</span>` : ''}${it.kb ? `<kbd>${it.kb}</kbd>` : ''}${it.sub ? I('right', { size: 12 }) : ''}</div>`;
  }).join('')}</div>`;
}
function menu(f, o) { const pos = o.at ? `left:${o.at.x}px;top:${o.at.y}px` : `right:${o.right ?? 30}px;top:${o.top ?? 130}px`; return `<div class="w-mwrap" style="${pos}">${menuHtml(o.items, o)}</div>`; }
function contextMenu(f, o) {
  const x = o.at ? o.at.x : (f.type === 'compact' ? 120 : 600), y = o.at ? o.at.y : 260;
  return `<div class="w-mwrap" style="left:${x}px;top:${y}px">${menuHtml(o.header ? o.items : o.items, { width: 290 })}</div><div class="w-cursor" style="left:${x - 4}px;top:${y - 6}px"><svg width="16" height="22" viewBox="0 0 16 22"><path d="M1 1 L1 17 L5 13 L8 20 L11 19 L8 12 L14 12 Z" fill="#fff" stroke="#000" stroke-width="1.2"/></svg></div>`;
}
function dialog(f, o) {
  const w = 460, left = f.type === 'compact' ? 30 : (f.w - w) / 2 + 150;
  return `<div class="scrim w"></div><div class="w-dlg auto" style="left:${left}px;width:${f.type === 'compact' ? f.w - 60 : w}px;top:${f.h * 0.3}px"><div class="w-dlgh"><b>${o.title}</b></div><div class="w-dlgc"><p>${o.text}</p>${o.body || ''}</div><div class="w-dlgf ${o.buttons.length > 2 ? 'three' : ''}">${o.buttons.map(b => `<span class="w-btn ${b.style === 'pri' ? 'acc' : b.style === 'danger' ? 'std danger' : 'std'}"><span>${esc(b.label)}</span></span>`).join('')}</div></div>`;
}
function toast(f, text, o = {}) { return `<div class="w-toast">${text}${o.action ? `<b>${o.action}</b>` : ''}</div>`; }
function selectionBar(items) { return `<div class="w-selbar">${items.map(x => `<span class="${x.danger ? 'danger' : ''}">${I(x.icon, { size: 16 })}<b>${esc(x.label)}</b></span>`).join('')}</div>`; }
function readerChrome(f, o) {
  return `<div class="wr-top"><span class="w-btn std sq">${I('left', { size: 16 })}</span><div class="wr-t"><b>${esc(o.title)}</b><span>${esc(o.sub)}</span></div>${o.upscale === 'on' ? `<span class="wr-chip up">${I('upscale', { size: 14 })} 2× · NPU (Windows ML)</span>` : ''}<span class="wr-chip">${I('pages', { size: 14 })} ${o.mode}</span><span class="w-btn std sq">${I('list', { size: 16 })}</span><span class="w-btn std sq">${I('readerSettings', { size: 16 })}</span><span class="w-btn std sq">${I('maximize', { size: 14 })}</span></div>
  <div class="wr-bot" style="${f.type === 'compact' ? 'left:16px;right:16px' : `left:${(f.w - 720) / 2}px;width:720px`}"><span class="w-btn std sq">${I('prev', { size: 16 })}</span><span class="wr-n">${o.page}</span>${slider(o.page / o.total)}<span class="wr-n">${o.total}</span><span class="w-btn std sq">${I('next', { size: 16 })}</span></div><div class="wr-keys" style="${f.type === 'compact' ? 'display:none' : ''}"><kbd>←</kbd><kbd>→</kbd> turn pages <kbd>[</kbd><kbd>]</kbd> chapters <kbd>F11</kbd> full screen <kbd>U</kbd> upscale</div>`;
}
function readerMini(f, o) { return `<div class="wr-mini">${o.upscale ? `<span class="wr-chip up">${I('upscale', { size: 13 })} 2×</span>` : ''}<span>${esc(o.text)}</span></div>`; }

module.exports = { K, I, statusBar, frame, app, list, row, button, iconBtn, segmented, chips, tabsRow, toggle, searchField, slider, progressBar, sectionTitle, badge, banner, card, emptyState, paneHeader, split, sheet, menu, menuHtml, contextMenu, dialog, toast, selectionBar, readerChrome, readerMini, combo, cover: (m, o = {}) => cover(m, { ...o, kit: K }) };
