package io.github.hanashiori.reader

import android.content.Context
import io.github.hanashiori.reader.data.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun recognitionChecks(context: Context) {
    val failed = mutableListOf<String>()
    val root = File(context.cacheDir, "recognition").apply { mkdirs() }
    val chapter = "<html><body><p id='a'>First</p><p id='b'>Second</p></body></html>"
    fun test(id: String, nav: String = "", page: String = chapter, extra: String = "",
             spine: String = "", attrs: String = "", navInSpine: Boolean = false,
             ncx: String = "", checkBook: (EpubSource) -> Boolean) {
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
            put("OPS/book.opf", """<package version="3.0"><metadata><title>Fixture</title></metadata>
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
    test("credits", extra = manifest, spine = "<itemref idref='c'/>" + plate.repeat(20)) {
        it.pkg.fixedLayout && it.pages.count { page -> page.simpleImage != null } == 20
    }
    test("interior", extra = manifest, spine = plate.repeat(10) + "<itemref idref='c'/>" + plate.repeat(10)) {
        !it.pkg.fixedLayout
    }
    check(failed.isEmpty()) { "Failed cases: $failed" }
}
