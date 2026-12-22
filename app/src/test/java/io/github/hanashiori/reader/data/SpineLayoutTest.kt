package io.github.hanashiori.reader.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpineLayoutTest {
    private val plate = "page-spread-left\trendition:layout-pre-paginated rendition:spread-none"

    @Test fun platesDoNotFlattenProse() {
        assertFalse(uniformlyFixed(false, List(7) { plate } + listOf("", "page-spread-right", plate)))
    }

    @Test fun recognizeOldChapterPositions() {
        assertTrue(wasFixedPage(22, 10, 10, 10f / 21))
        assertTrue(wasFixedPage(28, 15, 15, 15f / 27))
        assertFalse(wasFixedPage(22, 1, 10, 10f / 21))
        assertFalse(wasFixedPage(28, 15, 15, 0.7f))
    }

    @Test fun preserveComics() {
        assertTrue(uniformlyFixed(true, listOf("", "page-spread-left")))
        assertTrue(uniformlyFixed(false, listOf(plate, plate.uppercase())))
    }

    @Test fun allowPerChapterOverride() {
        assertFalse(uniformlyFixed(true, listOf("", "rendition:layout-reflowable")))
        assertFalse(uniformlyFixed(false, listOf("rendition:layout-pre-paginated-extra")))
    }
}
