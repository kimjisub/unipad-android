package com.kimjisub.launchpad.viewmodel

import android.media.AudioManager
import android.os.SystemClock
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Timed guidance when the next note is on another chain. Hints already shown stay until their own
 * time, the chain hint follows, and once the chain is chosen the next note keeps the notice it would
 * have had. The screen's guide and chain-hint lights are read every millisecond of a virtual clock;
 * times may differ from the written ones by up to [TOLERANCE_MS] loop ticks, other values may not.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayActivityViewModelGuideChainHandoffTest {
	@get:Rule val tmp = TemporaryFolder()
	private val scheduler = TestCoroutineScheduler()
	private val dispatcher = StandardTestDispatcher(scheduler)
	private val scope = CoroutineScope(SupervisorJob() + dispatcher)
	private lateinit var vm: PlayActivityViewModel

	/** One stretch of time a light was shown; [due] is the last deadline the screen was given for it. */
	private data class Span(val on: Long, var off: Long? = null, var due: Long? = null)

	private val dues = mutableMapOf<Pair<Int, Int>, Long>()
	private val padSpans = mutableMapOf<Pair<Int, Int>, MutableList<Span>>()
	private val chainSpans = mutableMapOf<Int, MutableList<Span>>()
	private var endedAt: Long? = null

	@Before fun setUp() {
		Dispatchers.setMain(dispatcher)
		mockkStatic(SystemClock::class)
		every { SystemClock.elapsedRealtime() } answers { scheduler.currentTime }
	}

	@After fun tearDown() {
		clearPlayViewModel(if (::vm.isInitialized) vm else null, drain = { scheduler.runCurrent() }) {
			scheduler.runCurrent()
			scope.cancel()
			unmockkStatic(SystemClock::class)
			Dispatchers.resetMain()
		}
	}

	private fun start(script: String) {
		val folder = tmp.newFolder()
		File(folder, "info").writeText("title=T\nproducerName=T\nbuttonX=8\nbuttonY=8\nchain=2\nsquareButton=true\n")
		File(folder, "sounds").mkdir()
		File(folder, "keySound").writeText("")
		File(folder, "autoPlay").writeText(script)
		vm = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), UsageAnalytics { _, _ -> })
		vm.unipack = UniPackFolder(folder).load().loadDetail()
		vm.initState()
		vm.soundRunner = mockk<SoundRunner>(relaxed = true)
		vm.requestAudioFocus = { true }
		vm.uiCallback = mockk<PlayActivityViewModel.UiCallback>(relaxed = true).also { ui ->
			every { ui.startGuideAnimation(any(), any(), any()) } answers {
				dues[firstArg<Int>() to secondArg<Int>()] = thirdArg()
			}
		}
		vm.initAutoPlayRunner()
		val runner = checkNotNull(vm.autoPlayRunner)
		runner.javaClass.getDeclaredField("scope").apply { isAccessible = true }.set(runner, scope)
	}

	private fun <K> track(spans: MutableMap<K, MutableList<Span>>, key: K, shown: Boolean, due: Long?) {
		val list = spans.getOrPut(key) { mutableListOf() }
		val last = list.lastOrNull()?.takeIf { it.off == null }
		val now = scheduler.currentTime
		if (shown && last == null) list += Span(now, due = due)
		else if (shown && last != null) last.due = due
		else if (!shown && last != null) last.off = now
	}

	private fun sample() {
		for (x in 0 until 8) for (y in 0 until 8) {
			val shown = vm.channelManager.get(x, y)?.channel == Channel.GUIDE
			track(padSpans, x to y, shown, dues[x to y])
		}
		for (c in 0 until 2) {
			val shown = vm.channelManager.get(-1, PlayActivityViewModel.CHAIN_INDEX_OFFSET + c)?.channel == Channel.GUIDE
			track(chainSpans, c, shown, null)
		}
	}

	/** Plays [script] in timed guidance, running each action after the loop tick of its time. */
	private fun play(script: String, actions: Map<Long, () -> Unit>, until: Long = 9000) {
		start(script)
		vm.switchPlayMode(PlayMode.GuidePlay)
		sample()
		val runner = checkNotNull(vm.autoPlayRunner)
		while (scheduler.currentTime < until) {
			scheduler.advanceTimeBy(1)
			scheduler.runCurrent()
			actions[scheduler.currentTime]?.let {
				it()
				scheduler.runCurrent()
			}
			sample()
			if (endedAt == null && !runner.active) endedAt = scheduler.currentTime
		}
	}

	private fun choose(c: Int): () -> Unit = { vm.selectChain(c) }
	private fun pad(x: Int, y: Int) = padSpans[x - 1 to y - 1].orEmpty()
	private fun chainHint(c: Int) = chainSpans[c - 1].orEmpty()

	private fun assertNear(message: String, expected: Long, actual: Long?) {
		assertNotNull("$message: never happened", actual)
		assertTrue("$message: expected about $expected, was $actual", actual!! in expected..expected + TOLERANCE_MS)
	}

	private fun assertNotShown(message: String, spans: List<Span>) =
		assertEquals("$message: $spans", emptyList<Span>(), spans)

	/** The shared shape of the table's rows that end with a chain 2 note at pad (2, 2) chosen at 3,000 ms. */
	private fun assertHandoff(firstOff: Long = 2000, nextPad: Pair<Int, Int> = 2 to 2) {
		val first = pad(1, 1).first()
		assertNear("first hint stays until its own time", firstOff, first.off)
		val hint = chainHint(2)
		assertEquals("chain hint shown once: $hint", 1, hint.size)
		assertTrue("chain hint comes after the shown hint ($first, $hint)", hint[0].on >= first.off!!)
		assertNear("chain hint follows the shown hint", firstOff, hint[0].on)
		assertNear("chain hint ends when the chain is chosen", 3000, hint[0].off)
		val next = pad(nextPad.first, nextPad.second).last()
		assertNear("next hint shown when the chain is chosen", 3000, next.on)
		assertNear("next hint keeps the lookahead notice", 3800, next.due)
		assertNear("next hint ends at its time", 3800, next.off)
		assertTrue("guidance ended before the next hint's time ($endedAt)", endedAt == null || endedAt!! >= 3800)
	}

	@Test fun shownHintStaysUntilItsTimeBeforeTheChainHint() {
		play("d 2000\non 1 1\nd 300\nchain 2\non 2 2\nd 2000\n", mapOf(3000L to choose(1)))
		assertEquals(1, pad(1, 1).size)
		assertNear("first hint lit one lookahead ahead", 1200, pad(1, 1)[0].on)
		assertNear("first hint keeps its time", 2000, pad(1, 1)[0].due)
		assertHandoff()
		assertEquals(1, pad(2, 2).size)
		assertNear("the song ends one written delay after the next note", 5800, endedAt)
	}

	private fun assertGap(gap: Long) {
		play("d 2000\non 1 1\nd $gap\nchain 2\non 2 2\n", mapOf(3000L to choose(1)))
		assertEquals("first hint shown once with gap $gap", 1, pad(1, 1).size)
		assertHandoff()
		assertNotNull("guidance ends with gap $gap", endedAt)
	}

	@Test fun noGapStillWaitsForTheChain() = assertGap(0)
	@Test fun oneMillisecondGap() = assertGap(1)
	@Test fun twoMillisecondGap() = assertGap(2)
	@Test fun threeMillisecondGap() = assertGap(3)
	@Test fun gapJustBelowTheLookahead() = assertGap(GAP_BELOW_LOOKAHEAD)
	@Test fun gapOfTheLookahead() = assertGap(800)
	@Test fun gapBeyondTheLookahead() = assertGap(801)

	@Test fun severalShownHintsAndReturningToTheFirstChain() {
		play(
			"d 2000\non 1 1\nd 100\non 1 2\nd 100\nchain 2\non 2 2\nd 100\nchain 1\non 1 1\n",
			mapOf(3000L to choose(1), 5000L to choose(0)),
		)
		assertNear("first hint keeps its time", 2000, pad(1, 1)[0].off)
		assertNear("second hint keeps its time", 2100, pad(1, 2).single().off)
		assertNear("chain 2 hint follows the last shown hint", 2100, chainHint(2).single().on)
		val next = pad(2, 2).single()
		assertNear("chain 2 note shown when chosen", 3000, next.on)
		assertNear("chain 2 note keeps the lookahead notice", 3800, next.due)
		assertNear("chain 1 hint follows the chain 2 note", 3800, chainHint(1).single().on)
		val back = pad(1, 1)
		assertEquals("first pad shown again only for its second note: $back", 2, back.size)
		assertNear("chain 1 note shown when chosen", 5000, back[1].on)
		assertNear("chain 1 note keeps the lookahead notice", 5800, back[1].due)
	}

	@Test fun samePadOnTheNextChain() {
		play("d 2000\non 1 1\nd 300\nchain 2\non 1 1\n", mapOf(3000L to choose(1)))
		val spans = pad(1, 1)
		assertEquals("one hint per note: $spans", 2, spans.size)
		assertHandoff(nextPad = 1 to 1)
	}

	@Test fun choosingTheChainEarlyNeedsNoChainHint() {
		play("d 2000\non 1 1\nd 300\nchain 2\non 2 2\n", mapOf(1700L to choose(1)))
		assertNotShown("no chain hint", chainHint(2))
		assertNotShown("no chain hint", chainHint(1))
		val next = pad(2, 2).single()
		assertNear("next hint shown when chosen", 1700, next.on)
		assertNear("next hint keeps its song time", 2300, next.due)
		assertNear("first hint stays until its own time beside it", 2000, pad(1, 1).single().off)
	}

	/**
	 * The pause moves the shown hint to 3,000 ms, so the chain is chosen once its hint is up; a choice
	 * in the same tick as the hint's end would come before the wait and keep the note's song time.
	 */
	@Test fun pausingWhileTheShownHintIsHeldKeepsTheNotice() {
		play(
			"d 2000\non 1 1\nd 300\nchain 2\non 2 2\nd 2000\n",
			mapOf(1600L to { vm.autoPlayPause() }, 2600L to { vm.autoPlayResume() }, CHOICE_AFTER_PAUSE to choose(1)),
		)
		assertNotShown("first hint not shown after its time", pad(1, 1).filter { (it.off ?: Long.MAX_VALUE) > 3003 })
		assertNear("first hint ends at its time moved by the pause", 3000, pad(1, 1).last().off)
		val hint = chainHint(2).single()
		assertNear("chain hint follows the shown hint", 3000, hint.on)
		val next = pad(2, 2).single()
		assertNear("next hint shown when chosen", CHOICE_AFTER_PAUSE, next.on)
		assertNear("next hint keeps the lookahead notice", CHOICE_AFTER_PAUSE + 800, next.due)
	}

	@Test fun leavingTheScreenAfterChoosingDoesNotRelightTheEarlierHint() {
		play(
			"d 2000\non 1 1\nd 300\nchain 2\non 2 2\nd 2000\n",
			mapOf(
				3000L to choose(1),
				3100L to {
					vm.audioFocusPolicy.onFocusChange(AudioManager.AUDIOFOCUS_LOSS)
					vm.screenVisible = false
					vm.ledInit()
				},
				3150L to { vm.screenVisible = true },
				3200L to { vm.autoPlayResume() },
			),
		)
		assertEquals("earlier hint never shown again: ${pad(1, 1)}", 1, pad(1, 1).size)
		val next = pad(2, 2).last()
		assertTrue("next hint shown after returning ($next)", (next.off ?: Long.MAX_VALUE) > 3200)
		assertNear("next hint's time moved by the time away", 3900, next.due)
		assertNear("next hint ends at that time", 3900, next.off)
	}

	/**
	 * Switching modes drops the song position held for the chain wait: guidance starts again from the
	 * song's position at the switch, so the next note is announced from there.
	 */
	@Test fun switchingModesDropsTheHeldPosition() {
		play(
			"d 2000\non 1 1\nd 300\nchain 2\non 2 2\nd 2000\n",
			mapOf(
				1600L to { vm.switchPlayMode(PlayMode.AutoPlay) },
				1700L to { vm.switchPlayMode(PlayMode.GuidePlay) },
				3000L to choose(1),
			),
		)
		assertNear("first hint keeps its time", 2000, pad(1, 1).last().off)
		val next = pad(2, 2).single()
		assertNear("next hint shown when chosen", 3000, next.on)
		assertNear("next hint is announced from the position after the switch", 3600, next.due)
	}

	companion object {
		private const val TOLERANCE_MS = 3L
		private const val GAP_BELOW_LOOKAHEAD = 799L
		private const val CHOICE_AFTER_PAUSE = 3010L
	}
}
