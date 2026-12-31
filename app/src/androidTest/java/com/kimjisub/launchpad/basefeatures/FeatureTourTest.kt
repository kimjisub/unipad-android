package com.kimjisub.launchpad.basefeatures

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import com.kimjisub.launchpad.ActivityReadiness
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ScreenReader
import com.kimjisub.launchpad.ScreenReaderOrder
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.manager.FeatureStep
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceFirstPlayGuideStore
import com.kimjisub.launchpad.viewmodel.FeatureTour
import com.kimjisub.launchpad.viewmodel.PlayMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The tour after the first song, with real touches: practice from the menu, the menu's other entries, the main screen's tabs. */
@RunWith(AndroidJUnit4::class)
class FeatureTourTest {
    private val screen = FeatureScreen()
    private val guidePrefs = screen.context.getSharedPreferences("first_play_guide", 0)
    private val savedGuide = guidePrefs.all.toMap()
    private val guide = FirstPlayGuide(PreferenceFirstPlayGuideStore(screen.context))
    private val bubble = By.res("guide_bubble")

    @Before fun setUp() {
        ActivityReadiness.wakeForTest(screen.device)
        screen.assertDedicatedWorkspace()
        screen.cleanPacks()
        screen.install()
        tourAt(FeatureStep.PRACTICE)
    }

    /** As left by a new player whose first song is over. */
    private fun tourAt(step: FeatureStep) = assertTrue(
        guidePrefs.edit().clear().putString("install", FirstPlayGuide.INSTALL_NEW).putBoolean("ended", true).putString("tour", step.name).commit(),
    )

    @After fun restore() {
        screen.close()
        guidePrefs.edit().clear().apply {
            savedGuide.forEach { (key, value) ->
                when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                }
            }
        }.commit()
    }

    private fun sentence(id: Int): String = when (id) {
        R.string.first_play_tour_practice, R.string.first_play_tour_stop -> screen.text(id).replace("%1\$s", screen.text(R.string.stepPractice))
        R.string.first_play_tour_modes -> screen.text(id).replace("%1\$s", screen.text(R.string.autoPlay)).replace("%2\$s", screen.text(R.string.guidePlay))
        else -> screen.text(id)
    }

    private fun awaitSentence(id: Int) = screen.node(By.text(sentence(id)).hasAncestor(bubble))

    private fun awaitNoBubble(message: String) = screen.await(message) { !screen.has(bubble) }

    private fun assertNothingShows(message: String) = assertFalse(message, screen.within(1500) { screen.has(bubble) })

    private fun litPads(): List<Int> = screen.onMain {
        val vm = screen.vm()
        (0 until 64).filter { vm.channelManager.get(it / 8, it % 8)?.channel == Channel.GUIDE }
    }

    private fun pressLitPads(count: Int) = repeat(count) {
        val before = screen.onMain { screen.vm().tour.played }
        screen.await("no pad is lit") { litPads().size == 1 }
        screen.tapPad(litPads().single())
        screen.await("the lit pad's press did not count") { screen.onMain { screen.vm().tour.played } == before + 1 }
    }

    private fun stepMode(): BySelector = By.text(screen.text(R.string.stepPractice)).hasAncestor(By.res("play_mode_selector"))

    private fun switches(): List<Boolean> = screen.onMain {
        screen.vm().run { listOf(scbFeedbackLight, scbLed, scbHideUI, scbWatermark, scbProLightMode, scbTraceLog, scbRecord).map { it.checked } }
    }

    /** From the menu button to the pads and back to free play, the menu left open; [each] sees every bubble. */
    private fun practise(each: (String, BySelector?) -> Unit = { _, _ -> }) {
        awaitSentence(R.string.first_play_tour_open_practice)
        each("open-practice", null)
        screen.clickDescription(R.string.menu)
        awaitSentence(R.string.first_play_tour_practice)
        each("practice", stepMode())
        assertEquals("practice started by itself", PlayMode.None, screen.onMain { screen.vm().playMode })
        screen.click(stepMode())
        awaitSentence(R.string.first_play_tour_press)
        screen.await("practice did not start") { screen.onMain { screen.vm().playMode } == PlayMode.StepPractice && litPads().size == 1 }
        each("press", null)
        pressLitPads(1)
        awaitNoBubble("the sentence stayed after the first press")
        pressLitPads(FeatureTour.PRACTICE_PRESSES - 1)
        awaitSentence(R.string.first_play_tour_open_stop)
        each("open-stop", null)
        screen.clickDescription(R.string.menu)
        awaitSentence(R.string.first_play_tour_stop)
        each("stop", stepMode())
        screen.click(stepMode())
        screen.await("practice stayed on") { screen.onMain { screen.vm().playMode } == PlayMode.None && litPads().isEmpty() }
    }

    /** The bubbles that only explain; the last one is over the pads. */
    private fun readAbout(each: (String, BySelector?) -> Unit = { _, _ -> }) {
        FEATURES.forEachIndexed { index, (text, entry) ->
            awaitSentence(text)
            assertEquals("${index + 1}/${FEATURES.size}", screen.node(By.res("guide_progress")).text)
            val name = screen.context.resources.getResourceEntryName(text).removePrefix("first_play_tour_")
            each(name, entry?.let { if (it == R.string.autoPlay) By.text(screen.text(it)).hasAncestor(By.res("play_mode_selector")) else By.res("play_option_$it") })
            assertEquals(text != R.string.first_play_tour_chains, screen.onMain { screen.vm().isOptionWindowVisible })
            screen.click(By.res("guide_next"))
        }
        awaitNoBubble("the tour did not end on the play screen")
        assertEquals(FeatureStep.LIBRARY, guide.tour)
    }

    private fun quitToMain() {
        screen.device.pressBack()
        screen.clickDescription(R.string.quit)
        screen.awaitActivity(MainActivity::class.java)
    }

    private fun openFromLibrary() {
        screen.launch(MainActivity::class.java)
        assertNothingShows("the main screen's part came before the play screen's")
        screen.openLibraryPack()
    }

    @Test fun theTourGoesThroughPracticeAndTheMenuToTheMainScreenAndIsOver() {
        openFromLibrary()
        practise()
        val before = switches()
        readAbout()
        assertEquals("explaining switched something", before, switches())
        quitToMain()
        awaitSentence(R.string.first_play_tour_library)
        assertEquals("1/2", screen.node(By.res("guide_progress")).text)
        screen.capture("tour-main-library")
        screen.click(By.res("guide_next"))
        awaitSentence(R.string.first_play_tour_settings)
        screen.capture("tour-main-settings")
        screen.click(By.res("guide_next"))
        awaitNoBubble("the last step stayed")
        assertEquals(null, guide.tour)
        screen.close()
        screen.install()
        screen.launch(MainActivity::class.java)
        assertNothingShows("the finished tour came back on the main screen")
        screen.openLibraryPack()
        assertNothingShows("the finished tour came back on the play screen")
    }

    @Test fun theFinishedPhraseLeadsToTheTour() {
        guide.showAgain()
        screen.launch(MainActivity::class.java)
        screen.openLibraryPack()
        screen.await("the phrase did not start") { screen.onMain { screen.vm().firstPhrase.playing } }
        while (screen.onMain { screen.vm().firstPhrase.playing }) {
            val before = screen.onMain { screen.vm().firstPhrase.played }
            screen.await("no pad is lit") { litPads().size == 1 }
            screen.tapPad(litPads().single())
            screen.await("the press did not count") { screen.onMain { screen.vm().firstPhrase.played } == before + 1 }
        }
        screen.node(By.res("phrase_done"))
        assertFalse("the tour showed under the card", screen.has(bubble))
        screen.click(By.res("phrase_practice"))
        practise()
        awaitSentence(R.string.first_play_tour_modes)
    }

    @Test fun keepPlayingLeavesOnlyTheMainScreensPart() {
        guide.showAgain()
        screen.launch(MainActivity::class.java)
        screen.openLibraryPack()
        screen.await("the phrase did not start") { screen.onMain { screen.vm().firstPhrase.playing } }
        repeat(12) { played ->
            screen.await("no pad is lit") { litPads().size == 1 }
            screen.tapPad(litPads().single())
            screen.await("the press did not count") { screen.onMain { screen.vm().firstPhrase.played } == played + 1 }
        }
        screen.click(By.res("phrase_keep"))
        assertNothingShows("the tour followed \"Keep playing\"")
        quitToMain()
        awaitSentence(R.string.first_play_tour_library)
        screen.click(By.res("guide_close"))
        awaitNoBubble("the closed tour stayed")
        assertEquals(null, guide.tour)
    }

    /** In the menu, over the pads and on the main screen, the close button and Back leave everything else as it is. */
    @Test fun theCloseButtonAndBackEndItAnywhereForGood() {
        val closes = listOf<() -> Unit>({ screen.click(By.res("guide_close")) }, { screen.device.pressBack() })
        for (close in closes) {
            tourAt(FeatureStep.PRACTICE)
            screen.install()
            screen.openPlay()
            awaitSentence(R.string.first_play_tour_open_practice)
            close()
            awaitNoBubble("the closed tour stayed over the pads")
            assertEquals(null, guide.tour)
            assertTrue(screen.resumed() is PlayActivity)
            assertFalse(screen.onMain { screen.vm().isOptionWindowVisible })
            screen.clickDescription(R.string.menu)
            assertNothingShows("the closed tour came back in the menu")
            screen.close()

            tourAt(FeatureStep.TRACE)
            screen.install()
            screen.openPlay()
            awaitSentence(R.string.first_play_tour_open_more)
            screen.clickDescription(R.string.menu)
            awaitSentence(R.string.first_play_tour_trace)
            close()
            awaitNoBubble("the closed tour stayed in the menu")
            assertTrue("closing the tour closed the menu", screen.onMain { screen.vm().isOptionWindowVisible })
            screen.close()

            tourAt(FeatureStep.SETTINGS)
            screen.install()
            screen.launch(MainActivity::class.java)
            awaitSentence(R.string.first_play_tour_settings)
            close()
            awaitNoBubble("the closed tour stayed on the main screen")
            assertTrue(screen.resumed() is MainActivity)
            assertEquals(null, guide.tour)
            screen.close()
        }
    }

    @Test fun leavingMidwayGoesOnThereInTheNextPack() {
        openFromLibrary()
        practise()
        awaitSentence(R.string.first_play_tour_modes)
        screen.click(By.res("guide_next"))
        awaitSentence(R.string.first_play_tour_lights)
        screen.close()
        screen.install()
        openFromLibrary()
        awaitSentence(R.string.first_play_tour_open_more)
        screen.clickDescription(R.string.menu)
        awaitSentence(R.string.first_play_tour_lights)
        assertEquals("2/6", screen.node(By.res("guide_progress")).text)
    }

    @Test fun theDimmedMenuStillWorksAndAnotherModeOnlyPutsTheTourOff() {
        screen.openPlay()
        screen.clickDescription(R.string.menu)
        awaitSentence(R.string.first_play_tour_practice)
        // Outside the panel the menu closes as always, and the way back to it is shown.
        val window = screen.onMain { screen.bounds(screen.resumed().window.decorView) }
        screen.device.click(window.left + window.width() / 4, window.bottom - window.height() / 8)
        awaitSentence(R.string.first_play_tour_open_practice)
        screen.clickDescription(R.string.menu)
        awaitSentence(R.string.first_play_tour_practice)
        screen.click(By.text(screen.text(R.string.autoPlay)).hasAncestor(By.res("play_mode_selector")))
        screen.await("autoplay did not start") { screen.onMain { screen.vm().playMode } == PlayMode.AutoPlay }
        assertNothingShows("the tour lies over a playing song")
        screen.onMain { screen.vm().switchPlayMode(PlayMode.None) }
        awaitSentence(R.string.first_play_tour_open_practice)
    }

    @Test fun aPackWithoutAutoPlayGoesFromTheFirstPadToTheOtherEntries() {
        assertTrue(File(screen.pack(), "autoPlay").delete())
        guide.showAgain()
        screen.openPlay()
        screen.node(bubble)
        screen.tapPad(screen.onMain { screen.vm().firstPlayTip.target!!.let { it.x * 8 + it.y } })
        awaitSentence(R.string.first_play_tour_open_more)
        screen.clickDescription(R.string.menu)
        awaitSentence(R.string.first_play_tour_lights)
        assertEquals("1/5", screen.node(By.res("guide_progress")).text)
    }

    @Test fun aTurnedScreenKeepsTheStep() {
        tourAt(FeatureStep.RECORD)
        val scenario = screen.openPlay()
        screen.clickDescription(R.string.menu)
        awaitSentence(R.string.first_play_tour_record)
        scenario.recreate()
        screen.awaitActivity(PlayActivity::class.java)
        awaitSentence(R.string.first_play_tour_record)
        assertBubble("recreated", By.res("play_option_${R.string.record}"))
    }

    @Test fun aScreenReaderMeetsTheSentenceThenItsButtonsThenTheMenu() {
        tourAt(FeatureStep.TRACE)
        ScreenReader.with(screen.device) {
            screen.openPlay()
            screen.clickDescription(R.string.menu)
            awaitSentence(R.string.first_play_tour_trace)
            val wanted = listOf(sentence(R.string.first_play_tour_trace), screen.text(R.string.first_play_coach_close), "4/6", screen.text(R.string.first_play_tour_next))
            var stops = emptyList<ScreenReaderOrder.Stop>()
            val inOrder = screen.within(10000) {
                stops = ScreenReaderOrder.read(automation = ScreenReader.automation())
                stops.map { it.name }.take(4) == wanted
            }
            println("feature_tour reading order: $stops")
            assertTrue("the guide is not read first: $stops", inOrder)
            assertTrue("a button is not offered as one: $stops", stops[1].actionable && stops[3].actionable)
            assertTrue("the entry under it cannot be reached: $stops", stops.any { screen.text(R.string.traceLog) in it.name })
            screen.close()
        }
    }

    @Test fun theTourAt914x411() = layouts("914x411", 1080 to 2400, 420)
    @Test fun theTourAt640x360() = layouts("640x360", 720 to 1280, 320)
    @Test fun theTourAt1280x800() = layouts("1280x800", 1600 to 2560, 320)
    @Test fun theTourInAnUprightWindow() = layouts("411x914", 1080 to 2400, 420, upright = true)

    private fun layouts(name: String, size: Pair<Int, Int>, density: Int, upright: Boolean = false) {
        val oldLanguage = AppLanguage.get()
        val oldScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        fun turn() {
            if (!upright) return
            screen.onMain { screen.resumed().requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            screen.await("the window did not turn upright") {
                screen.onMain { screen.resumed().resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
            }
        }
        try {
            for ((language, scale) in listOf("ko" to "1.0", "ko" to "2.0", "de" to "1.0", "de" to "2.0")) {
                screen.close()
                AppLanguage.set(language)
                screen.device.executeShellCommand("settings put system font_scale $scale")
                DisplaySettings.withPhoneDisplay(screen.device, size, density) {
                    val each = { step: String, target: BySelector? -> assertBubble("$name-$language-$scale-$step", target) }
                    tourAt(FeatureStep.PRACTICE)
                    screen.install()
                    screen.openPlay()
                    turn()
                    practise(each)
                    readAbout(each)
                    screen.close()
                    screen.install()
                    screen.launch(MainActivity::class.java)
                    turn()
                    awaitSentence(R.string.first_play_tour_library)
                    each("library", By.res("main_tab_library"))
                    screen.click(By.res("guide_next"))
                    awaitSentence(R.string.first_play_tour_settings)
                    each("settings", By.res("main_tab_settings"))
                    screen.close()
                }
            }
        } finally {
            screen.device.executeShellCommand(if (oldScale == "null") "settings delete system font_scale" else "settings put system font_scale $oldScale")
            AppLanguage.set(oldLanguage)
        }
    }

    /** The bubble is whole, with 48 dp buttons, and does not lie over [target], which is whole in sight. */
    private fun assertBubble(case: String, target: BySelector?) {
        SystemClock.sleep(500) // The scrim fades in.
        screen.capture("tour-$case")
        val density = screen.onMain { screen.resumed().resources.displayMetrics.density }
        val window = screen.onMain { screen.bounds(screen.resumed().window.decorView) }
        val area = screen.node(bubble).visibleBounds
        assertTrue("$case: the bubble $area leaves the window $window", window.contains(area))
        for (button in listOf("guide_close", "guide_next")) {
            if (button == "guide_next" && !screen.has(By.res(button))) continue
            val bounds = screen.node(By.res(button)).visibleBounds
            assertTrue("$case: $button is cut to $bounds in $area", minOf(bounds.width(), bounds.height()) >= 48 * density - 1 && area.contains(bounds))
        }
        if (target == null) return
        val bounds = screen.node(target).visibleBounds
        assertFalse("$case: the bubble $area covers what it is about $bounds", Rect.intersects(area, bounds))
    }

    private companion object {
        /** What each explaining bubble says, and the menu entry it stands beside (none for the chain buttons). */
        val FEATURES = listOf(
            R.string.first_play_tour_modes to R.string.autoPlay,
            R.string.first_play_tour_lights to R.string.feedbackLight,
            R.string.first_play_tour_hide_ui to R.string.hideUI,
            R.string.first_play_tour_trace to R.string.traceLog,
            R.string.first_play_tour_record to R.string.record,
            R.string.first_play_tour_chains to null,
        )
    }
}
