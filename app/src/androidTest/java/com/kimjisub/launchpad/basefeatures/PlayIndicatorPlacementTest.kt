package com.kimjisub.launchpad.basefeatures

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.view.Surface
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.design.view.ChainView
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import org.koin.dsl.module
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Where the play indicator goes in the window the play screen has, told through a lost audio output,
 * whose red mark stays until the pack is left: beside the pads where 48 dp are free there, else above
 * them; where neither has room it is not drawn, and the menu button carries the mark, through "Hide UI"
 * too. The menu tells the lost output at its top, with "Load again", in every case, and a box above the
 * pads is left out while the menu is open over it. In every case the box draws no words, covers no pad,
 * chain or menu button, and its announcer stays for screen readers, over the drawn mark or, while
 * nothing is drawn or the menu is open, in a one-dp corner. The test takes whatever window the device
 * gives and prints the room it measured and the case it found, so runs on narrower windows show the
 * other cases.
 */
@RunWith(AndroidJUnit4::class)
class PlayIndicatorPlacementTest : PlaybackScreenTest() {
    @Test fun aLostOutputIsShownWhereThereIsRoomAndOtherwiseInTheMenu() = openWithTheOutputLost()

    /**
     * The same with Pro light mode's chains shown on every side, in the display's own window and in
     * narrower ones, as in split screen: the display's long side is cut to 60, 53 and 49 percent, still
     * longer than the short side, so the pads and chains come to fill the window's width and the room
     * beside them narrows below 48 dp.
     */
    @Test fun inNarrowerWindowsALostOutputIsShownWhereThereIsRoomAndOtherwiseInTheMenu() {
        openWithTheOutputLost(proLight = true)
        val physical = DisplaySettings.readMetrics(screen.device).size
        val portrait = physical.first < physical.second
        val (short, long) = minOf(physical.first, physical.second) to maxOf(physical.first, physical.second)
        for (fraction in listOf(0.6, 0.53, 0.49)) {
            val cut = (long * fraction).toInt()
            withDisplaySize(if (portrait) short to cut else cut to short) {
                screen.install() // Closing the play screen removed the pack.
                openWithTheOutputLost(proLight = true)
            }
        }
    }

    /** Set while the display size is changed on Android 13 or 14, where the rotation is left free. */
    private var resizedWithoutLock = false

    /**
     * Runs [block] with the display at [size], landscape, and restores both after. From Android 15 the
     * suite's display settings lock the rotation and put the lock back. On Android 13 and 14 no lock
     * survives the size change ([DisplaySettings.keepsRotationLock]), so the rotation is left free and
     * the play screen's own landscape request turns the display; a lock to the natural rotation is
     * freed for that time, and any other lock is refused by [DisplaySettings.with] before anything
     * changes. Before, a size change can
     * re-lock the rotation to the portrait one (see [DisplaySettings.withPhoneDisplay]), so the rotation
     * preference read first is written again after each size change and read back.
     */
    private fun withDisplaySize(size: Pair<Int, Int>, block: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val landscape = if (size.first > size.second) Surface.ROTATION_0 else Surface.ROTATION_90
            val lock = if (DisplaySettings.keepsRotationLock) landscape else null
            // A lock to the natural rotation, as a phone's portrait home screen leaves, is freed for the
            // size change and written again once the size is back, when the home screen shows that rotation.
            val previous = DisplaySettings.read(screen.device).rotation
            val freed = lock == null && previous == "lock ${Surface.ROTATION_0}"
            if (freed) DisplaySettings.writeRotation(screen.device, "free")
            resizedWithoutLock = lock == null
            try {
                DisplaySettings.with(screen.device, size = size, rotation = lock, block = block)
            } finally {
                resizedWithoutLock = false
                if (freed) DisplaySettings.writeRotation(screen.device, previous)
            }
            return
        }
        val rotation = shell("settings get system user_rotation").trim()
        fun putRotationBack() {
            if (rotation == "null") return
            Thread.sleep(1000)
            screen.await("The rotation preference did not return to $rotation") {
                Thread.sleep(500)
                if (shell("settings get system user_rotation").trim() == rotation) return@await true
                shell("settings put system user_rotation $rotation")
                false
            }
        }
        try {
            shell("wm size ${size.first}x${size.second}")
            screen.await("The display size did not change") { shell("wm size").contains("Override size") }
            putRotationBack()
            block()
        } finally {
            shell("wm size reset")
            screen.await("The display size override remained") { !shell("wm size").contains("Override size") }
            putRotationBack()
        }
    }

    /**
     * The same in a portrait window, as a large screen gives a landscape app from Android 16 and as a
     * split screen can: the pads and chains fill its width, so with Pro light mode's chains on every
     * side the room beside them is under 40 dp, and the row above them is tall.
     */
    @Test fun inAPortraitWindowALostOutputIsShownAboveThePads() {
        DisplaySettings.OrientationOverride(screen.device, screen.context).use { display ->
            openWithTheOutputLost(proLight = true) {
                val activity = screen.resumed()
                screen.onMain { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
                display.show(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
                screen.await("The play screen did not turn to portrait") {
                    screen.onMain { activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
                }
                Thread.sleep(1000)
            }
        }
    }

    /**
     * Whether the status bar stays drawn over the play screen's window for 3 s. On the Android 14
     * emulator, after the display size changes with the rotation left free, the system sometimes leaves
     * the status bar's window over the play screen while the play screen asks for it hidden: the system
     * turns the display after the size change and does not finish hiding the bar. The bar then covers
     * the top-left corner where the announcer waits, so screen readers do not reach the announcer.
     * That is the display change on the test device, not what this test checks. A play screen that asks
     * for the bar shown fails here, since that is the app's own doing.
     */
    private fun statusBarStaysOverThePlayScreen(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val window = screen.onMain { screen.bounds(screen.resumed().window.decorView) }
        fun barOverTheWindow() = screen.automation().windows.any { system ->
            val bounds = Rect().also(system::getBoundsInScreen)
            system.type == AccessibilityWindowInfo.TYPE_SYSTEM && bounds.top <= window.top &&
                bounds.height() < window.height() / 4 && Rect.intersects(bounds, window)
        }
        if (screen.within(3000) { !barOverTheWindow() }) return false
        val asksShown = screen.onMain {
            screen.resumed().window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.statusBars()) == true
        }
        assertFalse("The play screen asks for the status bar to be shown", asksShown)
        return true
    }

    private fun shownChains(): Int = screen.onMain {
        screen.views(screen.resumed().window.decorView).count { it is ChainView && it.isShown }
    }

    private fun shell(command: String): String = screen.device.executeShellCommand(command)

    private fun openWithTheOutputLost(proLight: Boolean = false, reopened: Boolean = false, arrange: () -> Unit = {}) {
        var reopen = false
        val outputGone = AtomicBoolean(false)
        val engine = object : SoundRunner.Engine by audio {
            override fun start(): Boolean = !outputGone.get() && audio.start()
        }
        val binding = module { single<SoundRunner.Engine> { engine } }
        loadKoinModules(binding)
        try {
            screen.openPlay()
            val vm = screen.vm()
            outputGone.set(true)
            val stops = audio.stops.get()
            screen.onMain { vm.soundRunner!!.pauseStream() }
            screen.await("Output did not close") { audio.stops.get() > stops }
            screen.onMain { vm.soundRunner!!.resumeStream() }
            screen.await("The output was not lost") { screen.onMain { vm.audioOutputLost } }
            if (proLight) {
                val before = shownChains()
                screen.onMain { vm.scbProLightMode.setChecked(true) }
                screen.await("Pro light mode showed no more chains") { shownChains() > before }
                Thread.sleep(500)
            }
            arrange()
            // After a size change with the rotation free, a status bar the system left drawn is cleared
            // by closing the play screen and opening it again, once; if it stays then too, the test fails.
            if (resizedWithoutLock && statusBarStaysOverThePlayScreen()) {
                assertFalse(
                    "After the display size change the status bar stayed over the play screen, which asks for it hidden, " +
                        "also after closing and opening the play screen again",
                    reopened,
                )
                println("The status bar stayed over the play screen after the display size change; closing and opening the play screen again")
                reopen = true
            } else {
                checkPlacement()
            }
        } finally {
            try {
                if (proLight) runCatching { screen.onMain { screen.vm().scbProLightMode.setChecked(false) } }
                screen.close()
            } finally {
                unloadKoinModules(binding)
            }
        }
        if (reopen) {
            screen.install() // Closing the play screen removed the pack.
            openWithTheOutputLost(proLight, reopened = true, arrange = arrange)
        }
    }

    private fun checkPlacement() {
        val metrics = screen.onMain { screen.resumed().resources.displayMetrics }
        val density = metrics.density
        fun dp(px: Int) = "%.1f dp".format(px / density)
        val pads = screen.padBounds().reduce { all, pad -> Rect(all).apply { union(pad) } }
        val (window, chains) = screen.onMain {
            val decor = screen.resumed().window.decorView
            screen.bounds(decor) to screen.views(decor).filterIsInstance<ChainView>().filter { it.isShown }.map(screen::bounds)
        }
        val menu = screen.node(By.desc(screen.text(R.string.menu))).visibleBounds
        val shown = chains.filter { it.width() > 0 && it.height() > 0 } + pads
        val leftEdge = shown.minOf { it.left }
        val topEdge = shown.minOf { it.top }
        // The announcer moves over the drawn mark a frame after the mark is laid out.
        Thread.sleep(500)
        val announcer = screen.node(By.res("play_indicator_announcer")).visibleBounds
        // A box holding only the mark is the mark's size, and the announcer lies over all of it, so the box
        // is left out of the tree under it: Compose leaves out what an element drawn above covers fully.
        // The announcer lies there only while the box is drawn, and is a one-dp corner otherwise.
        val indicator = when {
            screen.within(2000) { screen.has(By.res("play_indicator")) } -> screen.node(By.res("play_indicator")).visibleBounds
            announcer.height() > density + 1 -> announcer
            else -> null
        }
        val case = when {
            indicator == null -> "not drawn"
            indicator.right <= leftEdge -> "beside the pads"
            else -> "above the pads"
        }
        val proLight = screen.onMain { screen.vm().scbProLightMode.isChecked() }
        val name = "indicator-${case.replace(' ', '-')}-${window.width()}x${window.height()}-${metrics.densityDpi}${if (proLight) "-pro" else ""}"
        println(
            "Play indicator $case: window $window (${dp(window.width())} x ${dp(window.height())}), pads $pads, " +
                "pro light $proLight, " +
                "left of pads and chains ${dp(leftEdge - window.left)}, above them ${dp(topEdge - window.top)} (with the system bars), " +
                "indicator $indicator, announcer $announcer, menu $menu",
        )
        screen.capture(name)

        if (indicator != null) {
            for (obstacle in shown + menu) {
                assertFalse("The indicator $indicator covers $obstacle", Rect.intersects(indicator, obstacle))
            }
            assertTrue("The announcer $announcer is not over the drawn mark in $indicator", indicator.contains(announcer))
            screen.assertIndicatorDrawsNoSentence()
        } else {
            assertTrue("The announcer $announcer is drawn as a mark", announcer.height() <= density + 1)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val state = screen.automation().rootInActiveWindow?.let { state(it, screen.text(R.string.menu)) }
            val expected = if (indicator == null) screen.text(R.string.sound_output_unavailable_state) else null
            assertEquals("The menu button's state", expected, state)
        }
        if (indicator == null) {
            // "Hide UI" hides the logo and the menu column, but not the menu button that tells the lost
            // output where the indicator has no room.
            val logo = screen.has(By.res("play_logo"))
            screen.onMain { screen.vm().scbHideUI.setChecked(true) }
            try {
                if (logo) screen.await("Hide UI left the logo") { !screen.has(By.res("play_logo")) }
                assertTrue("Hide UI hid the menu button that tells the lost output", screen.has(By.desc(screen.text(R.string.menu))))
                screen.capture("$name-hide-ui")
            } finally {
                screen.onMain { screen.vm().scbHideUI.setChecked(false) }
            }
        }
        screen.options()
        // The menu tells the lost output at its top in every case, beside the one thing that helps.
        screen.node(By.res("menu_output_lost"))
        screen.node(By.res("menu_output_reload"))
        if (case == "above the pads") {
            screen.await("The box above the pads shows under the open menu") { !screen.has(By.res("play_indicator")) }
        }
        // The open menu covers the mark, so the announcer waits in its corner rather than lying over the
        // menu's title, where touching it would read the lost output instead.
        val panel = screen.node(By.res("play_options")).visibleBounds
        var inMenu = Rect()
        screen.await({ "The announcer $inMenu is not in its corner while the menu $panel is open" }) {
            inMenu = screen.node(By.res("play_indicator_announcer")).visibleBounds
            inMenu.height() <= density + 1 && !Rect.intersects(inMenu, panel)
        }
        screen.capture("$name-menu")
    }

    /** The state description of the node described as [description], or null. */
    private fun state(node: AccessibilityNodeInfo, description: String): String? {
        if (node.contentDescription?.toString() == description) return node.stateDescription?.toString()
        for (i in 0 until node.childCount) node.getChild(i)?.let { child -> state(child, description)?.let { return it } }
        return null
    }
}
