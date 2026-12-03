package com.kimjisub.launchpad.viewmodel

import android.os.SystemClock
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.audio.AudioFileFacts
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import com.kimjisub.launchpad.viewmodel.FirstPlayTip.Pad
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * The first-pad tip on a real view model and sound runner: what the person's presses, auto play
 * and chain changes do to it. Only the output engine and the clock are controlled.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayActivityViewModelFirstPlayTipTest {
	@get:Rule val tmp = TemporaryFolder()
	private val main = FakeMainDispatcher()
	private val clock = AtomicLong(1000)
	private lateinit var vm: PlayActivityViewModel
	private val engine = CountingEngine()

	private class CountingEngine : SoundRunner.Engine {
		var plays = 0
		override fun inspect(file: File) = AudioInspection.Readable(AudioFileFacts(44_100, 1, 1))
		override fun start() = true
		override fun stop() = Unit
		override fun decode(file: File, interrupted: () -> Boolean) = OboeAudioEngine.DecodedAudio(shortArrayOf(1), 1, 1, 44100)
		override fun load(decoded: OboeAudioEngine.DecodedAudio) = 1
		override fun unloadSound(soundId: Int) = Unit
		override fun unloadAll() = Unit
		override fun play(soundId: Int, volumeL: Float, volumeR: Float, loop: Int) = ++plays
		override fun stopVoice(stopKey: Int) = Unit
		override fun stopAllVoices() = Unit
	}

	private class MemoryStore : FirstPlayGuide.Store {
		override var install: String? = null
		override var ended = true
		override var storeTipShown = false
		override var playTipShown = false
		override var directPressRequestedSound = false
	}

	private lateinit var guide: FirstPlayGuide

	/** A pack whose chain 1 has a sound on pad (4, 0) (row 5, column 1) and chain 2 on (1, 6); its other pads are silent. */
	private fun open(newInstall: Boolean = true) {
		guide = FirstPlayGuide(MemoryStore()).apply {
			recordLaunch { !newInstall }
			settle(0)
		}
		Dispatchers.setMain(main)
		mockkStatic(SystemClock::class)
		every { SystemClock.elapsedRealtime() } answers { clock.get() }
		val folder = tmp.newFolder()
		File(folder, "info").writeText("title=Tip\nproducerName=Test\nbuttonX=8\nbuttonY=8\nchain=3\nsquareButton=true\n")
		File(folder, "sounds").mkdir()
		File(folder, "sounds/a.wav").writeText("")
		File(folder, "keySound").writeText("1 5 1 a.wav\n2 2 7 a.wav\n")
		// Step practice skips delays, so it needs an unplayed pad to remain selected.
		File(folder, "autoPlay").writeText("delay 60000\non 5 1\noff 5 1\n")
		vm = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), UsageAnalytics { _, _ -> }, engine, firstPlayGuide = guide)
		vm.unipack = UniPackFolder(folder).load().loadDetail()
		vm.initState()
		vm.setupCheckBoxListeners()
		vm.initPlayback()
		vm.showScreenForLoading()
		val deadline = System.nanoTime() + 5_000_000_000L
		while ((vm.soundLoadingActive || vm.unipack.soundGet(0, 4, 0)?.id != 1) && System.nanoTime() < deadline) {
			main.runAll()
			Thread.sleep(5)
		}
		main.runAll()
		assertEquals(1, vm.unipack.soundGet(0, 4, 0)?.id)
		vm.screenVisible = true
	}

	@After fun tearDown() {
		clearPlayViewModel(if (::vm.isInitialized) vm else null, drain = { main.runAll() }) {
			main.runAll()
			unmockkStatic(SystemClock::class)
			Dispatchers.resetMain()
		}
	}

	private fun press(x: Int, y: Int) {
		vm.padTouch(x, y, true)
		vm.padTouch(x, y, false)
		main.runAll()
	}

	@Test fun aNewInstallSeesTheTipOutliningTheChainsReadyPadOnceThePackIsLoaded() {
		open()
		assertTrue(vm.firstPlayTip.visible)
		assertEquals(Pad(4, 0), vm.firstPlayTip.target)
		assertEquals("The tip plays nothing to find the pad", 0, engine.plays)
	}

	@Test fun anExistingUserSeesNoTip() {
		open(newInstall = false)
		assertFalse(vm.firstPlayTip.visible)
	}

	@Test fun pressingASilentPadKeepsTheTipOutlineAndGuide() {
		open()
		press(0, 0)
		assertTrue(vm.firstPlayTip.visible)
		assertEquals(Pad(4, 0), vm.firstPlayTip.target)
		assertTrue(guide.running)
		assertFalse(guide.directPressCounted)
	}

	@Test fun aDirectPressThatRequestsTheSoundFoldsTheTipAndIsCounted() {
		open()
		press(4, 0)
		assertEquals(1, engine.plays)
		assertFalse(vm.firstPlayTip.visible)
		assertFalse(guide.running)
		assertTrue(guide.directPressCounted)
	}

	@Test fun aControllerPressThatRequestsTheSoundCountsLikeAScreenPress() {
		open()
		vm.controllerPadTouch(4, 0, true)
		vm.controllerPadTouch(4, 0, false)
		main.runAll()
		assertFalse(vm.firstPlayTip.visible)
		assertTrue(guide.directPressCounted)
	}

	@Test fun autoPlaysOwnPressDoesNotCount() {
		open()
		vm.autoPlayPadTouch(4, 0, true, clock.get())
		vm.autoPlayPadTouch(4, 0, false, clock.get())
		main.runAll()
		assertTrue(vm.firstPlayTip.visible)
		assertFalse(guide.directPressCounted)
	}

	@Test fun turningOnAutoPlayFoldsTheTipAndEndsTheGuideWithoutCounting() {
		open()
		vm.switchPlayMode(PlayMode.AutoPlay)
		main.runAll()
		assertFalse(vm.firstPlayTip.visible)
		assertFalse(guide.running)
		assertFalse(guide.directPressCounted)
	}

	@Test fun thePracticeModesKeepTheTipAndADirectPressThereStillCounts() {
		open()
		var stepGuideShown = false
		vm.uiCallback = mockk<PlayActivityViewModel.UiCallback>(relaxed = true).also { ui ->
			every { ui.startGuideAnimation(4, 0, 0L) } answers { stepGuideShown = true }
		}
		for (mode in listOf(PlayMode.StepPractice, PlayMode.GuidePlay)) {
			vm.switchPlayMode(mode)
			if (mode == PlayMode.StepPractice) {
				// Observe the worker's scan before asserting; a single queue drain can precede it.
				val deadline = System.nanoTime() + 5_000_000_000L
				while (!stepGuideShown && System.nanoTime() < deadline) {
					main.runAll()
					Thread.sleep(1)
				}
				assertTrue("Step practice must have a pending pad before checking the tip; mode=${vm.playMode}", stepGuideShown)
			}
			main.runAll()
			assertEquals(mode, vm.playMode)
			assertTrue("$mode is practice, not auto play", vm.firstPlayTip.visible)
			assertTrue(guide.running)
		}
		press(4, 0)
		assertFalse(vm.firstPlayTip.visible)
		assertTrue(guide.directPressCounted)
	}

	@Test fun switchingFromPracticeToAutoPlayEndsTheGuide() {
		open()
		vm.switchPlayMode(PlayMode.StepPractice)
		vm.switchPlayMode(PlayMode.AutoPlay)
		main.runAll()
		assertFalse(vm.firstPlayTip.visible)
		assertFalse(guide.running)
		assertFalse(guide.directPressCounted)
	}

	@Test fun changingTheChainPicksTheNewChainsReadyPadOrNone() {
		open()
		vm.selectChain(1)
		main.runAll()
		assertEquals(Pad(1, 6), vm.firstPlayTip.target)
		vm.selectChain(2)
		main.runAll()
		assertTrue(vm.firstPlayTip.visible)
		assertNull("A chain without a loaded sound gets the general wording", vm.firstPlayTip.target)
		assertEquals("Following the person's chain, the tip never changes it", 2, vm.chain.value)
	}
}
