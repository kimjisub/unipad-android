package com.kimjisub.launchpad.viewmodel

import android.os.SystemClock
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.runner.LedRunner
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import io.mockk.Called
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.excludeRecords
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File

/** Both screen actions use the real view model, parser and runner on one controlled clock. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(Parameterized::class)
class PlayActivityViewModelStepToAutoPlayTest(
    private val action: String,
    private val pausedMs: Long,
    private val playedPad: Int,
    private val finalGroup: Boolean,
) {
    @get:Rule val tmp = TemporaryFolder()
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val plays = mutableListOf<Pair<Int, Long>>()
    private val lights = mutableListOf<Pair<Int, Long>>()
    private val hints = mutableSetOf<Pair<Int, Int>>()
    private lateinit var vm: PlayActivityViewModel
    private val fixtureMocks = mutableListOf<Any>()

    private inline fun <reified T : Any> fixtureMock(): T =
        mockk<T>(relaxed = true).also { fixtureMocks += it }

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } answers { scheduler.currentTime }
        // The clock supplies time; keeping one MockK invocation per runner tick is unnecessary.
        excludeRecords { SystemClock.elapsedRealtime() }
        val folder = tmp.newFolder()
        File(folder, "info").writeText("title=Step transition\nproducerName=Test\nbuttonX=8\nbuttonY=8\nchain=2\nsquareButton=true\n")
        File(folder, "sounds").mkdir()
        File(folder, "keySound").writeText("")
        File(folder, "autoPlay").writeText(
            "delay 500\ntouch 1 1\ndelay 2000\non 2 1\non 3 1\n" +
                if (finalGroup) "" else "delay 1000\ntouch 4 1\ndelay 60000\n",
        )
        vm = PlayActivityViewModel(fixtureMock<UnipackRepository>(), UsageAnalytics { _, _ -> })
        vm.unipack = UniPackFolder(folder).load().loadDetail()
        vm.initState()
        vm.soundRunner = fixtureMock<SoundRunner>().also { sound ->
            every { sound.soundOn(any(), any(), any(), any()) } answers {
                if (!thirdArg<Boolean>()) plays += firstArg<Int>() to scheduler.currentTime
                true
            }
        }
        vm.ledRunner = fixtureMock<LedRunner>().also { led ->
            every { led.eventOn(any(), any(), any(), any()) } answers {
                lights += firstArg<Int>() to thirdArg<Long>()
            }
        }
        vm.uiCallback = fixtureMock<PlayActivityViewModel.UiCallback>().also { ui ->
            every { ui.startGuideAnimation(any(), any(), any()) } answers {
                hints += firstArg<Int>() to secondArg<Int>()
            }
            every { ui.stopGuideAnimation(any(), any()) } answers {
                hints -= firstArg<Int>() to secondArg<Int>()
            }
        }
        vm.initAutoPlayRunner()
        val runner = checkNotNull(vm.autoPlayRunner)
        runner.javaClass.getDeclaredField("scope").apply { isAccessible = true }.set(runner, scope)
        vm.switchPlayMode(PlayMode.StepPractice)
        tick()
        assertEquals(setOf(0 to 0), hints)
        press(0)
        assertEquals("The previous group was completed", setOf(1 to 0, 2 to 0), hints)
        if (playedPad >= 0) {
            press(playedPad)
            assertEquals(setOf((3 - playedPad) to 0), hints)
        }
        lights.clear() // The assertions below concern automatic output, after the person's inputs.
        vm.autoPlayPause()
        scheduler.advanceTimeBy(pausedMs)
        scheduler.runCurrent()
        assertTrue("An unplayed final group must keep practice alive", runner.active)
    }

    private fun tick() {
        scheduler.advanceTimeBy(1)
        scheduler.runCurrent()
    }

    private fun press(x: Int) {
        vm.padTouch(x, 0, true)
        vm.padTouch(x, 0, false)
        tick()
    }

    @After fun tearDown() {
        clearPlayViewModel(if (::vm.isInitialized) vm else null, drain = { scheduler.runCurrent() }) {
            scheduler.runCurrent()
            scope.cancel()
            try {
                // Guard against retaining clock calls as virtual time advances in each case.
                verify(exactly = 0) { SystemClock.elapsedRealtime() }
            } finally {
                try {
                    // Release answers and invocation histories before the next parameterized case.
                    fixtureMocks.forEach { mock ->
                        clearMocks(mock)
                        verify { mock wasNot Called }
                    }
                } finally {
                    unmockkStatic(SystemClock::class)
                    Dispatchers.resetMain()
                }
            }
        }
    }

    @Test fun audibleTransitionsReplayOnlyPendingPadsWhileGuideResumeStaysSilent() {
        val resumedAt = scheduler.currentTime
        val previousProgress = vm.autoPlayRunner!!.progress
        if (action == "guideResume") {
            // Resuming practice keeps timed guidance; it is outside the audible autoplay criteria.
            vm.autoPlayResume()
            scheduler.runCurrent()
            assertTrue(vm.autoPlayRunner!!.practiceGuide)
            assertFalse(vm.autoPlayRunner!!.stepMode)
            assertTrue(plays.isEmpty())
            assertTrue("Guide resume must not request pack lights", lights.isEmpty())
            // An untouched chord stays owed, so progress returns to its first pad (`on 2 1`, element 4);
            // a partly played chord is due at once and its trailing delay is read as before.
            assertEquals("Guide resume keeps an unplayed chord and passes a partly played one",
                if (playedPad < 0) 4 else previousProgress + if (finalGroup) 0 else 1, vm.autoPlayRunner!!.progress)
            scheduler.advanceTimeBy(5000)
            scheduler.runCurrent()
            assertTrue("Timed guidance must remain silent", plays.isEmpty())
            assertTrue("Timed guidance must not request pack lights", lights.isEmpty())
            return
        }
        vm.switchPlayMode(PlayMode.AutoPlay)
        if (action == "modeThenResume") {
            // Pause before the loop can deliver the transition, then use the real transport path.
            vm.autoPlayPause()
            scheduler.runCurrent()
            assertTrue(plays.isEmpty())
            vm.autoPlayResume()
        }
        scheduler.runCurrent()
        val expectedPads = listOf(1, 2).filter { it != playedPad }
        assertEquals("Only unplayed pads must sound immediately, including after a zero-length pause",
            expectedPads.map { it to resumedAt }, plays)
        assertEquals("Recovered pads must request their pack lights at the sound deadlines", plays, lights)
        assertTrue("The step animation cannot remain after the mode change", hints.isEmpty())
        for (x in 0..3) assertFalse("Step guide channel must be removed", vm.channelManager.get(x, 0)?.channel == Channel.GUIDE)
        if (finalGroup) {
            tick()
            assertFalse("The final group ends only after sounding its pending pads", vm.autoPlayRunner!!.active)
        } else {
            scheduler.advanceTimeBy(999)
            scheduler.runCurrent()
            assertEquals(expectedPads.map { it to resumedAt }, plays)
            scheduler.advanceTimeBy(1)
            scheduler.runCurrent()
            assertEquals("The next group keeps the pack's original interval",
                expectedPads.map { it to resumedAt } + (3 to resumedAt + 1000), plays)
            assertEquals("Later automatic pads must keep sound and light together", plays, lights)
            val sounded = plays.toList()
            vm.autoPlayPause()
            scheduler.advanceTimeBy(300)
            scheduler.runCurrent()
            vm.autoPlayResume()
            scheduler.runCurrent()
            assertEquals("Resuming after delivery must not repeat the recovered chord", sounded, plays)
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "action={0}, pauseMs={1}, playedPad={2}, final={3}")
        fun cases(): List<Array<Any>> = listOf("mode", "modeThenResume", "guideResume").flatMap { action ->
            listOf(0L, 1L, 300L, 5000L).flatMap { pause ->
                listOf(-1, 1, 2).flatMap { played ->
                    listOf(false, true).map { final -> arrayOf(action, pause, played, final) }
                }
            }
        }
    }
}
