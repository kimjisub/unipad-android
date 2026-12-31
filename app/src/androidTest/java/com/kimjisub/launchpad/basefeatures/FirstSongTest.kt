package com.kimjisub.launchpad.basefeatures

import android.Manifest
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.ActivityReadiness
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ScreenReader
import com.kimjisub.launchpad.ScreenReaderOrder
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceFirstPlayGuideStore
import com.kimjisub.launchpad.viewmodel.FirstPhrase
import com.kimjisub.launchpad.viewmodel.PlayMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A new player's way from an empty library through the store to a first phrase and free play, with real
 * touches on the real screens; only the store's catalogue and its file are supplied by the test.
 */
@RunWith(AndroidJUnit4::class)
class FirstSongTest {
    private val screen = FeatureScreen()
    private val guidePrefs = screen.context.getSharedPreferences("first_play_guide", 0)
    private val savedGuide = guidePrefs.all.toMap()
    private val guide = FirstPlayGuide(PreferenceFirstPlayGuideStore(screen.context))
    private lateinit var network: FakeNetwork

    @Before fun newInstallWithAnEmptyLibrary() {
        ActivityReadiness.wakeForTest(screen.device)
        // Starting a download asks for notifications on Android 13+, and that system window would cover the store.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            screen.instrumentation.uiAutomation.grantRuntimePermission(screen.context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        screen.assertDedicatedWorkspace()
        screen.cleanPacks()
        screen.install()
        network = FakeNetwork(screen.zip())
        screen.cleanPacks()
        loadKoinModules(network.module)
        newPlayer()
    }

    private fun newPlayer() =
        assertTrue(guidePrefs.edit().clear().putString("install", FirstPlayGuide.INSTALL_NEW).putBoolean("ended", false).commit())

    @After fun restore() {
        network.downloadRelease?.countDown()
        screen.close()
        unloadKoinModules(network.module)
        guidePrefs.edit().clear().apply {
            savedGuide.forEach { (key, value) ->
                when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                }
            }
        }.commit()
    }

    private fun bubble(text: Int) = By.text(screen.text(text)).hasAncestor(By.res("guide_bubble"))

    private fun phrase() = screen.onMain { screen.vm().firstPhrase }

    private fun litPads(): List<Int> = screen.onMain {
        val vm = screen.vm()
        (0 until 64).filter { vm.channelManager.get(it / 8, it % 8)?.channel == Channel.GUIDE }
    }

    /** Opens a pack that is already in the library, the way a file import leaves it. */
    private fun startPhrase() {
        screen.install()
        screen.launch(MainActivity::class.java)
        screen.node(By.text(FeatureScreen.TITLE)).click()
        screen.clickDescription(R.string.unipack_play)
        awaitPhrase()
    }

    private fun awaitPhrase() {
        screen.awaitActivity(PlayActivity::class.java)
        screen.await("the phrase did not start by itself") { phrase().playing && litPads().size == 1 }
    }

    /** Presses whichever pad is lit until the phrase is over; returns how many presses that took. */
    private fun playPhrase(): Int {
        var presses = 0
        while (phrase().playing) {
            val before = phrase().played
            screen.await("no pad is lit after $before presses") { litPads().size == 1 }
            screen.tapPad(litPads().single())
            screen.await("the lit pad's press did not count") { phrase().played == before + 1 }
            presses++
        }
        return presses
    }

    private fun assertPracticeIsOff() {
        screen.await("practice or a guide light stayed on: ${litPads()}") {
            litPads().isEmpty() && screen.onMain { screen.vm().playMode == PlayMode.None && !screen.vm().autoPlayControlVisible }
        }
        assertFalse("the guide still runs", guide.running)
        assertFalse("the first-pad tip followed the phrase", screen.onMain { screen.vm().firstPlayTipOnScreen })
    }

    @Test fun theGuideLeadsFromTheEmptyLibraryThroughTheStoreToAPhraseAndFreePlay() {
        network.downloadRelease = CountDownLatch(1)
        screen.launch(MainActivity::class.java)
        screen.node(bubble(R.string.first_play_store_open))
        screen.click(By.res("main_tab_store"))
        screen.node(bubble(R.string.first_play_store_title))
        assertEquals("a pack was fetched before anyone asked", emptyList<String>(), network.requests.toList())
        screen.node(By.text("Offline Store Fixture")).click()
        screen.node(bubble(R.string.first_play_store_get))
        screen.clickWhenStationary(screen.storeDownloadButton())
        assertTrue(network.downloadStarted.await(10, TimeUnit.SECONDS))
        screen.await("the guide covers the running download") { !screen.has(By.res("guide_bubble")) }
        network.downloadRelease!!.countDown()
        screen.node(bubble(R.string.first_play_store_play))
        assertFalse("the play screen opened by itself", screen.within(1500) { screen.resumed() is PlayActivity })
        screen.clickDescription(R.string.unipack_play)
        awaitPhrase()
        assertEquals(File(screen.workspace, FeatureScreen.STORE_ID).path, screen.onMain { screen.vm().unipack.getPathString() })
        screen.node(bubble(R.string.first_play_phrase_hint))
        screen.capture("first-song-phrase")
        screen.tapPad(litPads().single())
        screen.await("the dimmed guide stayed after the first press") { phrase().played == 1 && !screen.has(By.res("guide_bubble")) }
        screen.node(By.res("first_phrase"))
        screen.capture("first-song-second-pad")
        assertEquals(PRESSES - 1, playPhrase())
        screen.node(By.text(screen.text(R.string.first_play_phrase_done)))
        assertPracticeIsOff()
        screen.node(By.res("phrase_done"))
        SystemClock.sleep(400) // The card fades in.
        screen.capture("first-song-done")
        screen.click(By.res("phrase_keep"))
        screen.await("the finished phrase stayed") { !screen.has(By.res("first_phrase")) && !screen.has(By.res("phrase_done")) }
        screen.tapPad(0)
        assertPracticeIsOff()
        assertEquals(listOf("https://fixture.invalid/store.zip"), network.requests.toList())
    }

    @Test fun anotherSongOpensTheStoreWithoutTheGuide() {
        startPhrase()
        playPhrase()
        screen.click(By.res("phrase_more"))
        screen.awaitActivity(MainActivity::class.java)
        screen.node(By.res("main_store"))
        screen.node(By.res("store_summary"))
        assertFalse(screen.within(1000) { screen.has(By.res("guide_bubble")) })
    }

    @Test fun closingThePhraseMidwayLeavesFreePlay() {
        startPhrase()
        screen.tapPad(litPads().single())
        screen.await("the press did not count") { phrase().played == 1 }
        screen.click(By.res("phrase_close"))
        screen.await("the phrase stayed") { phrase().stage == FirstPhrase.Stage.OFF }
        assertPracticeIsOff()
        assertTrue("closing left the pack", screen.resumed() is PlayActivity)
    }

    @Test fun theDimmedGuideNeverTrapsThePlayScreen() {
        startPhrase()
        screen.node(By.res("guide_bubble"))
        // The menu under the scrim opens as always, and the guide is not drawn behind it.
        screen.clickDescription(R.string.menu)
        screen.await("the menu did not open") { screen.onMain { screen.vm().isOptionWindowVisible } }
        screen.await("the guide stayed behind the menu") { !screen.has(By.res("guide_bubble")) }
        screen.device.pressBack()
        screen.node(By.res("guide_bubble"))
        // A press on another pad reaches it and leaves the guide where it was.
        val lit = litPads().single()
        val bubble = screen.node(By.res("guide_bubble")).visibleBounds
        val other = screen.padBounds().indices.first { it != lit && !Rect.intersects(screen.padBounds()[it], bubble) }
        screen.tapPad(other)
        assertEquals(0, phrase().played)
        assertTrue(phrase().playing)
        screen.click(By.res("guide_close"))
        screen.await("the phrase stayed") { phrase().stage == FirstPhrase.Stage.OFF }
        assertPracticeIsOff()
        assertFalse(screen.has(By.res("guide_bubble")))
    }

    @Test fun backEndsThePhraseAndStaysOnThePads() {
        startPhrase()
        screen.node(By.res("guide_bubble"))
        screen.device.pressBack()
        screen.await("the phrase stayed") { phrase().stage == FirstPhrase.Stage.OFF }
        assertPracticeIsOff()
        assertFalse(screen.onMain { screen.vm().isOptionWindowVisible })
        assertTrue(screen.resumed() is PlayActivity)
    }

    @Test fun aScreenReaderMeetsTheSentenceAndItsCloseButtonFirst() {
        // Compose links its items in reading order only while a screen reader runs.
        ScreenReader.with(screen.device) {
            startPhrase()
            screen.node(By.res("guide_bubble"))
            val wanted = listOf(screen.text(R.string.first_play_phrase_hint), screen.text(R.string.first_play_coach_close))
            var stops = emptyList<ScreenReaderOrder.Stop>()
            val inOrder = screen.within(10000) {
                stops = ScreenReaderOrder.read(automation = ScreenReader.automation())
                stops.map { it.name }.take(2) == wanted
            }
            println("first_song reading order: $stops")
            assertTrue("the guide is not read first: $stops", inOrder)
            assertTrue("the close button is not offered as one: $stops", stops[1].actionable)
            screen.close()
        }
    }

    /** Bubble, progress and end card are whole, and nothing covers the pad to press, also with large text. */
    @Test fun theGuideNeverCoversThePadToPress() {
        val oldLanguage = AppLanguage.get()
        val oldScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        try {
            for ((name, size, density) in SIZES) for ((language, scale) in listOf("ko" to "1.0", "ko" to "2.0", "de" to "2.0")) {
                screen.close()
                AppLanguage.set(language)
                screen.device.executeShellCommand("settings put system font_scale $scale")
                DisplaySettings.withPhoneDisplay(screen.device, size, density) {
                    val case = "$name-$language-$scale"
                    newPlayer()
                    startPhrase()
                    screen.node(By.res("guide_bubble"))
                    screen.capture("first-song-$case-phrase")
                    val lit = screen.padBounds()[litPads().single()]
                    assertWhole(case, "guide_bubble", "guide_close")
                    assertFalse("$case: the bubble covers the pad", Rect.intersects(lit, screen.node(By.res("guide_bubble")).visibleBounds))
                    screen.tapPad(litPads().single())
                    screen.await("$case: the first press did not count") { phrase().played == 1 }
                    assertWhole(case, "first_phrase", "phrase_close")
                    screen.capture("first-song-$case-progress")
                    val progress = screen.node(By.res("first_phrase")).visibleBounds
                    assertTrue("$case: the progress $progress covers a pad", screen.padBounds().none { Rect.intersects(it, progress) })
                    playPhrase()
                    screen.node(By.res("phrase_done"))
                    SystemClock.sleep(400)
                    screen.capture("first-song-$case-done")
                    assertWhole(case, "phrase_done", "phrase_practice", "phrase_keep", "phrase_more")
                    screen.close()
                }
            }
        } finally {
            screen.device.executeShellCommand(if (oldScale == "null") "settings delete system font_scale" else "settings put system font_scale $oldScale")
            AppLanguage.set(oldLanguage)
        }
    }

    /** [buttons] are inside [panel] and at least 48 dp on both sides. */
    private fun assertWhole(case: String, panel: String, vararg buttons: String) {
        val area = screen.node(By.res(panel)).visibleBounds
        val density = screen.onMain { screen.resumed().resources.displayMetrics.density }
        for (button in buttons) {
            val bounds = screen.node(By.res(button)).visibleBounds
            assertTrue("$case: $button is cut to $bounds in $area",
                minOf(bounds.width(), bounds.height()) >= 48 * density - 1 && area.contains(bounds))
        }
    }

    private companion object {
        const val PRESSES = 12
        val SIZES = listOf(
            Triple("914x411", 1080 to 2400, 420), Triple("640x360", 720 to 1280, 320), Triple("1280x800", 1600 to 2560, 320),
        )
    }
}
