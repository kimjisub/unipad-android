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
    private const val APPLY_TIMEOUT_MS = 10000L
    /** How long a written user rotation must stay as written before it counts as kept. */
    private const val ROTATION_HOLD_MS = 500L
    /** Writes of one user rotation, the first included, before Android replacing it is a failure. */
    private const val ROTATION_WRITES = 3
    private val SIZE = Regex("""(\d+)x(\d+)""")
    private val ROTATION_FIELDS = listOf("mDisplayRotation", "mRotation")
        .map { Regex("\\b$it=ROTATION_(0|90|180|270)\\b") }
    /** An activity record of [RotationNeutralActivity], `pkg/.Name t8}` or `pkg/full.Name} t8}`. */
    private val NEUTRAL_RECORD = Regex("""[/.]${RotationNeutralActivity::class.java.simpleName}[ }]""")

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
            device.executeShellCommand("wm user-rotation lock ${rotationShowing(device, orientation)}")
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
     * portrait and shows the landscape app in a small letterboxed window. Before Android 15 a
     * rotation lock does not survive the change ([keepsRotationLock]), so only the size and density
     * change, and the landscape app turns a phone display itself. A rotation lock already set that
     * cannot be kept is refused (see [with] and [withSizeAndDensity]).
     */
    fun <T> withPhoneDisplay(device: UiDevice, size: Pair<Int, Int>, density: Int, block: () -> T): T =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) with(device, size, density, landscapeLock, block)
        else withSizeAndDensity(device, size, density, block)

    /**
     * Whether a rotation lock survives a density change. Through Android 14 the navigation bar is
     * rebuilt after one and, while the rotation is locked, writes the rotation the display shows at
     * that moment over the lock (0.2 to 4 s later on the Android 13 and 14 emulators). A lock just
     * written or restored is lost when the display has not turned yet or never will, as on a
     * portrait home screen. One change can rebuild the bar more than once and nothing reports the
     * last one, so there is nothing to wait for.
     */
    val keepsRotationLock: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    /** The lock that shows a phone display in landscape, or null where no lock can be kept. */
    val landscapeLock: Int? get() = if (keepsRotationLock) Surface.ROTATION_90 else null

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
     * With a null [rotation] the user rotation preference is left as it is. Requires Android 13;
     * before Android 15 no rotation lock can be kept ([keepsRotationLock]), so there a lock is
     * refused, whether asked for or already set, before anything changes.
     */
    fun <T> with(
        device: UiDevice,
        size: Pair<Int, Int>? = null,
        density: Int? = null,
        rotation: Int?,
        block: () -> T,
    ): T {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { "Needs Android 13; use withPhoneDisplay" }
        check(rotation == null || keepsRotationLock) {
            "A rotation lock with a size or density change needs Android 15; use withPhoneDisplay"
        }
        val previous = read(device)
        check(previous.rotation == "free" || keepsRotationLock) {
            "Display rotation is set to ${previous.rotation}, which a size or density change before Android 15 " +
                "can re-lock to the rotation shown; turn auto-rotate on first"
        }
        val applied = if (rotation == null) previous.rotation else "lock $rotation"
        var failure: Throwable? = null
        try {
            if (size != null) setSize(device, size)
            if (density != null) setDensity(device, density)
            setUserRotation(device, size ?: previous.size, density ?: previous.density, applied, write = rotation != null)
            return block()
        } catch (t: Throwable) {
            failure = t
            throw t
        } finally {
            try {
                if (size != null) setSize(device, previous.sizeOverride)
                if (density != null) setDensity(device, previous.densityOverride)
                setUserRotation(device, previous.size, previous.density, previous.rotation, write = rotation != null)
            } catch (t: Throwable) {
                failure?.addSuppressed(t) ?: throw t
            }
        }
    }

    /**
     * Writes the user rotation preference [rotation] (`free` or `lock N`) at the display's present size
     * and density, and waits until the display has applied it (see [setUserRotation]).
     */
    fun writeRotation(device: UiDevice, rotation: String) {
        val metrics = readMetrics(device)
        setUserRotation(device, metrics.size, metrics.density, rotation)
    }

    /**
     * Writes the user rotation preference [rotation] (`free` or `lock N`) and waits until the display
     * has applied it. With [write] false nothing is written: the preference found is only waited for,
     * as where [with] leaves the rotation to the app.
     *
     * Android 15 puts back a rotation it saved earlier. When a screen that fixes its orientation
     * (`nosensor`, as a phone's home screen does) comes to the front while the rotation is locked,
     * `DisplayRotationReversionController` saves the locked rotation, and when that screen leaves the
     * front it writes the saved rotation again if the rotation is still locked, over any lock written
     * in between; a save can also be left over from earlier. A lock written while the home screen is
     * in front was overwritten 38–56 ms later, once during a density change and once when an app
     * opened. So a home screen in front is left for a blank screen of this test app
     * while the rotation is written, and stays behind it for a lock it would turn away from (see
     * [writeUserRotation]), and a rotation the system replaces
     * is written again, [ROTATION_WRITES] writes in all, before failing with the reason.
     *
     * The rest reads the applied window configuration, rather than the overrides the shell just
     * accepted. The user rotation lock is a preference: a portrait-only launcher or a landscape
     * activity can override it. Wait for size, density and layout at the actual rotation; callers
     * that require a particular orientation check it after opening their activity. The preference
     * itself must read back exactly as written, and still so [ROTATION_HOLD_MS] after it was last
     * written, before the same deadline, even when the activity ignores it.
     */
    private fun setUserRotation(
        device: UiDevice,
        size: Pair<Int, Int>,
        density: Int,
        rotation: String,
        write: Boolean = true,
    ) {
        val deadline = SystemClock.elapsedRealtime() + APPLY_TIMEOUT_MS
        var writes = 0
        var writtenAt = 0L
        fun writeOnce() {
            writeUserRotation(device, rotation)
            writes++
            writtenAt = SystemClock.elapsedRealtime()
        }
        if (write) writeOnce()
        var windows = ""
        var userRotation = ""
        do {
            userRotation = device.executeShellCommand("wm user-rotation").trim()
            if (write && userRotation != rotation) {
                if (writes >= ROTATION_WRITES) {
                    throw AssertionError(
                        "Android replaced the user rotation $rotation with $userRotation after each of $writes writes " +
                            "(Android 15 puts back a rotation it saved while a fixed-orientation screen such as the " +
                            "home screen was in front): ${device.executeShellCommand("dumpsys window displays")}",
                    )
                }
                writeOnce()
                continue
            }
            windows = device.executeShellCommand("dumpsys window displays")
            if (applied(windows, size, density, userRotation, rotation) &&
                SystemClock.elapsedRealtime() - writtenAt >= ROTATION_HOLD_MS
            ) return
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("Display did not reach size=$size density=$density userRotation=$rotation (was $userRotation) at the actual rotation within ${APPLY_TIMEOUT_MS}ms: $windows")
    }

    /**
     * Writes the user rotation. With the home screen in front, it first opens [RotationNeutralActivity],
     * so the home screen's saved rotation is put back before the write rather than over it. It brings
     * the home screen back only for a rotation the home screen shows itself ([homeScreenShows]); for
     * any other lock the blank screen stays in front, which closes, keeping no history, once another
     * screen comes to the front. Bringing a fixed-orientation home screen back after the display has
     * turned to the lock turns it back to the natural rotation, and the navigation bar's rotation
     * button then re-locks the rotation to that natural rotation
     * (`RotationButtonController#onRotationWatcherChanged`; 0.4 to 1.1 s later, after each of three
     * writes, on an Android 17 emulator). A blank screen left
     * in front by an earlier write counts as the home screen it covers.
     */
    internal fun writeUserRotation(device: UiDevice, rotation: String) {
        val activities = device.executeShellCommand("dumpsys activity activities")
        val home = SystemWindowState.homeActivity(device)
        val homeInFront = home != null && SystemWindowState.home(home, activities, "").inFront
        val neutralInFront = neutralInFront(activities)
        if (!homeInFront && !neutralInFront) {
            device.executeShellCommand("wm user-rotation $rotation")
            return
        }
        if (homeInFront) device.executeShellCommand("am start -W -n $neutralComponent")
        device.executeShellCommand("wm user-rotation $rotation")
        if (homeScreenShows(rotation)) {
            device.executeShellCommand("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME")
        }
    }

    private val neutralComponent: String
        get() = "${InstrumentationRegistry.getInstrumentation().context.packageName}/${RotationNeutralActivity::class.java.name}"

    /** Whether [RotationNeutralActivity] is the focused app in [activities], `dumpsys activity activities`. */
    internal fun neutralInFront(activities: String): Boolean =
        activities.lineSequence().firstOrNull { "mFocusedApp=" in it }?.let(NEUTRAL_RECORD::containsMatchIn) ?: false

    /**
     * Whether the home screen can come back over the user rotation [rotation] without turning the
     * display away from it: rotation left free, or locked to the natural rotation a phone's
     * fixed-orientation (`nosensor`) home screen shows.
     */
    internal fun homeScreenShows(rotation: String): Boolean =
        rotation == "free" || rotation == "lock ${Surface.ROTATION_0}"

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
