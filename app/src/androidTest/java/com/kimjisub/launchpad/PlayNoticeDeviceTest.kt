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
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.basefeatures.FeatureScreen
import com.kimjisub.launchpad.activity.PlayActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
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
            val bounds = device.findObject(By.res("menu_close"))?.visibleBounds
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

    /** Everything in the open menu that takes a press, where it shows; what is scrolled away is left out. */
    private fun menuControls(): Map<String, Rect> {
        var controls = emptyMap<String, Rect>()
        assertTrue("The menu shows no controls", waitUntil(2000L) {
            controls = try {
                device.findObject(By.res("play_options"))?.findObjects(By.clickable(true)).orEmpty()
                    .associate { (it.resourceName ?: it.contentDescription ?: it.toString()) to it.visibleBounds }
                    .filterValues { !it.isEmpty }
            } catch (_: StaleObjectException) {
                emptyMap()
            }
            controls.isNotEmpty()
        })
        return controls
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
        for (message in listOf(R.string.autoMappingSaved, R.string.autoMappingFailed,
            R.string.autoPlayRestored, R.string.autoPlayRestoreFailed, R.string.copied,
            R.string.traceLogClear)) {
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
            val controls = menuControls()
            assertTrue("Shared notice covers a menu control: $expected, $bar, $controls",
                controls.values.none { Rect.intersects(it, bar) })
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
                openNoticePack()
                openNoticeMenu()
                val screen = FeatureScreen()
                val activity = screen.resumed()
                val vm = screen.vm()
                val controlsBefore = menuControls()
                screen.onMain { vm.uiCallback!!.showToast(R.string.autoPlayRestored) }
                assertTrue("Notice missing", waitUntil(5000L) {
                    screen.onMain { readyNotice(activity) != null }
                })
                // The notice lies over the pads between the menu's parts. Without room there it lies over
                // the menu's bottom, and the parts end above it once it is laid out.
                var controls = emptyMap<String, Rect>()
                val menuClear = waitUntil(1000L) {
                    val bar = screen.onMain {
                        screenBounds(activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text).parent.parent as View)
                    }
                    controls = menuControls()
                    controls.values.none { Rect.intersects(it, bar) }
                }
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
                println("Notice $name: menu=$controls bar=${result.bounds} complete=${result.complete} liveRegion=${result.liveRegion} ${result.details} navigation=${device.executeShellCommand("settings get secure navigation_mode").trim()}")
                assertTrue("Notice covers a menu control: $result, $controlsBefore -> $controls", menuClear)
                for (fixed in listOf("menu_close", "menu_quit")) {
                    assertTrue("$fixed is not on screen beside the notice: $controls", fixed in controls)
                }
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
                // display transitions. The clear-tap regression below uses the normal timeout.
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
                val between = barBounds()
                screen.onMain { vm.toggleOptionWindow(false) }
                assertTrue("Closing the menu did not restore the notice width", waitUntil(2000L) { barBounds().width() > between.width() })
                screen.onMain { vm.toggleOptionWindow(true) }
                assertTrue("Opening the menu did not move the existing notice", waitUntil(2000L) { barBounds() == between })
                takeScreenshot("play_notice_menu_reopened")
                val fullWidth = screen.onMain { activity.window.decorView.width }
                val previousWidth = screen.onMain { activity.window.attributes.width }
                val previousHeight = screen.onMain { activity.window.attributes.height }
                val pixelsPerDp = screen.onMain { activity.resources.displayMetrics.density }
                val narrowWidth = (360 * pixelsPerDp).toInt()
                try {
                    screen.onMain { activity.window.setLayout(narrowWidth, ViewGroup.LayoutParams.MATCH_PARENT) }
                    assertTrue("The activity window did not resize", waitUntil(5000L) {
                        screen.onMain { activity.window.decorView.width == narrowWidth }
                    })
                    var bar = Rect()
                    assertTrue("The notice covers a menu control in the narrow window", waitUntil(5000L) {
                        bar = barBounds()
                        menuControls().values.none { Rect.intersects(it, bar) }
                    })
                    takeScreenshot("play_notice_resized_narrow")
                    // Swipe one step at a time: on Android 16 the menu scrolls but sends no scroll event,
                    // so scrollUntil stops after one swipe. Nothing scrolls where the switch already shows.
                    val record = By.res("play_option_${R.string.record}")
                    val switches = By.scrollable(true).hasDescendant(By.res(Pattern.compile("play_option_.*|play_help")))
                    fun clear(found: UiObject2?): Boolean =
                        found != null && found.visibleBounds.let { it.height() >= 40 * pixelsPerDp && !Rect.intersects(it, bar) }
                    var switch: UiObject2? = device.findObject(record)
                    repeat(10) {
                        val part = device.findObject(switches)?.visibleBounds
                        if (!clear(switch) && part != null) {
                            device.swipe(part.centerX(), part.bottom - part.height() / 5, part.centerX(), part.top + part.height() / 5, 20)
                            switch = device.wait(Until.findObject(record), 500L)
                        }
                    }
                    assertTrue("The record switch cannot be brought clear of the notice: switch=${switch?.visibleBounds} bar=$bar", clear(switch))
                    // A press while the list still glides, or springs back from its end, only stops it, notice or not.
                    // Springing back leaves the switch's bounds as they are, so they have to hold for a while.
                    var still: Rect? = null
                    var stillSince = 0L
                    val atRest = waitUntil(5000L) {
                        val now = device.findObject(record)?.visibleBounds
                        if (now != still) {
                            still = now
                            stillSince = SystemClock.uptimeMillis()
                        }
                        now != null && SystemClock.uptimeMillis() - stillSince >= LIST_REST_MS
                    }
                    assertTrue("The menu did not come to rest: switch=$still", atRest)
                    val pressed = still!!
                    val notice = barBounds()
                    assertFalse("The record switch came to rest under the notice: switch=$pressed notice=$notice", Rect.intersects(pressed, notice))
                    val wasRecording = screen.onMain { vm.scbRecord.checked }
                    device.click(pressed.centerX(), pressed.centerY())
                    assertTrue("The record switch did not take the tap: switch=$pressed notice=$notice", waitUntil(2000L) {
                        screen.onMain { vm.scbRecord.checked != wasRecording }
                    })
                    takeScreenshot("play_notice_record_clear_of_notice")
                } finally {
                    screen.onMain { activity.window.setLayout(previousWidth, previousHeight) }
                }
                assertTrue("The activity window did not grow back", waitUntil(5000L) {
                    screen.onMain { activity.window.decorView.width == fullWidth }
                })
                assertTrue("Growing the window did not move the same notice back over the pads: ${barBounds()} between=$between",
                    waitUntil(2000L) { barBounds() == between })
                takeScreenshot("play_notice_resized_wide")
            } finally {
                device.executeShellCommand(if (previousTimeout == "null") "settings delete secure accessibility_non_interactive_ui_timeout_ms"
                    else "settings put secure accessibility_non_interactive_ui_timeout_ms $previousTimeout")
            }
        }
    }

    @Test
    fun clearCanBePressedWhileTheClearedNoticeIsStillVisible() {
        DisplaySettings.withPhoneDisplay(device, 1080 to 1920, 480) {
            val language = AppLanguage.get()
            try {
                AppLanguage.set("ko")
                launchToMainScreen()
                openNoticePack()
                val screen = FeatureScreen()
                val activity = screen.resumed()
                val vm = screen.vm()
                // The menu offers the trace options once there is a trace to clear.
                screen.onMain { vm.traceLogSequence[0].add(0 to 0) }
                openNoticeMenu()
                device.findObject(By.res("menu_trace_options"))!!.click()
                val clear = device.wait(Until.findObject(By.text(str(R.string.trace_clear_all))), 5000L)
                assertTrue("Clear row missing", clear != null)
                val bounds = clear!!.visibleBounds
                clear.click()
                val cleared = str(R.string.traceLogClear)
                assertTrue("Cleared notice did not appear", waitUntil(5000L) {
                    screen.onMain { readyNotice(activity, cleared) != null }
                })
                // Nothing slow between the notice appearing and the tap: the notice hides after about 1.5 s.
                assertTrue("Notice must still be showing when clear is pressed again", screen.onMain {
                    vm.traceLogSequence[0].add(0 to 0)
                    readyNotice(activity, cleared) != null
                })
                // A physical tap, with no helper that waits for the notice to disappear.
                device.click(bounds.centerX(), bounds.centerY())
                assertTrue("Clear was covered by the notice: $bounds", waitUntil(2000L) {
                    screen.onMain { vm.traceLogSequence[0].isEmpty() }
                })
                takeScreenshot("play_notice_cleared_again")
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
