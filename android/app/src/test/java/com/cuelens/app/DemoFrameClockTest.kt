package com.cuelens.app

import com.cuelens.app.cloud.DemoFrameClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoFrameClockTest {
    @Test
    fun `five independent clips yield 600 frames with no timing drift at the joins`() {
        val timeline = (0..4).flatMap { clip ->
            val clock = DemoFrameClock()
            val times = List(120) { clock.nextTimeUs() + clip * 4_000_000L }
            clock.checkComplete()
            times
        }
        assertEquals(0L, timeline.first())
        assertEquals(19_966_666L, timeline.last())
        assertTrue((timeline + 20_000_000L).zipWithNext().all { (a, b) -> b - a in 33_333L..33_334L })
        timeline.forEachIndexed { i, time -> assertEquals(i * 1_000_000L / 30, time) }
    }

    @Test
    fun `encoder loss and extra samples cannot silently create a short or long clip`() {
        val clock = DemoFrameClock()
        repeat(119) { clock.nextTimeUs() }
        assertTrue(runCatching { clock.checkComplete() }.exceptionOrNull() is IllegalStateException)
        clock.nextTimeUs()
        clock.checkComplete()
        assertTrue(runCatching { clock.nextTimeUs() }.exceptionOrNull() is IllegalStateException)
    }
}
