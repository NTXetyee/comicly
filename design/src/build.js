// Assemble the Comicly design document: node src/build.js [--html-only] [--only=chapterNums]
const fs = require('fs');
const path = require('path');
const R = require('./render');
const FF = require('./ff');
const S = require('./screens');
const { appLogo, D } = require('./common');
const kits = { ios: require('./kits/ios'), md: require('./kits/md'), win: require('./kits/win') };
const PLAT = require('./doc/platforms');

const DOC_TITLE = 'App design document';
const VERSION = 'v1.0 · December 2026';
const args = process.argv.slice(2);
const htmlOnly = args.includes('--html-only');
const onlyArg = (args.find(a => a.startsWith('--only=')) || '').slice(7);
const only = onlyArg ? onlyArg.split(',') : null;

const byId = Object.fromEntries(S.list.map(s => [s.id, s]));
const FRAME = { iphone: 'ios-phone', ipad: 'ios-tab', aphone: 'md-phone', atab: 'md-tab', win: 'win', winc: 'win' };
const errors = [];

function renderScreen(id, ffId, theme) {
  const s = byId[id]; const f = FF[ffId];
  let h;
  try { h = s.render(kits[f.kit], f); } catch (e) { errors.push(`${id}@${ffId}: ${e.message}`); h = `<div style="width:${f.w}px;height:${f.h}px;background:#600;color:#fff;padding:20px">${e.message}</div>`; }
  if (theme && theme !== 'dark') h = h.replace(/ t-dark/, ' t-' + theme);
  return h;
}

const P = {
  page: (chapter, title, html, o = {}) => ({ kind: 'page', chapter, title, html, o }),
  opener: (num, title, text, chapter) => ({ kind: 'opener', num, title, text, chapter }),
  mock(id, ffId, o = {}) {
    const f = FF[ffId]; const z = o.zoom || 0.5; const s = byId[id];
    const w = Math.round(f.w * z), h = Math.round(f.h * z);
    return `<div class="mk" style="width:${w}px">
      <div class="mk-lbl"><em>${id}</em>${o.cap || s.name}</div>
      <div class="mk-frame ${FRAME[ffId]}" style="width:${w}px;height:${h}px"><div style="zoom:${z};width:${f.w}px;height:${f.h}px">${renderScreen(id, ffId, o.theme)}</div></div>
      ${o.desc ? `<div class="mk-d">${o.desc}</div>` : ''}
    </div>`;
  },
};

// ---------- content
const chapters = [];
const ch = (num, list) => { if (!only || only.includes(String(num))) chapters.push(...list); };
ch(1, require('./doc/product')(P).slice(0, 5));
ch(2, require('./doc/product')(P).slice(5));
const specs = require('./doc/specs')(P);
ch(3, specs.slice(0, 6)); ch(4, specs.slice(6, 8)); ch(5, specs.slice(8));
const sys = require('./doc/system')(P);
const i7 = sys.findIndex(p => p.kind === 'opener' && p.num === '7');
ch(6, sys.slice(0, i7)); ch(7, sys.slice(i7));

const ZOOM = { iphone: 0.68, aphone: 0.655, ipad: 0.612, atab: 0.565, win: 0.502, winc: 0.76 };
const PER = { iphone: 5, aphone: 5, ipad: 2, atab: 2, win: 2 };
function platformChapter(num, key, ffs) {
  const pl = PLAT[key];
  const out = [P.opener(String(num), pl.title, pl.lead, pl.title)];
  out.push(P.page(pl.title, 'Conventions', `
    <div class="kicker">${num}.0 · Platform conventions</div>
    <h2>${pl.title}: the same app, the platform’s way</h2>
    <p class="lead" style="font-size:17px">${pl.lead}</p>
    <div class="cols c4" style="gap:18px;margin-top:18px">${pl.boxes.map(([h, items]) => `<div class="box"><h3>${h}</h3><ul>${items.map(i => `<li>${i}</li>`).join('')}</ul></div>`).join('')}</div>
    <div class="box lime" style="margin-top:20px"><h3>Form factors drawn</h3><p>${pl.forms}. Every one of the ${S.list.length} screens is drawn for each, in screen-ID order (O onboarding · L library · B browse · S search · H history · M title · R reader · T settings). IDs match the inventory in 2.3; mockups are in the dark theme unless noted.</p></div>`));
  ffs.forEach((ffId, fi) => {
    const f = FF[ffId]; const per = PER[ffId]; const z = ZOOM[ffId];
    for (let i = 0; i < S.list.length; i += per) {
      const grp = S.list.slice(i, i + per);
      const groups = [...new Set(grp.map(s => s.group))].join(' · ');
      const sec = `${num}.${fi + 1}`;
      out.push(P.page(pl.title, `${f.label}`, `
        <div class="mk-top"><span class="kicker" style="margin:0">${sec} · ${f.label} <i>${f.dims}</i></span><span class="mk-range">${grp[0].id}–${grp[grp.length - 1].id} · ${groups}</span></div>
        <div class="mk-row ${per > 2 ? 'ph' : 'tb'}" style="margin-top:${Math.max(8, Math.round((790 - (f.h * z + 30 + (per > 2 ? 72 : 36))) / 2))}px">${grp.map(s => P.mock(s.id, ffId, { zoom: z, desc: s.desc })).join('')}</div>`, { toc: i === 0 ? `${f.label}` : null }));
    }
  });
  return out;
}
ch(8, platformChapter(8, 'ios', ['iphone', 'ipad']));
ch(9, platformChapter(9, 'android', ['aphone', 'atab']));
const win = platformChapter(10, 'windows', ['win']);
const compactSets = [['L1', 'B2', 'M1'], ['R1', 'S1', 'T1']];
compactSets.forEach((set, i) => win.push(P.page('Windows', 'Compact window', `
  <div class="mk-top"><span class="kicker" style="margin:0">10.2 · Compact window <i>600 × 900 epx</i></span><span class="mk-range">${i === 0 ? 'The pane collapses to a hamburger; content keeps phone-like density' : 'Reader, search and settings in a narrow window'}</span></div>
  <div class="mk-row tb" style="margin-top:20px">${set.map(id => P.mock(id, 'winc', { zoom: ZOOM.winc, desc: byId[id].desc })).join('')}</div>`, { toc: i === 0 ? 'Compact window' : null })));
ch(10, win);
ch(11, require('./doc/delivery')(P, '11'));

// ---------- numbering & TOC
const coverPage = { kind: 'cover' };
const pages = [coverPage, { kind: 'toc' }, ...chapters];
pages.forEach((p, i) => { p.n = i + 1; });
const total = pages.length;
const toc = [];
const seen = new Set();
for (const p of pages) {
  if (p.kind === 'opener') toc.push({ ch: true, num: p.num, title: p.title, n: p.n });
  else if (p.kind === 'page') {
    const t = p.o && p.o.toc !== undefined ? p.o.toc : p.title;
    const k = p.chapter + '|' + t;
    if (t && !seen.has(k)) { seen.add(k); toc.push({ title: t, n: p.n }); }
  }
}

function tocCols() {
  const cols = [[], [], []]; let ci = 0; const breaks = ['4', '8'];
  for (const t of toc) { if (t.ch && breaks.includes(t.num)) ci++; cols[Math.min(ci, 2)].push(t); }
  return cols;
}
// ---------- page html
const covers = D.MANGA.map(m => `covers/${m.id}.svg`);
const wall = (seed) => { const a = []; for (let i = 0; i < 15; i++) a.push(covers[(i * 7 + seed) % covers.length]); return `<div class="wall">${a.map(c => `<img src="${c}">`).join('')}</div><div class="fade"></div>`; };
const foot = (p) => `<div class="pg-f"><span class="lg">${appLogo(18, 5)} Comicly</span><span>${DOC_TITLE} · ${VERSION}</span><span>${p.n} / ${total}</span></div>`;
function html(p) {
  if (p.kind === 'cover') return `<section class="pg-doc cover-pg doc">
    <div class="cv-l">
      <div style="display:flex;align-items:center;gap:22px">${appLogo(96, 22)}<span class="pill">${VERSION}</span></div>
      <div class="wordmark" style="margin-top:34px">Comicly</div>
      <div class="cv-sub">${DOC_TITLE}</div>
      <p class="cv-p">A native manga, manhwa, manhua and webtoon reader for iOS, Android and Windows — built around your tracker, your sources and your device’s AI hardware.</p>
      <div class="cv-meta"><span>${S.list.length} screens</span><span>6 form factors</span><span>${total} pages</span><span>Lime 14-0452 TCX</span></div>
    </div>
    <div class="cv-r">
      <div class="cv-win">${P.mock('L1', 'win', { zoom: 0.5, cap: 'Windows' })}</div>
      <div class="cv-ph1">${P.mock('M1', 'iphone', { zoom: 0.62, cap: 'iPhone' })}</div>
      <div class="cv-ph2">${P.mock('R1', 'aphone', { zoom: 0.6, cap: 'Android' })}</div>
    </div>
    <div class="pg-f"><span class="lg">${appLogo(18, 5)} Comicly</span><span>Private draft for NTXetyee & friends</span><span>1 / ${total}</span></div></section>`;
  if (p.kind === 'toc') return `<section class="pg-doc doc"><div class="pg-h"><span><b>Contents</b></span><span>Comicly · ${DOC_TITLE}</span></div>
    <div class="pg-c"><h1 style="font-size:40px;margin-bottom:18px">Contents</h1><div class="toc">${tocCols().map(col => `<div class="toc-col">${col.map(t => t.ch ? `<div class="ch"><em>${t.num}</em>&nbsp;${t.title}<i></i><em>${t.n}</em></div>` : `<div>${t.title}<i></i><em>${t.n}</em></div>`).join('')}</div>`).join('')}</div></div>${foot(p)}</section>`;
  if (p.kind === 'opener') return `<section class="pg-doc doc"><div class="opener">${wall(+p.num * 3)}<div class="num">${p.num.padStart(2, '0')}</div><h1>${p.title}</h1><p>${p.text}</p></div>${foot(p)}</section>`;
  return `<section class="pg-doc doc"><div class="pg-h"><span><b>${p.chapter}</b> &nbsp;·&nbsp; ${p.title}</span><span>Comicly · ${DOC_TITLE}</span></div><div class="pg-c ${p.o.tight ? 'tight' : ''}">${p.html}</div>${foot(p)}</section>`;
}

const body = pages.map(html).join('\n');
const file = R.writeHtml('doc.html', body);
fs.writeFileSync(path.join(R.OUT, 'outline.json'), JSON.stringify(toc));
console.log(`pages: ${total}, toc entries: ${toc.length}, html: ${(fs.statSync(file).size / 1e6).toFixed(1)} MB`);
if (errors.length) console.log('RENDER ERRORS:\n' + errors.join('\n'));
if (!htmlOnly) {
  const pdfFile = path.join(R.OUT, 'Comicly-Design-Document.pdf');
  const t = Date.now();
  R.pdf(file, pdfFile).then(() => {
    const final = path.join(__dirname, '..', 'Comicly-Design-Document.pdf');
    require('child_process').execFileSync('python3', [path.join(__dirname, '..', 'tools', 'finish.py'), pdfFile, path.join(R.OUT, 'outline.json'), final], { stdio: 'inherit' });
    console.log(`pdf: ${final} ${(fs.statSync(final).size / 1e6).toFixed(1)} MB in ${((Date.now() - t) / 1000).toFixed(0)} s`);
  });
}
