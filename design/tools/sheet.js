// Contact sheet: node tools/sheet.js <ff> <fromIdx> <toIdx> <zoom> <perRow> <out.png>
const R = require('../src/render');
const FF = require('../src/ff');
const kits = { ios: require('../src/kits/ios') };
try { kits.md = require('../src/kits/md'); } catch (e) { if (!/Cannot find module/.test(e.message)) throw e; }
try { kits.win = require('../src/kits/win'); } catch (e) { if (!/Cannot find module/.test(e.message)) throw e; }
const S = require('../src/screens');
const [ffid, a, b, z, per, out] = process.argv.slice(2);
const f = FF[ffid];
const items = S.list.slice(+a, +b);
const errs = [];
let body = `<div style="display:grid;grid-template-columns:repeat(${per},max-content);gap:18px;padding:18px;background:#3a3a3a;font-family:Inter;color:#fff">`;
for (const s of items) {
  let h;
  try { h = s.render(kits[f.kit], f); } catch (e) { errs.push(s.id + ': ' + e.stack.split('\n').slice(0,3).join(' | ')); h = `<div style="width:${f.w}px;height:${f.h}px;background:#900;color:#fff;padding:20px">${e.message}</div>`; }
  body += `<div><div style="font-size:${12/z}px;zoom:${z};margin-bottom:4px">${s.id} ${s.name}</div><div style="zoom:${z}">${h}</div></div>`;
}
body += '</div>';
const html = R.writeHtml('sheet.html', body);
(async () => { await R.shoot(html, out, { w: 1800, h: 900, full: true }); console.log(errs.join('\n') || 'no errors'); })();
