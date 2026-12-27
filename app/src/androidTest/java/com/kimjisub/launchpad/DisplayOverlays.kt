package com.kimjisub.launchpad

import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.uiautomator.UiDevice
import kotlin.math.roundToInt

/**
 * Switches the system's emulated navigation mode or display cutout for the length of a block, then
 * puts back whatever each category had before. These are device-wide settings: one left on runs
 * every later test on the same emulator under it.
 *
 * `cmd overlay` returns before the system has applied the change: on Android 13 the navigation bar
 * window takes one to three seconds to follow. Starting another overlay change or a rotation in that
 * time can leave the bar, and the windows laid out around it, in a mode no overlay asks for. So when
 * a navigation overlay is switched, both the change and the restore wait until the navigation bar
 * has the mode and size the enabled overlays define. That wait reads the overlays' values with
 * `cmd overlay lookup`, which Android 11 added, so below it a navigation overlay is switched without
 * waiting, as before. Switching only the cutout does not wait on any version.
 *
 * A navigation overlay change also makes the home app relaunch, and with a busy device that takes
 * several seconds. Opening an app screen while it is relaunching made the system time out pausing
 * it and show its "isn't responding" dialog over the app. So whenever the home app is in front, the
 * navigation wait first lets it settle from any earlier change, and after the change waits until it
 * has relaunched and drawn again (see [SystemWindowState.home]). A home app behind another screen
 * relaunches only when it comes back to the front, which the next navigation change waits for.
 *
 * Before switching a navigation overlay the wait also lets the bar finish whatever mode the enabled
 * overlays already define, so a restore an earlier test could not see through is finished, or named
 * as the failure, before this test changes anything. Every one of these waits on the system gives
 * up by [SystemWait]: after [APPLY_TIMEOUT_MS] in which what it reads stays the same, not counting
 * time the device took to answer a read at all, and in any case after [APPLY_LIMIT_MS].
 */
object DisplayOverlays {
    private const val NAVIGATION = "com.android.internal.systemui.navbar."
    private const val SAMSUNG_GESTURES = "navigation_bar_gesture_while_hidden"
    private const val CUTOUT = "com.android.internal.display.cutout.emulation."
    const val THREE_BUTTON_NAVIGATION = NAVIGATION + "threebutton"
    const val GESTURAL_NAVIGATION = NAVIGATION + "gestural"
    const val HOLE_CUTOUT = CUTOUT + "hole"
    private const val APPLY_TIMEOUT_MS = 10000L
    private const val APPLY_LIMIT_MS = 300000L
    private const val READ_STALL_MS = 2000L
    private const val POLL_MS = 100L
    private const val HOME_STEADY_MS = 500L
    private const val TASKBAR_MIN_SMALLEST_WIDTH_DP = 600
    private const val TAG = "DisplayOverlays"
    private val CAN_LOOK_UP_OVERLAYS = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    private val SAMSUNG_LEGACY_NAVIGATION = Build.VERSION.SDK_INT in 31..32 &&
        Build.MANUFACTURER.equals("samsung", ignoreCase = true)
    private const val EXTRA_NAVIGATION_BAR = "ITYPE_EXTRA_NAVIGATION_BAR"
    private val NAVIGATION_BAR_SOURCE =
        Regex("""InsetsSource [^\n]*type=(ITYPE_NAVIGATION_BAR|$EXTRA_NAVIGATION_BAR|navigationBars) frame=\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)][^\n]*""")
    /** The window a source provider's block in `dumpsys window displays` names, such as `NavigationBar0`. */
    private val PROVIDER_WINDOW = Regex("""mWindowContainer=Window\{\S+ u\d+ ([^\}\n]+)\}""")
    /** SystemUI's own navigation bar window, `NavigationBar0` on the default display. */
    private const val SYSTEM_UI_NAVIGATION_BAR_WINDOW = "NavigationBar"

    fun <T> with(device: UiDevice, vararg overlays: String, block: () -> T): T {
        val previous = overlays.map(::categoryOf).associateWith { enabledIn(device, it) }
        // Samsung's Android 12 SystemUI also uses this preference to choose navigation mode.
        // Changing only the framework overlay changes its dimensions but leaves button mode on.
        val previousSamsungGestures = if (SAMSUNG_LEGACY_NAVIGATION && NAVIGATION in previous
        ) device.executeShellCommand("settings get global $SAMSUNG_GESTURES").trim()
            .takeIf { it == "0" || it == "1" } else null
        val waits = NAVIGATION in previous && CAN_LOOK_UP_OVERLAYS
        val awaitApplied = { step: String ->
            if (waits) {
                awaitNavigationBar(device, step)
                awaitHomeSettled(device)
            }
        }
        var failure: Throwable? = null
        try {
            awaitApplied("before switching to ${overlays.joinToString()}")
            // One UI must select the mode before it receives the framework's matching resources.
            if (previousSamsungGestures != null) {
                val gestures = if (GESTURAL_NAVIGATION in overlays) "1" else "0"
                device.executeShellCommand("settings put global $SAMSUNG_GESTURES $gestures")
            }
            overlays.forEach {
                val result = device.executeShellCommand("cmd overlay enable-exclusive --category $it")
                check(result.isBlank()) { "Could not enable $it: $result" }
            }
            awaitApplied("after switching to ${overlays.joinToString()}")
            return block()
        } catch (t: Throwable) {
            failure = t
            throw t
        } finally {
            if (previousSamsungGestures != null) {
                device.executeShellCommand("settings put global $SAMSUNG_GESTURES $previousSamsungGestures")
            }
            previous.forEach { (category, overlay) ->
                if (overlay != null) device.executeShellCommand("cmd overlay enable-exclusive --category $overlay")
                else enabledIn(device, category)?.let { device.executeShellCommand("cmd overlay disable $it") }
            }
            try {
                awaitApplied("after restoring ${previous.entries.joinToString { (category, overlay) -> overlay ?: "no ${category}* overlay" }}")
            } catch (t: Throwable) {
                failure?.addSuppressed(t) ?: throw t
            }
        }
    }

    /**
     * Waits until SystemUI reports the navigation mode the overlays now define and the navigation bar
     * window is as thick as that mode makes it: a bar along the bottom takes the bar height for the
     * display's orientation, a bar on a side takes the bar width, and a tablet's taskbar takes the
     * taskbar height. Which of these the bar is follows the window that provides it, not the display
     * size alone. Each different state it reads is logged, so a run that passes slowly shows what the
     * system went through as well.
     */
    private fun awaitNavigationBar(device: UiDevice, step: String) {
        val mode = lookup(device, "integer/config_navBarInteractionMode")
        val heightDp = dip(lookup(device, "dimen/navigation_bar_height"))
        val landscapeHeightDp = dip(lookup(device, "dimen/navigation_bar_height_landscape"))
        val widthDp = dip(lookup(device, "dimen/navigation_bar_width"))
        val settings = DisplaySettings.read(device)
        val scale = settings.density / 160f
        val (displayWidth, displayHeight) = settings.size
        val longestSide = maxOf(displayWidth, displayHeight)
        // From Android 12L, three-button navigation on a tablet is provided by the taskbar, unless
        // System UI's own navigation bar window provides it (see systemUiBar below). The taskbar's
        // inset uses taskbar_frame_height, not the phone navigation_bar_height resources.
        val tablet = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2 &&
            minOf(displayWidth, displayHeight) / scale >= TASKBAR_MIN_SMALLEST_WIDTH_DP
        val taskbarHeightDp = if (tablet) dip(lookup(device, "dimen/taskbar_frame_height")) else null
        // Older launchers may not have transient taskbars. Read their size only when the
        // navigation source advertises the transient taskbar's resizing behavior.
        val transientTaskbarHeightDp by lazy {
            val homePackage = checkNotNull(SystemWindowState.homeActivity(device)).substringBefore('/')
            dip(lookup(device, "dimen/transient_taskbar_stashed_height", homePackage))
        }
        var state: String
        val wait = SystemWait(SystemClock.elapsedRealtime(), APPLY_TIMEOUT_MS, APPLY_LIMIT_MS, READ_STALL_MS)
        while (true) {
            val readStart = SystemClock.elapsedRealtime()
            // One UI keeps the AOSP secure preference at 0 even with its gesture bar visible.
            val reported = if (SAMSUNG_LEGACY_NAVIGATION) {
                when (device.executeShellCommand("settings get global $SAMSUNG_GESTURES").trim()) {
                    "1" -> "2"
                    "0" -> "0"
                    else -> device.executeShellCommand("settings get secure navigation_mode").trim()
                }
            } else device.executeShellCommand("settings get secure navigation_mode").trim()
            // On an Android 13 tablet the ITYPE_NAVIGATION_BAR source stays empty and the taskbar is
            // reported as ITYPE_EXTRA_NAVIGATION_BAR, which apps receive as their navigation bar inset.
            val displays = device.executeShellCommand("dumpsys window displays")
            val sources = NAVIGATION_BAR_SOURCE.findAll(displays).toList()
            val readEnd = SystemClock.elapsedRealtime()
            val source = sources.firstOrNull { it.frame().let { (l, t, r, b) -> r > l && b > t } } ?: sources.firstOrNull()
            val type = source?.groupValues?.get(1)
            val bar = source?.frame()
            val flags = source?.value.orEmpty().substringAfter("flags=", "").substringBefore(' ')
            val provider = bar?.let { providerWindow(displays, it) }
            // A display the size of a tablet is not enough for a taskbar: Samsung's System UI on a
            // phone keeps its own navigation bar at any density, sized by the phone resources.
            val systemUiBar = provider?.startsWith(SYSTEM_UI_NAVIGATION_BAR_WINDOW) == true
            state = "mode=$reported type=$type bar=$bar flags=$flags window=$provider " +
                "sources=${sources.map { it.groupValues[1] to it.frame() }}"
            val giveUp = wait.giveUpAfter(state, readStart, readEnd)
            if (wait.changed) Log.i(TAG, "Navigation bar $step, ${readEnd - readStart}ms read: $state")
            if (reported == mode && bar != null) {
                val (left, top, right, bottom) = bar
                val width = right - left
                val height = bottom - top
                val expected = when {
                    width <= height -> widthDp
                    // The Android 13 taskbar keeps the same height in gesture navigation: it has no
                    // transient form yet, so only the reported mode tells the two apart.
                    type == EXTRA_NAVIGATION_BAR -> checkNotNull(taskbarHeightDp) { "Taskbar inset on a display that is not a tablet: $state" }
                    systemUiBar -> if (width >= longestSide) landscapeHeightDp else heightDp
                    tablet && mode == "0" -> taskbarHeightDp!!
                    tablet && mode == "2" && "ANIMATE_RESIZING" in flags -> transientTaskbarHeightDp
                    tablet && mode == "2" && "SUPPRESS_SCRIM" in flags && "INSETS_ROUNDED_CORNER" in flags -> taskbarHeightDp!!
                    width >= longestSide -> landscapeHeightDp
                    else -> heightDp
                }
                if (minOf(width, height) == (expected * scale).roundToInt()) {
                    Log.i(TAG, "Navigation bar reached mode $mode $step: ${wait.describe(readEnd)}")
                    return
                }
            }
            if (giveUp) break
            SystemClock.sleep(POLL_MS)
        }
        val described = wait.describe(SystemClock.elapsedRealtime())
        throw AssertionError(
            "Navigation bar did not reach mode $mode (height ${heightDp}dp, landscape ${landscapeHeightDp}dp, " +
                "width ${widthDp}dp, taskbar ${taskbarHeightDp}dp) $step; gave up $described: $state " +
                "(enabled navigation overlay: ${enabledIn(device, NAVIGATION)})" + SystemWindowState.describeNotResponding(device),
        )
    }

    /**
     * Waits, when the home app is in front, until it has stayed settled for [HOME_STEADY_MS]: a
     * relaunch the overlay change caused may start a moment after the navigation bar has changed.
     * Its "isn't responding" dialog is never answered; the wait fails naming it instead.
     */
    private fun awaitHomeSettled(device: UiDevice) {
        val home = SystemWindowState.homeActivity(device) ?: return
        var steadySince: Long? = null
        var detail: String
        val start = SystemClock.elapsedRealtime()
        val wait = SystemWait(start, APPLY_TIMEOUT_MS, APPLY_LIMIT_MS, READ_STALL_MS)
        while (true) {
            val readStart = SystemClock.elapsedRealtime()
            val state = SystemWindowState.home(
                home,
                device.executeShellCommand("dumpsys activity activities"),
                device.executeShellCommand("dumpsys window windows"),
            )
            if (!state.inFront) return
            detail = state.detail
            val now = SystemClock.elapsedRealtime()
            val giveUp = wait.giveUpAfter("settled=${state.settled} $detail", readStart, now)
            if (!state.settled) {
                steadySince = null
            } else {
                val since = steadySince ?: now.also { steadySince = it }
                if (now - since >= HOME_STEADY_MS) {
                    Log.i(TAG, "Home app $home settled ${since - start}ms after the wait began: ${wait.describe(now)}")
                    return
                }
            }
            if (giveUp) break
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError(
            "Home app $home did not settle around a navigation overlay change " +
                "(a wait on the system, not on the app under test); gave up ${wait.describe(SystemClock.elapsedRealtime())}: $detail" +
                SystemWindowState.describeNotResponding(device),
        )
    }

    private fun lookup(device: UiDevice, resource: String, packageName: String = "android"): String {
        val value = device.executeShellCommand("cmd overlay lookup $packageName $packageName:$resource").trim()
        check(value.isNotEmpty() && value.first().isDigit()) {
            "Cannot read $packageName:$resource for the navigation overlay wait (API ${Build.VERSION.SDK_INT}): $value"
        }
        return value
    }

    private fun dip(value: String) = value.removeSuffix("dip").toFloat()

    /**
     * The window that provides the navigation source covering [frame]: the `mWindowContainer` of the
     * `InsetsSourceProvider` block whose source has that frame, or null where the dump names none.
     */
    private fun providerWindow(displays: String, frame: List<Int>): String? =
        displays.split("InsetsSourceProvider").drop(1).firstNotNullOfOrNull { block ->
            val source = NAVIGATION_BAR_SOURCE.find(block.substringBefore("mWindowContainer="))
            if (source?.frame() == frame) PROVIDER_WINDOW.find(block)?.groupValues?.get(1) else null
        }

    private fun MatchResult.frame() = groupValues.drop(2).map(String::toInt)

    private fun categoryOf(overlay: String) = listOf(NAVIGATION, CUTOUT).first { overlay.startsWith(it) }

    private fun enabledIn(device: UiDevice, category: String): String? =
        device.executeShellCommand("cmd overlay list").lines().map { it.trim() }
            .filter { it.startsWith("[x]") }.map { it.substringAfter("]").trim() }
            .firstOrNull { it.startsWith(category) }
}
