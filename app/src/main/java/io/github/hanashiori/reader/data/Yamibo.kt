package io.github.hanashiori.reader.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.io.ByteArrayOutputStream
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

internal fun parseThread(html: String, url: String): ThreadPage {
    val doc = Jsoup.parse(html, url)
    val title = doc.getElementById("thread_subject")?.text().orEmpty()
    require(title.isNotBlank()) {
        val reason = doc.selectFirst("#messagetext p")?.text()?.take(100).orEmpty()
        if (reason.isBlank()) "未读到帖子。请在站内浏览器确认能看到正文后再选帖。"
        else "论坛提示「$reason」。请在站内浏览器确认登录状态和阅读权限。"
    }
    val posts = doc.select("[id^=postmessage_]").map { body ->
        val root = body.parents().firstOrNull { it.id().matches(Regex("post_[0-9]+")) }
            ?: error("无法识别楼层，请切到电脑版帖子")
        val author = root.selectFirst(".authi a.xw1, .pls .authi a, .authi a[href*=uid]")
        val uid = Regex("uid[=-]([0-9]+)").find(author?.attr("href").orEmpty())?.groupValues?.get(1)
        body.select("script,style,.quote,blockquote,.pstatus,.aimg_tip,.attach_tips,.tip,.showhide,.locked").remove()
        val parts = mutableListOf<ForumPart>()
        val line = StringBuilder()
        val imageIds = mutableSetOf<String>()
        fun flush() {
            val value = line.toString().trim()
            if (value.isNotEmpty()) parts += ForumPart(text = value)
            line.clear()
        }
        fun visit(el: Element) {
            val split = el.isBlock || el.normalName() == "br"
            if (split) flush()
            if (el.normalName() == "img") {
                if (el.id().isNotBlank() && !imageIds.add(el.id())) return
                val src = listOf("zoomfile", "file", "data-src", "src").firstNotNullOfOrNull {
                    el.absUrl(it).takeIf(String::isNotBlank)
                }.orEmpty()
                if (src.isBlank() || "/static/image/" in src || el.hasClass("vm") && el.hasAttr("smilieid")) return
                flush()
                parts += ForumPart(image = src)
            } else el.childNodes().forEach {
                when (it) {
                    is Element -> visit(it)
                    is TextNode -> line.append(it.wholeText)
                }
            }
            if (split) flush()
        }
        visit(body)
        root.select(".pattl img[id^=aimg_], .imgattach img[id^=aimg_]").forEach {
            if (!it.parents().contains(body)) visit(it)
        }
        val posted = root.selectFirst("[id^=authorposton]")?.let {
            it.selectFirst("span[title]")?.attr("title") ?: it.text()
        }
        val timestamp = posted?.let { Regex("""\d{4}-\d{1,2}-\d{1,2} \d{1,2}:\d{2}""").find(it)?.value }
        Post(body.id(), uid.orEmpty(), author?.text().orEmpty(), parts, timestamp)
    }
    require(posts.isNotEmpty()) { "没有可读楼层，请检查登录状态和阅读权限" }
    val current = Regex("""thread-\d+-(\d+)-""").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
    val last = doc.select(".pg label span[title], .pg label span").mapNotNull {
        Regex("""\d+""").find(it.attr("title").ifBlank { it.text() })?.value?.toIntOrNull()
    }.maxOrNull()
    val later = doc.select(".pg a").any { a ->
        val link = a.absUrl("href")
        threadId(link) == threadId(url) && a.text().trim().toIntOrNull()?.let { it > current } == true
    }
    return ThreadPage(title, posts, doc.selectFirst(".pg a.nxt") != null || later || (last ?: 0) > current, last)
}

internal class ForumClient(private val cookie: (String) -> String?, private val checkActive: () -> Unit) {
    fun countPage(bytes: Int) {
        require(bytes <= 5 * 1024 * 1024) { "单页内容超过 5 MB" }
        total += bytes
        require(total <= 1024L * 1024 * 1024) { "超过单次网络传输 1 GiB 上限" }
    }
    private var total = 0L
    private var previous = 0L

    fun fetch(url: String, referer: String, image: Boolean): ByteArray {
        require(forumUrl(url)) { "仅支持百合会站内 HTTPS 图片。小说可选择纯文字模式。" }
        if (image) {
            val uri = URI(url)
            require(uri.path.startsWith("/data/attachment/") ||
                uri.path == "/forum.php" && uri.rawQuery.orEmpty().split('&').contains("mod=attachment")) {
                "含非论坛附件图片，可改用纯文字模式"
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
            if (status != 200) {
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
