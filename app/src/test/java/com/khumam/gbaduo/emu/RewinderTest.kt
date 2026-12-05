package com.khumam.gbaduo.emu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RewinderTest {
    private class FakeBackend(private val starts: Boolean = true) : RewindBackend {
        var started: Long? = null
        var pushes = 0
        var pops = 0
        var stopped = false
        override fun start(bytes: Long): Boolean { started = bytes; return starts }
        override fun push(): Boolean { pushes++; return true }
        override fun pop(): Int { pops++; return Rewinder.STEPPED }
        override fun stop() { stopped = true }
    }

    private val on = RewindSettings(enabled = true, bufferMb = 32, granularity = 3)

    @Test fun recordsEveryGranularityFrames() {
        val backend = FakeBackend()
        val rewinder = Rewinder.start(on, hardcore = false, backend = backend)!!
        assertEquals(32L * 1024 * 1024, backend.started)
        repeat(9) { rewinder.afterFrame() }
        assertEquals(3, backend.pushes)
        rewinder.afterFrame()
        rewinder.afterFrame()
        assertEquals(Rewinder.STEPPED, rewinder.stepBack())
        // Stepping back restarts the count: the next point is a full granularity after the rewind ends.
        rewinder.afterFrame()
        rewinder.afterFrame()
        assertEquals(3, backend.pushes)
        rewinder.afterFrame()
        assertEquals(4, backend.pushes)
        rewinder.stop()
        assertEquals(true, backend.stopped)
    }

    @Test fun offInHardcoreOrWhenTurnedOff() {
        val backend = FakeBackend()
        assertNull(Rewinder.start(on, hardcore = true, backend = backend))
        assertNull(Rewinder.start(on.copy(enabled = false), hardcore = false, backend = backend))
        assertNull(Rewinder.start(null, hardcore = false, backend = backend))
        assertNull(backend.started)
        assertNull(Rewinder.start(on, hardcore = false, backend = FakeBackend(starts = false)))
        assertNotNull(Rewinder.start(on, hardcore = false, backend = backend))
    }
}
