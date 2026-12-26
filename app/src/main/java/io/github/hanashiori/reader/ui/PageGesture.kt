package io.github.hanashiori.reader.ui

import kotlin.math.abs

internal const val LEFT_EDGE = 0.33f
internal const val RIGHT_EDGE = 0.67f

internal fun swipeStep(dx: Float, dy: Float, width: Float, density: Float, durationMs: Long): Int {
    val threshold = if (durationMs <= 180) 12f * density
        else (width * .065f).coerceIn(20f * density, 36f * density)
    if (abs(dx) < threshold || abs(dx) < abs(dy) * 1.15f) return 0
    return if (dx < 0) 1 else -1
}

internal fun tapStep(x: Float): Int = when {
    x < LEFT_EDGE -> -1
    x > RIGHT_EDGE -> 1
    else -> 0
}

/** Keep both immediate neighbours. Only spend spare memory on the next turn. */
internal fun curlSnapshotPages(page: Int, count: Int, direction: Int, bytesPerPage: Long, heap: Long): List<Int> {
    val budget = minOf(40L * 1024 * 1024, heap / 6)
    val pages = mutableListOf(page, page + direction, page - direction)
    if (bytesPerPage in 1..(budget / 4)) pages.add(page + 2 * direction)
    return pages.filter { it in 0 until count }
}
