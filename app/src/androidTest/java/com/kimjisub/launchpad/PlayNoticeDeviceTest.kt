package com.kimjisub.launchpad

import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.basefeatures.FeatureScreen
import com.kimjisub.launchpad.activity.PlayActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.regex.Pattern

/** Notices must leave the menu usable before their normal timeout expires. */
@RunWith(AndroidJUnit4::class)
class PlayNoticeDeviceTest : BaseUITest() {
    private data class NoticeSnapshot(val bounds: Rect, val complete: Boolean, val liveRegion: Int, val details: String)

    private fun screenBounds(view: View): Rect {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
    }

    private fun openNoticePack() {
        // The pack-list helper taps the left-hand Play flag; that belongs on the right in RTL.
        // These checks start at the play screen, independently of the pack list's layout.
        launchApp(Intent(context, PlayActivity::class.java)
            .putExtra("path", TestUniPack.folder(context).path)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertTrue("Play screen did not open", waitForPlayScreen())
    }

    private fun openNoticeMenu() {
        val screen = FeatureScreen()
        val vm = screen.vm()
        if (!screen.onMain { vm.isOptionWindowVisible }) device.pressBack()
        var previous: Rect? = null
        assertTrue("Menu did not finish opening", waitUntil(5000L) {
            val panel = device.findObject(By.res("play_options"))
            val bounds = panel?.visibleBounds
            val stable = bounds != null && !bounds.isEmpty && bounds == previous
            previous = bounds?.let(::Rect)
            stable && screen.onMain { vm.isOptionWindowVisible }
        })
    }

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

    /** The whole notice frame on screen. */
    private fun noticeOnScreen(activity: Activity): Rect {
        val bar = activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text).parent.parent as View
        return IntArray(2).also(bar::getLocationOnScreen).let { (x, y) -> Rect(x, y, x + bar.width, y + bar.height) }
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
        openNoticePack()
        openNoticeMenu()
        val screen = FeatureScreen()
        val vm = screen.vm()
        val activity = screen.resumed()
        val panel = device.findObject(By.res("play_options")).visibleBounds
        // Autoplay results lie over the menu instead (AutoMappingDeviceTest); "copied" is the shared notice left.
        for (message in listOf(R.string.copied)) {
            val expected = str(message)
            screen.onMain { vm.uiCallback!!.showToast(message) }
            assertTrue("Notice missing: $expected", waitUntil(5000L) {
                screen.onMain {
                    readyNotice(activity, expected) != null
                }
            })
            val bar = screen.onMain {
                val text = activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
                screenBounds(text.parent.parent as View)
            }
            val currentPanel = device.findObject(By.res("play_options")).visibleBounds
            assertTrue("Shared notice overlaps menu: $expected, $bar, $currentPanel", bar.right <= panel.left ||
                bar.left >= panel.right || currentPanel.bottom <= bar.top)
        }
        takeScreenshot("play_notice_shared_notices")
    }

    /** The lowest menu label shown whole in [panel], with its bounds. */
    private fun lowestWholeLabel(panel: Rect): Pair<String, Rect> {
        val labels = device.findObject(By.res("play_options"))!!.findObjects(By.text(Pattern.compile(".+")))
        // A label cut by the panel's bottom edge ends exactly there; the labels above it end higher.
        val label = labels.filter { it.visibleBounds.height() > 0 && it.visibleBounds.bottom < panel.bottom }
            .maxByOrNull { it.visibleBounds.bottom }
        assertTrue("No menu label is shown whole in $panel", label != null)
        return label!!.text to label.visibleBounds
    }

    private fun menuLabel(text: String): UiObject2? =
        device.findObject(By.res("play_options"))?.findObject(By.text(text))

    private fun checkNotice(name: String, size: Pair<Int, Int>?, density: Int, language: String, scale: Float) {
        val check = {
            val oldLanguage = AppLanguage.get()
            val oldScale = device.executeShellCommand("settings get system font_scale").trim()
            try {
                device.executeShellCommand("settings put system font_scale $scale")
                AppLanguage.set(language)
                launchToMainScreen()
                openNoticePack()
                openNoticeMenu()
                val screen = FeatureScreen()
                val activity = screen.resumed()
                val vm = screen.vm()
                val panelBefore = device.findObject(By.res("play_options")).visibleBounds
                val lowestRow = lowestWholeLabel(panelBefore)
                screen.onMain { vm.uiCallback!!.showToast(R.string.autoPlayRestored) }
                assertTrue("Notice missing", waitUntil(5000L) {
                    screen.onMain { readyNotice(activity) != null }
                })
                // Without room beside the menu the notice lies over its bottom and the rows move up
                // clear of it, after it is laid out. The row that was lowest must end above it.
                var rowAfter: Rect? = null
                val rowClear = waitUntil(1000L) {
                    val bar = screen.onMain {
                        screenBounds(activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text).parent.parent as View)
                    }
                    rowAfter = menuLabel(lowestRow.first)?.visibleBounds
                    bar.right <= panelBefore.left || bar.left >= panelBefore.right || rowAfter?.let { it.bottom <= bar.top } == true
                }
                val panel = device.findObject(By.res("play_options")).visibleBounds
                val result = screen.onMain {
                    val text = activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
                    val bar = text.parent.parent as View
                    val bounds = screenBounds(bar)
                    val layout = text.layout
                    val complete = layout != null && layout.lineCount > 0 && (0 until layout.lineCount).all { layout.getEllipsisCount(it) == 0 } &&
                        layout.getLineEnd(layout.lineCount - 1) >= text.length() &&
                        layout.getLineBottom(layout.lineCount - 1) <= text.height - text.compoundPaddingTop - text.compoundPaddingBottom
                    val params = bar.layoutParams as ViewGroup.MarginLayoutParams
                    val root = activity.findViewById<View>(android.R.id.content)
                    val insets = ViewCompat.getRootWindowInsets(root)?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                    NoticeSnapshot(bounds, complete, bar.accessibilityLiveRegion,
                        "root=${screenBounds(root)} margins=${params.leftMargin},${params.rightMargin},${params.bottomMargin} gravity=${(params as? FrameLayout.LayoutParams)?.gravity} insets=$insets")
                }
                takeScreenshot("play_notice_$name")
                println("Notice $name: panel=$panel bar=${result.bounds} complete=${result.complete} liveRegion=${result.liveRegion} ${result.details} navigation=${device.executeShellCommand("settings get secure navigation_mode").trim()}")
                assertTrue("Notice covers the menu's lowest row ${lowestRow.first} (${lowestRow.second} -> $rowAfter): $result, $panel", rowClear)
                assertTrue("Notice text is truncated", result.complete)
                assertEquals("The screen reader must still announce the notice", View.ACCESSIBILITY_LIVE_REGION_POLITE, result.liveRegion)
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
                openNoticePack()
                openNoticeMenu()
                val screen = FeatureScreen()
                val vm = screen.vm()
                val activity = screen.resumed()
                screen.onMain { vm.uiCallback!!.showToast(R.string.autoPlayRestored) }
                var text: TextView? = null
                fun barBounds(): Rect = screen.onMain {
                    val shown = activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
                    if (text == null) text = shown
                    assertTrue("A different notice replaced the original", text === shown && shown.isShown)
                    screenBounds(shown.parent.parent as View)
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
                val fullWidth = screen.onMain { activity.window.decorView.width }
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
                    // The menu exposes its switch rows by tag. Swipe one step at a time: on Android 16
                    // the panel scrolls but sends no scroll event, so scrollUntil stops after one swipe.
                    // The panel reaches under the notice, which takes touches there, so swipe above it.
                    val recordRow = By.res("play_option_${R.string.record}").hasDescendant(By.checkable(true))
                    var row: UiObject2? = device.findObject(recordRow)
                    repeat(10) {
                        if (row?.visibleBounds?.let { it.bottom <= bar.top } != true) {
                            device.swipe(panel.centerX(), bar.top - 40, panel.centerX(), panel.top + (bar.top - panel.top) / 3, 20)
                            row = device.wait(Until.findObject(recordRow), 500L)
                        }
                    }
                    assertTrue("The last menu row cannot be scrolled above the notice: row=${row?.visibleBounds} panel=$panel bar=$bar",
                        row?.visibleBounds?.let { it.bottom <= bar.top } == true)
                    // A press while the list still glides, or springs back from its end, only stops it, notice or not.
                    // Springing back leaves the row's bounds as they are, so they have to hold for a while.
                    var still: Rect? = null
                    var stillSince = 0L
                    val atRest = waitUntil(5000L) {
                        val now = device.findObject(recordRow)?.visibleBounds
                        if (now != still) {
                            still = now
                            stillSince = SystemClock.uptimeMillis()
                        }
                        now != null && SystemClock.uptimeMillis() - stillSince >= LIST_REST_MS
                    }
                    assertTrue("The menu did not come to rest: row=$still", atRest)
                    val pressed = still!!
                    val notice = barBounds()
                    assertTrue("The last menu row came to rest under the notice: row=$pressed notice=$notice", pressed.bottom <= notice.top)
                    val wasRecording = screen.onMain { vm.scbRecord.checked }
                    device.click(pressed.centerX(), pressed.centerY())
                    assertTrue("The last row did not take the tap: row=$pressed notice=$notice", waitUntil(2000L) {
                        screen.onMain { vm.scbRecord.checked != wasRecording }
                    })
                    takeScreenshot("play_notice_last_row_above_notice")
                } finally {
                    screen.onMain { activity.window.setLayout(previousWidth, previousHeight) }
                }
                assertTrue("The activity window did not grow back", waitUntil(5000L) {
                    screen.onMain { activity.window.decorView.width == fullWidth }
                })
                assertTrue("Growing the window did not move the same notice beside the menu: ${barBounds()} beside=$beside",
                    waitUntil(2000L) { barBounds().width() <= beside.width() })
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
                openNoticePack()
                openNoticeMenu()
                val screen = FeatureScreen()
                val selector = By.text(str(R.string.autoPlayRestore))
                val restore = device.findObject(selector) ?: device.findObject(By.res("play_options"))
                    ?.scrollUntil(Direction.DOWN, Until.findObject(selector))
                assertTrue("Restore row missing", restore != null)
                val activity = screen.resumed()
                // Restore the way a player does: the pressed row comes wholly into view before its confirmation.
                restore!!.click()
                val apply = device.wait(Until.findObject(By.text(str(R.string.autoPlayRestoreApply))), 5000L)
                assertTrue("Restore confirmation missing", apply != null)
                apply!!.click()
                assertTrue("Restore notice did not appear", waitUntil(5000L) {
                    screen.onMain { readyNotice(activity) != null }
                })
                // The notice lies over the menu's bottom and the rows move up above it: press Restore where it is now.
                val notice = screen.onMain { noticeOnScreen(activity) }
                var bounds = Rect()
                assertTrue("Restore row did not settle above the notice $notice", waitUntil(1000L) {
                    val now = device.findObject(selector)?.visibleBounds ?: return@waitUntil false
                    (now == bounds && now.centerY() < notice.top).also { bounds = now }
                })
                // Nothing slow between the notice appearing and the tap: the notice hides after a few seconds.
                assertTrue("Notice must still be showing when restore is pressed", screen.onMain {
                    readyNotice(activity) != null
                })
                // A physical tap, with no helper that waits for the notice to disappear.
                device.click(bounds.centerX(), bounds.centerY())
                println("Restore tap bounds: $bounds")
                assertEquals(original, File(root, "autoPlay").readText())
                assertTrue("Restore was covered by the notice", device.wait(
                    Until.hasObject(By.text(str(R.string.autoPlayRestoreConfirm))), 2000L,
                ))
                takeScreenshot("play_notice_restore_confirmation")
            } finally {
                AppLanguage.set(language)
            }
        }
    }

    private companion object {
        /** On a Galaxy S22+ (Android 16) a press stopped missing the row about 0.3 s after the swipe ended. */
        const val LIST_REST_MS = 1000L
    }
}
