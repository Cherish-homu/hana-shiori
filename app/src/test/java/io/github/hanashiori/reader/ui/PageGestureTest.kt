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
}
