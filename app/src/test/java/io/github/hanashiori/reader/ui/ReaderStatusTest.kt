package io.github.hanashiori.reader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderStatusTest {
    @Test fun batteryUsesTheDeviceScaleAndKeepsZero() {
        assertEquals(0, batteryPercent(0, 100))
        assertEquals(25, batteryPercent(50, 200))
        assertEquals(67, batteryPercent(2, 3))
        assertEquals(100, batteryPercent(100, 100))
        assertNull(batteryPercent(-1, 100))
        assertNull(batteryPercent(101, 100))
        assertNull(batteryPercent(0, 0))
    }

    @Test fun fixedPagesCoverTheWholeProgressBar() {
        assertEquals(0f, ReaderPagination(1, 9).progress)
        assertEquals(.5f, ReaderPagination(5, 9).progress)
        assertEquals(1f, ReaderPagination(9, 9).progress)
        assertEquals(1f, ReaderPagination(1, 1).progress)
        assertEquals("第 5 / 9 页", ReaderPagination(5, 9).label)
    }

    @Test fun chapterPageNumbersKeepBookProgressWhileCounting() {
        val item = ReaderPagination(1, 3, chapterOnly = true, progress = .812f)
        assertEquals("本章 1 / 3 页", item.label)
        assertEquals("81.2%", progressLabel(item.progress))
    }

    @Test fun percentageOnlyReachesOneHundredAtTheEnd() {
        assertEquals("0%", progressLabel(0f))
        assertEquals("50%", progressLabel(.5f))
        assertEquals("99.9%", progressLabel(ReaderPagination(9999, 10000).progress))
        assertEquals("100%", progressLabel(1f))
    }
}
