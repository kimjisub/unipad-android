package com.kimjisub.launchpad

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice

/**
 * TalkBack switched on around a test: Compose links its items in reading order only while a screen reader
 * runs. Its speech is not heard. The Google APIs emulator images and Samsung phones ship it under
 * different packages; the one installed is used.
 */
internal object ScreenReader {
    private const val SAMSUNG = "com.samsung.android.accessibility.talkback"
    private val SERVICES = listOf(
        "com.google.android.marvin.talkback" to ".TalkBackService",
        SAMSUNG to "com.samsung.android.marvin.talkback.TalkBackService",
    )
    /** What TalkBack asks for over the app when it first starts: notifications, and calls on Samsung phones. */
    private val PERMISSIONS = listOf("android.permission.POST_NOTIFICATIONS", "android.permission.READ_PHONE_STATE")

    /**
     * The connection to read the screen with while TalkBack is on. Fetched for every read: UiDevice may
     * reconnect in between, and a connection kept from before answers from its old copy of the screen.
     */
    fun automation(): UiAutomation =
        InstrumentationRegistry.getInstrumentation().getUiAutomation(Configurator.getInstance().uiAutomationFlags)

    /**
     * A connection without FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES would switch TalkBack off; UiDevice
     * reconnects with Configurator's flags, so they carry it too while [block] runs.
     */
    fun <T> with(device: UiDevice, block: () -> T): T {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val config = Configurator.getInstance()
        val oldFlags = config.uiAutomationFlags
        val installed = device.executeShellCommand("pm list packages").lineSequence().map { it.removePrefix("package:").trim() }.toSet()
        val (talkBack, service) = checkNotNull(SERVICES.firstOrNull { it.first in installed }) { "TalkBack is not installed" }
        val oldServices = device.executeShellCommand("settings get secure enabled_accessibility_services").trim()
        val oldEnabled = device.executeShellCommand("settings get secure accessibility_enabled").trim()
        fun restore(key: String, value: String) {
            device.executeShellCommand(if (value == "null") "settings delete secure $key" else "settings put secure $key $value")
        }
        val dump = device.executeShellCommand("dumpsys package $talkBack")
        val toGrant = PERMISSIONS.filter { "$it: granted=false" in dump }
        config.setUiAutomationFlags(oldFlags or UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        try {
            toGrant.forEach { device.executeShellCommand("pm grant $talkBack $it") }
            val services = oldServices.takeUnless { it == "null" || it.isEmpty() }?.split(':').orEmpty().toMutableSet()
            services.add("$talkBack/$service")
            device.executeShellCommand("settings put secure enabled_accessibility_services ${services.joinToString(":")}")
            device.executeShellCommand("settings put secure accessibility_enabled 1")
            val manager = requireNotNull(instrumentation.targetContext.getSystemService(AccessibilityManager::class.java))
            val deadline = SystemClock.uptimeMillis() + 20_000L
            while (manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    .none { it.resolveInfo.serviceInfo.packageName == talkBack }) {
                check(SystemClock.uptimeMillis() < deadline) { "TalkBack did not start" }
                SystemClock.sleep(100)
            }
            if (talkBack == SAMSUNG) closeTutorial(device)
            return block()
        } finally {
            restore("enabled_accessibility_services", oldServices)
            restore("accessibility_enabled", oldEnabled)
            toGrant.forEach {
                device.executeShellCommand("pm revoke $talkBack $it")
                device.executeShellCommand("pm clear-permission-flags $talkBack $it user-set user-fixed")
            }
            config.setUiAutomationFlags(oldFlags)
            instrumentation.getUiAutomation(oldFlags)
        }
    }

    /**
     * Samsung's TalkBack opens its tutorial over the app each time it is switched on, until the tutorial is
     * finished; Back closes it. Google's build shows none, so this runs for Samsung's only.
     */
    private fun closeTutorial(device: UiDevice) {
        fun focus() = Regex("mCurrentFocus=Window\\{\\S+ \\S+ ([^/ }]+)")
            .find(device.executeShellCommand("dumpsys window displays"))?.groupValues?.get(1).orEmpty()
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (SystemClock.uptimeMillis() < deadline && focus() != SAMSUNG) SystemClock.sleep(200)
        repeat(5) {
            if (focus() != SAMSUNG) return
            device.pressBack()
            SystemClock.sleep(1000)
        }
        check(focus() != SAMSUNG) { "TalkBack's tutorial did not close" }
    }
}
