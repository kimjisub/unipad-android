package com.kimjisub.launchpad

import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice

/** Device-wide display overrides, restored only after their window configuration has settled. */
internal object DisplaySettings {
    internal const val APPLY_TIMEOUT_MS = 10000L
    /** How long a written user rotation must stay as written before it counts as kept. */
    internal const val ROTATION_HOLD_MS = 500L
    /** Writes of one user rotation, the first included, before Android replacing it is a failure. */
    internal const val ROTATION_WRITES = 3
    /**
     * How long after a write a different read-back is taken as the value from before it rather than
     * a replacement. Right after a density change the first read-back was the old value in 26% of
     * writes, and matched within 145 ms at the latest.
     */
    internal const val ROTATION_READ_LAG_MS = 300L
    private const val ROTATION_READ_POLL_MS = 50L
    private val SIZE = Regex("""(\d+)x(\d+)""")
    private val ROTATION_FIELDS = listOf("mDisplayRotation", "mRotation")
        .map { Regex("\\b$it=ROTATION_(0|90|180|270)\\b") }

    data class State(
        val size: Pair<Int, Int>,
        val density: Int,
        val sizeOverride: Pair<Int, Int>?,
        val densityOverride: Int?,
        val rotation: String,
    )

    /** The size and density overrides, which `wm` has on every supported version. */
    internal data class Metrics(
        val size: Pair<Int, Int>,
        val density: Int,
        val sizeOverride: Pair<Int, Int>?,
        val densityOverride: Int?,
    )

    internal fun readMetrics(device: UiDevice): Metrics {
        val sizes = device.executeShellCommand("wm size")
        fun size(prefix: String) = sizes.lineSequence().firstOrNull { it.startsWith(prefix) }
            ?.let { SIZE.find(it)!!.destructured.let { (w, h) -> w.toInt() to h.toInt() } }
        val densities = device.executeShellCommand("wm density")
        fun density(prefix: String) = densities.lineSequence().firstOrNull { it.startsWith(prefix) }
            ?.substringAfter(":")?.trim()?.toInt()
        val sizeOverride = size("Override size:")
        val densityOverride = density("Override density:")
        return Metrics(
            sizeOverride ?: checkNotNull(size("Physical size:")),
            densityOverride ?: checkNotNull(density("Physical density:")),
            sizeOverride, densityOverride,
        )
    }

    /** Also reads the user rotation preference, which `wm` can read back from Android 12. */
    fun read(device: UiDevice): State {
        val metrics = readMetrics(device)
        val rotation = device.executeShellCommand("wm user-rotation").trim()
        check(rotation.matches(Regex("free|lock [0-3]"))) { "Cannot save display rotation: $rotation" }
        return State(metrics.size, metrics.density, metrics.sizeOverride, metrics.densityOverride, rotation)
    }

    private fun setSize(device: UiDevice, size: Pair<Int, Int>?) {
        device.executeShellCommand(size?.let { "wm size ${it.first}x${it.second}" } ?: "wm size reset")
    }

    private fun setDensity(device: UiDevice, density: Int?) {
        device.executeShellCommand(density?.let { "wm density $it" } ?: "wm density reset")
    }

    /**
     * From Android 16, a display at least 600dp wide ignores the orientation an app targeting
     * API 36 or later requests, so such a test has to turn the display itself.
     */
    fun ignoresOrientationRequests(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 36 && context.applicationInfo.targetSdkVersion >= 36 &&
            context.resources.configuration.smallestScreenWidthDp >= 600

    /** The display rotation that shows [orientation], an [ActivityInfo] screen orientation, on this display. */
    fun rotationShowing(device: UiDevice, orientation: Int): Int {
        val (width, height) = readMetrics(device).size
        val naturallyLandscape = width > height
        return when (orientation) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE ->
                if (naturallyLandscape) Surface.ROTATION_0 else Surface.ROTATION_90
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE ->
                if (naturallyLandscape) Surface.ROTATION_180 else Surface.ROTATION_270
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT ->
                if (naturallyLandscape) Surface.ROTATION_270 else Surface.ROTATION_0
            else -> throw IllegalArgumentException("No single display rotation shows orientation $orientation")
        }
    }

    /**
     * Turns the display itself to the orientation an activity requested, on a display that ignores
     * that request ([ignoresOrientationRequests]); elsewhere it does nothing. Closing it returns the
     * rotation preference saved before the first turn and waits until the display has applied it.
     */
    class OrientationOverride(private val device: UiDevice, private val context: Context) : AutoCloseable {
        private var previous: State? = null

        fun show(orientation: Int) {
            if (!ignoresOrientationRequests(context)) return
            if (previous == null) previous = read(device)
            keepUserRotation(device, "lock ${rotationShowing(device, orientation)}")
        }

        override fun close() {
            val state = previous ?: return
            previous = null
            setUserRotation(device, state.size, state.density, state.rotation)
        }
    }

    /**
     * A phone display of [size] (portrait, as a phone reports it) and [density], turned to landscape as
     * the app runs on a phone. A naturally landscape display (a tablet) given only the size stays
     * portrait and shows the landscape app in a small letterboxed window. Before Android 12 `wm`
     * cannot read back the user rotation preference to restore it, and on Android 12 a size or
     * density change re-locks a rotation lock to the portrait home screen's rotation (see [with]),
     * so through Android 12 only the size and density change, and the landscape app turns a phone
     * display itself. A rotation lock it cannot keep is refused (see [withSizeAndDensity]).
     */
    fun <T> withPhoneDisplay(device: UiDevice, size: Pair<Int, Int>, density: Int, block: () -> T): T =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) with(device, size, density, Surface.ROTATION_90, block)
        else withSizeAndDensity(device, size, density, block)

    /**
     * Below Android 13 a size or density change makes the navigation bar re-lock a locked rotation to
     * the natural one, and nothing reports when it has, so only a setting that re-locking leaves as
     * it is (auto-rotate on, or locked to the natural rotation) is changed around; any other lock is
     * refused before anything changes.
     */
    private fun <T> withSizeAndDensity(device: UiDevice, size: Pair<Int, Int>, density: Int, block: () -> T): T {
        val autoRotate = device.executeShellCommand("settings get system accelerometer_rotation").trim()
        val userRotation = device.executeShellCommand("settings get system user_rotation").trim()
        check(autoRotate == "1" || userRotation in setOf("0", "null")) {
            "Display rotation is locked to $userRotation, which a size or density change before Android 13 " +
                "re-locks to ${Surface.ROTATION_0}; turn auto-rotate on or lock it to ${Surface.ROTATION_0} first"
        }
        val previous = readMetrics(device)
        try {
            setSize(device, size)
            setDensity(device, density)
            return block()
        } finally {
            setSize(device, previous.sizeOverride)
            setDensity(device, previous.densityOverride)
        }
    }

    /**
     * The display transition encloses overlay changes, so neither apply nor restore races them.
     * Requires Android 13: on Android 12 the navigation bar is rebuilt after a size or density
     * change, and while the rotation is locked and the display shows its natural rotation, it
     * re-locks the rotation there, overwriting the lock this writes or restores.
     */
    fun <T> with(
        device: UiDevice,
        size: Pair<Int, Int>? = null,
        density: Int? = null,
        rotation: Int,
        block: () -> T,
    ): T {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            "A rotation lock with a size or density change needs Android 13; use withPhoneDisplay"
        }
        val previous = read(device)
        var failure: Throwable? = null
        try {
            if (size != null) setSize(device, size)
            if (density != null) setDensity(device, density)
            setUserRotation(device, size ?: previous.size, density ?: previous.density, "lock $rotation")
            return block()
        } catch (t: Throwable) {
            failure = t
            throw t
        } finally {
            try {
                if (size != null) setSize(device, previous.sizeOverride)
                if (density != null) setDensity(device, previous.densityOverride)
                setUserRotation(device, previous.size, previous.density, previous.rotation)
            } catch (t: Throwable) {
                failure?.addSuppressed(t) ?: throw t
            }
        }
    }

    /**
     * Writes the user rotation preference [rotation] (`free` or `lock N`) and waits until the display
     * has applied it.
     *
     * Android 15 puts back a rotation it saved earlier. When a screen that fixes its orientation
     * (`nosensor`, as a phone's home screen does) comes to the front while the rotation is locked,
     * `DisplayRotationReversionController` saves the locked rotation, and when that screen leaves the
     * front it writes the saved rotation again if the rotation is still locked, over any lock written
     * in between; a save can also be left over from earlier. A lock written while the home screen is
     * in front was overwritten 38–56 ms later, once during a density change and once when an app
     * opened. So a home screen in front is left for a blank screen of this test app
     * while the rotation is written (see [writeUserRotation]), and a rotation the system replaces
     * is written again, [ROTATION_WRITES] writes in all, before failing with the reason. A read-back
     * that differs within [ROTATION_READ_LAG_MS] of a write is read again, not taken as replaced.
     *
     * The rest reads the applied window configuration, rather than the overrides the shell just
     * accepted. The user rotation lock is a preference: a portrait-only launcher or a landscape
     * activity can override it. Wait for size, density and layout at the actual rotation; callers
     * that require a particular orientation check it after opening their activity. The preference
     * itself must read back exactly as written, and still so [ROTATION_HOLD_MS] after it was last
     * written, before the same deadline, even when the activity ignores it.
     */
    private fun setUserRotation(device: UiDevice, size: Pair<Int, Int>, density: Int, rotation: String) =
        awaitUserRotation(
            rotation = rotation,
            target = "size=$size density=$density at the actual rotation",
            write = { writeUserRotation(device, rotation) },
            read = { device.executeShellCommand("wm user-rotation").trim() },
            windows = { device.executeShellCommand("dumpsys window displays") },
            applied = { windows, userRotation -> applied(windows, size, density, userRotation, rotation) },
        )

    /**
     * Writes the user rotation preference [rotation] (`free` or `lock N`) as [setUserRotation] does,
     * leaving a home screen in front for the write and writing again a rotation Android replaces,
     * and returns once it has read back as written for [ROTATION_HOLD_MS]. It does not wait for the
     * window layout: a test that turns the display under its own screen waits for what it checks
     * itself, and with some screens in front the display kept a layout pending for over 10 s.
     */
    fun keepUserRotation(device: UiDevice, rotation: String) = awaitUserRotation(
        rotation = rotation,
        target = "a kept user rotation (layout not awaited)",
        write = { writeUserRotation(device, rotation) },
        read = { device.executeShellCommand("wm user-rotation").trim() },
        windows = { device.executeShellCommand("dumpsys window displays") },
        applied = null,
    )

    /**
     * The wait of [setUserRotation], apart from the device so it can be checked against a clock of
     * its own. A read that differs from [rotation] within [ROTATION_READ_LAG_MS] of the last write
     * may still be the value from before it, so it is read again rather than written over; one that
     * still differs after that is Android replacing it, and is written again. Running out of time
     * names the last value read and the number of writes. Without an [applied] check, as for
     * [keepUserRotation], the window configuration is read only for that failure message.
     */
    internal fun awaitUserRotation(
        rotation: String,
        target: String,
        write: () -> Unit,
        read: () -> String,
        windows: () -> String,
        applied: ((windows: String, userRotation: String) -> Boolean)?,
        now: () -> Long = SystemClock::elapsedRealtime,
        sleep: (Long) -> Unit = SystemClock::sleep,
    ) {
        val deadline = now() + APPLY_TIMEOUT_MS
        var writes = 0
        var writtenAt = 0L
        fun writeOnce() {
            write()
            writes++
            writtenAt = now()
        }
        writeOnce()
        var shown = ""
        var userRotation = ""
        do {
            userRotation = read()
            if (userRotation != rotation) {
                if (now() - writtenAt >= ROTATION_READ_LAG_MS) {
                    if (writes >= ROTATION_WRITES) {
                        throw AssertionError(
                            "Android replaced the user rotation $rotation with $userRotation after each of $writes writes " +
                                "(Android 15 puts back a rotation it saved while a fixed-orientation screen such as the " +
                                "home screen was in front): ${windows()}",
                        )
                    }
                    writeOnce()
                } else {
                    sleep(ROTATION_READ_POLL_MS)
                }
                continue
            }
            if (applied != null) shown = windows()
            if ((applied == null || applied(shown, userRotation)) && now() - writtenAt >= ROTATION_HOLD_MS) return
            sleep(100)
        } while (now() < deadline)
        if (applied == null) shown = windows()
        throw AssertionError(
            "Display did not reach $target with userRotation=$rotation within ${APPLY_TIMEOUT_MS}ms " +
                "(last read userRotation=$userRotation after $writes writes): $shown",
        )
    }

    /**
     * Writes the user rotation. With the home screen in front, it first opens [RotationNeutralActivity],
     * so the home screen's saved rotation is put back before the write rather than over it, and then
     * brings the home screen back, which saves the rotation just written. The screen in front
     * afterwards is the one before; the blank screen, which keeps no history, closes as it leaves.
     */
    internal fun writeUserRotation(device: UiDevice, rotation: String) {
        val home = SystemWindowState.homeActivity(device)
        val homeInFront = home != null &&
            SystemWindowState.home(home, device.executeShellCommand("dumpsys activity activities"), "").inFront
        if (!homeInFront) {
            device.executeShellCommand("wm user-rotation $rotation")
            return
        }
        val neutral = "${InstrumentationRegistry.getInstrumentation().context.packageName}/${RotationNeutralActivity::class.java.name}"
        device.executeShellCommand("am start -W -n $neutral")
        device.executeShellCommand("wm user-rotation $rotation")
        device.executeShellCommand("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME")
    }

    /**
     * Android 13 and later print the display's own configuration after its `Display:` line and name
     * its rotation `mDisplayRotation`; Android 12 prints it just before that line, with only `mRotation`.
     */
    internal fun applied(windows: String, size: Pair<Int, Int>, density: Int, userRotation: String, expectedUserRotation: String): Boolean {
        if ("mDisplayId=0 " !in windows) return false
        val display = windows.substringAfter("mDisplayId=0 ").substringBefore("Display areas")
        fun String.isConfig() = trimStart().startsWith("overrideConfig=")
        val config = display.lineSequence().firstOrNull { it.isConfig() }
            ?: windows.substringBefore("mDisplayId=0 ").substringAfterLast("mDisplayId=").lineSequence().lastOrNull { it.isConfig() }
            ?: return false
        val degrees = (ROTATION_FIELDS.firstNotNullOfOrNull { it.find(config) } ?: return false).groupValues[1].toInt()
        val actualRotation = degrees / 90
        val (width, height) = if (actualRotation % 2 == 0) size else size.second to size.first
        return userRotation == expectedUserRotation &&
            " cur=${width}x$height " in display && " ${density}dpi " in config &&
            "deferred=false mLayoutNeeded=false" in display
    }
}
