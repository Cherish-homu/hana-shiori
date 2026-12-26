package io.github.hanashiori.reader.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal const val FORUM_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36"
internal const val FORUM = "https://bbs.yamibo.com/"

internal fun forumUrl(raw: String): Boolean = runCatching {
    val uri = URI(raw)
    uri.scheme == "https" && uri.rawAuthority == "bbs.yamibo.com"
}.getOrDefault(false)

internal fun threadId(raw: String): String? {
    if (!forumUrl(raw)) return null
    val uri = URI(raw)
    Regex("/thread-([0-9]+)-[0-9]+-[0-9]+\\.html").matchEntire(uri.path)?.let { return it.groupValues[1] }
    if (uri.path != "/forum.php") return null
    val args = uri.rawQuery.orEmpty().split('&')
    if ("mod=viewthread" !in args) return null
    return args.firstOrNull { it.matches(Regex("tid=[0-9]+")) }?.substringAfter('=')
}

@kotlinx.serialization.Serializable
internal data class ForumPart(val text: String = "", val image: String = "")
@kotlinx.serialization.Serializable
internal data class Post(val id: String, val uid: String, val name: String, val parts: List<ForumPart>, val timestamp: String?)
@kotlinx.serialization.Serializable
internal data class ThreadPage(val title: String, val posts: List<Post>, val next: Boolean, val lastPage: Int? = null)

internal fun decodeForumPage(bytes: ByteArray): String = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: java.nio.charset.CharacterCodingException) {
    bytes.toString(charset("GB18030"))
}

private val postRoot = Regex("""(?:post_|pid_?)([0-9]+)""")
private val messageId = Regex("""postmessage_(\d+)""")
private val hiddenStyle = Regex("""(?i)(?:^|;)\s*(?:display\s*:\s*none|visibility\s*:\s*hidden)\b""")

internal fun parseThread(html: String, url: String): ThreadPage {
    val doc = Jsoup.parse(html, url)
    val reason = (doc.selectFirst("#messagetext p") ?: doc.selectFirst("#messagetext, .jump_c"))
        ?.text()?.take(100).orEmpty()
    val title = doc.getElementById("thread_subject")?.text().orEmpty()
        .ifBlank { doc.selectFirst(".thread_subject, .thread_tit, .threadtitle, h1.ts, .viewthread h1")?.text().orEmpty() }
        .ifBlank { doc.title().substringBefore(" - ") }
    val bodies = doc.select("[id^=postmessage_], [id^=pid] .message, [id^=post_] .message, .plc .message")
    require(title.isNotBlank() && bodies.isNotEmpty()) {
        if (reason.isBlank()) "未读到帖子。请在站内浏览器确认能看到正文后再选帖。"
        else "论坛提示「$reason」。请在站内浏览器确认登录状态和阅读权限。"
    }
    val seenPosts = mutableSetOf<String>()
    val posts = bodies.mapNotNull { body ->
        val parents = body.parents()
        if (body.closest(".locked, .showhide_hidden, .quote, [hidden], [aria-hidden=true]") != null ||
            (parents + body).any { hiddenStyle.containsMatchIn(it.attr("style")) }) return@mapNotNull null
        val root = parents.firstOrNull { it.id().matches(postRoot) }
            ?: body.takeIf { it.id().matches(postRoot) }
            ?: parents.firstOrNull { it.hasClass("plc") || it.hasAttr("data-pid") }
        val pid = messageId.matchEntire(body.id())?.groupValues?.get(1)
            ?: root?.let { postRoot.matchEntire(it.id())?.groupValues?.get(1) }
            ?: root?.attr("data-pid")?.takeIf { it.matches(Regex("[0-9]+")) }
            ?: return@mapNotNull null
        if (!seenPosts.add(pid)) return@mapNotNull null
        val scope = root ?: body
        val author = scope.selectFirst(".authi a.xw1, .pls .authi a, .authi a[href*=uid], .authi a[href*=space], .pi a[href*=uid], .userinfo a[href*=uid], .avatar a[href*=uid]")
        val uid = Regex("uid[=-]([0-9]+)").find(author?.attr("href").orEmpty())?.groupValues?.get(1)
        body.select("script,style,form,textarea,button,.quote,blockquote,.pstatus,.aimg_tip,.attach_tips,.tip,.locked,.showhide_hidden,.showhide > h4,[hidden],[aria-hidden=true],.sign").remove()
        body.select("[style]").filter { hiddenStyle.containsMatchIn(it.attr("style")) }.forEach { it.remove() }
        val parts = mutableListOf<ForumPart>()
        val line = StringBuilder()
        val imageIds = mutableSetOf<String>()
        val inlineImages = mutableSetOf<String>()
        fun flush() {
            val value = line.toString().trim()
            if (value.isNotEmpty()) parts += ForumPart(text = value)
            line.clear()
        }
        fun visit(el: Element) {
            val split = el.isBlock || el.normalName() == "br"
            if (split) flush()
            if (el.normalName() == "img") {
                if (el.hasAttr("smilieid")) return
                val src = listOf("zoomfile", "file", "data-original", "data-src", "data-lazy-src", "src").firstNotNullOfOrNull {
                    el.absUrl(it).takeIf { link ->
                        (link.startsWith("https://") || link.startsWith("http://")) && "/static/image/" !in link
                    }
                }.orEmpty().replaceFirst("http://bbs.yamibo.com/", FORUM)
                if (src.isBlank() || el.id().isNotBlank() && !imageIds.add(el.id())) return
                if (body !in el.parents() && src in inlineImages) return
                inlineImages += src
                flush()
                parts += ForumPart(image = src)
            } else el.childNodes().forEach {
                when (it) {
                    is Element -> visit(it)
                    is TextNode -> line.append(it.wholeText)
                }
            }
            if (el.normalName() == "a" && el.selectFirst("img") == null) {
                val href = el.absUrl("href")
                val tid = threadId(href)
                if (tid != null && href != el.text()) line.append("（${FORUM}thread-$tid-1-1.html）")
            }
            if (split) flush()
        }
        visit(body)
        flush()
        scope.select(".pattl img, .imgattach img, .img_one img, .attachlist img[id^=aimg_]").forEach {
            if (!it.parents().contains(body) && it.closest(".locked, .showhide_hidden, .quote, [hidden], [aria-hidden=true], .aimg_tip") == null &&
                it.parents().none { parent -> hiddenStyle.containsMatchIn(parent.attr("style")) }) visit(it)
        }
        val posted = scope.selectFirst("[id^=authorposton]")?.let {
            it.selectFirst("span[title]")?.attr("title") ?: it.text()
        }
        val timestamp = posted?.let { Regex("""\d{4}-\d{1,2}-\d{1,2} \d{1,2}:\d{2}""").find(it)?.value }
        Post("postmessage_$pid", uid.orEmpty(), author?.text().orEmpty(), parts, timestamp)
    }
    require(posts.isNotEmpty()) { "没有可读楼层，请检查登录状态和阅读权限" }
    fun pageNumber(link: String) = Regex("""(?:thread-\d+-|[?&]page=)(\d+)""").find(link)?.groupValues?.get(1)?.toIntOrNull()
    val current = pageNumber(url) ?: 1
    val last = doc.select(".pg label span[title], .pg label span").mapNotNull {
        Regex("""\d+""").find(it.attr("title").ifBlank { it.text() })?.value?.toIntOrNull()
    }.maxOrNull()
    val later = doc.select(".pg a, .pgs a, .pgbtn a, .pages a, a[rel=next], a.next").any { a ->
        val link = a.absUrl("href")
        threadId(link) == threadId(url) && (pageNumber(link) ?: a.text().trim().toIntOrNull() ?: 0) > current
    }
    val nextButton = doc.select(".pg a.nxt").any {
        it.attr("href").isBlank() || threadId(it.absUrl("href")) == threadId(url) && pageNumber(it.absUrl("href")) == null
    }
    return ThreadPage(title, posts, nextButton || later || (last ?: 0) > current, last)
}

internal class UnavailableImage(message: String) : Exception(message)

internal class ForumClient(private val cookie: (String) -> String?, private val checkActive: () -> Unit) {
    fun countPage(bytes: Int) {
        require(bytes <= 5 * 1024 * 1024) { "单页内容超过 5 MB" }
        total += bytes
        require(total <= 1024L * 1024 * 1024) { "超过单次网络传输 1 GiB 上限" }
    }
    private var total = 0L
    private var previous = 0L

    fun fetch(url: String, referer: String, image: Boolean): ByteArray {
        if (image && !forumUrl(url)) throw UnavailableImage("外链或非 HTTPS 图片")
        require(forumUrl(url)) { "仅支持百合会站内 HTTPS 地址" }
        if (image) {
            val uri = URI(url)
            if (!(uri.path.startsWith("/data/attachment/") ||
                uri.path == "/forum.php" && uri.rawQuery.orEmpty().split('&').contains("mod=attachment"))) {
                throw UnavailableImage("非论坛附件图片")
            }
        }
        checkActive()
        val wait = previous + 1000 - System.currentTimeMillis()
        if (wait in 1..1000) Thread.sleep(wait)
        previous = System.currentTimeMillis()
        val conn = URL(url).openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = 12000
            conn.readTimeout = 18000
            conn.setRequestProperty("User-Agent", FORUM_AGENT)
            conn.setRequestProperty("Referer", referer)
            cookie(url)?.let { conn.setRequestProperty("Cookie", it) }
            val status = conn.responseCode
            if (status in listOf(408, 500, 502, 503, 504)) {
                val header = conn.getHeaderField("Retry-After")
                val waitSeconds = header?.toLongOrNull() ?: header?.let {
                    val date = conn.getHeaderFieldDate("Retry-After", -1)
                    if (date < 0) Long.MAX_VALUE else ((date - System.currentTimeMillis()) / 1000 + 1).coerceAtLeast(0)
                }
                throw TemporaryForumError(waitSeconds)
            }
            if (status == 429) error("论坛限制了请求频率，请稍后从断点继续")
            if (status != 200) {
                if (image && status in listOf(403, 404, 410)) throw UnavailableImage("图片不可用（HTTP $status）")
                val resource = if (image) "图片" else "帖子"
                val help = when {
                    image -> "请在论坛确认可查看图片，小说可选纯文字。"
                    status == 405 -> "请点「登录百合会 / 浏览选帖」，看到正文后点「选此帖」，直接从网页导入。"
                    else -> "请在站内浏览器确认登录状态和阅读权限。"
                }
                error("论坛拒绝读取$resource（HTTP $status）。$help")
            }
            val out = ByteArrayOutputStream()
            val limit = if (image) 16 else 5
            conn.inputStream.use { input ->
                val buf = ByteArray(32768)
                while (true) {
                    checkActive()
                    val count = input.read(buf)
                    if (count < 0) break
                    total += count
                    require(total <= 1024L * 1024 * 1024 && out.size() + count <= limit * 1024 * 1024) {
                        "超过单次网络传输 1 GiB 或单个资源 $limit MB 上限"
                    }
                    out.write(buf, 0, count)
                }
            }
            return out.toByteArray()
        } finally {
            conn.disconnect()
        }
    }
}
