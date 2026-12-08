package com.kimjisub.launchpad.basefeatures

import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ScreenReader
import com.kimjisub.launchpad.TestUniPack
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.challenge.ListedSection
import com.kimjisub.launchpad.unipack.challenge.ListedSections
import com.kimjisub.launchpad.unipack.challenge.SectionCatalog
import com.kimjisub.launchpad.unipack.challenge.SectionFingerprint
import com.kimjisub.launchpad.unipack.challenge.SectionInspector
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import com.kimjisub.launchpad.viewmodel.SectionChallenge.Phase
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import org.koin.core.module.Module
import org.koin.dsl.module

/** "Section challenge" on the real play screen, with the sounds recorded instead of played. */
@RunWith(AndroidJUnit4::class)
class SectionChallengeTest {
	private val screen = FeatureScreen()
	private val audio = RecordingAudio()
	private lateinit var root: File
	private var audioDouble: Module? = null

	/** Pads of the first [TARGETS] auto play presses of [TestUniPack]: down the first column. */
	private val targets = (0 until TARGETS).map { it * 8 }
	private val wrongPad = 7

	@Before
	fun install() {
		root = TestUniPack.install(screen.context)
		audioDouble = module { single<SoundRunner.Engine> { audio } }.also(::loadKoinModules)
	}

	@After
	fun remove() {
		screen.close()
		TestUniPack.remove(screen.context)
		audioDouble?.let { unloadKoinModules(it) }
		useSections(ListedSections.all)
	}

	@Test
	fun sectionIsPlayedInOrderAndRetried() {
		openListedPack()
		openChallenge()
		screen.capture("challenge-select")
		start()
		screen.capture("challenge-running")

		// A wrong pad makes no sound and no light and loses nothing.
		screen.tapPad(wrongPad)
		SystemClock.sleep(400)
		assertEquals("A wrong pad must not sound", 0, audio.plays.size)
		assertEquals(null, screen.onMain { screen.vm().channelManager.get(0, wrongPad)?.color })
		assertEquals(0, screen.onMain { screen.vm().challenge.completed })

		targets.forEachIndexed { index, pad ->
			awaitShown(index)
			screen.tapPad(pad)
			screen.await("Target $index was not completed") { screen.onMain { screen.vm().challenge.completed } == index + 1 }
		}
		awaitPhase(Phase.COMPLETED)
		assertEquals("Each target sounds once", TARGETS, audio.plays.size)
		screen.capture("challenge-completed")

		screen.clickText(R.string.challenge_try_again)
		awaitPhase(Phase.RETRY)
		screen.clickText(R.string.challenge_prepare)
		awaitPhase(Phase.READY)
		screen.clickText(R.string.challenge_start)
		awaitPhase(Phase.RUNNING)
		assertEquals("A retry starts from the beginning", 0, screen.onMain { screen.vm().challenge.completed })
	}

	@Test
	fun pauseAndLeavingTheAppKeepTheNextTarget() {
		openListedPack()
		openChallenge()
		start()
		awaitShown(0)
		screen.tapPad(targets[0])
		awaitShown(1)

		screen.device.pressBack()
		awaitPhase(Phase.PAUSED)
		screen.tapPad(targets[1])
		SystemClock.sleep(300)
		assertEquals("A paused pad must not play", 1, audio.plays.size)
		screen.capture("challenge-paused")
		screen.clickText(R.string.challenge_continue)
		awaitPhase(Phase.RUNNING)
		awaitShown(1)

		val play = screen.onMain { screen.resumed() }
		screen.goHome { screen.onMain { (play as PlayActivity).lifecycle.currentState } < Lifecycle.State.STARTED }
		screen.bringToFront(play)
		awaitPhase(Phase.PAUSED)
		screen.clickText(R.string.challenge_continue)
		awaitPhase(Phase.RUNNING)
		awaitShown(1)
		screen.tapPad(targets[1])
		awaitShown(2)
	}

	@Test
	fun leavingReturnsToFreePlay() {
		openListedPack()
		openChallenge()
		start()
		awaitShown(0)
		screen.device.pressBack()
		awaitPhase(Phase.PAUSED)
		screen.clickText(R.string.challenge_back_to_free_play)
		awaitPhase(Phase.OFF)
		assertFalse(screen.has(By.res("challenge_target")))
		audio.plays.clear()
		screen.tapPad(wrongPad)
		screen.await("Free play must sound again") { audio.plays.size == 1 }
		screen.capture("challenge-left")
	}

	@Test
	fun packWithoutListedSectionHasNoEntry() {
		useSections(emptyList())
		open()
		screen.options()
		assertFalse("An unlisted pack must offer no challenge", screen.has(By.res("play_challenge")))
	}

	@Test
	fun aLostOutputIsToldToScreenReadersWhileTheChallengeIsOpen() {
		// The output cannot be opened again once the challenge is open (opening it may restart the output
		// itself). The challenge hides the play indicator, but its announcer stays, so the change is told.
		val outputGone = java.util.concurrent.atomic.AtomicBoolean(false)
		val engine = object : SoundRunner.Engine by audio {
			override fun start(): Boolean = !outputGone.get() && audio.start()
		}
		val binding = module { single<SoundRunner.Engine> { engine } }
		loadKoinModules(binding)
		try {
			ScreenReader.with(screen.device) {
				openListedPack()
				screen.await("The section was not found") { screen.onMain { screen.vm().challenge.offered != null } }
				// Opened directly: under a screen reader a tap only moves its focus.
				screen.onMain { screen.vm().challenge.open() }
				awaitPhase(Phase.SELECT)
				val vm = screen.vm()
				assertFalse(screen.onMain { vm.audioOutputLost })
				val sentence = spoken(screen.text(R.string.sound_output_unavailable_state))
				try {
					ScreenReader.automation().executeAndWaitForEvent(
						{
							outputGone.set(true)
							val stops = audio.stops.get()
							screen.onMain { vm.soundRunner!!.pauseStream() }
							screen.await("Output did not close") { audio.stops.get() > stops }
							screen.onMain { vm.soundRunner!!.resumeStream() }
						},
						{ event ->
							event.eventType == android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
								event.packageName?.toString() == screen.context.packageName &&
								event.source?.let { it.liveRegion != 0 && spoken(it.contentDescription) == sentence } == true
						},
						10_000,
					)
				} catch (error: java.util.concurrent.TimeoutException) {
					screen.capture("challenge-output-lost-not-announced")
					val lost = screen.onMain { vm.audioOutputLost }
					val announcers = ScreenReader.automation().windows.mapNotNull { it.root }.flatMap { named(it, "play_indicator_announcer") }
						.map { "live=${it.liveRegion} desc=${it.contentDescription} visible=${it.isVisibleToUser}" }
					val ids = ScreenReader.automation().windows.mapNotNull { it.root }.flatMap { named(it, "") }.mapNotNull { n -> n.viewIdResourceName?.substringAfterLast('/')?.let { "$it:${n.liveRegion}" } }
					throw AssertionError("No live region told \"$sentence\" while the challenge was open (output lost: $lost, announcers: $announcers, ids: $ids)", error)
				}
				assertEquals(Phase.SELECT, screen.onMain { vm.challenge.phase })
				screen.capture("challenge-output-lost")
			}
		} finally {
			screen.close()
			unloadKoinModules(binding)
		}
	}

	private fun named(node: android.view.accessibility.AccessibilityNodeInfo?, id: String): List<android.view.accessibility.AccessibilityNodeInfo> {
		if (node == null) return emptyList()
		return (if (node.viewIdResourceName?.endsWith(id) == true) listOf(node) else emptyList()) +
			(0 until node.childCount).flatMap { named(node.getChild(it), id) }
	}

	/** What a screen reader says, with line breaks read as the spaces they are heard as. */
	private fun spoken(text: CharSequence?): String = text?.toString().orEmpty().trim().replace(Regex("\\s+"), " ")

	private fun openListedPack() {
		useSections(listOf(listing()))
		open()
	}

	private fun open() {
		screen.launch(PlayActivity::class.java) { putExtra("path", root.path) }
		screen.await("Pack did not load") { screen.ready() }
		screen.await("Pad grid did not lay out") { screen.padBounds().let { it.size == 64 && it.all { pad -> pad.width() > 0 } } }
	}

	private fun openChallenge() {
		screen.await("The section was not found") { screen.onMain { screen.vm().challenge.offered != null } }
		screen.options()
		screen.click(By.res("play_challenge"))
		awaitPhase(Phase.SELECT)
	}

	private fun start() {
		screen.clickText(R.string.challenge_prepare)
		awaitPhase(Phase.READY)
		screen.clickText(R.string.challenge_start)
		awaitPhase(Phase.RUNNING)
		awaitShown(0)
	}

	private fun awaitPhase(phase: Phase) = screen.await({ "Expected $phase, was ${screen.onMain { screen.vm().challenge.phase }}" }) {
		screen.onMain { screen.vm().challenge.phase } == phase
	}

	/** The panel names the count only in the frame that also draws the target. */
	private fun awaitShown(completed: Int) {
		screen.await("Target $completed was not shown") {
			screen.onMain { screen.vm().challenge.let { it.phase == Phase.RUNNING && it.completed == completed } } && screen.has(By.res("challenge_target"))
		}
	}

	private fun listing(): ListedSection {
		val pack = UniPackFolder(root).load().loadDetail()
		val result = SectionInspector.inspect(pack, 0, (TARGETS - 1) * ELEMENTS_PER_TARGET)
		val section = (result as SectionInspector.Result.Accepted).section
		return ListedSection(
			1, section.chain, section.start, section.end, section.targets.size,
			SectionFingerprint(SectionFingerprint.layout(pack, section), SectionFingerprint.sounds(pack, section)),
		)
	}

	private fun useSections(sections: List<ListedSection>) = loadKoinModules(module { single { SectionCatalog(sections) } })

	private companion object {
		const val TARGETS = 4

		// A press, its wait, the release and the wait after it.
		const val ELEMENTS_PER_TARGET = 4
	}
}
