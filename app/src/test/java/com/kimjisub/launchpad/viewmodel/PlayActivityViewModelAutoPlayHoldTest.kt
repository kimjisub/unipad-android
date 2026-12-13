package com.kimjisub.launchpad.viewmodel

import android.os.SystemClock
import androidx.compose.runtime.MutableState
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.runner.LedRunner
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import io.mockk.every
import io.mockk.excludeRecords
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File

/**
 * Auto play chosen from a practice mode while the sounds it needs are still being prepared goes
 * back to the start of the song and waits there; ▶ then plays the whole song from its beginning.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(Parameterized::class)
class PlayActivityViewModelAutoPlayHoldTest(private val from: PlayMode) {
	@get:Rule val tmp = TemporaryFolder()
	private val scheduler = TestCoroutineScheduler()
	private val dispatcher = StandardTestDispatcher(scheduler)
	private val scope = CoroutineScope(SupervisorJob() + dispatcher)
	private val plays = mutableListOf<Pair<Int, Long>>()
	private val hints = mutableSetOf<Pair<Int, Int>>()
	private lateinit var vm: PlayActivityViewModel

	@Before fun setUp() {
		Dispatchers.setMain(dispatcher)
		mockkStatic(SystemClock::class)
		every { SystemClock.elapsedRealtime() } answers { scheduler.currentTime }
		excludeRecords { SystemClock.elapsedRealtime() }
		val folder = tmp.newFolder()
		File(folder, "info").writeText("title=Hold\nproducerName=Test\nbuttonX=8\nbuttonY=8\nchain=2\nsquareButton=true\n")
		File(folder, "sounds").mkdir()
		File(folder, "keySound").writeText("")
		File(folder, "autoPlay").writeText("delay 500\ntouch 1 1\ndelay 2000\non 2 1\non 3 1\ndelay 1000\ntouch 4 1\ndelay 60000\n")
		vm = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), UsageAnalytics { _, _ -> })
		vm.unipack = UniPackFolder(folder).load().loadDetail()
		vm.initState()
		vm.soundRunner = mockk<SoundRunner>(relaxed = true).also { sound ->
			every { sound.soundOn(any(), any(), any(), any()) } answers {
				if (!thirdArg<Boolean>()) plays += firstArg<Int>() to scheduler.currentTime
				true
			}
		}
		vm.ledRunner = mockk<LedRunner>(relaxed = true)
		vm.uiCallback = mockk<PlayActivityViewModel.UiCallback>(relaxed = true).also { ui ->
			every { ui.startGuideAnimation(any(), any(), any()) } answers { hints += firstArg<Int>() to secondArg<Int>() }
			every { ui.stopGuideAnimation(any(), any()) } answers { hints -= firstArg<Int>() to secondArg<Int>() }
		}
		vm.initAutoPlayRunner()
		val runner = checkNotNull(vm.autoPlayRunner)
		runner.javaClass.getDeclaredField("scope").apply { isAccessible = true }.set(runner, scope)
	}

	@After fun tearDown() {
		clearPlayViewModel(if (::vm.isInitialized) vm else null, drain = { scheduler.runCurrent() }) {
			scheduler.runCurrent()
			scope.cancel()
			unmockkStatic(SystemClock::class)
			Dispatchers.resetMain()
		}
	}

	private fun tick() {
		scheduler.advanceTimeBy(1)
		scheduler.runCurrent()
	}

	private fun advance(ms: Long) {
		scheduler.advanceTimeBy(ms)
		scheduler.runCurrent()
	}

	private fun press(x: Int) {
		vm.padTouch(x, 0, true)
		vm.padTouch(x, 0, false)
		tick()
	}

	/** Stands in for the sound runner: null while a file auto play uses still waits for its result. */
	@Suppress("UNCHECKED_CAST")
	private fun setAutoPlaySounds(sounds: SoundRunner.AutoPlaySounds?) {
		val state = PlayActivityViewModel::class.java.getDeclaredField("autoPlaySounds\$delegate")
			.apply { isAccessible = true }.get(vm) as MutableState<SoundRunner.AutoPlaySounds?>
		state.value = sounds
	}

	@Test fun autoPlayChosenWhileLoadingStartsTheSongFromItsBeginning() {
		vm.switchPlayMode(from)
		tick()
		if (from == PlayMode.StepPractice) {
			assertEquals(setOf(0 to 0), hints)
			press(0)
			assertEquals("The next step is shown", setOf(1 to 0, 2 to 0), hints)
		} else {
			advance(1000) // past the first note's time
		}
		val runner = checkNotNull(vm.autoPlayRunner)
		assertTrue("Practice moved the song on", runner.progress > 0)

		setAutoPlaySounds(null)
		vm.switchPlayMode(PlayMode.AutoPlay)
		tick()
		assertEquals("Auto play waits at the start of the song", 0, runner.progress)
		assertEquals(PlayActivityViewModel.AutoPlaySoundNotice.LOADING, vm.autoPlaySoundNotice)
		advance(5000)
		assertEquals("Nothing plays while it waits", emptyList<Pair<Int, Long>>(), plays)
		assertEquals("The step shown by practice is gone", emptySet<Pair<Int, Int>>(), hints)

		setAutoPlaySounds(SoundRunner.AutoPlaySounds(0, 0))
		val resumedAt = scheduler.currentTime
		vm.autoPlayResume()
		scheduler.runCurrent()
		advance(499)
		assertEquals(emptyList<Pair<Int, Long>>(), plays)
		advance(1)
		assertEquals("The first note keeps its written delay from ▶", listOf(0 to resumedAt + 500), plays)
		advance(2000)
		assertEquals(
			"The shown step's notes play in their turn",
			listOf(0 to resumedAt + 500, 1 to resumedAt + 2500, 2 to resumedAt + 2500),
			plays,
		)
	}

	companion object {
		@JvmStatic
		@Parameterized.Parameters(name = "from={0}")
		fun modes() = listOf(arrayOf<Any>(PlayMode.StepPractice), arrayOf<Any>(PlayMode.GuidePlay))
	}
}
