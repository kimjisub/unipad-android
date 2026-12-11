package com.kimjisub.launchpad

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.activity.MainActivity
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Window readiness shared by launcher and feature tests, within their existing deadlines. */
internal object ActivityReadiness {
    /** A phone can sleep while the build waits for its turn; every screen test starts awake. */
    fun wakeForTest(device: UiDevice) {
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
        check(device.isScreenOn) { "The test phone did not wake" }
        device.pressHome()
    }

    private data class WindowState(val laidOut: Boolean, val focused: Boolean)

    fun await(
        context: Context,
        device: UiDevice,
        timeoutMillis: Long,
        type: Class<out Activity>? = null,
        language: String? = null,
    ) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        while (SystemClock.elapsedRealtime() < deadline) {
            val state = try {
                onMain(deadline - SystemClock.elapsedRealtime()) {
                    val activity = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED).singleOrNull()
                    val decor = activity?.window?.decorView
                    WindowState(
                        activity?.packageName == context.packageName &&
                            (type == null || type.isInstance(activity)) && decor != null &&
                            decor.isShown && decor.isLaidOut && decor.width > 0 && decor.height > 0 &&
                            (language == null || activity.resources.configuration.locales[0].language == language),
                        decor?.hasWindowFocus() == true,
                    )
                }
            } catch (_: TimeoutException) {
                break
            }
            // An app-owned dialog may have focus while the activity below it stays resumed.
            val focused = state.focused || (state.laidOut &&
                InstrumentationRegistry.getInstrumentation().uiAutomation.windows.any { window ->
                    window.isFocused && window.root?.packageName == context.packageName
                })
            if (state.laidOut && focused && SystemClock.elapsedRealtime() <= deadline) return
            SystemClock.sleep(minOf(25L, (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)))
        }
        capture(context, device, "missing-ready-${SystemClock.uptimeMillis()}")
        throw AssertionError(
            "${type?.simpleName ?: context.packageName} window did not become ready (language=$language)" +
                SystemWindowState.describeNotResponding(device),
        )
    }

    /**
     * Waits until the resumed main screen has read its library, then lets Compose show what the read
     * decided. Until that read the main screen shows only its background; turning it into the pack
     * screen or the getting-started guide is a recomposition, and under a Compose test rule that runs
     * only when the test synchronizes with Compose, which UiAutomator lookups do not. Espresso's idle
     * wait does while a rule is active and returns at once without one. A test holding the first read
     * waits for it itself. With [onlyIfResumed] it returns at once when no main screen is resumed.
     */
    fun awaitMainLibraryRead(timeoutMillis: Long, onlyIfResumed: Boolean = false) {
        if (MainActivity.firstReadHoldForTest != null) return
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        while (SystemClock.elapsedRealtime() < deadline) {
            val read = try {
                onMain(deadline - SystemClock.elapsedRealtime()) {
                    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<MainActivity>().singleOrNull()?.libraryRead
                }
            } catch (_: TimeoutException) {
                return
            }
            if (read == null && onlyIfResumed) return
            if (read == true) {
                Espresso.onIdle()
                return
            }
            SystemClock.sleep(25)
        }
    }

    /** A blocked main thread must not extend the launch or screen-readiness deadline. */
    fun <T> onMain(timeoutMillis: Long, block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val task = FutureTask(block)
        Handler(Looper.getMainLooper()).post(task)
        return try {
            task.get(timeoutMillis.coerceAtLeast(0), TimeUnit.MILLISECONDS)
        } finally {
            task.cancel(false)
        }
    }

    fun capture(context: Context, device: UiDevice, name: String) {
        val folder = "activity-readiness-captures"
        runCatching { check(TestCaptures.screenshot(device, "$folder/$name.png")) }
            .onFailure { println("Readiness screenshot failed: $it") }
        captureState(context, device, folder, name)
    }

    fun captureState(context: Context, device: UiDevice, folder: String, name: String) {
        val state = runCatching {
            onMain(1000) {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .joinToString("\n") { activity ->
                        val decor = activity.window.decorView
                        "${activity.javaClass.name} locale=${activity.resources.configuration.locales} " +
                            "focus=${decor.hasWindowFocus()} shown=${decor.isShown} " +
                            "laidOut=${decor.isLaidOut} size=${decor.width}x${decor.height}"
                    }.ifEmpty { "No resumed activity" }
            }
        }.getOrElse { "Could not read resumed activity: $it" }
        val focus = runCatching {
            InstrumentationRegistry.getInstrumentation().uiAutomation.windows.joinToString("\n") {
                "window=${it.id} focused=${it.isFocused} package=${it.root?.packageName}"
            }
        }.getOrElse { "Could not read focused windows: $it" }
        runCatching {
            check(TestCaptures.save(device, "$folder/$name-state.txt") {
                it.writeText("target=${context.packageName}\n$state\n$focus\n")
                true
            })
        }
            .onFailure { println("Readiness state save failed: $it") }
        runCatching {
            check(TestCaptures.save(device, "$folder/$name.xml") {
                device.dumpWindowHierarchy(it)
                true
            })
        }
            .onFailure { println("Readiness hierarchy save failed: $it") }
    }
}
