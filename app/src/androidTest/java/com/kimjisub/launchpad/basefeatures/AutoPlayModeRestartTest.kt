package com.kimjisub.launchpad.basefeatures

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.viewmodel.PlayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Holds both taps in one main-thread task so the old run finishes after the new mode is chosen. */
@RunWith(AndroidJUnit4::class)
class AutoPlayModeRestartTest : PlaybackScreenTest() {
    private fun immediateRestart(mode: PlayMode) {
        File(screen.pack(), "autoPlay").writeText("delay 500\ntouch 1 1\ndelay 60000\n")
        screen.openPlay()
        val vm = screen.vm()
        screen.onMain { vm.switchPlayMode(PlayMode.None); vm.switchPlayMode(mode) }
        screen.await("The first run did not start") {
            screen.onMain { vm.autoPlayRunner!!.active && vm.autoPlayProgress > 0 }
        }
        SystemClock.sleep(50)
        repeat(3) {
            screen.onMain {
                vm.switchPlayMode(PlayMode.None)
                vm.switchPlayMode(mode)
                // Hold delivery briefly, as when the screen stalls between two taps.
                SystemClock.sleep(50)
            }
            SystemClock.sleep(100)
            try {
                screen.onMain {
                    assertTrue("The new run must keep playing", vm.autoPlayRunner!!.active)
                    assertEquals("Old completion must not clear the chosen mode", mode, vm.playMode)
                    if (mode != PlayMode.AutoPlay) {
                        assertEquals(Channel.GUIDE, vm.channelManager.get(0, 0)?.channel)
                    }
                }
            } finally {
                if (it == 0) screen.capture("immediate-restart-${mode.name}")
            }
        }
        screen.onMain { vm.switchPlayMode(PlayMode.None) }
        screen.await("Stopping must leave no active run") { screen.onMain { !vm.autoPlayRunning } }
        screen.onMain { assertEquals(PlayMode.None, vm.playMode) }
    }

    @Test fun autoplayRestartKeepsTheSelectedMode() = immediateRestart(PlayMode.AutoPlay)
    @Test fun timedGuideRestartKeepsTheModeAndGuides() = immediateRestart(PlayMode.GuidePlay)
    @Test fun stepRestartKeepsTheModeAndGuides() = immediateRestart(PlayMode.StepPractice)
}
