package com.kimjisub.launchpad.viewmodel

import android.media.AudioManager
import android.os.SystemClock
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.runner.AutoPlayRunner
import com.kimjisub.launchpad.unipack.runner.LedRunner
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
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Real screen actions and parser; sound, light and guide deadlines have independent assertions. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayActivityViewModelPracticeTransitionsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private data class Output(val chain: Int, val x: Int, val y: Int, val time: Long)
    private val sounds = mutableListOf<Output>()
    private val lights = mutableListOf<Output>()
    private val guides = mutableMapOf<Pair<Int, Int>, Long>()
    private val guideHistory = mutableListOf<Pair<Pair<Int, Int>, Long>>()
    private val hardwareGuides = mutableMapOf<Pair<Int, Int>, Int>()
    private lateinit var vm: PlayActivityViewModel

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } answers { scheduler.currentTime }
    }

    private fun start(script: String) {
        val folder = tmp.newFolder()
        File(folder, "info").writeText("title=Practice transitions\nproducerName=Test\nbuttonX=8\nbuttonY=8\nchain=2\nsquareButton=true\n")
        File(folder, "sounds").mkdir()
        File(folder, "keySound").writeText("")
        File(folder, "autoPlay").writeText(script)
        vm = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), UsageAnalytics { _, _ -> })
        vm.unipack = UniPackFolder(folder).load().loadDetail()
        vm.initState()
        vm.soundRunner = mockk<SoundRunner>(relaxed = true).also { sound ->
            every { sound.soundOn(any(), any(), any(), any()) } answers {
                sounds += Output(vm.chain.value, firstArg(), secondArg(), scheduler.currentTime)
                true
            }
        }
        vm.ledRunner = mockk<LedRunner>(relaxed = true).also { led ->
            every { led.eventOn(any(), any(), any(), any()) } answers {
                lights += Output(vm.chain.value, firstArg(), secondArg(), thirdArg())
            }
        }
        vm.uiCallback = mockk<PlayActivityViewModel.UiCallback>(relaxed = true).also { ui ->
            // PlayActivity.setLedPad also replaces the controller colour when a guide is removed.
            every { ui.setLedPad(any(), any()) } answers {
                val pad = firstArg<Int>() to secondArg<Int>()
                if (vm.channelManager.get(pad.first, pad.second)?.channel != Channel.GUIDE) hardwareGuides[pad] = 0
            }
            every { ui.startGuideAnimation(any(), any(), any()) } answers {
                val pad = firstArg<Int>() to secondArg<Int>()
                guides[pad] = thirdArg()
                guideHistory += pad to thirdArg<Long>()
            }
            every { ui.stopGuideAnimation(any(), any()) } answers { guides.remove(firstArg<Int>() to secondArg<Int>()) }
            every { ui.sendGuideLedToLaunchpad(any(), any(), any()) } answers {
                hardwareGuides[firstArg<Int>() to secondArg<Int>()] = thirdArg()
            }
        }
        vm.initAutoPlayRunner()
        val runner = checkNotNull(vm.autoPlayRunner)
        runner.javaClass.getDeclaredField("scope").apply { isAccessible = true }.set(runner, scope)
        vm.switchPlayMode(PlayMode.StepPractice)
        advance(1)
    }

    private fun advance(ms: Long) { scheduler.advanceTimeBy(ms); scheduler.runCurrent() }
    private fun press(x: Int, y: Int = 0) {
        vm.padTouch(x, y, true)
        vm.padTouch(x, y, false)
        advance(1)
    }
    private fun assertGuides(vararg pads: Pair<Int, Int>) {
        assertEquals(pads.toSet(), guides.keys)
        for (x in 0..2) for (y in 0..2) {
            assertEquals("Screen guide at $x,$y", x to y in pads, vm.channelManager.get(x, y)?.channel == Channel.GUIDE)
            assertEquals("Controller guide at $x,$y", x to y in pads, (hardwareGuides[x to y] ?: 0) > 0)
        }
    }
    private fun assertOutputs(vararg expected: Output) {
        assertEquals("Sound requests", expected.toList(), sounds)
        assertEquals("Light requests must use the same pads, chain, order and song deadlines", expected.toList(), lights)
    }

    @After fun tearDown() {
        clearPlayViewModel(if (::vm.isInitialized) vm else null, drain = { scheduler.runCurrent() }) {
            scheduler.runCurrent()
            scope.cancel()
            unmockkStatic(SystemClock::class)
            Dispatchers.resetMain()
        }
    }

    @Test fun missingAutoplayStillEndsTheCurrentMode() {
        start("delay 500\non 1 1\ndelay 5000\n")
        vm.switchPlayMode(PlayMode.None)
        scheduler.runCurrent()
        vm.unipack.autoPlayTable = null
        vm.switchPlayMode(PlayMode.AutoPlay)
        scheduler.runCurrent()
        assertFalse(vm.autoPlayRunner!!.active)
        assertEquals(PlayMode.None, vm.playMode)
        assertFalse(vm.autoPlayControlVisible)
        assertGuides()
    }

    private fun queuedCompletion(delayedDelivery: Boolean) {
        start("delay 500\non 1 1\ndelay 5000\n")
        vm.switchPlayMode(PlayMode.None)
        scheduler.runCurrent()
        val runScheduler = TestCoroutineScheduler()
        val runScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(runScheduler))
        val runner = vm.autoPlayRunner!!
        runner.javaClass.getDeclaredField("scope").apply { isAccessible = true }.set(runner, runScope)
        val table = vm.unipack.autoPlayTable
        var deliverEnd: (() -> Unit)? = null
        if (delayedDelivery) {
            val field = runner.javaClass.getDeclaredField("listener").apply { isAccessible = true }
            val screenListener = field.get(runner) as AutoPlayRunner.Listener
            field.set(runner, object : AutoPlayRunner.Listener by screenListener {
                override fun onEnd(runGeneration: Long) { deliverEnd = { screenListener.onEnd(runGeneration) } }
            })
        }
        try {
            // Finish off the main thread, leaving its end callback queued on the screen.
            vm.unipack.autoPlayTable = null
            vm.switchPlayMode(PlayMode.AutoPlay)
            runScheduler.runCurrent()
            assertFalse(runner.active)
            vm.unipack.autoPlayTable = table
            vm.switchPlayMode(PlayMode.None)
            vm.switchPlayMode(PlayMode.GuidePlay)
            runScheduler.runCurrent()
            // Also cover a completion delivered to the listener only after the restart.
            if (delayedDelivery) checkNotNull(deliverEnd).invoke()
            scheduler.runCurrent()
            assertTrue(runner.active)
            assertEquals(PlayMode.GuidePlay, vm.playMode)
            // Controller brightness is throttled to 50 ms; run that tick on the runner too.
            advance(50)
            runScheduler.advanceTimeBy(50)
            runScheduler.runCurrent()
            scheduler.runCurrent()
            assertGuides(0 to 0)
        } finally {
            runner.stop()
            runScheduler.runCurrent()
            runScope.cancel()
            scheduler.runCurrent()
        }
    }

    @Test fun queuedCompletionCannotClearALaterRun() = queuedCompletion(delayedDelivery = false)
    @Test fun delayedCompletionDeliveryCannotClearALaterRun() = queuedCompletion(delayedDelivery = true)

    private fun immediateRestart(mode: PlayMode) {
        start("delay 500\non 1 1\ndelay 5000\n")
        vm.switchPlayMode(PlayMode.None)
        scheduler.runCurrent()
        vm.switchPlayMode(mode)
        advance(50)
        repeat(3) {
            // Both taps happen before the cancelled run can deliver its final callbacks.
            vm.switchPlayMode(PlayMode.None)
            vm.switchPlayMode(mode)
            advance(50)
            assertTrue("The replacement run is active", vm.autoPlayRunner!!.active)
            assertEquals("A previous run must not switch off the new mode", mode, vm.playMode)
            assertEquals(mode != PlayMode.AutoPlay, vm.isPracticeMode)
            if (mode != PlayMode.AutoPlay) assertGuides(0 to 0)
        }
        vm.switchPlayMode(PlayMode.None)
        scheduler.runCurrent()
        assertFalse(vm.autoPlayRunner!!.active)
        assertEquals(PlayMode.None, vm.playMode)
        assertGuides()
    }

    @Test fun immediateAutoplayRestartKeepsMode() = immediateRestart(PlayMode.AutoPlay)
    @Test fun immediateTimedGuideRestartKeepsModeAndGuides() = immediateRestart(PlayMode.GuidePlay)
    @Test fun immediateStepRestartKeepsModeAndGuides() = immediateRestart(PlayMode.StepPractice)

    private fun timedGuideAfterReplay(pauseMs: Long) {
        start("on 1 1\ndelay 5000\non 1 2\ndelay 5000\non 1 3\ndelay 5000\n")
        assertGuides(0 to 0)
        press(0)
        assertGuides(0 to 1)
        advance(300)
        val replayAt = scheduler.currentTime
        guideHistory.clear()
        vm.switchPlayMode(PlayMode.AutoPlay)
        scheduler.runCurrent()
        assertOutputs(Output(0, 0, 0, 1), Output(0, 0, 1, replayAt))
        assertGuides()
        assertTrue("Autoplay must not emit even a transient practice guide", guideHistory.isEmpty())
        advance(1000)
        // Keep every guide emitted by the switch and by pause/resume, even one removed in the same tick.
        guideHistory.clear()
        vm.switchPlayMode(PlayMode.GuidePlay)
        advance(1)
        assertGuides()
        if (pauseMs > 0) {
            vm.autoPlayPause()
            // The screen pause deliberately enters step practice until Play is pressed again.
            advance(pauseMs)
            vm.autoPlayResume()
            scheduler.runCurrent()
            assertGuides()
        }
        val target = replayAt + 5000 + pauseMs
        advance(target - 801 - scheduler.currentTime)
        assertGuides()
        advance(1)
        assertGuides(0 to 2)
        assertEquals(target, guides[0 to 2])
        assertTrue("A sounded pad must never be guided again", guideHistory.all { it.first == 0 to 2 })
        advance(800)
        assertGuides()
        assertEquals("Guide playback stays silent", 2, sounds.size)
        assertTrue(vm.autoPlayRunner!!.active)
        advance(5000)
        // The loop dispatches onEnd on its next tick after settling the final delay.
        advance(1)
        assertFalse("The trailing delay ends at the original song deadline", vm.autoPlayRunner!!.active)
        assertEquals(PlayMode.None, vm.playMode)
    }

    @Test fun timedGuideAfterStepReplayKeepsTheSongPosition() = timedGuideAfterReplay(0)
    @Test fun timedGuideAfterStepReplayAndPauseKeepsTheSongPosition() = timedGuideAfterReplay(3000)

    private fun returningToSteps(chainChange: Boolean, deliverFirst: Boolean) {
        start("on 1 1\non 2 1\ndelay 20\non 3 1\ndelay 5000\n" +
            (if (chainChange) "chain 2\n" else "") + "on 1 1\n")
        assertGuides(0 to 0, 1 to 0, 2 to 0)
        press(0)
        assertGuides(1 to 0, 2 to 0)
        vm.switchPlayMode(PlayMode.AutoPlay)
        if (deliverFirst) {
            scheduler.runCurrent()
            assertEquals(listOf(0, 1), sounds.map { it.x })
            assertGuides()
        }
        vm.switchPlayMode(PlayMode.StepPractice)
        advance(1)
        val pending = if (deliverFirst) listOf(2) else listOf(1, 2)
        assertGuides(*pending.map { it to 0 }.toTypedArray())
        pending.forEach { press(it) }
        if (chainChange) {
            assertGuides()
            assertEquals(Channel.GUIDE, vm.channelManager.get(-1, PlayActivityViewModel.CHAIN_INDEX_OFFSET + 1)?.channel)
            vm.selectChain(1)
            advance(1)
        }
        assertGuides(0 to 0)
        press(0)
        advance(1)
        assertFalse("Pressing the last step ends practice", vm.autoPlayRunner!!.active)
        assertGuides()
        assertEquals("Every input must request its light too", sounds, lights)
        val newRunAt = scheduler.currentTime
        sounds.clear(); lights.clear()
        vm.switchPlayMode(PlayMode.AutoPlay)
        scheduler.runCurrent()
        assertOutputs(Output(0, 0, 0, newRunAt), Output(0, 1, 0, newRunAt))
        advance(20)
        assertEquals(listOf(0, 1, 2), sounds.map { it.x })
        advance(5000)
        assertEquals("The earlier preparation cannot suppress the next chain's first pad", listOf(0, 1, 2, 0), sounds.map { it.x })
        assertEquals(if (chainChange) 1 else 0, sounds.last().chain)
        assertEquals(sounds, lights)
        advance(1)
        assertFalse(vm.autoPlayRunner!!.active)
    }

    @Test fun immediateReturnRestoresEveryUnplayedStep() = returningToSteps(false, false)
    @Test fun returnBeforeReplayFinishesRestoresRemainingSteps() = returningToSteps(false, true)
    @Test fun immediateReturnAcrossAChainWaitDoesNotReusePreparation() = returningToSteps(true, false)
    @Test fun returnAfterPartialReplayAcrossAChainWaitDoesNotReusePreparation() = returningToSteps(true, true)

    private fun interruptionBeforeReplay(away: Long, finalGroup: Boolean) {
        start("on 1 1\ndelay 5000\non 2 1\non 3 1\n" + if (finalGroup) "" else "delay 5000\non 1 2\n")
        press(0)
        assertGuides(1 to 0, 2 to 0)
        press(1)
        assertGuides(2 to 0)
        vm.interruptPlayback()
        scheduler.runCurrent()
        assertGuides()
        val progress = vm.autoPlayRunner!!.progress
        advance(away)
        vm.audioFocusPolicy.onFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        scheduler.runCurrent()
        assertGuides()
        assertTrue(vm.autoPlayRunner!!.suspended)
        assertEquals(progress, vm.autoPlayRunner!!.progress)
        assertEquals(2, sounds.size)
        vm.autoPlayResume()
        scheduler.runCurrent()
        assertGuides(2 to 0)
        val replayAt = scheduler.currentTime
        vm.switchPlayMode(PlayMode.AutoPlay)
        scheduler.runCurrent()
        assertOutputs(Output(0, 0, 0, 1), Output(0, 1, 0, 2), Output(0, 2, 0, replayAt))
        assertGuides()
        if (!finalGroup) {
            advance(4999)
            assertEquals(3, sounds.size)
            advance(1)
            assertOutputs(Output(0, 0, 0, 1), Output(0, 1, 0, 2), Output(0, 2, 0, replayAt),
                Output(0, 0, 1, replayAt + 5000))
        }
        advance(1)
        assertFalse(vm.autoPlayRunner!!.active)
        assertEquals(PlayMode.None, vm.playMode)
    }

    @Test fun shortInterruptionKeepsOnlyThePendingPad() = interruptionBeforeReplay(1000, false)
    @Test fun longInterruptionKeepsOnlyThePendingPad() = interruptionBeforeReplay(10000, false)
    @Test fun shortInterruptionBeforeTheFinalGroupEndsAfterReplay() = interruptionBeforeReplay(1000, true)
    @Test fun longInterruptionBeforeTheFinalGroupEndsAfterReplay() = interruptionBeforeReplay(10000, true)

    private fun manualPadWhileInterrupted(mode: PlayMode, controller: Boolean) {
        start("on 1 1\ndelay 5000\non 2 1\ndelay 5000\n")
        if (mode != PlayMode.StepPractice) {
            vm.switchPlayMode(mode)
            advance(1000)
        }
        vm.scbFeedbackLight.setChecked(true)
        vm.interruptPlayback()
        scheduler.runCurrent()
        val runner = vm.autoPlayRunner!!
        val progress = runner.progress
        val before = sounds.size
        guideHistory.clear()
        vm.audioFocusPolicy.onFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        if (controller) vm.controllerPadTouch(0, 0, true) else vm.padTouch(0, 0, true)
        scheduler.runCurrent()
        assertEquals("The manual press sounds while the song waits", before + 1, sounds.size)
        assertEquals(sounds, lights)
        assertEquals(Channel.PRESSED, vm.channelManager.get(0, 0)?.channel)
        if (controller) vm.controllerPadTouch(0, 0, false) else vm.padTouch(0, 0, false)
        advance(6000)
        assertTrue(runner.suspended)
        assertFalse(vm.isAutoPlayPlaying)
        assertEquals(mode, vm.playMode)
        assertEquals(progress, runner.progress)
        assertEquals(before + 1, sounds.size)
        assertGuides()
        assertTrue("Manual input must not restore even a transient guide", guideHistory.isEmpty())
        vm.autoPlayResume()
        scheduler.runCurrent()
        if (mode == PlayMode.StepPractice) {
            assertGuides(0 to 0)
            press(0)
            assertGuides(1 to 0)
        } else {
            val count = sounds.size
            advance(3999)
            assertEquals(count, sounds.size)
            advance(1)
            if (mode == PlayMode.AutoPlay) assertEquals(1, sounds.last().x)
            else assertEquals(count, sounds.size)
        }
    }

    @Test fun screenPadSoundsWithoutResumingInterruptedAutoplay() = manualPadWhileInterrupted(PlayMode.AutoPlay, false)
    @Test fun controllerPadSoundsWithoutResumingInterruptedAutoplay() = manualPadWhileInterrupted(PlayMode.AutoPlay, true)
    @Test fun screenPadSoundsWithoutAdvancingInterruptedSteps() = manualPadWhileInterrupted(PlayMode.StepPractice, false)
    @Test fun controllerPadSoundsWithoutAdvancingInterruptedSteps() = manualPadWhileInterrupted(PlayMode.StepPractice, true)
    @Test fun screenPadSoundsWithoutRestoringInterruptedGuides() = manualPadWhileInterrupted(PlayMode.GuidePlay, false)
    @Test fun controllerPadSoundsWithoutRestoringInterruptedGuides() = manualPadWhileInterrupted(PlayMode.GuidePlay, true)

}
