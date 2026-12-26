package io.github.hanashiori.reader

import android.app.Instrumentation
import android.content.Intent
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.core.view.descendants
import io.github.hanashiori.reader.data.*
import io.github.hanashiori.reader.ui.*
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking

internal fun Instrumentation.checkReadium(): String {
    val file = File(targetContext.cacheDir, "reader-fixture.epub")
    val book = Book("fixture", "Fixture", originalName = file.name, storedFile = file.path,
        format = BookFormat.EPUB, sha256 = "")
    val doc = runBlocking { openReadium(targetContext, book, file) }
    val pub = checkNotNull(doc.publication)
    val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
    val controls = ReadiumControls(pub)
    val handle = TextReaderHandle()
    val current = AtomicInteger(-1)
    try {
        runOnMainSync {
            activity.setContent {
                ReadiumView(activity, doc, ReaderSettings(), ReadingPosition(), controls, handle, {}) {
                    current.set(it.spine)
                }
            }
        }
        fun awaitPage(spine: Int) {
            repeat(80) {
                Thread.sleep(250)
                var ready = false
                runOnMainSync {
                    val views = activity.window.decorView.let { it as android.view.ViewGroup }.descendants.filterIsInstance<WebView>().toList()
                    check(views.all { it.settings.blockNetworkLoads && !it.settings.allowFileAccess && !it.settings.allowContentAccess }) { "Network enabled" }
                    ready = views.any { it.progress == 100 && it.contentHeight > 0 } && current.get() == spine
                }
                if (ready) return
            }
            error("Expected spine $spine, got ${current.get()}")
        }
        awaitPage(0)
        for (spine in listOf(1, 2, 6, 9, 0)) {
            runOnMainSync { controls.jump(spine, 0f) }
            awaitPage(spine)
        }
        return "Readium PASS ${pub.readingOrder.size} resources, ${doc.toc.size} entries"
    } finally {
        runOnMainSync { activity.finish() }
        waitForIdleSync()
        doc.close()
    }
}
