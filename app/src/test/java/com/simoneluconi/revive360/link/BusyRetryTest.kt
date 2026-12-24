package com.simoneluconi.revive360.link

import com.simoneluconi.revive360.protocol.CameraException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class BusyRetryTest {
    private fun busy() = CameraException(409, CameraException.BUSY, "the live view is on")

    @Test
    fun answersAtOnceWhenNotBusy() = runTest {
        var calls = 0
        val result = retryWhileBusy(20_000, 1_000, testScheduler.timeSource) { calls++; "ok" }
        assertEquals("ok", result)
        assertEquals(1, calls)
    }

    @Test
    fun triesAgainWhileBusy() = runTest {
        var calls = 0
        val seen = mutableListOf<Int>()
        val result = retryWhileBusy(20_000, 1_000, testScheduler.timeSource, onBusy = { seen += it }) {
            if (++calls < 4) throw busy()
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(4, calls)
        assertEquals(listOf(1, 2, 3), seen)
        assertEquals(3_000, testScheduler.currentTime)
    }

    @Test
    fun givesUpAfterTheTimeout() = runTest {
        var calls = 0
        val e = runCatching { retryWhileBusy(5_000, 1_000, testScheduler.timeSource) { calls++; throw busy() } }
            .exceptionOrNull()
        assertEquals(CameraException.BUSY, (e as CameraException).code)
        // At 0, 1, 2, 3, 4 and 5 s: the last one fits the 5 s exactly
        assertEquals(6, calls)
    }

    @Test
    fun otherErrorsAreNotRetried() = runTest {
        var calls = 0
        val e = runCatching {
            retryWhileBusy(20_000, 1_000, testScheduler.timeSource) {
                calls++
                throw CameraException(409, CameraException.WRONG_MODE, "mode photo")
            }
        }.exceptionOrNull()
        assertEquals(CameraException.WRONG_MODE, (e as CameraException).code)
        assertEquals(1, calls)
        assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking { retryWhileBusy(20_000, 1_000) { throw IOException("link lost") } }
        }
    }
}
