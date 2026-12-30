package com.kimjisub.launchpad.basefeatures

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.viewmodel.PlayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The open play menu in windows of different shapes: every control is whole on screen without scrolling,
 * at least 48 dp each way, clear of every other and of the system bars, and a notice shown while the menu
 * is open covers none of them. On a phone's usual shape the pads stay where they are and uncovered.
 */
@RunWith(AndroidJUnit4::class)
class PlayMenuPlacementTest : PlaybackScreenTest() {

    @Test fun phone() = inWindow("phone", 1080 to 2400, 420, padsStay = true)
    @Test fun smallPhone() = inWindow("small-phone", 720 to 1280, 320)
    @Test fun wideTablet() = inWindow("tablet-16-10", 1600 to 2560, 320, padsStay = true)
    @Test fun squareTablet() = inWindow("tablet-4-3", 1536 to 2048, 320)
    // Nearly square: DisplaySettings refuses an exact square, which PlayMenuLayoutTest covers instead.
    @Test fun unfoldedPhone() = inWindow("unfolded", 1400 to 1440, 320)
    @Test fun splitWindow() = inWindow("split", 960 to 1200, 320)

    @Test fun portrait() {
        DisplaySettings.OrientationOverride(screen.device, screen.context).use { display ->
            screen.openPlay()
            val activity = screen.resumed()
            screen.onMain { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            display.show(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            screen.await("The play screen did not turn to portrait") {
                screen.onMain { activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
            }
            Thread.sleep(1000)
            checkMenu("portrait")
        }
    }

    /** Free play turns the chosen mode off, and a press on the pads closes the menu without playing. */
    @Test fun freePlayTurnsAModeOffAndAPressOutsideClosesTheMenu() {
        screen.openPlay()
        val vm = screen.vm()
        screen.options()
        screen.click(By.res("play_mode_StepPractice"))
        screen.await("Step practice did not start and close the menu") {
            screen.onMain { vm.playMode == PlayMode.StepPractice && !vm.isOptionWindowVisible }
        }
        screen.options()
        screen.click(By.res("play_mode_free"))
        screen.await("Free play did not turn step practice off and close the menu") {
            screen.onMain { vm.playMode == PlayMode.None && !vm.isOptionWindowVisible }
        }
        val plays = audio.plays.size
        screen.options()
        screen.tapPad(0)
        screen.await("A press on the pads did not close the menu") { screen.onMain { !vm.isOptionWindowVisible } }
        assertEquals("The press that closed the menu played a pad", plays, audio.plays.size)
        screen.options()
        screen.click(By.res("menu_close"))
        screen.await("Close did not close the menu") { screen.onMain { !vm.isOptionWindowVisible } }
    }

    private fun inWindow(name: String, size: Pair<Int, Int>, density: Int, padsStay: Boolean = false) {
        DisplaySettings.withPhoneDisplay(screen.device, size, density) {
            screen.openPlay()
            val pads = screen.padBounds()
            checkMenu(name)
            if (padsStay) {
                assertEquals("The pads moved for the menu", pads, screen.padBounds())
                val controls = controls()
                for (pad in pads) for ((control, bounds) in controls) assertFalse("$control $bounds covers a pad $pad", Rect.intersects(pad, bounds))
            }
            screen.close()
        }
    }

    private fun controls(): Map<String, Rect> {
        val switches = listOf(
            R.string.led, R.string.feedbackLight, R.string.traceLog, R.string.record, R.string.hideUI, R.string.watermark,
            R.string.play_menu_pro_light,
        ).map { "play_option_$it" }
        val modes = PlayMode.entries.map { if (it == PlayMode.None) "play_mode_free" else "play_mode_$it" }
        return (listOf("menu_pack_title", "menu_close", "menu_quit", "play_help") + modes + switches)
            .associateWith { screen.node(By.res(it)).visibleBounds }
    }

    private fun checkMenu(name: String) {
        screen.options()
        // The pads may still be moving aside.
        Thread.sleep(500)
        val density = screen.onMain { screen.resumed().resources.displayMetrics.density }
        val controls = controls()
        screen.capture("menu-placement-$name")
        println("Play menu in $name: $controls")
        val safe = screen.onMain {
            val decor = screen.resumed().window.decorView
            val bars = ViewCompat.getRootWindowInsets(decor)!!
                .getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            screen.bounds(decor).let { Rect(it.left + bars.left, it.top + bars.top, it.right - bars.right, it.bottom - bars.bottom) }
        }
        val least = 48 * density - 1
        for ((control, bounds) in controls) {
            assertTrue("$control $bounds is under a system bar or the cutout, outside $safe", safe.contains(bounds))
            assertTrue("$control $bounds is smaller than 48 dp", bounds.width() >= least && bounds.height() >= least)
        }
        val entries = controls.entries.toList()
        for (i in entries.indices) for (other in entries.drop(i + 1)) {
            assertFalse("${entries[i]} overlaps $other", Rect.intersects(entries[i].value, other.value))
        }

        screen.onMain { screen.vm().uiCallback!!.showToast(R.string.copied) }
        var notice = Rect()
        screen.await("The notice did not show") {
            val now = screen.onMain {
                val text = screen.resumed().findViewById<View>(com.google.android.material.R.id.snackbar_text)
                if (text?.isShown == true) screen.bounds(text.parent.parent as View) else Rect()
            }
            // At rest, once it has slid in.
            (!now.isEmpty && now == notice).also { notice = now }
        }
        screen.capture("menu-placement-$name-notice")
        for ((control, bounds) in controls()) assertFalse("The notice $notice covers $control $bounds", Rect.intersects(notice, bounds))
    }
}
