package io.github.hanashiori.reader

import android.content.Context
import io.github.hanashiori.reader.data.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun recognitionChecks(context: Context) {
    val failed = mutableListOf<String>()
    checkReaderPreviews(context)
    val root = File(context.cacheDir, "recognition").apply { mkdirs() }
    val chapter = "<html><body><p id='a'>First</p><p id='b'>Second</p></body></html>"
    fun test(id: String, nav: String = "", page: String = chapter, extra: String = "",
             spine: String = "", attrs: String = "", navInSpine: Boolean = false,
             ncx: String = "", version: String = "3.0", metadata: String = "", checkBook: (EpubSource) -> Boolean) {
        val zip = File(root, "$id.epub")
        ZipOutputStream(zip.outputStream()).use { z ->
            fun put(name: String, data: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(data.toByteArray())
                z.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put("META-INF/container.xml", "<container><rootfiles><rootfile full-path='OPS/book.opf'/></rootfiles></container>")
            val refs = if (navInSpine) "<itemref idref='n'/>" else ""
            val navItem = if (nav.isNotEmpty()) "<item id='n' href='nav.xhtml' media-type='application/xhtml+xml' properties='nav'/>" else ""
            put("OPS/book.opf", """<package version="$version"><metadata><title>Fixture</title>$metadata</metadata>
                <manifest><item id="c" href="ch.xhtml" media-type="application/xhtml+xml"/>$navItem$extra</manifest>
                <spine $attrs>$refs<itemref idref="c"/>$spine</spine></package>""")
            put("OPS/ch.xhtml", page)
            if (extra.contains("plate.xhtml")) {
                put("OPS/plate.xhtml", "<html><body><img src='plate.png'/></body></html>")
                z.putNextEntry(ZipEntry("OPS/plate.png"))
                val bitmap = android.graphics.Bitmap.createBitmap(300, 400, android.graphics.Bitmap.Config.ARGB_8888)
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, z)
                bitmap.recycle()
                z.closeEntry()
            }
            if (extra.contains("vector.svg")) put("OPS/vector.svg", """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><path d="M0 0 L100 100"/><text x="1" y="5">Vector</text></svg>""")
            if (nav.isNotEmpty()) put("OPS/nav.xhtml", "<html><body>$nav</body></html>")
            if (ncx.isNotEmpty()) put("OPS/good.ncx", ncx)
            put("OPS/other.ncx", "<ncx><navMap><navPoint><navLabel>Other</navLabel><content src='ch.xhtml'/></navPoint></navMap></ncx>")
        }
        val result = runCatching { checkBook(EpubParser.open(zip, File(root, id))) }
        if (!result.getOrDefault(false)) failed += id + (result.exceptionOrNull()?.javaClass?.simpleName ?: "")
    }
    val toc = "<a href='ch.xhtml#a'>Chapter</a>"
    test("role", "<nav epub:type='landmarks'><a href='ch.xhtml'>Intro</a></nav><nav role='doc-toc'>$toc</nav>") {
        it.pkg.toc.single().label == "Chapter"
    }
    test("repeated", "<nav epub:type='toc'>$toc<a href='ch.xhtml#b'>Chapter</a></nav>") {
        it.pkg.toc.map { e -> e.href.substringAfter('#') } == listOf("a", "b")
    }
    test("local", "<nav epub:type='toc'><a href='#part'>Part</a></nav><p id='part'>Text</p>", navInSpine = true) {
        it.pkg.toc.single().spineIndex == 0
    }
    val ncx = "<ncx><navMap><navPoint><navLabel><text>Good</text></navLabel><content src='ch.xhtml'/></navPoint></navMap></ncx>"
    val items = "<item id='other' href='other.ncx' media-type='application/x-dtbncx+xml'/><item id='good' href='good.ncx' media-type='application/x-dtbncx+xml'/>"
    test("declared", extra = items, attrs = "toc='good'", ncx = ncx) { it.pkg.toc.single().label == "Good" }
    test("viewport", page = "<html><head><meta name='viewport' content='width=800,height=1200'/></head><body><p>" +
        "long text ".repeat(800) + "</p></body></html>") { !it.pkg.fixedLayout }
    test("shortViewport", page = "<html><head><meta name='viewport' content='width=800,height=1200'/></head><body>Text</body></html>") {
        !it.pkg.fixedLayout
    }
    test("missingNcxFallback", extra = items, attrs = "toc='absent'", ncx = ncx) {
        it.pkg.toc.single().label == "Other"
    }
    val plate = "<itemref idref='plate'/>"
    val manifest = "<item id='plate' href='plate.xhtml' media-type='application/xhtml+xml'/><item id='img' href='plate.png' media-type='image/png'/>"
    test("mixedRepeated", extra = manifest,
        page = "<html><body><p>Before</p><img src='plate.png'/><p>After</p><img src='plate.png'/></body></html>",
        spine = plate) { source ->
        val html = source.readerHtml ?: return@test false
        val doc = org.jsoup.Jsoup.parse(html, "UTF-8")
        val images = doc.select("img[data-hana-src]")
        images.size == 3 && images.all { img ->
            img.attr("width") == "300" && img.attr("height") == "400" &&
                img.attr("src") == img.attr("data-hana-placeholder")
        } && doc.select("#ch0.hana-page-only").isEmpty() && doc.select("#ch1.hana-page-only").size == 1
    }
    test("ncx2", version = "2.0", extra = items, attrs = "toc='good'", ncx = ncx) {
        it.pkg.toc.single().label == "Good"
    }
    test("directImage", extra = manifest, spine = "<itemref idref='img'/>") {
        val doc = org.jsoup.Jsoup.parse(it.readerHtml ?: return@test false, "UTF-8")
        doc.select("#ch1 img[data-hana-src]").single().attr("width") == "300"
    }
    test("standaloneSvg", extra = "<item id='v' href='vector.svg' media-type='image/svg+xml'/>",
        spine = "<itemref idref='v'/>") {
        val doc = org.jsoup.Jsoup.parse(it.readerHtml ?: return@test false, "UTF-8")
        doc.select("#ch1 svg path").size == 1 && doc.select("#ch1 svg text").text() == "Vector"
    }
    test("prefix", page = "<h:html xmlns:h='http://www.w3.org/1999/xhtml'><h:body id='start'><h:p>Prefix</h:p></h:body></h:html>") {
        val doc = org.jsoup.Jsoup.parse(it.readerHtml ?: return@test false, "UTF-8")
        doc.select("#ch0[data-hana-body-id=start] p").text() == "Prefix"
    }
    test("fallback", extra = manifest + "<item id='x' href='foreign.bin' media-type='application/octet-stream' fallback='plate'/>",
        spine = "<itemref idref='x'/>", nav = "<nav epub:type='toc'><a href='foreign.bin'>Plate</a></nav>") {
        it.pkg.spine.last().item.id == "plate" && it.pkg.toc.single().spineIndex == 1
    }
    test("missingAndCyclic", extra = manifest +
        "<item id='x' href='bad.bin' fallback='y'/><item id='y' href='other.bin' fallback='x'/>",
        spine = "<itemref idref='x'/><itemref idref='missing'/>" + plate) {
        val doc = org.jsoup.Jsoup.parse(it.readerHtml ?: return@test false, "UTF-8")
        doc.select("section.chapter").size == 4 && doc.select("#ch1").text().contains("缺失") &&
            doc.select("#ch2").text().contains("缺失") && doc.select("#ch3 img").size == 1
    }
    test("simplified", metadata = "<meta property='rendition:layout'>pre-paginated</meta>",
        page = "<html><head><style>p{display:none}</style></head><body><div style='height:1px;overflow:hidden'><p>Readable</p></div></body></html>") {
        val file = File(root, "simplified.epub")
        val dir = File(root, "simplified")
        val alternate = EpubParser.open(file, dir, simple = true)
        val doc = org.jsoup.Jsoup.parse(alternate.readerHtml ?: return@test false, "UTF-8")
        it.pkg.fixedLayout && !alternate.pkg.fixedLayout && doc.select("#ch0 p").text() == "Readable" &&
            doc.select("#ch0 div[style]").isEmpty() && !doc.select("#book-styles").html().contains("display:none") &&
            EpubParser.open(file, dir).pkg.fixedLayout
    }
    test("declaredMixed", extra = manifest, attrs = "", metadata = "<meta property='rendition:layout'>reflowable</meta>",
        spine = plate.replace("idref=", "properties='rendition:layout-pre-paginated' idref=").repeat(20)) {
        !it.pkg.fixedLayout && it.readerHtml != null
    }
    for ((index, image) in listOf(
        "<img src='plate.png'/>",
        "<figure><a href='ch.xhtml#end'><img src='plate.png'/></a><figcaption>Caption</figcaption></figure>",
        "<div><div><object type='image/png' data='plate.png'>Alt</object></div></div>",
        "<picture><img src='plate.png'/></picture>",
    ).withIndex()) {
        test("wrapped$index", extra = manifest,
            page = "<html><body><p>Before</p>$image<p id='end'>After</p></body></html>") {
            val doc = org.jsoup.Jsoup.parse(it.readerHtml ?: return@test false, "UTF-8")
            doc.select("#ch0 img[data-hana-src]").size == 1 &&
                doc.select("#ch0 p").map { p -> p.text() } == listOf("Before", "After")
        }
    }
    test("credits", extra = manifest, spine = "<itemref idref='c'/>" + plate.repeat(20)) {
        it.pkg.fixedLayout && it.pages.count { page -> page.simpleImage != null } == 20
    }
    test("interior", extra = manifest, spine = plate.repeat(10) + "<itemref idref='c'/>" + plate.repeat(10)) {
        !it.pkg.fixedLayout
    }
    check(failed.isEmpty()) { "Failed cases: $failed" }
}

private fun checkReaderPreviews(context: Context) {
    val previewDir = File(context.cacheDir, "preview-check").apply { mkdirs() }
    val original = File(previewDir, "大 图.jpg")
    val large = android.graphics.Bitmap.createBitmap(4096, 2048, android.graphics.Bitmap.Config.ARGB_8888)
    large.eraseColor(android.graphics.Color.BLUE)
    android.graphics.Canvas(large).drawRect(0f, 0f, 2048f, 2048f, android.graphics.Paint().apply {
        color = android.graphics.Color.RED
    })
    original.outputStream().use { check(large.compress(android.graphics.Bitmap.CompressFormat.JPEG, 98, it)) }
    large.recycle()
    val originalBytes = original.readBytes()
    val previews = ReaderPreviews(context, previewDir)
    val loader = androidx.webkit.WebViewAssetLoader.Builder().addPathHandler(PREVIEW_PATH, previews).build()
    fun readPreview(factor: Int): ByteArray {
        val url = ASSET_HOST + PREVIEW_PATH + factor + "/" + android.net.Uri.encode(original.name)
        return checkNotNull(loader.shouldInterceptRequest(android.net.Uri.parse(url))?.data).use { it.readBytes() }
    }
    for (factor in listOf(2, 4)) {
        val bytes = readPreview(factor)
        val sampled = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        check(sampled.width == 4096 / factor && sampled.height == 2048 / factor)
        check(android.graphics.Color.red(sampled.getPixel(8, 8)) > 245)
        check(android.graphics.Color.blue(sampled.getPixel(sampled.width - 8, 8)) > 245)
        sampled.recycle()
        check(readPreview(factor).contentEquals(bytes))
    }
    check(original.readBytes().contentEquals(originalBytes))
    check(previews.handle("3/大 图.jpg") == null)
    check(previews.handle("2/../preview-check-other/大 图.jpg") == null)
    if (android.os.Build.VERSION.SDK_INT >= 28) {
        val png = File(previewDir, "transparent.png")
        val layer = android.graphics.Bitmap.createBitmap(2048, 1024, android.graphics.Bitmap.Config.ARGB_8888)
        layer.eraseColor(0x8000ff00.toInt())
        png.outputStream().use { check(layer.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        layer.recycle()
        val image = checkNotNull(previews.handle("2/transparent.png")?.data).use {
            android.graphics.BitmapFactory.decodeStream(it)
        }
        check(image.width == 1024 && image.height == 512)
        check(android.graphics.Color.alpha(image.getPixel(40, 40)) == 128)
        image.recycle()
    }
}
