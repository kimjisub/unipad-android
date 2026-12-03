package com.kimjisub.launchpad

import android.app.Activity
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.basefeatures.FeatureScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Notices must leave the menu usable before their normal timeout expires. */
@RunWith(AndroidJUnit4::class)
class PlayNoticeDeviceTest : BaseUITest() {
    /** Wait for the notice's entrance too: a tap before it arrives would miss the regression. */
    private fun readyNotice(activity: Activity, expected: String? = null): TextView? {
        val text = activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text) ?: return null
        val bar = text.parent.parent as View
        val visible = Rect()
        return text.takeIf {
            it.isShown && it.height > 0 && it.alpha >= 0.99f && bar.alpha >= 0.99f &&
                bar.translationY == 0f && bar.getGlobalVisibleRect(visible) && visible.height() == bar.height &&
                (expected == null || it.text.toString() == expected)
        }
    }

    @Test
    fun nativePhoneNoticeLeavesTheMenuClear() = checkNotice("native_phone", null, 0, "ko", 1f)

    @Test
    fun shortPhoneNoticeLeavesTheMenuClear() = checkNotice("short_phone", 1080 to 1920, 480, "ko", 1f)

    @Test
    fun largeGermanTextWrapsWithoutCoveringTheMenu() = checkNotice("large_german", 1080 to 1920, 480, "de", 2f)

    @Test
    fun narrowWindowKeepsTheMenuAboveTheNotice() = checkNotice("narrow_window", 960 to 1080, 480, "de", 2f)

    @Test
    fun tabletNoticeLeavesTheMenuClear() = checkNotice("tablet", 1600 to 2560, 320, "de", 1f)

    @Test
    fun rightToLeftMenuAlsoStaysClear() = checkNotice("arabic", 1080 to 1920, 480, "ar", 1f)

    @Test
    fun everySharedNoticeLeavesTheMenuClear() {
        launchToMainScreen()
        openTestPackInPlay()
        openPlayOptions()
        val screen = FeatureScreen()
        val vm = screen.vm()
        val activity = screen.resumed()
        val panel = device.findObject(By.res("play_options")).visibleBounds
        for (message in listOf(R.string.autoMappingSaved, R.string.autoMappingFailed,
            R.string.autoPlayRestored, R.string.autoPlayRestoreFailed, R.string.copied,
            R.string.traceLogClear, R.string.playback_audio_unavailable)) {
            val expected = str(message)
            screen.onMain { vm.uiCallback!!.showToast(message) }
            assertTrue("Notice missing: $expected", waitUntil(5000L) {
                screen.onMain {
                    readyNotice(activity, expected) != null
                }
            })
            val bar = screen.onMain {
                val text = activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
                Rect().also { (text.parent.parent as View).getGlobalVisibleRect(it) }
            }
            val currentPanel = device.findObject(By.res("play_options")).visibleBounds
            assertTrue("Shared notice overlaps menu: $expected, $bar, $currentPanel", bar.right <= panel.left ||
                bar.left >= panel.right || currentPanel.bottom <= bar.top)
        }
        takeScreenshot("play_notice_shared_notices")
    }

    private fun checkNotice(name: String, size: Pair<Int, Int>?, density: Int, language: String, scale: Float) {
        val check = {
            val oldLanguage = AppLanguage.get()
            val oldScale = device.executeShellCommand("settings get system font_scale").trim()
            try {
                device.executeShellCommand("settings put system font_scale $scale")
                AppLanguage.set(language)
                launchToMainScreen()
                openTestPackInPlay()
                openPlayOptions()
                val screen = FeatureScreen()
                val activity = screen.resumed()
                val vm = screen.vm()
                val panelBefore = device.findObject(By.res("play_options")).visibleBounds
                screen.onMain { vm.uiCallback!!.showToast(R.string.autoPlayRestored) }
                assertTrue("Notice missing", waitUntil(5000L) {
                    screen.onMain { readyNotice(activity) != null }
                })
                val panel = device.findObject(By.res("play_options")).visibleBounds
                val result = screen.onMain {
                    val text = activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
                    val bar = text.parent.parent as View
                    val bounds = Rect().also { bar.getGlobalVisibleRect(it) }
                    val layout = text.layout
                    val complete = layout != null && layout.lineCount > 0 && (0 until layout.lineCount).all { layout.getEllipsisCount(it) == 0 } &&
                        layout.getLineEnd(layout.lineCount - 1) >= text.length() &&
                        layout.getLineBottom(layout.lineCount - 1) <= text.height - text.compoundPaddingTop - text.compoundPaddingBottom
                    Triple(bounds, complete, bar.accessibilityLiveRegion)
                }
                takeScreenshot("play_notice_$name")
                println("Notice $name: panel=$panel bar=${result.first} complete=${result.second} liveRegion=${result.third} navigation=${device.executeShellCommand("settings get secure navigation_mode").trim()}")
                assertTrue("Notice covers the menu: $result, $panel", result.first.right <= panelBefore.left ||
                    result.first.left >= panelBefore.right || panel.bottom <= result.first.top)
                assertTrue("Notice text is truncated", result.second)
                assertEquals("The screen reader must still announce the notice", View.ACCESSIBILITY_LIVE_REGION_POLITE, result.third)
            } finally {
                device.executeShellCommand(if (oldScale == "null") "settings delete system font_scale" else "settings put system font_scale $oldScale")
                AppLanguage.set(oldLanguage)
            }
        }
        if (size == null) check() else DisplaySettings.withPhoneDisplay(device, size, density, check)
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun openingClosingAndResizingRepositionsTheSameNotice() {
        DisplaySettings.withPhoneDisplay(device, 1080 to 1920, 480) {
            val previousTimeout = device.executeShellCommand("settings get secure accessibility_non_interactive_ui_timeout_ms").trim()
            try {
                // Use Android's real accessibility timeout to keep the same notice alive across
                // display transitions. The restore-tap regression above uses the normal timeout.
                device.executeShellCommand("settings put secure accessibility_non_interactive_ui_timeout_ms 60000")
                launchToMainScreen()
                openTestPackInPlay()
                openPlayOptions()
                val screen = FeatureScreen()
                val vm = screen.vm()
                val activity = screen.resumed()
                screen.onMain { vm.uiCallback!!.showToast(R.string.autoPlayRestored) }
                var text: TextView? = null
                fun barBounds(): Rect = screen.onMain {
                    val shown = activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
                    if (text == null) text = shown
                    assertTrue("A different notice replaced the original", text === shown && shown.isShown)
                    Rect().also { (shown.parent.parent as View).getGlobalVisibleRect(it) }
                }
                assertTrue(waitUntil(5000L) {
                    screen.onMain { readyNotice(activity) != null }
                })
                val beside = barBounds()
                screen.onMain { vm.toggleOptionWindow(false) }
                assertTrue("Closing the menu did not restore the notice width", waitUntil(2000L) { barBounds().width() > beside.width() })
                screen.onMain { vm.toggleOptionWindow(true) }
                assertTrue("Opening the menu did not move the existing notice", waitUntil(2000L) { barBounds().width() <= beside.width() })
                takeScreenshot("play_notice_menu_reopened")
                val previousWidth = screen.onMain { activity.window.attributes.width }
                val previousHeight = screen.onMain { activity.window.attributes.height }
                val narrowWidth = screen.onMain { (360 * activity.resources.displayMetrics.density).toInt() }
                try {
                    screen.onMain { activity.window.setLayout(narrowWidth, ViewGroup.LayoutParams.MATCH_PARENT) }
                    assertTrue("The activity window did not resize", waitUntil(5000L) {
                        screen.onMain { activity.window.decorView.width == narrowWidth }
                    })
                    val panel = device.wait(Until.findObject(By.res("play_options")), 5000L)!!.visibleBounds
                    val bar = barBounds()
                    takeScreenshot("play_notice_resized_narrow")
                    assertTrue("Resizing did not move the menu above the same notice: $panel $bar", panel.bottom <= bar.top)
                    val record = By.text(str(R.string.record))
                    val row = device.findObject(By.res("play_options"))
                        .scrollUntil(Direction.DOWN, Until.findObject(record)) ?: device.findObject(record)
                    assertTrue("The last menu row cannot be scrolled above the notice", row != null && row.visibleBounds.bottom <= bar.top)
                    val wasRecording = screen.onMain { vm.scbRecord.checked }
                    row!!.click()
                    assertTrue("The notice took the last row's tap", waitUntil(2000L) {
                        screen.onMain { vm.scbRecord.checked != wasRecording }
                    })
                    takeScreenshot("play_notice_last_row_above_notice")
                } finally {
                    screen.onMain { activity.window.setLayout(previousWidth, previousHeight) }
                }
                assertTrue("Growing the window did not move the same notice beside the menu", waitUntil(2000L) { barBounds().width() <= beside.width() })
                takeScreenshot("play_notice_resized_wide")
            } finally {
                device.executeShellCommand(if (previousTimeout == "null") "settings delete secure accessibility_non_interactive_ui_timeout_ms"
                    else "settings put secure accessibility_non_interactive_ui_timeout_ms $previousTimeout")
            }
        }
    }

    @Test
    fun restoreCanBePressedWhileTheRestoredNoticeIsStillVisible() {
        DisplaySettings.withPhoneDisplay(device, 1080 to 1920, 480) {
            val language = AppLanguage.get()
            try {
                AppLanguage.set("ko")
                launchToMainScreen()
                val root = TestUniPack.folder(context)
                val original = "d 20\non 1 1\nd 50\non 2 1\n"
                File(root, "autoPlay").writeText("d 1000\nt 1 1\nd 100\nt 2 1\n")
                File(root, "autoPlay_previous").writeText(original)
                openTestPackInPlay()
                openPlayOptions()
                val screen = FeatureScreen()
                val selector = By.text(str(R.string.autoPlayRestore))
                val restore = device.findObject(selector) ?: device.findObject(By.res("play_options"))
                    ?.scrollUntil(Direction.DOWN, Until.findObject(selector))
                assertTrue("Restore row missing", restore != null)
                val bounds = restore!!.visibleBounds
                val activity = screen.resumed()
                val vm = screen.vm()
                screen.onMain { vm.restoreAutoPlay() }
                assertTrue("Restore notice did not appear", waitUntil(5000L) {
                    screen.onMain { readyNotice(activity) != null }
                })
                assertEquals(original, File(root, "autoPlay").readText())
                println("Restore tap bounds: $bounds")
                takeScreenshot("play_notice_restore_visible")
                assertTrue("Notice must still be showing when restore is pressed", screen.onMain {
                    readyNotice(activity) != null
                })
                // A physical tap, with no helper that waits for the notice to disappear.
                device.click(bounds.centerX(), bounds.centerY())
                assertTrue("Restore was covered by the notice", device.wait(
                    Until.hasObject(By.text(str(R.string.autoPlayRestoreConfirm))), 2000L,
                ))
                takeScreenshot("play_notice_restore_confirmation")
            } finally {
                AppLanguage.set(language)
            }
        }
    }
}
