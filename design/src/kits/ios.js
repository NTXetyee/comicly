// iOS / iPadOS kit — Liquid Glass era (iOS 26+) conventions, SwiftUI-native components.
const { esc, j, when, st, icon: ic, sb, cover, D } = require('../common');
const K = 'ios';
const I = (n, o = {}) => ic(K, n, o);

const TABS = [
  { id: 'library', label: 'Library', icon: 'library' },
  { id: 'browse', label: 'Browse', icon: 'browse' },
  { id: 'history', label: 'History', icon: 'history' },
  { id: 'settings', label: 'Settings', icon: 'settings' },
];

function statusBar(f, o = {}) {
  const c = o.light ? '#fff' : 'currentColor';
  if (f.type === 'phone') {
    return `<div class="i-sb" style="color:${c}"><span class="i-time">9:41</span><span class="i-island"></span><span class="i-sbr">${sb.signal(c)}${sb.wifi(c)}${sb.battery(c)}</span></div>`;
  }
  return `<div class="i-sb tab" style="color:${c}"><span class="i-time">9:41 &nbsp;Tue Dec 15</span><span class="i-sbr">${sb.wifi(c)}<span style="font-size:12px;font-weight:600;margin:0 4px">82%</span>${sb.battery(c)}</span></div>`;
}

function glassBtn(n, o = {}) {
  if (o.label && !n) return `<span class="i-gb txt ${o.primary ? 'pri' : ''}">${esc(o.label)}</span>`;
  return `<span class="i-gb ${o.primary ? 'pri' : ''} ${o.label ? 'wl' : ''}">${I(n, { size: 19 })}${o.label ? `<span>${esc(o.label)}</span>` : ''}</span>`;
}
function btnGroup(btns) {
  if (!btns || !btns.length) return '';
  // iOS 26 groups adjacent bar buttons into one glass capsule
  const items = btns.map(b => b.label && !b.icon ? `<span class="i-gbi txt ${b.primary ? 'pri' : ''}">${esc(b.label)}</span>` : `<span class="i-gbi ${b.primary ? 'pri' : ''}">${I(b.icon, { size: 19 })}</span>`).join('');
  return `<span class="i-gcap ${btns.length === 1 && btns[0].primary ? 'pri' : ''}">${items}</span>`;
}

function tabBar(f, tab) {
  if (f.type !== 'phone') return '';
  return `<div class="i-tabwrap"><div class="i-tabbar">${TABS.map(t => `<span class="i-tab ${t.id === tab ? 'on' : ''}">${I(t.icon, { size: 23, filled: t.id === tab })}<b>${t.label}</b></span>`).join('')}</div><div class="i-tabsearch ${tab === 'search' ? 'on' : ''}">${I('search', { size: 23 })}</div></div>`;
}

function sidebar(f, o) {
  const folders = o.folders || D.FOLDERS.slice(0, 7);
  const libOpen = o.tab === 'library';
  const item = (t, on, extra = '') => `<div class="i-sbi ${on ? 'on' : ''}">${I(t.icon, { size: 20 })}<span>${t.label}</span>${extra}</div>`;
  return `<div class="i-side"><div class="i-side-h"><span class="i-sidebtn">${I('sidebar', { size: 19 })}</span></div>
  ${item(TABS[0], o.tab === 'library' && !o.folder, '')}
  ${when(libOpen || o.showFolders, `<div class="i-sbf">${folders.map(fd => `<div class="i-sbi sub ${o.folder === fd.id ? 'on' : ''}">${fd.tracker ? `<span class="i-trk">${I('tracker', { size: 13 })}</span>` : `<span class="i-trk">${I('folder', { size: 14 })}</span>`}<span>${fd.name}</span><em>${D.folderCount(fd.id)}</em></div>`).join('')}</div>`)}
  ${item({ icon: 'bell', label: 'Updates' }, o.tab === 'updates', '<em class="i-dot">12</em>')}
  ${item({ icon: 'download', label: 'Downloads' }, o.tab === 'downloads')}
  ${item(TABS[1], o.tab === 'browse')}
  ${item(TABS[2], o.tab === 'history')}
  ${item({ icon: 'search', label: 'Search' }, o.tab === 'search')}
  <div style="flex:1"></div>
  ${item(TABS[3], o.tab === 'settings')}
  </div>`;
}

function frame(f, inner, o = {}) {
  const theme = o.theme || 'dark';
  return `<div class="dev ios ${f.type} t-${theme} ${o.grouped ? 'grouped' : ''}" style="width:${f.w}px;height:${f.h}px;${o.bg ? `background:${o.bg}` : ''}">${inner}${o.noStatus ? '' : statusBar(f, { light: o.lightStatus })}${f.type === 'phone' ? `<div class="i-home ${o.lightStatus ? 'lt' : ''}"></div>` : ''}</div>`;
}

function app(f, o) {
  const phone = f.type === 'phone';
  const side = !phone && !o.noTabs && !o.noSidebar;
  const left = side ? 316 : 0;
  const lead = o.back ? [{ icon: 'left' }] : (o.leading || []);
  let trail = o.actions || [];
  if (phone && trail.length > 3) trail = [trail[0], trail[1], { icon: 'more' }];
  const navRow = `<div class="i-nav">${btnGroup(lead) || '<span></span>'}<span class="i-navt">${!o.large && o.title ? `<b>${esc(o.title)}</b>${o.subtitle ? `<small>${esc(o.subtitle)}</small>` : ''}` : ''}</span>${btnGroup(trail)}</div>`;
  const large = o.large && o.title ? `<div class="i-lt"><h1>${esc(o.title)}</h1>${o.subtitle ? `<div class="i-lts">${o.subtitle}</div>` : ''}</div>` : '';
  const search = o.search ? `<div class="i-searchrow">${searchField(o.search.placeholder || 'Search', o.search)}${o.search.cancel ? '<span class="i-cancel">Cancel</span>' : ''}</div>` : '';
  const content = `<div class="i-scr" style="left:${left}px;${o.contentBg ? `background:${o.contentBg}` : ''}"><div style="height:${phone ? 54 : 24}px"></div>${o.noNav ? '' : navRow}${large}${search}${o.header || ''}<div class="i-body ${o.bodyPad ? 'pad' : ''}">${o.body || ''}</div><div style="height:${phone ? 110 : 40}px"></div></div>`;
  const fade = phone && !o.noTabs ? '<div class="i-fade"></div>' : '';
  const bottom = o.bottomBar ? `<div class="i-bottombar ${phone ? '' : 'tab'}" style="left:${left + 16}px">${o.bottomBar}</div>` : (!o.noTabs ? tabBar(f, o.tab) : '');
  const fab = o.fab ? `<div class="i-fab" style="${phone ? 'bottom:104px' : 'bottom:28px'}">${I(o.fab.icon, { size: 18 })}<span>${esc(o.fab.label)}</span></div>` : '';
  const overlay = o.overlay ? `<div class="ovl">${o.overlay}</div>` : '';
  return frame(f, j(content, side ? sidebar(f, o) : '', fade, fab, bottom, overlay), { theme: o.theme, grouped: o.grouped });
}

function searchField(ph, o = {}) {
  return `<div class="i-search ${o.focused ? 'foc' : ''}">${I(o.icon || 'search', { size: 17 })}<span class="${o.value ? 'v' : ''}">${esc(o.value || ph)}</span>${o.value ? `<span class="i-clr">${I('close', { size: 11 })}</span>` : ''}${o.mic === false ? '' : ''}</div>`;
}

function toggle(on) { return `<span class="i-tog ${on ? 'on' : ''}"><i></i></span>`; }

function row(r) {
  if (r.custom) return `<div class="i-row custom">${r.custom}</div>`;
  const lead = r.leading ? r.leading : r.icon ? `<span class="i-ricon" style="background:${r.iconBg || 'var(--fill)'};color:${r.iconFg || (r.iconBg ? '#fff' : 'var(--label)')}">${I(r.icon, { size: 17 })}</span>` : '';
  let trail = '';
  if (r.toggle !== undefined) trail = toggle(r.toggle);
  else if (r.check !== undefined) trail = r.check ? `<span class="i-chk">${I('check', { size: 18 })}</span>` : '';
  else {
    trail = j(r.value !== undefined ? `<span class="i-rval">${r.value}</span>` : '', r.trailing || '', r.menu ? `<span class="i-rval tint">${esc(r.menu)} ${I('updown', { size: 13 })}</span>` : '', r.chevron || r.nav ? `<span class="i-chev">${I('right', { size: 15 })}</span>` : '');
  }
  return `<div class="i-row ${r.active ? 'act' : ''} ${r.danger ? 'danger' : ''} ${r.tint ? 'tint' : ''} ${r.center ? 'center' : ''} ${r.disabled ? 'dis' : ''}">${lead}<div class="i-rmain"><div class="i-rt">${r.title}</div>${r.sub ? `<div class="i-rs">${r.sub}</div>` : ''}</div>${trail}</div>`;
}

function list(groups, o = {}) {
  return groups.map(g => `<div class="i-grp ${o.plain ? 'plain' : ''}">${g.header ? `<div class="i-gh">${g.header}</div>` : ''}<div class="i-gc">${g.rows.map(r => typeof r === 'string' ? r : row(r)).join('')}</div>${g.footer ? `<div class="i-gf">${g.footer}</div>` : ''}</div>`).join('');
}

function button(label, o = {}) {
  const s = o.style || 'glass';
  return `<span class="i-btn ${s} ${o.small ? 'sm' : ''} ${o.full ? 'full' : ''}">${o.icon ? I(o.icon, { size: o.small ? 15 : 18 }) : ''}${label ? `<span>${esc(label)}</span>` : ''}</span>`;
}
const iconBtn = (n, o = {}) => glassBtn(n, o);

function segmented(opts, sel, o = {}) {
  return `<div class="i-seg ${o.full ? 'full' : ''}">${opts.map((x, i) => `<span class="${i === sel ? 'on' : ''}">${x.icon ? I(x.icon, { size: 16 }) : ''}${x.label ?? x}</span>`).join('')}</div>`;
}
function chips(items, sel = [], o = {}) {
  return `<div class="i-chips ${o.wrap ? 'wrap' : ''}" style="${o.pad === false ? '' : 'padding:0 16px'}">${items.map((x, i) => `<span class="i-chip ${sel.includes(i) ? 'on' : ''} ${(o.exclude || []).includes(i) ? 'ex' : ''}">${x.icon ? I(x.icon, { size: 14 }) : ''}${esc(x.label ?? x)}${x.count !== undefined ? `<em>${x.count}</em>` : ''}</span>`).join('')}</div>`;
}
function tabsRow(items, sel, o = {}) { return chips(items, [sel], o); }
function slider(v, o = {}) { return `<div class="i-slider"><i style="width:${v * 100}%"></i><b style="left:${v * 100}%"></b></div>`; }
function progressBar(v) { return `<div class="i-prog"><i style="width:${v * 100}%"></i></div>`; }
function sectionTitle(t, action) { return `<div class="i-sect"><h3>${t}${action ? ` <span class="i-chev">${I('right', { size: 15 })}</span>` : ''}</h3>${action && action !== true ? `<span class="tint">${action}</span>` : ''}</div>`; }
function badge(t, tone = '') { return `<span class="i-badge ${tone}">${t}</span>`; }
function banner(o) {
  return `<div class="i-banner ${o.tone || ''}">${o.icon ? `<span class="i-bic">${I(o.icon, { size: 18 })}</span>` : ''}<div style="flex:1"><b>${o.title}</b>${o.text ? `<div>${o.text}</div>` : ''}</div>${o.action ? `<span class="i-btn glass sm"><span>${o.action}</span></span>` : ''}</div>`;
}
function card(html, o = {}) { return `<div class="i-card" style="${o.style || ''}">${html}</div>`; }
function emptyState(o) {
  return `<div class="i-empty">${I(o.icon, { size: 44 })}<h3>${o.title}</h3><p>${o.text}</p>${o.action ? button(o.action, { style: 'pri' }) : ''}${o.action2 ? `<div style="height:10px"></div>${button(o.action2, { style: 'glass' })}` : ''}${o.link ? `<div class="i-elink">${esc(o.link)}</div>` : ''}</div>`;
}

// -------- overlays --------
function sheet(f, o) {
  const phone = f.type === 'phone';
  const h = o.height || (phone ? Math.round(f.h * 0.62) : 600);
  const head = `<div class="i-shh">${o.leading === false ? '<span style="width:44px"></span>' : glassBtn(o.leading || 'close')}<b>${esc(o.title || '')}</b>${o.trailing ? (typeof o.trailing === 'string' ? glassBtn(null, { label: o.trailing, primary: true }) : glassBtn(o.trailing.icon, o.trailing)) : '<span style="width:44px"></span>'}</div>`;
  const pos = phone ? `left:8px;right:8px;bottom:8px;height:${h}px` : o.side ? `right:10px;top:10px;bottom:10px;width:${o.width || 420}px` : `left:${(f.w - (o.width || 560)) / 2}px;width:${o.width || 560}px;top:${(f.h - h) / 2}px;height:${h}px`;
  return `<div class="scrim ${o.side ? 'light' : ''}"></div><div class="i-sheet ${phone ? '' : 'form'}" style="${pos}">${phone ? '<div class="i-grab"></div>' : ''}${head}<div class="i-shb">${o.body}</div></div>`;
}

function menuHtml(items, o = {}) {
  return `<div class="i-menu" style="width:${o.width || 250}px">${items.map(it => {
    if (it.sep) return '<div class="i-msep"></div>';
    if (it.title) return `<div class="i-mtitle">${esc(it.title)}</div>`;
    if (it.inline) return `<div class="i-minline">${it.inline.map(x => `<span>${I(x.icon, { size: 19 })}<b>${esc(x.label)}</b></span>`).join('')}</div>`;
    return `<div class="i-mi ${it.danger ? 'danger' : ''} ${it.disabled ? 'dis' : ''}"><span class="i-mic">${it.check ? I('check', { size: 16 }) : it.icon ? I(it.icon, { size: 18 }) : ''}</span><span class="i-ml">${esc(it.label)}${it.sub2 ? `<small>${esc(it.sub2)}</small>` : ''}</span>${it.value ? `<span class="i-mv">${esc(it.value)}</span>` : ''}${it.sub ? I('right', { size: 14 }) : ''}</div>`;
  }).join('')}</div>`;
}
function menu(f, o) {
  const pos = o.at ? `left:${o.at.x}px;top:${o.at.y}px` : o.anchor === 'tl' ? `left:16px;top:${f.type === 'phone' ? 104 : 74}px` : `right:${o.right ?? 16}px;top:${o.top ?? (f.type === 'phone' ? 104 : 74)}px`;
  return `<div class="scrim light"></div><div class="i-mwrap" style="${pos}">${menuHtml(o.items, o)}</div>`;
}
function contextMenu(f, o) {
  const phone = f.type === 'phone';
  const w = phone ? 250 : 260;
  const x = o.at ? o.at.x : (f.w - w) / 2;
  const y = o.at ? o.at.y : (phone ? 120 : 120);
  return `<div class="scrim blur"></div><div class="i-ctx" style="left:${x}px;top:${y}px">${o.preview ? `<div class="i-ctxp">${o.preview}</div>` : ''}${menuHtml(o.header && !o.preview ? [{ title: o.header.title + ' · ' + o.header.sub }, ...o.items] : o.items, { width: w })}</div>`;
}
function dialog(f, o) {
  return `<div class="scrim"></div><div class="i-alert" style="left:${(f.w - 300) / 2}px;top:${f.h * 0.34}px"><b>${o.title}</b><p>${o.text}</p>${o.body || ''}<div class="i-alb ${o.buttons.length > 2 ? 'col' : ''}">${o.buttons.map(b => `<span class="${b.style || ''}">${esc(b.label)}</span>`).join('')}</div></div>`;
}
function toast(f, text, o = {}) {
  return `<div class="i-toast" style="bottom:${f.type === 'phone' ? 104 : 30}px">${o.icon ? I(o.icon, { size: 16 }) : ''}<span>${text}</span>${o.action ? `<b>${o.action}</b>` : ''}</div>`;
}
function split(left, right, o = {}) {
  return `<div class="i-split"><div class="i-spl" style="width:${o.leftW || 380}px">${left}</div><div class="i-spr">${right}</div></div>`;
}


function paneHeader(t, o = {}) {
  return `<div class="i-pane-h ${o.large ? 'lg' : ''}"><span>${o.back ? glassBtn('left') : ''}</span>${o.large ? `<h1>${esc(t)}</h1>` : `<b>${esc(t)}</b>`}<span>${btnGroup(o.actions)}</span></div>`;
}
function selectionBar(items) {
  return `<div class="i-selbar">${items.map(x => `<span class="${x.danger ? 'danger' : ''}">${I(x.icon, { size: 20 })}<b>${esc(x.label)}</b></span>`).join('')}</div>`;
}
function readerChrome(f, o) {
  const phone = f.type === 'phone';
  const up = o.upscale === 'on' ? `<span class="r-up">${I('upscale', { size: 13 })} 2× · Neural Engine</span>` : '';
  return `<div class="r-top">${glassBtn('left')}<div class="r-title"><b>${esc(o.title)}</b><span>${esc(o.sub)}</span></div><span class="i-gcap"><span class="i-gbi">${I('list', { size: 19 })}</span><span class="i-gbi">${I('readerSettings', { size: 19 })}</span><span class="i-gbi">${I('moreH', { size: 19 })}</span></span></div>
  <div class="r-bot" style="${phone ? '' : `left:${(f.w - 620) / 2}px;right:auto;width:620px`}">${up ? `<div class="r-uprow">${up}<span class="r-mode">${I('pages', { size: 13 })} ${o.mode}</span></div>` : ''}<div class="r-barrow">${glassBtn('prev')}<div class="r-slider"><span>${o.page}</span>${slider(o.page / o.total)}<span>${o.total}</span></div>${glassBtn('next')}</div></div>`;
}
function readerMini(f, o) {
  return `<div class="r-mini">${o.upscale ? `<span class="r-up">${I('upscale', { size: 12 })} 2×</span>` : ''}<span>${esc(o.text)}</span></div>`;
}

module.exports = { paneHeader, selectionBar, readerChrome, readerMini, K, I, statusBar, frame, app, list, row, button, iconBtn, glassBtn, segmented, chips, tabsRow, toggle, searchField, slider, progressBar, sectionTitle, badge, banner, card, emptyState, sheet, menu, menuHtml, contextMenu, dialog, toast, split, cover: (m, o = {}) => cover(m, { ...o, kit: K }) };
