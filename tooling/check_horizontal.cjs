// Run with Node, playwright-core and local Chrome. No device or book files required.
async function test(page) {
  const cdp = await page.context().newCDPSession(page);
  const x0 = 320, x1 = 80, y = 300; // swipe left = forward
  const touch = (type, pts) => cdp.send('Input.dispatchTouchEvent', {
    type, touchPoints: pts.map(([x, yy], i) => ({ x, y: yy, id: i, radiusX: 1, radiusY: 1, force: 1 }))
  });
  const state = () => page.evaluate(() => ({
    page: window.Hana?.page ?? Math.round(document.body.scrollLeft / innerWidth),
    scroll: document.body.scrollLeft,
    direct: window.Hana?.direct, rtl: window.Hana?.rtl
  }));
  const assert = (c, m) => { if (!c) throw new Error('ASSERT: ' + m); };
  const log = [];

  // preconditions
  let s = await state();
  assert(s.direct === true, 'direct should be on');
  assert((await page.evaluate(() => innerWidth)) === 400, 'innerWidth 400');

  // 1) direct LTR long swipe preview: drag exceeds half a column but release -> should NOT publish intermediate
  await touch('touchStart', [[x0, y]]);
  for (let i = 1; i <= 10; i++) await touch('touchMove', [[x0 + (x1 - x0) * i / 10, y]]);
  let mid = await state();
  log.push(['mid-preview', mid]);
  assert((await page.evaluate(() => window.reported)) === 0, 'no intermediate page during drag');
  assert(mid.scroll > 0 && mid.scroll < 400, 'preview offset applied');
  await touch('touchEnd', []);
  s = await state();
  log.push(['after-long', s]);
  assert(s.page === 1, 'long swipe committed to next page');
  assert(s.scroll === 400, 'scroll snapped to page 1');

  // 2) rollback: swipe forward by small distance (< threshold at 400 => 26 for slow) -> stay
  await touch('touchStart', [[x0, y]]);
  for (let i = 1; i <= 5; i++) await touch('touchMove', [[x0 - 3 * i, y]]);
  await page.waitForTimeout(220);
  await touch('touchEnd', []);
  s = await state();
  log.push(['rollback', s]);
  assert(s.page === 1, 'small slow drag rolls back');

  // 3) short flick: fast (<180ms) small dx>=12 turns
  await touch('touchStart', [[x0, y]]);
  await touch('touchMove', [[x0 - 15, y]]);
  await touch('touchEnd', []);
  s = await state();
  log.push(['flick', s]);
  assert(s.page === 2, 'short flick advances');
  assert(s.scroll === 800, 'snap to page 2');

  // 4) RTL: enable rtl, swipe user-right (which should mean forward in RTL)
  await page.evaluate(() => { window.Hana.rtl = true; });
  await touch('touchStart', [[80, y]]);
  for (let i = 1; i <= 10; i++) await touch('touchMove', [[80 + (320 - 80) * i / 10, y]]);
  await touch('touchEnd', []);
  s = await state();
  log.push(['rtl', s]);
  assert(s.rtl === true, 'rtl enabled');
  assert(s.page === 3, 'rtl swipe forward turns');
  assert(s.scroll === 1200, 'rtl snap');

  // 5) cancel: touchStart, move, touchCancel -> rollback to current page, no change
  await page.evaluate(() => { window.Hana.rtl = false; });
  s = await state();
  const before = s.page;
  await touch('touchStart', [[x0, y]]);
  for (let i = 1; i <= 10; i++) await touch('touchMove', [[x0 - 24 * i, y]]);
  await touch('touchCancel', []);
  s = await state();
  log.push(['cancel', s]);
  assert(s.page === before, 'cancel rolls back page');
  assert(s.scroll === before * 400, 'cancel restores scroll');

  // 6) vertical swipe should NOT change page
  s = await state();
  const vBefore = s.page;
  await touch('touchStart', [[200, 400]]);
  for (let i = 1; i <= 10; i++) await touch('touchMove', [[200, 400 - 30 * i]]);
  await touch('touchEnd', []);
  s = await state();
  log.push(['vertical', s]);
  assert(s.page === vBefore, 'vertical swipe does not change page');
  assert(s.scroll === vBefore * 400, 'vertical swipe preserves scroll');

  // 7) rapid consecutive forward flicks reach exact final scroll
  s = await state();
  const rfStart = s.page;
  for (let k = 0; k < 3; k++) {
    await touch('touchStart', [[x0, y]]);
    await touch('touchMove', [[x0 - 20, y]]);
    await touch('touchEnd', []);
    await page.waitForTimeout(16);
  }
  s = await state();
  log.push(['rapid-flicks', s]);
  assert(s.page === rfStart + 3, 'three rapid flicks advance three pages');
  assert(s.scroll === (rfStart + 3) * 400, 'rapid flicks land on exact scroll');

  // 8) one backwards flick returns exactly one page
  s = await state();
  const backStart = s.page;
  await touch('touchStart', [[x1, y]]);
  await touch('touchMove', [[x1 + 20, y]]);
  await touch('touchEnd', []);
  s = await state();
  log.push(['backward-flick', s]);
  assert(s.page === backStart - 1, 'backward flick goes back one page');
  assert(s.scroll === (backStart - 1) * 400, 'backward flick exact scroll');

  // 9) multitouch during drag -> second finger cancels, rollback
  s = await state();
  const mtBefore = s.page;
  await touch('touchStart', [[x0, y]]);
  for (let i = 1; i <= 5; i++) await touch('touchMove', [[x0 - 10 * i, y]]);
  await touch('touchStart', [[x0 - 50, y], [200, y]]);
  await touch('touchMove', [[x0 - 60, y], [210, y]]);
  await touch('touchEnd', []);
  s = await state();
  log.push(['multitouch', s]);
  assert(s.page === mtBefore, 'multitouch cancels drag, no page change');
  assert(s.scroll === mtBefore * 400, 'multitouch rollback exact scroll');

  // 10) tap triggers window.taps exactly once
  assert(await page.evaluate(() => taps === 0), "no accidental taps");
  const tapsBefore = await page.evaluate(() => window.taps);
  await touch('touchStart', [[200, y]]);
  await touch('touchEnd', []);
  await page.waitForFunction(()=>taps>0,null,{timeout:1500});
  const tapsAfter = await page.evaluate(() => window.taps);
  log.push(['tap', { before: tapsBefore, after: tapsAfter }]);
  assert(tapsAfter === tapsBefore + 1, 'tap increments window.taps exactly once');

  console.log("PASS", log.map(([name, s]) => [name, s.scroll ?? s]));
}
const { chromium } = require('playwright-core');
const fs = require('node:fs');
(async () => {
  const browser = await chromium.launch({channel:'chrome'});
  try {
    const p = await browser.newPage({viewport:{width:400,height:720},hasTouch:true,isMobile:true});
    const errors=[];
    p.on('pageerror',e=>errors.push(e));
    const script=fs.readFileSync(require('node:path').join(__dirname, '../app/src/main/java/io/github/hanashiori/reader/data/ReaderScript.kt'),'utf8').split('"""')[1];
    await p.setContent('<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no"><style>html{overflow:hidden}body{margin:0;overflow:auto;width:100vw}body.horizontal{column-width:100vw;column-gap:0;column-fill:auto}#book{display:contents}section{break-before:column}</style><div id="book">' + '<section class="chapter">花栞</section>'.repeat(10) + '</div>');
    await p.addScriptTag({content:script});
    await p.evaluate(()=>{window.HanaPos={layout(){},update(a,b,c,page){window.reported=page},tap(){window.taps++}}; window.taps=0; Hana.direct=true;Hana.setMode('horizontal');return Hana.restoreStartPosition(0,0,0,0,1)});
    await p.waitForTimeout(300);
    await test(p);

    if(errors.length) throw errors[0];
  }finally{await browser.close()}
})();
