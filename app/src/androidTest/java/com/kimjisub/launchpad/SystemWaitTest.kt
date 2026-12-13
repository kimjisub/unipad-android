package com.kimjisub.launchpad

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * When the waits in [DisplayOverlays] give up. Times are milliseconds after the overlay command,
 * with the limits those waits use: ten seconds unchanged, five minutes in all, reads counted up to
 * two seconds each.
 */
@RunWith(AndroidJUnit4::class)
class SystemWaitTest {
    private fun wait() = SystemWait(start = 0, quietMs = 10_000, limitMs = 300_000, stallMs = 2_000)

    /**
     * The restore that failed on a busy Android 13 emulator: the first read began a second after
     * the command and its `dumpsys` did not return for 17.7 seconds, still showing three-button
     * navigation; the system switched to gesture navigation 18.7 seconds after the command. A
     * deadline of ten seconds from the command gave up on that one read.
     */
    @Test fun aReadTheDeviceDidNotAnswerDoesNotUseUpTheWait() {
        val wait = wait()
        assertFalse(wait.describe(18_750), wait.giveUpAfter("mode=0", readStart = 1_000, readEnd = 18_750))
        assertTrue(wait.describe(18_750), "the state unchanged for the last 3000ms" in wait.describe(18_750))
        assertTrue(wait.describe(18_750), "15750ms of it in reads" in wait.describe(18_750))
        assertFalse(wait.giveUpAfter("mode=2", readStart = 18_850, readEnd = 18_950))
    }

    @Test fun aStateThatStaysTheSameGivesUpAfterTenSecondsOfAnsweredReads() {
        val wait = wait()
        var now = 0L
        var gaveUp = false
        while (!gaveUp) {
            val readStart = now + 100
            now = readStart + 100
            gaveUp = wait.giveUpAfter("mode=0", readStart, now)
        }
        assertEquals(10_000L, now)
    }

    @Test fun readsTheDeviceAnsweredSlowlyStillCountTwoSecondsEach() {
        val wait = wait()
        var now = 0L
        val gaveUp = (1..5).map {
            val readStart = now + 100
            now = readStart + 30_000
            wait.giveUpAfter("mode=0", readStart, now)
        }
        assertEquals(listOf(false, false, false, false, true), gaveUp)
        assertTrue(wait.describe(now), "140000ms of it in reads" in wait.describe(now))
    }

    @Test fun aChangeStartsTheTenSecondsAgain() {
        val wait = wait()
        assertFalse(wait.giveUpAfter("mode=0", 0, 9_000))
        assertFalse(wait.giveUpAfter("mode=2 bar=[0, 996, 2400, 1080]", 9_100, 9_200))
        assertTrue(wait.changed)
        assertFalse(wait.giveUpAfter("mode=2 bar=[0, 996, 2400, 1080]", 18_000, 19_000))
        assertFalse(wait.changed)
        assertTrue(wait.giveUpAfter("mode=2 bar=[0, 996, 2400, 1080]", 19_100, 19_200))
    }

    @Test fun aStateThatKeepsChangingGivesUpAtFiveMinutes() {
        val wait = wait()
        var now = 0L
        var reads = 0
        var gaveUp = false
        while (!gaveUp) {
            val readStart = now + 400
            now = readStart + 100
            gaveUp = wait.giveUpAfter(if (reads++ % 2 == 0) "taskbar" else "no taskbar", readStart, now)
        }
        assertEquals(300_000L, now)
    }
}
