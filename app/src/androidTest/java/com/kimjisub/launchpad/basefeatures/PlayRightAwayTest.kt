package com.kimjisub.launchpad.basefeatures

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.ActivityReadiness
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceFirstPlayGuideStore
import com.kimjisub.launchpad.viewmodel.FirstPhrase
import com.kimjisub.launchpad.viewmodel.FirstPlayPack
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
 * "Play now" from an empty library to free play, with real touches on the real screens; only the
 * store's catalogue and its file are supplied by the test.
 */
@RunWith(AndroidJUnit4::class)
class PlayRightAwayTest {
    private val screen = FeatureScreen()
    private val guidePrefs = screen.context.getSharedPreferences("first_play_guide", 0)
    private val savedGuide = guidePrefs.all.toMap()
    private val guide = FirstPlayGuide(PreferenceFirstPlayGuideStore(screen.context))
    private lateinit var network: FakeNetwork

    @Before fun newInstallWithAnEmptyLibrary() {
        ActivityReadiness.wakeForTest(screen.device)
        screen.assertDedicatedWorkspace()
        screen.cleanPacks()
        screen.install()
        network = FakeNetwork(screen.zip()).apply { catalog.code = FirstPlayPack.code }
        screen.cleanPacks()
        loadKoinModules(network.module)
        assertTrue(guidePrefs.edit().clear().putString("install", FirstPlayGuide.INSTALL_NEW).putBoolean("ended", false).commit())
    }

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

    private val playNow = By.res("empty_play_now")

    private fun phrase() = screen.onMain { screen.vm().firstPhrase }

    private fun litPads(): List<Int> = screen.onMain {
        val vm = screen.vm()
        (0 until 64).filter { vm.channelManager.get(it / 8, it % 8)?.channel == Channel.GUIDE }
    }

    private fun startPhrase() {
        screen.click(playNow)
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

    @Test fun onePressReceivesThePackAndPlaysAPhraseThenFreePlay() {
        network.downloadRelease = CountDownLatch(1)
        screen.launch(MainActivity::class.java)
        screen.click(playNow)
        assertTrue(network.downloadStarted.await(10, TimeUnit.SECONDS))
        screen.node(By.res("empty_progress"))
        screen.capture("play-now-receiving")
        network.downloadRelease!!.countDown()
        screen.awaitActivity(PlayActivity::class.java)
        assertEquals(File(screen.workspace, FirstPlayPack.code).path, screen.onMain { screen.vm().unipack.getPathString() })
        screen.await("the phrase did not start by itself") { phrase().playing && litPads().size == 1 }
        screen.node(By.text(screen.text(R.string.first_play_phrase_hint)))
        screen.capture("play-now-phrase")
        assertEquals(FirstPlayPack.phrasePresses, playPhrase())
        screen.node(By.text(screen.text(R.string.first_play_phrase_done)))
        assertPracticeIsOff()
        screen.capture("play-now-done")
        screen.click(By.res("phrase_keep"))
        screen.await("the finished phrase stayed") { !screen.has(By.res("first_phrase")) }
        screen.tapPad(0)
        assertPracticeIsOff()
        assertEquals(listOf("https://fixture.invalid/store.zip"), network.requests.toList())
    }

    @Test fun anotherSongOpensTheStoreWithoutItsTip() {
        screen.launch(MainActivity::class.java)
        startPhrase()
        playPhrase()
        screen.click(By.res("phrase_more"))
        screen.awaitActivity(MainActivity::class.java)
        screen.node(By.res("main_store"))
        assertFalse(screen.has(By.res("store_guide")))
    }

    @Test fun closingThePhraseMidwayLeavesFreePlay() {
        screen.launch(MainActivity::class.java)
        startPhrase()
        screen.tapPad(litPads().single())
        screen.await("the press did not count") { phrase().played == 1 }
        screen.click(By.res("phrase_close"))
        screen.await("the phrase stayed") { phrase().stage == FirstPhrase.Stage.OFF }
        assertPracticeIsOff()
        assertTrue("closing left the pack", screen.resumed() is PlayActivity)
    }

    @Test fun cancellingReturnsToTheButtonAndInstallsNothing() {
        network.downloadRelease = CountDownLatch(1)
        screen.launch(MainActivity::class.java)
        screen.click(playNow)
        assertTrue(network.downloadStarted.await(10, TimeUnit.SECONDS))
        screen.click(By.res("empty_cancel"))
        screen.node(playNow)
        network.downloadRelease!!.countDown()
        assertFalse("a cancelled pack opened", screen.within(3000) { screen.resumed() is PlayActivity })
        assertFalse("a cancelled pack stayed", File(screen.workspace, FirstPlayPack.code).exists())
        startPhrase()
    }

    @Test fun leavingWhileItIsReceivedNeverOpensThePlayScreen() {
        network.downloadRelease = CountDownLatch(1)
        screen.launch(MainActivity::class.java)
        screen.click(playNow)
        assertTrue(network.downloadStarted.await(10, TimeUnit.SECONDS))
        val main = screen.resumed()
        screen.goHome { screen.onMain { !main.hasWindowFocus() } }
        network.downloadRelease!!.countDown()
        screen.await("the pack was not installed in the background") { File(screen.workspace, "${FirstPlayPack.code}/info").isFile }
        screen.bringToFront(main)
        screen.node(By.res("main_pack_${FirstPlayPack.code}"))
        assertFalse("the play screen opened on return", screen.within(2000) { screen.resumed() is PlayActivity })
    }

    @Test fun aFailureIsToldInPlaceAndCanBeTriedAgain() {
        network.invalidDownload = true
        screen.launch(MainActivity::class.java)
        screen.click(playNow)
        screen.node(By.text(screen.text(R.string.empty_failed)))
        screen.capture("play-now-failed")
        network.invalidDownload = false
        startPhrase()
    }

    /** The panel stays beside the pads and whole, also on a small phone with large text. */
    @Test fun thePanelNeverCoversThePads() {
        val oldLanguage = AppLanguage.get()
        val oldScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        try {
            for ((name, size, density) in listOf(Triple("914x411", 1080 to 2400, 420), Triple("640x360", 720 to 1280, 320))) {
                for ((language, scale) in listOf("ko" to "1.0", "ko" to "2.0", "de" to "2.0")) {
                    screen.close()
                    AppLanguage.set(language)
                    screen.device.executeShellCommand("settings put system font_scale $scale")
                    DisplaySettings.withPhoneDisplay(screen.device, size, density) {
                        screen.launch(MainActivity::class.java)
                        startPhrase()
                        assertClearOfPads("$name-$language-$scale-phrase", "phrase_dots", "phrase_close")
                        playPhrase()
                        assertClearOfPads("$name-$language-$scale-done", "phrase_keep", "phrase_more", "phrase_close")
                        screen.close()
                    }
                }
            }
        } finally {
            screen.device.executeShellCommand(if (oldScale == "null") "settings delete system font_scale" else "settings put system font_scale $oldScale")
            AppLanguage.set(oldLanguage)
        }
    }

    private fun assertClearOfPads(case: String, vararg parts: String) {
        val panel = screen.node(By.res("first_phrase")).visibleBounds
        val whole = parts.map { screen.node(By.res(it)).visibleBounds }
        screen.capture("play-now-$case")
        val pads = screen.padBounds()
        assertTrue("$case: the panel $panel covers a pad", pads.none { android.graphics.Rect.intersects(it, panel) })
        val density = screen.onMain { screen.resumed().resources.displayMetrics.density }
        parts.zip(whole).filter { it.first != "phrase_dots" }.forEach { (part, bounds) ->
            assertTrue("$case: $part is cut to $bounds", bounds.height() >= 48 * density - 1 && panel.contains(bounds))
        }
    }
}
