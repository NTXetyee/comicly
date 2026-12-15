const { icon } = require('./icons');
const D = require('./data');

const esc = s => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
const j = (...a) => a.flat(Infinity).filter(x => x !== null && x !== undefined && x !== false).join('');
const when = (c, s) => (c ? (typeof s === 'function' ? s() : s) : '');
const st = o => Object.entries(o).filter(([, v]) => v !== undefined && v !== null && v !== false).map(([k, v]) => `${k.replace(/[A-Z]/g, m => '-' + m.toLowerCase())}:${typeof v === 'number' && !/opacity|z-index|flex|weight|zoom|line-height/i.test(k) ? v + 'px' : v}`).join(';');

const LIME = '#9FC131';

function trackerLogo(t, size = 22) {
  if (typeof t === 'string') t = D.TR[t];
  const fs = t.short.length > 2 ? size * 0.34 : size * 0.42;
  return `<span class="tlogo" style="${st({ width: size, height: size, background: t.color, color: t.fg, fontSize: fs, borderRadius: size * 0.26 })}">${t.short}</span>`;
}
function sourceIcon(s, size = 32) {
  if (typeof s === 'string') s = D.SRC[s];
  return `<span class="slogo" style="${st({ width: size, height: size, background: s.color, color: s.fg, fontSize: size * 0.4, borderRadius: size * 0.26 })}">${s.short}</span>`;
}
function appLogo(size = 40, radius) {
  return `<span class="applogo" style="${st({ width: size, height: size, borderRadius: radius ?? size * 0.23 })}"><svg viewBox="0 0 100 100" width="${size * 0.72}" height="${size * 0.72}"><path d="M70 30 A28 28 0 1 0 70 70" fill="none" stroke="#11170A" stroke-width="15" stroke-linecap="round"/><path d="M78 14 l3.5 8.5 l8.5 3.5 l-8.5 3.5 l-3.5 8.5 l-3.5 -8.5 l-8.5 -3.5 l8.5 -3.5z" fill="#11170A"/></svg></span>`;
}

// Cover tile. o: {w, kit, radius, overlay:true (title on cover), below:true (title below), badges:{unread, dl, tracker, unlinked, flag, upscaled}, sub}
function cover(m, o = {}) {
  if (typeof m === 'string') m = D.BY[m];
  const w = o.w || 110, h = Math.round(w * 1.5);
  const radius = o.radius ?? 8;
  const b = o.badges || {};
  const badges = j(
    when(b.unread, `<span class="cb cb-unread">${b.unread}</span>`),
    when(b.dl, `<span class="cb cb-dl">${b.dl}</span>`),
  );
  const tl = j(
    when(b.unlinked, `<span class="cb cb-warn" title="unlinked">${icon(o.kit || 'ios', 'unlink', { size: 12 })}</span>`),
    when(b.flag, `<span class="cb cb-flag">${icon(o.kit || 'ios', 'flag', { size: 12 })}</span>`),
    when(b.upscaled, `<span class="cb cb-up">${icon(o.kit || 'ios', 'upscale', { size: 12 })}</span>`),
  );
  const overlay = o.overlay ? `<div class="cv-ov"><div class="cv-t" style="font-size:${Math.max(11, Math.min(14, w / 9))}px">${esc(m.title)}</div></div>` : '';
  const sel = o.selected !== undefined ? `<span class="cv-sel ${o.selected ? 'on' : ''}">${o.selected ? icon(o.kit || 'ios', 'check', { size: 14 }) : ''}</span>` : '';
  const prog = o.progress ? `<div class="cv-prog"><i style="width:${o.progress * 100}%"></i></div>` : '';
  return `<div class="cv ${o.cls || ''}" style="width:${w}px"><div class="cv-img" style="height:${h}px;border-radius:${radius}px"><img src="covers/${m.id}.svg">${overlay}<div class="cv-br">${badges}</div><div class="cv-tl">${tl}</div>${sel}${prog}</div>${o.below ? `<div class="cv-bt">${esc(m.title)}</div>${o.sub ? `<div class="cv-bs">${esc(o.sub)}</div>` : ''}` : ''}</div>`;
}

function coverGrid(items, o = {}) {
  const gap = o.gap ?? 10;
  return `<div class="cgrid" style="grid-template-columns:repeat(${o.cols},1fr);gap:${o.rowGap ?? gap}px ${gap}px;padding:${o.pad ?? '0 16px'}">${items.map(it => {
    const m = typeof it === 'string' ? D.BY[it] : it.m ? it.m : it;
    const extra = it.m ? it : {};
    return cover(m, { ...o.cover, ...extra, w: o.w, kit: o.kit, badges: extra.badges ?? (o.autoBadges ? { unread: m.unread || null, dl: o.dlFor && o.dlFor.includes(m.id) ? 3 : null } : undefined) });
  }).join('')}</div>`;
}

// Fake status bar glyphs drawn as SVG so all three platforms share crisp vectors.
const sb = {
  signal: (c = 'currentColor') => `<svg width="18" height="12" viewBox="0 0 18 12"><rect x="0" y="8" width="3" height="4" rx="1" fill="${c}"/><rect x="5" y="5.5" width="3" height="6.5" rx="1" fill="${c}"/><rect x="10" y="3" width="3" height="9" rx="1" fill="${c}"/><rect x="15" y="0" width="3" height="12" rx="1" fill="${c}"/></svg>`,
  wifi: (c = 'currentColor') => `<svg width="17" height="12" viewBox="0 0 17 12"><path d="M8.5 2.2c2.6 0 5 1 6.8 2.7l1.2-1.3C14.4 1.6 11.6.4 8.5.4S2.6 1.6.5 3.6l1.2 1.3C3.5 3.2 5.9 2.2 8.5 2.2z" fill="${c}"/><path d="M8.5 5.7c1.6 0 3.1.6 4.2 1.6l1.2-1.3C12.4 4.7 10.5 3.9 8.5 3.9S4.6 4.7 3.1 6l1.2 1.3c1.1-1 2.6-1.6 4.2-1.6z" fill="${c}"/><path d="M8.5 9.2c.7 0 1.3.2 1.8.6L8.5 11.8 6.7 9.8c.5-.4 1.1-.6 1.8-.6z" fill="${c}"/></svg>`,
  battery: (c = 'currentColor', pct = 0.8) => `<svg width="27" height="13" viewBox="0 0 27 13"><rect x=".5" y=".5" width="23" height="12" rx="3.8" fill="none" stroke="${c}" stroke-opacity=".4"/><rect x="2" y="2" width="${20 * pct}" height="9" rx="2.5" fill="${c}"/><path d="M25 4.5v4c.8-.3 1.4-1.1 1.4-2s-.6-1.7-1.4-2z" fill="${c}" fill-opacity=".45"/></svg>`,
};

module.exports = { esc, j, when, st, LIME, trackerLogo, sourceIcon, appLogo, cover, coverGrid, sb, icon, D };
