package io.github.hanashiori.reader.data

// Only reflowable chapters. Isolated plates must reserve their actual height,
// including landscape screens where a vh-sized flex wrapper can clip a portrait.
internal const val ILLUSTRATION_FLOW = """
(function(){
  function apply(el,props){
    for(const key of Object.keys(props))el.style.setProperty(key,props[key],'important');
  }
  function repair(img,root){
    if(img.closest('.hana-page-only,svg,table,ruby')||img.dataset.hanaFlow)return;
    const width=img.naturalWidth||Number(img.getAttribute('width'));
    const height=img.naturalHeight||Number(img.getAttribute('height'));
    if(width<240||height<240)return;
    const parent=img.parentElement;
    if(!parent)return;
    const isolated=parent!==root&&!parent.textContent.trim()&&parent.querySelectorAll('img').length===1;
    if(!isolated&&!img.classList.contains('hana-illustration')&&!img.closest('figure'))return;
    img.dataset.hanaFlow='1';
    const flow={position:'static',float:'none',clear:'both',transform:'none',height:'auto',
      'min-height':'0','margin-top':'0','margin-bottom':'0','max-width':'100%'};
    apply(img,{...flow,display:'block','margin-left':'auto','margin-right':'auto',
      'break-inside':'avoid','object-fit':'contain'});
    let box=parent;
    while(box&&box!==root&&box.matches('p,div,figure,picture,a,span,section,center')){
      if(box.querySelectorAll('img').length!==1)break;
      if(box.textContent.trim()&&!box.matches('figure'))break;
      apply(box,{...flow,display:'block','max-height':'none','text-indent':'0',overflow:'visible'});
      box=box.parentElement;
    }
  }
  window.hanaIllustrations=function(root){
    if(!root)return;
    root.querySelectorAll('img').forEach(img=>{
      if(img.complete||img.classList.contains('hana-illustration'))repair(img,root);
      else img.addEventListener('load',()=>repair(img,root),{once:true});
    });
  };
  if(!document.getElementById('book')?.querySelector('template.hana-chapter-template')){
    window.hanaIllustrations(document.body);
  }
})();
"""
