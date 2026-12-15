const { esc, j, when, trackerLogo, sourceIcon, cover, D } = require('../common');
const M = D.BY.ashen;

function stage(f, kind = 'single', o = {}) {
  const W = f.w, H = f.h;
  if (kind === 'strip') {
    return `<div class="rd-stage" style="background:#0b0b0b"><img src="pages/w${o.n || 1}.svg" style="position:absolute;left:0;top:${o.top ?? -300}px;width:${W}px;height:${W * 3}px"><img src="pages/w${(o.n || 1) + 1}.svg" style="position:absolute;left:0;top:${(o.top ?? -300) + W * 3}px;width:${W}px;height:${W * 3}px"></div>`;
  }
  if (kind === 'double') {
    const ph = H - (o.inset || 0) * 2, pw = ph / 1.5;
    const total = pw * 2;
    const left = (W - total) / 2;
    return `<div class="rd-stage" style="background:#050505"><img src="pages/p${(o.n || 3) + 1}.svg" style="position:absolute;left:${left}px;top:${o.inset || 0}px;width:${pw}px;height:${ph}px"><img src="pages/p${o.n || 3}.svg" style="position:absolute;left:${left + pw}px;top:${o.inset || 0}px;width:${pw}px;height:${ph}px"></div>`;
  }
  // single page, fit screen
  let pw = W, ph = W * 1.5;
  if (ph > H) { ph = H; pw = H / 1.5; }
  return `<div class="rd-stage" style="background:#050505"><img src="pages/p${o.n || 3}.svg" class="${o.blurLeft ? 'cmp-base' : ''}" style="position:absolute;left:${(W - pw) / 2}px;top:${(H - ph) / 2}px;width:${pw}px;height:${ph}px">${o.extra || ''}</div>`;
}

const wide = f => f.type !== 'phone' && f.type !== 'compact';
const chrome = (k, f, o = {}) => k.readerChrome(f, { title: M.title, sub: 'Ch. 98 · The Third Gate', page: o.page || 14, total: 36, upscale: o.upscale ?? 'on', mode: o.mode || 'RTL', ...o });

function chapterList(k, f) {
  const chs = D.chapters(M, 12, { dl: true });
  const rows = chs.map(c => ({ title: `<span class="${c.read && c.num !== 98 ? 'ch-read' : ''}">Ch. ${c.num} · ${c.title}</span>`, sub: `${c.date}${c.num === 98 ? ' · <span class="lime-t">Reading · page 14</span>' : ''}`, trailing: c.dl === 'done' ? `<span class="lime-t">${k.I('downloaded', { size: 18 })}</span>` : c.dl === 'upscaled' ? `<span class="lime-t">${k.I('upscale', { size: 18 })}</span>` : '', active: c.num === 98 }));
  return k.sheet(f, { title: 'Chapters', trailing: false, height: f.type === 'phone' ? 640 : 600, side: wide(f) ? 'right' : null, body: k.list([{ rows: [...rows].reverse().slice(0, 12).reverse() }], { plain: true }) });
}

function readerSettings(k, f) {
  const modes = [{ label: 'Right to left', icon: 'pages' }, { label: 'Left to right', icon: 'pages' }, { label: 'Vertical', icon: 'scroll' }, { label: 'Long strip', icon: 'webtoon' }];
  const body = k.list([
    { header: 'Reading mode · this title', rows: [{ custom: `<div class="modegrid">${modes.map((m, i) => `<span class="${i === 0 ? 'on' : ''}">${k.I(m.icon, { size: 22 })}<b>${m.label}</b></span>`).join('')}</div>` }] },
    { header: `${k.I('upscale', { size: 15 })} Upscaling`, rows: [{ title: 'Upscale this title', sub: k.K === 'ios' ? 'Running on Neural Engine' : 'Running on NPU', toggle: true }, { custom: k.segmented([{ label: 'animevideov3' }, { label: 'Anime4K' }], 0, { full: true }) }, { title: 'Scale', menu: '2×' }, { title: 'Show original while held', toggle: true }] },
    { header: 'Display', rows: [{ title: 'Page layout', menu: wide(f) ? 'Double' : 'Single' }, { title: 'Scaling', menu: 'Fit screen' }, { title: 'Background', menu: 'Black' }, { title: 'Crop borders', toggle: false }] },
    { header: 'Controls', rows: [{ title: 'Tap zones', menu: 'Edge' }, { title: 'Keep screen on', toggle: true }] },
  ]);
  return k.sheet(f, { title: 'Reader settings', trailing: 'Done', height: f.type === 'phone' ? 700 : 640, side: wide(f) ? 'right' : null, body });
}

function pageGrid(k, f) {
  const c = f.type === 'phone' ? 3 : 6;
  const cells = Array.from({ length: c * 3 }, (_, i) => `<span class="pgc ${i === 13 ? 'on' : ''}"><img src="pages/p${(i % 8) + 1}.svg"><b>${i + 1}</b></span>`).join('');
  return k.sheet(f, { title: 'Pages', trailing: false, height: f.type === 'phone' ? 680 : 640, body: `<div class="pggrid" style="grid-template-columns:repeat(${c},1fr)">${cells}</div>` });
}

function endPage(k, f) {
  return `<div class="rd-end"><small>Finished</small><h3>Chapter 98 · The Third Gate</h3><div class="rd-sync">${trackerLogo('anilist', 22)}<span>Sent to AniList · progress 98</span>${k.I('check', { size: 16 })}</div><div class="rd-sync dim">${trackerLogo('mal', 22)}<span>MyAnimeList is manual · 8 behind</span></div><div class="rd-sep"></div><small>Next</small><h3>Chapter 99 · Smoke Signals</h3><div class="rd-tags"><span>${k.I('downloaded', { size: 14 })} Downloaded</span><span>${k.I('upscale', { size: 14 })} Upscaled 2×</span></div><div style="height:22px"></div>${k.button('Continue', { style: 'pri', icon: 'arrowRight' })}<div class="rd-hint">or swipe to keep reading</div></div>`;
}

function compare(f) {
  const W = f.w, H = f.h;
  let pw = W, ph = W * 1.5;
  if (ph > H) { ph = H; pw = H / 1.5; }
  if (wide(f)) { ph = H; pw = H / 1.5; }
  const left = (W - pw) / 2, top = (H - ph) / 2;
  const mid = W / 2;
  return `<div class="rd-stage" style="background:#050505"><img src="pages/p3.svg" style="position:absolute;left:${left}px;top:${top}px;width:${pw}px;height:${ph}px;filter:blur(${wide(f) ? 2.2 : 1.4}px) contrast(.92)"><div style="position:absolute;left:${mid}px;top:0;bottom:0;right:0;overflow:hidden"><img src="pages/p3.svg" style="position:absolute;left:${left - mid}px;top:${top}px;width:${pw}px;height:${ph}px"></div><div class="cmp-line" style="left:${mid}px"><span>‹ ›</span></div><span class="cmp-lbl l" style="left:${mid - 150}px">Original · 720 px</span><span class="cmp-lbl r" style="left:${mid + 14}px">Upscaled · 1440 px</span></div>`;
}

module.exports = {
  reader: { id: 'R1', name: 'Reader — paged, controls shown', group: 'Reader', desc: 'Tap the middle to show controls: title/chapter, chapter list, settings, page slider, previous/next chapter, upscale status chip. Wide screens show two pages.', render: (k, f) => k.frame(f, stage(f, wide(f) ? 'double' : 'single') + chrome(k, f), { theme: 'dark', bg: '#050505', lightStatus: true }) },
  readerStrip: { id: 'R2', name: 'Reader — long strip (webtoon)', group: 'Reader', desc: 'Continuous vertical strip, controls hidden. A small chip shows chapter progress and that upscaling is running.', render: (k, f) => k.frame(f, (wide(f) ? `<div class="rd-stage" style="background:#0b0b0b"><div style="position:absolute;left:${(f.w - 620) / 2}px;width:620px;top:0;bottom:0;overflow:hidden">${stage({ w: 620, h: f.h }, 'strip', { n: 1, top: -420 })}</div></div>` : stage(f, 'strip', { n: 1, top: -420 })) + k.readerMini(f, { text: 'Ch. 99 · 34%', upscale: true }), { theme: 'dark', bg: '#0b0b0b', lightStatus: true, noStatus: true }) },
  readerSettings: { id: 'R3', name: 'Reader settings', group: 'Reader', desc: 'Per-title reading mode, upscaling (toggle, model, scale, hold-to-compare), display and controls.', render: (k, f) => k.frame(f, stage(f, wide(f) ? 'double' : 'single') + chrome(k, f) + `<div class="ovl">${readerSettings(k, f)}</div>`, { theme: 'dark', bg: '#050505', lightStatus: true }) },
  readerChapters: { id: 'R4', name: 'Reader chapter list', group: 'Reader', desc: 'Jump between chapters without leaving the reader. Current chapter highlighted, downloads and upscaled marked.', render: (k, f) => k.frame(f, stage(f, wide(f) ? 'double' : 'single') + chrome(k, f) + `<div class="ovl">${chapterList(k, f)}</div>`, { theme: 'dark', bg: '#050505', lightStatus: true }) },
  readerEnd: { id: 'R5', name: 'End of chapter', group: 'Reader', desc: 'Transition page confirms the push to the preferred tracker, notes manual trackers, and previews the next chapter.', render: (k, f) => k.frame(f, `<div class="rd-stage" style="background:#050505">${endPage(k, f)}</div>`, { theme: 'dark', bg: '#050505', lightStatus: true }) },
  readerPages: { id: 'R6', name: 'Page overview', group: 'Reader', desc: 'Tap the page counter to jump to any page of the chapter.', render: (k, f) => k.frame(f, stage(f, wide(f) ? 'double' : 'single') + chrome(k, f) + `<div class="ovl">${pageGrid(k, f)}</div>`, { theme: 'dark', bg: '#050505', lightStatus: true }) },
  readerPageMenu: { id: 'R7', name: 'Page actions', group: 'Reader', desc: 'Long-press / right-click a page: save, share, copy, compare with original, re-upscale with the other model, reload.', render: (k, f) => k.frame(f, stage(f, wide(f) ? 'double' : 'single') + `<div class="ovl">${k.contextMenu(f, { at: f.type === 'phone' ? { x: 76, y: 330 } : { x: f.w / 2 - 130, y: 220 }, header: { id: 'ashen', title: 'Page 14', sub: 'Upscaled 2× · animevideov3' }, items: [{ icon: 'save', label: 'Save image' }, { icon: 'share', label: 'Share' }, { icon: 'copy', label: 'Copy' }, { sep: true }, { icon: 'eye', label: 'Compare with original' }, { icon: 'bolt', label: 'Upscale again with Anime4K' }, { icon: 'refresh', label: 'Reload page' }] })}</div>`, { theme: 'dark', bg: '#050505', lightStatus: true }) },
  readerCompare: { id: 'R8', name: 'Upscale compare', group: 'Reader', desc: 'Drag the divider to compare original and upscaled. Holding a page shows the original if enabled.', render: (k, f) => k.frame(f, compare(f) + k.readerMini(f, { text: 'Comparing · drag to compare', upscale: true }), { theme: 'dark', bg: '#050505', lightStatus: true, noStatus: true }) },
};
