package io.github.hanashiori.reader

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Window
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import io.github.hanashiori.reader.data.ReaderSettings
import io.github.hanashiori.reader.data.ReadingMode
import io.github.hanashiori.reader.data.TxtParser
import io.github.hanashiori.reader.ui.ReaderPagination
import io.github.hanashiori.reader.ui.TextReaderHandle
import io.github.hanashiori.reader.ui.TextReaderView
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** Run with -e curl true. One screen per chapter forces the DOM window to shift on every turn. */
internal fun Instrumentation.curlRegression() {
    val dir = File(targetContext.cacheDir, "curl-regression")
    val chapters = 0..7
    val text = chapters.joinToString("\n") { "第${it + 1}章\nMARKER-$it" }
    val html = TxtParser.open(text.byteInputStream(), dir).htmlFile
    // A distinct marker on the rendered page also catches stale or mislabelled snapshots.
    fun red(spine: Int) = 24 + 28 * spine
    val markers = chapters.joinToString("\n") {
        "#ch$it {height:80vh;background:rgb(${red(it)},96,144)}"
    }
    html.writeText(html.readText().replace("</style>", "$markers</style>"))

    val handle = TextReaderHandle()
    val visited = CopyOnWriteArrayList(listOf(0))
    val display = AtomicReference<ReaderPagination>()
    val intent = Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val activity = startActivitySync(intent) as MainActivity
    try {
        runOnMainSync {
            activity.setContent {
                Box(Modifier.fillMaxSize()) {
                    TextReaderView(
                        dir, ReaderSettings(mode = ReadingMode.HORIZONTAL, pageCurl = true),
                        0f, 0, 0, 0f, false, handle, Modifier.fillMaxSize(),
                        onTap = { x -> if (x > .72f) handle.nextPage() else if (x < .28f) handle.prevPage() },
                        onPagination = display::set,
                        onPosition = { if (visited.last() != it.spine) visited.add(it.spine) },
                    )
                }
            }
        }

        val route = chapters.toList() + (6 downTo 0)
        fun expectStep(step: Int) {
            val spine = route[step]
            val deadline = SystemClock.uptimeMillis() + 12_000
            var stable = 0
            while (stable < 5) {
                SystemClock.sleep(100)
                val history = visited.toList()
                check(history.size <= step + 1 && history == route.take(history.size)) {
                    "Unexpected chapter change at step $step, visited $history"
                }
                check(SystemClock.uptimeMillis() < deadline) { "Expected chapter $spine, visited $history, display ${display.get()}" }
                val visible = history.size == step + 1 && display.get() == ReaderPagination(spine + 1, chapters.count()) &&
                    abs(centerRed(activity.window) - red(spine)) < 6
                stable = if (visible) stable + 1 else 0
            }
        }
        expectStep(0)
        // Do not wait for the fold to finish between inputs in a burst.
        repeat(3) {
            turn(activity.window, forward = true, swipe = false)
            SystemClock.sleep(45)
        }
        expectStep(3)
        repeat(4) { turn(activity.window, forward = true, swipe = true) }
        expectStep(7)
        runOnMainSync { repeat(3) { handle.prevPage() } }
        expectStep(10)
        repeat(4) { turn(activity.window, forward = false, swipe = it % 2 == 0) }
        expectStep(14)
    } finally {
        runOnMainSync { activity.finish() }
        waitForIdleSync()
        dir.deleteRecursively()
    }
}

private fun Instrumentation.turn(window: Window, forward: Boolean, swipe: Boolean) {
    val down = SystemClock.uptimeMillis()
    val steps = if (swipe) 8 else 1
    for (index in 0..steps) {
        val action = when (index) {
            0 -> MotionEvent.ACTION_DOWN
            steps -> MotionEvent.ACTION_UP
            else -> MotionEvent.ACTION_MOVE
        }
        val x = if (swipe) .47f - .38f * index / steps else .85f
        runOnMainSync {
            val view = window.decorView
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                view.width * (if (forward) x else 1f - x), view.height * .5f, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { view.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        SystemClock.sleep(20)
    }
}

private fun Instrumentation.centerRed(window: Window): Int {
    val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    val result = CompletableFuture<Int>()
    runOnMainSync {
        val x = window.decorView.width / 2
        val y = window.decorView.height / 2
        PixelCopy.request(window, Rect(x, y, x + 1, y + 1), pixel, { result.complete(it) }, Handler(Looper.getMainLooper()))
    }
    check(result.get(3, TimeUnit.SECONDS) == PixelCopy.SUCCESS)
    return Color.red(pixel.getPixel(0, 0))
}
