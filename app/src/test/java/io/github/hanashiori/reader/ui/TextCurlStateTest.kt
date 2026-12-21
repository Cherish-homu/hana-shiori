package io.github.hanashiori.reader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextCurlStateTest {
    private val state = TextCurlState<Int>()
    private val chapter = "100:200:1000|0:0:1000"

    private fun fill() {
        for (index in state.missingPages()) state.captured(index, index)
    }

    @Test fun consecutiveSwipesTakeOverWhileSettling() {
        state.position(0, 10, chapter)
        fill()
        for (i in 1..9) {
            state.touchDown()
            state.drag(1, .4f, .5f)
            assertEquals(.4f, state.progress)
            state.request(1)
            val frame = state.fold!!
            assertEquals(i, state.pending!!.to)
            state.position(i, 10, chapter)
            state.advance(frame, .6f)
            assertEquals(i, state.visible)
            fill()
        }
        state.touchDown()
        state.request(1)
        assertNull(state.pending)
        assertEquals(0, state.queued)
    }

    @Test fun fastTapsSurviveBothWebViewDelayAndWindowReindexing() {
        fun window(n: Int) = "100:200:300|${n-1}:0:100|$n:100:100|${n+1}:200:100"
        state.position(1, 3, window(1))
        listOf(0, 1, 2).forEach { state.captured(it, it) }
        repeat(3) { state.request(1) }
        for (destination in 2..4) {
            assertEquals(2, state.pending!!.to)
            assertEquals(destination, state.visible)
            state.position(1, 3, window(destination))
            assertEquals(destination, state.visible)
            assertEquals(listOf(2), state.missingPages())
            state.captured(2, destination + 1)
            state.fold?.let { state.finish(it) }
        }
        assertNull(state.pending)
        assertEquals(0, state.queued)
        state.request(-1)
        state.position(1, 3, window(3))
        assertEquals(3, state.visible)
        assertEquals(listOf(0), state.missingPages())
    }

    @Test fun rapidReverseAndLateCallbacksCannotDoubleCommit() {
        state.position(2, 10, chapter)
        fill()
        state.request(1)
        val old = state.fold!!
        val first = state.pending!!
        state.touchDown()
        state.request(-1)
        state.position(2, 10, chapter) // end of the previous screenshot batch
        assertEquals(first, state.pending)
        state.position(3, 10, chapter)
        state.finish(old)
        state.reject(first)
        assertEquals(2, state.pending!!.to)
        state.position(2, 10, chapter)
        assertEquals(2, state.visible)
        assertNull(state.pending)
    }

    @Test fun cancelReturnAndMissingNeighbourKeepTheReadingPosition() {
        state.position(0, 10, chapter)
        state.captured(0, 0)
        state.request(1)
        assertNull(state.pending)
        state.captured(1, 1)
        assertEquals(1, state.pending!!.to)
        state.position(1, 10, chapter)
        state.touchDown()
        state.drag(-1, .1f, 0f)
        state.cancelDrag()
        state.finish(state.fold!!)
        assertNull(state.pending)
        assertNull(state.fold)
        assertEquals(1, state.visible)
        state.request(1)
        state.reset()
        assertEquals(0, state.queued)
        assertNull(state.visible)
    }

    @Test fun reflowNeverReusesStalePages() {
        state.position(0, 10, chapter)
        fill()
        state.request(1)
        state.request(1)
        state.position(1, 6, "100:200:600|0:0:600")
        assertEquals(0, state.queued)
        assertNull(state.visible)
        assertTrue(1 in state.missingPages())
    }

    @Test fun crossingUnequalChaptersRetainsBothSidesOfTheFold() {
        state.position(11, 13, "100:200:1300|0:0:1000|1:1000:200|2:1200:100")
        fill()
        state.request(1)
        state.position(2, 17, "100:200:1700|1:0:200|2:200:100|3:300:1400")
        assertEquals(12, state.visible)
        assertEquals(listOf(3, 4), state.missingPages())
        state.touchDown()
        state.request(-1)
        assertEquals(11, state.visible)
        assertEquals(1, state.pending!!.to)
    }

    @Test fun anUnstartedTurnCanBeRetractedWhileTheImageIsLoading() {
        state.position(0, 10, chapter)
        state.captured(0, 0)
        state.request(1)
        state.request(-1)
        state.captured(1, 1)
        assertEquals(0, state.visible)
        assertNull(state.pending)
        assertNull(state.fold)
    }

    @Test fun shortFlickCountsButJitterAndReverseFlingDoNot() {
        assertTrue(shouldTurn(65f, 1200f, 1000f, 15f))
        assertTrue(shouldTurn(240f, 0f, 1000f, 15f))
        assertFalse(shouldTurn(65f, 0f, 1000f, 15f))
        assertFalse(shouldTurn(13f, 1200f, 1000f, 15f))
        assertFalse(shouldTurn(240f, -1000f, 1000f, 15f))
    }
}
