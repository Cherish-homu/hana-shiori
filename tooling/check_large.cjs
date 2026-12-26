/** Synthetic 48-plate chapter and long prose, using the production WebView script. */
const {chromium} = require('playwright-core');
const assert = require('node:assert/strict');
const script = require('node:fs').readFileSync(require('node:path').join(__dirname,
  '../app/src/main/java/io/github/hanashiori/reader/data/ReaderScript.kt'),'utf8').split('"""')[1];
(async()=>{
  const browser=await chromium.launch({channel:'chrome'});
  try {
    const p=await browser.newPage({viewport:{width:400,height:720},deviceScaleFactor:2});
    const errors=[];
    p.on('pageerror',e=>errors.push(e));
    await p.route('https://book.invalid/**',route=>route.fulfill({contentType:'image/svg+xml',
      body:'<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="512"/>'}));
    const plates=Array.from({length:48},(_,i)=>`<img id="i${i}" width="${i===0?1900:4096}" height="2048"
      data-hana-src="https://book.invalid/book/${i}.jpg" data-hana-preview="https://book.invalid/reader-preview/"
      src="data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='4096' height='2048'/%3E">`).join('');
    const prose=Array.from({length:600},(_,i)=>`<p id="p${i}">${'花栞测试段落。'.repeat(8)}</p>`).join('');
    await p.setContent(`<!doctype html><style>body{margin:0}img{display:block;width:400px;height:200px;margin-bottom:520px}
      p{line-height:1.85;margin:0 0 14px}body.horizontal{column-width:100vw;column-gap:0;column-fill:auto}</style>
      <div id="book"><template class="hana-chapter-template" data-spine="0">
      <section class="chapter" data-spine="0">${plates}${prose}</section></template></div>`);
    await p.addScriptTag({content:script});
    const initial=await p.evaluate(async()=>{
      window.HanaPos={layout(){},update(){},linkHistory(){}};
      Hana.setMode('vertical');
      const h=document.body.scrollHeight;
      await Hana.restoreStartPosition(0,0,0,0,1);
      return [h,i0.src,i1.src];
    });
    assert.equal(initial[1],'https://book.invalid/book/0.jpg');
    assert.equal(initial[2],'https://book.invalid/reader-preview/4/1.jpg');
    await p.waitForFunction(()=>document.querySelectorAll('[data-hana-prose]').length===600,null,{timeout:6000});
    assert.equal(await p.evaluate(()=>document.body.scrollHeight),initial[0]);
    for(const dest of [26,9,39,0]){
      await p.evaluate(async dest=>{
        const start=scrollY;
        for(let i=1;i<=8;i++){
          scrollTo(0,start+(dest*720-start)*i/8);
          await new Promise(requestAnimationFrame);
        }
      },dest);
      await p.waitForFunction(i=>{
        const img=document.getElementById('i'+i);
        return img.currentSrc.startsWith('https://book.invalid/')&&img.complete&&img.naturalWidth>0;
      },dest,{timeout:1200});
    }
    await p.waitForTimeout(450);
    assert(await p.evaluate(()=>i39.src.startsWith('data:')));
    const result=await p.evaluate(async()=>{
      await Hana.goLink(0,'p430');
      const top=p430.getBoundingClientRect().top;
      Hana.setMode('horizontal');
      const remaining=document.querySelectorAll('[data-hana-prose]').length;
      Hana.setMode('vertical');
      await Hana.restoreStartPosition(0,0,0,0,1);
      return [top,remaining,document.body.scrollHeight];
    });
    assert(Math.abs(result[0]-12)<1);
    assert.equal(result[1],0);
    assert.equal(result[2],initial[0]);
    assert.deepEqual(errors,[]);
    console.log('PASS DPR, sampling, fast scroll and reverse, eviction, long prose, anchors and mode change',result);
  }finally{await browser.close();}
})();
