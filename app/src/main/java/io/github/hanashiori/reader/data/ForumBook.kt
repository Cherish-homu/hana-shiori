package io.github.hanashiori.reader.data

import android.graphics.BitmapFactory
import kotlinx.coroutines.ensureActive
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal const val MAX_THREAD_PAGES = 1000

internal enum class ForumMode(val label: String) { MIXED("图文"), TEXT("纯文字"), COMIC("漫画") }

private fun xml(value: String) = value.replace(Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]"), "")
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

private fun ZipOutputStream.entry(path: String, bytes: ByteArray) {
    putNextEntry(ZipEntry(path).apply {
        time = 946684800000L
        if (path == "mimetype" || path.startsWith("img")) {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            crc = CRC32().apply { update(bytes) }.value
        }
    })
    write(bytes)
    closeEntry()
}

internal suspend fun buildForumBook(
    target: File, tid: String, mode: ForumMode, onlyAuthor: Boolean,
    progress: (String) -> Unit,
    browserPage: (suspend (String) -> ByteArray)? = null,
    cache: ThreadCache? = null,
    onMissingImage: ((Int) -> Unit)? = null,
    fetch: (String, String, Boolean) -> ByteArray,
): String {
    require(tid.matches(Regex("[0-9]+")))
    val source = "${FORUM}thread-$tid-1-1.html"
    val manifest = StringBuilder()
    val spine = StringBuilder()
    val nav = StringBuilder()
    val seen = mutableSetOf<String>()
    var title = ""
    var author = ""
    var uid = ""
    val dateFormat = DateTimeFormatter.ofPattern("yyyy-M-d H:mm", java.util.Locale.ROOT)
    var latest: java.time.Instant? = null
    var chapters = 0
    var missing = 0
    var images = 0
    var chars = 0
    ZipOutputStream(target.outputStream().buffered()).use { zip ->
        fun put(path: String, value: String) = zip.entry(path, value.toByteArray())
        fun xhtml(label: String, body: String, head: String = "") = """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>${xml(label)}</title>$head<style>img{max-width:100%;height:auto}</style></head><body>$body</body></html>"""
        fun chapter(body: String, label: String, head: String = "") {
            require(++chapters <= 20000) { "超过 20000 章或图片页上限" }
            val id = "c$chapters"
            put("$id.xhtml", xhtml(label, body, head))
            manifest.append("""<item id="$id" href="$id.xhtml" media-type="application/xhtml+xml"/>""")
            spine.append("""<itemref idref="$id"/>""")
            nav.append("""<li><a href="$id.xhtml">${xml(label)}</a></li>""")
        }
        put("mimetype", "application/epub+zip")
        put("META-INF/container.xml", """<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
        var total: Int? = null
        var imageBytes = 0L
        var resume = cache?.readPage(1)
        for (page in 1..MAX_THREAD_PAGES) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val saved = if (page > 1 && resume != null) cache?.readPage(page) else null
            val action = if (saved == null) "正在读取" else "恢复断点"
            progress("$action · 第 $page 页" + (total?.let { " / 共 $it 页" } ?: ""))
            val url = "${FORUM}thread-$tid-$page-1.html"
            val parsed = saved ?: try {
                val html = retryForumRead("第 $page 页", progress) {
                    browserPage?.invoke(url) ?: fetch(url, source, false)
                }
                parseThread(decodeForumPage(html), url)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = if (e is java.io.IOException) "网络中断，稍后可从断点继续" else e.message
                error("第 $page 页：$reason")
            }
            if (page == 1 && parsed != resume || page > 1 && saved == null) resume = null
            total = parsed.lastPage ?: total
            if (page == 1) {
                title = parsed.title
                uid = parsed.posts.first().uid
                author = parsed.posts.first().name
                require(!onlyAuthor || uid.isNotEmpty()) { "无法识别楼主，请确认帖子或取消只看楼主" }
            }
            require(parsed.posts.any { it.id !in seen }) { "第 $page 页内容重复，请重新选帖" }
            if (saved == null) cache?.savePage(page, parsed)
            for (post in parsed.posts) {
                if (!seen.add(post.id) || onlyAuthor && uid != post.uid) continue
                post.timestamp?.let {
                    val date = runCatching { LocalDateTime.parse(it, dateFormat).toInstant(ZoneOffset.ofHours(8)) }.getOrNull()
                    if (date != null && (latest == null || date.isAfter(latest))) latest = date
                }
                val body = StringBuilder()
                for (part in post.parts) {
                    if (part.image.isEmpty()) {
                        if (mode != ForumMode.COMIC) {
                            chars += part.text.length
                            require(chars <= 8_000_000) { "正文超过 800 万字上限" }
                            body.append("<p>${xml(part.text)}</p>")
                        }
                    } else if (mode != ForumMode.TEXT) {
                        require(images + missing < 5000) { "超过 5000 张图片上限" }
                        progress("第 $page 页 · 正在下载第 ${images + missing + 1} 张图片")
                        val (data, ext, bounds) = try {
                            val cached = cache?.image(part.image)
                            val data = cached ?: retryForumRead("第 $page 页 · 第 ${images + missing + 1} 张图", progress) {
                                fetch(part.image, url, true)
                            }
                            imageBytes += data.size
                            require(imageBytes <= 400L * 1024 * 1024) { "图片总大小超过 400 MB，可使用纯文字模式" }
                            val ext = when {
                                data.size > 3 && data[0] == (-1).toByte() && data[1] == (-40).toByte() -> "jpeg"
                                data.size > 8 && String(data, 1, 3) == "PNG" -> "png"
                                data.size > 6 && String(data, 0, 3) == "GIF" -> "gif"
                                data.size >= 12 && String(data, 0, 4) == "RIFF" && String(data, 8, 4) == "WEBP" -> "webp"
                                else -> throw UnavailableImage("图片不可用或格式不支持")
                            }
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw UnavailableImage("图片无法解码")
                            if (cached == null) cache?.saveImage(part.image, data)
                            Triple(data, ext, bounds)
                        } catch (e: UnavailableImage) {
                            if (mode != ForumMode.MIXED || onMissingImage == null) {
                                error("第 $page 页，第 ${images + 1} 张图：${e.message}")
                            }
                            onMissingImage(++missing)
                            body.append("<p>〔插图未保存：${xml(e.message.orEmpty())}〕</p>")
                            continue
                        }
                        images++
                        val id = "img$images"
                        val cover = if (images == 1) " properties=\"cover-image\"" else ""
                        zip.entry("$id.$ext", data)
                        manifest.append("""<item id="$id" href="$id.$ext" media-type="image/$ext"$cover/>""")
                        val tag = """<img src="$id.$ext" alt="插图 $images"/>"""
                        if (mode == ForumMode.COMIC) {
                            val head = """<meta name="viewport" content="width=${bounds.outWidth}, height=${bounds.outHeight}"/><style>body{margin:0}</style>"""
                            chapter(tag, "第 $images 页", head)
                        } else body.append(tag)
                    }
                }
                if (body.isNotEmpty()) {
                    val heading = post.parts.firstOrNull { it.text.isNotBlank() }?.text?.take(36)
                    val speaker = if (!onlyAuthor && post.name.isNotBlank()) "${post.name} · " else ""
                    chapter(body.toString(), speaker + (heading ?: "第 ${chapters + 1} 节"))
                }
            }
            if (!parsed.next && page >= (total ?: 0)) break
            require(page < MAX_THREAD_PAGES) { "超过 $MAX_THREAD_PAGES 页上限" }
        }
        require(missing == 0 || images > 0 || chars > 0) { "所有图片均不可用，未生成空书。请确认附件权限。" }
        require(chapters > 0) { "没有可导入的内容，请检查权限、楼主筛选和导入模式" }
        progress("正在生成 EPUB · $chapters 节 · $images 张图")
        put("nav.xhtml", xhtml("目录", """<nav epub:type="toc"><ol>$nav</ol></nav>"""))
        val layout = if (mode == ForumMode.COMIC) """<meta property="rendition:layout">pre-paginated</meta>""" else ""
        // Stable sentinel for undated posts: identical downloads must hash to the same book.
        put("book.opf", """<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
            <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:identifier id="uid">$source#$mode-$onlyAuthor</dc:identifier><dc:title>${xml(title)}</dc:title>
            <dc:creator>${xml(author)}</dc:creator><dc:language>zh</dc:language><dc:source>$source</dc:source>
            <meta property="dcterms:modified">${latest ?: java.time.Instant.EPOCH}</meta>$layout</metadata>
            <manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>$manifest</manifest>
            <spine>$spine</spine></package>""")
    }
    return title
}
