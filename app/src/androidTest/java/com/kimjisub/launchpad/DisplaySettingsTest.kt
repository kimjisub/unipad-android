package com.kimjisub.launchpad

import android.content.pm.ActivityInfo
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import com.kimjisub.launchpad.activity.MidiSelectActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DisplaySettingsTest {
    @Test fun onlyTheAppliedSizeDensityAndFinishedLayoutCount() {
        val applied = windows()
        assertTrue(DisplaySettings.applied(applied, 1600 to 2560, 533, "lock 1", "lock 1"))
        for (stale in listOf(
            applied.replace("cur=2560x1600", "cur=1600x2560"),
            applied.replace("533dpi", "320dpi"),
            applied.replace("ROTATION_90", "ROTATION_0"),
            applied.replace("mLayoutNeeded=false", "mLayoutNeeded=true"),
            applied.replace("deferred=false", "deferred=true"),
            applied.replace("mDisplayId=0", "mDisplayId=1"),
        )) {
            assertFalse(stale, DisplaySettings.applied(stale, 1600 to 2560, 533, "lock 1", "lock 1"))
        }
    }

    @Test fun freeRotationStillRequiresDimensionsForTheActualRotation() {
        assertTrue(DisplaySettings.applied(windows(), 1600 to 2560, 533, "free", "free"))
        assertTrue(DisplaySettings.applied(windows().replace("ROTATION_90", "ROTATION_270"), 1600 to 2560, 533, "free", "free"))
        assertFalse(DisplaySettings.applied(windows().replace("ROTATION_90", "ROTATION_0"), 1600 to 2560, 533, "free", "free"))
        assertTrue(DisplaySettings.applied(windows().replace("ROTATION_90", "ROTATION_0"), 2560 to 1600, 533, "free", "free"))
    }

    @Test fun userRotationMustSettleEvenWhenTheActivityIgnoresIt() {
        // The landscape window is settled, but the asynchronously written preference is still old.
        assertFalse(DisplaySettings.applied(windows(), 1600 to 2560, 533, "lock 0", "lock 1"))
        assertFalse(DisplaySettings.applied(windows(), 1600 to 2560, 533, "lock 1", "lock 0"))
        assertFalse(DisplaySettings.applied(windows(), 1600 to 2560, 533, "lock 1", "free"))
        // A landscape activity may keep rotation 1 while the user preference is portrait or free.
        assertTrue(DisplaySettings.applied(windows(), 1600 to 2560, 533, "lock 0", "lock 0"))
        assertTrue(DisplaySettings.applied(windows(), 1600 to 2560, 533, "free", "free"))
    }

    @Test fun android12PrintsTheDisplayConfigurationBeforeItsDisplayLine() {
        val applied = android12Windows()
        assertTrue(DisplaySettings.applied(applied, 720 to 1440, 320, "lock 1", "lock 1"))
        for (stale in listOf(
            applied.replace("cur=720x1440", "cur=1080x2400"),
            applied.replace("h625dp 320dpi", "h625dp 420dpi"),
            applied.replace("mRotation=ROTATION_0", "mRotation=ROTATION_90"),
            applied.replace("mLayoutNeeded=false", "mLayoutNeeded=true"),
            applied.replace("mDisplayId=0", "mDisplayId=1"),
        )) {
            assertFalse(stale, DisplaySettings.applied(stale, 720 to 1440, 320, "lock 1", "lock 1"))
        }
        assertTrue(DisplaySettings.applied(applied.replace("mRotation=ROTATION_0", "mRotation=ROTATION_90"), 1440 to 720, 320, "free", "free"))
    }

    @Test fun android12UsesOnlyTheConfigurationPrintedForDisplayZero() {
        val otherDisplayFirst = """
            WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)
              overrideConfig={1.0 ?mcc?mnc [en_US] ldltr sw360dp w360dp h640dp 320dpi nrml port winConfig={ mBounds=Rect(0, 0 - 720, 1280) mRotation=ROTATION_0}}
              Display: mDisplayId=2 rootTasks=1
                init=720x1280 320dpi cur=720x1280 app=720x1280 rng=720x720-1280x1280
                deferred=false mLayoutNeeded=false
              Display areas in top down Z order:
        """.trimIndent() + "\n" + android12Windows().substringAfter("\n")
        assertTrue(DisplaySettings.applied(otherDisplayFirst, 720 to 1440, 320, "lock 1", "lock 1"))
        val withoutOwnConfig = otherDisplayFirst.lines().filterIndexed { i, line ->
            i < 2 || !line.trimStart().startsWith("overrideConfig=")
        }.joinToString("\n")
        assertFalse(DisplaySettings.applied(withoutOwnConfig, 720 to 1440, 320, "lock 1", "lock 1"))
    }

    @Test fun android18NamesThePendingRemovalDifferently() {
        val applied = android18Windows()
        assertTrue(DisplaySettings.applied(applied, 1080 to 2400, 420, "lock 1", "lock 1"))
        for (stale in listOf(
            applied.replace("cur=2400x1080", "cur=2560x1600"),
            applied.replace("h411dp 420dpi", "h411dp 240dpi"),
            applied.replace("mDisplayRotation=ROTATION_90", "mDisplayRotation=ROTATION_0"),
            applied.replace("mLayoutNeeded=false", "mLayoutNeeded=true"),
            applied.replace("isRemovalRequested=false", "isRemovalRequested=true"),
            applied.replace("isRemovalRequested=false ", ""),
        )) {
            assertFalse(stale, DisplaySettings.applied(stale, 1080 to 2400, 420, "lock 1", "lock 1"))
        }
    }

    /**
     * Right after a density change the first read-back of a written rotation was still the old value
     * in about a quarter of writes, and matched within 145 ms. Such a read is not Android replacing
     * the rotation, so it is read again and the rotation is written only once.
     */
    @Test fun theLockedRotationComesFromTheSettingsOnlyWithAutoRotateOff() {
        assertEquals(null, DisplaySettings.lockedRotation("1", "3"))
        assertEquals(3, DisplaySettings.lockedRotation("0", "3"))
        assertEquals(0, DisplaySettings.lockedRotation("0", "0"))
        // Settings absent on a fresh device: auto-rotate off by default, natural rotation.
        assertEquals(0, DisplaySettings.lockedRotation("null", "null"))
        assertEquals(null, DisplaySettings.lockedRotation("0", "4"))
    }

    @Test fun aRestoredLockTheScreenInFrontDoesNotShowIsNamedAsTheCause() {
        // A run started with `./gradlew` alone from a lock of 270 degrees: the lock holds, a phone's
        // home screen shows 0.
        val cause = DisplaySettings.restoreLockedRotationFailure(locked = 3, current = 3, shown = 0, writes = 0)
        assertTrue(cause, cause.startsWith("Display did not return to the rotation lock 3 "))
        assertTrue(cause, "(last read: lock 3, display rotation 0, after 0 writes)" in cause)
        assertTrue(cause, "shows only the natural rotation" in cause && "scripts/ci-connected-tests.sh" in cause)
        // A lock that did not hold, the natural lock, or a display that turned: no such cause.
        for ((current, shown, locked) in listOf(Triple(0, 0, 3), Triple(null, 0, 3), Triple(0, 1, 0), Triple(1, 1, 1))) {
            val failure = DisplaySettings.restoreLockedRotationFailure(locked, current, shown, writes = 3)
            assertFalse(failure, "natural rotation" in failure)
            assertTrue(failure, failure.endsWith("after 3 writes)"))
        }
    }

    @Test fun aLateReadBackRightAfterAWriteIsReadAgainNotWrittenOver() {
        val display = FakeRotation(lateBy = 145)
        display.await()
        assertEquals("writes", 1, display.writes.size)
        assertTrue("held ${display.time - display.writes.last()} ms", display.time - display.writes.last() >= DisplaySettings.ROTATION_HOLD_MS)
    }

    @Test fun aRotationAndroidKeepsReplacingIsWrittenAgainOnlyAfterTheReadLagAndThenFails() {
        val display = FakeRotation(replacedAfter = 40)
        val failure = assertThrows(AssertionError::class.java) { display.await() }
        assertTrue(failure.message, failure.message!!.contains("with free after each of ${DisplaySettings.ROTATION_WRITES} writes"))
        assertEquals("writes", DisplaySettings.ROTATION_WRITES, display.writes.size)
        display.writes.zipWithNext { a, b ->
            assertTrue("rewritten ${b - a} ms after the last write", b - a >= DisplaySettings.ROTATION_READ_LAG_MS)
        }
    }

    @Test fun aRotationAndroidReplacedOnceIsWrittenAgainAndKept() {
        val display = FakeRotation(replacedAfter = 40, replacedWrites = 1)
        display.await()
        assertEquals("writes", 2, display.writes.size)
    }

    /**
     * The home screen brought back after a write can take longer than the read lag; System UI then
     * replaces the rotation 350 ms after the shell write, 100 ms after the write returned. That is
     * not a late read and is written again at the first read that sees it (one 110 ms poll here), not
     * after waiting out the lag counted from the return.
     */
    @Test fun aReplacementAfterTheHomeScreenReturnsIsWrittenAgainAtOnce() {
        val display = FakeRotation(replacedAfter = 350, replacedWrites = 1, homeReturnMs = 250)
        display.await()
        assertEquals("writes", 2, display.writes.size)
        val gap = display.writes[1] - display.writes[0]
        assertTrue("written again $gap ms after the first write", gap <= 350 + 120)
    }

    /** A slow layout query must not hide a replacement while the rotation is still being held. */
    @Test fun aSlowLayoutReadDoesNotHideAReplacementDuringTheHold() {
        val display = FakeRotation(replacedAfter = 350, replacedWrites = 1, windowCallMs = 600)
        display.await()
        assertEquals("writes", 2, display.writes.size)
    }

    @Test fun aRotationReplacedDuringALayoutReadIsReadAgainBeforeAcceptingIt() {
        val display = FakeRotation(replacedAfter = 600, replacedWrites = 1, windowCallMs = 600)
        display.await()
        assertEquals("writes", 2, display.writes.size)
    }

    @Test fun runningOutOfTimeNamesTheLastReadAndTheWrites() {
        val display = FakeRotation(lateBy = 145, settles = false)
        val failure = assertThrows(AssertionError::class.java) { display.await() }
        assertTrue(failure.message, failure.message!!.contains("(last read userRotation=lock 1 after 1 writes)"))
        assertTrue("gave up at ${display.time} ms", display.time >= DisplaySettings.APPLY_TIMEOUT_MS)
    }

    /** [DisplaySettings.keepUserRotation] checks no layout, so it reads the windows only to name them in a failure. */
    @Test fun withoutALayoutCheckTheWindowsAreReadOnlyForAFailure() {
        val kept = FakeRotation(lateBy = 145, checksLayout = false)
        kept.await()
        assertEquals("window reads", 0, kept.windowReads)
        val replaced = FakeRotation(replacedAfter = 40, checksLayout = false)
        assertThrows(AssertionError::class.java) { replaced.await() }
        assertEquals("window reads", 1, replaced.windowReads)
    }

    @Test fun aRotationLeftByAClosedLandscapeScreenIsAwaitedBeforeTheResize() {
        var clock = 0L
        val reads = mutableListOf<Long>()
        val setting = DisplaySettings.awaitRotationThatSurvivesResize(
            read = { reads += clock; if (clock < 5000) "0" to "3" else "0" to "0" },
            now = { clock },
            sleep = { clock += it },
        )
        assertEquals("0" to "0", setting)
        assertTrue("read until the lock went back: $reads", reads.last() in 5000L until DisplaySettings.ROTATION_SETTLE_MS)
    }

    @Test fun aRotationThatStaysLockedIsReturnedAfterTheWait() {
        var clock = 0L
        val setting = DisplaySettings.awaitRotationThatSurvivesResize(
            read = { "0" to "1" },
            now = { clock },
            sleep = { clock += it },
        )
        assertEquals("0" to "1", setting)
        assertTrue(clock >= DisplaySettings.ROTATION_SETTLE_MS)
        assertFalse(DisplaySettings.survivesResize("0", "1"))
        assertTrue(DisplaySettings.survivesResize("1", "3"))
        assertTrue(DisplaySettings.survivesResize("0", "null"))
    }

    @Test fun aSettingThatAlreadySurvivesIsReadOnce() {
        var reads = 0
        val setting = DisplaySettings.awaitRotationThatSurvivesResize(
            read = { reads++; "1" to "3" },
            now = { 0L },
            sleep = { throw AssertionError("slept") },
        )
        assertEquals("1" to "3", setting)
        assertEquals(1, reads)
    }

    /**
     * A user rotation of `free` written to `lock 1` on a clock of its own: every shell call takes
     * [CALL_MS]. A read within [lateBy] of a write still returns `free`; from [replacedAfter] after
     * each of the first [replacedWrites] writes Android puts `free` back. A write returns
     * [homeReturnMs] after the shell write, as when the home screen is brought back after it.
     */
    private class FakeRotation(
        val lateBy: Long = 0,
        val replacedAfter: Long? = null,
        val replacedWrites: Int = Int.MAX_VALUE,
        val settles: Boolean = true,
        val checksLayout: Boolean = true,
        val homeReturnMs: Long = 0,
        val windowCallMs: Long = CALL_MS,
    ) {
        var time = 0L
        val writes = mutableListOf<Long>()
        var windowReads = 0

        fun await() = DisplaySettings.awaitUserRotation(
            rotation = WRITTEN,
            target = "fake display",
            write = { time += CALL_MS; val at = time; writes += at; time += homeReturnMs; at },
            read = {
                time += CALL_MS
                val since = time - writes.last()
                val replaced = replacedAfter != null && writes.size <= replacedWrites && since >= replacedAfter
                if (since < lateBy || replaced) BEFORE else WRITTEN
            },
            windows = { time += windowCallMs; windowReads++; "windows" },
            applied = if (checksLayout) { _, userRotation -> settles && userRotation == WRITTEN } else null,
            now = { time },
            sleep = { time += it },
        )

        companion object {
            const val CALL_MS = 5L
            const val BEFORE = "free"
            const val WRITTEN = "lock 1"
        }
    }

    @Test fun thisDevicesDisplayRestoresExistingOverridesEvenWhenTheBlockFails() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        if (!DisplaySettings.keepsRotationLock) {
            // The navigation bar rebuilt by the restore would re-lock a rotation locked after it.
            phoneDisplayKeepsALockedRotationOrRefuses(device)
            return phoneDisplayRestoresOverridesEvenWhenTheBlockFails(device)
        }
        // A phone's home activity may be portrait-only and ignore the user's rotation lock.
        // Use an unrestricted app window to exercise display rotation in both directions.
        ActivityScenario.launch(MidiSelectActivity::class.java).use { scenario ->
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            val original = DisplaySettings.read(device)
            val (width, height) = original.size
            val shortest = minOf(width, height)
            DisplaySettings.with(device, shortest to maxOf(width, height), shortest * 160 / 480, 1) {
                assertEquals("lock 1", device.executeShellCommand("wm user-rotation").trim())
                awaitRotation(scenario, 1)
                val outer = DisplaySettings.read(device)
                val failure = IllegalStateException("exercise display restoration")
                try {
                    DisplaySettings.with(device, density = shortest * 160 / 720, rotation = 3) {
                        assertEquals("lock 3", device.executeShellCommand("wm user-rotation").trim())
                        awaitRotation(scenario, 3)
                        throw failure
                    }
                } catch (caught: IllegalStateException) {
                    assertTrue(caught === failure)
                }
                assertEquals(outer, DisplaySettings.read(device))
                awaitRotation(scenario, 1)
            }
            assertEquals(original, DisplaySettings.read(device))
        }
    }

    @Test fun restoresPortraitUserLockWhileTheActivityStillRequiresLandscape() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        if (!DisplaySettings.keepsRotationLock) return rotationLockIsRefusedBeforeAndroid15(device)
        val original = DisplaySettings.read(device)
        val ignoresRequests = ignoresOrientationRequests(device)
        val (width, height) = original.size
        val shortest = minOf(width, height)
        var failure: Throwable? = null
        try {
            // A large-screen display may be set to ignore every activity's orientation request and
            // letterbox the activity instead, even at phone dimensions: the display then follows the
            // restored portrait lock. Honour requests here, so the landscape activity keeps rotation 1.
            setIgnoresOrientationRequests(device, false)
            // Phone dimensions keep Android 16 from ignoring the request of an app targeting API 36
            // on a display at least 600dp wide.
            DisplaySettings.with(device, shortest to maxOf(width, height), shortest * 160 / 480, 0) {
                ActivityScenario.launch(MidiSelectActivity::class.java).use { scenario ->
                    val locked = DisplaySettings.read(device)
                    assertEquals("lock 0", locked.rotation)
                    DisplaySettings.with(device, density = locked.density + 1, rotation = 1) {
                        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
                        awaitRotation(scenario, 1)
                    }
                    assertEquals(locked, DisplaySettings.read(device))
                    scenario.onActivity { assertEquals(1, it.display!!.rotation) }
                }
            }
        } catch (t: Throwable) {
            failure = t
            throw t
        } finally {
            try {
                setIgnoresOrientationRequests(device, ignoresRequests)
            } catch (t: Throwable) {
                failure?.addSuppressed(t) ?: throw t
            }
        }
        assertEquals(original, DisplaySettings.read(device))
    }

    /** Whether the default display ignores activity orientation requests (`wm`, Android 12L and later). */
    private fun ignoresOrientationRequests(device: UiDevice): Boolean {
        val reply = device.executeShellCommand("wm get-ignore-orientation-request").trim()
        return when {
            reply.endsWith("true for displayId=0") -> true
            reply.endsWith("false for displayId=0") -> false
            else -> throw AssertionError("Cannot read whether the display ignores orientation requests: $reply")
        }
    }

    private fun setIgnoresOrientationRequests(device: UiDevice, ignores: Boolean) {
        device.executeShellCommand("wm set-ignore-orientation-request $ignores")
        assertEquals("display ignores orientation requests", ignores, ignoresOrientationRequests(device))
    }

    /**
     * Android 15 writes back a rotation it saved while a fixed-orientation home screen was in front
     * once that screen leaves, over a lock written in between. A save of rotation 0 left over from
     * earlier (locked to 0 while an app showed, then home, then free) must not replace a lock to 1
     * that [DisplaySettings.with] wrote on the home screen when an app opens.
     */
    @Test fun rotationLockWrittenOnTheHomeScreenSurvivesOpeningAnApp() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        if (!DisplaySettings.keepsRotationLock) return rotationLockIsRefusedBeforeAndroid15(device)
        val original = DisplaySettings.read(device)
        try {
            ActivityScenario.launch(MidiSelectActivity::class.java).use {
                device.executeShellCommand("wm user-rotation lock 0")
                showHome(device)
                device.executeShellCommand("wm user-rotation free")
            }
            ActivityScenario.launch(MidiSelectActivity::class.java).use { showHome(device) }
            DisplaySettings.with(device, rotation = 1) {
                ActivityScenario.launch(MidiSelectActivity::class.java).use {
                    val until = SystemClock.elapsedRealtime() + LOCK_KEPT_MS
                    do {
                        assertEquals("user rotation after an app opened over the home screen",
                            "lock 1", device.executeShellCommand("wm user-rotation").trim())
                        SystemClock.sleep(50)
                    } while (SystemClock.elapsedRealtime() < until)
                }
            }
        } finally {
            DisplaySettings.writeUserRotation(device, original.rotation)
        }
        assertEquals(original.rotation, DisplaySettings.read(device).rotation)
    }

    /**
     * A lock the fixed-orientation home screen would turn the display away from stays behind the
     * blank test screen: bringing that home screen back turned the display to its natural rotation,
     * and the Android 17 navigation bar then re-locked the rotation to 0 after each of three writes.
     * The home screen comes back with the restored rotation.
     */
    @Test fun rotationLockTheHomeScreenWouldUndoStaysBehindTheBlankScreen() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        if (!DisplaySettings.keepsRotationLock) return rotationLockIsRefusedBeforeAndroid15(device)
        val original = DisplaySettings.read(device)
        try {
            DisplaySettings.writeUserRotation(device, "lock 0")
            showHome(device)
            DisplaySettings.with(device, rotation = 1) {
                val until = SystemClock.elapsedRealtime() + SYSTEM_UI_RELOCK_MS
                do {
                    val activities = device.executeShellCommand("dumpsys activity activities")
                    assertTrue("blank screen in front: ${activities.lineSequence().firstOrNull { "mFocusedApp=" in it }}",
                        DisplaySettings.neutralInFront(activities))
                    assertEquals("user rotation behind the blank screen",
                        "lock 1", device.executeShellCommand("wm user-rotation").trim())
                    SystemClock.sleep(50)
                } while (SystemClock.elapsedRealtime() < until)
            }
            val home = checkNotNull(SystemWindowState.homeActivity(device))
            assertTrue("home screen back after restoring lock 0",
                SystemWindowState.home(home, device.executeShellCommand("dumpsys activity activities"), "").inFront)
            assertEquals("lock 0", DisplaySettings.read(device).rotation)
        } finally {
            DisplaySettings.writeUserRotation(device, original.rotation)
        }
        assertEquals(original.rotation, DisplaySettings.read(device).rotation)
    }

    @Test fun blankScreenAndHomeRotationsReadFromTheDump() {
        for (record in listOf(
            "  mFocusedApp=ActivityRecord{457465 u0 com.kimjisub.launchpad.dev.test/com.kimjisub.launchpad.RotationNeutralActivity t3}",
            "  mFocusedApp=ActivityRecord{457465 u0 com.kimjisub.launchpad.dev.test/com.kimjisub.launchpad.RotationNeutralActivity} t3}",
        )) assertTrue(record, DisplaySettings.neutralInFront("ACTIVITY MANAGER\n$record\n"))
        for (record in listOf(
            "  mFocusedApp=ActivityRecord{457465 u0 com.google.android.apps.nexuslauncher/.NexusLauncherActivity t3}",
            "  mFocusedApp=ActivityRecord{457465 u0 com.example/.RotationNeutralActivityTwo t3}",
            "",
        )) assertFalse(record, DisplaySettings.neutralInFront("ACTIVITY MANAGER\n$record\n"))
        assertTrue(DisplaySettings.homeScreenShows("free"))
        assertTrue(DisplaySettings.homeScreenShows("lock 0"))
        for (lock in 1..3) assertFalse(DisplaySettings.homeScreenShows("lock $lock"))
    }

    private fun showHome(device: UiDevice) {
        val home = checkNotNull(SystemWindowState.homeActivity(device)) { "No home screen resolves" }
        device.pressHome()
        val deadline = SystemClock.elapsedRealtime() + HOME_TIMEOUT_MS
        while (!SystemWindowState.home(home, device.executeShellCommand("dumpsys activity activities"), "").inFront) {
            check(SystemClock.elapsedRealtime() < deadline) { "The home screen did not come to the front" }
            SystemClock.sleep(100)
        }
    }

    /**
     * Below Android 15 the phone display changes only size and density, and restores both. The
     * rotation setting found (free, or below Android 13 also locked to the natural rotation) must
     * survive both exits.
     */
    private fun phoneDisplayRestoresOverridesEvenWhenTheBlockFails(device: UiDevice) {
        val rotation = rotationSetting(device)
        val original = DisplaySettings.readMetrics(device)
        val (width, height) = original.size
        val shortest = minOf(width, height)
        val phone = shortest to maxOf(width, height)
        DisplaySettings.withPhoneDisplay(device, phone, shortest * 160 / 480) {
            val outer = DisplaySettings.readMetrics(device)
            // A size equal to the physical size is reported as no override, so compare what applies.
            assertEquals(phone to shortest * 160 / 480, outer.size to outer.density)
            val failure = IllegalStateException("exercise display restoration")
            val caught = assertThrows(IllegalStateException::class.java) {
                DisplaySettings.withPhoneDisplay(device, phone, shortest * 160 / 720) {
                    assertEquals(shortest * 160 / 720, DisplaySettings.readMetrics(device).density)
                    throw failure
                }
            }
            assertTrue(caught === failure)
            assertEquals(outer, DisplaySettings.readMetrics(device))
        }
        assertEquals(original, DisplaySettings.readMetrics(device))
        SystemClock.sleep(SYSTEM_UI_RELOCK_MS)
        assertEquals("rotation setting after the phone display", rotation, rotationSetting(device))
    }

    /**
     * Below Android 15, a size or density change makes the navigation bar re-lock a locked rotation
     * to another one, so a lock to rotation 1 cannot be kept and is refused untouched.
     */
    private fun phoneDisplayKeepsALockedRotationOrRefuses(device: UiDevice) {
        val saved = rotationSetting(device)
        try {
            setRotationSetting(device, ACCELEROMETER_OFF to "1")
            val original = DisplaySettings.readMetrics(device)
            val (width, height) = original.size
            val shortest = minOf(width, height)
            var ran = false
            val result = runCatching {
                DisplaySettings.withPhoneDisplay(device, shortest to maxOf(width, height), shortest * 160 / 480) { ran = true }
            }
            SystemClock.sleep(SYSTEM_UI_RELOCK_MS)
            assertEquals("rotation setting after the phone display", ACCELEROMETER_OFF to "1", rotationSetting(device))
            assertTrue("expected a refusal, got $result", result.exceptionOrNull() is IllegalStateException)
            assertFalse(ran)
            assertEquals(original, DisplaySettings.readMetrics(device))
        } finally {
            setRotationSetting(device, saved)
        }
    }

    /** The auto-rotate switch and the user rotation, as `settings` stores them on every version. */
    private fun rotationSetting(device: UiDevice) =
        device.executeShellCommand("settings get system accelerometer_rotation").trim() to
            device.executeShellCommand("settings get system user_rotation").trim()

    private fun setRotationSetting(device: UiDevice, setting: Pair<String, String>) {
        for ((name, value) in listOf("accelerometer_rotation" to setting.first, "user_rotation" to setting.second)) {
            device.executeShellCommand(if (value == "null") "settings delete system $name" else "settings put system $name $value")
        }
    }

    /** The navigation bar would overwrite the lock, so the helper refuses before changing anything. */
    private fun rotationLockIsRefusedBeforeAndroid15(device: UiDevice) {
        val original = DisplaySettings.readMetrics(device)
        val rotation = device.executeShellCommand("wm user-rotation").trim()
        var ran = false
        assertThrows(IllegalStateException::class.java) {
            DisplaySettings.with(device, density = original.density + 1, rotation = 1) { ran = true }
        }
        assertFalse(ran)
        assertEquals(original, DisplaySettings.readMetrics(device))
        assertEquals(rotation, device.executeShellCommand("wm user-rotation").trim())
    }

    private companion object {
        const val ACCELEROMETER_OFF = "0"

        /** An Android 12 emulator re-locked the rotation about 0.3 s after a display change. */
        const val SYSTEM_UI_RELOCK_MS = 2000L
        const val LOCK_KEPT_MS = 1000L
        const val HOME_TIMEOUT_MS = 10000L
    }

    private fun awaitRotation(scenario: ActivityScenario<MidiSelectActivity>, expected: Int) {
        val deadline = SystemClock.elapsedRealtime() + 10000
        var rotation: Int? = null
        do {
            scenario.onActivity { rotation = it.display!!.rotation }
            if (rotation == expected) return
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        assertEquals("Requested activity rotation did not reach its window", expected, rotation)
    }

    // The fields used by the wait, as an Android 12 (API 31) emulator printed them with a 720x1440
    // 320dpi override while its portrait home screen kept rotation 0.
    private fun android12Windows() = """
        WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)
          mLastOrientationSource=WindowedMagnification:0:31@217892158
          overrideConfig={1.0 310mcc260mnc [en_US] ldltr sw360dp w360dp h625dp 320dpi nrml long port finger -keyb/v/h -nav/h winConfig={ mBounds=Rect(0, 0 - 720, 1440) mAppBounds=Rect(0, 0 - 720, 1314) mMaxBounds=Rect(0, 0 - 720, 1440) mWindowingMode=fullscreen mDisplayWindowingMode=fullscreen mActivityType=undefined mAlwaysOnTop=undefined mRotation=ROTATION_0} s.96 fontWeightAdjustment=0}
          Display: mDisplayId=0 rootTasks=6
            init=1080x2400 420dpi base=720x1440 320dpi cur=720x1440 app=720x1314 rng=720x657-1314x1251
            deferred=false mLayoutNeeded=false mTouchExcludeRegion=SkRegion((0,0,720,1440))
          Display areas in top down Z order:
    """.trimIndent()

    // The fields used by the wait, as an Android 18 beta emulator (DP21.261120.006) printed them
    // under a 90-degree rotation lock.
    private fun android18Windows() = """
        WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)
          Display: mDisplayId=0 (organized)
            init=1080x2400 420dpi mMinSizeOfResizeableTaskDp=220 cur=2400x1080 app=2400x1080 rng=1080x1080-2400x2400
            isRemovalRequested=false mLayoutNeeded=false
          mLastOrientationSource=WindowedMagnification:0:31@109376255
          overrideConfig={1.0 310mcc260mnc [en_US] ldltr sw411dp w914dp h411dp 420dpi nrml long compactNeeded land finger -keyb/v/h -nav/h winConfig={ mBounds=Rect(0, 0 - 2400, 1080) mAppBounds=Rect(0, 0 - 2400, 1080) mMaxBounds=Rect(0, 0 - 2400, 1080) mDisplayRotation=ROTATION_90 mWindowingMode=fullscreen mActivityType=undefined mAlwaysOnTop=undefined mRotation=ROTATION_90} as.131 s.41112 fontWeightAdjustment=0}
    """.trimIndent()

    // The fields used by the wait, as Android 16's dumpsys window displays prints them.
    private fun windows() = """
        WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)
          Display: mDisplayId=0 (organized)
            init=2560x1600 320dpi cur=2560x1600 app=2560x1600 rng=1600x1600-2560x2560
            deferred=false mLayoutNeeded=false
          overrideConfig={1.0 310mcc260mnc [en_US] ldltr sw480dp w768dp h480dp 533dpi nrml land winConfig={ mBounds=Rect(0, 0 - 2560, 1600) mDisplayRotation=ROTATION_90 mRotation=ROTATION_90}}
    """.trimIndent()
}
