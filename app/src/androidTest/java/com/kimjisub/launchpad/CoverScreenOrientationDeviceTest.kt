package com.kimjisub.launchpad

import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.activity.FBStoreActivity
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.MidiSelectActivity
import com.kimjisub.launchpad.activity.SettingsActivity
import com.kimjisub.launchpad.activity.ThemeActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The device states 0 (closed) and 2 (open) are those of the Pixel Fold emulator profile. */
@RunWith(AndroidJUnit4::class)
class CoverScreenOrientationDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val foldable = instrumentation.targetContext.packageManager
        .hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)

    @Test fun screensTurnWithTheDeviceOnlyOnACoverScreen() {
        val screens = listOf(
            MainActivity::class.java, SettingsActivity::class.java, MidiSelectActivity::class.java,
            ThemeActivity::class.java, FBStoreActivity::class.java,
        )
        try {
            for (screen in screens) {
                // Opened on the cover screen, then unfolded and folded while it shows.
                pose(CLOSED)
                ActivityScenario.launch(screen).use { scenario ->
                    val folded = if (foldable) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    awaitOrientation(scenario, folded, "${screen.simpleName} opened folded")
                    pose(OPEN)
                    awaitOrientation(scenario, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, "${screen.simpleName} unfolded")
                    pose(CLOSED)
                    awaitOrientation(scenario, folded, "${screen.simpleName} folded again")
                }
            }
        } finally {
            if (foldable) device.executeShellCommand("cmd device_state state reset")
        }
    }

    /** A device without a hinge keeps its one screen, and every step then checks that it stays landscape. */
    private fun pose(state: Int) {
        if (foldable) device.executeShellCommand("cmd device_state state $state")
    }

    private fun awaitOrientation(scenario: ActivityScenario<out ComponentActivity>, expected: Int, step: String) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        var orientation: Int
        do {
            if (foldable) {
                // Folding locks the device a moment later, and a screen behind the lock learns of the fold once shown.
                device.wakeUp()
                device.executeShellCommand("wm dismiss-keyguard")
            }
            SystemClock.sleep(500)
            orientation = Int.MIN_VALUE
            scenario.onActivity { orientation = it.requestedOrientation }
        } while (orientation != expected && SystemClock.elapsedRealtime() < deadline)
        assertEquals(step, expected, orientation)
    }

    private companion object {
        const val CLOSED = 0
        const val OPEN = 2
    }
}
