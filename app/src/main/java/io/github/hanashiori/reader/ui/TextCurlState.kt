package io.github.hanashiori.reader.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.sign

internal sealed interface CurlWork
internal data class CurlCapture(val page: Int, val layout: String, val attempt: Int) : CurlWork

/** Only this request may move the WebView. An animation finishing never moves it. */
internal class CurlTurn(val from: Int, val to: Int, val layout: String) : CurlWork

internal class CurlFold<T>(
    val source: T,
    val destination: T,
    val direction: Int,
    val tilt: Float,
    val settling: Boolean,
    val returning: Boolean = false,
)

/**
 * The page being drawn, the outstanding WebView request and a new finger
 * gesture have different lifetimes. Keep the two sheets of a fold pinned even
 * when the WebView has already advanced and re-numbered the chapter window.
 */
internal class TextCurlState<T : Any> {
    private val pages = mutableStateMapOf<Int, T>()
    var page by mutableIntStateOf(0)
        private set
    var count by mutableIntStateOf(1)
        private set
    var layout by mutableStateOf("")
        private set
    var direction by mutableIntStateOf(1)
        private set
    var pending by mutableStateOf<CurlTurn?>(null)
        private set
    var queued by mutableIntStateOf(0)
        private set
    var fold by mutableStateOf<CurlFold<T>?>(null)
        private set
    var progress by mutableFloatStateOf(0f)
        private set

    val visible: T? get() = pages[pending?.to ?: page]

    fun clearQueue() {
        queued = 0
    }

    fun reset() {
        queued = 0
        pending = null
        fold = null
        pages.clear()
    }

    fun position(index: Int, size: Int, key: String) {
        // A snapshot batch can report its unchanged origin just before a turn.
        if (layout == key && page == index && count == size) return
        val turn = pending
        if (turn == null || (layout == key && turn.to != index)) {
            reset()
        } else if (layout != key) {
            val remap = remapCurlPages(layout, key, pages.keys)
            if (remap[turn.to] == index) {
                val kept = pages.mapNotNull { (old, image) -> remap[old]?.let { it to image } }
                pages.clear()
                pages.putAll(kept)
            } else {
                // A resize or a content reflow invalidates the gesture's
                // destination. Never apply buffered turns to that new layout.
                reset()
            }
        }
        layout = key
        count = size
        page = index
        pending = null
        startNext()
    }

    fun reject(turn: CurlTurn) {
        if (pending !== turn) return
        pending = null
        queued = 0
        fold = null
    }

    /** Prioritise the direction of travel, with one extra page of lookahead. */
    fun missingPages(): List<Int> {
        val keep = listOf(page, page + direction, page - direction, page + 2 * direction)
            .filter { it in 0 until count }
        pages.keys.filter { it !in keep }.forEach { pages.remove(it) }
        return keep.filterNot { it in pages }
    }

    fun captured(index: Int, snapshot: T) {
        pages[index] = snapshot
        startNext()
    }

    /** A fresh touch can take over immediately, even mid-settle. */
    fun touchDown() {
        if (fold?.settling == true) {
            fold = null
            startNext()
        }
    }

    fun drag(delta: Int, amount: Float, tilt: Float) {
        if (pending != null || queued != 0 || fold?.settling == true) return
        val source = pages[page] ?: return
        val target = pages[page + delta] ?: return
        if (fold?.direction != delta) fold = CurlFold(source, target, delta, tilt, settling = false)
        progress = amount.coerceIn(0f, 1f)
    }

    fun cancelDrag() {
        val current = fold ?: return
        if (current.settling) return
        fold = CurlFold(current.source, current.destination, current.direction, current.tilt,
            settling = true, returning = true)
    }

    fun request(delta: Int) {
        // Buffer directions, never window-relative indices. Reverse input
        // cancels unstarted work. Bound the tail if an image loads very slowly.
        queued = (queued + delta).coerceIn(-3, 3)
        if (fold?.settling == true) fold = null
        startNext()
    }

    private fun startNext() {
        if (queued == 0 || pending != null || fold?.settling == true) return
        val delta = queued.sign
        val target = page + delta
        if (target !in 0 until count) {
            queued = 0
            return
        }
        val source = pages[page] ?: return
        val destination = pages[target] ?: return
        val drag = fold?.takeIf { it.direction == delta }
        if (drag == null) progress = 0f
        fold = CurlFold(source, destination, delta, drag?.tilt ?: 0.65f, settling = true)
        queued -= delta
        direction = delta
        pending = CurlTurn(page, target, layout)
    }

    fun advance(frame: CurlFold<T>, value: Float) {
        if (fold === frame) progress = value
    }

    fun finish(frame: CurlFold<T>) {
        if (fold !== frame) return
        fold = null
        startNext()
    }
}

/** layoutKey = viewport width:height:scrollWidth|spine:startPx:spanPx|... */
private fun remapCurlPages(before: String, after: String, cached: Set<Int>): Map<Int, Int> {
    val old = before.split('|')
    val new = after.split('|')
    val width = old.first().substringBefore(':').toIntOrNull() ?: return emptyMap()
    if (width <= 0 || old.first().substringBeforeLast(':') != new.first().substringBeforeLast(':')) {
        return emptyMap()
    }
    val offsets = mutableMapOf<Int, Int>()
    val chapters = new.drop(1).associateBy { it.substringBefore(':') }
    for (chapter in old.drop(1)) {
        val parts = chapter.split(':')
        if (parts.size != 3) continue
        val start = parts[1].toIntOrNull() ?: continue
        val span = parts[2].toIntOrNull() ?: continue
        val match = chapters[parts[0]]?.split(':') ?: continue
        if (match.size != 3 || match[2] != parts[2]) continue
        val shift = (match[1].toIntOrNull() ?: continue) - start
        if (shift % width != 0) continue
        for (index in cached) {
            if (index * width in start until start + span) {
                offsets[index] = index + shift / width
            }
        }
    }
    return offsets
}
