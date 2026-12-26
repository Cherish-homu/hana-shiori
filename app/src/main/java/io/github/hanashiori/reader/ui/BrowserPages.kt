package io.github.hanashiori.reader.ui

import android.webkit.WebView
import io.github.hanashiori.reader.data.ForumClient
import io.github.hanashiori.reader.data.threadId
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

// Use the selected tab only. Never pass login forms or cookies into the book builder.
internal class BrowserPages(private val view: WebView, private val client: ForumClient) {
    private var first = true
    private var reload = false

    suspend fun read(url: String): ByteArray {
        if (!first) delay(900)
        first = false
        val result = withTimeoutOrNull(30000L) {
            withContext(Dispatchers.Main) {
                if (reload || !samePage(view.url.orEmpty(), url)) {
                    reload = false
                    view.stopLoading()
                    view.loadUrl(url)
                }
                var payload: String? = null
                while (payload == null) {
                    ensureActive()
                    val current = view.url.orEmpty()
                    if (current.contains("mod=logging") || current.contains("action=login")) {
                        error("登录已过期，请在论坛重新登录，再从断点继续。")
                    }
                    if (samePage(current, url)) {
                        val value = suspendCancellableCoroutine<String?> { cont ->
                            // Check the document URL too. WebView.url may already point to
                            // the next page while JavaScript still runs in the previous one.
                            val expected = JSONObject.quote(current.substringBefore('#'))
                            view.evaluateJavascript("""(function(){
                                if(location.href.split('#')[0]!==$expected || document.readyState==='loading')return null;
                                const msg=document.querySelector('#messagetext,.jump_c');
                                const list=document.querySelector('#postlist,.postlist,.viewthread') ||
                                    document.querySelector('[id^=postmessage_], [id^=pid] .message')?.closest('main, #ct, .wp');
                                const heading=document.querySelector('#thread_subject,.thread_subject,.thread_tit,.threadtitle,h1.ts,.viewthread h1');
                                if(!list){
                                    if(msg)return msg.outerHTML;
                                    if(document.querySelector('input[type=password],#loginform,#seccodeverify'))return '';
                                    return location.protocol==='chrome-error:'||document.querySelector('#main-frame-error')?null:'';
                                }
                                const body=list.cloneNode(true);
                                const candidates='.showhide,.showhide_hidden,.locked,[hidden],[aria-hidden=true]';
                                const originals=list.querySelectorAll(candidates);
                                body.querySelectorAll(candidates).forEach((copy,i)=>{
                                    const style=getComputedStyle(originals[i]);
                                    if(style.display==='none'||style.visibility==='hidden')copy.remove();
                                });
                                body.querySelectorAll('script,style,input,select,textarea,button,.pob,.po,.sign,.avatar img').forEach(n=>n.remove());
                                const next=Array.from(document.querySelectorAll('.pg,.pgbtn,.pages,a[rel=next],a.next')).map(n=>n.outerHTML).join('');
                                const title=document.createElement('span');
                                title.id='thread_subject';
                                title.textContent=heading?.textContent || document.title.split(' - ')[0];
                                const html=title.outerHTML+body.outerHTML+next;
                                return html.length>5242880?'TOO_LARGE':html;
                            })()""") { cont.resume(it) }
                        }
                        if (value != null && value != "null") payload = value
                    }
                    if (payload == null) delay(250)
                }
                payload
            }
        } ?: run {
            reload = true
            throw java.net.SocketTimeoutException("网页加载超时")
        }
        val html = JSONTokener(result).nextValue() as? String ?: error("无法读取网页")
        require(html != "TOO_LARGE") { "单页内容超过 5 MB" }
        require(html.isNotEmpty()) { "未读到帖子，请返回论坛完成登录或验证，看到正文后再选帖。" }
        return html.toByteArray().also { client.countPage(it.size) }
    }

    private fun samePage(current: String, target: String): Boolean {
        if (threadId(current) != threadId(target)) return false
        fun number(url: String) = Regex("""/thread-\d+-(\d+)-|[?&]page=(\d+)""").find(url)
            ?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() } ?: "1"
        return number(current) == number(target) && !current.contains("authorid=") && !current.contains("ordertype=")
    }
}
