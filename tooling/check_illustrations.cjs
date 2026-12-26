const { chromium } = require('playwright-core');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const fix = fs.readFileSync(path.join(__dirname,
  '../app/src/main/java/io/github/hanashiori/reader/data/IllustrationFlow.kt'), 'utf8').split('"""')[1];
const svg = (w,h) => 'data:image/svg+xml,' + encodeURIComponent(
  `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}"><rect width="100%" height="100%"/></svg>`);

(async () => {
  const browser = await chromium.launch({channel:'chrome'});
  try {
    const page = await browser.newPage();
    for (const [width,height] of [[915,412],[412,915],[768,800]]) {
      await page.setViewportSize({width,height});
      await page.setContent(`<style>
        body,p{margin:0}.plate{display:flex;height:98vh;align-items:center;justify-content:center;flex-direction:column}
        .plate img{max-width:100%;height:auto;flex-shrink:0}
        </style><div class="plate"><img src="${svg(1443,2048)}"></div><p id="after">正文</p>
        <div><img id="icon" src="${svg(16,16)}"></div>
        <div class="hana-page-only"><img id="cover" src="${svg(400,600)}"></div>`);
      await page.evaluate(() => Promise.all([...document.images].map(img => img.decode())));
      const overlap = () => page.evaluate(() => document.images[0].getBoundingClientRect().bottom
        - document.querySelector('#after').getBoundingClientRect().top);
      if (width > height) assert.ok(await overlap() > 0, 'fixture must reproduce overlap');
      await page.addScriptTag({content:fix});
      assert.ok(await overlap() <= 1);
      assert.ok(await page.evaluate(() => document.images[0].offsetHeight > 0));
      assert.equal(await page.locator('#icon[style],#cover[style]').count(),0);
    }
    console.log('Illustration layout passed');
  } finally {
    await browser.close();
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
