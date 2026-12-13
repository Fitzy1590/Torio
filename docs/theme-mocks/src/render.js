// Usage: node render.js  (run from this folder; needs playwright). Writes ../<theme>/<screen>.png
const { chromium } = require('playwright');
const path = require('path'), fs = require('fs');
const themes = ['vinyl','amoled','material','glass','paper','slate'];
const screens = ['player','search','library','settings'];
(async () => {
  const b = await chromium.launch();
  const ctx = await b.newContext({ viewport: { width: 412, height: 892 }, deviceScaleFactor: 2 });
  const pg = await ctx.newPage();
  for (const t of themes) for (const s of screens) {
    await pg.goto('file://' + path.resolve(__dirname, 'mock.html') + `?t=${t}&s=${s}`);
    await pg.waitForSelector('body[data-ready]');
    await pg.waitForTimeout(150);
    fs.mkdirSync(path.resolve(__dirname, '..', t), { recursive: true });
    await pg.screenshot({ path: path.resolve(__dirname, '..', t, `${s}.png`) });
  }
  await b.close();
})();
