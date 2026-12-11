package com.kimjisub.launchpad.basefeatures

import android.os.SystemClock
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel
import com.kimjisub.launchpad.viewmodel.PlayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Real pad input must satisfy the current step before a later note can be guided. */
class PracticeInputTest : PlaybackScreenTest() {
    private fun hints(): Set<Int> = screen.onMain {
        (0 until 64).filter {
            screen.vm().channelManager.get(it / 8, it % 8)?.channel == Channel.GUIDE
        }.toSet()
    }

    private fun expectHints(vararg pads: Int) {
        screen.await("Expected ${pads.toSet()} guide pads, got ${hints()}") { hints() == pads.toSet() }
    }

    @Test fun openingPlaybackWakesASleepingPhone() {
        screen.device.sleep()
        assertFalse("The launch must begin with the phone asleep", screen.device.isScreenOn)
        screen.openPlay()
        assertTrue("Opening playback must wake the display", screen.device.isScreenOn)
        screen.capture("playback-wakes-sleeping-phone")
    }

    @Test fun theSamePadOnAnotherChainDoesNotSatisfyTheShownStep() {
        val pack = screen.pack()
        File(pack, "keySound").writeText("1 1 1 silence.wav\n1 2 1 silence.wav\n2 1 1 silence.wav\n")
        File(pack, "keyLED").listFiles().orEmpty().forEach { it.delete() }
        File(pack, "autoPlay").writeText("t 1 1\nd 1000\nt 2 1\n")
        screen.openPlay()
        screen.chooseOption(R.string.stepPractice)
        expectHints(0)
        val runner = screen.onMain { screen.vm().autoPlayRunner!! }
        // Hold only the consumer while the real screen queues a chain selection and a pad press.
        // This makes the input-before-next-loop ordering deterministic without replacing input.
        val consumer = requireNotNull(runner.javaClass.getDeclaredField("suspensionLock").apply {
            isAccessible = true
        }.get(runner))
        synchronized(consumer) {
            val other = chainButton(1)
            screen.device.click(other.x, other.y)
            screen.await("The second chain was not selected") { screen.onMain { screen.vm().chain.value == 1 } }
            pressPad(0)
        }
        screen.await("The runner did not request a return to the guided chain") {
            screen.onMain {
                screen.vm().channelManager.get(-1, PlayActivityViewModel.CHAIN_INDEX_OFFSET)?.channel == Channel.GUIDE
            }
        }
        val first = chainButton(0)
        screen.device.click(first.x, first.y)
        screen.await("The first chain was not selected again") { screen.onMain { screen.vm().chain.value == 0 } }
        try {
            expectHints(0)
        } finally {
            screen.capture("practice-wrong-chain-after-return")
        }
        pressPad(0)
        expectHints(8)
    }

    @Test fun wrongPadsKeepTheCurrentNoteAndEveryRemainingChordMember() {
        val pack = screen.pack()
        File(pack, "keySound").writeText(buildString {
            for (x in 1..8) for (y in 1..8) append("1 $x $y silence.wav\n")
        })
        File(pack, "keyLED").listFiles().orEmpty().forEach { it.delete() }
        File(pack, "autoPlay").writeText(
            "o 2 1\nf 2 1\nd 1000\no 8 1\no 8 5\nf 8 1\nf 8 5\nd 1000\nt 3 3\n",
        )
        screen.openPlay()
        screen.chooseOption(R.string.stepPractice)
        expectHints(8)
        val firstProgress = screen.onMain { screen.vm().autoPlayProgress }
        pressPad(0)
        SystemClock.sleep(200)
        assertEquals(setOf(8), hints())
        assertEquals(firstProgress, screen.onMain { screen.vm().autoPlayProgress })
        screen.capture("practice-wrong-pad-retains-first-note")
        pressPad(8)
        expectHints(56, 60)
        val chordProgress = screen.onMain { screen.vm().autoPlayProgress }
        pressPad(56)
        expectHints(60)
        pressPad(0)
        pressPad(56)
        SystemClock.sleep(200)
        assertEquals("Wrong and repeated pads must not complete the remaining chord member", setOf(60), hints())
        assertEquals(chordProgress, screen.onMain { screen.vm().autoPlayProgress })
        screen.capture("practice-wrong-pad-retains-unplayed-chord-member")
        pressPad(60)
        expectHints(18)
        assertTrue(screen.onMain { screen.vm().autoPlayProgress > chordProgress })
        pressPad(18)
        screen.await("The final correct pad did not finish practice") {
            screen.onMain { screen.vm().playMode == PlayMode.None }
        }
        assertTrue(hints().isEmpty())
    }
}
