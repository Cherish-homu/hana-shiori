package io.github.hanashiori.reader.data

import android.graphics.BitmapFactory
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.io.File

// Discuz exporters may put the entire comic in one post and retain hidden
// attachment menus. Expand only that specific shape, leaving the ZIP intact.
internal fun forumComic(pkg: EpubPackage, dir: File): EpubSource? {
    if (pkg.fixedLayout || pkg.spine.size > 2) return null
    val chapter = pkg.spine.singleOrNull { "nav" !in it.item.properties.split(' ') } ?: return null
    if (pkg.items.values.count { it.mediaType.startsWith("image/") } < 2) return null
    if (chapter.item.mediaType.startsWith("image/")) return null
    val file = File(dir, chapter.item.path)
    if (!file.isFile || file.length() > 5L * 1024 * 1024) return null
    val body = Jsoup.parse(file, null, "").body()
    body.select(".aimg_tip, .pstatus, script, style").remove()
    val images = body.select("img")
    if (images.size < 2 || images.any { !it.id().startsWith("aimg_") || !it.hasAttr("src") } ||
        body.text().length > 3000 || body.select("svg,video,audio").isNotEmpty()) return null
    val byPath = pkg.items.values.associateBy { it.path }
    val base = chapter.item.path.substringBeforeLast('/', "")
    val pages = mutableListOf<FixedPage>()
    val spine = mutableListOf<EpubSpineItem>()
    val notes = StringBuilder()
    val canonical = dir.canonicalPath + File.separator
    var count = 0
    fun add(item: EpubItem, label: String, image: File?, aspect: Float) {
        spine += EpubSpineItem(item, "", pages.size)
        pages += FixedPage(pages.size, item.path, label, image, aspect, 0, 0)
    }
    fun flush() {
        val text = notes.toString().trim()
        notes.clear()
        if (text.isEmpty()) return
        val name = "hana-forum-note-${pages.size}.html"
        val escaped = Element("div").text(text).html()
        File(dir, name).writeText("""<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"/></head>
            <body style="padding:6%;font:17px/1.8 sans-serif;color:#302938;background:#fffbf2;white-space:pre-wrap;overflow-wrap:anywhere">$escaped</body></html>""")
        add(chapter.item.copy(path = name, href = name), "作品说明", null, .62f)
    }
    fun walk(node: org.jsoup.nodes.Node): Boolean {
        if (node is TextNode) {
            notes.append(node.wholeText)
        } else if (node is Element) {
            if (node.normalName() == "img") {
                val path = EpubParser.resolvePath(base, node.attr("src").substringBefore('#').substringBefore('?'))
                val item = byPath[path] ?: return false
                val image = File(dir, path)
                if (!item.mediaType.startsWith("image/") || !image.isFile || !image.canonicalPath.startsWith(canonical)) return false
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(image.path, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
                flush()
                add(item, "第 ${++count} 页", image, bounds.outWidth.toFloat() / bounds.outHeight)
            } else {
                if (node.isBlock || node.normalName() == "br") notes.append('\n')
                for (child in node.childNodes()) if (!walk(child)) return false
                if (node.isBlock) notes.append('\n')
            }
        }
        return true
    }
    if (!walk(body)) return null
    flush()
    val toc = pages.map { EpubTocEntry(it.label, it.spineIndex, it.path) }
    return EpubSource(pkg.copy(fixedLayout = true, spine = spine, toc = toc, chapterTitles = pages.map { it.label }),
        dir, null, pages)
}
