package io.github.hanashiori.reader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NaturalSortTest {
    private val order = NaturalOrder()

    @Test fun filenamesAndDecimalChaptersSortNumerically() {
        val names = listOf("花栞2.epub", "花栞2.5.epub", "花栞３.epub", "花栞10.epub")
        assertEquals(names, names.reversed().sortedWith(order))
        assertTrue(order.compare("第2.5话", "第10话") < 0)
    }

    @Test fun mixedNumericTokensKeepComparatorContract() {
        val names = listOf("", "A", "2", "02", "2.0", "2.1", "10", "３", "2.1.3", "2.1.12", "花栞")
        for (a in names) for (b in names) {
            val ab = order.compare(a, b)
            assertEquals(ab.compareTo(0), -order.compare(b, a).compareTo(0))
            for (c in names) {
                if (ab <= 0 && order.compare(b, c) <= 0) {
                    assertTrue("$a <= $b <= $c", order.compare(a, c) <= 0)
                }
            }
        }
    }

    @Test fun longNumbersRetainPrecision() {
        assertTrue(order.compare("99999999999999999999", "100000000000000000000") < 0)
    }

    @Test fun bareTitlesKeepDecimalPointsAndPeriods() {
        assertEquals(VolumeInfo("A.B", 2.5, "第2.5卷"), volumeInfo("A.B 第2.5卷"))
        assertEquals(VolumeInfo("A.B", 3.0, "Vol. ３"), volumeInfo("A.B Vol. ３.PDF"))
        assertEquals("A.B", volumeInfo("A.B").seriesKey)
        assertEquals("A.B", volumeInfo("A.B.epub").seriesKey)
    }

    @Test fun mixedVolumeMetadataHasConsistentOrder() {
        fun book(title: String, index: Double?) = Book(
            id = title, title = title, originalName = title, storedFile = title,
            format = BookFormat.EPUB, sha256 = "", volumeIndex = index,
        )
        val first = book("Z", 1.0)
        val second = book("A", 2.0)
        val extra = book("M", null)
        assertTrue(order.byBook.compare(first, second) < 0)
        assertTrue(order.byBook.compare(second, extra) < 0)
        assertTrue(order.byBook.compare(first, extra) < 0)
    }
}
