package com.kimjisub.launchpad

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.Until
import com.kimjisub.design.view.ChainView
import com.kimjisub.design.view.PadView
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.design.R as DesignR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PlayActivity Tests
 * Tests for play activity features (controls, recording, LED, volume, etc.)
 *
 * Every test plays [TestUniPack] (8x8, 2 chains, LED and autoPlay, silent sounds). The play
 * screen is Compose: options live in a side panel opened from the Menu button of the right
 * chrome column, AutoPlay is a "Play Mode" in that panel with its transport in the chrome
 * column, Back toggles the panel and Quit (in the panel) returns to the main screen.
 * Pads and chain buttons are plain views without ids; taps use their actual native bounds.
 */
@RunWith(AndroidJUnit4::class)
class PlayActivityTest : BaseUITest() {

    private fun enterPlay() {
        clearClipboard()
        launchToMainScreen()
        openTestPackInPlay()
    }

    private fun assertStillPlaying(message: String) {
        assertTrue(message, waitUntil { isOnPlayScreen() })
    }

    /** Tap a Play Mode in the option panel; returns [SystemClock.elapsedRealtime] of the tap. */
    private fun selectPlayMode(labelRes: Int): Long {
        openPlayOptions()
        assertTrue("Play mode '${str(labelRes)}' could not be tapped", clickFresh { playMode(labelRes) })
        val selectedAt = SystemClock.elapsedRealtime()
        assertTrue("Play mode selection did not close the options", device.wait(Until.gone(By.res("play_options")), 5000L))
        return selectedAt
    }

    private fun hasTransport(): Boolean =
        device.hasObject(By.desc(str(R.string.cd_autoplay_next)))

    private fun clickTransport(descRes: Int) {
        val clicked = clickFresh { device.findObject(By.desc(str(descRes))) }
        assertTrueWithLabels("AutoPlay button '${str(descRes)}' not found", clicked)
    }

    private val clipboard by lazy { context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }

    /** Text of the clipboard, or null when empty; [enterPlay] clears it so a stale log never counts. */
    private fun clipboardText(): String? {
        var text: String? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                ?.toString()?.takeIf { it.isNotEmpty() }
        }
        return text
    }

    /** Play screen geometry read from the view tree: [padArea] of the helper reads the same actual native bounds. */
    private data class PlayGeometry(val window: Rect, val safe: Rect, val content: Rect, val pads: Rect, val chains: List<Rect>)

    /**
     * Pad grid and chain buttons on screen, and the area not covered by system bars or the display
     * cutout. Edge-to-edge windows (targetSdk 35+ on Android 15+) draw under both.
     */
    private fun playGeometry(): PlayGeometry {
        var geometry: PlayGeometry? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED).single()
            val decor = activity.window.decorView
            val insets = ViewCompat.getRootWindowInsets(decor)
                ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val decorBounds = screenBounds(decor)
            // Letterboxing can translate native coordinates relative to accessibility. Metrics
            // may also include system-inset space outside the decor; only correct a translation.
            val metrics = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                activity.windowManager.currentWindowMetrics.bounds.layoutRect()
            } else null
            val window = playWindowOnScreen(decorBounds.layoutRect(), metrics).let {
                Rect(it.left, it.top, it.right, it.bottom)
            }
            fun boundsOnScreen(view: View) = screenBounds(view).apply {
                offset(window.left - decorBounds.left, window.top - decorBounds.top)
            }
            val safe = Rect(window).apply {
                if (insets != null) {
                    left += insets.left; top += insets.top; right -= insets.right; bottom -= insets.bottom
                }
            }
            val shown = mutableListOf<View>()
            fun collect(view: View) {
                if (view.visibility != View.VISIBLE) return
                shown += view
                if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
            }
            collect(decor)
            val pads = shown.filterIsInstance<PadView>().map(::boundsOnScreen)
                .reduceOrNull { acc, r -> Rect(acc).apply { union(r) } } ?: Rect()
            val content = boundsOnScreen(activity.findViewById(android.R.id.content))
            geometry = PlayGeometry(window, safe, content, pads, shown.filterIsInstance<ChainView>().map(::boundsOnScreen))
        }
        return geometry!!
    }

    private fun screenBounds(view: View): Rect {
        val origin = IntArray(2).also { view.getLocationOnScreen(it) }
        return Rect(origin[0], origin[1], origin[0] + view.width, origin[1] + view.height)
    }

    private fun Rect.layoutRect() = PlayLayoutRect(left, top, right, bottom)

    private fun safeAreaProblem(safe: Rect, name: String, bounds: Rect): String? =
        if (safe.contains(bounds)) null else "$name $bounds reaches outside the safe area $safe"

    private fun assertInside(safe: Rect, name: String, bounds: Rect) {
        val problem = safeAreaProblem(safe, name, bounds)
        assertTrue(problem, problem == null)
    }

    private fun clearClipboard() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) clipboard.clearPrimaryClip()
            else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }

    @Test
    fun testPlayActivityControls() {
        enterPlay()
        takeScreenshot("playactivity_controls_start")

        openPlayOptions()
        togglePlayOption(R.string.feedbackLight)
        takeScreenshot("playactivity_feedback_light_toggle")
        togglePlayOption(R.string.led)
        takeScreenshot("playactivity_led_toggle")
        closePlayOptions()

        // AutoPlay with Feedback light on keeps the screen busy until it is paused
        withShortIdleWait {
            val selectedAt = selectPlayMode(R.string.autoPlay)
            fun sinceSelected() = SystemClock.elapsedRealtime() - selectedAt
            assertTrue("AutoPlay controls did not appear", waitUntil { hasTransport() })
            Thread.sleep(1000)
            val stillRunning = hasTransport()
            val checkedAfter = sinceSelected()
            assertTrue(
                "AutoPlay was checked $checkedAfter ms after selecting it but lasts " +
                    "${TestUniPack.AUTO_PLAY_MS} ms, too late to tell whether it stopped early",
                checkedAfter < TestUniPack.AUTO_PLAY_MS
            )
            assertTrueWithLabels("AutoPlay controls gone $checkedAfter ms after selecting it", stillRunning)
            takeScreenshot("playactivity_autoplay_toggle")

            val wasPlaying = waitUntil(1000L) { device.hasObject(By.desc(str(R.string.cd_autoplay_pause))) }
            clickTransport(if (wasPlaying) R.string.cd_autoplay_pause else R.string.cd_autoplay_play)
            val flipped = if (wasPlaying) R.string.cd_autoplay_play else R.string.cd_autoplay_pause
            assertTrue(
                "AutoPlay Play/Pause did not switch",
                device.wait(Until.hasObject(By.desc(str(flipped))), 3000L)
            )
        }
        takeScreenshot("playactivity_autoplay_play")

        tapPad(3, 3)
        takeScreenshot("playactivity_pad_touch")
        assertStillPlaying("App left PlayActivity while operating controls")

        quitPlayToMain()
        takeScreenshot("playactivity_controls_end")
    }

    @Test
    fun testPlayActivityChainSwitching() {
        enterPlay()
        takeScreenshot("chain_switching_start")

        // Record while switching so the chain change can be read back from the log
        openPlayOptions()
        togglePlayOption(R.string.record)
        closePlayOptions()

        assertTrue(
            "Expected ${TestUniPack.CHAINS} chain buttons",
            chainButtons().size == TestUniPack.CHAINS
        )
        tapChain(1)
        Thread.sleep(300)
        takeScreenshot("chain_1_selected")
        tapPad(2, 2)
        tapChain(0)
        Thread.sleep(300)
        takeScreenshot("chain_0_selected")
        tapPad(4, 4)
        takeScreenshot("chain_pad_interaction")

        openPlayOptions()
        togglePlayOption(R.string.record)
        assertTrue("Recording was not copied to the clipboard", waitUntil { clipboardText() != null })
        val log = clipboardText().orEmpty().lines()
        val toTwo = log.indexOf("chain 2")
        assertTrue("Chain switch to 2 was not recorded: $log", toTwo >= 0)
        assertTrue("Chain switch back to 1 was not recorded: $log", log.indexOf("chain 1") > toTwo)
        closePlayOptions()

        assertStillPlaying("App left PlayActivity during chain switching")
        quitPlayToMain()
        takeScreenshot("chain_switching_end")
    }

    @Test
    fun testPlayActivityRecording() {
        enterPlay()
        takeScreenshot("recording_start")

        openPlayOptions()
        togglePlayOption(R.string.traceLog)
        takeScreenshot("recording_tracelog_enabled")
        togglePlayOption(R.string.record)
        takeScreenshot("recording_enabled")
        closePlayOptions()

        tapPad(2, 2)
        takeScreenshot("recording_touch_1")
        tapPad(2, 5)
        takeScreenshot("recording_touch_2")
        tapPad(5, 3)
        takeScreenshot("recording_touch_3")

        tapChain(1)
        Thread.sleep(300)
        takeScreenshot("recording_chain_switch")
        tapPad(4, 4)
        takeScreenshot("recording_touch_after_chain")

        // Stopping the recording copies the log to the clipboard
        openPlayOptions()
        togglePlayOption(R.string.record)
        takeScreenshot("recording_stopped")
        assertTrue("Recording was not copied to the clipboard", waitUntil { clipboardText() != null })
        val log = clipboardText().orEmpty()
        assertTrue("Recording does not start with the chain: $log", log.startsWith("c 1"))
        assertTrue("Chain switch was not recorded: $log", log.lines().contains("chain 2"))

        togglePlayOption(R.string.traceLog)
        assertStillPlaying("App left PlayActivity during recording test")

        quitPlayToMain()
        takeScreenshot("recording_end")
    }

    @Test
    fun testPlayActivityVolumeControl() {
        enterPlay()
        takeScreenshot("volume_control_start")

        repeat(3) { i ->
            device.pressKeyCode(android.view.KeyEvent.KEYCODE_VOLUME_UP)
            Thread.sleep(300)
            takeScreenshot("volume_up_pressed_${i + 1}")
        }
        repeat(2) { i ->
            device.pressKeyCode(android.view.KeyEvent.KEYCODE_VOLUME_DOWN)
            Thread.sleep(300)
            takeScreenshot("volume_down_pressed_${i + 1}")
        }

        waitForVolumePanelGone()
        tapPad(3, 3)
        takeScreenshot("volume_pad_touch_after_adjustment")
        assertStillPlaying("App left PlayActivity during volume control")

        repeat(10) {
            device.pressKeyCode(android.view.KeyEvent.KEYCODE_VOLUME_DOWN)
            Thread.sleep(100)
        }
        takeScreenshot("volume_minimum")
        tapPad(3, 3)

        repeat(15) {
            device.pressKeyCode(android.view.KeyEvent.KEYCODE_VOLUME_UP)
            Thread.sleep(100)
        }
        takeScreenshot("volume_maximum")
        tapPad(3, 3)

        repeat(7) {
            device.pressKeyCode(android.view.KeyEvent.KEYCODE_VOLUME_DOWN)
            Thread.sleep(100)
        }
        takeScreenshot("volume_middle")
        waitForVolumePanelGone()
        assertStillPlaying("App left PlayActivity after volume changes")

        quitPlayToMain()
        takeScreenshot("volume_control_end")
    }

    @Test
    fun testPlayActivityAutoPlayControls() {
        launchToMainScreen()
        takeScreenshot("autoplay_controls_start")

        selectTestPack()
        takeScreenshot("autoplay_pack_selected")

        openTestPackInPlay()
        takeScreenshot("autoplay_play_activity_opened")

        selectPlayMode(R.string.autoPlay)
        assertTrue("AutoPlay controls did not appear", waitUntil { hasTransport() })
        takeScreenshot("autoplay_checkbox_enabled")
        takeScreenshot("autoplay_started")

        clickTransport(R.string.cd_autoplay_pause)
        assertTrue(
            "AutoPlay did not pause",
            device.wait(Until.hasObject(By.desc(str(R.string.cd_autoplay_play))), 3000L)
        )
        takeScreenshot("autoplay_paused")

        clickTransport(R.string.cd_autoplay_next)
        takeScreenshot("autoplay_next_clicked")
        clickTransport(R.string.cd_autoplay_prev)
        takeScreenshot("autoplay_prev_clicked")

        clickTransport(R.string.cd_autoplay_play)
        assertTrue(
            "AutoPlay did not resume",
            device.wait(Until.hasObject(By.desc(str(R.string.cd_autoplay_pause))), 3000L)
        )
        takeScreenshot("autoplay_resumed")

        clickTransport(R.string.cd_autoplay_pause)
        assertTrue(
            "AutoPlay did not stop",
            device.wait(Until.hasObject(By.desc(str(R.string.cd_autoplay_play))), 3000L)
        )
        takeScreenshot("autoplay_stopped")

        // Selecting the active mode again turns AutoPlay off
        selectPlayMode(R.string.autoPlay)
        assertTrue("AutoPlay controls did not hide", waitUntil { !hasTransport() })
        takeScreenshot("autoplay_checkbox_disabled")
        assertStillPlaying("App left PlayActivity after AutoPlay controls test")

        quitPlayToMain()
        takeScreenshot("autoplay_controls_test_end")
    }

    @Test
    fun testPlayActivityPadViewPatterns() {
        enterPlay()
        takeScreenshot("padview_patterns_start")

        // Pattern 1: four corners
        listOf(0 to 0, 0 to 7, 7 to 0, 7 to 7).forEach { (x, y) -> tapPad(x, y) }
        takeScreenshot("padview_pattern_corners")

        // Pattern 2: horizontal line
        for (y in 0..7) tapPad(3, y)
        takeScreenshot("padview_pattern_horizontal")

        // Pattern 3: vertical line
        for (x in 0..7) tapPad(x, 3)
        takeScreenshot("padview_pattern_vertical")

        // Pattern 4 / 5: both diagonals
        for (i in 0..7) tapPad(i, i)
        takeScreenshot("padview_pattern_diagonal1")
        for (i in 0..7) tapPad(i, 7 - i)
        takeScreenshot("padview_pattern_diagonal2")

        // Pattern 6: ring around the center
        listOf(2 to 3, 2 to 4, 3 to 5, 4 to 5, 5 to 4, 5 to 3, 4 to 2, 3 to 2).forEach { (x, y) -> tapPad(x, y) }
        takeScreenshot("padview_pattern_circle")

        // Pattern 7: rapid touches on the center pads
        repeat(10) { i -> tapPad(3 + i % 2, 3 + i / 2 % 2) }
        takeScreenshot("padview_pattern_rapid")

        // Pattern 8: 3x3 grid
        for (x in 2..4) for (y in 2..4) tapPad(x, y)
        takeScreenshot("padview_pattern_grid")

        // Pattern 9: spiral outwards
        listOf(3 to 3, 3 to 4, 4 to 4, 4 to 3, 4 to 2, 3 to 2, 2 to 2, 2 to 3, 2 to 4, 2 to 5)
            .forEach { (x, y) -> tapPad(x, y) }
        takeScreenshot("padview_pattern_spiral")

        // Pattern 10: zigzag
        for (x in 0..7) tapPad(x, if (x % 2 == 0) 1 else 6)
        takeScreenshot("padview_pattern_zigzag")

        assertStillPlaying("App left PlayActivity during PadView pattern test")
        takeScreenshot("padview_patterns_final")

        quitPlayToMain()
        assertTrue("Test pack not listed after returning", device.hasObject(By.textContains(TestUniPack.TITLE)))
        takeScreenshot("padview_patterns_end")
    }

    /** Former FAB "Load UniPack": now the sort bar's Import icon, which opens the system file picker. */
    @Test
    fun testImportOpensPickerAndCancelReturnsToMain() {
        launchToMainScreen()
        takeScreenshot("before_load_unipack")

        device.findObject(By.desc(str(R.string.import_unipack))).click()
        val pickerOpened = device.wait(Until.gone(By.pkg(PACKAGE_NAME)), FILE_PICKER_TIMEOUT)
        if (!pickerOpened) takeScreenshot("file_picker_not_opened")
        assertTrue("File picker did not open", pickerOpened)
        takeScreenshot("after_load_unipack_click")

        assertTrue("App is not in a normal state after Load UniPack test", closeFilePickerToMain())
        takeScreenshot("load_unipack_test_end")
    }

    /** Former FAB "Reconnect Launchpad": now Settings > Device > Reconnect Launchpad. */
    @Test
    fun testReconnectOpensDeviceSelectionFromSettings() {
        launchToMainScreen()
        takeScreenshot("before_reconnect_launchpad")

        device.findObject(By.desc(str(R.string.setting))).click()
        val reconnect = device.wait(Until.findObject(By.textStartsWith(str(R.string.midi_connect_title))), 5000L)
        assertNotNull("Reconnect Launchpad not found in settings", reconnect)
        reconnect!!.click()
        assertTrue(
            "Launchpad connection screen did not open",
            device.wait(Until.gone(By.text(str(R.string.settings_storage))), 5000L)
        )
        // The connection opens inside the settings tab: the rail stays beside it with settings chosen.
        assertTrue("The connection covered the rail", device.hasObject(By.res("main_rail")))
        assertTrue("The settings tab is not the chosen one beside the connection", waitForTab("settings"))
        takeScreenshot("after_reconnect_click")

        device.pressBack()
        assertTrue(
            "Did not return to settings",
            device.wait(Until.hasObject(By.text(str(R.string.settings_storage))), 5000L)
        )
        device.pressBack()
        assertTrue("App is not in a normal state after Reconnect Launchpad test", waitForMainScreen())
        takeScreenshot("reconnect_launchpad_test_end")
    }

    @Test
    fun testPlayActivityLEDAnimation() {
        enterPlay()
        takeScreenshot("led_start")

        openPlayOptions()
        if (!isPlayOptionChecked(R.string.led)) togglePlayOption(R.string.led)
        closePlayOptions()
        takeScreenshot("led_enabled")

        // Pad (1,1) of chain 1 carries the pack's LED animation
        tapPad(0, 0)
        listOf(1 to 3, 3 to 5, 5 to 3, 3 to 1).forEach { (x, y) -> tapPad(x, y) }
        takeScreenshot("led_pattern_cross")
        listOf(2 to 2, 2 to 5, 5 to 5, 5 to 2).forEach { (x, y) -> tapPad(x, y) }
        takeScreenshot("led_pattern_diagonal")
        repeat(8) { tapPad(0, 0) }
        takeScreenshot("led_pattern_rapid")
        repeat(5) { tapPad(3, 3) }
        takeScreenshot("led_pattern_center")

        openPlayOptions()
        togglePlayOption(R.string.led)
        closePlayOptions()
        takeScreenshot("led_disabled")
        tapPad(0, 0)
        tapPad(4, 4)
        takeScreenshot("led_disabled_touch")

        openPlayOptions()
        togglePlayOption(R.string.led)
        closePlayOptions()
        takeScreenshot("led_re_enabled")
        tapPad(0, 0)
        takeScreenshot("led_re_enabled_touch")

        openPlayOptions()
        if (!isPlayOptionChecked(R.string.feedbackLight)) togglePlayOption(R.string.feedbackLight)
        closePlayOptions()
        takeScreenshot("led_and_feedback_both_enabled")
        for (y in 1..4) tapPad(3, y)
        takeScreenshot("led_and_feedback_touch")

        assertStillPlaying("App left PlayActivity during LED animation test")
        quitPlayToMain()
        takeScreenshot("led_end")
    }

    @Test
    fun testPlayActivityTraceLogFeature() {
        enterPlay()
        takeScreenshot("tracelog_play_activity_started")

        openPlayOptions()
        togglePlayOption(R.string.traceLog)
        closePlayOptions()
        takeScreenshot("tracelog_enabled")

        listOf(2 to 2, 2 to 5, 3 to 3, 5 to 2, 5 to 5).forEach { (x, y) -> tapPad(x, y) }
        takeScreenshot("tracelog_sequential_touches")
        repeat(5) { tapPad(3, 3) }
        takeScreenshot("tracelog_repeated_touches")
        repeat(10) { i -> tapPad(i % 8, (i * 3) % 8) }
        takeScreenshot("tracelog_rapid_touches")

        tapChain(1)
        takeScreenshot("tracelog_chain_switched")
        listOf(2 to 2, 2 to 5, 3 to 3, 5 to 2, 5 to 5).forEach { (x, y) -> tapPad(x, y) }
        takeScreenshot("tracelog_new_chain_touches")

        tapChain(0)
        takeScreenshot("tracelog_chain_back")
        tapPad(3, 1)
        tapPad(3, 6)
        takeScreenshot("tracelog_original_chain_preserved")

        openPlayOptions()
        togglePlayOption(R.string.traceLog)
        closePlayOptions()
        takeScreenshot("tracelog_disabled")
        tapPad(2, 3)
        tapPad(4, 3)
        takeScreenshot("tracelog_disabled_touches")

        openPlayOptions()
        togglePlayOption(R.string.traceLog)
        closePlayOptions()
        takeScreenshot("tracelog_re_enabled")
        listOf(2 to 3, 3 to 4, 4 to 3, 3 to 2).forEach { (x, y) -> tapPad(x, y) }
        takeScreenshot("tracelog_re_enabled_touches")

        assertStillPlaying("App left PlayActivity during TraceLog test")
        quitPlayToMain()
        takeScreenshot("tracelog_test_end")
    }

    /**
     * With no saved tap order choice, numbers are the default but only appear once the play
     * screen's Trace Log switch is on, which is what the setting's description tells the user.
     * Pads are not in the accessibility tree, so the numbers are read from the pads' trace log views.
     */
    @Test
    fun testTapOrderNumbersNeedTraceLogSwitch() {
        val prefs = PreferenceManager(context)
        val original = savedTapOrderChoice()
        val originalTheme = prefs.selectedTheme
        try {
            setTapOrderChoice(null)
            prefs.selectedTheme = context.packageName
            enterPlay()

            tapPad(2, 2)
            SystemClock.sleep(1000)
            assertEquals("Tap order numbers appeared while Trace Log was off", emptyMap<String, Rect>(), shownTapOrders())

            openPlayOptions()
            togglePlayOption(R.string.traceLog)
            closePlayOptions()
            listOf(2 to 2, 2 to 5, 3 to 3, 2 to 2).forEach { (x, y) -> tapPad(x, y) }
            val expected = mapOf("1 4" to padBounds(2, 2), "2" to padBounds(2, 5), "3" to padBounds(3, 3))
            waitUntil(5000L) { shownTapOrders().keys == expected.keys }
            takeScreenshot("tap_order_numbers")

            val shown = shownTapOrders()
            assertEquals("Tap orders shown on the pads", expected.keys, shown.keys)
            expected.forEach { (order, pad) ->
                val at = shown.getValue(order)
                assertTrue("Tap order \"$order\" is at $at, not on pad $pad", pad.contains(at.centerX(), at.centerY()))
            }

            assertTapOrderStyle(0xffe6e9ed.toInt(), shadow = true)

            openPlayOptions()
            togglePlayOption(R.string.traceLog)
            closePlayOptions()
            tapPad(2, 2)
            assertEquals("Stopping trace log should keep existing numbers", expected.keys, shownTapOrders().keys)

            openPlayOptions()
            togglePlayOption(R.string.traceLog)
            closePlayOptions()
            tapPad(2, 2)
            assertTrue("Resuming trace log should continue numbering", waitUntil { "1 4 5" in shownTapOrders() })

            val recorded = shownTapOrders().keys
            val originalSize = device.executeShellCommand("wm size").lineSequence()
                .firstOrNull { it.startsWith("Override size:") }?.substringAfter(":")?.trim()
            try {
                device.executeShellCommand("wm size 1600x2560")
                DisplayRotation.freeze(device, Surface.ROTATION_270)
                settledGeometry(landscape = true)
                assertEquals("Resizing or rotating lost tap orders", recorded, shownTapOrders().keys)
                takeScreenshot("tap_order_resized_rotated")
            } finally {
                device.executeShellCommand("wm size ${originalSize ?: "reset"}")
                device.unfreezeRotation()
                settledGeometry(landscape = true)
            }
            var previousActivity: android.app.Activity? = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                previousActivity = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED).single().also { it.recreate() }
            }
            assertTrue("Play screen was not recreated", waitUntil(30000L) {
                var recreated = false
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    recreated = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED).any { it !== previousActivity }
                }
                recreated && shownTapOrders().keys == recorded
            })
            takeScreenshot("tap_order_recreated")

            openPlayOptions()
            playOption(R.string.traceLog).longClick()
            closePlayOptions()
            assertTrue("Long press did not clear tap order", waitUntil { shownTapOrders().isEmpty() })
            quitPlayToMain()
            openTestPackInPlay()
            openPlayOptions()
            assertTrue("Entering a pack enabled trace log", !isPlayOptionChecked(R.string.traceLog))
            closePlayOptions()
            tapPad(2, 2)
            assertTrue("A new play screen kept the previous trace", shownTapOrders().isEmpty())
            quitPlayToMain()
        } finally {
            setTapOrderChoice(original)
            prefs.restore(PreferenceManager::selectedTheme, originalTheme)
        }
    }

    @Test
    fun testTapOrderSkinRoundTrip() {
        val prefs = PreferenceManager(context)
        val original = savedTapOrderChoice()
        val originalTheme = prefs.selectedTheme
        try {
            prefs.traceLogClassic = true
            val skins = listOf(
                Triple(context.packageName, 0xffe6e9ed.toInt(), true),
                Triple("asset://sskin", 0xffffffff.toInt(), false),
                Triple("asset://midifighter", 0xff2c3e50.toInt(), false),
                Triple(context.packageName, 0xffe6e9ed.toInt(), true),
            )
            skins.forEachIndexed { index, (skin, color, shadow) ->
                prefs.selectedTheme = skin
                enterPlay()
                openPlayOptions()
                togglePlayOption(R.string.traceLog)
                closePlayOptions()
                repeat(3) { tapPad(2, 2) }
                assertTrue("Repeated numbers missing in $skin", waitUntil { "1 2 3" in shownTapOrders() })
                assertTapOrderStyle(color, shadow)
                takeScreenshot("tap_order_skin_$index")
                quitPlayToMain()
            }
        } finally {
            setTapOrderChoice(original)
            prefs.restore(PreferenceManager::selectedTheme, originalTheme)
        }
    }

    private fun assertTapOrderStyle(color: Int, shadow: Boolean) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).first()
            val text = activity.findViewById<TextView>(DesignR.id.traceLog)
            assertEquals("Skin tap order color", color, text.currentTextColor)
            assertEquals("Skin tap order shadow", shadow, text.shadowRadius > 0f)
        }
    }

    private fun savedTapOrderChoice(): Boolean? {
        val data = context.getSharedPreferences("data", 0)
        return if (data.contains("TraceLogClassic")) data.getBoolean("TraceLogClassic", false) else null
    }

    private fun setTapOrderChoice(value: Boolean?) {
        val editor = context.getSharedPreferences("data", 0).edit()
        if (value == null) editor.remove("TraceLogClassic") else editor.putBoolean("TraceLogClassic", value)
        assertTrue("Could not restore tap order choice", editor.commit())
    }

    private fun padBounds(x: Int, y: Int): Rect {
        val area = padArea()
        val cell = area.width() / 8
        return Rect(area.left + cell * y, area.top + cell * x, area.left + cell * (y + 1), area.top + cell * (x + 1))
    }

    /** Non-empty pad trace log texts on the resumed play screen, whitespace collapsed, with their screen bounds. */
    private fun shownTapOrders(): Map<String, Rect> {
        val shown = mutableMapOf<String, Rect>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .firstOrNull() ?: return@runOnMainSync
            fun collect(view: View) {
                if (view is TextView && view.id == DesignR.id.traceLog && view.isShown) {
                    val text = view.text.trim().split(Regex("\\s+")).joinToString(" ")
                    if (text.isNotEmpty()) {
                        val xy = IntArray(2).also(view::getLocationOnScreen)
                        shown[text] = Rect(xy[0], xy[1], xy[0] + view.width, xy[1] + view.height)
                    }
                }
                if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
            }
            collect(activity.window.decorView)
        }
        return shown
    }

    @Test
    fun testPlayActivityUIVisibilityFeatures() {
        enterPlay()
        takeScreenshot("ui_visibility_test_start")

        // Hide UI hides the chrome column (and its Menu button) until it is turned off again
        openPlayOptions()
        togglePlayOption(R.string.hideUI)
        closePlayOptions()
        assertTrue(
            "Hide UI did not hide the Menu button",
            device.wait(Until.gone(By.desc(str(R.string.menu))), 3000L)
        )
        takeScreenshot("hideui_enabled")
        tapPad(3, 3)
        tapPad(2, 2)
        takeScreenshot("hideui_enabled_with_touches")

        // Back still opens the option panel while the UI is hidden
        openPlayOptionsWithBack()
        togglePlayOption(R.string.hideUI)
        closePlayOptions()
        assertTrue("Menu button did not return", waitForPlayScreen(3000L))
        takeScreenshot("hideui_disabled")
        tapPad(3, 3)
        takeScreenshot("hideui_disabled_with_touches")

        openPlayOptions()
        val watermark = togglePlayOption(R.string.watermark)
        closePlayOptions()
        takeScreenshot("watermark_enabled")
        tapPad(3, 3)
        takeScreenshot("watermark_enabled_with_touches")
        openPlayOptions()
        assertTrue("Watermark did not toggle back", togglePlayOption(R.string.watermark) != watermark)
        closePlayOptions()
        takeScreenshot("watermark_disabled")

        // Both at once, then back off
        openPlayOptions()
        togglePlayOption(R.string.hideUI)
        togglePlayOption(R.string.watermark)
        closePlayOptions()
        takeScreenshot("hideui_watermark_both_enabled")
        listOf(2 to 2, 2 to 5, 5 to 2, 5 to 5).forEach { (x, y) -> tapPad(x, y) }
        takeScreenshot("hideui_watermark_both_enabled_with_touches")
        openPlayOptionsWithBack()
        togglePlayOption(R.string.hideUI)
        togglePlayOption(R.string.watermark)
        takeScreenshot("hideui_watermark_both_disabled")

        // Repeated toggles (stability), ending in the original state
        repeat(6) { togglePlayOption(R.string.hideUI) }
        takeScreenshot("hideui_toggle_test")
        repeat(6) { togglePlayOption(R.string.watermark) }
        takeScreenshot("watermark_toggle_test")
        closePlayOptions()

        assertStillPlaying("App left PlayActivity during UI visibility features test")
        quitPlayToMain()
        takeScreenshot("ui_visibility_test_end")
    }

    @Test
    fun testPlayActivityRecordingClipboard() {
        enterPlay()
        takeScreenshot("recording_clipboard_playactivity")

        openPlayOptions()
        togglePlayOption(R.string.traceLog)
        takeScreenshot("recording_clipboard_tracelog_enabled")
        togglePlayOption(R.string.record)
        takeScreenshot("recording_clipboard_recording_enabled")
        closePlayOptions()

        listOf(1 to 1, 1 to 6, 3 to 3, 6 to 1, 6 to 6).forEachIndexed { i, (x, y) ->
            tapPad(x, y)
            Thread.sleep(200)
            takeScreenshot("recording_clipboard_touch_${i + 1}")
        }

        // Stopping the recording copies the log to the clipboard
        openPlayOptions()
        togglePlayOption(R.string.record)
        takeScreenshot("recording_clipboard_stopped")

        assertTrue(
            "Clipboard is empty. Clipboard copy was not triggered when recording stopped.",
            waitUntil { clipboardText() != null }
        )
        val clipText = clipboardText().orEmpty()
        println("=== Clipboard contents ===\n$clipText\n=== End of clipboard contents ===")
        assertTrue(
            "Recording data is not in the correct format in clipboard. Contents: $clipText",
            clipText.startsWith("c ")
        )
        assertTrue(
            "Touches were not recorded (${clipText.length} chars): $clipText",
            clipText.lines().count { it.startsWith("t ") } >= 5
        )

        togglePlayOption(R.string.traceLog)
        closePlayOptions()
        assertStillPlaying("App left PlayActivity during recording clipboard test")

        quitPlayToMain()
        takeScreenshot("recording_clipboard_end")
    }

    @Test
    fun testPlayScreenStaysClearOfSystemBarsAndCutout() {
        enterPlay()
        takeScreenshot("safe_area_play")
        val geometry = playGeometry()
        val safe = geometry.safe

        assertTrue("Pads not found on the play screen", !geometry.pads.isEmpty)
        assertInside(safe, "Pad grid", geometry.pads)
        assertTrue("Chain buttons not found on the play screen", geometry.chains.isNotEmpty())
        geometry.chains.forEachIndexed { i, chain -> assertInside(safe, "Chain button ${i + 1}", chain) }
        val menu = device.findObject(By.desc(str(R.string.menu)))
        assertNotNull("Menu button not found", menu)
        assertInside(safe, "Menu button", menu!!.visibleBounds)

        openPlayOptions()
        takeScreenshot("safe_area_options")
        val quit = device.findObject(By.res("menu_quit"))
        assertNotNull("Quit not found in the play menu", quit)
        assertInside(safe, "Quit button", quit!!.visibleBounds)
        val close = device.findObject(By.res("menu_close"))
        assertNotNull("Close not found in the play menu", close)
        assertInside(safe, "Close button", close!!.visibleBounds)
        closePlayOptions()

        quitPlayToMain()
    }

    /**
     * The display is resized under the open play screen, as rotation and split screen resize its
     * window without recreating it: a Redmi 13 sized 20:9 panel with a punch-hole camera, a 16:9
     * phone, the 800 x 637 dp lower half of a split tablet, and 16:9 again after it, each in both
     * landscape rotations (the camera on either side), then a 610 x 975 dp tablet held upright,
     * which letterboxes the landscape play screen to 4:3.
     * The play screen follows the sensor, so the display ignores its orientation request while
     * rotations are forced. Every one is checked before the test fails, so one run shows each
     * layout that is off.
     */
    @Test
    fun testPadGridStaysCentredWhenTheWindowChanges() {
        enterPlay()
        val problems = playLayoutProblemsAcrossWindows()
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
        quitPlayToMain()
    }

    /** As [testPadGridStaysCentredWhenTheWindowChanges] for a pack whose pads stretch to fill the screen. */
    @Test
    fun testStretchedPadsStayCentredWhenTheWindowChanges() {
        TestUniPack.install(context, squareButton = false)
        enterPlay()
        val problems = playLayoutProblemsAcrossWindows("stretched_")
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
        quitPlayToMain()
    }

    /**
     * A 4 x 3 pack with 24 chains (the most a pack can have): eight chains a side are much taller
     * than four pads. Every chain must show inside the safe area,
     * clear of the pads, and be selectable, in normal and in Pro light mode.
     */
    @Test
    fun testEveryChainOfASmallPackWithManyChainsCanBeSelected() {
        TestUniPack.install(context, rows = 4, columns = 3, chains = 24)
        enterPlay()
        selectChainsOnEverySide("normal", visibleChains = 24)
        openPlayOptions()
        togglePlayOption(R.string.play_menu_pro_light)
        closePlayOptions()
        // Pro light mode also shows the eight function keys above the pads.
        selectChainsOnEverySide("pro", visibleChains = 32)
        quitPlayToMain()
    }

    /** A right-only chain column keeps pad-sized buttons when all eight already fit a narrow window. */
    @Test
    fun testRightOnlyChainsKeepTheirSizeInANarrowWindow() {
        TestUniPack.install(context, rows = 4, columns = 4, chains = 8)
        enterPlay()
        val ignoredOrientation = device.executeShellCommand("wm get-ignore-orientation-request").contains("true")
        var orientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()
            orientation = activity.requestedOrientation
            // A resizable window has no fixed landscape request; avoid the full-screen compatibility letterbox.
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        try {
            device.executeShellCommand("wm set-ignore-orientation-request true")
            device.executeShellCommand("wm size 1270x1600")
            DisplayRotation.freeze(device, Surface.ROTATION_0)
            val geometry = settledGeometry(landscape = false)
            takeScreenshot("right_only_narrow_window")
            println("Narrow window: $geometry")
            assertTrue("app uses the narrow window without letterboxing", geometry.window.height() > geometry.window.width())
            assertEquals("right-side buttons", 8, geometry.chains.size)
            val padSize = geometry.pads.width() / 4
            assertTrue("pad-sized chains fit the window height", 8 * padSize <= geometry.safe.height())
            geometry.chains.forEach { chain ->
                assertInside(geometry.safe, "right-side chain", chain)
                assertTrue("chain $chain is on the right of ${geometry.pads}", chain.left >= geometry.pads.right)
                assertEquals("right-side chain keeps the pad size", padSize, chain.width())
                assertEquals("right-side chain stays square", padSize, chain.height())
            }
            val problems = playLayoutProblems("right_only_narrow_window_check")
            assertTrue(problems.joinToString("\n"), problems.isEmpty())
        } finally {
            device.executeShellCommand("wm size reset")
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()
                    .requestedOrientation = orientation
            }
            device.unfreezeRotation()
            device.executeShellCommand("wm set-ignore-orientation-request $ignoredOrientation")
        }
        quitPlayToMain()
    }

    @Test
    fun testBoundsOutsideTheResizedWindowNeverCountAsSettled() {
        val window = Rect(0, 0, 1080, 2400)
        val stale = Rect(2278, 480, 2336, 538)
        val bounds = settledBounds(By.res("test_menu"), window, timeoutMs = 400L) { stale }
        assertNull("An out-of-window menu must fail the layout check", bounds)
    }

    @Test
    fun testBoundsWaitForTwoMatchingReadingsInsideTheResizedWindow() {
        val window = Rect(0, 0, 1080, 2400)
        val stale = Rect(2278, 480, 2336, 538)
        val current = Rect(980, 480, 1038, 538)
        val readings = listOf(stale, stale, null, current, current).iterator()
        var count = 0
        val bounds = settledBounds(By.res("test_menu"), window, timeoutMs = 10000L) {
            count++
            if (readings.hasNext()) readings.next() else current
        }
        assertEquals(current, bounds)
        assertEquals("Stale or single readings must not end the wait", 5, count)
    }

    @Test
    fun testSettledMenuOutsideTheSafeAreaStillFails() {
        val window = Rect(0, 0, 1080, 2400)
        val safe = Rect(0, 136, 1080, 2337)
        val outside = Rect(980, 50, 1038, 108)
        val bounds = settledBounds(By.res("test_menu"), window, timeoutMs = 1000L) { outside }
        assertNotNull(bounds)
        val problem = safeAreaProblem(safe, "menu button", bounds!!)
        assertNotNull("A settled menu under a system bar must fail", problem)
        assertTrue(problem.orEmpty().contains("reaches outside the safe area"))
        assertNull(safeAreaProblem(safe, "menu button", Rect(980, 150, 1038, 208)))
    }

    @Test
    fun testContentCentreAcceptsSystemInsetsButRejectsAppInsetsAndDisplacedPads() {
        val window = PlayLayoutRect(0, 0, 2460, 1080)
        val content = PlayLayoutRect(0, 0, 2334, 1080)
        val pads = PlayLayoutRect(651, 24, 1683, 1056)
        fun problem(area: PlayLayoutRect, grid: PlayLayoutRect = pads) =
            padCentreProblem(window, content, area, grid, 2.625f, CENTRE_TOLERANCE_DP)
        assertNull("System navigation bar inset must be accepted", problem(content))
        assertNull("Edge-to-edge content must be accepted",
            problem(window, pads.copy(left = 714, right = 1746)))
        assertNotNull("App padding cannot redefine the centre",
            problem(content.copy(left = 20, right = 2314)))
        assertNotNull("Pads more than 2dp away from the content centre must fail",
            problem(content, pads.copy(left = 657, right = 1689)))
    }

    @Test
    fun testRotationMismatchRetriesTheWholeLayoutObservation() {
        enterPlay()
        try {
            var readings = 0
            val recovered = playLayoutProblems("rotation_recovered", Surface.ROTATION_0, readRotation = {
                readings++
                if (readings == 1) Surface.ROTATION_90 else Surface.ROTATION_0
            })
            assertTrue("A rotation corrected during the observation must be read again: $recovered", recovered.isEmpty())
            assertTrue("The complete observation must be repeated", readings > 2)

            val persistent = playLayoutProblems("rotation_still_wrong", Surface.ROTATION_0, readRotation = {
                Surface.ROTATION_90
            })
            assertTrue("A persistently wrong rotation must still fail: $persistent",
                persistent.any { it.contains("display rotation is 1, not 0") })

            var unsupportedReadings = 0
            // Inject unsupported forcing and an unstable actual rotation independently of this OS.
            val unsupported = playLayoutProblems("synthetic_rotation_unavailable", Surface.ROTATION_0,
                orientationOverrideSupported = false, readRotation = {
                    unsupportedReadings++
                    if (unsupportedReadings == 1) Surface.ROTATION_270 else Surface.ROTATION_90
                })
            assertTrue("Unsupported forcing must still check the actual layout: $unsupported", unsupported.isEmpty())
            assertTrue("Even unsupported forcing must retry an unstable actual rotation", unsupportedReadings > 2)
        } finally {
            device.unfreezeRotation()
        }
        quitPlayToMain()
    }

    @Test
    fun testMenuOutsideTheWindowIsReportedAsALayoutFailure() {
        enterPlay()
        val geometry = settledGeometry(landscape = false)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var content: View? = null
        var originalTranslation = 0f
        instrumentation.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED).single()
            content = activity.findViewById(android.R.id.content)
            originalTranslation = content!!.translationX
            // Move the real menu (and its parent) only after the play screen has opened.
            content.translationX = geometry.window.width() * 2f
        }
        try {
            val problems = playLayoutProblems("offscreen_menu")
            assertTrue(
                "A menu outside the window must be reported: $problems",
                problems.any { it.contains("menu button bounds did not settle") }
            )
        } finally {
            instrumentation.runOnMainSync { content!!.translationX = originalTranslation }
        }
        assertNotNull("Menu did not return after restoring its parent", settledBounds(By.desc(str(R.string.menu)), geometry.window))
        quitPlayToMain()
    }

    /**
     * Checks the chain buttons are on screen and records selecting chains 24, 5 and 18 (top left,
     * right and bottom), each followed by a press of the first pad.
     */
    private fun selectChainsOnEverySide(name: String, visibleChains: Int) {
        val geometry = settledGeometry(landscape = false)
        takeScreenshot("many_chains_$name")
        assertEquals("chain buttons shown in $name mode", visibleChains, geometry.chains.size)
        geometry.chains.forEachIndexed { i, chain ->
            assertInside(geometry.safe, "chain button", chain)
            assertTrue("chain button $chain covers the pads ${geometry.pads}", !Rect.intersects(chain, geometry.pads))
            for (j in i + 1 until geometry.chains.size) {
                val other = geometry.chains[j]
                assertTrue("chain buttons $i $chain and $j $other meet", !Rect.intersects(chain, other))
            }
        }
        // Chains 1-8 run down the right, 9-16 right to left below and 17-24 up the left. The pads
        // are taller than wide, so the side columns stay level with them and the rows may not.
        val beside = geometry.chains.filter { it.top < geometry.pads.bottom && it.bottom > geometry.pads.top }
        val right = beside.filter { it.left >= geometry.pads.right }.sortedBy { it.top }
        val bottom = geometry.chains.filter { it.top >= geometry.pads.bottom }.sortedByDescending { it.left }
        val left = beside.filter { it.right <= geometry.pads.left }.sortedByDescending { it.top }
        val chainButtons = right + bottom + left
        assertEquals("chains 1-24 beside and below the pads in $name mode", 24, chainButtons.size)

        openPlayOptions()
        togglePlayOption(R.string.record)
        closePlayOptions()
        val firstPad = Rect(geometry.pads.left, geometry.pads.top, geometry.pads.left + geometry.pads.width() / 3, geometry.pads.top + geometry.pads.height() / 4)
        for (chain in listOf(24, 5, 18)) {
            val button = chainButtons[chain - 1]
            device.click(button.centerX(), button.centerY())
            Thread.sleep(300)
            takeScreenshot("many_chains_${name}_chain_$chain")
            device.click(firstPad.centerX(), firstPad.centerY())
        }
        clearClipboard()
        openPlayOptions()
        togglePlayOption(R.string.record)
        assertTrue("Recording was not copied to the clipboard", waitUntil { clipboardText() != null })
        val log = clipboardText().orEmpty().lines()
        val selected = log.filter { it.startsWith("chain ") }
        assertEquals("chains selected in $name mode: $log", listOf("chain 24", "chain 5", "chain 18"), selected)
        assertEquals("first pad presses in $name mode: $log", 3, log.count { it == "t 1 1" })
        closePlayOptions()
    }

    /** Layout problems in every window of the resize sequence; screenshots are named with [prefix]. */
    private fun playLayoutProblemsAcrossWindows(prefix: String = ""): List<String> {
        val ignoredOrientation = device.executeShellCommand("wm get-ignore-orientation-request").contains("true")
        val problems = mutableListOf<String>()
        problems += playLayoutProblems("${prefix}initial")
        DisplayOverlays.with(device, DisplayOverlays.HOLE_CUTOUT) {
            try {
                val response = device.executeShellCommand("wm set-ignore-orientation-request true")
                val supported = orientationOverrideSupported(response)
                println("Orientation override supported=$supported; response=${response.trim().ifEmpty { "<empty>" }}")
                for ((name, size) in listOf("20x9_hole" to "1080x2460", "16x9" to "1080x1920", "split_800x637dp" to "1672x2100", "16x9_again" to "1080x1920")) {
                    device.executeShellCommand("wm size $size")
                    problems += playLayoutProblems("$prefix${name}_rot90", Surface.ROTATION_90, orientationOverrideSupported = supported)
                    problems += playLayoutProblems("$prefix${name}_rot270", Surface.ROTATION_270, orientationOverrideSupported = supported)
                }
                device.executeShellCommand("wm size 1600x2560")
                problems += playLayoutProblems("${prefix}tablet_upright_letterboxed", Surface.ROTATION_0, orientationOverrideSupported = supported)
            } finally {
                device.executeShellCommand("wm size reset")
                device.unfreezeRotation()
                device.executeShellCommand("wm set-ignore-orientation-request $ignoredOrientation")
            }
        }
        // Resetting size, cutout and sensor orientation queues several separate layouts.
        problems += playLayoutProblems("${prefix}restored", layoutTimeoutMs = 30000L)
        return problems
    }

    /**
     * Geometry once the resized window has been laid out: the same reading twice in a row, and a
     * landscape window when [landscape] (right after a rotation the window can still be upright).
     */
    private fun settledGeometry(landscape: Boolean, timeoutMs: Long = 10000L): PlayGeometry {
        var last: PlayGeometry? = null
        var settled: PlayGeometry? = null
        waitUntil(timeoutMs) {
            val now = playGeometry()
            val shaped = !landscape || now.window.width() > now.window.height()
            if (now == last && shaped && !now.pads.isEmpty) settled = now
            last = now
            settled != null
        }
        assertNotNull("Play screen layout never settled within $timeoutMs ms; last: $last", settled)
        return settled!!
    }

    /**
     * Bounds of a Compose node once accessibility reports the resized window: right after a resize
     * it can still give the previous layout's place, outside the new window. A timeout is a
     * failed observation, never permission to use the last (possibly stale) reading.
     */
    private fun settledBounds(
        selector: BySelector,
        window: Rect,
        timeoutMs: Long = 10000L,
        readBounds: () -> Rect? = {
            try { device.findObject(selector)?.visibleBounds } catch (_: StaleObjectException) { null }
        },
    ): Rect? {
        var last: Rect? = null
        var settled: Rect? = null
        waitUntil(timeoutMs) {
            val now = readBounds()
            if (now != null && !now.isEmpty && now == last && window.contains(now)) settled = now
            last = now
            settled != null
        }
        if (settled == null) println("Bounds did not settle for $selector inside $window within $timeoutMs ms; last: $last")
        return settled
    }

    /**
     * What is wrong with the play screen's layout now: the pad grid off the app content's centre line,
     * anything outside the safe area, or chains, menu, pads and logo covering each other.
     */
    private fun playLayoutProblems(
        name: String,
        rotation: Int? = null,
        layoutTimeoutMs: Long = 10000L,
        attemptsRemaining: Int = 3,
        orientationOverrideSupported: Boolean = true,
        readRotation: () -> Int = { device.displayRotation },
    ): List<String> {
        // A resize can override a rotation that was briefly reported as complete.
        if (rotation != null) DisplayRotation.freeze(device, rotation)
        Thread.sleep(500)
        val geometry = settledGeometry(landscape = orientationOverrideSupported && (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270), timeoutMs = layoutTimeoutMs)
        val problems = mutableListOf<String>()
        fun check(ok: Boolean, problem: () -> String) { if (!ok) problems += "$name ${geometry.window.width()}x${geometry.window.height()}: ${problem()}" }
        val initialRotation = readRotation()
        if (rotation != null && orientationOverrideSupported) check(initialRotation == rotation) { "display rotation is $initialRotation, not $rotation" }
        fun checkInside(what: String, bounds: Rect) {
            safeAreaProblem(geometry.safe, what, bounds)?.let { problem -> check(false) { problem } }
        }

        println("$name geometry: $geometry")
        padCentreProblem(geometry.window.layoutRect(), geometry.safe.layoutRect(), geometry.content.layoutRect(),
            geometry.pads.layoutRect(), context.resources.displayMetrics.density, CENTRE_TOLERANCE_DP)
            ?.let { problem -> check(false) { problem } }
        checkInside("pad grid", geometry.pads)
        check(geometry.chains.isNotEmpty()) { "chain buttons not found" }
        geometry.chains.forEachIndexed { i, chain ->
            checkInside("chain button ${i + 1}", chain)
            check(!Rect.intersects(chain, geometry.pads)) { "chain button ${i + 1} $chain covers the pads ${geometry.pads}" }
        }
        val padsAndChains = geometry.chains + geometry.pads
        val menu = settledBounds(By.desc(str(R.string.menu)), geometry.window)
        check(menu != null) { "menu button bounds did not settle inside ${geometry.window}" }
        menu?.let { m ->
            checkInside("menu button", m)
            padsAndChains.forEach { check(!Rect.intersects(m, it)) { "menu $m covers $it" } }
        }
        val logo = settledBounds(By.res("play_logo"), geometry.window)
        check(logo != null) { "logo bounds did not settle inside ${geometry.window}" }
        logo?.let { l -> (padsAndChains + listOfNotNull(menu)).forEach { check(!Rect.intersects(l, it)) { "logo $l is covered by $it" } } }
        // Native geometry and accessibility are read separately. If another layout landed
        // between them, or either rotation reading missed the request, repeat the whole
        // observation instead of keeping a failure from a transient layout.
        val latest = playGeometry()
        val finalRotation = readRotation()
        val rotationMatches = initialRotation == finalRotation && (!orientationOverrideSupported || rotation == null || initialRotation == rotation)
        if (latest != geometry || !rotationMatches) {
            if (attemptsRemaining > 1) {
                return playLayoutProblems(name, rotation, layoutTimeoutMs, attemptsRemaining - 1, orientationOverrideSupported, readRotation)
            }
            check(false) { "layout or rotation kept changing while reading controls; last: $latest, rotation: $finalRotation" }
        }
        if (!orientationOverrideSupported && rotation != null && initialRotation != rotation && rotationMatches) {
            println("$name UNVERIFIED_OS_CONSTRAINT: requested rotation=$rotation, actual rotation=$initialRotation; " +
                "orientation override is unsupported; layout checked at the actual rotation")
        }
        // Taken last: the display can still be drawing the rotation when the view tree has settled.
        takeScreenshot("pad_grid_$name")
        return problems
    }

    private fun openPlayOptionsWithBack() {
        device.pressBack()
        assertTrue("Back did not open the play option panel", waitUntil { isPlayOptionsOpen() })
    }

    private companion object {
        const val CENTRE_TOLERANCE_DP = 1f
    }
}
