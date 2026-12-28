package com.kimjisub.launchpad.unipack.runner

import android.os.SystemClock
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import com.kimjisub.launchpad.unipack.struct.LedAnimation.LedEvent
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Releases clear a pad's finished files without clearing another input that is still running. */
class LedRunnerReleaseOwnershipTest {
	private var clock = 1000L
	private val events = mutableListOf<String>()
	private lateinit var runner: LedRunner
	private val chain = ChainObserver().apply { range = 0..1 }
	private val tick = LedRunner::class.java.getDeclaredMethod("loop").apply { isAccessible = true }

	@Before fun setUp() {
		mockkStatic(SystemClock::class)
		every { SystemClock.elapsedRealtime() } answers { clock }
	}

	@After fun tearDown() {
		if (this::runner.isInitialized) runner.stop()
		unmockkStatic(SystemClock::class)
	}

	private fun setUpRunner(first: LedAnimation, later: LedAnimation) {
		val pack = mockk<UniPack>(relaxed = true)
		every { pack.buttonX } returns 8
		every { pack.buttonY } returns 8
		every { pack.ledGet(any(), any(), any()) } returnsMany listOf(first, later)
		runner = LedRunner(pack, object : LedRunner.Listener {
			override fun onPadLedTurnOn(x: Int, y: Int, color: Int, velocity: Int) { events += "on $x,$y" }
			override fun onPadLedTurnOff(x: Int, y: Int) { events += "off $x,$y" }
			override fun onChainLedTurnOn(c: Int, color: Int, velocity: Int) { events += "chain on $c" }
			override fun onChainLedTurnOff(c: Int) { events += "chain off $c" }
			override fun onChainChange(c: Int) {}
		}, chain)
		// Keep event dispatch active while driving each real runner tick at a controlled time.
		LedRunner::class.java.getDeclaredField("job").apply { isAccessible = true }.set(runner, Job())
	}

	private fun once(x: Int = 1, y: Int = 1) = LedAnimation(arrayListOf(LedEvent.On(x, y)), 1, 0)
	private fun loop() = LedAnimation(arrayListOf(LedEvent.On(3, 3), LedEvent.Delay(100000)), 0, 0)
	private fun runAt(at: Long) { clock = at; tick.invoke(runner) }

	private fun firstFileFinishes(x: Int = 1, y: Int = 1) {
		setUpRunner(once(x, y), loop())
		runner.eventOn(0, 0, owner = "player")
		runAt(1000)
		clock = 1050; runner.eventOff(0, 0, owner = "player")
		runAt(1050)
	}

	@Test fun releasingTheLaterLoopClearsTheFinishedFilesPadLight() {
		firstFileFinishes()
		clock = 1100; runner.eventOn(0, 0, owner = "player"); runAt(1100)
		clock = 1150; runner.eventOff(0, 0, owner = "player"); runAt(1150)
		assertEquals(listOf("on 1,1", "on 3,3", "off 1,1", "off 3,3"), events)
	}

	@Test fun releasingTheLaterLoopClearsTheFinishedFilesChainLight() {
		firstFileFinishes(-1, 0)
		clock = 1100; runner.eventOn(0, 0, owner = "player"); runAt(1100)
		clock = 1150; runner.eventOff(0, 0, owner = "player"); runAt(1150)
		assertTrue(events.toString(), events.contains("chain off 0"))
	}

	@Test fun clearingTheLaterInputAlsoClearsFinishedFilesOnTheSamePadAndChain() {
		firstFileFinishes()
		clock = 1100; runner.eventOn(0, 0, owner = "autoplay"); runAt(1100)
		runner.clearOwner("autoplay")
		assertEquals(listOf("on 1,1", "on 3,3", "off 1,1", "off 3,3"), events)
	}

	@Test fun clearingAnInputBeforeItsFirstTickKeepsTheOtherInputsRunningLight() {
		setUpRunner(LedAnimation(arrayListOf(LedEvent.On(1, 1), LedEvent.Delay(100000)), 0, 0), loop())
		runner.eventOn(0, 0, owner = "player"); runAt(1000)
		clock = 1100; runner.eventOn(0, 0, owner = "autoplay")
		runner.clearOwner("autoplay")
		assertEquals(listOf("on 1,1"), events)
	}

	@Test fun releaseOnAnotherChainKeepsTheEarlierChainsFinishedLight() {
		firstFileFinishes()
		chain.value = 1
		clock = 1100; runner.eventOn(0, 0, owner = "player"); runAt(1100)
		clock = 1150; runner.eventOff(0, 0, owner = "player"); runAt(1150)
		assertEquals(listOf("on 1,1", "on 3,3", "off 3,3"), events)
	}

	@Test fun releaseOnAnotherPadKeepsTheEarlierPadsFinishedLight() {
		firstFileFinishes()
		clock = 1100; runner.eventOn(1, 0, owner = "player"); runAt(1100)
		clock = 1150; runner.eventOff(1, 0, owner = "player"); runAt(1150)
		assertEquals(listOf("on 1,1", "on 3,3", "off 3,3"), events)
	}
}
