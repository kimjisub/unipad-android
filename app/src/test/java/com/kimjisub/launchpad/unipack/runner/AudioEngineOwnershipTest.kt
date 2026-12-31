package com.kimjisub.launchpad.unipack.runner

import com.kimjisub.launchpad.unipack.runner.PackPreviewTest.Companion.delay
import com.kimjisub.launchpad.unipack.runner.PackPreviewTest.Companion.on
import com.kimjisub.launchpad.unipack.runner.PackPreviewTest.Companion.pack
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.struct.Sound
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The preview and a play screen never drive the shared engine at once: neither's late release lands on
 * the other's output or sounds, in whichever order they are asked for.
 */
class AudioEngineOwnershipTest {

	private val stream = Executors.newSingleThreadExecutor()
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

	@After
	fun tearDown() {
		scope.cancel()
		stream.shutdownNow()
	}

	private fun awaitStream() {
		val done = CountDownLatch(1)
		stream.execute { done.countDown() }
		assertTrue(done.await(5, TimeUnit.SECONDS))
	}

	private fun playPack(): UniPack {
		val table = Array(1) { Array(8) { arrayOfNulls<ArrayDeque<Sound>>(8) } }
		for (i in 0 until 3) table[0][0][i] = ArrayDeque(listOf(Sound(File("/pack/sounds/$i.wav"), 0L)))
		return mockk<UniPack>(relaxed = true).also {
			every { it.chain } returns 1
			every { it.buttonX } returns 8
			every { it.buttonY } returns 8
			every { it.soundTable } returns table
			every { it.getPathString() } returns "/pack"
		}
	}

	private fun runner(engine: SoundRunner.Engine, ownership: AudioEngineOwnership, pack: UniPack = playPack(), done: CountDownLatch = CountDownLatch(1)) =
		SoundRunner(pack, ChainObserver().apply { range = 0 until 1 }, object : SoundRunner.LoadingListener {
			override fun onStart(soundCount: Int) {}
			override fun onProgressTick() {}
			override fun onEnd() = done.countDown()
			override fun onException(throwable: Throwable) = done.countDown()
		}, scope, engine, stream, ownership)

	private fun firstSoundLatch() = CountDownLatch(1)

	@Test
	fun openingAPlayScreenStopsThePreviewAndItsReleaseComesBeforeThePlayScreensStart() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		val heard = firstSoundLatch()
		val preview = PackPreview(PreviewTimeline.of(pack(listOf(on(0), delay(5_000), on(1))), 10_000), engine, object : PackPreview.Listener {
			override fun onFirstSound() = heard.countDown()
			override fun onFinished() {}
		}, ownership, stream, lengthMs = 10_000)
		preview.start()
		assertTrue(heard.await(5, TimeUnit.SECONDS))
		engine.events.clear()

		val done = CountDownLatch(1)
		runner(engine, ownership, done = done)
		assertTrue(done.await(5, TimeUnit.SECONDS))
		awaitStream()
		// The preview's sound is let go before the play screen opens its output and loads its own.
		val release = engine.events.indexOf("unload 0.wav")
		val start = engine.events.indexOf("start")
		assertTrue(engine.events.toString(), release in 0 until start)
		assertEquals(1, engine.plays.size)
	}

	@Test
	fun aPreviewChosenWhileThePlayScreenIsStillClosingWaitsForItsRelease() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		val done = CountDownLatch(1)
		val r = runner(engine, ownership, done = done)
		assertTrue(done.await(5, TimeUnit.SECONDS))
		awaitStream()
		engine.events.clear()

		// Back on the main screen a pack is chosen before the play screen's runner was destroyed.
		val heard = firstSoundLatch()
		val preview = PackPreview(PreviewTimeline.of(pack(listOf(on(0))), 10_000), engine, object : PackPreview.Listener {
			override fun onFirstSound() = heard.countDown()
			override fun onFinished() {}
		}, ownership, stream, lengthMs = 300)
		preview.start()
		Thread.sleep(200)
		awaitStream()
		assertFalse("the preview played over the play screen", heard.count == 0L)
		assertTrue(engine.events.toString(), engine.events.none { it == "start" })

		r.destroy()
		assertTrue(heard.await(5, TimeUnit.SECONDS))
		// The play screen's release (unloadAll, stop) ran before the preview opened its output again.
		val unloadAll = engine.events.indexOf("unloadAll")
		val start = engine.events.lastIndexOf("start")
		assertTrue(engine.events.toString(), unloadAll in 0 until start)
		assertTrue(engine.events.indexOf("load 0.wav") > unloadAll)
	}

	@Test
	fun quickChoicesOneAfterAnotherLeaveOnlyTheLastPreviewSounding() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		val previews = (0 until 5).map { i ->
			PackPreview(PreviewTimeline.of(pack(listOf(on(i), delay(1_000), on(i))), 10_000), engine, object : PackPreview.Listener {
				override fun onFinished() {}
			}, ownership, stream, lengthMs = 600)
		}
		previews.forEachIndexed { i, p ->
			p.start()
			if (i < previews.lastIndex) p.stop(null)
		}
		Thread.sleep(400)
		awaitStream()
		// An earlier choice may have sounded for the moment before its stop, but its voice was stopped.
		val plays = engine.plays.toList()
		assertEquals(plays.toString(), 1, plays.count { it == "4.wav" })
		plays.withIndex().filter { it.value != "4.wav" }.forEach { (i, name) ->
			assertTrue("$name kept playing", (i + 1) in engine.stoppedKeys)
		}
		assertTrue((plays.indexOf("4.wav") + 1) !in engine.stoppedKeys)
		previews.last().stop(null)
		awaitStream()
		assertFalse(engine.open)
	}

	@Test
	fun thePlayScreenUsesTheSoundsThePreviewHandedOverWithoutDecodingThemAgain() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		val heard = firstSoundLatch()
		val preview = PackPreview(PreviewTimeline.of(pack(listOf(on(0), delay(5_000), on(1))), 10_000), engine, object : PackPreview.Listener {
			override fun onFirstSound() = heard.countDown()
			override fun onFinished() {}
		}, ownership, stream, lengthMs = 10_000)
		preview.start()
		assertTrue(heard.await(5, TimeUnit.SECONDS))
		preview.stop("/pack")
		val pack = playPack()
		val done = CountDownLatch(1)
		runner(engine, ownership, pack, done)
		assertTrue(done.await(5, TimeUnit.SECONDS))
		// 0.wav was loaded once, by the preview; the play screen loaded only the other two.
		assertEquals(listOf("load 0.wav", "load 1.wav", "load 2.wav"), engine.events.filter { it.startsWith("load") })
		val ids = pack.soundTable!![0][0].take(3).map { it!!.first().id }
		assertEquals(listOf(0, 1, 2), ids)
		assertTrue(engine.unloaded.isEmpty())
	}

	@Test
	fun soundsHandedOverForAnotherPackAreReleased() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		val heard = firstSoundLatch()
		val preview = PackPreview(PreviewTimeline.of(pack(listOf(on(0))), 10_000), engine, object : PackPreview.Listener {
			override fun onFirstSound() = heard.countDown()
			override fun onFinished() {}
		}, ownership, stream, lengthMs = 10_000)
		preview.start()
		assertTrue(heard.await(5, TimeUnit.SECONDS))
		preview.stop("/another")
		val done = CountDownLatch(1)
		runner(engine, ownership, done = done)
		assertTrue(done.await(5, TimeUnit.SECONDS))
		assertEquals(listOf(0), engine.unloaded.toList())
		assertEquals(4, engine.events.count { it.startsWith("load") })
	}

	private fun handedOverPreview(engine: PackPreviewTest.PreviewEngine, ownership: AudioEngineOwnership, packPath: String = "/pack") {
		val heard = firstSoundLatch()
		val preview = PackPreview(PreviewTimeline.of(pack(listOf(on(0), delay(5_000), on(1))), 10_000), engine, object : PackPreview.Listener {
			override fun onFirstSound() = heard.countDown()
			override fun onFinished() {}
		}, ownership, stream, lengthMs = 10_000)
		preview.start()
		assertTrue(heard.await(5, TimeUnit.SECONDS))
		// The first sound can play before the second (read five seconds ahead) is prepared; a stop in
		// between rightly drops the second unloaded, so the callers' "both released" needs it loaded first.
		awaitEvent(engine, "load 1.wav")
		preview.stop(packPath)
		awaitStream()
		assertTrue(engine.open)
	}

	private fun awaitEvent(engine: PackPreviewTest.PreviewEngine, event: String) {
		val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
		while (event !in engine.events) {
			assertTrue("$event never came: ${engine.events}", System.nanoTime() < deadline)
			Thread.sleep(1)
		}
	}

	@Test
	fun whatAPlayScreenLeftWhileLoadingNeverTookIsReleasedOnReturn() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		handedOverPreview(engine, ownership)
		// Back pressed while the pack was still being read: no runner was ever made.
		ownership.releaseUnclaimed(engine, stream)
		awaitStream()
		assertFalse("the output stayed open on the main screen", engine.open)
		// Both sounds the preview prepared (it reads five seconds ahead), each released once.
		assertEquals(listOf(0, 1), engine.unloaded.sorted())
		assertEquals(null, ownership.takeHandover())
	}

	@Test
	fun aPlayScreenWhoseOutputNeverOpenedReleasesWhatThePreviewHandedIt() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		handedOverPreview(engine, ownership)
		engine.startRefused = true
		val done = CountDownLatch(1)
		val r = runner(engine, ownership, done = done)
		assertTrue(done.await(5, TimeUnit.SECONDS))
		r.destroy()
		awaitStream()
		assertFalse("the output stayed open", engine.open)
		// Both sounds the preview prepared (it reads five seconds ahead), each released once.
		assertEquals(listOf(0, 1), engine.unloaded.sorted())
	}

	@Test
	fun nothingIsReleasedWhileAPlayScreenHoldsTheEngine() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		handedOverPreview(engine, ownership)
		val done = CountDownLatch(1)
		val r = runner(engine, ownership, done = done)
		assertTrue(done.await(5, TimeUnit.SECONDS))
		awaitStream()
		engine.events.clear()
		ownership.releaseUnclaimed(engine, stream)
		awaitStream()
		assertTrue(engine.open)
		assertTrue(engine.events.toString(), engine.events.isEmpty())
		r.destroy()
		awaitStream()
		assertFalse(engine.open)
	}

	@Test
	fun aPlayScreenThatFailsWhileOpeningGivesTheEngineBackToTheNextPreview() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		handedOverPreview(engine, ownership)
		val broken = mockk<UniPack>(relaxed = true).also {
			every { it.chain } returns 1
			every { it.buttonX } returns 8
			every { it.buttonY } returns 8
			every { it.soundTable } throws IllegalStateException("sound table read failed")
			every { it.getPathString() } returns "/pack"
		}
		val failure = runCatching { runner(engine, ownership, broken) }.exceptionOrNull()
		assertTrue(failure is IllegalStateException)
		awaitStream()
		// What the preview handed to it is released, and so is the output it left open.
		assertEquals(listOf(0, 1), engine.unloaded.sorted())
		assertFalse(engine.open)
		// A later preview is not left waiting for a play screen that never came.
		val heard = firstSoundLatch()
		val next = PackPreview(PreviewTimeline.of(pack(listOf(on(0))), 10_000), engine, object : PackPreview.Listener {
			override fun onFirstSound() = heard.countDown()
			override fun onFinished() {}
		}, ownership, stream, lengthMs = 10_000)
		next.start()
		assertTrue("the preview waited for a play screen that failed to open", heard.await(5, TimeUnit.SECONDS))
		next.stop(null)
		awaitStream()
	}

	@Test
	fun aLateReleaseOfOnePacksPlayScreenKeepsWhatWasHandedToTheNextPack() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		// Play screen A was left while loading; on the main screen B was chosen and played, and only then
		// does A's screen release what was left for it.
		handedOverPreview(engine, ownership, packPath = "/b")
		ownership.releaseUnclaimed(engine, stream, forPack = "/a")
		awaitStream()
		assertTrue("B's output was closed", engine.open)
		assertTrue(engine.unloaded.isEmpty())
		assertEquals("/b", ownership.takeHandover()?.packPath)
	}

	@Test
	fun aLateReleaseStillLetsGoOfWhatWasHandedToItsOwnPack() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		handedOverPreview(engine, ownership, packPath = "/a")
		ownership.releaseUnclaimed(engine, stream, forPack = "/a")
		awaitStream()
		assertFalse(engine.open)
		assertEquals(listOf(0, 1), engine.unloaded.sorted())
		assertEquals(null, ownership.takeHandover())
	}

	@Test
	fun aClosingPlayScreenOfAnotherPackKeepsTheHandoverForTheNextPack() {
		val engine = PackPreviewTest.PreviewEngine()
		val ownership = AudioEngineOwnership()
		// Play screen A never opened its output; it is destroyed late, after B was chosen and played.
		engine.startRefused = true
		val pathA = mockk<UniPack>(relaxed = true).also {
			every { it.chain } returns 1
			every { it.buttonX } returns 8
			every { it.buttonY } returns 8
			every { it.soundTable } returns Array(1) { Array(8) { arrayOfNulls<ArrayDeque<Sound>>(8) } }
			every { it.getPathString() } returns "/a"
		}
		val done = CountDownLatch(1)
		val a = runner(engine, ownership, pathA, done)
		assertTrue(done.await(5, TimeUnit.SECONDS))
		engine.startRefused = false
		awaitStream()
		val gate = CountDownLatch(1)
		stream.execute { gate.await() }
		a.destroy()
		ownership.handOver("/b", mapOf("/b/sounds/0.wav" to 7))
		gate.countDown()
		awaitStream()
		assertTrue(engine.unloaded.toString(), 7 !in engine.unloaded)
		assertEquals("/b", ownership.takeHandover()?.packPath)
	}
}
