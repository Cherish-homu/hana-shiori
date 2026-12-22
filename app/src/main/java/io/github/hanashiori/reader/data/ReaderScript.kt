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
  let reportedLayout=null;
  if(virtualized)document.documentElement.style.overflowAnchor='none';
  let last={percent:0,chapter:0,page:0,pages:1};
  let scheduled=false;
  let imageRefreshTimer=null;
  let imageEvictionTimer=null;
  let windowMutation=false;
  let modeChanging=true, layoutGeneration=0;
  let snapshotting=false;
  let navigating=false;
  let navigationToken=0;
  const linkHistory=[];
  let snapshotToken=0;
  let snapshotCenter=null;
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
  function layoutKey(){return activeSections().map(s=>s.dataset.spine+":"+Math.round(axisStart(s))+":"+Math.round(sectionSpan(s))).join("|")+":"+document.body.scrollWidth+":"+innerWidth+":"+innerHeight;}
  function activeSections(){return [...book.children].filter(e=>e.matches&&e.matches('section.chapter')).sort((a,b)=>parseInt(a.dataset.spine||'0',10)-parseInt(b.dataset.spine||'0',10));}
  function sectionFor(spine){return activeSections().find(s=>parseInt(s.dataset.spine||'0',10)===spine)||null;}
  function needsCenter(spine){const ord=ordinalOf(spine),active=activeSections();if(ord<0||!active.length)return true;const first=ordinalOf(parseInt(active[0].dataset.spine||'0',10)),last=ordinalOf(parseInt(active[active.length-1].dataset.spine||'0',10));return (ord===first&&ord>0)||(ord===last&&ord<spineOrder.length-1);}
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
    const offset=Math.max(0,Math.min(max,axisPosition()-start));
    return {spine:spine,fraction:offset/max};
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
      if(section){book.insertBefore(section,before);before=section;}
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
      }else if(!snapshotting&&img.getAttribute('src')!==placeholder&&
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
      return {percent:Math.max(0,Math.min(1,(ord+f)/Math.max(1,spineOrder.length))),chapter:spine,page:page,pages:pages,spineFraction:f};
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
  function report(){

    scheduled=false;
    if(touch?.dragging||windowMutation||modeChanging||snapshotting||navigating)return;
    last=metrics();
    try{const key=layoutKey();if(key!==reportedLayout){HanaPos.layout(key);reportedLayout=key;}}catch(e){}
    try { HanaPos.update(last.percent,last.chapter,chapterLabel(last.chapter),last.page,last.pages,last.spineFraction||0); } catch(e){}
    if(virtualized){const ord=ordinalOf(last.chapter),active=activeSections(),first=active.length?ordinalOf(parseInt(active[0].dataset.spine||'0',10)):0,lastOrd=active.length?ordinalOf(parseInt(active[active.length-1].dataset.spine||'0',10)):0;if((ord<=first&&ord>0)||(ord>=lastOrd&&ord<spineOrder.length-1))refreshChapterWindow(last.chapter,true);}
  }
  function schedule(){
    if(!scheduled){scheduled=true;requestAnimationFrame(report);}
    // Throttle rather than debounce: a continuous fling must still preload.
    if(imageRefreshTimer===null)imageRefreshTimer=setTimeout(()=>{imageRefreshTimer=null;refreshImages();},60);
  }
  function sizeImageOnlyPages(){
    const root=document.documentElement;
    if(document.body.classList.contains('horizontal')){
      root.style.setProperty('--hana-viewport-width',window.innerWidth+'px');
      root.style.setProperty('--hana-viewport-height',window.innerHeight+'px');
    }else{
      root.style.removeProperty('--hana-viewport-width');
      root.style.removeProperty('--hana-viewport-height');
    }
  }
  const afterFrames=()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
  async function navigateLink(spine,fragment,fraction,remember){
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
      if(fraction!=null)rawGoPosition(spine,fraction);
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
  // Preview one column without publishing an intermediate reading position.
  let touch=null;
  function cancelDrag(){
    const s=touch;touch=null;
    if(s?.dragging)window.Hana.goGlobalPage(s.page);
  }
  document.addEventListener('touchstart',e=>{
    cancelDrag();
    if(!window.Hana?.direct||e.touches.length!==1||window.getSelection()?.isCollapsed===false)return;
    const t=e.touches[0],width=Math.max(1,innerWidth);
    touch={x:t.clientX,y:t.clientY,time:e.timeStamp,width,
      page:Math.round(document.body.scrollLeft/width),sign:window.Hana.rtl?-1:1,dragging:false};
  },{passive:true});
  function trackDrag(e,t,finish){
    const s=touch;
    if(!s)return;
    if(!t||!window.Hana.direct||innerWidth!==s.width||window.getSelection()?.isCollapsed===false){
      cancelDrag();return;
    }
    const dx=t.clientX-s.x,dy=t.clientY-s.y,elapsed=e.timeStamp-s.time;
    if(!s.dragging){
      if(Math.hypot(dx,dy)<8){if(finish)touch=null;return;}
      if(elapsed>=500||Math.abs(dx)<Math.abs(dy)*1.15){touch=null;return;}
      s.dragging=true;
    }
    if(e.cancelable)e.preventDefault();
    const offset=-dx*s.sign;
    if(!finish){
      document.body.scrollLeft=s.page*s.width+Math.max(-s.width,Math.min(s.width,offset));
      return;
    }
    touch=null;
    const threshold=elapsed<=180?12:Math.min(36,Math.max(20,s.width*.065));
    const turn=Math.abs(dx)>=threshold&&Math.abs(dx)>=Math.abs(dy)*1.15;
    window.Hana.goGlobalPage(s.page+(turn?Math.sign(offset):0));
  }
  document.addEventListener('touchmove',e=>trackDrag(e,e.touches.length===1?e.touches[0]:null,false),{passive:false});
  document.addEventListener('touchcancel',cancelDrag);
  document.addEventListener('touchend',e=>trackDrag(e,e.touches.length?null:e.changedTouches[0],true),{passive:false});
  document.addEventListener('click',event=>{
    const a=event.target.closest?.('a[href]');if(!a){if(window.Hana.direct||document.body.classList.contains('vertical')){try{HanaPos.tap(event.clientX/innerWidth,event.clientY/innerHeight);}catch(e){}}return;}event.preventDefault();
    if(a.dataset.hanaNote){try{HanaPos.note(a.dataset.hanaNote);}catch(e){}return;}
    if(a.hasAttribute('data-hana-spine')){try{HanaPos.navigation(true);}catch(e){}window.Hana.goLink(Number(a.dataset.hanaSpine),a.dataset.hanaFragment||'').finally(()=>{try{HanaPos.navigation(false);}catch(e){}});}
    else if(a.hasAttribute('data-hana-missing')){try{HanaPos.notice('这条链接的目标文件不存在或不属于可阅读页面');}catch(e){}}
    else {try{HanaPos.externalLink(a.getAttribute('href'));}catch(e){}}
  });
  window.Hana={
    setMode:function(mode){
      layoutGeneration++;
      cancelDrag();
      modeChanging=true;
      const horizontal=mode==='horizontal';
      document.body.style.touchAction=horizontal&&window.Hana.direct?'pan-y pinch-zoom':'auto';
      document.documentElement.classList.toggle('horizontal',horizontal);
      document.documentElement.classList.toggle('vertical',!horizontal);
      document.body.classList.toggle('horizontal',horizontal);
      document.body.classList.toggle('vertical',!horizontal);
      sizeImageOnlyPages();
      if(horizontal){
        document.body.style.setProperty('display','block','important');
        document.body.style.setProperty('height',window.innerHeight+'px','important');
        document.body.style.setProperty('min-height',window.innerHeight+'px','important');
        document.body.style.setProperty('width',window.innerWidth+'px','important');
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
    },
    setStyle:function(fontPx,line,bg,fg,accent,fontFamily){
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
    restoreStartPosition: async function (spine, page, spineFraction, globalFraction, requestId) {
      const generation = layoutGeneration;
      const isStale = () => generation !== layoutGeneration;
      const frames = () => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));

      try {
        await frames();
        if (isStale()) return;

        window.Hana.setStartPosition(spine, page, spineFraction, globalFraction);
        await frames();
        if (isStale()) return;

        refreshImages();
        const loading = Array.from(book.querySelectorAll('section.chapter img')).map(img => {
          if (img.complete) return Promise.resolve(img.decode?.()).catch(() => {});
          return new Promise(resolve => {
            img.addEventListener('load', resolve, {once: true});
            img.addEventListener('error', resolve, {once: true});
            setTimeout(resolve, 3000);
          });
        });

        await Promise.race([
          Promise.all([document.fonts.ready, ...loading]),
          new Promise(resolve => setTimeout(resolve, 4000))
        ]);
        if (isStale()) return;

        window.Hana.setStartPosition(spine, page, spineFraction, globalFraction);
        await frames();
        if (isStale()) return;

        modeChanging = false;
        report();
        try { HanaCapture.restored(requestId); } catch (e) {}
      } finally {
        if (generation === layoutGeneration) modeChanging = false;
      }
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
    beginPageSnapshots:function(){snapshotting=true;},
    endPageSnapshots:function(page){
      ++snapshotToken;
      clearSnapshotCenter();
      window.Hana.goGlobalPage(page,true);
      snapshotting=false;schedule();
    },
    preparePageSnapshot:function(page,requestId){
      clearSnapshotCenter();
      const token=++snapshotToken,key=layoutKey();
      const body=document.body,width=Math.max(1,window.innerWidth);
      const maxPage=Math.max(0,Math.ceil(body.scrollWidth/width)-1);
      const oldBehavior=body.style.getPropertyValue('scroll-behavior');
      const oldPriority=body.style.getPropertyPriority('scroll-behavior');
      body.style.setProperty('scroll-behavior','auto','important');
      body.scrollLeft=Math.max(0,Math.min(maxPage,page))*width;
      requestAnimationFrame(()=>{if(oldBehavior)body.style.setProperty('scroll-behavior',oldBehavior,oldPriority);else body.style.removeProperty('scroll-behavior');});
      refreshImages();
      const visible=Array.from(body.querySelectorAll('img')).filter(img=>{
        const r=img.getBoundingClientRect();
        return r.right>0&&r.left<width&&r.bottom>0&&r.top<window.innerHeight;
      });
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
        requestAnimationFrame(()=>requestAnimationFrame(()=>{
          if(token!==snapshotToken)return;
          const valid=imagesReady&&key===layoutKey()&&Math.round(body.scrollLeft/width)===page;
          try{window.HanaCapture.readyWithLinks(requestId,valid?page:-1,valid?linkRects():'[]');}catch(e){}
        }));
      });
    },
    turnPage:function(delta){
      cancelDrag();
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
      if(touch?.dragging)return;
      const b=document.body,w=window.innerWidth;
      const target=Math.round(b.scrollLeft/w)*w;
      if(Math.abs(b.scrollLeft-target)>1)b.scrollTo({left:target,top:0,behavior:'smooth'});
    },180);
  },{passive:true});
  window.addEventListener('resize',function(){sizeImageOnlyPages();schedule();});
  window.addEventListener('load',()=>{setTimeout(schedule,60);});
  document.addEventListener('selectionchange',schedule);
  if(virtualized)refreshChapterWindow(spineOrder[0]||0,false);
  setTimeout(()=>{refreshImages();schedule();},40);
})();
"""
