package com.kimjisub.launchpad.basefeatures

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.Configurator
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ScreenReaderOrder
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import org.koin.dsl.module
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * The play indicator's guidance line, as a screen reader meets it: told when it appears, through the
 * live region, and then one stop, over the line itself, when the person moves through the screen or
 * touches the line. Compose sends live region changes only while a screen reader runs, so the device's
 * TalkBack (Google's or Samsung's) is switched on for the test and restored after; its speech is not
 * heard. Runs on API 24 and later; it needs none of the suite's API 33 settings.
 */
@RunWith(AndroidJUnit4::class)
class PlayIndicatorScreenReaderTest : PlaybackScreenTest() {
    @Test fun outputLostGuidanceIsAnnouncedAndReadAtOneStop() {
        // The output opens for the pack and then cannot be opened again, as when the device's audio
        // output goes away for good; the indicator then explains why nothing sounds.
        val starts = AtomicInteger()
        val engine = object : SoundRunner.Engine by audio {
            override fun start(): Boolean = if (starts.incrementAndGet() == 1) audio.start() else false
        }
        val binding = module { single<SoundRunner.Engine> { engine } }
        loadKoinModules(binding)
        try {
            withTalkBack { automation -> checkOutputLostGuidance(automation) }
        } finally {
            try { screen.close() } finally { unloadKoinModules(binding) }
        }
    }

    private fun checkOutputLostGuidance(automation: UiAutomation) {
        screen.openPlay()
        val vm = screen.vm()
        val sentence = spoken(screen.text(R.string.sound_output_lost))
        val told = try {
            automation.executeAndWaitForEvent(
                {
                    screen.onMain { vm.soundRunner!!.pauseStream() }
                    screen.await("Output did not close") { audio.stops.get() > 0 }
                    screen.onMain { vm.soundRunner!!.resumeStream() }
                },
                { event ->
                    event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                        event.packageName?.toString() == screen.context.packageName &&
                        event.source?.let { it.liveRegion != 0 && spoken(it.contentDescription) == sentence } == true
                },
                10_000,
            )
        } catch (error: TimeoutException) {
            screen.capture("indicator-output-lost-not-announced")
            throw AssertionError("No live region told \"$sentence\" when the output was lost", error)
        }
        assertTrue(screen.onMain { vm.audioOutputLost })
        println("Announced: $told")

        val minimum = (24 * screen.context.resources.displayMetrics.density).toInt()
        val stops = awaitStops(sentence, minimum, automation)
        screen.capture("indicator-output-lost")
        assertEquals("Screen reader stops saying \"$sentence\": $stops", 1, stops.size)
        // The stop lies over the drawn line, inside the indicator, so touching the words reads them.
        val stop = stops.single()
        val box = Rect().also(indicator(ScreenReaderOrder.activeRoot(automation = automation))::getBoundsInScreen)
        assertTrue("The stop $stop is not over the indicator $box", box.contains(stop.bounds))
        assertTrue("The stop $stop is too small to be the drawn line", stop.bounds.width() >= minimum && stop.bounds.height() >= minimum)
    }

    /**
     * Runs [block] with the device's TalkBack on, through a connection that does not switch it off
     * (UiDevice reconnects with Configurator's flags, so they carry it too), and restores both after.
     */
    private fun withTalkBack(block: (UiAutomation) -> Unit) {
        val device = screen.device
        val config = Configurator.getInstance()
        val oldFlags = config.uiAutomationFlags
        config.setUiAutomationFlags(oldFlags or UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val automation = screen.instrumentation.getUiAutomation(config.uiAutomationFlags)
        val oldServices = device.executeShellCommand("settings get secure enabled_accessibility_services").trim()
        val oldEnabled = device.executeShellCommand("settings get secure accessibility_enabled").trim()
        fun restore(key: String, value: String) {
            device.executeShellCommand(if (value == "null") "settings delete secure $key" else "settings put secure $key $value")
        }
        val talkBack = TALKBACKS.firstOrNull { device.executeShellCommand("pm path ${it.substringBefore('/')}").isNotBlank() }
            ?: error("No TalkBack on this device")
        val talkBackPackage = talkBack.substringBefore('/')
        // TalkBack's first start asks over the app for what it has not been given: notifications on a
        // fresh image, and phone access on Samsung's. Given here, and taken back after.
        val granting = TALKBACK_PERMISSIONS.filter { (permission, sdk) ->
            Build.VERSION.SDK_INT >= sdk &&
                device.executeShellCommand("dumpsys package $talkBackPackage").contains("$permission: granted=false")
        }.map { it.first }
        try {
            granting.forEach { device.executeShellCommand("pm grant $talkBackPackage $it") }
            val services = oldServices.takeUnless { it == "null" || it.isEmpty() }?.split(':').orEmpty().toMutableSet()
            services.add(talkBack)
            device.executeShellCommand("settings put secure enabled_accessibility_services ${services.joinToString(":")}")
            device.executeShellCommand("settings put secure accessibility_enabled 1")
            val manager = requireNotNull(screen.context.getSystemService(AccessibilityManager::class.java))
            screen.await("TalkBack did not start") {
                manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    .any { it.resolveInfo.serviceInfo.packageName == talkBackPackage }
            }
            block(automation)
        } finally {
            restore("enabled_accessibility_services", oldServices)
            restore("accessibility_enabled", oldEnabled)
            granting.forEach {
                device.executeShellCommand("pm revoke $talkBackPackage $it")
                device.executeShellCommand("pm clear-permission-flags $talkBackPackage $it user-set user-fixed")
            }
            config.setUiAutomationFlags(oldFlags)
            screen.instrumentation.getUiAutomation(oldFlags)
        }
    }

    /** What a screen reader says, with line breaks read as the spaces they are heard as. */
    private fun spoken(text: CharSequence?): String = text?.toString().orEmpty().trim().replace(Regex("\\s+"), " ")

    /**
     * The screen reader's stops that say [sentence], once the tree has settled: more than one, or one
     * at least [minimum] pixels each way, as the line is drawn a frame after it is first told.
     */
    private fun awaitStops(sentence: String, minimum: Int, automation: UiAutomation): List<ScreenReaderOrder.Stop> {
        val deadline = SystemClock.uptimeMillis() + 5000
        var stops: List<ScreenReaderOrder.Stop>
        do {
            stops = ScreenReaderOrder.read(automation = automation).filter { spoken(it.name).contains(sentence) }
            val placed = stops.singleOrNull()?.bounds?.let { it.width() >= minimum && it.height() >= minimum } == true
            if (stops.size > 1 || placed) return stops
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < deadline)
        return stops
    }

    /** Compose gives a node its test tag as its view id, without the package. */
    private fun indicator(root: AccessibilityNodeInfo): AccessibilityNodeInfo {
        if (root.viewIdResourceName == "play_indicator") return root
        for (i in 0 until root.childCount) {
            root.getChild(i)?.let { child -> runCatching { indicator(child) }.getOrNull()?.let { return it } }
        }
        error("No play_indicator node on screen")
    }
}

private val TALKBACKS = listOf(
    "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService",
    "com.samsung.android.accessibility.talkback/com.samsung.android.marvin.talkback.TalkBackService",
    // Samsung's before Android 10.
    "com.samsung.accessibility/com.samsung.android.app.talkback.TalkBackService",
)
private val TALKBACK_PERMISSIONS = listOf(
    "android.permission.POST_NOTIFICATIONS" to Build.VERSION_CODES.TIRAMISU,
    "android.permission.READ_PHONE_STATE" to Build.VERSION_CODES.M,
)
