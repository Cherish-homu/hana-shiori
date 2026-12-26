package io.github.hanashiori.reader.data

import android.graphics.BitmapFactory
import android.net.Uri
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.File
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.io.InputStream
import java.io.BufferedInputStream

const val ASSET_HOST = "https://appassets.androidplatform.net"
const val BOOK_ASSET_PATH = "/book/"
const val ASSETS_PATH = "/assets/"

private const val MAX_ENTRY = 100L * 1024 * 1024
private const val MAX_TOTAL = 1500L * 1024 * 1024

data class EpubItem(
    val id: String,
    val href: String,
    val path: String,
    val mediaType: String,
    val properties: String,
)

data class EpubSpineItem(
    val item: EpubItem,
    val properties: String,
    val index: Int,
    val alternatePaths: Set<String> = emptySet(),
) {
    fun matches(path: String) = item.path == path || path in alternatePaths
}

data class EpubTocEntry(
    val label: String,
    val spineIndex: Int,
    val href: String,
)

data class EpubPackage(
    val opfPath: String,
    val title: String,
    val author: String,
    val seriesName: String?,
    val seriesIndex: Double?,
    val rightToLeft: Boolean,
    val fixedLayout: Boolean,
    val items: Map<String, EpubItem>,
    val spine: List<EpubSpineItem>,
    val toc: List<EpubTocEntry>,
    val chapterTitles: List<String>,
    val declaredLayout: Boolean,
)

data class EpubInspection(
    val title: String,
    val author: String,
    val seriesName: String?,
    val seriesIndex: Double?,
    val coverBytes: ByteArray?,
    val pageCount: Int,
    val fixedLayout: Boolean,
    val rightToLeft: Boolean,
)

data class FixedPage(
    val spineIndex: Int,
    val path: String,
    val label: String,
    val simpleImage: File?,
    val aspect: Float,
    val viewportWidth: Int = 0,
    val viewportHeight: Int = 0,
)

data class EpubSource(
    val pkg: EpubPackage,
    val contentDir: File,
    val readerHtml: File?,
    val pages: List<FixedPage>,
)

object EpubParser {
    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("阅读准备已取消")
    }
    fun inspect(original: File, contentDir: File, fallbackTitle: String): EpubInspection {
        ensureExtracted(original, contentDir)
        val pkg = parsePackage(contentDir)
        val coverBytes = findCover(pkg, contentDir)
        val title = pkg.title.ifBlank { fallbackTitle }
        val comic = forumComic(pkg, contentDir)
        val pageCount = comic?.pages?.size ?: pkg.spine.size
        return EpubInspection(
            title = title,
            author = pkg.author,
            seriesName = pkg.seriesName,
            seriesIndex = pkg.seriesIndex,
            coverBytes = coverBytes,
            pageCount = pageCount,
            fixedLayout = pkg.fixedLayout || comic != null,
            rightToLeft = pkg.rightToLeft,
        )
    }

    fun open(original: File, contentDir: File, simple: Boolean = false): EpubSource {
        ensureExtracted(original, contentDir)
        return renderExtracted(contentDir, "${original.length()}:${original.lastModified()}", simple)
    }

    fun openStream(input: () -> InputStream, stamp: String, contentDir: File, simple: Boolean = false): EpubSource {
        ensureExtractedStream(input, stamp, contentDir)
        return renderExtracted(contentDir, stamp, simple)
    }

    private fun renderExtracted(contentDir: File, sourceStamp: String, simple: Boolean): EpubSource {
        val parsed = parsePackage(contentDir)
        val complete = parsed.spine.all { it.item.readable && File(contentDir, it.item.path).isFile }
        val pkg = if (simple || !complete) parsed.copy(fixedLayout = false) else parsed
        if (pkg.fixedLayout) {
            val pages = pkg.spine.mapIndexed { index, spine ->
                checkInterrupted()
                fixedPage(pkg, contentDir, spine, index)
            }
            return EpubSource(pkg, contentDir, null, pages)
        }
        if (!simple && complete) {
            forumComic(pkg, contentDir)?.let { return it }
            // A mixed spine already has layout instructions. Do not let an image
            // majority override an explicit reflowable chapter.
            if (!pkg.declaredLayout) imageBookPages(pkg, contentDir)?.let { pages ->
                return EpubSource(pkg.copy(fixedLayout = true), contentDir, null, pages)
            }
        }
        val stamp = "r19-flow-1:$simple:$sourceStamp"
        val generated = File(contentDir, ".hana-render-stamp")
        val cached = File(contentDir, "hana-reader.html")
        val html = if (cached.isFile && generated.isFile && generated.readText() == stamp) cached
            else buildReflowHtml(pkg, contentDir, simple).also { generated.writeText(stamp) }
        return EpubSource(pkg, contentDir, html, emptyList())
    }

    /** Scanned books often omit rendition:layout. Keep raster pages out of the
     * reflow/DOM-window/screenshot pipeline, preserving short HTML colophons. */
    private fun imageBookPages(pkg: EpubPackage, contentDir: File): List<FixedPage>? {
        val pages = mutableListOf<FixedPage>()
        var images = 0
        var viewportPages = 0
        var textAfterImage = false
        var visualPage = false
        for ((index, spine) in pkg.spine.withIndex()) {
            checkInterrupted()
            val page = fixedPage(pkg, contentDir, spine, index)
            pages += page
            val hasViewport = page.viewportWidth > 0 && page.viewportHeight > 0
            if (hasViewport) viewportPages++
            if (page.simpleImage != null) {
                if (textAfterImage) return null
                images++
                visualPage = true
            } else {
                if (spine.item.raster) return null
                val body = chapterDocument(contentDir, spine.item).body()
                // A numeric viewport can also be present on long prose chapters.
                val visual = body.selectFirst("img,svg,video,table") != null
                val text = body.text()
                if (text.length > 2000 || (visual && !hasViewport)) return null
                if (!visual && text.isNotBlank() && images > 0) textAfterImage = true
                if (visual) visualPage = true
            }
            // Stop when neither the viewport nor the 90% image rule can still succeed.
            if (viewportPages < pages.size && (pages.size - images) * 10 > pkg.spine.size) return null
        }
        return pages.takeIf { (images > 0 && images * 10 >= pages.size * 9) || (visualPage && viewportPages == pages.size) }
    }

    fun assetUrl(relativePath: String): String =
        ASSET_HOST + BOOK_ASSET_PATH + Uri.encode(relativePath.trimStart('/'), "/")

    fun ensureExtracted(epub: File, dest: File) {
        val marker = File(dest, ".hana-extracted-v4")
        val stamp = "${epub.length()}:${epub.lastModified()}"
        if (marker.isFile && dest.isDirectory && marker.readText() == stamp) return
        if (dest.exists()) dest.deleteRecursively()
        dest.mkdirs()
        var total = 0L
        try {
            ZipFile(epub).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    checkInterrupted()
                    val entry = entries.nextElement()
                    val name = entry.name
                    if (name.startsWith("__MACOSX/")) continue
                    if (entry.isDirectory) continue
                    if (entry.size > MAX_ENTRY) {
                        throw BookImportException("EPUB 内有异常大的文件，已停止导入")
                    }
                    total += entry.size.coerceAtLeast(0)
                    if (total > MAX_TOTAL) throw BookImportException("EPUB 解压后过大，已停止导入")
                    val target = File(dest, name).canonicalFile
                    if (!target.path.startsWith(dest.canonicalPath + File.separator)) {
                        throw BookImportException("EPUB 路径异常，已阻止解压")
                    }
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            checkEncryption(dest)
            marker.writeText(stamp)
        } catch (e: BookImportException) {
            dest.deleteRecursively()
            throw e
        } catch (e: Exception) {
            dest.deleteRecursively()
            throw BookImportException("EPUB 损坏或无法读取：${e.localizedMessage ?: "未知错误"}")
        }
    }

    private fun ensureExtractedStream(input: () -> InputStream, stamp: String, dest: File) {
        val marker = File(dest, ".hana-extracted-v4")
        if (marker.isFile && marker.readText() == stamp) return
        if (dest.exists()) dest.deleteRecursively()
        dest.mkdirs()
        var total = 0L
        try {
            ZipInputStream(BufferedInputStream(input())).use { zip ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    checkInterrupted()
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory || entry.name.startsWith("__MACOSX/")) continue
                    if (entry.size > MAX_ENTRY) throw BookImportException("EPUB 内有异常大的文件")
                    val target = File(dest, entry.name).canonicalFile
                    if (!target.path.startsWith(dest.canonicalPath + File.separator)) throw BookImportException("EPUB 路径异常")
                    target.parentFile?.mkdirs()
                    var size = 0L
                    target.outputStream().use { out ->
                        while (true) {
                            checkInterrupted()
                            val count = zip.read(buffer)
                            if (count < 0) break
                            size += count;total += count
                            if (size > MAX_ENTRY || total > MAX_TOTAL) throw BookImportException("EPUB 解压后过大")
                            out.write(buffer, 0, count)
                        }
                    }
                }
            }
            checkEncryption(dest)
            marker.writeText(stamp)
        } catch (e: Exception) {
            dest.deleteRecursively()
            if (e is BookImportException) throw e
            throw BookImportException("原书无法读取，请检查文件及访问授权")
        }
    }

    private fun checkEncryption(dest: File) {
        val enc = File(dest, "META-INF/encryption.xml")
        if (!enc.isFile) return
        val encrypted = parseXml(enc).select("EncryptedData")
        if (encrypted.isEmpty()) return
        var nonFont = false
        encrypted.forEach { data ->
            val algorithm = data.selectFirst("EncryptionMethod")?.attr("Algorithm").orEmpty()
            val uri = data.selectFirst("CipherReference")?.attr("URI").orEmpty()
            val lower = uri.lowercase()
            val fontOnly = algorithm.contains("embedding", ignoreCase = true) ||
                algorithm.contains("adobe:pdf:enc", ignoreCase = true) ||
                lower.endsWith(".otf") || lower.endsWith(".ttf") ||
                lower.endsWith(".woff") || lower.endsWith(".woff2")
            if (!fontOnly) nonFont = true
        }
        if (nonFont) throw BookImportException("该 EPUB 含加密正文，可能是受保护文件")
    }

    private fun parseXml(file: File): Document = Jsoup.parse(file, null, "", Parser.xmlParser()).also { doc ->
        // Prefixes such as opf:, ns0: or ncx: are arbitrary aliases. Select by
        // local tag name while preserving attributes and metadata values.
        doc.allElements.forEach { element ->
            if (':' in element.tagName()) element.tagName(element.tagName().substringAfter(':'))
        }
    }

    fun parsePackage(contentDir: File): EpubPackage {
        val containerFile = File(contentDir, "META-INF/container.xml")
        if (!containerFile.isFile) throw BookImportException("不是有效的 EPUB：缺少 container.xml")
        val container = parseXml(containerFile)
        val opfPath = container.select("rootfile").firstOrNull()
            ?.attr("full-path")
            ?.takeIf { it.isNotBlank() }
            ?: throw BookImportException("不是有效的 EPUB：缺少 OPF")
        val opfFile = File(contentDir, opfPath)
        if (!opfFile.isFile) throw BookImportException("EPUB 的 OPF 文件缺失")
        val opf = parseXml(opfFile)
        val opfDir = opfPath.substringBeforeLast('/', "")
        val items = linkedMapOf<String, EpubItem>()
        val fallbacks = mutableMapOf<String, String>()
        opf.select("manifest > item, manifest item").forEach { element ->
            val id = element.attr("id")
            val href = element.attr("href")
            if (id.isBlank() || href.isBlank()) return@forEach
            val path = resolvePath(opfDir, href.substringBefore('#').substringBefore('?'))
            val mediaType = element.attr("media-type")
            if (element.hasAttr("fallback")) fallbacks[id] = element.attr("fallback").trim()
            items[id] = EpubItem(
                id = id,
                href = href,
                path = path,
                mediaType = mediaType,
                properties = element.attr("properties"),
            )
        }
        val spineElement = opf.selectFirst("spine") ?: throw BookImportException("EPUB 缺少 spine")
        val spine = mutableListOf<EpubSpineItem>()
        spineElement.select("itemref").forEach { ref ->
            val id = ref.attr("idref")
            // Keep the original spine ordinal even when the preferred resource is missing.
            val seen = mutableSetOf<String>()
            val paths = mutableSetOf<String>()
            var candidate = id
            var selected: EpubItem? = null
            while (seen.add(candidate)) {
                val item = items[candidate] ?: break
                paths.add(item.path)
                if (item.readable && File(contentDir, item.path).isFile) {
                    selected = item
                    break
                }
                candidate = fallbacks[candidate] ?: break
            }
            val chosen = selected ?: items[id] ?: EpubItem(id, "", "", "", "")
            paths.remove(chosen.path)
            spine += EpubSpineItem(chosen, ref.attr("properties"), spine.size, paths)
        }
        if (spine.none { it.item.path.isNotBlank() }) throw BookImportException("EPUB 的页序为空")
        val metadata = opf.selectFirst("metadata")
        val title = text(metadata, "dc:title").ifBlank {
            text(metadata, "title").ifBlank { File(opfPath).parentFile?.name.orEmpty() }
        }
        val author = text(metadata, "dc:creator").ifBlank { text(metadata, "creator") }
        var seriesName: String? = null
        var seriesIndex: Double? = null
        metadata?.select("meta")?.forEach { meta ->
            when (meta.attr("name").lowercase()) {
                "calibre:series" -> seriesName = meta.attr("content").takeIf { it.isNotBlank() }
                "calibre:series_index" -> seriesIndex = meta.attr("content").toDoubleOrNull()
            }
            if (meta.attr("property") == "belongs-to-collection" && meta.text().isNotBlank()) {
                seriesName = seriesName ?: meta.text()
            }
            if (meta.attr("property") == "group-position") {
                seriesIndex = seriesIndex ?: meta.text().toDoubleOrNull()
            }
        }
        val layoutValue = metadata?.select("meta[property='rendition:layout']")?.firstOrNull()?.text()
            ?.lowercase()
        val appleFixed = metadata?.select("meta[name=fixed-layout]").orEmpty()
            .any { it.attr("content").equals("true", ignoreCase = true) }
        val fixed = uniformlyFixed(
            when (layoutValue?.trim()) {
                "pre-paginated" -> true
                "reflowable" -> false
                else -> appleFixed
            },
            spine.map { it.properties },
        )
        val rtl = spineElement.attr("page-progression-direction").equals("rtl", ignoreCase = true) ||
            opf.select("meta[property='rendition:page-progression-direction']").firstOrNull()
                ?.text()?.equals("rtl", ignoreCase = true) == true
        val toc = readToc(spineElement.attr("toc"), items, spine, contentDir)
        val titles = MutableList(spine.size) { index ->
            if (fixed) "第 ${index + 1} 页" else "第 ${index + 1} 章"
        }
        toc.distinctBy { it.spineIndex }.forEach { entry ->
            if (entry.spineIndex in titles.indices && entry.label.isNotBlank()) {
                titles[entry.spineIndex] = entry.label
            }
        }
        return EpubPackage(
            opfPath = opfPath,
            title = title,
            author = author,
            seriesName = seriesName,
            seriesIndex = seriesIndex,
            rightToLeft = rtl,
            fixedLayout = fixed,
            items = items,
            spine = spine,
            toc = toc,
            chapterTitles = titles,
            declaredLayout = layoutValue?.trim() in setOf("pre-paginated", "reflowable") || appleFixed ||
                spine.any { ref -> ref.properties.lowercase().split(Regex("""\s+""")).any {
                    it == "rendition:layout-reflowable" || it == "rendition:layout-pre-paginated"
                } },
        )
    }

    private inline fun <T> Document.use(block: (Document) -> T): T = block(this)

    private fun text(metadata: Element?, tag: String): String {
        val direct = metadata?.getElementsByTag(tag)?.firstOrNull()?.text()
        if (!direct.isNullOrBlank()) return direct.trim()
        val suffix = metadata?.getElementsByTag(tag.substringAfter(':'))?.firstOrNull()?.text()
        return suffix?.trim().orEmpty()
    }

    private fun Element.hasToken(name: String, token: String) =
        attr(name).split(Regex("""\s+""")).any { it.equals(token, ignoreCase = true) }

    private fun readToc(
        ncxId: String,
        items: Map<String, EpubItem>,
        spine: List<EpubSpineItem>,
        contentDir: File,
    ): List<EpubTocEntry> {
        val out = mutableListOf<EpubTocEntry>()
        val nav = items.values.firstOrNull {
            it.properties.split(' ', '\t').contains("nav")
        }
        if (nav != null) {
            val navFile = File(contentDir, nav.path)
            if (navFile.isFile) {
                runCatching {
                    val doc = Jsoup.parse(navFile, null, "")
                    val menus = doc.select("nav")
                    val navElement = menus.firstOrNull {
                        it.hasToken("epub:type", "toc") || it.hasToken("type", "toc") || it.hasToken("role", "doc-toc")
                    } ?: menus.firstOrNull {
                        it.attr("epub:type").isBlank() && it.attr("type").isBlank() &&
                            it.attr("role") in setOf("", "navigation")
                    }
                    navElement?.select("a[href]")?.forEach { a ->
                        val href = a.attr("href").trim()
                        addToc(out, a.text(), href, nav.path, spine)
                    }
                }
            }
        }
        if (out.isEmpty()) {
            val candidates = listOfNotNull(items[ncxId]) + items.values.filter {
                it.mediaType == "application/x-dtbncx+xml" ||
                    it.href.substringBefore('?').endsWith(".ncx", ignoreCase = true)
            }
            for (ncx in candidates.distinctBy { it.path }) {
                if (out.isNotEmpty()) break
                val ncxFile = File(contentDir, ncx.path)
                if (ncxFile.isFile) {
                    runCatching {
                        val doc = parseXml(ncxFile)
                        val points = doc.getElementsByTag("navPoint").toList().ifEmpty {
                            doc.getElementsByTag("ncx:navPoint").toList()
                        }
                        points.forEach { point ->
                            val label = point.allElements.firstOrNull {
                                it.tagName().substringAfter(':') == "navLabel"
                            }?.text().orEmpty()
                            val src = point.allElements.firstOrNull {
                                it.tagName().substringAfter(':') == "content"
                            }?.attr("src").orEmpty()
                            if (src.isNotBlank()) {
                                addToc(out, label, src, ncx.path, spine)
                            }
                        }
                    }
                }
            }
        }
        return out.distinctBy {
            Triple(it.spineIndex, Uri.decode(it.href.substringAfter('#', "")), it.label)
        }
    }

    private fun addToc(
        out: MutableList<EpubTocEntry>,
        rawLabel: String,
        href: String,
        sourcePath: String,
        spine: List<EpubSpineItem>,
    ) {
        if (href.isBlank() || Uri.parse(href).scheme != null || href.startsWith("//")) return
        val relative = href.substringBefore('#').substringBefore('?')
        val path = if (relative.isBlank()) sourcePath else resolvePath(sourcePath.substringBeforeLast('/', ""), relative)
        val index = spine.indexOfFirst { it.matches(path) }
        if (index >= 0) {
            val label = repairMojibake(rawLabel).ifBlank { "第 ${index + 1} 章" }
            out += EpubTocEntry(label, index, href)
        }
    }

    private fun repairMojibake(value: String): String {
        if (value.isBlank()) return value
        // Some producers double-encode UTF-8 as GBK. Only repair when it yields plausible CJK text.
        val suspicious = value.any { it in '\u00c0'..'\u00ff' || it in '\u0080'..'\u009f' || it in '\u0100'..'\u024f' }
        if (!suspicious) return value.trim()
        val repaired = runCatching {
            String(value.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
        }.getOrNull()
        return if (repaired != null && repaired.none { it == '\uFFFD' } && repaired.any { it in '\u4e00'..'\u9fff' }) {
            repaired.trim()
        } else value.trim()
    }

    private val rasterTypes = setOf("image/png", "image/jpeg", "image/gif", "image/webp", "image/avif", "image/bmp")
    private val rasterExtensions = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "bmp")
    private val documentTypes = setOf("application/xhtml+xml", "text/html", "image/svg+xml", "application/x-dtbook+xml")
    private val documentExtensions = setOf("xhtml", "html", "htm", "xht", "svg", "xml")

    private val EpubItem.raster: Boolean
        get() = mediaType.lowercase() in rasterTypes || path.substringAfterLast('.', "").lowercase() in rasterExtensions

    private val EpubItem.readable: Boolean
        get() = raster || mediaType.lowercase() in documentTypes || path.substringAfterLast('.', "").lowercase() in documentExtensions

    private fun chapterDocument(dir: File, item: EpubItem): Document {
        val file = File(dir, item.path)
        if (!file.isFile || !item.readable) {
            return Document.createShell("").apply {
                body().appendElement("p").text(if (!file.isFile) "本节文件缺失，可继续阅读下一节。" else "本节格式暂不支持，可继续阅读下一节。")
            }
        }
        if (item.raster) {
            return Document.createShell("").apply {
                body().appendElement("img").attr("src", Uri.encode(file.name))
            }
        }
        val doc = Jsoup.parse(file, null, "")
        // XML namespace prefixes are aliases, not part of XHTML tag names.
        val root = doc.body().children().firstOrNull { it.tagName().endsWith(":html") } ?: return doc
        val prefix = root.tagName().substringBefore(':') + ":"
        if (root.attr("xmlns:" + prefix.dropLast(1)) != "http://www.w3.org/1999/xhtml") return doc
        root.allElements.filter { it.tagName().startsWith(prefix) }.forEach { it.tagName(it.tagName().removePrefix(prefix)) }
        return Jsoup.parse(root.outerHtml())
    }

    private fun fixedPage(
        pkg: EpubPackage,
        contentDir: File,
        spine: EpubSpineItem,
        index: Int,
    ): FixedPage {
        var simpleImage: File? = null
        var aspect = 2f / 3f
        var viewportWidth = 0
        var viewportHeight = 0
        runCatching {
            val doc = chapterDocument(contentDir, spine.item)
            val viewport = doc.selectFirst("meta[name=viewport]")?.attr("content").orEmpty()
            Regex("(?i)width[ ]*=[ ]*([0-9]+)").find(viewport)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?.let { viewportWidth = it }
            Regex("(?i)height[ ]*=[ ]*([0-9]+)").find(viewport)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?.let { viewportHeight = it }
            val body = doc.body() ?: return@runCatching
            val dimensions = ImageDimensions()
            var imageFile: File? = null
            // Share the conservative SVG checks with reflow normalization: do
            // not discard crops, overlays or vector content in fixed books.
            if (body.select("a[href]").isEmpty() && normalizeSingleImagePage(body, spine.item.path.substringBeforeLast('/', ""), contentDir, dimensions)) {
                val src = body.selectFirst("img.hana-page-image")?.attr("src") ?: return@runCatching
                imageFile = File(contentDir, resolvePath(spine.item.path.substringBeforeLast('/', ""), src.substringBefore('?').substringBefore('#')))
            }
            val image = imageFile
            if (image != null && image.isFile) {
                simpleImage = image
                val bounds = dimensions[image]
                if (bounds.width > 0 && bounds.height > 0) {
                    aspect = bounds.width.toFloat() / bounds.height
                }
            }
        }
        val label = pkg.chapterTitles.getOrElse(index) { "第 ${index + 1} 页" }
        return FixedPage(index, spine.item.path, label, simpleImage, aspect, viewportWidth, viewportHeight)
    }

    private fun findCover(pkg: EpubPackage, contentDir: File): ByteArray? {
        val opf = runCatching { parseXml(File(contentDir, pkg.opfPath)) }.getOrNull()
        val metaCover = opf?.selectFirst("meta[name=cover]")?.attr("content")
        val candidates = mutableListOf<EpubItem>()
        metaCover?.let { pkg.items[it]?.let(candidates::add) }
        pkg.items.values.filter { it.properties.split(' ', '\t').contains("cover-image") }
            .forEach(candidates::add)
        pkg.items.values.filter {
            it.mediaType.startsWith("image/") && it.path.substringBeforeLast('.').endsWith("cover", true)
        }.forEach(candidates::add)
        pkg.items.values.filter { it.mediaType.startsWith("image/") }.forEach(candidates::add)
        candidates.distinctBy { it.path }.forEach { item ->
            val file = File(contentDir, item.path)
            if (!file.isFile) return@forEach
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@forEach
            val size = CoverFactory.sizeOf(bytes)
            if (size != null && size.first >= 240 && size.second >= 240) {
                return bytes
            }
        }
        return null
    }

    private fun buildReflowHtml(pkg: EpubPackage, contentDir: File, simple: Boolean): File {
        val scopedStyles = StringBuilder()
        val sections = StringBuilder()
        val seenStyles = mutableSetOf<String>()
        val dimensions = ImageDimensions()
        val rewrittenStyles = mutableMapOf<String, String>()
        val noteDocuments = mutableMapOf<String, Document>()
        pkg.spine.forEachIndexed { index, spine ->
            checkInterrupted()
            val doc = try {
                chapterDocument(contentDir, spine.item)
            } catch (_: java.io.IOException) {
                checkInterrupted()
                Document.createShell("").apply { body().appendElement("p").text("本节无法读取，可继续阅读下一节。") }
            }
            if (simple) {
                doc.select("link[rel~=(?i)stylesheet], style").filterNot { it.closest("svg") != null }.forEach { it.remove() }
                doc.select("[style], [width], [height]").forEach { node ->
                    if (node.closest("svg, math") == null) node.removeAttr("style").removeAttr("width").removeAttr("height")
                }
            }
            doc.select("link[rel~=(?i)stylesheet][href]").forEach { link ->
                val href = link.attr("href")
                if (!href.startsWith("data:") && !href.startsWith("http")) {
                    val path = resolvePath(spine.item.path.substringBeforeLast('/', ""), href)
                    val cssFile = File(contentDir, path)
                    val key = "$index|$path"
                    if (cssFile.isFile && seenStyles.add(key)) {
                        val css = rewrittenStyles.getOrPut(path) {
                            rewriteCssUrls(cssFile.readText(Charsets.UTF_8), path.substringBeforeLast('/', ""))
                        }
                        scopedStyles.append(scopeCss(css, index))
                    }
                }
            }
            doc.select("style").filterNot { it.closest("svg") != null }.forEach { style ->
                val css = rewriteCssUrls(style.data(), spine.item.path.substringBeforeLast('/', ""))
                if (css.isNotBlank()) scopedStyles.append(scopeCss(css, index))
            }
            val body = doc.body()
            body.select("script,iframe,embed,noscript").remove()
            body.select("object").forEach { obj ->
                if (obj.attr("type").startsWith("image/") && obj.hasAttr("data") && obj.selectFirst("img") == null &&
                    File(contentDir, resolvePath(spine.item.path.substringBeforeLast('/', ""), obj.attr("data"))).isFile) {
                    obj.replaceWith(Element("img").attr("src", obj.attr("data")).attr("alt", obj.text()))
                } else obj.unwrap()
            }
            body.allElements.forEach { element ->
                element.attributes().asList().forEach { attr ->
                    if (attr.key.startsWith("on", ignoreCase = true)) element.removeAttr(attr.key)
                }
            }
            val baseDir = spine.item.path.substringBeforeLast('/', "")
            val anchors = if (body.select("svg, img").size != 1) emptyList() else
                body.select("[id], a[name]").flatMap { listOf(it.id(), it.attr("name")) }.filter { it.isNotEmpty() }.distinct()
            val imageOnlyPage = normalizeSingleImagePage(body, baseDir, contentDir, dimensions)
            if (imageOnlyPage) {
                // Calibre EPUBs commonly wrap a full-page SVG in a plain div.
                // In WebView's multicolumn layout that wrapper can collapse to
                // zero height and push the image out of the first page. The
                // normalizer has already proved this is one uncropped raster,
                // so keep the image and drop only its non-semantic wrappers.
                val pageImage = body.selectFirst("img.hana-page-image")
                if (pageImage != null) {
                    val imageLink = pageImage.closest("a[href]")?.clone()?.empty()
                    pageImage.remove()
                    body.empty()
                    // Preserve fragment targets that lived on removed SVG and div wrappers.
                    val aliases = anchors.filterNot { it == pageImage.id() || it == imageLink?.id() || it == body.id() }
                    for (id in aliases) {
                        if (pageImage.id().isEmpty()) pageImage.attr("id", id)
                        else body.appendElement("span").attr("id", id).attr("style", "position:absolute;width:0;height:0")
                    }
                    if (imageLink != null) body.appendChild(imageLink.appendChild(pageImage))
                    else body.appendChild(pageImage)
                }
            }
            body.select("a[href]").forEach { a ->
                val href = a.attr("href").trim()
                val uri = Uri.parse(href)
                if (uri.scheme == null && !href.startsWith("//")) {
                    val pathPart = href.substringBefore('#').substringBefore('?')
                    val path = if (pathPart.isBlank()) spine.item.path else resolvePath(baseDir, pathPart)
                    val target = pkg.spine.indexOfFirst { it.matches(path) }
                    val fragment = Uri.decode(href.substringAfter('#', ""))
                    if (target >= 0) {
                        a.attr("data-hana-spine", target.toString()).attr("data-hana-fragment", fragment)
                        a.attr("href", "#hana-link-$target-${Uri.encode(fragment)}")
                    } else {
                        val noteFile = File(contentDir, path).canonicalFile
                        if (noteFile.path.startsWith(contentDir.canonicalPath + File.separator) && noteFile.isFile &&
                            noteFile.extension.lowercase() in setOf("html", "xhtml", "htm")) {
                            val note = noteDocuments.getOrPut(path) { Jsoup.parse(noteFile, null, "").also { it.select("script,style,iframe").remove() } }
                            val targetNote = if (fragment.isBlank()) note.body() else note.getElementById(fragment)
                                ?: note.select("[name]").firstOrNull { it.attr("name") == fragment }
                            targetNote?.text()?.takeIf { it.isNotBlank() }?.let { a.attr("data-hana-note", it.take(20000)) }
                        }
                        if (!a.hasAttr("data-hana-note")) a.attr("data-hana-missing", "true")
                    }
                }
            }
            rewriteResources(body, baseDir, contentDir, dimensions)
            val title = pkg.chapterTitles.getOrElse(index) { "" }
            val section = Element("section")
                .addClass("chapter")
                .attr("id", "ch$index")
                .attr("data-spine", index.toString())
                .attr("data-title", title)
            if (imageOnlyPage) section.addClass("hana-page-only")
            for (attr in listOf("lang", "dir")) {
                val value = body.attr(attr).ifBlank { doc.selectFirst("html")?.attr(attr).orEmpty() }
                if (value.isNotBlank()) section.attr(attr, value)
            }
            if (body.hasAttr("id")) section.attr("data-hana-body-id", body.id())
            section.appendChildren(body.childNodes().toList())
            val template = Element("template")
                .addClass("hana-chapter-template")
                .attr("data-spine", index.toString())
                .attr("data-title", title)
            template.appendChild(section)
            sections.append('\n').append(template.outerHtml())
        }
        val html = """<!doctype html>
<html lang="zh-Hans">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no"/>
<style>
@font-face { font-family:'HanaReader'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/noto_sans_sc.ttf') format('truetype'); font-weight:100 900; font-style:normal; font-display:swap; }
@font-face { font-family:'HanaWenKai'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/lxgw_wenkai_lite.ttf') format('truetype'); font-weight:400; font-style:normal; font-display:swap; }
@font-face { font-family:'HanaHuninn'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/open_huninn.ttf') format('truetype'); font-weight:400; font-style:normal; font-display:swap; }
@font-face { font-family:'HanaSmiley'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/smiley_sans.ttf') format('truetype'); font-weight:400; font-style:normal; font-display:swap; }
@font-face { font-family:'HanaXiaoWei'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/zcool_xiaowei.ttf') format('truetype'); font-weight:400; font-style:normal; font-display:swap; }
@font-face { font-family:'HanaMaShanZheng'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/ma_shan_zheng.ttf') format('truetype'); font-weight:400; font-style:normal; font-display:swap; }
@font-face { font-family:'HanaZhuqueFangsong'; src:url('$ASSET_HOST${ASSETS_PATH}fonts/zhuque_fangsong.ttf') format('truetype'); font-weight:400; font-style:normal; font-display:swap; }
:root { --bg:#FFFBF2; --fg:#2D2A36; --muted:#6B6476; --accent:#6F5C9E; --font-size:18px; --line:1.85; }
* { box-sizing:border-box; }
html { -webkit-text-size-adjust:100%; height:100%; }
html, body { margin:0; padding:0; background-color:var(--bg); background-image:radial-gradient(rgba(82,67,56,.018) .55px,transparent .55px); background-size:6px 6px; color:var(--fg); }
html.vertical, html.vertical body { height:auto; min-height:100%; }
html.horizontal { height:100%; overflow:hidden; }
body { font-family:'HanaReader','Noto Sans SC',sans-serif; font-size:var(--font-size); line-height:var(--line); overflow-wrap:break-word; }
body.vertical { overflow-x:hidden; overflow-y:auto; height:auto; min-height:100%; }
/* Keep the WebView's programmatic position restores instant. Explicit reading
   gestures request their own smooth motion in turnPage(), while curl mode is
   animated by the native page-curl layer. */
body.horizontal { display:block !important; overflow-x:auto; overflow-y:hidden; height:100vh !important; min-height:100vh !important; width:100vw; column-width:100vw; column-gap:0; column-fill:auto; }
body.horizontal #book { display:contents; }
body.horizontal::-webkit-scrollbar { display:none; }
body.horizontal section.chapter { break-before:column; padding:26px 26px 60px; }
body.horizontal #book section.chapter:first-of-type { break-before:auto !important; }
body.vertical section.chapter { padding:24px 22px 26px; }
section.chapter:after { content:''; display:block; height:12px; }
img, svg, video { max-width:100%; height:auto; }
img { break-inside:avoid; page-break-inside:avoid; }
img.hana-page-image { display:block; width:auto !important; height:auto !important; object-fit:contain; margin:0 auto; }
body.horizontal section.hana-page-only { display:flex !important; align-items:center; justify-content:center; width:var(--hana-viewport-width) !important; height:var(--hana-viewport-height) !important; min-height:var(--hana-viewport-height) !important; padding:0 !important; overflow:hidden; break-before:column !important; break-inside:avoid !important; break-after:column !important; }
body.horizontal #book section.hana-page-only img.hana-page-image { max-width:var(--hana-viewport-width) !important; max-height:var(--hana-viewport-height) !important; }
body.horizontal #book img:not(.hana-page-image) { width:var(--hana-image-width,auto) !important; height:auto !important; max-width:100% !important; max-height:calc(var(--hana-viewport-height) - 90px) !important; object-fit:contain; }
body.horizontal img.hana-illustration { display:block; margin-left:auto; margin-right:auto; }
body.vertical #book section.hana-page-only img.hana-page-image { max-width:100% !important; }
a { color:var(--accent); }
p { margin:0 0 .9em; }
h1,h2,h3,h4 { line-height:1.35; color:var(--fg); }
table { max-width:100%; border-collapse:collapse; }
td,th { border:1px solid #d7d1e3; padding:6px 8px; }
blockquote { margin:1em 0; padding:.4em 1em; border-left:4px solid var(--accent); background:rgba(111,92,158,.08); }
.hana-missing { color:var(--muted); font-size:.9em; }
@media (min-width:800px) { body.vertical section.chapter { max-width:760px; margin:0 auto; padding-left:8px; padding-right:8px; } }
</style>
<style id="book-styles">$scopedStyles</style>
<style id="hana-overrides">body.vertical img, body.vertical svg { max-width:100% !important; height:auto !important; } body.vertical table { max-width:100% !important; } #book * { font-family:var(--reader-font,'HanaReader','Noto Sans SC',sans-serif) !important; font-size:var(--font-size) !important; color:inherit !important; } #book h1 { font-size:1.55em !important; } #book h2 { font-size:1.35em !important; } #book h3 { font-size:1.2em !important; } #book h4,#book h5,#book h6 { font-size:1.1em !important; }</style>
</head>
<body class="vertical">
<div id="book">$sections</div>
<script>
${ILLUSTRATION_FLOW}
${readerScript()}
</script>
</body></html>"""
        val target = File(contentDir, "hana-reader.html")
        target.writeText(html, Charsets.UTF_8)
        return target
    }

    /**
     * Some otherwise-reflowable manga EPUBs wrap a raster page in an SVG whose
     * preserveAspectRatio is "none". That stretches the page to the column box.
     * Promote only a lone, full-viewport SVG image to a normal img so the browser
     * can keep the image's intrinsic ratio. SVGs with text, vectors, overlays,
     * crops, or a different viewBox are left intact.
     */
    private fun normalizeSingleImagePage(
        body: Element, baseDir: String, contentDir: File, dimensions: ImageDimensions,
    ): Boolean {
        if (body.selectFirst("img, svg") == null) return false
        val metadata = "svg title, svg desc, svg metadata, title"
        val textRoot = if (body.selectFirst(metadata) == null) body
            else body.clone().also { it.select(metadata).remove() }
        if (textRoot.text().isNotBlank()) return false

        val svgs = body.select("svg")
        val existingImages = body.select("img")
        if (svgs.isEmpty() && existingImages.size == 1) {
            val img = existingImages.first() ?: return false
            val src = img.attr("src").substringBefore('?').substringBefore('#')
            if (!isImageAspectCompatible(src, baseDir, contentDir, dimensions, null)) return false
            img.addClass("hana-page-image")
            return true
        }
        if (svgs.size != 1 || existingImages.isNotEmpty()) return false

        val svg = svgs.first() ?: return false
        val svgImages = svg.select("image")
        if (svgImages.size != 1) return false
        val complexTags = setOf("text", "foreignobject", "path", "rect", "circle", "ellipse", "line", "polygon", "polyline", "use", "g", "filter", "mask", "clippath", "lineargradient", "radialgradient")
        if (svg.allElements.any { it !== svg && it.tagName().substringAfter(':').lowercase() in complexTags }) return false

        val image = svgImages.first() ?: return false
        val href = image.attr("xlink:href").ifBlank { image.attr("href") }
            .substringBefore('?').substringBefore('#')
        if (href.isBlank()) return false

        val viewBox = svg.attr("viewBox").trim().split(Regex("[,\\s]+"))
        val viewWidth = viewBox.getOrNull(2)?.toFloatOrNull() ?: return false
        val viewHeight = viewBox.getOrNull(3)?.toFloatOrNull() ?: return false
        if (viewWidth <= 0f || viewHeight <= 0f) return false
        val x = image.attr("x").toFloatOrNull() ?: 0f
        val y = image.attr("y").toFloatOrNull() ?: 0f
        val imageWidth = image.attr("width").removeSuffix("px").toFloatOrNull() ?: return false
        val imageHeight = image.attr("height").removeSuffix("px").toFloatOrNull() ?: return false
        if (kotlin.math.abs(x) > 0.5f || kotlin.math.abs(y) > 0.5f ||
            kotlin.math.abs(imageWidth - viewWidth) > 0.5f || kotlin.math.abs(imageHeight - viewHeight) > 0.5f
        ) return false
        if (!isImageAspectCompatible(href, baseDir, contentDir, dimensions, viewWidth / viewHeight)) return false

        val replacement = Element("img")
            .attr("src", image.attr("xlink:href").ifBlank { image.attr("href") })
            .attr("alt", svg.attr("aria-label"))
            .addClass("hana-page-image")
        svg.replaceWith(replacement)
        return true
    }

    // One render pass only. Keep dimensions, never decoded pixel buffers.
    private class ImageDimensions {
        private val cache = mutableMapOf<File, android.util.Size>()

        operator fun get(file: File): android.util.Size = cache.getOrPut(file) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, options)
            android.util.Size(options.outWidth, options.outHeight)
        }
    }

    private fun isImageAspectCompatible(
        href: String,
        baseDir: String,
        contentDir: File,
        dimensions: ImageDimensions,
        expectedAspect: Float?,
    ): Boolean {
        if (href.isBlank() || href.startsWith("data:") || href.startsWith("http://") || href.startsWith("https://")) return false
        val path = resolvePath(baseDir, href)
        val file = File(contentDir, path)
        if (!file.isFile) return false
        val bounds = dimensions[file]
        if (bounds.width <= 0 || bounds.height <= 0) return false
        val actualAspect = bounds.width.toFloat() / bounds.height
        return expectedAspect == null || kotlin.math.abs(actualAspect - expectedAspect) / expectedAspect < 0.015f
    }

    private fun rewriteResources(root: Element, baseDir: String, contentDir: File, dimensions: ImageDimensions) {
        root.select("img[src]").forEach { img ->
            val src = img.attr("src")
            if (src.isBlank() || src.startsWith("data:")) return@forEach
            val path = resolvePath(baseDir, src.substringBefore('?').substringBefore('#'))
            val imageFile = File(contentDir, path)
            if (imageFile.isFile) {
                val bounds = dimensions[imageFile]
                if (bounds.width > 0 && bounds.height > 0) {
                    img.attr("data-hana-src", assetUrl(path))
                    if (bounds.width >= 2048 && imageFile.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")) {
                        img.attr("data-hana-preview", ASSET_HOST + PREVIEW_PATH)
                    }
                    // Preserve the real intrinsic dimensions even under an
                    // author's width:auto CSS. A 1px GIF collapses cover pages.
                    val placeholder = "data:image/svg+xml," + Uri.encode(
                        "<svg xmlns='http://www.w3.org/2000/svg' width='${bounds.width}' height='${bounds.height}'/>",
                    )
                    img.attr("data-hana-placeholder", placeholder)
                    img.attr("src", placeholder)
                    img.attr("width", bounds.width.toString())
                    img.attr("height", bounds.height.toString())
                    img.attr("loading", "lazy")
                    img.attr("decoding", "async")
                    if (bounds.width > 240 && bounds.height > 240) img.addClass("hana-illustration")
                    img.attr("style", (img.attr("style").trimEnd(';') + ";aspect-ratio:${bounds.width}/${bounds.height};--hana-image-width:${bounds.width}px;").trimStart(';'))
                } else {
                    img.attr("src", assetUrl(path))
                    img.attr("loading", "lazy")
                    img.attr("decoding", "async")
                }
            }
        }
        root.select("image").forEach { image ->
            val href = image.attr("xlink:href").ifBlank { image.attr("href") }
            if (href.isNotBlank()) {
                val path = resolvePath(baseDir, href)
                if (File(contentDir, path).isFile) {
                    image.attr("xlink:href", assetUrl(path))
                    image.attr("href", assetUrl(path))
                }
            }
        }
        root.select("video[src],audio[src],source[src]").forEach { media ->
            val src = media.attr("src")
            val path = resolvePath(baseDir, src)
            if (File(contentDir, path).isFile) media.attr("src", assetUrl(path))
        }
        root.select("img[srcset]").forEach { img ->
            val srcset = img.attr("srcset")
            if (srcset.isNotBlank()) img.removeAttr("srcset")
        }
    }

    private fun scopeCss(css: String, index: Int): String {
        val cleaned = css
            .replace(Regex("(?is)@charset[^;]*;"), "")
            .replace(Regex("(?is)@import[^;]*;"), "")
        return "@scope (#ch$index) {\n$cleaned\n}\n"
    }

    private fun rewriteCssUrls(css: String, baseDir: String): String =
        Regex("""url\(\s*['"]?([^'")]+)['"]?\s*\)""").replace(css) { match ->
            val value = match.groupValues[1].trim()
            if (value.startsWith("data:") || value.startsWith("http") || value.startsWith("#")) {
                match.value
            } else {
                val path = resolvePath(baseDir, value.substringBefore('?').substringBefore('#'))
                "url('${assetUrl(path)}')"
            }
        }

    fun resolvePath(baseDir: String, href: String): String {
        val decoded = runCatching { Uri.decode(href) }
            .getOrElse { href }
            .replace('\\', '/')
        val combined = if (baseDir.isBlank() || decoded.startsWith("/")) decoded else "$baseDir/$decoded"
        val parts = mutableListOf<String>()
        combined.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += part
            }
        }
        return parts.joinToString("/")
    }

    private fun escapeAttr(value: String): String = value
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
