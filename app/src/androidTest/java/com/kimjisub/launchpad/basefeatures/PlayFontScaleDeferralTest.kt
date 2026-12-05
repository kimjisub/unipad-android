package com.kimjisub.launchpad.basefeatures

import android.app.Activity
import android.os.SystemClock
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.activity.cappedFontScale
import com.kimjisub.launchpad.ui.compose.PlayModeSelectorTags
import com.kimjisub.launchpad.viewmodel.PlayMode
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * The app draws text above 1.3x at 1.3x and recreates a screen when the system setting crosses that
 * cap. On the play screen that must wait while a recording or autoplay runs: the take and the
 * performance go on untouched (the screen meanwhile follows the system setting, as before the cap),
 * and the screen draws at the cap once they are stopped, with the same pack still open.
 */
@RunWith(AndroidJUnit4::class)
class PlayFontScaleDeferralTest : PlaybackScreenTest() {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var originalScale: String

    @Before fun saveFontScale() {
        originalScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        setSystemScale(1f)
    }

    @After fun restoreFontScale() {
        screen.device.executeShellCommand(if (originalScale == "null") "settings delete system font_scale"
            else "settings put system font_scale $originalScale")
    }

    @Test fun recordingKeepsTheScreenUntilItStops() {
        launchLoadedPlay()
        openOptions()
        compose.onNodeWithText(screen.text(R.string.record)).performScrollTo().performClick()
        compose.waitUntil(5_000) { screen.onMain { screen.vm().scbRecord.checked } }
        val (playing, vm) = current()

        raiseFontScaleAndCheckHeld(playing) { screen.vm().scbRecord.checked }
        screen.capture("font-cap-recording-held")

        screen.onMain { screen.vm().scbRecord.setChecked(false) }
        assertRecreatedAtTheCap(playing, vm)
        screen.capture("font-cap-after-recording")
    }

    @Test fun autoplayKeepsTheScreenUntilItStops() {
        // Long waits keep autoplay running through the change.
        File(screen.pack(), "autoPlay").writeText("delay 500\ntouch 1 1\ndelay 60000\ntouch 1 1\ndelay 60000\n")
        launchLoadedPlay()
        openOptions()
        compose.onNode(hasText(screen.text(R.string.autoPlay)) and hasAnyAncestor(hasTestTag(PlayModeSelectorTags.SELECTOR)))
            .performScrollTo().performClick()
        compose.waitUntil(10_000) { screen.onMain { screen.vm().playMode == PlayMode.AutoPlay } }
        val (playing, vm) = current()

        raiseFontScaleAndCheckHeld(playing) { screen.vm().playMode == PlayMode.AutoPlay }
        screen.capture("font-cap-autoplay-held")

        screen.onMain { screen.vm().scbAutoPlay.setChecked(false) }
        assertRecreatedAtTheCap(playing, vm)
        assertEquals(PlayMode.None, screen.onMain { screen.vm().playMode })
        screen.capture("font-cap-after-autoplay")
    }

    /** Raises the system setting past the cap while [running] holds and checks nothing was redrawn. */
    private fun raiseFontScaleAndCheckHeld(playing: Activity, running: () -> Boolean) {
        setSystemScale(2f)
        // Time for a recreation that must not happen to show.
        SystemClock.sleep(SETTLE_MS)
        compose.waitForIdle()
        assertSame("The play screen was recreated mid-performance", playing, screen.resumed())
        assertTrue("The performance stopped when the font size changed", screen.onMain(running))
        // Held back, the screen follows the system setting as it always has until it can be recreated.
        assertEquals("The held play screen did not take the system setting",
            2f, screen.onMain { playing.resources.configuration.fontScale }, 0.01f)
    }

    private fun assertRecreatedAtTheCap(playing: Activity, vm: PlayActivityViewModel) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (true) {
            val now = screen.resumed()
            val scale = screen.onMain { now.resources.configuration.fontScale }
            if (now !== playing && abs(scale - cappedFontScale(2f)) < 0.001f) break
            check(SystemClock.uptimeMillis() < deadline) { "The play screen did not take the cap after stopping: $scale" }
            SystemClock.sleep(100)
        }
        assertNotSame(playing, screen.resumed())
        assertSame("The open pack was not kept", vm, screen.vm())
        compose.waitUntil(10_000) { screen.onMain { screen.vm().uiLoaded && !screen.vm().unipackLoading } }
    }

    private fun current(): Pair<Activity, PlayActivityViewModel> = screen.resumed() to screen.vm()

    private fun setSystemScale(scale: Float) {
        screen.device.executeShellCommand("settings put system font_scale $scale")
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (abs(screen.context.resources.configuration.fontScale - scale) > 0.001f) {
            check(SystemClock.uptimeMillis() < deadline) { "System font scale $scale did not reach the app" }
            SystemClock.sleep(50)
        }
    }

    private fun launchLoadedPlay() {
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        compose.waitUntil(timeoutMillis = 10000) {
            screen.onMain { !screen.vm().unipackLoading && !screen.vm().soundLoadingActive && screen.vm().uiLoaded }
        }
    }

    private fun openOptions() {
        compose.onNodeWithContentDescription(screen.text(R.string.menu)).performClick()
        compose.waitForIdle()
    }

    private companion object {
        const val SETTLE_MS = 1_500L
        const val TIMEOUT_MS = 10_000L
    }
}
