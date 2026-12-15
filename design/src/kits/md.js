// Android kit — Material 3 (Expressive) with a static lime scheme, Jetpack Compose components.
const { esc, j, when, st, icon: ic, sb, cover, D } = require('../common');
const K = 'md';
const I = (n, o = {}) => ic(K, n, o);

const TABS = [
  { id: 'library', label: 'Library', icon: 'library' },
  { id: 'browse', label: 'Browse', icon: 'browse' },
  { id: 'history', label: 'History', icon: 'history' },
  { id: 'search', label: 'Search', icon: 'search' },
  { id: 'settings', label: 'Settings', icon: 'settings' },
];

function statusBar(f, o = {}) {
  const c = o.light ? '#fff' : 'currentColor';
  return `<div class="m-sb ${f.type}" style="color:${c}"><span>9:41</span>${f.type === 'phone' ? '<i class="m-hole"></i>' : ''}<span class="m-sbr">${sb.wifi(c)}${sb.signal(c)}<svg width="10" height="15" viewBox="0 0 10 15"><rect x="2" y="0" width="6" height="2" rx="1" fill="${c}"/><rect x="0" y="2" width="10" height="13" rx="2" fill="${c}"/></svg></span></div>`;
}
function frame(f, inner, o = {}) {
  return `<div class="dev md ${f.type} t-${o.theme || 'dark'}" style="width:${f.w}px;height:${f.h}px;${o.bg ? `background:${o.bg}` : ''}">${inner}${o.noStatus ? '' : statusBar(f, { light: o.lightStatus })}<div class="m-gest ${o.lightStatus ? 'lt' : ''}"></div></div>`;
}
const ib = (n, o = {}) => `<span class="m-ib ${o.on ? 'on' : ''} ${o.tonal ? 'tonal' : ''}">${I(n, { size: o.size || 24, filled: o.filled })}</span>`;
const iconBtn = (n, o = {}) => ib(n, { tonal: true, ...o });

function navBar(f, tab) {
  return `<div class="m-nav">${TABS.map(t => `<span class="m-ni ${t.id === tab ? 'on' : ''}"><i>${I(t.icon, { size: 24, filled: t.id === tab })}</i><b>${t.label}</b></span>`).join('')}</div>`;
}
function rail(f, o) {
  const extra = [{ id: 'updates', label: 'Updates', icon: 'bell' }, { id: 'downloads', label: 'Downloads', icon: 'download' }];
  const items = [TABS[0], extra[0], extra[1], TABS[1], TABS[2], TABS[3], TABS[4]];
  return `<div class="m-rail"><span class="m-rail-menu">${I('sidebar', { size: 24 })}</span><span class="m-rail-fab">${I('play', { size: 24, filled: true })}</span>${items.map(t => `<span class="m-ri ${t.id === o.tab ? 'on' : ''}"><i>${I(t.icon, { size: 24, filled: t.id === o.tab })}${t.id === 'updates' ? '<em>12</em>' : ''}</i><b>${t.label}</b></span>`).join('')}</div>`;
}

function topBar(f, o) {
  const lead = o.back ? ib('left') : (o.leading && o.leading.length ? o.leading.map(l => l.icon ? ib(l.icon) : ib('close')).join('') : '');
  let acts = o.actions || [];
  if (f.type === 'phone' && acts.length > 3) acts = [acts[0], acts[1], { icon: 'more' }];
  const trail = acts.map(a => a.icon ? ib(a.icon === 'more' ? 'more' : a.icon) : `<span class="m-tbtn">${esc(a.label)}</span>`).join('');
  if (o.large && o.title) {
    return `<div class="m-top lg"><div class="m-top-row">${lead}<span style="flex:1"></span>${trail}</div><div class="m-lt"><h1>${esc(o.title)}</h1>${o.subtitle ? `<div class="m-lts">${o.subtitle}</div>` : ''}</div></div>`;
  }
  return `<div class="m-top ${o.selection ? 'sel' : ''}"><div class="m-top-row">${lead}<div class="m-tt">${o.title ? `<b>${esc(o.title)}</b>` : ''}${o.subtitle ? `<small>${o.subtitle}</small>` : ''}</div>${trail}</div></div>`;
}

function app(f, o) {
  const phone = f.type === 'phone';
  const left = phone || o.noTabs ? 0 : 96;
  const top = phone ? 36 : 28;
  const search = o.search ? `<div class="m-searchrow">${searchField(o.search.placeholder, o.search)}</div>` : '';
  const content = `<div class="m-scr" style="left:${left}px"><div style="height:${top}px"></div>${o.noNav ? '' : topBar(f, o)}${search}${o.header || ''}<div class="m-body">${o.body || ''}</div><div style="height:${phone ? 110 : 40}px"></div></div>`;
  const bottom = o.bottomBar ? `<div class="m-bottombar" style="left:${left}px">${o.bottomBar}</div>` : (!o.noTabs && phone ? navBar(f, o.tab) : '');
  const fab = o.fab ? `<div class="m-fab" style="bottom:${phone ? 104 : 24}px">${I(o.fab.icon, { size: 24, filled: true })}<span>${esc(o.fab.label)}</span></div>` : '';
  const overlay = o.overlay ? `<div class="ovl">${o.overlay}</div>` : '';
  return frame(f, j(content, !phone && !o.noTabs ? rail(f, o) : '', fab, bottom, overlay), { theme: o.theme });
}

function searchField(ph, o = {}) {
  return `<div class="m-search ${o.focused ? 'foc' : ''}">${I(o.icon || 'search', { size: 22 })}<span class="${o.value ? 'v' : ''}">${esc(o.value || ph)}</span>${o.value ? I('close', { size: 20 }) : ''}</div>`;
}
function toggle(on) { return `<span class="m-sw ${on ? 'on' : ''}"><i>${on ? I('check', { size: 16 }) : ''}</i></span>`; }

function row(r) {
  if (r.custom) return `<div class="m-li custom">${r.custom}</div>`;
  const lead = r.leading ? r.leading : r.icon ? `<span class="m-licon">${I(r.icon, { size: 22 })}</span>` : '';
  let trail = '';
  if (r.toggle !== undefined) trail = toggle(r.toggle);
  else if (r.check !== undefined) trail = r.check ? `<span class="m-chk">${I('check', { size: 22 })}</span>` : '';
  else trail = j(r.value !== undefined ? `<span class="m-lval">${r.value}</span>` : '', r.trailing || '', r.menu ? `<span class="m-ldd">${esc(r.menu)} ${I('down', { size: 18 })}</span>` : '');
  const sub = r.sub ? `<div class="m-ls">${r.sub}</div>` : (r.menu && false ? '' : '');
  return `<div class="m-li ${r.active ? 'act' : ''} ${r.danger ? 'danger' : ''} ${r.tint ? 'tint' : ''} ${r.disabled ? 'dis' : ''} ${r.sub ? 'two' : ''}">${lead}<div class="m-lmain"><div class="m-lt1">${r.title}</div>${sub}</div>${trail}</div>`;
}
function list(groups, o = {}) {
  return groups.map(g => `<div class="m-grp ${o.plain ? 'plain' : ''}">${g.header ? `<div class="m-gh">${g.header}</div>` : ''}<div class="m-gc">${g.rows.map(r => typeof r === 'string' ? r : row(r)).join('')}</div>${g.footer ? `<div class="m-gf">${g.footer}</div>` : ''}</div>`).join('');
}
function button(label, o = {}) {
  const map = { pri: 'filled', tinted: 'tonal', glass: 'outlined', plain: 'text', danger: 'err' };
  return `<span class="m-btn ${map[o.style || 'glass'] || o.style} ${o.small ? 'sm' : ''} ${o.full ? 'full' : ''}">${o.icon ? I(o.icon, { size: o.small ? 18 : 20 }) : ''}${label ? `<span>${esc(label)}</span>` : ''}</span>`;
}
function segmented(opts, sel, o = {}) {
  return `<div class="m-seg ${o.full ? 'full' : ''}">${opts.map((x, i) => `<span class="${i === sel ? 'on' : ''}">${i === sel ? I('check', { size: 18 }) : x.icon ? I(x.icon, { size: 18 }) : ''}${x.label ?? x}</span>`).join('')}</div>`;
}
function chips(items, sel = [], o = {}) {
  return `<div class="m-chips ${o.wrap ? 'wrap' : ''}" style="${o.pad === false ? '' : 'padding:0 16px'}">${items.map((x, i) => { const on = sel.includes(i), ex = (o.exclude || []).includes(i); return `<span class="m-chip ${on ? 'on' : ''} ${ex ? 'ex' : ''}">${on ? I('check', { size: 18 }) : ex ? I('close', { size: 18 }) : x.icon ? I(x.icon, { size: 18 }) : ''}${esc(x.label ?? x)}${x.count !== undefined ? `<em>${x.count}</em>` : ''}</span>`; }).join('')}</div>`;
}
function tabsRow(items, sel, o = {}) {
  return `<div class="m-tabs">${items.map((x, i) => `<span class="${i === sel ? 'on' : ''}">${esc(x.label ?? x)}${x.count !== undefined ? `<em>${x.count}</em>` : ''}</span>`).join('')}</div>`;
}
function slider(v) { return `<div class="m-slider"><i style="width:calc(${v * 100}% - 6px)"></i><b style="left:${v * 100}%"></b><u style="left:calc(${v * 100}% + 6px)"></u></div>`; }
function progressBar(v) { return `<div class="m-prog"><i style="width:${v * 100}%"></i></div>`; }
function sectionTitle(t, action) { return `<div class="m-sect"><h3>${t}</h3>${action ? `<span>${action === true ? I('arrowRight', { size: 22 }) : action}</span>` : ''}</div>`; }
function badge(t, tone = '') { return `<span class="m-badge ${tone}">${t}</span>`; }
function banner(o) { return `<div class="m-banner ${o.tone || ''}">${o.icon ? `<span class="m-bic">${I(o.icon, { size: 22 })}</span>` : ''}<div style="flex:1"><b>${o.title}</b>${o.text ? `<div>${o.text}</div>` : ''}</div>${o.action ? `<span class="m-btn text sm"><span>${o.action}</span></span>` : ''}</div>`; }
function card(html, o = {}) { return `<div class="m-card" style="${o.style || ''}">${html}</div>`; }
function emptyState(o) {
  return `<div class="m-empty"><span class="m-empty-i">${I(o.icon, { size: 40 })}</span><h3>${o.title}</h3><p>${o.text}</p>${o.action ? button(o.action, { style: 'pri' }) : ''}${o.action2 ? `<div style="height:10px"></div>${button(o.action2, { style: 'glass' })}` : ''}${o.link ? `<div style="height:6px"></div>${button(o.link, { style: 'plain' })}` : ''}</div>`;
}
function paneHeader(t, o = {}) {
  return `<div class="m-pane-h ${o.large ? 'lg' : ''}">${o.back ? ib('left') : ''}${o.large ? `<h1>${esc(t)}</h1>` : `<b>${esc(t)}</b>`}<span style="flex:1"></span>${(o.actions || []).map(a => a.icon ? ib(a.icon) : `<span class="m-tbtn">${esc(a.label)}</span>`).join('')}</div>`;
}
function split(left, right, o = {}) { return `<div class="m-split ${o.detail ? 'detail' : ''}"><div class="m-spl" style="width:${o.leftW || 400}px">${left}</div><div class="m-spr">${right}</div></div>`; }

// overlays
function sheet(f, o) {
  const phone = f.type === 'phone';
  const h = o.height || 600;
  const pos = phone ? `left:0;right:0;bottom:0;height:${h}px` : o.side ? `right:12px;top:12px;bottom:12px;width:${o.width || 420}px` : `left:${(f.w - 640) / 2 + 48}px;width:640px;bottom:0;height:${Math.min(h, f.h - 60)}px`;
  const lead = o.leading === false ? '' : ib(o.leading === 'close' || !o.leading ? 'close' : o.leading);
  const trail = o.trailing ? (typeof o.trailing === 'string' ? `<span class="m-btn filled sm"><span>${esc(o.trailing)}</span></span>` : ib(o.trailing.icon)) : '';
  return `<div class="scrim"></div><div class="m-sheet ${o.side ? 'side' : ''}" style="${pos}">${o.side ? '' : '<div class="m-handle"></div>'}<div class="m-shh">${lead}<b>${esc(o.title || '')}</b>${trail}</div><div class="m-shb">${o.body}</div></div>`;
}
function menuHtml(items, o = {}) {
  return `<div class="m-menu" style="width:${o.width || 260}px">${items.map(it => {
    if (it.sep) return '<div class="m-msep"></div>';
    if (it.title) return `<div class="m-mtitle">${esc(it.title)}</div>`;
    return `<div class="m-mi ${it.danger ? 'danger' : ''}">${it.check ? I('check', { size: 22 }) : it.icon ? I(it.icon, { size: 22 }) : '<span style="width:22px"></span>'}<span class="m-ml">${esc(it.label)}</span>${it.value ? `<span class="m-mv">${esc(it.value)}</span>` : ''}${it.sub ? I('right', { size: 20 }) : ''}</div>`;
  }).join('')}</div>`;
}
function menu(f, o) {
  const pos = o.at ? `left:${o.at.x}px;top:${o.at.y}px` : `right:${o.right ?? 8}px;top:${o.top ?? (f.type === 'phone' ? 92 : 70)}px`;
  return `<div class="m-mwrap" style="${pos}">${menuHtml(o.items, o)}</div>`;
}
function contextMenu(f, o) {
  if (f.type === 'phone') {
    const hd = o.header ? `<div class="m-ctxh">${D.BY[o.header.id] && !/^(Ch\.|Page)/.test(o.header.title) ? cover(D.BY[o.header.id], { w: 44, radius: 6, kit: K }) : `<span class="m-licon">${I(/^Page/.test(o.header.title) ? 'image' : 'read', { size: 22 })}</span>`}<div><b>${esc(o.header.title)}</b><span>${esc(o.header.sub)}</span></div></div>` : '';
    const rows = o.items.filter(x => !x.title).map(it => it.sep ? '<div class="m-msep"></div>' : `<div class="m-mi big ${it.danger ? 'danger' : ''}">${I(it.icon, { size: 24 })}<span class="m-ml">${esc(it.label)}${it.sub2 ? `<small>${esc(it.sub2)}</small>` : ''}</span>${it.value ? `<span class="m-mv">${esc(it.value)}</span>` : ''}${it.sub ? I('right', { size: 22 }) : ''}</div>`).join('');
    return `<div class="scrim"></div><div class="m-sheet" style="left:0;right:0;bottom:0"><div class="m-handle"></div>${hd}<div style="padding:4px 0 34px">${rows}</div></div>`;
  }
  return `<div class="m-mwrap" style="left:${o.at ? o.at.x : 400}px;top:${o.at ? o.at.y : 200}px">${menuHtml(o.items.map(x => x.sub2 ? { ...x } : x), { width: 280 })}</div>`;
}
function dialog(f, o) {
  const stack = o.buttons.length > 2;
  return `<div class="scrim"></div><div class="m-dlg" style="left:${(f.w - 312) / 2 + (f.type === 'phone' ? 0 : 48)}px;top:${f.h * 0.3}px">${o.icon ? `<span class="m-dlg-i">${I(o.icon, { size: 24 })}</span>` : ''}<h3>${o.title}</h3><p>${o.text}</p>${o.body || ''}<div class="m-dlgb ${stack ? 'stack' : ''}">${(stack ? o.buttons : [...o.buttons].reverse()).map(b => `<span class="${b.style || ''}">${esc(b.label)}</span>`).join('')}</div></div>`;
}
function toast(f, text, o = {}) { return `<div class="m-snack" style="bottom:${f.type === 'phone' ? 96 : 24}px"><span>${text}</span>${o.action ? `<b>${o.action}</b>` : ''}</div>`; }
function selectionBar(items) { return `<div class="m-selbar">${items.map(x => `<span class="${x.danger ? 'danger' : ''}">${I(x.icon, { size: 24 })}<b>${esc(x.label)}</b></span>`).join('')}</div>`; }
function readerChrome(f, o) {
  const phone = f.type === 'phone';
  return `<div class="mr-top"><div class="mr-bar">${ib('left')}<div class="mr-t"><b>${esc(o.title)}</b><span>${esc(o.sub)}</span></div>${ib('list')}${ib('readerSettings')}${ib('more')}</div></div>
  <div class="mr-bot" style="${phone ? '' : `left:${(f.w - 640) / 2}px;right:auto;width:640px`}"><div class="mr-chips">${o.upscale === 'on' ? `<span class="mr-chip up">${I('upscale', { size: 16 })} 2× · NPU</span>` : ''}<span class="mr-chip">${I('pages', { size: 16 })} ${o.mode}</span></div><div class="mr-bar2">${ib('prev')}<span class="mr-n">${o.page}</span>${slider(o.page / o.total)}<span class="mr-n">${o.total}</span>${ib('next')}</div></div>`;
}
function readerMini(f, o) { return `<div class="mr-mini">${o.upscale ? `<span class="mr-chip up sm">${I('upscale', { size: 14 })} 2×</span>` : ''}<span>${esc(o.text)}</span></div>`; }

module.exports = { K, I, statusBar, frame, app, list, row, button, iconBtn, segmented, chips, tabsRow, toggle, searchField, slider, progressBar, sectionTitle, badge, banner, card, emptyState, paneHeader, split, sheet, menu, menuHtml, contextMenu, dialog, toast, selectionBar, readerChrome, readerMini, cover: (m, o = {}) => cover(m, { ...o, kit: K }) };
