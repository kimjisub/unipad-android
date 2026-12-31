package com.kimjisub.launchpad.viewmodel

import android.media.AudioManager
import android.os.SystemClock
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.audio.AudioFileFacts
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.manager.FeatureStep
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import com.kimjisub.launchpad.viewmodel.FeatureTour.Point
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** The first phrase on a real view model, step practice and sound runner; only the output engine and the clock are controlled. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayActivityViewModelFirstPhraseTest {
	@get:Rule val tmp = TemporaryFolder()
	private val main = FakeMainDispatcher()
	private val clock = AtomicLong(1000)
	private lateinit var vm: PlayActivityViewModel
	private lateinit var guide: FirstPlayGuide

	private class Engine : SoundRunner.Engine {
		override fun inspect(file: File) = AudioInspection.Readable(AudioFileFacts(44_100, 1, 1))
		override fun start() = true
		override fun stop() = Unit
		override fun decode(file: File, interrupted: () -> Boolean) = OboeAudioEngine.DecodedAudio(shortArrayOf(1), 1, 1, 44100)
		override fun load(decoded: OboeAudioEngine.DecodedAudio) = 1
		override fun unloadSound(soundId: Int) = Unit
		override fun unloadAll() = Unit
		override fun play(soundId: Int, volumeL: Float, volumeR: Float, loop: Int) = 1
		override fun stopVoice(stopKey: Int) = Unit
		override fun stopAllVoices() = Unit
	}

	private class MemoryStore : FirstPlayGuide.Store {
		override var install: String? = FirstPlayGuide.INSTALL_NEW
		override var ended = false
		override var playTipShown = false
		override var directPressRequestedSound = false
		override var tour: String? = null
	}

	/** A pack whose auto play presses [pads] (row, column from 1), [together] at a time, 200 ms apart. */
	private fun open(pads: List<Pair<Int, Int>>, newPlayer: Boolean = true, visible: Boolean = true, together: Int = 1) {
		guide = FirstPlayGuide(MemoryStore()).apply { if (!newPlayer) end() }
		Dispatchers.setMain(main)
		mockkStatic(SystemClock::class)
		every { SystemClock.elapsedRealtime() } answers { clock.get() }
		val folder = tmp.newFolder()
		File(folder, "info").writeText("title=Phrase\nproducerName=Test\nbuttonX=8\nbuttonY=8\nchain=1\nsquareButton=true\n")
		File(folder, "sounds").mkdir()
		File(folder, "sounds/a.wav").writeText("")
		File(folder, "keySound").writeText((listOf(8 to 8) + pads).distinct().joinToString("") { (x, y) -> "1 $x $y a.wav\n" })
		if (pads.isNotEmpty()) File(folder, "autoPlay").writeText(
			pads.chunked(together).joinToString("") { group -> "delay 200\n" + group.joinToString("") { (x, y) -> "on $x $y\noff $x $y\n" } },
		)
		vm = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), UsageAnalytics { _, _ -> }, Engine(), firstPlayGuide = guide)
		vm.unipack = UniPackFolder(folder).load().loadDetail()
		vm.initState()
		vm.setupCheckBoxVisibility()
		vm.setupCheckBoxListeners()
		vm.screenVisible = visible
		vm.initPlayback()
		// A hidden screen keeps the output closed, and the sounds wait for it.
		if (visible) until("the sounds never settled") { !vm.soundLoadingActive && vm.unipack.soundGet(0, 7, 7)?.id == 1 }
	}

	@After fun tearDown() {
		clearPlayViewModel(if (::vm.isInitialized) vm else null, drain = { main.runAll() }) {
			main.runAll()
			unmockkStatic(SystemClock::class)
			Dispatchers.resetMain()
		}
	}

	private fun until(message: String, check: () -> Boolean) {
		val deadline = System.nanoTime() + 5_000_000_000L
		main.runAll()
		while (!check() && System.nanoTime() < deadline) {
			Thread.sleep(1)
			main.runAll()
		}
		assertTrue(message, check())
	}

	private fun lit(): Set<Pair<Int, Int>> = (0 until 8).flatMap { x -> (0 until 8).map { y -> x to y } }
		.filter { (x, y) -> vm.channelManager.get(x, y)?.channel == Channel.GUIDE }.toSet()

	private fun press(pad: Pair<Int, Int>) {
		vm.padTouch(pad.first - 1, pad.second - 1, true)
		vm.padTouch(pad.first - 1, pad.second - 1, false)
		main.runAll()
	}

	private fun awaitLit(pad: Pair<Int, Int>) =
		until("pad $pad is not the only one lit: ${lit()}") { 
			lit() == setOf(pad.first - 1 to pad.second - 1) && vm.firstPhrase.next == listOf(FirstPlayTip.Pad(pad.first - 1, pad.second - 1))
		}

	private val song = (1..14).map { (it - 1) % 7 + 1 to 1 }

	private fun assertFreePlay() {
		main.runAll()
		until("the practice run did not end") { !vm.autoPlayRunning }
		assertEquals(PlayMode.None, vm.playMode)
		assertEquals("A guide light stayed on", emptySet<Pair<Int, Int>>(), lit())
		assertEquals("The guide still points at a pad", emptyList<FirstPlayTip.Pad>(), vm.firstPhrase.next)
		assertFalse(vm.autoPlayControlVisible)
		assertFalse(vm.scbAutoPlay.checked)
		assertFalse("The first-pad tip must not follow the phrase", vm.firstPlayTip.visible)
		assertFalse(guide.running)
	}

	@Test fun itStartsByItselfOnceTheSoundsAreReadyAndEndsAfterThePhrase() {
		open(song)
		assertTrue(vm.firstPhrase.playing)
		assertEquals(PlayMode.StepPractice, vm.playMode)
		assertEquals(12, vm.firstPhrase.total)
		repeat(12) { step ->
			awaitLit(song[step])
			assertEquals(step, vm.firstPhrase.played)
			press(song[step])
		}
		until("the phrase did not end") { vm.firstPhrase.stage == FirstPhrase.Stage.DONE }
		assertFreePlay()
		assertTrue(guide.directPressCounted)
		vm.skipTourAfterPhrase()
		assertFalse(vm.firstPhrase.onScreen)
		assertEquals(null, vm.tourPoint)
		assertEquals("The main screen's part is left", FeatureStep.LIBRARY, guide.tour)
	}

	private fun finishPhrase(presses: Int = 12) {
		song.take(presses).forEach { awaitLit(it); press(it) }
		until("the phrase did not end") { vm.firstPhrase.stage == FirstPhrase.Stage.DONE }
	}

	@Test fun theTourTurnsPracticeOnFromTheMenuAndOffAgain() {
		open(song)
		finishPhrase()
		assertEquals("The card stands over the tour", null, vm.tourPoint)
		vm.startTourAfterPhrase()
		assertEquals(Point.OPEN_FOR_PRACTICE, vm.tourPoint)
		vm.toggleOptionWindow(true)
		assertEquals(Point.CHOOSE_PRACTICE, vm.tourPoint)
		vm.switchPlayMode(PlayMode.StepPractice)
		vm.toggleOptionWindow(false)
		repeat(FeatureTour.PRACTICE_PRESSES) { step ->
			awaitLit(song[step])
			assertEquals(Point.PRESS, vm.tourPoint)
			press(song[step])
		}
		until("the way to turn it off did not follow") { vm.tourPoint == Point.OPEN_TO_STOP }
		assertFalse("The finished phrase came back", vm.firstPhrase.onScreen)
		vm.toggleOptionWindow(true)
		assertEquals(Point.STOP_PRACTICE, vm.tourPoint)
		vm.switchPlayMode(PlayMode.StepPractice)
		assertFreePlay()
		assertEquals(Point.FEATURE, vm.tourPoint)
		val before = listOf(vm.scbFeedbackLight, vm.scbLed, vm.scbHideUI, vm.scbTraceLog, vm.scbRecord).map { it.checked }
		repeat(vm.tour.position.second) { assertEquals(it + 1, vm.tour.position.first); vm.nextTourStep() }
		assertEquals("Reading about them switched something", before,
			listOf(vm.scbFeedbackLight, vm.scbLed, vm.scbHideUI, vm.scbTraceLog, vm.scbRecord).map { it.checked })
		assertFalse(vm.isOptionWindowVisible)
		assertEquals(null, vm.tourPoint)
		assertEquals(FeatureStep.LIBRARY, guide.tour)
	}

	@Test fun theMenuOpenedOverTheFinishedPhraseLeadsToPractice() {
		open(song)
		finishPhrase()
		vm.toggleOptionWindow(true)
		assertFalse(vm.firstPhrase.onScreen)
		assertEquals(Point.CHOOSE_PRACTICE, vm.tourPoint)
	}

	@Test fun aSongThatEndsWhilePractisingGoesOnToTheOtherEntries() {
		open(song.take(4))
		finishPhrase(presses = 4)
		vm.startTourAfterPhrase()
		vm.switchPlayMode(PlayMode.StepPractice)
		song.take(4).forEach { awaitLit(it); press(it) }
		until("practice did not end with the song") { vm.playMode == PlayMode.None }
		assertEquals(Point.OPEN_FOR_FEATURES, vm.tourPoint)
	}

	@Test fun thePractisedPadStaysTheNextOneThroughAnInterruption() {
		open(song)
		finishPhrase()
		vm.startTourAfterPhrase()
		vm.switchPlayMode(PlayMode.StepPractice)
		awaitLit(song[0])
		vm.audioFocusPolicy.onFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
		main.runAll()
		assertEquals(Point.PRESS, vm.tourPoint)
		vm.audioFocusPolicy.onFocusChange(AudioManager.AUDIOFOCUS_GAIN)
		awaitLit(song[0])
	}

	@Test fun closingTheTourLeavesThePractisingAlone() {
		open(song)
		finishPhrase()
		vm.startTourAfterPhrase()
		vm.switchPlayMode(PlayMode.StepPractice)
		vm.tour.close()
		assertEquals(null, vm.tourPoint)
		assertEquals(PlayMode.StepPractice, vm.playMode)
		assertEquals(null, guide.tour)
	}

	@Test fun closingThePhraseEndsTheTourTooButChoosingAModeDoesNot() {
		open(song)
		awaitLit(song[0])
		vm.closeFirstPhrase()
		assertEquals(null, guide.tour)
		guide.showAgain()
		open(song)
		awaitLit(song[0])
		vm.switchPlayMode(PlayMode.StepPractice)
		main.runAll()
		assertEquals(Point.OPEN_FOR_PRACTICE, vm.tourPoint)
	}

	@Test fun aPackThatGetsTheFirstPadTipGoesOnToTheTourAfterItsPress() {
		open(emptyList())
		assertEquals(null, vm.tourPoint)
		press(8 to 8)
		assertFalse(vm.firstPlayTip.visible)
		assertEquals("The tour cut into the press", null, vm.tourPoint)
		until("the tour did not follow the tip") { vm.tourPoint == Point.OPEN_FOR_FEATURES }
		assertEquals("The pack has no auto play", FeatureStep.LIGHTS, vm.tour.step)
	}

	@Test fun aWrongPadDoesNotMoveThePhrase() {
		open(song)
		awaitLit(song[0])
		press(8 to 8)
		awaitLit(song[0])
		assertEquals(0, vm.firstPhrase.played)
	}

	@Test fun aSongShorterThanThePhraseEndsWithTheSong() {
		open(song.take(5))
		assertEquals(5, vm.firstPhrase.total)
		song.take(5).forEach { awaitLit(it); press(it) }
		until("the short phrase did not end") { vm.firstPhrase.stage == FirstPhrase.Stage.DONE }
		assertFreePlay()
	}

	@Test fun closingItMidwayTurnsPracticeAndItsLightsOff() {
		open(song)
		awaitLit(song[0])
		press(song[0])
		awaitLit(song[1])
		vm.closeFirstPhrase()
		assertFalse(vm.firstPhrase.onScreen)
		assertFreePlay()
	}

	@Test fun aModeChosenFromTheMenuTakesOver() {
		open(song)
		awaitLit(song[0])
		vm.switchPlayMode(PlayMode.AutoPlay)
		main.runAll()
		assertFalse(vm.firstPhrase.onScreen)
		assertEquals(PlayMode.AutoPlay, vm.playMode)
		assertFalse(guide.running)
		assertEquals("The tour waits for the song", null, vm.tourPoint)
		assertEquals(FeatureStep.PRACTICE, vm.tour.step)
	}

	@Test fun afterAnInterruptionItGoesOnFromTheSamePad() {
		open(song)
		awaitLit(song[0])
		press(song[0])
		awaitLit(song[1])
		vm.interruptPlayback()
		main.runAll()
		assertEquals(emptySet<Pair<Int, Int>>(), lit())
		assertEquals("The guide lost its pad", listOf(FirstPlayTip.Pad(song[1].first - 1, song[1].second - 1)), vm.firstPhrase.next)
		vm.audioFocusPolicy.onFocusChange(AudioManager.AUDIOFOCUS_GAIN)
		awaitLit(song[1])
		assertTrue(vm.firstPhrase.playing)
		press(song[1])
		awaitLit(song[2])
		assertEquals(2, vm.firstPhrase.played)
	}

	/** A screen reader's sentence takes the audio while it is spoken, and may never give it back. */
	@Test fun aPressDuringAnInterruptionStillCounts() {
		open(song)
		awaitLit(song[0])
		vm.audioFocusPolicy.onFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
		main.runAll()
		assertTrue(vm.firstPhrase.playing)
		// The screen's own request brings the focus back before the press is played.
		vm.requestAudioFocus = { vm.audioFocusPolicy.onFocusChange(AudioManager.AUDIOFOCUS_GAIN); true }
		press(song[0])
		awaitLit(song[1])
		assertEquals(1, vm.firstPhrase.played)
	}

	@Test fun closingItDuringAnInterruptionLeavesFreePlay() {
		open(song)
		awaitLit(song[0])
		vm.interruptPlayback()
		vm.closeFirstPhrase()
		assertFreePlay()
	}

	@Test fun itWaitsForAScreenThatIsNotShowing() {
		open(song, visible = false)
		main.runAll()
		assertFalse(vm.firstPhrase.onScreen)
		assertEquals(PlayMode.None, vm.playMode)
		vm.screenVisible = true
		until("the phrase did not start on the shown screen") { vm.firstPhrase.playing }
		awaitLit(song[0])
	}

	@Test fun aPackWithoutAutoPlayFallsBackToTheFirstPadTip() {
		open(emptyList())
		assertEquals(FirstPhrase.Stage.OFF, vm.firstPhrase.stage)
		assertTrue(vm.firstPlayTip.visible)
		assertTrue(guide.running)
	}

	@Test fun aSongThatOpensWithAChordFallsBackToTheFirstPadTip() {
		open(song, together = 2)
		assertFalse(vm.firstPhrase.onScreen)
		assertEquals(PlayMode.None, vm.playMode)
		assertTrue(vm.firstPlayTip.visible)
	}

	@Test fun anExistingPlayerGetsNeitherPhraseNorTip() {
		open(song, newPlayer = false)
		assertFalse(vm.firstPhrase.onScreen)
		assertEquals(PlayMode.None, vm.playMode)
		assertFalse(vm.firstPlayTip.visible)
	}
}
