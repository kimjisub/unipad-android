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
     * writes, and matched within 145 ms at the latest. It counts from the shell write itself, not from
     * the home screen brought back after it: on the Android 17 phone emulator that home screen turns
     * the display to portrait and System UI locks the rotation there 0.1 to 0.8 s after the write,
     * and a replacement taken for a late read was written again too late to be kept.
     */
    internal const val ROTATION_READ_LAG_MS = 300L
    private const val ROTATION_READ_POLL_MS = 50L
    /** How long a rotation lock left by a screen that just closed may take to go back (see [awaitRotationThatSurvivesResize]). */
    internal const val ROTATION_SETTLE_MS = 10000L
    private const val ROTATION_SETTLE_POLL_MS = 250L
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

    /**
     * Never a square: on a phone with a cutout, Android 12 throws in its window manager for a display as wide as
     * it is high. That takes down every app and then the system, with the size still set.
     */
    private fun setSize(device: UiDevice, size: Pair<Int, Int>?) {
        require(size == null || size.first != size.second) { "A square display crashes Android 12 on a phone with a cutout" }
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
     * it is (auto-rotate on, or locked to the natural rotation) is changed around; any other lock still
     * set after [awaitRotationThatSurvivesResize] is refused before anything changes.
     */
    private fun <T> withSizeAndDensity(device: UiDevice, size: Pair<Int, Int>, density: Int, block: () -> T): T {
        val (autoRotate, userRotation) = awaitRotationThatSurvivesResize(read = {
            device.executeShellCommand("settings get system accelerometer_rotation").trim() to
                device.executeShellCommand("settings get system user_rotation").trim()
        })
        check(survivesResize(autoRotate, userRotation)) {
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

    /** Auto-rotate on, or a lock to the natural rotation: the settings a re-lock leaves as they are. */
    internal fun survivesResize(autoRotate: String, userRotation: String): Boolean =
        autoRotate == "1" || userRotation in setOf("0", "null")

    /**
     * Reads the auto-rotate switch and the user rotation ([read], as `settings` stores them) until they
     * are a setting [withSizeAndDensity] may change around ([survivesResize]), for at most
     * [ROTATION_SETTLE_MS], and returns the last read. A landscape screen that just closed can leave the
     * rotation it showed in the setting for a while: on a Samsung Android 12 phone `user_rotation` read 3
     * for about 5 s after the play screen closed, then 0 again, with auto-rotate off throughout.
     */
    internal fun awaitRotationThatSurvivesResize(
        read: () -> Pair<String, String>,
        now: () -> Long = SystemClock::elapsedRealtime,
        sleep: (Long) -> Unit = SystemClock::sleep,
    ): Pair<String, String> {
        val deadline = now() + ROTATION_SETTLE_MS
        var setting = read()
        while (!survivesResize(setting.first, setting.second) && now() < deadline) {
            sleep(ROTATION_SETTLE_POLL_MS)
            setting = read()
        }
        return setting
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
        if (rotation != null) scopesHoldingRotation++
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
            } finally {
                if (rotation != null) scopesHoldingRotation--
            }
        }
    }

    /**
     * How many [with] scopes that lock the rotation are open now. Inside one the scope owns the lock
     * and puts back the one it found when it ends, so [restoreLockedRotation] leaves it alone.
     */
    @Volatile private var scopesHoldingRotation = 0

    /**
     * The rotation the display is locked to, from the `accelerometer_rotation` and `user_rotation`
     * system settings as `settings get` prints them, or null when auto-rotate is on. An absent
     * `user_rotation` is the natural rotation.
     */
    internal fun lockedRotation(autoRotate: String, userRotation: String): Int? = when {
        autoRotate == "1" -> null
        userRotation == "null" -> Surface.ROTATION_0
        else -> userRotation.toIntOrNull()?.takeIf { it in Surface.ROTATION_0..Surface.ROTATION_270 }
    }

    /** The rotation lock the system settings hold now: null with auto-rotate on (see [lockedRotation]). */
    fun readLockedRotation(device: UiDevice): Int? = lockedRotation(
        device.executeShellCommand("settings get system accelerometer_rotation").trim(),
        device.executeShellCommand("settings get system user_rotation").trim(),
    )

    /**
     * After a test's screens have closed, puts back the rotation lock [locked] read when the test
     * began ([readLockedRotation]) and waits until the display shows that rotation, still so
     * [ROTATION_HOLD_MS] after the last write. With auto-rotate on at the start ([locked] null)
     * nothing is done.
     *
     * The connected test runner starts every test in a process of its own, and the system's UI
     * automation connection saves the display's rotation when a test process connects and, with
     * auto-rotate off, locks the rotation to that saved rotation when the process ends
     * (`UiAutomationConnection.storeRotationStateLocked` and `restoreRotationStateLocked`). Below
     * Android 13 the navigation bar, rebuilt after a density or navigation overlay change, also
     * locks the rotation to the one shown while a landscape screen is still open. On an Android 12
     * phone a lock of 90 or 270 degrees left by either was carried from test to test, and a tablet
     * bar test refused to change the density. A lock that differs is written again, at most
     * [ROTATION_WRITES] times, no sooner than [ROTATION_READ_LAG_MS] apart; a lock or display that
     * has not settled within [APPLY_TIMEOUT_MS] fails naming what was read.
     *
     * Inside a [with] scope that locks the rotation nothing is done either: that scope puts back the
     * lock it found when it ends. Writing the starting lock there turned the display away from the
     * scope's landscape lock between a test's own screens, and on a tablet emulator on Android 16
     * with auto-rotate off the lock of 0 did not hold against the scope's (lock 3 read after 10 s).
     */
    fun restoreLockedRotation(device: UiDevice, context: Context, locked: Int?) {
        if (locked == null || scopesHoldingRotation > 0) return
        val displays = context.getSystemService(android.hardware.display.DisplayManager::class.java)
        fun shown() = displays.getDisplay(android.view.Display.DEFAULT_DISPLAY).rotation
        val start = SystemClock.elapsedRealtime()
        var writes = 0
        var writtenAt = Long.MIN_VALUE / 2
        var since: Long? = null
        var current: Int? = locked
        while (SystemClock.elapsedRealtime() - start < APPLY_TIMEOUT_MS) {
            current = readLockedRotation(device)
            val now = SystemClock.elapsedRealtime()
            if (current != locked) {
                since = null
                if (writes < ROTATION_WRITES && now - writtenAt >= ROTATION_READ_LAG_MS) {
                    // `wm user-rotation` exists from Android 12; there it also keeps a home screen in
                    // front from putting back a rotation it saved (see [writeUserRotation]).
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) writeUserRotation(device, "lock $locked")
                    else {
                        device.executeShellCommand("settings put system accelerometer_rotation 0")
                        device.executeShellCommand("settings put system user_rotation $locked")
                    }
                    writes++
                    writtenAt = SystemClock.elapsedRealtime()
                }
            } else if (shown() != locked) {
                since = null
            } else if (now - maxOf(since ?: now.also { since = it }, writtenAt) >= ROTATION_HOLD_MS) {
                if (writes > 0) android.util.Log.i("DisplaySettings", "Rotation lock put back to $locked after $writes writes")
                return
            }
            SystemClock.sleep(ROTATION_READ_POLL_MS)
        }
        throw AssertionError(restoreLockedRotationFailure(locked, current, shown(), writes))
    }

    /**
     * Why [restoreLockedRotation] gave up. With the lock read back as [locked] but the display not
     * showing it, the screen in front after the test's screens closed does not turn to a lock other
     * than the natural rotation: a phone's home screen shows only that rotation. A run started from
     * such a lock with `./gradlew` alone ends every test this way; `scripts/ci-connected-tests.sh`
     * moves the lock to the natural rotation before the run and puts it back afterwards.
     */
    internal fun restoreLockedRotationFailure(locked: Int, current: Int?, shown: Int, writes: Int): String {
        val failure = "Display did not return to the rotation lock $locked the test began with within ${APPLY_TIMEOUT_MS}ms " +
            "after its screens closed (last read: lock $current, display rotation $shown, after $writes writes)"
        if (current != locked || shown == locked || locked == Surface.ROTATION_0) return failure
        return "$failure: the lock holds, but the screen left in front after the test's screens closed does not " +
            "turn to it, as a phone's home screen shows only the natural rotation. Start the run with auto-rotate on " +
            "or the rotation locked to the natural one; scripts/ci-connected-tests.sh does this itself"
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
     * [writeUserRotation]), and a rotation the system replaces is written again, [ROTATION_WRITES]
     * writes in all, before failing with the reason. A read-back that differs within
     * [ROTATION_READ_LAG_MS] of a write is read again, not taken as replaced.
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
    ) = awaitUserRotation(
        rotation = rotation,
        target = "size=$size density=$density at the actual rotation",
        write = if (write) ({ writeUserRotation(device, rotation) }) else null,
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
     * its own. A read that differs from [rotation] within [ROTATION_READ_LAG_MS] of the last shell
     * write (the time [write] returns) may still be the value from before it, so it is read again rather
     * than written over; one that
     * still differs after that is Android replacing it, and is written again. Running out of time
     * names the last value read and the number of writes. Without an [applied] check, as for
     * [keepUserRotation], the window configuration is read only for that failure message. With a
     * null [write] nothing is written: [rotation] is only waited for.
     */
    internal fun awaitUserRotation(
        rotation: String,
        target: String,
        write: (() -> Long)?,
        read: () -> String,
        windows: () -> String,
        applied: ((windows: String, userRotation: String) -> Boolean)?,
        now: () -> Long = SystemClock::elapsedRealtime,
        sleep: (Long) -> Unit = SystemClock::sleep,
    ) {
        val deadline = now() + APPLY_TIMEOUT_MS
        var writes = 0
        var writtenAt = 0L
        var shellWrittenAt = 0L
        fun writeOnce(write: () -> Long) {
            shellWrittenAt = write()
            writes++
            writtenAt = now()
        }
        if (write != null) writeOnce(write)
        var shown = ""
        var userRotation = ""
        do {
            userRotation = read()
            if (write != null && userRotation != rotation) {
                if (now() - shellWrittenAt >= ROTATION_READ_LAG_MS) {
                    if (writes >= ROTATION_WRITES) {
                        throw AssertionError(
                            "Android replaced the user rotation $rotation with $userRotation after each of $writes writes " +
                                "(Android 15 puts back a rotation it saved while a fixed-orientation screen such as the " +
                                "home screen was in front): ${windows()}",
                        )
                    }
                    writeOnce(write)
                } else {
                    sleep(ROTATION_READ_POLL_MS)
                }
                continue
            }
            if (applied != null) {
                // Keep the layout polling used by display setup, including during the hold.
                // A slow dump can outlive the value read above, so read the preference again
                // before accepting that layout or counting the rotation as kept.
                shown = windows()
                userRotation = read()
                if (userRotation != rotation) continue
            }
            if ((applied == null || applied(shown, userRotation)) &&
                now() - writtenAt >= ROTATION_HOLD_MS
            ) return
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
     * so the home screen's saved rotation is put back before the write rather than over it. It brings
     * the home screen back only for a rotation the home screen shows itself ([homeScreenShows]); for
     * any other lock the blank screen stays in front, which closes, keeping no history, once another
     * screen comes to the front. Bringing a fixed-orientation home screen back after the display has
     * turned to the lock turns it back to the natural rotation, and the navigation bar's rotation
     * button then re-locks the rotation to that natural rotation
     * (`RotationButtonController#onRotationWatcherChanged`; 0.4 to 1.1 s later, after each of three
     * writes, on an Android 17 emulator). A blank screen left
     * in front by an earlier write counts as the home screen it covers.
     * Returns the time the shell write itself returned, before any home-screen return.
     */
    internal fun writeUserRotation(device: UiDevice, rotation: String): Long {
        val activities = device.executeShellCommand("dumpsys activity activities")
        val home = SystemWindowState.homeActivity(device)
        val homeInFront = home != null && SystemWindowState.home(home, activities, "").inFront
        val neutralInFront = neutralInFront(activities)
        if (!homeInFront && !neutralInFront) {
            device.executeShellCommand("wm user-rotation $rotation")
            return SystemClock.elapsedRealtime()
        }
        if (homeInFront) device.executeShellCommand("am start -W -n $neutralComponent")
        device.executeShellCommand("wm user-rotation $rotation")
        val writtenAt = SystemClock.elapsedRealtime()
        if (homeScreenShows(rotation)) {
            device.executeShellCommand("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME")
        }
        return writtenAt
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
