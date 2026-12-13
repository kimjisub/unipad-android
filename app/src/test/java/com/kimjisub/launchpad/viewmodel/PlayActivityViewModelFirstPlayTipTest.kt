package com.kimjisub.launchpad.viewmodel

import android.os.SystemClock
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.audio.AudioFileFacts
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.challenge.ListedSection
import com.kimjisub.launchpad.unipack.challenge.SectionCatalog
import com.kimjisub.launchpad.unipack.challenge.SectionFingerprint
import com.kimjisub.launchpad.unipack.challenge.SectionInspector
import com.kimjisub.launchpad.unipack.struct.AutoPlay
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

	/**
	 * A pack whose chain 1 has a sound on pad (4, 0) (row 5, column 1) and chain 2 on (1, 6); its other
	 * pads are silent. With [listedSection] its auto play's one press is offered as a section challenge.
	 * [moreSounds] adds keySound lines and [lights] keyLED files (name to text).
	 */
	private fun open(
		newInstall: Boolean = true,
		listedSection: Boolean = false,
		moreSounds: String = "",
		lights: Map<String, String> = emptyMap(),
	) {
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
		File(folder, "keySound").writeText("1 5 1 a.wav\n2 2 7 a.wav\n$moreSounds")
		if (lights.isNotEmpty()) {
			val keyLed = File(folder, "keyLED").apply { mkdir() }
			for ((name, text) in lights) File(keyLed, name).writeText(text)
		}
		// Keep a pending pad and an unread trailing delay while switching practice modes.
		File(folder, "autoPlay").writeText("delay 60000\non 5 1\noff 5 1\ndelay 60000\n")
		val sections = SectionCatalog(if (listedSection) listOf(listing(folder)) else emptyList())
		vm = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), UsageAnalytics { _, _ -> }, engine,
			firstPlayGuide = guide, sections = sections)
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

	private fun listing(folder: File): ListedSection {
		val pack = UniPackFolder(folder).load().loadDetail()
		val press = pack.autoPlayTable!!.elements.indexOfFirst { it is AutoPlay.Element.On }
		val section = (SectionInspector.inspect(pack, press, press) as SectionInspector.Result.Accepted).section
		return ListedSection(1, section.chain, section.start, section.end, section.targets.size,
			SectionFingerprint(SectionFingerprint.layout(pack, section), SectionFingerprint.sounds(pack, section)))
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
		var timedGuideShown = false
		vm.uiCallback = mockk<PlayActivityViewModel.UiCallback>(relaxed = true).also { ui ->
			every { ui.startGuideAnimation(4, 0, any()) } answers {
				if (thirdArg<Long>() == 0L) stepGuideShown = true else timedGuideShown = true
			}
		}
		for (mode in listOf(PlayMode.StepPractice, PlayMode.GuidePlay)) {
			vm.switchPlayMode(mode)
			if (mode == PlayMode.GuidePlay) {
				// Leaving step practice before any pad was played keeps the song at 0 ms, and the pad is due
				// at 60 s. Move the frozen clock into the guide's 800 ms lookahead, short of the pad's time and
				// of the trailing delay, so the timed hint is shown and the worker keeps waiting.
				clock.addAndGet(59_500)
			}
			// Observe each guide from the worker, including its first timed pass after the switch.
			val deadline = System.nanoTime() + 5_000_000_000L
			while (!(if (mode == PlayMode.StepPractice) stepGuideShown else timedGuideShown) && System.nanoTime() < deadline) {
				main.runAll()
				Thread.sleep(1)
			}
			assertTrue("The worker must show the $mode guide before checking the tip; mode=${vm.playMode}",
				if (mode == PlayMode.StepPractice) stepGuideShown else timedGuideShown)
			assertTrue("The practice worker must remain active in $mode", vm.autoPlayRunner?.active == true)
			if (mode == PlayMode.StepPractice) {
				assertTrue("A trailing delay must remain unread during the step-to-timed switch",
					vm.autoPlayRunner!!.progress < vm.unipack.autoPlayTable!!.elements.size)
			}
			main.runAll()
			assertEquals(mode, vm.playMode)
			assertTrue("$mode is practice, not auto play", vm.firstPlayTip.visible)
			assertFalse("$mode lights its own next pad, so the tip waits", vm.firstPlayTipOnScreen)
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

	private val light = "o 3 4 a 5\nd 100\nf 3 4\n"

	@Test fun theOutlineGoesToAReadyPadThatLightsBeforeANearerSilentOne() {
		open(
			moreSounds = "1 3 4 a.wav\n1 3 4 a.wav\n",
			lights = mapOf("1 3 4 1 a" to light, "1 3 4 1 b" to light),
		)
		assertTrue(vm.firstPlayTip.visible)
		assertEquals("Row 3 column 4 lights; row 5 column 1 is nearer but silent to the eye", Pad(2, 3), vm.firstPlayTip.target)
		assertEquals("Looking for a light turns no light queue", 0, vm.unipack.ledGet(0, 2, 3)?.num)
		assertEquals("Looking for a light turns no sound queue", 0, vm.unipack.soundGet(0, 2, 3)?.num)
		assertEquals(0, engine.plays)
		press(2, 3)
		assertEquals(1, engine.plays)
		assertFalse(vm.firstPlayTip.visible)
		assertTrue(guide.directPressCounted)
	}

	@Test fun aLightOnASilentPadOrALightThatTurnsNothingOnKeepsTheNearestSoundPad() {
		open(
			moreSounds = "1 3 4 a.wav\n",
			lights = mapOf("1 1 1" to light, "1 3 4" to "d 100\n"),
		)
		assertEquals(Pad(4, 0), vm.firstPlayTip.target)
	}

	@Test fun aLightThatShowsNothingOnTheGridDoesNotCountButOneOnAnotherPadDoes() {
		open(
			moreSounds = "1 3 1 a.wav\n1 3 2 a.wav\n1 3 3 a.wav\n1 3 4 a.wav\n1 6 8 a.wav\n",
			lights = mapOf(
				"1 3 1" to "o * 1 a 5\no l a 5\nd 100\nf * 1\nf l\n",
				"1 3 2" to "o 3 2 000000\nd 100\nf 3 2\n",
				"1 3 3" to "o 3 3 a 0\nd 100\nf 3 3\n",
				"1 3 4" to "o 9 4 a 5\nd 100\nf 9 4\n",
				"1 6 8" to "o 1 1 a 5\nd 100\nf 1 1\n",
			),
		)
		assertEquals(
			"Round button and logo, black, transparent and off-grid lights show no pad; row 6 column 8 lights row 1 column 1",
			Pad(5, 7), vm.firstPlayTip.target,
		)
	}

	@Test fun lightsOnlyOnSomeChainsCountOnTheirOwnChainAndFollowAChainChange() {
		open(
			moreSounds = "1 3 4 a.wav\n2 6 2 a.wav\n",
			lights = mapOf("2 3 4" to light, "2 2 7" to light),
		)
		assertEquals("Chain 1 has no light of its own: the nearest sound pad", Pad(4, 0), vm.firstPlayTip.target)
		vm.selectChain(1)
		main.runAll()
		assertEquals("Chain 2's lit pad before its nearer silent one", Pad(1, 6), vm.firstPlayTip.target)
		vm.selectChain(2)
		main.runAll()
		assertNull(vm.firstPlayTip.target)
		vm.selectChain(0)
		main.runAll()
		assertEquals(Pad(4, 0), vm.firstPlayTip.target)
	}

	@Test fun theTipIsOnTheScreenAndCountedAsShownInFreePlay() {
		open()
		assertTrue(vm.firstPlayTipOnScreen)
		vm.firstPlayTipTextDrawn()
		assertFalse(guide.playTipDue)
	}

	@Test fun anExistingUsersTipIsNeverOnTheScreen() {
		open(newInstall = false)
		assertFalse(vm.firstPlayTipOnScreen)
		for (mode in listOf(PlayMode.StepPractice, PlayMode.None)) {
			vm.switchPlayMode(mode)
			main.runAll()
			assertFalse(vm.firstPlayTipOnScreen)
		}
	}

	@Test fun stepPracticeHidesTheTipWithoutCountingItAndTurningItOffBringsItBack() = practiceHidesTheTip(PlayMode.StepPractice)

	@Test fun guidePlayHidesTheTipWithoutCountingItAndTurningItOffBringsItBack() = practiceHidesTheTip(PlayMode.GuidePlay)

	private fun practiceHidesTheTip(mode: PlayMode) {
		open()
		vm.switchPlayMode(mode)
		main.runAll()
		assertEquals(mode, vm.playMode)
		assertTrue(vm.firstPlayTip.visible)
		assertFalse("$mode hides the words and the outline", vm.firstPlayTipOnScreen)
		// A layout pass reporting the words while hidden must not use up the tip.
		vm.firstPlayTipTextDrawn()
		assertTrue("$mode must not count the tip as shown", guide.playTipDue)
		assertTrue(guide.running)

		vm.switchPlayMode(PlayMode.None)
		main.runAll()
		assertTrue("Turning $mode off shows the tip again", vm.firstPlayTipOnScreen)
		assertEquals(Pad(4, 0), vm.firstPlayTip.target)
		vm.firstPlayTipTextDrawn()
		assertFalse("Drawn in free play, it is counted as shown", guide.playTipDue)
	}

	@Test fun aTipShownBeforePracticeStaysCountedAndComesBackAfterIt() {
		open()
		vm.firstPlayTipTextDrawn()
		vm.switchPlayMode(PlayMode.StepPractice)
		main.runAll()
		assertFalse(vm.firstPlayTipOnScreen)
		vm.switchPlayMode(PlayMode.None)
		main.runAll()
		assertTrue("Still owed on this screen until the first press", vm.firstPlayTipOnScreen)
		assertFalse(guide.playTipDue)
	}

	@Test fun theSectionChallengeStillHidesTheTipWithoutCountingIt() {
		open(listedSection = true)
		assertTrue(vm.firstPlayTipOnScreen)
		val deadline = System.nanoTime() + 5_000_000_000L
		while (vm.challenge.offered == null && System.nanoTime() < deadline) {
			main.runAll()
			Thread.sleep(5)
		}
		vm.challenge.open()
		main.runAll()
		assertTrue(vm.challenge.active)
		assertFalse(vm.firstPlayTipOnScreen)
		vm.firstPlayTipTextDrawn()
		assertTrue(guide.playTipDue)
		assertTrue(vm.firstPlayTip.visible)
	}
}
