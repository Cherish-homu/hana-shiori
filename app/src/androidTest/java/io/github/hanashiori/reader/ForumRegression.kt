package io.github.hanashiori.reader

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import io.github.hanashiori.reader.data.*
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.hanashiori.reader.ui.BrowserPages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

internal fun forumRegression(context: Context) = runBlocking {
    checkBrowser(context)
    check(threadId("${FORUM}forum.php?mod=viewthread&tid=42&page=3") == "42")
    check(threadId("${FORUM}thread-42-3-1.html") == "42")
    check(!forumUrl("https://bbs.yamibo.com@evil.invalid/thread-42-1-1.html"))
    check(runCatching { parseThread("<p>请登录</p>", FORUM) }.isFailure)
    val denied = runCatching { parseThread("""<div id="messagetext"><p>查无此区</p></div>""", FORUM) }
    check(denied.exceptionOrNull()?.message?.contains("查无此区") == true)
    val png = ByteArrayOutputStream().apply {
        Bitmap.createBitmap(100, 160, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, this)
    }.toByteArray()
    fun post(id: Int, uid: Int) = """<div id="post_$id"><div class="authi"><a class="xw1" href="space-uid-$uid.html">作者$uid</a></div>
        <table><tr><td id="postmessage_$id">正文$id<br/>下一行 &amp; 内容<div class="quote">引用</div>
        <img file="data/attachment/$id.png" src="static/image/blank.gif"/></td></tr></table></div>"""
    val dir = File(context.cacheDir, "forum-regression").apply { mkdirs() }
    val partial = File(dir, "partial.epub")
    var missing = 0
    suspend fun broken(mode: ForumMode, text: String, offline: Boolean = false) =
        buildForumBook(partial, "42", mode, false, {}, onMissingImage = { missing = it }) { _, _, image ->
            if (image && offline) throw java.io.IOException("offline")
            if (image) throw UnavailableImage("图片不可用")
            """<h1 class="thread_tit">移动版</h1><div id="pid123"><div class="message">$text<img data-src="/data/attachment/1.png"></div></div>""".toByteArray()
        }
    broken(ForumMode.MIXED, "正文")
    check(missing == 1)
    ZipFile(partial).use { zip ->
        val html = zip.getInputStream(zip.getEntry("c1.xhtml")).bufferedReader().use { it.readText() }
        check("正文" in html && "插图未保存" in html)
    }
    val firstCopy = partial.readBytes()
    kotlinx.coroutines.delay(1050)
    broken(ForumMode.MIXED, "正文")
    check(firstCopy.contentEquals(partial.readBytes()))
    check(runCatching { broken(ForumMode.COMIC, "") }.isFailure)
    check(runCatching { broken(ForumMode.MIXED, "") }.isFailure)
    check(runCatching { broken(ForumMode.MIXED, "正文", true) }.exceptionOrNull() is java.io.IOException)
    val pauses = mutableListOf<Long>()
    var attempts = 0
    check(retryForumRead("模拟网络", {}, { pauses += it }) {
        if (++attempts < 4) throw java.net.SocketTimeoutException()
        "ok"
    } == "ok" && pauses == listOf(2000L, 4000L, 8000L))
    var deniedAttempts = 0
    runCatching {
        retryForumRead("拒绝访问", {}, { error("不应重试") }) {
            deniedAttempts++
            throw UnavailableImage("403")
        }
    }
    check(deniedAttempts == 1)
    var pageTries = 0
    var imageTries = 0
    val retryBook = File(dir, "retry.epub")
    buildForumBook(retryBook, "42", ForumMode.MIXED, true, {}, browserPage = {
        if (++pageTries == 1) throw java.net.SocketTimeoutException()
        ("<span id=thread_subject>恢复</span>" + post(1, 9)).toByteArray()
    }) { _, _, image ->
        check(image)
        if (++imageTries == 1) throw java.net.SocketException()
        png
    }
    check(pageTries == 2 && imageTries == 2)
    ZipFile(retryBook).use { check(it.getEntry("c1.xhtml") != null && it.getEntry("c2.xhtml") == null) }
    var pages = 0
    buildForumBook(File(dir, "browser.epub"), "561217", ForumMode.TEXT, true, {}, { url ->
        pages++
        check(url.endsWith("thread-561217-$pages-1.html"))
        val next = if (pages == 1) """<div class="pg"><a class="nxt"></a></div>""" else ""
        ("<span id=thread_subject>网页文字</span>" + post(pages, 9) + next).toByteArray()
    }) { _, _, _ -> error("网页纯文字模式不应重复发起 HTTP 请求") }
    check(pages == 2)
    val cache = ThreadCache(dir, "699", null, true)
    val longBook = File(dir, "long.epub")
    val calls = mutableListOf<Int>()
    suspend fun longThread(interrupt: Boolean) {
        buildForumBook(longBook, "699", ForumMode.TEXT, true, {}, cache = cache) { url, _, _ ->
            val index = url.substringAfter("thread-699-").substringBefore("-").toInt()
            calls += index
            if (interrupt && index == 211) throw java.io.IOException("offline")
            val pager = """<div class="pg"><label><span title="共 600 页"> / 600 页</span></label></div>"""
            ("<span id=thread_subject>长帖</span>" + post(index, 9) + pager).toByteArray()
        }
    }
    check(runCatching { longThread(true) }.exceptionOrNull()?.message?.contains("211") == true)
    calls.clear()
    longThread(false)
    check(calls == listOf(1) + (211..600))
    ZipFile(longBook).use { zip ->
        check(zip.getEntry("c600.xhtml") != null && zip.getEntry("c601.xhtml") == null)
    }
    check(EpubParser.open(longBook, File(dir, "long-out")).pkg.spine.size == 600)
    cache.clear()
    ForumMode.entries.forEach { mode ->
        val book = File(dir, "$mode.epub")
        val title = buildForumBook(book, "42", mode, true, {}) { url, _, image ->
            if (image) {
                check(mode != ForumMode.TEXT && url.startsWith("${FORUM}data/attachment/"))
                png
            } else {
                val posts = if ("-1-1.html" in url) post(1, 9) + post(2, 8) + """<div class="pg"><a class="nxt">下页</a></div>"""
                    else post(1, 9) + post(3, 9)
                ("<span id=thread_subject>测试 &amp; $mode</span>" + posts).toByteArray()
            }
        }
        ZipFile(book).use { zip ->
            check(zip.entries().nextElement().name == "mimetype")
            val text = zip.getInputStream(zip.getEntry("c2.xhtml")).bufferedReader().readText()
            check("引用" !in text && "正文2" !in text)
            check(("正文3" in text) == (mode != ForumMode.COMIC))
        }
        val source = EpubParser.open(book, File(dir, "$mode-out"))
        check(source.pkg.spine.size == 2 && source.pkg.title == title)
        if (mode == ForumMode.COMIC) check(source.pages.count { it.simpleImage != null } == 2)
        if (mode == ForumMode.TEXT) verifySharedEpub(context, book)
        if (mode == ForumMode.MIXED) runBlocking {
            val engine = ImportEngine(context, LibraryRepository(context))
            val id = engine.importGenerated(book, title).bookId
            check(id != null && engine.importGenerated(book, title).bookId == id)
        }
    }
}

private suspend fun verifySharedEpub(context: Context, file: File) {
    val shared = File.createTempFile("shared-epub-", ".bin", context.cacheDir)
    try {
        file.copyTo(shared, overwrite = true)
        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", shared)
        val repo = LibraryRepository(context)
        val engine = ImportEngine(context, repo)
        val first = engine.importUris(context, listOf(uri))
        val id = checkNotNull(first.bookId) { first.issues.toString() }
        check(first.imported + first.duplicates == 1)
        val second = engine.importUris(context, listOf(uri))
        check(second.bookId == id && second.duplicates == 1 && second.imported == 0)
        check(repo.load().books.single { it.id == id }.format == BookFormat.EPUB)
    } finally {
        shared.delete()
    }
}

@SuppressLint("SetJavaScriptEnabled")
private suspend fun checkBrowser(context: Context) = withContext(Dispatchers.Main) {
    val url = "${FORUM}thread-42-1-1.html"
    val web = WebView(context)
    try {
        val loaded = CompletableDeferred<Unit>()
        web.settings.blockNetworkLoads = true
        web.settings.javaScriptEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, page: String) { loaded.complete(Unit) }
        }
        val html = """<span id="thread_subject">独立标题</span><div id="postlist">
          <div id="post_42"><div id="postmessage_42">正文<input value="SECRET"><div class="sign">签名</div></div></div>
          </div><div class="pg"><a href="thread-42-2-1.html">2</a></div>"""
        web.loadDataWithBaseURL(url, html, "text/html", "utf-8", url)
        withTimeout(10000) {
            loaded.await()
            val reader = BrowserPages(web, ForumClient({ null }) {})
            val raw = reader.read(url).decodeToString()
            check("SECRET" !in raw && "签名" !in raw)
            val page = parseThread(raw, url)
            check(page.title == "独立标题" && page.next && page.posts.single().parts.single().text == "正文")
        }
    } finally {
        web.destroy()
    }
}
