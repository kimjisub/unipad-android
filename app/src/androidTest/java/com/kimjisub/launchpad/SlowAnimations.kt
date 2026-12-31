package com.kimjisub.launchpad

import android.animation.ValueAnimator
import android.os.Build
import android.os.SystemClock
import androidx.test.uiautomator.UiDevice

private const val SCALE = "animator_duration_scale"
private const val APPLY_TIMEOUT_MS = 5000L

/**
 * Runs [block] with animations ten times slower, then puts the setting back. Gradle's device tests run with
 * animations off (`animationsDisabled`), where nothing slides or fades, so a test of what happens halfway through a
 * transition must switch them on itself; slowed, the moment it needs lasts long enough to act in.
 * An app window must be open: a process without one is not told that the scale changed.
 */
internal fun <T> withSlowedAnimations(device: UiDevice, block: () -> T): T {
    val previous = device.executeShellCommand("settings get global $SCALE").trim()
    try {
        // Off first: whether animations are on is all an app can read below Android 13, and it must be seen to change.
        applyScale(device, "0")
        applyScale(device, "10")
        return block()
    } finally {
        if (previous == "null") {
            // WindowManager keeps the last scale it read when the setting is deleted, so it has to read 1 first.
            applyScale(device, "0")
            applyScale(device, "1")
            device.executeShellCommand("settings delete global $SCALE")
        } else {
            device.executeShellCommand("settings put global $SCALE $previous")
        }
    }
}

/** Sets the scale and waits until this process animates by it. */
private fun applyScale(device: UiDevice, scale: String) {
    device.executeShellCommand("settings put global $SCALE $scale")
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        SystemClock.sleep(500)
        return
    }
    val deadline = SystemClock.uptimeMillis() + APPLY_TIMEOUT_MS
    while (ValueAnimator.areAnimatorsEnabled() != (scale != "0")) {
        check(SystemClock.uptimeMillis() < deadline) { "The animation scale did not become $scale" }
        SystemClock.sleep(10)
    }
}
