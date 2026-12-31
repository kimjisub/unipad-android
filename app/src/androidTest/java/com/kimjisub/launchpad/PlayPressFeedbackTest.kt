package com.kimjisub.launchpad

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.google.android.material.snackbar.Snackbar
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.activity.PlayNotices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.regex.Pattern

/**
 * The play screen's controls show their press without a framework ripple. Material's ripple is a
 * RippleDrawable in a RippleHostView, whose animations run on the render thread; graphics library
 * crashes while playing had that path on their main thread side.
 *
 * Each control is held down and the play screen's windows (its own and its dialog's) are read for a
 * ripple view or drawable while it is pressed, with a screenshot before and during the press; after
 * release the control must still act.
 */
@RunWith(AndroidJUnit4::class)
class PlayPressFeedbackTest : BaseUITest() {

    /** Ripple views found while each control was held, kept so every control is pressed and captured. */
    private val ripplesWhileHeld = linkedMapOf<String, List<String>>()

    @Test
    fun playControlsActWithoutFrameworkRipple() {
        launchToMainScreen()
        openTestPackInPlay()

        holdAndRelease("Menu", By.desc(str(R.string.menu)))
        assertTrueWithLabels("Menu did not open the play option panel", waitUntil(5000L) { isPlayOptionsOpen() })

        val feedbackBefore = isPlayOptionChecked(R.string.feedbackLight)
        holdAndRelease("Feedback light row") { playOption(R.string.feedbackLight) }
        assertTrue("Feedback light row did not toggle", waitUntil { isPlayOptionChecked(R.string.feedbackLight) != feedbackBefore })

        holdAndRelease("Auto mapping row") { playMode(R.string.autoMapping) }
        assertTrueWithLabels("Auto mapping did not ask first", device.wait(Until.hasObject(By.text(str(R.string.autoMappingConfirm))), 5000L))
        holdAndRelease("Dialog Cancel button", By.text(str(R.string.cancel)), windows = 2)
        assertTrue("Cancel did not close the dialog", device.wait(Until.gone(By.text(str(R.string.autoMappingConfirm))), 5000L))

        holdAndRelease("AutoPlay mode") { playMode(R.string.autoPlay) }
        assertTrue("AutoPlay did not close the options", device.wait(Until.gone(By.res("play_options")), 5000L))
        withShortIdleWait {
            assertTrue("AutoPlay controls did not appear", waitUntil { device.hasObject(By.desc(str(R.string.cd_autoplay_pause))) })
            holdAndRelease("Pause button", By.desc(str(R.string.cd_autoplay_pause)))
            assertTrue("Pause did not pause", device.wait(Until.hasObject(By.desc(str(R.string.cd_autoplay_play))), 3000L))
        }

        assertEquals("Ripple views or drawables while held", emptyMap<String, List<String>>(), ripplesWhileHeld.filterValues { it.isNotEmpty() })
        assertEquals("Ripple views or drawables left on the play screen", emptyList<String>(), rippleViews())
        quitPlayToMain()
    }

    /** The result notice is a Material view, outside the Compose controls above, and leaves by itself after a few seconds. */
    @Test
    fun undoOnTheResultNoticeActsWithoutFrameworkRipple() {
        launchToMainScreen()
        val autoPlay = File(TestUniPack.folder(context), "autoPlay").apply { writeText(LATE_AUTOPLAY) }
        openTestPackInPlay()
        openPlayOptions()
        playMode(R.string.autoMapping).click()
        val apply = By.text(str(R.string.autoMappingApply))
        assertTrueWithLabels("Auto mapping did not ask first", device.wait(Until.hasObject(apply), 5000L))
        device.findObject(apply).click()

        val undo = By.res(Pattern.compile(".*:id/snackbar_action")).text(str(R.string.undo))
        assertTrueWithLabels("Undo did not appear", device.wait(Until.hasObject(undo), 30_000L))
        assertFalse("Auto mapping changed nothing", autoPlay.readText() == LATE_AUTOPLAY)
        Thread.sleep(SLIDE_IN_MS)
        val center = device.findObject(undo).visibleCenter
        val idle = undoButton()
        assertFalse("Undo pressed before the press", idle.pressed)
        // Read before the screenshot, which can outlast the notice.
        val (held, ripples) = whilePressing(center) {
            Thread.sleep(HOLD_MS)
            (undoButton() to rippleViews()).also { takeScreenshot("press_undo_button_held") }
        }
        assertTrue("Undo was not held", held.pressed)
        assertEquals("Ripple views or drawables while Undo is held", emptyList<String>(), ripples)
        assertFalse("Undo does not show its press", held.image.sameAs(idle.image))
        assertTrueWithLabels("Undo did not swap back", waitUntil(10_000L) { autoPlay.readText() == LATE_AUTOPLAY })
    }

    /**
     * The keyboard's focus and press look the same, so the button keeps that look while Enter is held on it and
     * after a press that was called off. The notice stays until it is acted on: an ordinary one can leave meanwhile.
     */
    @Test
    fun undoKeepsItsOverlayWhileHeldFromTheKeyboard() {
        launchToMainScreen()
        openTestPackInPlay()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var undone = 0
        instrumentation.runOnMainSync {
            PlayNotices(resumedActivity().findViewById(android.R.id.content)).show("Notice") { bar ->
                bar.duration = Snackbar.LENGTH_INDEFINITE
                bar.setAction(R.string.undo) { undone++ }
            }
        }
        assertTrueWithLabels("Undo did not appear", device.wait(Until.hasObject(By.res(Pattern.compile(".*:id/snackbar_action"))), 5000L))
        Thread.sleep(SLIDE_IN_MS)
        try {
            // A key ends touch mode, in which the button takes no focus. setInTouchMode(false) does not reach an open window on Android 9.
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
            assertTrue("Undo did not take the keyboard's focus", waitUntil {
                instrumentation.runOnMainSync { undoView()?.requestFocus() }
                undoButton().focused
            })
            Thread.sleep(HOLD_MS)
            val focused = undoButton()
            assertTrue("Undo does not show the keyboard's focus", focused.overlay > 0)

            val downTime = SystemClock.uptimeMillis()
            fun enter(action: Int, flags: Int = 0) = instrumentation.sendKeySync(
                KeyEvent(downTime, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_ENTER, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags))
            enter(KeyEvent.ACTION_DOWN)
            Thread.sleep(HOLD_MS)
            val held = undoButton()
            enter(KeyEvent.ACTION_UP, KeyEvent.FLAG_CANCELED)
            Thread.sleep(HOLD_MS)
            val calledOff = undoButton()

            assertTrue("Undo was not held", held.pressed)
            assertTrue("The press was not called off", calledOff.focused && !calledOff.pressed && undone == 0)
            assertEquals("Overlay alpha while Enter is held, then after the press is called off",
                listOf(focused.overlay, focused.overlay), listOf(held.overlay, calledOff.overlay))
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
            assertTrue("Enter did not act on Undo", waitUntil { undone == 1 })
        } finally {
            instrumentation.setInTouchMode(true)
        }
    }

    /** [overlay] is the background's alpha beside the label, where nothing else is drawn. */
    private class UndoButton(val pressed: Boolean, val focused: Boolean, val image: Bitmap, val overlay: Int)

    private fun resumedActivity() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()

    private fun undoView(): View? = resumedActivity().findViewById(com.google.android.material.R.id.snackbar_action)

    private fun undoButton(): UndoButton {
        var result: UndoButton? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            result = undoView()?.let {
                val image = Bitmap.createBitmap(it.width, it.height, Bitmap.Config.ARGB_8888).apply { it.draw(Canvas(this)) }
                val besideLabel = (OVERLAY_X_DP * it.resources.displayMetrics.density).toInt()
                UndoButton(it.isPressed, it.isFocused, image, Color.alpha(image.getPixel(besideLabel, it.height / 2)))
            }
        }
        return checkNotNull(result) { "The notice had left" }
    }

    private fun holdAndRelease(name: String, selector: BySelector, windows: Int = 1) =
        holdAndRelease(name, windows) { device.findObject(selector) }

    /**
     * Hold [find]'s control down past the press delay of a scrolling panel, read the play screen's
     * [windows] windows, then release.
     */
    private fun holdAndRelease(name: String, windows: Int = 1, find: () -> UiObject2?) {
        var center: android.graphics.Point? = null
        assertTrueWithLabels("$name not found", waitUntil {
            try {
                center = find()?.visibleCenter
                center != null
            } catch (_: StaleObjectException) {
                false
            }
        })
        val shot = "press_" + name.lowercase().replace(' ', '_')
        takeScreenshot("${shot}_idle")
        whilePressing(center!!) {
            Thread.sleep(HOLD_MS)
            takeScreenshot("${shot}_held")
            ripplesWhileHeld[name] = rippleViews(windows)
        }
    }

    /**
     * Compose ripple host views, and any view drawing a RippleDrawable, in the play screen's windows:
     * its own and its dialogs', which carry its token. The main screen's window stays behind it.
     */
    private fun rippleViews(windows: Int = 1): List<String> {
        val found = mutableListOf<String>()
        var screen: String? = null
        var windowsRead = 0
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val play = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).singleOrNull()
            screen = play?.javaClass?.name
            if (play !is PlayActivity) return@runOnMainSync
            val token = play.window.attributes.token
            val roots = windowRoots().filter { (it.layoutParams as? WindowManager.LayoutParams)?.token == token }
            windowsRead = roots.size
            fun collect(view: View) {
                val name = view.javaClass.name
                if (name.startsWith(COMPOSE_RIPPLE_PACKAGE) || view.background is RippleDrawable || view.foreground is RippleDrawable) {
                    found += name
                }
                if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
            }
            roots.forEach(::collect)
        }
        assertEquals("Resumed screen", PlayActivity::class.java.name, screen)
        assertEquals("Play screen windows read", windows, windowsRead)
        return found
    }

    @Suppress("UNCHECKED_CAST")
    private fun windowRoots(): List<View> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WindowInspector.getGlobalWindowViews()
        } else {
            val global = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)!!
            val views = global.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(global)
            ArrayList(views as List<View>)
        }

    private companion object {
        const val HOLD_MS = 600L
        const val SLIDE_IN_MS = 400L
        // Inside the overlay's inset and corner, before the label's padding ends.
        const val OVERLAY_X_DP = 7
        // Auto mapping changes it, so Undo has something to bring back.
        const val LATE_AUTOPLAY = "d 20\non 1 1\non 2 1\nd 50\non 3 1\nd 99\n"
        const val COMPOSE_RIPPLE_PACKAGE = "androidx.compose.material.ripple."
    }
}
