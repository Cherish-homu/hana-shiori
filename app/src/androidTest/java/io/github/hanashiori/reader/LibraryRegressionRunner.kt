package io.github.hanashiori.reader

import android.app.Instrumentation
import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import io.github.hanashiori.reader.data.*
import java.io.File
import org.json.JSONObject
import org.jsoup.Jsoup

/** Local corpus runner. No test books are packaged in either APK. */
class LibraryRegressionRunner : Instrumentation() {
    private var readium = false
    private var reader = false
    private var simple = false
    private var recognition = false
    private var forum = false
    private var seedShelf = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        simple = arguments?.getString("simple") == "true"
        readium = arguments?.getString("readium") == "true"
        reader = arguments?.getString("reader") == "true"
        recognition = arguments?.getString("recognition") == "true"
        forum = arguments?.getString("forum") == "true"
        seedShelf = arguments?.getString("seedShelf") == "true"
        start()
    }
    override fun onStart() {
        if (readium || reader) {
            val result = runCatching { if (readium) checkReadium() else checkReaderScroll(simple) }
            finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("stream", result.getOrElse { it.stackTraceToString() })
            })
            return
        }
        if (recognition) {
            val result = runCatching { recognitionChecks(targetContext) }
            finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("stream", result.exceptionOrNull()?.stackTraceToString() ?: "Recognition passed")
            })
            return
        }
        if (forum) {
            val result = runCatching { forumRegression(targetContext) }
            finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("stream", result.exceptionOrNull()?.stackTraceToString() ?: "Forum import passed")
            })
            return
        }
        val input = File(targetContext.cacheDir, "regression-input")
        val output = File(targetContext.cacheDir, "regression-results.jsonl")
        output.writeText("")
        var failed = 0
        val files = input.listFiles().orEmpty().filter { it.extension.lowercase() in setOf("epub", "pdf", "docx", "txt") }.sortedBy { it.name }
        if (seedShelf) {
            val result = runCatching {
                require(files.isNotEmpty()) { "No local sample books" }
                val repo = LibraryRepository(targetContext)
                val report = kotlinx.coroutines.runBlocking {
                    ImportEngine(targetContext, repo).importUris(targetContext, files.map { android.net.Uri.fromFile(it) }, false)
                }
                check(report.issues.isEmpty()) { report.issues.toString() }
                report.summary()
            }
            finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("stream", result.getOrElse { it.stackTraceToString() })
            })
            return
        }
        for (file in files) {
            val start = SystemClock.elapsedRealtime()
            val row = JSONObject().put("file", file.name).put("bytes", file.length())
            val derived = File(targetContext.cacheDir, "regression-derived")
            derived.deleteRecursively();derived.mkdirs()
            try {
                when (file.extension.lowercase()) {
                    "txt" -> {
                        val doc = TxtParser.open(file.inputStream(), derived)
                        val html = Jsoup.parse(doc.htmlFile, "UTF-8")
                        check(doc.toc.isNotEmpty())
                        check(html.select("template.hana-chapter-template").size == doc.toc.size)
                        if (file.name.startsWith("Txt")) {
                            check(html.text().contains("TXT-ENCODING-OK：春天，花栞与中文。"))
                            check(html.select("script").size == 1)
                            check(html.text().contains("<script>window.bad=1</script>"))
                            check(html.text().contains("🌸"))
                            check(doc.toc.none { it.label.startsWith("第五节课") })
                        }
                        row.put("encoding", doc.encoding).put("toc", doc.toc.size).put("characters", doc.characters).put("html_bytes", doc.htmlFile.length())
                    }
                    "epub" -> {
                        val stamp = "${file.length()}:${file.lastModified()}"
                        val source = EpubParser.openStream({ file.inputStream() }, stamp, derived)
                        row.put("source_mode", "stream")
                        check(source.pkg.spine.isNotEmpty())
                        if (source.pkg.fixedLayout) {
                            check(source.pages.size == source.pkg.spine.size)
                            check(source.pages.map { it.spineIndex } == source.pkg.spine.indices.toList())
                            check(source.pages.all { it.simpleImage == null || it.simpleImage.isFile })
                            row.put("pages", source.pages.size).put("native_images", source.pages.count { it.simpleImage != null })
                        }
                        row.put("spine", source.pkg.spine.size).put("toc", source.pkg.toc.size).put("fixed", source.pkg.fixedLayout)
                        check(source.pkg.toc.all { it.spineIndex in source.pkg.spine.indices })
                        check(source.pkg.spine.all { File(derived, it.item.path).isFile })
                        source.readerHtml?.let { html ->
                            val doc = Jsoup.parse(html, "UTF-8")
                            check(doc.select("template.hana-chapter-template").size == source.pkg.spine.size)
                            row.put("html_bytes", html.length()).put("links", doc.select("a[data-hana-spine]").size).put("missing_links", doc.select("a[data-hana-missing]").size)
                            val before = html.lastModified()
                            check(EpubParser.openStream({ file.inputStream() }, stamp, derived).readerHtml?.lastModified() == before)
                        }
                    }
                    "pdf" -> PdfBook(file).use { pdf ->
                        check(pdf.pageCount > 0);row.put("pages", pdf.pageCount)
                        val image = pdf.render(0, 480);check(image != null);check(pdf.render(0, 480) === image)
                    }
                    "docx" -> {
                        val doc = DocxParser.open(file, derived)
                        check(doc.htmlFile.isFile);row.put("html_bytes", doc.htmlFile.length()).put("toc", doc.toc.size)
                    }
                }
                row.put("status", "pass")
            } catch (e: Throwable) {
                failed++;row.put("status", "fail").put("error", e.javaClass.simpleName + ": " + e.message)
            } finally {
                row.put("milliseconds", SystemClock.elapsedRealtime() - start)
                output.appendText(row.toString() + "\n")
                sendStatus(0, Bundle().apply { putString("stream", row.toString() + "\n") })
                derived.deleteRecursively();System.gc()
            }
        }
        finish(if (failed == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply { putInt("files", files.size);putInt("failed", failed) })
    }
}
