package com.kimjisub.launchpad.unipack.runner

import android.os.SystemClock
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoPlayRunnerRestartTest {
    @Test fun replacementWaitsForOldCleanupAndKeepsItsGuides() {
        val oldClock = TestCoroutineScheduler()
        val newClock = TestCoroutineScheduler()
        val oldScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(oldClock))
        val newScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(newClock))
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } returns 0L
        val pack = mockk<UniPack>(relaxed = true)
        every { pack.autoPlayTable } returns AutoPlay(arrayListOf(
            AutoPlay.Element.On(0, 0, 0, 1), AutoPlay.Element.Delay(5000)))
        var starts = 0
        var ends = 0
        val guides = mutableSetOf<Pair<Int, Int>>()
        val listener = mockk<AutoPlayRunner.Listener>(relaxed = true)
        every { listener.onStart() } answers { starts++ }
        every { listener.onEnd(any()) } answers { ends++ }
        every { listener.onGuidePadOn(any(), any(), any()) } answers { guides.add(firstArg<Int>() to secondArg<Int>()) }
        every { listener.onGuidePadOff(any(), any()) } answers { guides.remove(firstArg<Int>() to secondArg<Int>()) }
        every { listener.onRemoveGuide() } answers { guides.clear() }
        val runner = AutoPlayRunner(pack, listener, ChainObserver())
        val scopeField = runner.javaClass.getDeclaredField("scope").apply { isAccessible = true }
        try {
            runner.practiceGuide = true
            runner.stepMode = true
            runner.playmode = false
            scopeField.set(runner, oldScope)
            runner.launch()
            oldClock.runCurrent()
            assertEquals(setOf(0 to 0), guides)
            runner.stop()
            scopeField.set(runner, newScope)
            runner.launch()
            newClock.runCurrent()
            assertEquals("A new run cannot initialize shared state before old cleanup", 1, starts)
            // Cancelling a replacement that is still waiting must not bypass the first run.
            runner.stop()
            runner.launch()
            newClock.runCurrent()
            assertEquals(1, starts)
            oldClock.runCurrent()
            newClock.runCurrent()
            assertEquals(2, starts)
            assertEquals("The old run cannot publish completion for the replacement", 0, ends)
            assertEquals(setOf(0 to 0), guides)
        } finally {
            runner.stop()
            oldClock.runCurrent()
            newClock.runCurrent()
            oldScope.cancel()
            newScope.cancel()
            unmockkStatic(SystemClock::class)
        }
    }
}
