/** Run like check_horizontal.cjs. A stalled preload must not hold up the reader. */
const { chromium } = require('playwright-core');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const script = fs.readFileSync(path.join(__dirname,
  '../app/src/main/java/io/github/hanashiori/reader/data/ReaderScript.kt'), 'utf8').split('"""')[1];

(async () => {
  const browser = await chromium.launch({channel:'chrome'});
  try {
    const page = await browser.newPage({viewport:{width:400,height:720}});
    const errors = [];
    page.on('pageerror', e => errors.push(e));
    let pending = false;
    await page.route('https://book.invalid/slow.png', () => { pending = true; });
    const placeholder = 'data:image/svg+xml,%3Csvg xmlns="http://www.w3.org/2000/svg" width="300" height="300"/%3E';
    await page.setContent(`<!doctype html><style>body{margin:0} img{display:block}</style>
      <div id="book"><template class="hana-chapter-template" data-spine="0">
      <section class="chapter" data-spine="0">正文
      <img id="cover" src='${placeholder}' data-hana-src='${placeholder}%20'>
      <div style="height:1100px">插图后的正文</div>
      <img data-hana-src="https://book.invalid/slow.png" src='${placeholder}'>
      <div style="height:3000px"></div>
      <img id="target" data-hana-src='${placeholder}%20' src='${placeholder}'>
      <div style="height:900px"></div></section></template></div>`);
    await page.addScriptTag({content:script});
    const result = await page.evaluate(async () => {
      const decoded = [];
      const decode = HTMLImageElement.prototype.decode;
      HTMLImageElement.prototype.decode = function() {
        decoded.push(this.id);
        return decode.call(this);
      };
      window.HanaPos = {layout(){},update(){},linkHistory(){}};
      Hana.setMode('vertical');
      const start = performance.now();
      await Hana.restoreStartPosition(0,0,0,0,1);
      const restored = performance.now();
      const beforeLink = decoded.slice();
      const ok = await Hana.goLink(0,'target');
      const target = document.getElementById('target');
      return {restoreMs:Math.round(restored-start), linkMs:Math.round(performance.now()-restored),
        beforeLink, ok, top:target.getBoundingClientRect().top,
        loaded:target.src === target.dataset.hanaSrc && target.naturalWidth > 0};
    });
    console.log(result);

    assert(pending);
    assert(result.restoreMs < 1500 && result.linkMs < 1500);
    assert(!result.beforeLink.includes('target'));
    assert(result.ok && result.loaded && Math.abs(result.top-12)<1);
    // A separate column for each chapter, with the target outside the initial window.
    await page.goto('about:blank');
    await page.setContent(`<!doctype html><style>html{overflow:hidden}body{margin:0;column-width:100vw;
      column-gap:0;column-fill:auto}#book{display:contents}section{break-before:column}</style>
      <div id="book">${[0,1,2,3,4].map(i=>`
        <template class="hana-chapter-template" data-spine="${i}">
        <section class="chapter" data-spine="${i}">第${i}章
        <img id="plate${i}" src='${placeholder}' data-hana-src='${i===1 ? 'https://book.invalid/slow.png' : placeholder+'%20'}'>
        </section></template>`).join('')}</div>`);
    await page.addScriptTag({content:script});
    const chapters = await page.evaluate(async () => {
      window.HanaPos = {layout(){},update(){},linkHistory(){}};
      Hana.setMode('horizontal');
      await Hana.restoreStartPosition(0,0,0,0,1);
      const first = Hana.metrics().chapter;
      await Hana.goLink(4,'plate4');
      const dest = Hana.metrics().chapter;
      const capture = new Promise(resolve => {
        window.HanaCapture = {readyWithLinks(id,page){ resolve(page); }};
      });
      Hana.beginPageSnapshots();
      Hana.preparePageSnapshot(1,2);
      const captured = await capture;
      Hana.endPageSnapshots(1);
      await Hana.backLink();
      return [first,dest,captured,Hana.metrics().chapter];
    });
    assert.deepEqual(chapters,[0,4,1,0]);
    assert.deepEqual(errors, []);
    console.log('PASS horizontal restore, cross-chapter link, snapshot and back');
  } finally { await browser.close(); }
})();
