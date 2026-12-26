package io.github.hanashiori.reader

import android.app.Instrumentation
import android.content.Intent
import android.webkit.*
import androidx.webkit.WebViewAssetLoader
import io.github.hanashiori.reader.data.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Local fixture with at least 11 chapters, starting with eight short sections. */
internal fun Instrumentation.checkReaderScroll(simple: Boolean): String {
    val context = targetContext
    val root = File(context.cacheDir, "reader-fixture")
    val book = EpubParser.open(File(context.cacheDir, "reader-fixture.epub"), root, simple)
    check(book.readerHtml != null)
    val toc = org.json.JSONArray()
    book.pkg.toc.forEach { entry ->
        toc.put(org.json.JSONArray().put(entry.spineIndex).put(android.net.Uri.decode(entry.href.substringAfter('#', ""))))
    }
    val loader = WebViewAssetLoader.Builder()
        .addPathHandler(PREVIEW_PATH, ReaderPreviews(context, root))
        .addPathHandler(BOOK_ASSET_PATH, WebViewAssetLoader.InternalStoragePathHandler(context, root))
        .addPathHandler(ASSETS_PATH, WebViewAssetLoader.AssetsPathHandler(context)).build()
    val activity = startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    lateinit var view: WebView
    val ready = CountDownLatch(1)
    runOnMainSync {
        view = WebView(activity)
        activity.setContentView(view)
        view.settings.apply {
            javaScriptEnabled = true
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            useWideViewPort = true
            setSupportZoom(false)
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                loader.shouldInterceptRequest(request.url) ?: WebResourceResponse("text/plain", "UTF-8", null)
            override fun onPageFinished(view: WebView, url: String) = ready.countDown()
        }
        view.loadUrl(EpubParser.assetUrl("hana-reader.html"))
    }
    fun evaluate(js: String): String {
        val done = CountDownLatch(1)
        var value = ""
        runOnMainSync { view.evaluateJavascript(js) { value = it; done.countDown() } }
        check(done.await(10, TimeUnit.SECONDS))
        return value
    }
    try {
        check(ready.await(20, TimeUnit.SECONDS))
        evaluate("""
            window.testResult = '';
            (async()=>{
              const pause=ms=>new Promise(r=>setTimeout(r,ms));
              const chapters=()=>Array.from(document.querySelectorAll('section.chapter'),s=>+s.dataset.spine);
              const trace=[];
              try{
                Hana.setMode('vertical');
                await Hana.restoreStartPosition(0,0,0,0,1);
                await pause(200);
                trace.push([innerWidth,innerHeight,document.documentElement.scrollHeight,chapters()]);
                const seen=new Set();
                for(let i=0;i<40&&Hana.metrics().chapter<8;i++){
                  for(const section of document.querySelectorAll('section.chapter')){
                    const r=section.getBoundingClientRect();
                    if(r.bottom>0&&r.top<innerHeight)seen.add(+section.dataset.spine);
                  }
                  scrollBy(0,innerHeight*.45);
                  await pause(180);
                  trace.push([Hana.metrics().chapter,Math.round(scrollY),chapters().slice(-1)[0]]);
                }
                if(Hana.metrics().chapter<8||seen.size<8)throw Error('stalled or skipped chapters');
                const targets=[[2,''],[5,''],[6,''],[8,''],[9,''],[10,''],...$toc,[0,'']];
                for(const [n,fragment] of targets){
                  await Hana.goLink(n,fragment);
                  await pause(160);
                  const section=document.getElementById('ch'+n);
                  const top=section&&Math.round(section.getBoundingClientRect().top);
                  trace.push(['jump',n,Hana.metrics().chapter,top]);
                  if(!section||Hana.metrics().chapter!==n||(!fragment&&Math.abs(top)>1))
                    throw Error('wrong destination '+n);
                  for(const img of section.querySelectorAll('img.hana-illustration:not(.hana-page-image)')){
                    const box=img.parentElement;
                    if(!box.matches('div,figure')||box.textContent.trim()||box.querySelectorAll('img').length!==1)continue;
                    const r=img.getBoundingClientRect(),b=box.getBoundingClientRect();
                    if(r.top<b.top-1||r.bottom>b.bottom+1)throw Error('illustration overflow in '+n);
                    const next=box.nextElementSibling;
                    if(next&&next.matches('p')&&next.getBoundingClientRect().top<r.bottom-1)throw Error('overlap in '+n);
                  }
                  if(fragment){
                    const target=section.querySelector('#'+CSS.escape(fragment));
                    if(!target||target.getBoundingClientRect().top>=innerHeight||target.getBoundingClientRect().bottom<0)
                      throw Error('missed anchor in '+n);
                  }
                }
                window.testResult='PASS '+JSON.stringify(trace);
              }catch(e){window.testResult='ERROR '+e+' '+JSON.stringify(trace);}
            })()
        """)
        repeat(360) {
            Thread.sleep(200)
            val result = evaluate("window.testResult")
            if (result != "\"\"" && result != "null") {
                check(result.startsWith("\"PASS ")) { result }
                return result
            }
        }
        error("WebView scroll test timeout")
    } finally {
        runOnMainSync { activity.finish() }
    }
}
