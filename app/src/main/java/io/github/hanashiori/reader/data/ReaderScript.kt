package io.github.hanashiori.reader.data

/** Shared EPUB/DOCX layout, navigation and snapshot protocol. */
internal fun readerScript(): String = """
(function(){
  const book=document.getElementById('book');
  const imagePlaceholder='data:image/gif;base64,R0lGODlhAQABAAD/ACwAAAAAAQABAAACADs=';
  const templates=[...book.querySelectorAll('template.hana-chapter-template')];
  const templateBySpine=new Map(templates.map(t=>[parseInt(t.dataset.spine||'0',10),t]));
  const spineOrder=templates.map(t=>parseInt(t.dataset.spine||'0',10)).sort((a,b)=>a-b);
  const ordinalBySpine=new Map(spineOrder.map((spine,i)=>[spine,i]));
  function ordinalOf(spine){const index=ordinalBySpine.get(spine);return index===undefined?-1:index;}
  // Keep inert templates accessible via templateBySpine, outside the live
  // chapter list that progress, layout and scroll events walk every frame.
  templates.forEach(t=>t.remove());
  const virtualized=templates.length>0;
  if(virtualized)document.documentElement.style.overflowAnchor='none';
  let last={percent:0,chapter:0,page:0,pages:1};
  let scheduled=false;
  let imageRefreshTimer=null;
  let imageEvictionTimer=null;
  let windowMutation=false;
  let modeChanging=false;
  let snapshotBatch=null;
  let navigating=false;
  let navigationToken=0;
  const linkHistory=[];
  let snapshotToken=0;
  let snapshotCenter=null;
  let pagination=null;
  function clearSnapshotCenter(){
    if(!snapshotCenter)return;
    const {element,value,priority}=snapshotCenter;
    if(value)element.style.setProperty('transform',value,priority);else element.style.removeProperty('transform');
    snapshotCenter=null;
  }
  function centerSnapshotImage(){
    const visible=r=>r.right>2&&r.left<innerWidth-2&&r.bottom>2&&r.top<innerHeight-2;
    const images=[...book.querySelectorAll('section.chapter img')].filter(img=>visible(img.getBoundingClientRect()));
    if(images.length!==1)return;
    const image=images[0],r=image.getBoundingClientRect();
    if(image.naturalWidth<=240||image.naturalHeight<=240||r.top< -1||r.bottom>innerHeight+1||r.left< -1||r.right>innerWidth+1)return;
    // Center only a truly image-only visible page. Captions, headings, body
    // text and multi-image pages keep their normal flow and page boundaries.
    const walker=document.createTreeWalker(book,NodeFilter.SHOW_TEXT);
    while(walker.nextNode()){
      const node=walker.currentNode;
      if(!node.nodeValue.trim()||node.parentElement.closest('script,style,template'))continue;
      const range=document.createRange();range.selectNodeContents(node);
      if([...range.getClientRects()].some(visible))return;
    }
    let element=image;
    for(let parent=image.parentElement;parent&&parent!==book&&!parent.matches('section.chapter');parent=parent.parentElement){
      if(parent.textContent.trim()||parent.querySelectorAll('img').length!==1)break;
      const box=parent.getBoundingClientRect();
      if(box.width>innerWidth+1||box.height>innerHeight+1)break;
      if(getComputedStyle(parent).display!=='inline')element=parent;
    }
    if(getComputedStyle(element).transform!=='none')return;
    const dy=(innerHeight-r.height)/2-r.top;
    if(Math.abs(dy)<.5)return;
    snapshotCenter={element:element,value:element.style.getPropertyValue('transform'),priority:element.style.getPropertyPriority('transform')};
    // A visual translation leaves column flow and persisted reading positions
    // intact. Undo it before every capture and after the batch.
    element.style.setProperty('transform','translateY('+dy+'px)','important');
  }
  // TextCurlState uses the same spine/start/span triples to reuse screenshots
  // of unchanged chapters when the surrounding window shifts by whole columns.
  function layoutKey(){
    const sections=activeSections(),starts=sections.map(s=>Math.round(axisStart(s)));
    const fields=[innerWidth+":"+innerHeight+":"+document.body.scrollWidth];
    sections.forEach((s,i)=>{
      const span=i+1<sections.length?starts[i+1]-starts[i]:Math.round(s.getBoundingClientRect().width);
      fields.push(s.dataset.spine+":"+starts[i]+":"+span);
    });
    return fields.join("|");
  }
  function activeSections(){return [...book.children].filter(e=>e.matches&&e.matches('section.chapter')).sort((a,b)=>parseInt(a.dataset.spine||'0',10)-parseInt(b.dataset.spine||'0',10));}
  function sectionFor(spine){return activeSections().find(s=>parseInt(s.dataset.spine||'0',10)===spine)||null;}
  function needsCenter(spine){
    const ord=ordinalOf(spine),active=activeSections();
    if(ord<0||!active.length)return true;
    const first=ordinalOf(Number(active[0].dataset.spine)),end=active[active.length-1],last=ordinalOf(Number(end.dataset.spine));
    if(ord<first||ord>last||(ord===first&&ord>0)||(ord===last&&ord<spineOrder.length-1))return true;
    if(document.body.classList.contains('horizontal'))return active.length>3;
    if(ord>first+1)return true;
    return last<spineOrder.length-1&&end.getBoundingClientRect().bottom-active[ord-first].getBoundingClientRect().bottom<innerHeight;
  }
  function axisPosition(){return document.body.classList.contains('horizontal')?document.body.scrollLeft:window.scrollY;}
  function axisStart(section){const r=section.getBoundingClientRect();return document.body.classList.contains('horizontal')?r.left+document.body.scrollLeft:r.top+window.scrollY;}
  function sectionSpan(section){
    const active=activeSections(),i=active.indexOf(section),start=axisStart(section);
    if(i>=0&&active[i+1])return Math.max(1,axisStart(active[i+1])-start);
    const r=section.getBoundingClientRect();
    return Math.max(1,document.body.classList.contains('horizontal')?r.width:r.height);
  }
  function positionFor(spine){
    const section=sectionFor(spine);if(!section)return null;
    const horizontal=document.body.classList.contains('horizontal'),viewport=horizontal?window.innerWidth:window.innerHeight;
    const start=axisStart(section),span=sectionSpan(section),max=Math.max(1,span-viewport);
    const offset=Math.max(0,axisPosition()-start);
    return {spine:spine,fraction:Math.min(1,offset/max),start,span,offset};
  }
  function rawGoPosition(spine,fraction){
    const section=sectionFor(spine);if(!section)return false;
    const horizontal=document.body.classList.contains('horizontal'),viewport=horizontal?window.innerWidth:window.innerHeight;
    const start=axisStart(section),span=sectionSpan(section),max=Math.max(0,span-viewport),target=start+max*Math.max(0,Math.min(1,fraction||0));
    if(horizontal)document.body.scrollTo({left:Math.round(target/viewport)*viewport,top:0,behavior:'auto'});else window.scrollTo({left:0,top:target,behavior:'auto'});
    schedule();return true;
  }
  function rawGoPage(spine,page){
    const section=sectionFor(spine);if(!section)return false;
    const start=axisStart(section),max=Math.max(0,sectionSpan(section)-window.innerWidth),target=start+Math.min(max,Math.max(0,page)*window.innerWidth);
    document.body.scrollTo({left:target,top:0,behavior:'auto'});schedule();return true;
  }
  function refreshChapterWindow(centerSpine,preserve){
    if(!virtualized)return;
    const center=ordinalOf(centerSpine);if(center<0)return;
    const saved=preserve?positionFor(chapterAt()):null;
    const verticalAnchor=saved&&!document.body.classList.contains('horizontal')?sectionFor(saved.spine):null;
    const anchorTop=verticalAnchor?verticalAnchor.getBoundingClientRect().top:0;
    const anchorScroll=window.scrollY;
    const first=Math.max(0,center-1),lastIndex=Math.min(spineOrder.length-1,center+1),wanted=spineOrder.slice(first,lastIndex+1),wantedSet=new Set(wanted);
    windowMutation=true;
    activeSections().forEach(s=>{if(!wantedSet.has(parseInt(s.dataset.spine||'0',10)))s.remove();});
    let before=null;
    for(let i=wanted.length-1;i>=0;i--){
      const spine=wanted[i],template=templateBySpine.get(spine);let section=sectionFor(spine);
      if(!section&&template&&template.content.firstElementChild)section=template.content.firstElementChild.cloneNode(true);
      if(section){
        if(section.parentNode!==book||section.nextElementSibling!==before)book.insertBefore(section,before);
        before=section;
      }
    }
    // Short chapters may share a screen. Without a full viewport after the
    // current chapter, scrollTo gets clamped before the next chapter starts.
    if(!document.body.classList.contains('horizontal')){
      const edge=sectionFor(centerSpine).getBoundingClientRect().bottom+innerHeight;
      for(let i=lastIndex+1;i<spineOrder.length&&book.lastElementChild.getBoundingClientRect().bottom<edge;i++){
        book.appendChild(templateBySpine.get(spineOrder[i]).content.firstElementChild.cloneNode(true));
      }
    }
    // Restore a vertical pixel anchor before the browser paints. A delayed
    // fractional restore can pull a live fling backwards two frames later.
    if(verticalAnchor){const delta=verticalAnchor.getBoundingClientRect().top-anchorTop;if(Math.abs(delta)>.5)window.scrollTo({top:Math.max(0,anchorScroll+delta),behavior:'auto'});}
    if(saved&&!verticalAnchor)rawGoPosition(saved.spine,saved.fraction);
    requestAnimationFrame(()=>requestAnimationFrame(()=>{
      windowMutation=false;
      refreshImages();schedule();
    }));
  }
  function refreshImages(idle=false){
    const horizontal=document.body.classList.contains('horizontal');
    const marginX=window.innerWidth*2;
    const marginY=window.innerHeight*3;
    const farX=window.innerWidth*(idle?8:16),farY=window.innerHeight*(idle?8:16);
    book.querySelectorAll('section.chapter img[data-hana-src]').forEach(img=>{
      const r=img.getBoundingClientRect();
      const near=horizontal
        ? r.right>=-marginX && r.left<=window.innerWidth+marginX && r.bottom>=-marginY && r.top<=window.innerHeight+marginY
        : r.bottom>=-marginY && r.top<=window.innerHeight+marginY;
      const source=img.dataset.hanaSrc;
      const placeholder=img.dataset.hanaPlaceholder||imagePlaceholder;
      if(near){
        if(img.getAttribute('src')!==source){
          img.loading='eager';
          img.setAttribute('src',source);
        }
      }else if(!snapshotBatch&&img.getAttribute('src')!==placeholder&&
        (horizontal?(r.right< -farX||r.left>innerWidth+farX):(r.bottom< -farY||r.top>innerHeight+farY))){
        img.loading='lazy';
        img.setAttribute('src',placeholder);
      }
    });
  }
  function chapterAt(){
    const secs=activeSections();
    if(!secs.length)return 0;
    const horizontal=document.body.classList.contains('horizontal');
    const body=document.body;
    const pos=horizontal?body.scrollLeft:window.scrollY;
    let result=0;
    for(const s of secs){
      const r=s.getBoundingClientRect();
      const at=horizontal?(r.left+body.scrollLeft):(r.top+window.scrollY);
      if(at<=pos+4)result=parseInt(s.dataset.spine||'0',10); else break;
    }
    return result;
  }
  function chapterLabel(i){
    const s=sectionFor(i),t=templateBySpine.get(i);
    return s?(s.dataset.title||''):(t?(t.dataset.title||''):'');
  }
  function metrics(){
    const horizontal=document.body.classList.contains('horizontal');
    const body=document.body;
    if(virtualized){
      const spine=chapterAt(),ord=Math.max(0,ordinalOf(spine)),local=positionFor(spine),f=local?local.fraction:0;
      const viewport=horizontal?window.innerWidth:window.innerHeight;
      // PageCurl snapshots address the active DOM window as a single page strip.
      // Counting only the current spine makes a one-page cover report pages=1,
      // so the curl gesture can never advance into the next spine item.
      const pages=horizontal?Math.max(1,Math.ceil(body.scrollWidth/viewport)):1;
      const page=horizontal?Math.max(0,Math.min(pages-1,Math.round(body.scrollLeft/viewport))):0;
      return {percent:Math.max(0,Math.min(1,(ord+f)/Math.max(1,spineOrder.length))),chapter:spine,page:page,pages:pages,spineFraction:f,local};
    }
    if(horizontal){
      const max=Math.max(1,body.scrollWidth-window.innerWidth);
      const pageCount=Math.max(1,Math.ceil(body.scrollWidth/window.innerWidth));
      const page=Math.min(pageCount-1,Math.round(body.scrollLeft/window.innerWidth));
      return {percent:Math.max(0,Math.min(1,body.scrollLeft/max)),chapter:chapterAt(),page:page,pages:pageCount,spineFraction:0};
    }
    const max=Math.max(1,document.documentElement.scrollHeight-window.innerHeight);
    return {percent:Math.max(0,Math.min(1,window.scrollY/max)),chapter:chapterAt(),page:0,pages:1,spineFraction:0};
  }
  // The curl index is relative to a moving window. Count whole-book pages
  // separately, without scrolling the reader or mounting the entire book.
  function measureChapter(spine,horizontal){
    const section=templateBySpine.get(spine)?.content.firstElementChild?.cloneNode(true);
    if(!section)return 0;
    const box=document.createElement('div');
    box.style.cssText='position:fixed;top:0;left:0;visibility:hidden;pointer-events:none;contain:strict;overflow:hidden;width:'+innerWidth+'px;height:'+innerHeight+'px';
    if(horizontal)box.style.cssText+=';column-width:'+innerWidth+'px;column-gap:0;column-fill:auto';
    box.appendChild(section);
    book.appendChild(box);
    try{
      const r=section.getBoundingClientRect();
      return horizontal?Math.max(innerWidth,Math.round(r.width/innerWidth)*innerWidth):r.height;
    }finally{box.remove();}
  }
  function countWhenIdle(p){
    if(p.running||p.offsets)return;
    p.running=true;
    const measure=deadline=>{
      p.running=false;
      if(p!==pagination||windowMutation||modeChanging||snapshotBatch||navigating)return;
      const start=performance.now();
      do{
        const i=p.cursor++;
        if(p.spans[i]==null)p.spans[i]=measureChapter(spineOrder[i],p.horizontal);
      }while(p.cursor<spineOrder.length&&performance.now()-start<4&&(!deadline||deadline.timeRemaining()>2));
      if(p.cursor<spineOrder.length){countWhenIdle(p);return;}
      p.offsets=[0];
      for(const span of p.spans)p.offsets.push(p.offsets[p.offsets.length-1]+span);
      schedule();
    };
    if(window.requestIdleCallback)window.requestIdleCallback(measure);
    else setTimeout(measure,32);
  }
  function displayPages(m){
    const horizontal=document.body.classList.contains('horizontal');
    const viewport=Math.max(1,horizontal?innerWidth:innerHeight);
    if(!virtualized||!m.local){
      const pages=horizontal?m.pages:Math.max(1,Math.ceil(document.documentElement.scrollHeight/viewport));
      return [horizontal?m.page+1:Math.round(m.percent*(pages-1))+1,pages,false,m.percent];
    }
    const i=ordinalOf(m.chapter);
    const span=horizontal?Math.max(1,Math.round(m.local.span/viewport))*viewport:m.local.span;
    if(!pagination)pagination={horizontal,spans:[],offsets:null,cursor:0,running:false};
    const p=pagination;
    // The live chapter wins if an illustration changed size after decoding.
    if(p.spans[i]!==span){
      if(p.offsets){
        const delta=span-p.spans[i];
        for(let j=i+1;j<p.offsets.length;j++)p.offsets[j]+=delta;
      }
      p.spans[i]=span;
    }
    countWhenIdle(p);
    const total=p.offsets?p.offsets[spineOrder.length]:span;
    const offset=(p.offsets?p.offsets[i]:0)+m.local.offset;
    const pages=Math.max(1,Math.ceil(total/viewport));
    const distance=total-viewport;
    const progress=distance<=0||offset>=distance-.5?1:Math.max(0,offset/distance);
    const page=horizontal?Math.round(offset/viewport):Math.round(progress*(pages-1));
    const chapterOnly=!p.offsets&&spineOrder.length>1;
    return [Math.max(1,Math.min(pages,page+1)),pages,chapterOnly,chapterOnly?m.percent:progress];
  }
  function report(){
    scheduled=false;
    if(windowMutation||modeChanging||snapshotBatch||navigating)return;
    last=metrics();
    const recenter=virtualized&&needsCenter(last.chapter);
    const curl=document.body.classList.contains('horizontal')&&!window.Hana.direct;
    // Curl indices belong to this three-chapter window only. The next report
    // after refreshChapterWindow will have the final index and layout together.
    if(recenter&&curl){
      refreshChapterWindow(last.chapter,true);
      return;
    }
    const [number,total,chapterOnly,progress]=displayPages(last);
    try { HanaPos.update(last.percent,last.chapter,chapterLabel(last.chapter),last.page,last.pages,last.spineFraction||0,curl?layoutKey():'',number,total,chapterOnly,progress); } catch(e){}
    if(recenter)refreshChapterWindow(last.chapter,true);
  }
  function curlOrigin(page,key){
    if(windowMutation||modeChanging||snapshotBatch||navigating||window.Hana.direct||
       !document.body.classList.contains('horizontal')||key!==layoutKey())return null;
    const origin=metrics();
    return origin.page===page?origin:null;
  }
  function schedule(){
    if(!scheduled){scheduled=true;requestAnimationFrame(report);}
    // Throttle rather than debounce: a continuous fling must still preload.
    if(imageRefreshTimer===null)imageRefreshTimer=setTimeout(()=>{imageRefreshTimer=null;refreshImages();},60);
  }
  function sizeViewport(){
    const root=document.documentElement;
    if(document.body.classList.contains('horizontal')){
      root.style.setProperty('--hana-viewport-width',window.innerWidth+'px');
      root.style.setProperty('--hana-viewport-height',window.innerHeight+'px');
      document.body.style.setProperty('height',window.innerHeight+'px','important');
      document.body.style.setProperty('min-height',window.innerHeight+'px','important');
      document.body.style.setProperty('width',window.innerWidth+'px','important');
    }else{
      root.style.removeProperty('--hana-viewport-width');
      root.style.removeProperty('--hana-viewport-height');
    }
  }
  const afterFrames=()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
  async function navigateLink(spine,fragment,fraction,remember,offset){
    if(!templateBySpine.has(spine))return false;
    const saved=metrics();
    if(remember){linkHistory.push({spine:saved.chapter,fraction:saved.spineFraction||0});if(linkHistory.length>32)linkHistory.shift();}
    const token=++navigationToken;navigating=true;++snapshotToken;
    try{
      window.Hana.goPosition(spine,0);await afterFrames();refreshImages();
      const loads=Array.from(book.querySelectorAll('section.chapter img')).map(img=>img.complete?Promise.resolve(img.decode?.()).catch(()=>{}):new Promise(resolve=>{img.addEventListener('load',resolve,{once:true});img.addEventListener('error',resolve,{once:true});setTimeout(resolve,2500);}));
      await Promise.race([Promise.all([document.fonts.ready,...loads]),new Promise(resolve=>setTimeout(resolve,3000))]);
      if(token!==navigationToken)return false;
      const section=sectionFor(spine);if(!section)return false;
      let target=section;
      if(fragment){target=section.querySelector('#'+CSS.escape(fragment))||Array.from(section.querySelectorAll('[name]')).find(e=>e.getAttribute('name')===fragment);if(!target){target=section;try{HanaPos.notice('没有找到链接中的锚点，已定位到对应章节');}catch(e){}}}
      if(offset!=null){
        const at=axisStart(section)+offset;
        if(document.body.classList.contains('horizontal'))document.body.scrollLeft=at;
        else window.scrollTo({top:at,behavior:'auto'});
      }else if(fraction!=null)rawGoPosition(spine,fraction);
      else if(document.body.classList.contains('horizontal')){const at=target.getBoundingClientRect().left+document.body.scrollLeft,w=innerWidth;document.body.scrollLeft=Math.max(0,Math.floor((at+1)/w)*w);}
      else window.scrollTo({top:Math.max(0,target.getBoundingClientRect().top+scrollY-12),behavior:'auto'});
      await afterFrames();return true;
    }finally{if(token===navigationToken){navigating=false;try{HanaPos.linkHistory(linkHistory.length);}catch(e){}report();}}
  }
  function linkRects(){
    const result=[];
    book.querySelectorAll('section.chapter a[href]').forEach(a=>{
      const images=a.querySelectorAll('img');
      const rects=!a.textContent.trim()&&images.length===1?images[0].getClientRects():a.getClientRects();
      for(const r of rects){
        if(r.right<=0||r.left>=innerWidth||r.bottom<=0||r.top>=innerHeight)continue;
        result.push({left:Math.max(0,r.left/innerWidth),top:Math.max(0,r.top/innerHeight),right:Math.min(1,r.right/innerWidth),bottom:Math.min(1,r.bottom/innerHeight),spine:a.hasAttribute('data-hana-spine')?Number(a.dataset.hanaSpine):-1,fragment:a.dataset.hanaFragment||'',note:a.dataset.hanaNote||'',missing:a.hasAttribute('data-hana-missing'),href:a.getAttribute('href')||''});
      }
    });return JSON.stringify(result);
  }
  // Keep links and text selection in the live document. A horizontal swipe
  // commits one column without capturing the WebView or animating scrollLeft.
  let touch=null;
  document.addEventListener('touchstart',e=>{
    touch=window.Hana?.direct && e.touches.length===1 ? e.touches[0] : null;
  },{passive:true});
  document.addEventListener('touchcancel',()=>{touch=null;});
  document.addEventListener('touchend',e=>{
    const start=touch;touch=null;
    if(!start||!window.Hana.direct||e.touches.length||!e.changedTouches.length||window.getSelection()?.isCollapsed===false)return;
    const dx=e.changedTouches[0].clientX-start.clientX,dy=e.changedTouches[0].clientY-start.clientY;
    if(Math.abs(dx)<Math.max(24,innerWidth*.065)||Math.abs(dx)<Math.abs(dy)*1.2)return;
    if(e.cancelable)e.preventDefault();
    window.Hana.turnPage((dx<0?1:-1)*(window.Hana.rtl?-1:1));
  },{passive:false});
  document.addEventListener('click',event=>{
    const a=event.target.closest?.('a[href]');if(!a){if(window.Hana.direct||document.body.classList.contains('vertical')){try{HanaPos.tap(event.clientX/innerWidth,event.clientY/innerHeight);}catch(e){}}return;}event.preventDefault();
    if(a.dataset.hanaNote){try{HanaPos.note(a.dataset.hanaNote);}catch(e){}return;}
    if(a.hasAttribute('data-hana-spine')){try{HanaPos.navigation(true);}catch(e){}window.Hana.goLink(Number(a.dataset.hanaSpine),a.dataset.hanaFragment||'').finally(()=>{try{HanaPos.navigation(false);}catch(e){}});}
    else if(a.hasAttribute('data-hana-missing')){try{HanaPos.notice('这条链接的目标文件不存在或不属于可阅读页面');}catch(e){}}
    else {try{HanaPos.externalLink(a.getAttribute('href'));}catch(e){}}
  });
  window.Hana={
    setMode:function(mode){
      pagination=null;
      const saved=virtualized?{spine:last.chapter,fraction:last.spineFraction||0}:{percent:last.percent||0};
      modeChanging=true;
      const horizontal=mode==='horizontal';
      document.body.style.touchAction=horizontal&&window.Hana.direct?'pan-y pinch-zoom':'auto';
      document.documentElement.classList.toggle('horizontal',horizontal);
      document.documentElement.classList.toggle('vertical',!horizontal);
      document.body.classList.toggle('horizontal',horizontal);
      document.body.classList.toggle('vertical',!horizontal);
      sizeViewport();
      if(horizontal){
        document.body.style.setProperty('display','block','important');
        document.body.style.setProperty('overflow-x','auto','important');
        document.body.style.setProperty('overflow-y','hidden','important');
      }else{
        document.body.style.removeProperty('height');
        document.body.style.removeProperty('min-height');
        document.body.style.removeProperty('width');
        document.body.style.removeProperty('overflow-x');
        document.body.style.removeProperty('overflow-y');
        document.body.style.removeProperty('display');
      }
      window.scrollTo(0,0);document.body.scrollTo(0,0);
      setTimeout(()=>{
        if(virtualized)window.Hana.goPosition(saved.spine,saved.fraction);else window.Hana.goPercent(saved.percent);
        refreshImages();
        setTimeout(()=>{modeChanging=false;schedule();},100);
      },100);
    },
    setStyle:function(fontPx,line,bg,fg,accent,fontFamily){
      pagination=null;
      const r=document.documentElement.style;
      r.setProperty('--font-size',fontPx+'px');
      if(fontFamily.indexOf('custom:')===0){
        const file=encodeURIComponent(fontFamily.substring(7));
        let style=document.getElementById('hana-custom-font');
        if(!style){style=document.createElement('style');style.id='hana-custom-font';document.head.appendChild(style);}
        style.textContent="@font-face{font-family:'HanaCustom';src:url('$ASSET_HOST/custom-fonts/"+file+"');font-weight:normal;font-style:normal;font-display:swap;}";
        r.setProperty('--reader-font',"'HanaCustom','HanaReader','Noto Sans SC',sans-serif");
      }else{
        document.getElementById('hana-custom-font')?.remove();
        r.setProperty('--reader-font',fontFamily);
      }
      r.setProperty('--line',line);
      r.setProperty('--bg',bg);
      r.setProperty('--fg',fg);
      r.setProperty('--accent',accent);
      setTimeout(schedule,30);
    },
    goPercent:function(p){
      p=Math.max(0,Math.min(1,p));
      if(virtualized){const scaled=p*spineOrder.length,ord=Math.min(spineOrder.length-1,Math.floor(scaled)),f=p>=1?1:scaled-ord;window.Hana.goPosition(spineOrder[ord]||0,f);return;}
      const horizontal=document.body.classList.contains('horizontal'),body=document.body;
      if(horizontal){const max=Math.max(0,body.scrollWidth-window.innerWidth);body.scrollTo({left:max*p,top:0,behavior:'auto'});}
      else {const max=Math.max(0,document.documentElement.scrollHeight-window.innerHeight);window.scrollTo({left:0,top:max*p,behavior:'auto'});}
      schedule();
    },
    goPosition:function(spine,fraction){
      if(!virtualized){window.Hana.goChapter(spine);return;}
      if(!templateBySpine.has(spine))spine=spineOrder[0]||0;
      const needsWindow=!sectionFor(spine)||needsCenter(spine);
      if(needsWindow)refreshChapterWindow(spine,false);
      const move=()=>{if(!rawGoPosition(spine,fraction))return;refreshImages();};
      if(needsWindow)requestAnimationFrame(()=>requestAnimationFrame(move));else move();
    },
    goPage:function(spine,page){
      if(!virtualized){window.Hana.goChapter(spine);return;}
      if(!templateBySpine.has(spine))spine=spineOrder[0]||0;
      const needsWindow=!sectionFor(spine)||needsCenter(spine);
      if(needsWindow)refreshChapterWindow(spine,false);
      const move=()=>{if(!rawGoPage(spine,page))return;refreshImages();};
      if(needsWindow)requestAnimationFrame(()=>requestAnimationFrame(move));else move();
    },
    restoreStartPosition:async function(spine,page,spineFraction,globalFraction,requestId){
      await new Promise(resolve=>setTimeout(resolve,220));
      const frames=()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
      window.Hana.setStartPosition(spine,page,spineFraction,globalFraction);
      await frames();
      refreshImages();
      const loading=Array.from(book.querySelectorAll('section.chapter img')).map(img=>{
        if(img.complete)return Promise.resolve(img.decode?.()).catch(()=>{});
        return new Promise(resolve=>{img.addEventListener('load',resolve,{once:true});img.addEventListener('error',resolve,{once:true});setTimeout(resolve,3000);});
      });
      await Promise.race([Promise.all([document.fonts.ready,...loading]),new Promise(resolve=>setTimeout(resolve,4000))]);
      window.Hana.setStartPosition(spine,page,spineFraction,globalFraction);
      await frames();
      report();
      try{HanaCapture.restored(requestId);}catch(e){}
    },
    setStartPosition:function(spine,page,spineFraction,globalFraction){
      if(!virtualized){window.Hana.goPercent(globalFraction||0);return;}
      const valid=templateBySpine.has(spine),ord=valid?ordinalOf(spine):Math.min(spineOrder.length-1,Math.floor(Math.max(0,globalFraction||0)*spineOrder.length));
      const target=spineOrder[Math.max(0,ord)]||spineOrder[0]||0;
      let fraction=spineFraction>=0?spineFraction:Math.max(0,Math.min(1,(globalFraction||0)*spineOrder.length-Math.max(0,ord)));
      if(spineFraction<0&&page>0&&ord===0)fraction=Math.max(fraction,Math.min(1,page/Math.max(1,spineOrder.length)));
      // `page` is relative to the current virtual chapter window in horizontal
      // mode. It is not a stable chapter-local position across app restarts.
      // Restore by the semantic spine fraction, which survives window changes.
      window.Hana.goPosition(target,fraction);
    },
    goChapter:function(index){
      if(virtualized){window.Hana.goPosition(index,0);return;}
      const s=sectionFor(index);
      if(!s)return;
      const body=document.body;
      const r=s.getBoundingClientRect();
      if(body.classList.contains('horizontal'))body.scrollTo({left:r.left+body.scrollLeft,top:0,behavior:'auto'});
      else window.scrollTo({left:0,top:r.top+window.scrollY,behavior:'auto'});
      schedule();
    },
    goLink:function(spine,fragment){return navigateLink(spine,fragment||'',null,true);},
    navigatePosition:function(spine,fraction){return navigateLink(spine,'',fraction,false);},
    navigatePercent:function(p){const n=Math.max(0,Math.min(1,p))*spineOrder.length,ord=Math.min(spineOrder.length-1,Math.floor(n));return navigateLink(spineOrder[ord],'',p>=1?1:n-ord,false);},
    // The progress slider uses measured pages. Old bookmarks keep using
    // navigatePercent, whose chapter-relative coordinates survive reflow.
    navigateReadingProgress:function(fraction){
      const offsets=pagination?.offsets;
      if(!offsets)return window.Hana.navigatePercent(fraction);
      const horizontal=pagination.horizontal,viewport=horizontal?innerWidth:innerHeight;
      const distance=Math.max(0,offsets[spineOrder.length]-viewport);
      const target=distance*Math.max(0,Math.min(1,fraction));
      const at=horizontal?Math.round(target/viewport)*viewport:target;
      const i=Math.max(0,offsets.findIndex(x=>x>at)-1);
      return navigateLink(spineOrder[i],'',null,false,at-offsets[i]);
    },
    backLink:async function(){const target=linkHistory.pop();if(!target)return false;return await navigateLink(target.spine,'',target.fraction,false);},
    goAnchor:function(id){
      let el=document.getElementById(id);
      if(!el&&virtualized){
        const owner=templates.find(t=>{try{return !!t.content.querySelector('#'+CSS.escape(id));}catch(e){return false;}});
        if(owner){const spine=parseInt(owner.dataset.spine||'0',10);refreshChapterWindow(spine,false);setTimeout(()=>window.Hana.goAnchor(id),80);return true;}
      }
      if(!el)return false;
      const body=document.body;
      const r=el.getBoundingClientRect();
      if(body.classList.contains('horizontal'))body.scrollTo({left:r.left+body.scrollLeft,top:0,behavior:'auto'});
      else window.scrollTo({left:0,top:r.top+window.scrollY-12,behavior:'auto'});
      schedule();return true;
    },
    goGlobalPage:function(page,silent){
      if(!document.body.classList.contains('horizontal'))return;
      const body=document.body,width=Math.max(1,window.innerWidth);
      const maxPage=Math.max(0,Math.ceil(body.scrollWidth/width)-1);
      // The curl layer animates the page. Its off-screen WebView snapshot must
      // land on the requested page synchronously, without CSS smooth scrolling.
      const oldBehavior=body.style.getPropertyValue('scroll-behavior');
      const oldPriority=body.style.getPropertyPriority('scroll-behavior');
      body.style.setProperty('scroll-behavior','auto','important');
      body.scrollLeft=Math.max(0,Math.min(maxPage,page))*width;
      requestAnimationFrame(()=>{if(oldBehavior)body.style.setProperty('scroll-behavior',oldBehavior,oldPriority);else body.style.removeProperty('scroll-behavior');});
      if(!silent)schedule();
    },
    turnCurlPage:function(from,to,key){
      const origin=curlOrigin(from,key);
      if(!origin||Math.abs(to-from)!==1||to<0||to>=origin.pages){
        schedule();return false;
      }
      window.Hana.goGlobalPage(to,true);
      const landed=Math.round(document.body.scrollLeft/window.innerWidth)===to;
      report();
      return landed;
    },
    beginPageSnapshots:function(page,key){
      const origin=curlOrigin(page,key);
      if(!origin){schedule();return;}
      snapshotBatch={origin,key};
    },
    endPageSnapshots:function(){
      if(!snapshotBatch)return;
      ++snapshotToken;
      clearSnapshotCenter();
      // Restore the position we actually left, never a native index from
      // another window. Image loads can also reflow columns during a capture.
      const {origin,key}=snapshotBatch;
      snapshotBatch=null;
      if(!modeChanging&&!navigating&&document.body.classList.contains('horizontal')){
        if(key===layoutKey())window.Hana.goGlobalPage(origin.page,true);
        else rawGoPosition(origin.chapter,origin.spineFraction);
      }
      schedule();
    },
    preparePageSnapshot:function(page,requestId){
      clearSnapshotCenter();
      const token=++snapshotToken,key=layoutKey();
      if(!snapshotBatch||snapshotBatch.key!==key){
        window.HanaCapture.readyWithLinks(requestId,-1,'[]');
        return;
      }
      const body=document.body,width=Math.max(1,window.innerWidth);
      window.Hana.goGlobalPage(page,true);
      refreshImages();
      const visible=Array.from(body.querySelectorAll('img')).filter(img=>{
        const r=img.getBoundingClientRect();
        return r.right>0&&r.left<width&&r.bottom>0&&r.top<window.innerHeight;
      });
      function ready(imagesReady){
        if(token!==snapshotToken)return;
        const valid=imagesReady&&key===layoutKey()&&Math.round(body.scrollLeft/width)===page;
        try{window.HanaCapture.readyWithLinks(requestId,valid?page:-1,valid?linkRects():'[]');}catch(e){}
      }
      // Text-only columns have no decode or centering step. Android still
      // waits for WebView.postVisualStateCallback before copying the pixels.
      if(!visible.length){ready(true);return;}
      const images=visible.map(async img=>{
        const expected=img.dataset.hanaSrc||img.src;
        if(!img.complete)await new Promise(resolve=>{img.addEventListener('load',resolve,{once:true});img.addEventListener('error',resolve,{once:true});setTimeout(resolve,1600);});
        // A terminal load error should remain readable as an explicit missing
        // image, rather than blocking every following page indefinitely.
        if(img.complete&&!img.naturalWidth){img.alt='图片无法显示';return true;}
        if(!img.complete||img.currentSrc!==expected)return false;
        try{if(img.decode)await img.decode();}catch(e){return false;}
        return img.complete&&img.naturalWidth>0&&img.currentSrc===expected;
      });
      Promise.race([Promise.all(images).then(values=>values.every(Boolean)),new Promise(resolve=>setTimeout(()=>resolve(false),1800))]).then(imagesReady=>{
        if(token!==snapshotToken)return;
        if(imagesReady)centerSnapshotImage();
        requestAnimationFrame(()=>requestAnimationFrame(()=>ready(imagesReady)));
      });
    },
    turnPage:function(delta){
      const body=document.body;
      if(body.classList.contains('horizontal')){
        const width=window.innerWidth;
        const maxPage=Math.max(0,Math.ceil(body.scrollWidth/width)-1);
        const page=Math.round(body.scrollLeft/width);
        if(window.Hana.direct){
          window.Hana.goGlobalPage(page+delta);
          return;
        }
        body.scrollTo({left:Math.max(0,Math.min(maxPage,page+delta))*width,top:0,behavior:'smooth'});
      }else{
        window.scrollBy({left:0,top:window.innerHeight*.84*delta,behavior:'smooth'});
      }
      schedule();
    },
    nextPage:function(){window.Hana.turnPage(1);},
    prevPage:function(){window.Hana.turnPage(-1);},
    metrics:function(){return metrics();}

  };
  function onReadingScroll(){
    schedule();clearTimeout(imageEvictionTimer);
    imageEvictionTimer=setTimeout(()=>{imageEvictionTimer=null;refreshImages(true);},800);
  }
  document.addEventListener('scroll',onReadingScroll,{passive:true});
  document.body.addEventListener('scroll',onReadingScroll,{passive:true});
  let snapTimer=null;
  document.body.addEventListener('scroll',function(){
    if(!document.body.classList.contains('horizontal'))return;
    clearTimeout(snapTimer);
    snapTimer=setTimeout(function(){
      const b=document.body,w=window.innerWidth;
      const target=Math.round(b.scrollLeft/w)*w;
      if(Math.abs(b.scrollLeft-target)>1)b.scrollTo({left:target,top:0,behavior:'smooth'});
    },180);
  },{passive:true});
  window.addEventListener('resize',function(){
    pagination=null;
    sizeViewport();
    // An old scrollLeft in pixels can point into a different chapter after
    // rotation. Position the new columns before reporting their page numbers.
    const saved=last.local;
    if(saved&&!modeChanging&&!windowMutation&&!snapshotBatch&&!navigating){
      if(document.body.classList.contains('horizontal'))rawGoPosition(saved.spine,saved.fraction);
      else{
        const section=sectionFor(saved.spine);
        if(section)window.scrollTo({top:axisStart(section)+saved.offset/saved.span*sectionSpan(section),behavior:'auto'});
      }
    }
    schedule();
  });
  document.fonts.addEventListener('loadingdone',()=>{pagination=null;schedule();});
  window.addEventListener('load',()=>{setTimeout(schedule,60);});
  document.addEventListener('selectionchange',schedule);
  if(virtualized)refreshChapterWindow(spineOrder[0]||0,false);
  setTimeout(()=>{refreshImages();schedule();},40);
})();
"""
