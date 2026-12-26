package io.github.hanashiori.reader.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PageGestureTest {
    @Test fun fastFlicksAndSlowDrags() {
        assertEquals(1, swipeStep(-14f, 2f, 400f, 1f, 100))
        assertEquals(0, swipeStep(-14f, 2f, 400f, 1f, 400))
        assertEquals(-1, swipeStep(40f, 2f, 1200f, 1f, 400))
        assertEquals(1, swipeStep(-56f, 2f, 800f, 2f, 400))
    }

    @Test fun jitterAndVerticalMotionStayPut() {
        assertEquals(0, swipeStep(-11f, 0f, 400f, 1f, 90))
        assertEquals(0, swipeStep(28f, 31f, 400f, 1f, 90))
        assertEquals(0, swipeStep(20f, 0f, 1200f, 3f, 100))
    }

    @Test fun curlPreloadsInTravelDirectionOnlyWithRoom() {
        val mb = 1024L * 1024
        assertEquals(listOf(3, 4, 2, 5), curlSnapshotPages(3, 8, 1, 8 * mb, 256 * mb))
        assertEquals(listOf(3, 2, 4, 1), curlSnapshotPages(3, 8, -1, 8 * mb, 256 * mb))
        assertEquals(listOf(3, 2, 4), curlSnapshotPages(3, 8, -1, 8 * mb, 128 * mb))
        assertEquals(listOf(3, 4, 2), curlSnapshotPages(3, 8, 1, 14 * mb, 512 * mb))
        assertEquals(listOf(0), curlSnapshotPages(0, 1, 1, 8 * mb, 256 * mb))
        assertEquals(listOf(7, 6), curlSnapshotPages(7, 8, 1, 8 * mb, 256 * mb))
    }
}
