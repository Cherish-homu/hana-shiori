/** Short plates previously stopped the reader when the second plate could not reach the top. */
const {chromium}=require('playwright-core');
const assert=require('node:assert/strict');
const script=require('node:fs').readFileSync(require('node:path').join(__dirname,
  '../app/src/main/java/io/github/hanashiori/reader/data/ReaderScript.kt'),'utf8').split('"""')[1];

(async()=>{
  const browser=await chromium.launch({channel:'chrome'});
  try{
    for(const height of [740,915,1200]){
      const page=await browser.newPage({viewport:{width:412,height}});
      const errors=[];
      page.on('pageerror',error=>errors.push(error));
      const sizes=[584,584,584,257,257,240,198,415,3200,2700,93,122,192,155,162,176,204,115,88,214,920,184];
      const chapters=sizes.map((h,i)=>`<template class="hana-chapter-template" data-spine="${i}">
        <section class="chapter" id="ch${i}" data-spine="${i}" style="height:${h}px"><span id="a${i}">章</span></section>
        </template>`).join('');
      await page.setContent(`<!doctype html><style>body{margin:0}</style><body class="vertical"><div id="book">${chapters}</div>`);
      await page.addScriptTag({content:script});
      const result=await page.evaluate(async sizes=>{
        const frames=async()=>{for(let i=0;i<4;i++)await new Promise(requestAnimationFrame)};
        const origin=()=>sizes.slice(0,+book.firstElementChild.dataset.spine).reduce((a,b)=>a+b,0);
        const absolute=()=>origin()+scrollY;
        window.HanaPos={layout(){},update(){},linkHistory(){}};
        Hana.setMode('vertical');
        await Hana.restoreStartPosition(0,0,0,0,1);
        const end=sizes.slice(0,-1).reduce((a,b)=>a+b,0);
        for(const direction of [1,-1]){
          for(let i=0;i<100;i++){
            const start=absolute();
            if(Math.abs(start-(direction>0?end:0))<1)break;
            scrollBy(0,direction*177);
            const after=absolute();
            await frames();
            if(direction*(after-start)<=0||Math.abs(absolute()-after)>1)
              throw Error(JSON.stringify({start,after,actual:absolute(),direction,chapter:Hana.metrics().chapter}));
          }
        }
        for(const n of [3,8,17,21,1]){
          await Hana.goLink(n,'a'+n);
          await frames();
          if(Hana.metrics().chapter!==n)throw Error('wrong chapter '+n);
        }
        scrollBy(0,153);
        await frames();
        const saved=absolute();
        await Hana.goLink(8,'');
        await Hana.backLink();
        await frames();
        return [saved,absolute()];
      },sizes);
      assert.deepEqual(errors,[]);
      assert.equal(result[0],result[1]);
      console.log('PASS continuous scroll, reverse, TOC, history',height,result);
      await page.close();
    }
  }finally{await browser.close()}
})();
