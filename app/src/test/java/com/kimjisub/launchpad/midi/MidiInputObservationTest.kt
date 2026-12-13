package com.kimjisub.launchpad.midi

import com.kimjisub.launchpad.midi.MidiConnectionStatus.Phase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import android.os.SystemClock
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic

class MidiInputObservationTest {
    @Test fun idleRemainsNeutralAndFirstPadLatchesUntilReconnect() {
        val input = MidiInputObservation(100)
        assertEquals(Phase.WAITING, input.phase(20_099))
        assertEquals(Phase.WAITING_LONG, input.phase(20_100))
        input.pad(3, 4)
        assertEquals(Phase.INPUT, input.phase(90_000))
        assertEquals(Phase.WAITING, MidiInputObservation(90_000).phase(90_001))
    }

    @Test fun outOfGridInputsDoNotConfirmAPad() {
        val input = MidiInputObservation(0)
        input.pad(-1, 3)
        input.pad(8, 3)
        input.pad(3, 8)
        assertEquals(Phase.WAITING, input.phase(5))
    }

    @Test fun devicesDoNotShareInput() {
        val first = MidiInputObservation(0)
        val second = MidiInputObservation(0)
        first.pad(0, 0)
        assertEquals(Phase.INPUT, first.phase(2))
        assertEquals(Phase.WAITING, second.phase(2))
    }
    @Test fun eachPressPulsesBrieflyButInputStatusStaysLatched() {
        mockkStatic(SystemClock::class)
        try {
            var now = 1000L
            every { SystemClock.elapsedRealtime() } answers { now }
            val input = MidiInputObservation(0)
            assertFalse(input.active(now))
            input.pad(0, 0)
            assertTrue(input.active(now))
            assertTrue(input.active(now + 349))
            assertFalse(input.active(now + 350))
            assertEquals(Phase.INPUT, input.phase(now + 10_000))
            now += 1000
            input.pad(1, 1)
            assertTrue(input.active(now))
            assertFalse(input.active(now + 350))
            input.pad(-1, 0)
            assertFalse(input.active(now + 350))
        } finally { unmockkStatic(SystemClock::class) }
    }
}
