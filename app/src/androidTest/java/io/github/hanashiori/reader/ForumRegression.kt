package io.github.hanashiori.reader

import android.content.Context
import android.graphics.Bitmap
import io.github.hanashiori.reader.data.*
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

internal fun forumRegression(context: Context) {
    check(threadId("${FORUM}forum.php?mod=viewthread&tid=42&page=3") == "42")
    check(threadId("${FORUM}thread-42-3-1.html") == "42")
    check(!forumUrl("https://bbs.yamibo.com@evil.invalid/thread-42-1-1.html"))
    check(runCatching { parseThread("<p>请登录</p>", FORUM) }.isFailure)
    val png = ByteArrayOutputStream().apply {
        Bitmap.createBitmap(100, 160, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, this)
    }.toByteArray()
    fun post(id: Int, uid: Int) = """<div id="post_$id"><div class="authi"><a class="xw1" href="space-uid-$uid.html">作者$uid</a></div>
        <table><tr><td id="postmessage_$id">正文$id<br/>下一行 &amp; 内容<div class="quote">引用</div>
        <img file="data/attachment/$id.png" src="static/image/blank.gif"/></td></tr></table></div>"""
    val dir = File(context.cacheDir, "forum-regression").apply { mkdirs() }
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
        if (mode == ForumMode.MIXED) runBlocking {
            val engine = ImportEngine(context, LibraryRepository(context))
            val id = engine.importGenerated(book, title).bookId
            check(id != null && engine.importGenerated(book, title).bookId == id)
        }
    }
}
