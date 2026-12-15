// usage: node tools/test.js <screenKey> <ff,ff> [out.png]
const path = require('path');
const R = require('../src/render');
const FF = require('../src/ff');
const kits = { ios: require('../src/kits/ios'), md: (()=>{try{return require('../src/kits/md')}catch(e){return null}})(), win: (()=>{try{return require('../src/kits/win')}catch(e){return null}})() };
const S = require('../src/screens');
const [key, ffs, out] = process.argv.slice(2);
const list = ffs.split(',');
const keys = key.split(',');
let body = '<div style="display:flex;flex-wrap:wrap;gap:30px;padding:30px;background:#333;align-items:flex-start">';
for (const kk of keys) for (const id of list) { const f = FF[id]; const sc = S.all[kk]; body += `<div style="zoom:${f.w>900?0.6:1}">${sc.render(kits[f.kit], f)}</div>`; }
body += '</div>';
const html = R.writeHtml('test.html', body);
(async () => { await R.shoot(html, out || '/tmp/claude-0/s/457298302138/scratchpad/test.png', { w: 1700, h: 1000, full: true }); console.log('ok'); })();
