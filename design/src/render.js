// Shared render helpers: write assets + html, screenshot or print with Playwright.
const fs = require('fs');
const path = require('path');
const { writeAssets } = require('./data');
const OUT = path.join(__dirname, '..', 'out');

function css() {
  return ['common', 'ios', 'md', 'win', 'screens', 'doc'].filter(n => fs.existsSync(path.join(__dirname, 'css', n + '.css'))).map(n => `<link rel="stylesheet" href="../src/css/${n}.css">`).join('\n');
}
function writeHtml(name, body, extraHead = '') {
  fs.mkdirSync(OUT, { recursive: true });
  writeAssets(OUT);
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Comicly Design Document</title>${css()}${extraHead}</head><body>${body}</body></html>`;
  const f = path.join(OUT, name);
  fs.writeFileSync(f, html);
  return f;
}
async function shoot(htmlFile, pngFile, o = {}) {
  const { chromium } = require('playwright');
  const b = await chromium.launch();
  const p = await b.newPage({ viewport: { width: o.w || 1600, height: o.h || 1000 }, deviceScaleFactor: o.scale || 1 });
  await p.goto('file://' + htmlFile);
  await p.evaluate(() => document.fonts.ready);
  await p.waitForTimeout(300);
  await p.screenshot({ path: pngFile, fullPage: !!o.full });
  await b.close();
}
async function pdf(htmlFile, pdfFile, o = {}) {
  const { chromium } = require('playwright');
  const b = await chromium.launch();
  const p = await b.newPage();
  await p.goto('file://' + htmlFile, { waitUntil: 'load', timeout: 0 });
  await p.evaluate(() => document.fonts.ready);
  await p.waitForTimeout(800);
  await p.pdf({ path: pdfFile, width: (o.w || 1600) + 'px', height: (o.h || 1000) + 'px', printBackground: true, margin: { top: 0, right: 0, bottom: 0, left: 0 }, timeout: 0 });
  await b.close();
}
module.exports = { writeHtml, shoot, pdf, OUT };
