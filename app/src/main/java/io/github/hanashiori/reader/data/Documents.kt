package io.github.hanashiori.reader.data

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import org.jsoup.Jsoup
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

data class PdfInfo(val pageCount: Int, val coverBitmap: Bitmap?)

data class TocTarget(val label: String, val spine: Int, val anchor: String? = null)

data class DocxSource(
    val htmlFile: File,
    val toc: List<TocTarget>,
    val contentDir: File,
)

object PdfTools {
    fun inspect(file: File): PdfInfo {
        return runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount
                    if (count <= 0) throw BookImportException("PDF 没有可读取的页面")
                    val page = renderer.openPage(0)
                    val ratio = page.height.toFloat() / page.width
                    val width = 900
                    val height = (width * ratio).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.close()
                    PdfInfo(count, bitmap)
                }
            }
        }.getOrElse { e ->
            throw when (e) {
                is BookImportException -> e
                is SecurityException -> BookImportException("PDF 受密码保护，暂不支持")
                else -> BookImportException("PDF 损坏或无法读取：${e.localizedMessage ?: "未知错误"}")
            }
        }
    }

    fun inspectOnlyPageCount(file: File): Int = runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { it.pageCount }
        }
    }.getOrDefault(0)
}

class PdfBook(private val pfd: ParcelFileDescriptor) : AutoCloseable {
    constructor(file: File) : this(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
    private val renderer = PdfRenderer(pfd)
    val pageCount: Int = renderer.pageCount
    private val pages = object : android.util.LruCache<Pair<Int, Int>, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 10).coerceAtMost(32L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: Pair<Int, Int>, value: Bitmap) = value.allocationByteCount
    }

    @Synchronized
    fun render(index: Int, width: Int): Bitmap? {
        if (index !in 0 until pageCount || width <= 0) return null
        val key = index to width
        pages.get(key)?.let { return it }
        return runCatching {
            renderer.openPage(index).use { page ->
                val ratio = page.height.toDouble() / page.width.coerceAtLeast(1)
                val w = minOf(width, kotlin.math.sqrt(4_000_000 / ratio).toInt(), (8192 / ratio).toInt()).coerceAtLeast(1)
                val h = (w * ratio).toInt().coerceIn(1, 8192)
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                pages.put(key, bitmap)
                bitmap
            }
        }.getOrNull()
    }

    @Synchronized
    override fun close() {
        pages.evictAll()
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

object DocxParser {
    private val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private val R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private val A_NS = "http://schemas.openxmlformats.org/drawingml/2006/main"

    data class Inspection(
        val title: String,
        val author: String,
        val coverBytes: ByteArray?,
    )

    fun inspect(file: File, fallbackTitle: String): Inspection {
        return runCatching {
            ZipFile(file).use { zip ->
                val core = zip.getEntry("docProps/core.xml")?.let { entry ->
                    zip.getInputStream(entry).use { parseXml(it) }
                }
                val title = core?.let { textOf(it, "title") }.orEmpty().ifBlank { fallbackTitle }
                val author = core?.let { textOf(it, "creator") }.orEmpty()
                val rels = relationships(zip)
                val firstImage = rels.values.firstOrNull { it.type.isNotBlank() && it.type.contains("image") }
                val bytes = firstImage?.let { rel ->
                    zip.getEntry("word/${rel.target.trimStart('/')}")?.let { entry ->
                        zip.getInputStream(entry).use { it.readBytes() }
                    }
                }
                Inspection(title, author, bytes)
            }
        }.getOrElse { e ->
            throw BookImportException("DOCX 损坏或无法读取：${e.localizedMessage ?: "未知错误"}")
        }
    }

    fun open(file: File, contentDir: File): DocxSource {
        contentDir.mkdirs()
        val toc = mutableListOf<TocTarget>()
        val body = StringBuilder()
        var headingNumber = 0
        runCatching {
            ZipFile(file).use { zip ->
                val rels = relationships(zip)
                val entry = zip.getEntry("word/document.xml")
                    ?: throw BookImportException("DOCX 缺少正文 document.xml")
                val xml = zip.getInputStream(entry).use { parseXml(it) }
                val documentBody = xml.getElementsByTagNameNS(W_NS, "body").item(0) as? Element
                    ?: throw BookImportException("DOCX 正文为空")
                val mediaDir = File(contentDir, "docx-media").apply { mkdirs() }
                val mediaNames = mutableMapOf<String, String>()
                var mediaIndex = 0

                fun imageFor(relId: String): String? {
                    val rel = rels[relId] ?: return null
                    if (!rel.type.contains("image")) return null
                    val path = "word/${rel.target.trimStart('/')}"
                    val found = mediaNames.getOrPut(path) {
                        val zipEntry = zip.getEntry(path) ?: return@getOrPut ""
                        val name = "img${mediaIndex++}_${path.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")}"
                        val out = File(mediaDir, name)
                        zip.getInputStream(zipEntry).use { input -> out.outputStream().use { input.copyTo(it) } }
                        name
                    }
                    return found.ifBlank { null }
                }

                fun paragraphHtml(p: Element): String {
                    val inner = StringBuilder()
                    fun visit(node: Node) {
                        if (node is Element) {
                            when (node.localName ?: node.nodeName.substringAfter(':')) {
                                "t" -> inner.append(escapeHtml(node.textContent))
                                "tab" -> inner.append("&#160;&#160;&#160;&#160;")
                                "br" -> inner.append("<br/>")
                                "blip" -> {
                                    val id = node.getAttributeNS(R_NS, "embed")
                                    imageFor(id)?.let {
                                        inner.append("<img src=\"").append(EpubParser.assetUrl("docx-media/$it"))
                                            .append("\" alt=\"\"/>")
                                    }
                                }
                                "delText", "instrText" -> Unit
                                else -> {
                                    val children = node.childNodes
                                    for (i in 0 until children.length) visit(children.item(i))
                                }
                            }
                        } else if (node.nodeType == Node.TEXT_NODE && node.parentNode.let {
                                val name = (it as? Element)?.localName
                                name == "t"
                            }) {
                            // Text nodes are handled when visiting <w:t>; do not double-add.
                        }
                    }
                    val children = p.childNodes
                    for (i in 0 until children.length) visit(children.item(i))
                    if (inner.isBlank()) return ""
                    val pPr = child(p, "pPr")
                    val style = child(pPr, "pStyle")?.getAttr("val").orEmpty()
                    val outline = child(pPr, "outlineLvl")?.getAttr("val")?.toIntOrNull()
                    val heading = when {
                        style.contains("Heading", true) -> style.lastOrNull()?.digitToIntOrNull() ?: 1
                        style.contains("标题") -> style.lastOrNull()?.digitToIntOrNull() ?: 1
                        style.equals("Title", true) -> 1
                        outline != null -> outline + 1
                        else -> 0
                    }.coerceIn(0, 3)
                    val isList = child(pPr, "numPr") != null
                    return when {
                        heading > 0 -> {
                            val id = "doc-h${headingNumber++}"
                            toc += TocTarget(cleanText(inner.toString()), 0, id)
                            "<h$heading id=\"$id\">$inner</h$heading>"
                        }
                        isList -> "<div class=\"doc-list\"><span class=\"doc-bullet\">• </span>$inner</div>"
                        else -> {
                            val align = child(pPr, "jc")?.getAttr("val")
                            val styleAttr = if (align == "center") " style=\"text-align:center\"" else ""
                            "<p$styleAttr>$inner</p>"
                        }
                    }
                }

                fun tableHtml(table: Element): String {
                    val out = StringBuilder("<table>")
                    val rows = table.getElementsByTagNameNS(W_NS, "tr")
                    for (r in 0 until rows.length) {
                        out.append("<tr>")
                        val cells = (rows.item(r) as Element).getElementsByTagNameNS(W_NS, "tc")
                        for (c in 0 until cells.length) {
                            val cell = cells.item(c) as Element
                            val paragraphs = cell.getElementsByTagNameNS(W_NS, "p")
                            val text = buildString {
                                for (i in 0 until paragraphs.length) {
                                    if (isNotEmpty()) append("<br/>")
                                    append(paragraphHtml(paragraphs.item(i) as Element))
                                }
                            }
                            out.append("<td>").append(text).append("</td>")
                        }
                        out.append("</tr>")
                    }
                    return out.append("</table>").toString()
                }

                val children = documentBody.childNodes
                for (i in 0 until children.length) {
                    val node = children.item(i)
                    if (node !is Element) continue
                    when (node.localName ?: node.nodeName.substringAfter(':')) {
                        "p" -> body.append(paragraphHtml(node))
                        "tbl" -> body.append(tableHtml(node))
                    }
                }
            }
        }.onFailure { e ->
            throw if (e is BookImportException) e else BookImportException(
                "DOCX 正文解析失败：${e.localizedMessage ?: "未知错误"}",
            )
        }
        if (body.isBlank()) body.append("<p>这个 DOCX 没有可显示的正文。</p>")
        val html = File(contentDir, "hana-reader.html")
        html.writeText(readerHtml(body.toString()), Charsets.UTF_8)
        return DocxSource(html, toc, contentDir)
    }

    internal fun readerHtml(body: String, chapterTemplates: String? = null): String {
        val templates = chapterTemplates ?: """<template class="hana-chapter-template" data-spine="0" data-title="正文"><section class="chapter" id="ch0" data-spine="0" data-title="正文">$body</section></template>"""
        return """<!doctype html>
<html lang="zh-Hans"><head><meta charset="utf-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no"/>
<style>
@font-face { font-family:'HanaReader'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/noto_sans_sc.ttf') format('truetype'); font-weight:100 900; font-display:swap; }
@font-face { font-family:'HanaWenKai'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/lxgw_wenkai_lite.ttf') format('truetype'); font-weight:400; font-display:swap; }
@font-face { font-family:'HanaHuninn'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/open_huninn.ttf') format('truetype'); font-weight:400; font-display:swap; }
@font-face { font-family:'HanaSmiley'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/smiley_sans.ttf') format('truetype'); font-weight:400; font-display:swap; }
@font-face { font-family:'HanaXiaoWei'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/zcool_xiaowei.ttf') format('truetype'); font-weight:400; font-display:swap; }
@font-face { font-family:'HanaMaShanZheng'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/ma_shan_zheng.ttf') format('truetype'); font-weight:400; font-display:swap; }
@font-face { font-family:'HanaZhuqueFangsong'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/zhuque_fangsong.ttf') format('truetype'); font-weight:400; font-display:swap; }
:root { --bg:#FFFBF2; --fg:#2D2A36; --muted:#6B6476; --accent:#6F5C9E; --font-size:18px; --line:1.85; }
*{box-sizing:border-box}
html{height:100%}
html,body{margin:0;padding:0;background-color:var(--bg);background-image:radial-gradient(rgba(82,67,56,.018) .55px,transparent .55px);background-size:6px 6px;color:var(--fg)}
html.vertical, html.vertical body{height:auto;min-height:100%}
html.horizontal{height:100%;overflow:hidden}
body{font-family:'HanaReader','Noto Sans SC',sans-serif;font-size:var(--font-size);line-height:var(--line);overflow-wrap:break-word}
body.vertical{overflow-x:hidden;overflow-y:auto;height:auto;min-height:100%}
body.horizontal{overflow-x:auto;overflow-y:hidden;height:100vh !important;min-height:100vh !important;width:100vw;column-width:100vw;column-gap:0;column-fill:auto}
body.horizontal #book{display:contents}
body.horizontal::-webkit-scrollbar{display:none}
section.chapter{padding:24px 22px 60px}
body.horizontal section.chapter{break-before:column}
h1,h2,h3{line-height:1.35;margin:.9em 0 .55em} h1{font-size:1.45em}h2{font-size:1.25em}h3{font-size:1.1em}
p{margin:0 0 .85em} img{max-width:100% !important;height:auto !important;break-inside:avoid}
.txt-line{white-space:pre-wrap;tab-size:4}
.doc-list{position:relative;padding-left:1.35em;margin:.25em 0 .65em}
.doc-bullet{color:var(--accent);font-weight:700}
table{width:100%;border-collapse:collapse;margin:1em 0;font-size:.94em}
td{border:1px solid #d7d1e3;padding:7px 8px;vertical-align:top}
blockquote{margin:1em 0;padding:.4em 1em;border-left:4px solid var(--accent);background:rgba(111,92,158,.08)}
#book *{font-family:var(--reader-font,'HanaReader','Noto Sans SC',sans-serif)!important;font-size:var(--font-size)!important}
#book h1{font-size:1.55em!important}#book h2{font-size:1.35em!important}#book h3{font-size:1.2em!important}
</style></head>
<body class="vertical"><div id="book">$templates</div>
<script>
${readerScript()}
</script></body></html>"""
    }

    private fun relationships(zip: ZipFile): Map<String, Rel> {
        val entry = zip.getEntry("word/_rels/document.xml.rels") ?: return emptyMap()
        val xml = zip.getInputStream(entry).use { parseXml(it) }
        val nodes = xml.getElementsByTagName("Relationship")
        val out = mutableMapOf<String, Rel>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            out[el.getAttribute("Id")] = Rel(el.getAttribute("Target"), el.getAttribute("Type"))
        }
        return out
    }

    private fun parseXml(input: InputStream): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { setExpandEntityReferences(false) }
        }
        return factory.newDocumentBuilder().parse(input)
    }

    private fun textOf(doc: Document, localName: String): String {
        val nodes = doc.getElementsByTagNameNS("*", localName)
        return if (nodes.length > 0) nodes.item(0).textContent.trim() else ""
    }

    private fun child(parent: Element?, localName: String): Element? {
        if (parent == null) return null
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as? Element ?: continue
            if ((e.localName ?: e.nodeName.substringAfter(':')) == localName) return e
        }
        return null
    }

    private fun Element.getAttr(name: String): String {
        val value = getAttributeNS(W_NS, name)
        return value.ifBlank { getAttribute(name) }
    }

    private fun cleanText(html: String): String = html
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .trim()

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private data class Rel(val target: String, val type: String)
}
