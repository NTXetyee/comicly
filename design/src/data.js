// Fictional sample content for mockups. No real covers or artwork are used.
const fs = require('fs');
const path = require('path');

function rng(seed) {
  let s = 0;
  for (const c of String(seed)) s = (s * 31 + c.charCodeAt(0)) >>> 0;
  return () => { s = (s * 1664525 + 1013904223) >>> 0; return s / 4294967296; };
}

const MANGA = [
  { id: 'ashen', title: 'Ashen Crown', author: 'Rei Kanzaki', type: 'Manga', status: 'Ongoing', tags: ['Action', 'Dark Fantasy', 'Revenge'], pal: ['#2B0F12', '#B23A2E', '#F2C14E'], art: 'sun', ch: 112, read: 97, folder: 'reading', score: 87, unread: 15 },
  { id: 'ramen', title: 'Midnight Ramen Club', author: 'Hina Morioka', type: 'Manga', status: 'Ongoing', tags: ['Slice of Life', 'Comedy', 'Food'], pal: ['#10233B', '#E07A2F', '#F7E6C4'], art: 'city', ch: 64, read: 64, folder: 'reading', score: 82, unread: 0 },
  { id: 'ninth', title: 'Blade of the Ninth Sky', author: 'Lu Feng', type: 'Manhua', status: 'Ongoing', tags: ['Cultivation', 'Action', 'Martial Arts'], pal: ['#0C1A2A', '#3C8DBC', '#D7F1FF'], art: 'peaks', ch: 431, read: 418, folder: 'reading', score: 78, unread: 13 },
  { id: 'ocean', title: 'Ocean Under Glass', author: 'Mio Tachibana', type: 'Manga', status: 'Completed', tags: ['Romance', 'Drama'], pal: ['#062A33', '#1FA4A0', '#C9F2E9'], art: 'waves', ch: 48, read: 48, folder: 'completed', score: 91, unread: 0 },
  { id: 'janitor', title: 'Level 99 Janitor', author: 'Park Ji-ho', type: 'Manhwa', status: 'Ongoing', tags: ['Action', 'Comedy', 'System'], pal: ['#16161F', '#7A5CFF', '#9FC131'], art: 'grid', ch: 156, read: 151, folder: 'reading', score: 80, unread: 5 },
  { id: 'lantern', title: 'The Lantern Keeper', author: 'Aoi Shirase', type: 'Manga', status: 'Ongoing', tags: ['Fantasy', 'Mystery'], pal: ['#1A1208', '#D9922E', '#FFE7A8'], art: 'moon', ch: 39, read: 12, folder: 'reading', score: 0, unread: 27 },
  { id: 'neon', title: 'Neon Ronin', author: 'Daichi Kuroe', type: 'Manga', status: 'Hiatus', tags: ['Sci-Fi', 'Action', 'Cyberpunk'], pal: ['#12051F', '#FF3D8B', '#3DF5FF'], art: 'city', ch: 77, read: 40, folder: 'onhold', score: 74, unread: 37 },
  { id: 'spring', title: 'Spring at Koen High', author: 'Sana Yuzuki', type: 'Manga', status: 'Ongoing', tags: ['Romance', 'School', 'Comedy'], pal: ['#3A1530', '#F28DB2', '#FFF0F5'], art: 'petals', ch: 58, read: 0, folder: 'planning', score: 0, unread: 58 },
  { id: 'dragon', title: 'Dragonbone Courier', author: 'Toma Ishida', type: 'Manga', status: 'Ongoing', tags: ['Adventure', 'Fantasy'], pal: ['#132313', '#5E9E3A', '#E8F5C8'], art: 'peaks', ch: 91, read: 88, folder: 'reading', score: 85, unread: 3 },
  { id: 'iron', title: 'Iron Petal', author: 'Seo Yun-ah', type: 'Manhwa', status: 'Ongoing', tags: ['Action', 'Revenge', 'Historical'], pal: ['#1E0B0B', '#C9184A', '#FFB3C1'], art: 'petals', ch: 132, read: 132, folder: 'reading', score: 88, unread: 0 },
  { id: 'bakery', title: 'Hollow Moon Bakery', author: 'Kei Amano', type: 'Manga', status: 'Completed', tags: ['Slice of Life', 'Supernatural'], pal: ['#1C1530', '#9D8CF2', '#FDE9C9'], art: 'moon', ch: 34, read: 34, folder: 'completed', score: 86, unread: 0 },
  { id: 'frost', title: 'Return of the Frost Sovereign', author: 'Bai Qing', type: 'Manhua', status: 'Ongoing', tags: ['Cultivation', 'Reincarnation'], pal: ['#0A1A2E', '#7FD1FF', '#FFFFFF'], art: 'shards', ch: 268, read: 0, folder: 'planning', score: 0, unread: 268 },
  { id: 'wolves', title: 'Paper Wolves', author: 'Jun Sakuraba', type: 'Manga', status: 'Ongoing', tags: ['Thriller', 'Psychological'], pal: ['#0E0E0E', '#E6E6E6', '#C1121F'], art: 'shards', ch: 45, read: 20, folder: 'dropped', score: 62, unread: 25 },
  { id: 'orchard', title: 'Starlit Orchard', author: 'Han Bora', type: 'Webtoon', status: 'Ongoing', tags: ['Romance', 'Fantasy', 'Full Color'], pal: ['#1B2A1A', '#F4A259', '#FFE8C2'], art: 'sun', ch: 103, read: 99, folder: 'reading', score: 84, unread: 4 },
  { id: 'kaiju', title: 'Kaiju Apartment 3B', author: 'Yota Mori', type: 'Manga', status: 'Ongoing', tags: ['Comedy', 'Monsters'], pal: ['#24301A', '#9FC131', '#F6FFE0'], art: 'grid', ch: 29, read: 29, folder: 'reading', score: 79, unread: 0 },
  { id: 'carto', title: 'The Last Cartographer', author: 'Noa Hidaka', type: 'Manga', status: 'Ongoing', tags: ['Adventure', 'Mystery'], pal: ['#2A2116', '#C8A165', '#F5ECD9'], art: 'waves', ch: 52, read: 0, folder: 'planning', score: 0, unread: 52 },
  { id: 'velvet', title: 'Velvet Arena', author: 'Riko Asami', type: 'Manga', status: 'Ongoing', tags: ['Sports', 'Drama'], pal: ['#2A0E2E', '#B5179E', '#F9C6F1'], art: 'grid', ch: 70, read: 66, folder: 'favorites', score: 81, unread: 4 },
  { id: 'doom', title: 'Seven Days to Doomsday', author: 'Kaito Nanase', type: 'Manhwa', status: 'Ongoing', tags: ['Thriller', 'Survival'], pal: ['#1A0F05', '#F77F00', '#FCBF49'], art: 'sun', ch: 88, read: 30, folder: 'onhold', score: 70, unread: 58 },
];
const BY = Object.fromEntries(MANGA.map(m => [m.id, m]));

const FOLDERS = [
  { id: 'reading', name: 'Reading', tracker: true },
  { id: 'planning', name: 'Plan to Read', tracker: true },
  { id: 'completed', name: 'Completed', tracker: true },
  { id: 'onhold', name: 'On Hold', tracker: true },
  { id: 'dropped', name: 'Dropped', tracker: true },
  { id: 'rereading', name: 'Rereading', tracker: true },
  { id: 'favorites', name: 'Favorites', tracker: false },
  { id: 'weekend', name: 'Weekend binge', tracker: false },
];
const folderCount = id => MANGA.filter(m => m.folder === id).length + ({ reading: 31, planning: 18, completed: 44, onhold: 6, dropped: 3, rereading: 2, favorites: 11, weekend: 7 }[id] || 0);

const TRACKERS = [
  { id: 'anilist', name: 'AniList', short: 'AL', color: '#02A9FF', fg: '#fff', auth: 'OAuth', user: 'ntx' },
  { id: 'mal', name: 'MyAnimeList', short: 'MAL', color: '#2E51A2', fg: '#fff', auth: 'OAuth (PKCE)' },
  { id: 'mangaupdates', name: 'MangaUpdates', short: 'MU', color: '#F69331', fg: '#1a1a1a', auth: 'Username + password' },
  { id: 'kitsu', name: 'Kitsu', short: 'K', color: '#F75239', fg: '#fff', auth: 'Username + password' },
  { id: 'mangabaka', name: 'MangaBaka', short: 'MB', color: '#FF7A59', fg: '#fff', auth: 'OAuth' },
  { id: 'mangadex', name: 'MangaDex', short: 'MD', color: '#FF6740', fg: '#fff', auth: 'OAuth (personal client)' },
];
const TR = Object.fromEntries(TRACKERS.map(t => [t.id, t]));

const SOURCES = [
  { id: 'comix', name: 'Comix', host: 'comix.st', lang: 'EN', version: '1.0.0', color: '#9FC131', fg: '#11170A', short: 'Cx', installed: true, nsfw: false },
  { id: 'mangadex', name: 'MangaDex', host: 'mangadex.org', lang: 'Multi', version: '1.4.2', color: '#FF6740', fg: '#fff', short: 'MD', installed: true, nsfw: false },
  { id: 'example1', name: 'Example Scans', host: 'example-scans.test', lang: 'EN', version: '0.9.0', color: '#5B6CFF', fg: '#fff', short: 'ES', installed: false, nsfw: false },
  { id: 'example2', name: 'Example Toons', host: 'example-toons.test', lang: 'EN', version: '2.1.0', color: '#22B8CF', fg: '#05252b', short: 'ET', installed: false, nsfw: false },
  { id: 'example3', name: 'Example Manhua', host: 'example-manhua.test', lang: 'EN', version: '1.2.0', color: '#F59F00', fg: '#2b1d00', short: 'EM', installed: false, nsfw: false },
  { id: 'example4', name: 'Example 18+', host: 'example-adult.test', lang: 'EN', version: '1.0.3', color: '#E64980', fg: '#fff', short: '18', installed: false, nsfw: true },
];
const SRC = Object.fromEntries(SOURCES.map(s => [s.id, s]));

const CH_TITLES = ['The Ember Oath', 'Crown of Cinders', 'A Debt in Ash', 'Night Market', 'Under the Iron Bridge', 'The Third Gate', 'Smoke Signals', 'What the River Took', 'Kingslayer', 'Quiet Before', 'Old Wounds', 'Ashfall', 'The Long Road', 'Embers', 'Return'];
function chapters(m, n = 14, opts = {}) {
  const r = rng(m.id + 'ch');
  const out = [];
  const days = ['Today', 'Yesterday', '3 days ago', 'Dec 9', 'Dec 2', 'Nov 25', 'Nov 18', 'Nov 11', 'Nov 4', 'Oct 28', 'Oct 21', 'Oct 14', 'Oct 7', 'Sep 30', 'Sep 23'];
  for (let i = 0; i < n; i++) {
    const num = m.ch - i;
    out.push({
      num, title: CH_TITLES[(num * 7) % CH_TITLES.length], date: days[i] || 'Sep 2025', group: i % 5 === 3 ? 'Lantern Scans' : 'Comix Official',
      read: num <= m.read, progress: num === m.read + 1 ? 0.42 : 0,
      dl: opts.dl ? (i >= 2 && i <= 5 ? (i === 3 ? 'upscaled' : 'done') : i === 1 ? 'queued' : null) : null,
      vol: Math.ceil(num / 9),
    });
  }
  return out;
}

// ---------- Cover art (SVG files, fonts limited to system Inter) ----------
function coverSVG(m) {
  const r = rng(m.id);
  const [a, b, c] = m.pal;
  const W = 300, H = 450;
  let art = '';
  if (m.art === 'sun') {
    art += `<circle cx="${150 + (r() - .5) * 80}" cy="190" r="${90 + r() * 30}" fill="${b}" opacity=".95"/>`;
    art += `<circle cx="150" cy="190" r="150" fill="none" stroke="${c}" stroke-width="2" opacity=".35"/>`;
    art += `<path d="M0 330 L70 250 L120 300 L190 210 L300 320 L300 450 L0 450Z" fill="${a}" opacity=".95"/>`;
    art += `<path d="M138 250 l12 -60 l12 60 l-6 70 h-12z" fill="${c}" opacity=".9"/>`;
  } else if (m.art === 'city') {
    for (let i = 0; i < 11; i++) { const w = 22 + r() * 30, x = i * 28 - 10, h = 90 + r() * 200; art += `<rect x="${x}" y="${450 - h}" width="${w}" height="${h}" fill="${i % 2 ? b : a}" opacity="${.55 + r() * .4}"/>`; for (let j = 0; j < 6; j++) art += `<rect x="${x + 5 + (j % 2) * 10}" y="${460 - h + 20 + j * 18}" width="5" height="7" fill="${c}" opacity="${r() > .4 ? .9 : .2}"/>`; }
    art += `<circle cx="230" cy="90" r="34" fill="${c}" opacity=".85"/>`;
  } else if (m.art === 'peaks') {
    art += `<path d="M0 360 L60 220 L110 290 L170 140 L240 280 L300 200 L300 450 L0 450Z" fill="${b}" opacity=".85"/>`;
    art += `<path d="M0 400 L90 300 L150 360 L220 280 L300 380 L300 450 L0 450Z" fill="${a}"/>`;
    art += `<path d="M160 160 L170 140 L182 168Z" fill="${c}"/>`;
    for (let i = 0; i < 18; i++) art += `<circle cx="${r() * 300}" cy="${r() * 170}" r="${r() * 1.8 + .4}" fill="${c}"/>`;
  } else if (m.art === 'waves') {
    for (let i = 0; i < 7; i++) { const y = 210 + i * 34; art += `<path d="M0 ${y} Q 37 ${y - 22} 75 ${y} T 150 ${y} T 225 ${y} T 300 ${y} V 450 H 0Z" fill="${i % 2 ? b : a}" opacity="${.35 + i * .09}"/>`; }
    art += `<circle cx="80" cy="120" r="40" fill="${c}" opacity=".8"/>`;
  } else if (m.art === 'grid') {
    for (let i = 0; i < 6; i++) for (let j = 0; j < 9; j++) if (r() > .45) art += `<rect x="${i * 50 + 4}" y="${j * 50 + 4}" width="42" height="42" rx="6" fill="${r() > .7 ? c : b}" opacity="${.25 + r() * .6}"/>`;
    art += `<rect x="70" y="150" width="160" height="160" rx="22" fill="${a}" stroke="${c}" stroke-width="4"/>`;
    art += `<path d="M120 200 h60 v60 h-60z" fill="${b}"/>`;
  } else if (m.art === 'moon') {
    art += `<circle cx="160" cy="170" r="95" fill="${c}" opacity=".92"/><circle cx="200" cy="140" r="85" fill="${a}"/>`;
    for (let i = 0; i < 30; i++) art += `<circle cx="${r() * 300}" cy="${r() * 330}" r="${r() * 1.6 + .3}" fill="${c}"/>`;
    art += `<path d="M0 380 Q150 300 300 380 V450 H0Z" fill="${b}" opacity=".8"/>`;
  } else if (m.art === 'petals') {
    for (let i = 0; i < 26; i++) { const x = r() * 300, y = r() * 450, s = 6 + r() * 14; art += `<ellipse cx="${x}" cy="${y}" rx="${s}" ry="${s / 2.2}" transform="rotate(${r() * 180} ${x} ${y})" fill="${i % 3 ? b : c}" opacity="${.4 + r() * .5}"/>`; }
    art += `<path d="M150 120 C 210 170 210 270 150 330 C 90 270 90 170 150 120Z" fill="${b}"/>`;
  } else if (m.art === 'shards') {
    for (let i = 0; i < 14; i++) { const x = r() * 300, y = r() * 450; art += `<path d="M${x} ${y} l${30 + r() * 60} ${-20 - r() * 70} l${-10 + r() * 20} ${80 + r() * 60}z" fill="${i % 2 ? b : c}" opacity="${.3 + r() * .6}"/>`; }
  }
  const words = m.title.toUpperCase().split(' ');
  const lines = [];
  let cur = '';
  for (const w of words) { if ((cur + ' ' + w).trim().length > 11 && cur) { lines.push(cur); cur = w; } else cur = (cur + ' ' + w).trim(); }
  lines.push(cur);
  const fs_ = lines.length > 2 ? 30 : 36;
  const ty = 92;
  const txt = lines.map((l, i) => `<text x="22" y="${ty + i * (fs_ + 2)}" font-family="Inter Display, Inter, sans-serif" font-weight="900" font-size="${fs_}" fill="${c}" letter-spacing="-0.5">${l}</text>`).join('');
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${W} ${H}" width="${W}" height="${H}">
<defs><linearGradient id="g" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${a}"/><stop offset="1" stop-color="${b}" stop-opacity=".55"/></linearGradient>
<linearGradient id="s" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#000" stop-opacity=".55"/><stop offset=".35" stop-color="#000" stop-opacity="0"/></linearGradient></defs>
<rect width="${W}" height="${H}" fill="${a}"/><rect width="${W}" height="${H}" fill="url(#g)"/>${art}<rect width="${W}" height="${H}" fill="url(#s)"/>${txt}
<text x="22" y="430" font-family="Inter, sans-serif" font-weight="600" font-size="13" fill="${c}" opacity=".85" letter-spacing="2">${m.author.toUpperCase()}</text></svg>`;
}

// Manga-style page art: panels, silhouettes and speech bubbles with placeholder lines.
function pageSVG(seed, { color = false, w = 800, h = 1200, kind = 'page' } = {}) {
  const r = rng(seed);
  const ink = '#141414', paper = color ? '#FBF7EE' : '#F4F2EC';
  let s = `<rect width="${w}" height="${h}" fill="${paper}"/>`;
  const panels = [];
  if (kind === 'strip') {
    let y = 30;
    while (y < h - 80) { const ph = 260 + r() * 340; panels.push([40, y, w - 80, Math.min(ph, h - y - 30)]); y += ph + 90 + r() * 120; }
  } else {
    const rows = 3 + Math.floor(r() * 2); let y = 34; const gh = (h - 34 * 2 - (rows - 1) * 18) / rows;
    for (let i = 0; i < rows; i++) { if (r() > .45) { const sp = 0.38 + r() * .24; const w1 = (w - 68 - 18) * sp; panels.push([34, y, w1, gh]); panels.push([34 + w1 + 18, y, w - 68 - 18 - w1, gh]); } else panels.push([34, y, w - 68, gh]); y += gh + 18; }
  }
  const tones = color ? ['#F2C6A0', '#9CC5E8', '#C7E3A6', '#E8B4C8', '#F5DE9A', '#B9B4E8'] : ['#D9D6CF', '#BDB9B1', '#9E9A93', '#E7E4DD'];
  panels.forEach((p, i) => {
    const [x, y, pw, ph] = p; const t = tones[Math.floor(r() * tones.length)];
    s += `<rect x="${x}" y="${y}" width="${pw}" height="${ph}" fill="${t}"/>`;
    // background lines
    if (!color && r() > .4) for (let k = 0; k < 12; k++) s += `<line x1="${x}" y1="${y + k * ph / 12}" x2="${x + pw}" y2="${y + k * ph / 12 + r() * 20}" stroke="${ink}" stroke-opacity=".12" stroke-width="2"/>`;
    if (color && r() > .5) s += `<circle cx="${x + pw * r()}" cy="${y + ph * .3}" r="${ph * .25}" fill="#fff" opacity=".35"/>`;
    // figure silhouette
    const fx = x + pw * (.25 + r() * .5), fy = y + ph * (.35 + r() * .2), sc = Math.min(pw, ph) / 260;
    const skin = color ? '#F3D2B8' : '#FFFFFF', hair = color ? ['#3B2A20', '#6B3FA0', '#1F3B5C', '#A23B2E'][Math.floor(r() * 4)] : ink;
    s += `<g transform="translate(${fx} ${fy}) scale(${sc})"><path d="M-70 200 Q-60 90 0 85 Q60 90 70 200Z" fill="${color ? ['#2E4057', '#8C2F39', '#3D5A3D', '#5B4B8A'][Math.floor(r() * 4)] : ink}"/><circle cx="0" cy="30" r="48" fill="${skin}" stroke="${ink}" stroke-width="4"/><path d="M-50 25 Q-45 -30 0 -22 Q50 -30 52 30 Q30 0 0 5 Q-25 0 -50 25Z" fill="${hair}"/><circle cx="-16" cy="36" r="5" fill="${ink}"/><circle cx="16" cy="36" r="5" fill="${ink}"/></g>`;
    // speech bubble
    if (r() > .35) {
      const bw = Math.min(pw * .42, 200), bh = 70 + r() * 40, bx = x + (r() > .5 ? 14 : pw - bw - 14), by = y + 14;
      s += `<ellipse cx="${bx + bw / 2}" cy="${by + bh / 2}" rx="${bw / 2}" ry="${bh / 2}" fill="#fff" stroke="${ink}" stroke-width="3"/>`;
      for (let k = 0; k < 3; k++) s += `<rect x="${bx + bw * .22}" y="${by + bh * .3 + k * 12}" width="${bw * (.56 - k * .1)}" height="5" rx="2.5" fill="${ink}" opacity=".75"/>`;
    }
    s += `<rect x="${x}" y="${y}" width="${pw}" height="${ph}" fill="none" stroke="${ink}" stroke-width="5"/>`;
  });
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${w} ${h}" width="${w}" height="${h}">${s}</svg>`;
}

function writeAssets(dir) {
  fs.mkdirSync(path.join(dir, 'covers'), { recursive: true });
  fs.mkdirSync(path.join(dir, 'pages'), { recursive: true });
  for (const m of MANGA) fs.writeFileSync(path.join(dir, 'covers', m.id + '.svg'), coverSVG(m));
  for (let i = 1; i <= 8; i++) fs.writeFileSync(path.join(dir, 'pages', `p${i}.svg`), pageSVG('page' + i));
  for (let i = 1; i <= 4; i++) fs.writeFileSync(path.join(dir, 'pages', `w${i}.svg`), pageSVG('strip' + i, { color: true, w: 800, h: 2400, kind: 'strip' }));
}

module.exports = { MANGA, BY, FOLDERS, folderCount, TRACKERS, TR, SOURCES, SRC, chapters, writeAssets, rng };
