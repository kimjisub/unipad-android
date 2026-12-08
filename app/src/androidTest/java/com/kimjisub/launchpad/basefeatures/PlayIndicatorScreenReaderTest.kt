package com.kimjisub.launchpad.basefeatures

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ScreenReader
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
 * The play indicator's red mark for a lost output, as a screen reader meets it: told when it appears,
 * through the live region, and then one stop, over the mark itself, that opens the menu as the mark does,
 * when the person moves through the screen or touches the mark. The mark draws no words. Compose sends live region changes only while a screen reader runs, so the device's
 * TalkBack (Google's or Samsung's) is switched on for the test and restored after; its speech is not
 * heard. Runs on API 24 and later; it needs none of the suite's API 33 settings.
 */
@RunWith(AndroidJUnit4::class)
class PlayIndicatorScreenReaderTest : PlaybackScreenTest() {
    @Test fun aLostOutputIsAnnouncedAndReadAtOneStopOverTheMark() {
        // The output opens for the pack and then cannot be opened again, as when the device's audio
        // output goes away for good; the indicator then marks why nothing sounds.
        val starts = AtomicInteger()
        val engine = object : SoundRunner.Engine by audio {
            override fun start(): Boolean = if (starts.incrementAndGet() == 1) audio.start() else false
        }
        val binding = module { single<SoundRunner.Engine> { engine } }
        loadKoinModules(binding)
        try {
            ScreenReader.with(screen.device) { checkOutputLostGuidance() }
        } finally {
            try { screen.close() } finally { unloadKoinModules(binding) }
        }
    }

    private fun checkOutputLostGuidance() {
        screen.openPlay()
        // Opening the pack reads the screen through UiAutomation; a connection without the screen reader's
        // flag would have switched TalkBack off, and nothing would be told.
        val accessibility = requireNotNull(screen.context.getSystemService(AccessibilityManager::class.java))
        screen.await("TalkBack is not running after the pack opened") { accessibility.isTouchExplorationEnabled }
        val vm = screen.vm()
        val sentence = spoken(screen.text(R.string.sound_output_unavailable_state))
        val told = try {
            ScreenReader.automation().executeAndWaitForEvent(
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
        val stops = awaitStops(sentence, minimum)
        screen.capture("indicator-output-lost")
        assertEquals("Screen reader stops saying \"$sentence\": $stops", 1, stops.size)
        screen.assertIndicatorDrawsNoSentence()
        // The stop lies over the red mark, inside the indicator, so touching the mark reads it, and it acts.
        val stop = stops.single()
        val root = ScreenReaderOrder.activeRoot(automation = ScreenReader.automation())
        val box = Rect().also(named(root, "play_indicator")::getBoundsInScreen)
        val mark = Rect().also(named(root, "play_indicator_problem")::getBoundsInScreen)
        assertTrue("The stop $stop is not over the indicator $box", box.contains(stop.bounds))
        assertTrue("The stop $stop is not over the mark $mark", Rect.intersects(mark, stop.bounds))
        assertTrue("The stop $stop is too small to be the mark", stop.bounds.width() >= minimum && stop.bounds.height() >= minimum)
        assertTrue("The stop $stop cannot be pressed", stop.actionable)
    }

    /** What a screen reader says, with line breaks read as the spaces they are heard as. */
    private fun spoken(text: CharSequence?): String = text?.toString().orEmpty().trim().replace(Regex("\\s+"), " ")

    /**
     * The screen reader's stops that say just [sentence], once the tree has settled: more than one, or one
     * at least [minimum] pixels each way, as the mark is drawn a frame after it is first told. The menu
     * button says it as its state, after its own name, only where the indicator has no room.
     */
    private fun awaitStops(sentence: String, minimum: Int): List<ScreenReaderOrder.Stop> {
        val deadline = SystemClock.uptimeMillis() + 5000
        var stops: List<ScreenReaderOrder.Stop>
        do {
            stops = ScreenReaderOrder.read(automation = ScreenReader.automation()).filter { spoken(it.name) == sentence }
            val placed = stops.singleOrNull()?.bounds?.let { it.width() >= minimum && it.height() >= minimum } == true
            if (stops.size > 1 || placed) return stops
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < deadline)
        return stops
    }

    /** Compose gives a node its test tag as its view id, without the package. */
    private fun named(root: AccessibilityNodeInfo, id: String): AccessibilityNodeInfo {
        if (root.viewIdResourceName == id) return root
        for (i in 0 until root.childCount) {
            root.getChild(i)?.let { child -> runCatching { named(child, id) }.getOrNull()?.let { return it } }
        }
        error("No $id node on screen")
    }
}
