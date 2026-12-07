package com.kimjisub.launchpad

import android.os.SystemClock
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/** Exercise the real MIDI screen fixture, including Activity launch and close, from outside it. */
@RunWith(AndroidJUnit4::class)
class MidiSelectRotationTest {
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Test fun lockedRotationSurvivesTheScreenFixture() = checkFixture("0" to "0")

    @Test fun autoRotationAndItsSavedAngleSurviveTheScreenFixture() = checkFixture("1" to "2")

    @Test fun failedScreenTestRestoresRotationAndKeepsItsFailure() =
        checkFixture("0" to "0", AssertionError("Deliberate screen test failure"))

    @Test fun largeTextScreenTestKeepsRotation() = checkFixture("0" to "0") {
        koreanSmallWindowAndLargeTextKeepEveryAnswerReadable()
    }

    private fun checkFixture(
        expected: Pair<String, String>,
        failure: AssertionError? = null,
        exercise: MidiSelectScreenTest.() -> Unit = {},
    ) {
        val original = settings()
        try {
            // Reading through the content resolver needs no UiAutomation. It is connected before the
            // screen opens all the same: by the shell writes below when the settings differ, and
            // otherwise by the fixture's own rotation rule, as when MidiSelectScreenTest runs alone.
            if (original != expected) restore(expected)
            val fixture = MidiSelectScreenTest()
            val body = object : Statement() {
                override fun evaluate() {
                    device.waitForIdle()
                    println("Rotation during MIDI screen: ${settings()}")
                    fixture.exercise()
                    if (failure != null) {
                        restore("1" to "2")
                        throw failure
                    }
                }
            }
            val result = runCatching {
                fixture.rules.apply(body, Description.createTestDescription(
                    MidiSelectScreenTest::class.java, "koreanRotationFixture",
                )).evaluate()
            }
            if (failure == null) {
                result.getOrThrow()
            } else {
                val thrown = result.exceptionOrNull()
                if (thrown !== failure) {
                    throw AssertionError("The screen test's failure did not survive cleanup; got ${thrown ?: "no exception"}", thrown)
                }
            }
            // Allow a late system write after Activity close to be observed too.
            SystemClock.sleep(1000)
            assertEquals("Rotation after the MIDI screen fixture", expected, settings())
        } finally {
            restore(original)
        }
    }

    private fun settings(): Pair<String, String> {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        return (Settings.System.getString(resolver, Settings.System.ACCELEROMETER_ROTATION) ?: "null") to
            (Settings.System.getString(resolver, Settings.System.USER_ROTATION) ?: "null")
    }

    private fun restore(values: Pair<String, String>) {
        for ((name, value) in listOf("accelerometer_rotation" to values.first, "user_rotation" to values.second)) {
            device.executeShellCommand(if (value == "null") "settings delete system $name" else "settings put system $name $value")
        }
    }
}
