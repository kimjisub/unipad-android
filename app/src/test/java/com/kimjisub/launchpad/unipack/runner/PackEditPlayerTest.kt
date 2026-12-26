package com.kimjisub.launchpad.unipack.runner

import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.edit.AutoPlayDocument
import com.kimjisub.launchpad.unipack.edit.DraftReading
import com.kimjisub.launchpad.unipack.edit.InfoDocument
import com.kimjisub.launchpad.unipack.edit.KeySoundDocument
import com.kimjisub.launchpad.unipack.edit.PackDraft
import com.kimjisub.launchpad.unipack.edit.PackSounds
import com.kimjisub.launchpad.unipack.edit.PackText
import com.kimjisub.launchpad.unipack.edit.PadPlace
import com.kimjisub.launchpad.unipack.SoundFileIndex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The editor's sounds: heard as soon as they are ready, and never at the cost of another screen's engine. */
class PackEditPlayerTest {
	private val stream = Executors.newSingleThreadExecutor()
	private val ownership = AudioEngineOwnership()
	private val engine = PackPreviewTest.PreviewEngine(unreadable = setOf("broken.wav"))
	private val unplayable = CopyOnWriteArrayList<String>()
	private var now = 0L
	private val players = ArrayList<PackEditPlayer>()

	private fun player(engine: SoundRunner.Engine = this.engine, budget: Long = PackEditPlayer.BUDGET_BYTES) =
		PackEditPlayer(engine, stream, ownership, budget, clockMs = { now }, onUnplayable = { unplayable += it.name }).also(players::add)

	@After
	fun close() {
		players.forEach { it.release() }
		stream.shutdown()
		assertTrue(stream.awaitTermination(5, TimeUnit.SECONDS))
	}

	private fun file(name: String) = File("/pack/$name")
	private fun eventually(what: String, condition: () -> Boolean) {
		val end = System.nanoTime() + 5_000_000_000
		while (!condition()) {
			assertTrue("$what: ${engine.events}", System.nanoTime() < end)
			Thread.sleep(2)
		}
	}
	private fun awaitStream() = stream.submit {}.get(5, TimeUnit.SECONDS)

	@Test
	fun aPressBeforeItsSoundIsReadyPlaysOnceItIs() {
		val player = player()
		player.press(1, file("a.wav"), 0)
		player.resume()
		eventually("played") { engine.plays == listOf("a.wav") }
		player.press(1, file("a.wav"), 0)
		assertEquals(listOf("a.wav", "a.wav"), engine.plays)
		assertEquals("The first voice of the pad is stopped", listOf(1), engine.stoppedKeys)
		assertEquals("A sound is loaded once", 1, engine.events.count { it == "load a.wav" })
	}

	@Test
	fun aPressWaitingTooLongIsNotHeardLater() {
		engine.decodeGate = CountDownLatch(1)
		val player = player()
		player.resume()
		player.press(1, file("a.wav"), 0)
		assertTrue(engine.decodeEntered.await(5, TimeUnit.SECONDS))
		now += PackEditPlayer.LATE_LIMIT_MS + 1
		engine.decodeGate!!.countDown()
		eventually("ready") { player.settled(listOf(file("a.wav"))) }
		assertTrue(engine.plays.isEmpty())
	}

	@Test
	fun aRepeatingSoundLetGoBeforeItIsReadyStaysSilent() {
		engine.decodeGate = CountDownLatch(1)
		val player = player()
		player.resume()
		player.press(1, file("a.wav"), -1)
		player.press(2, file("b.wav"), 0)
		player.release(1)
		player.release(2)
		engine.decodeGate!!.countDown()
		eventually("played") { engine.plays == listOf("b.wav") }
		player.press(3, file("b.wav"), -1)
		player.release(3)
		assertEquals(listOf(2), engine.stoppedKeys)
	}

	@Test
	fun aSoundThatCannotBeReadIsToldOnce() {
		val player = player()
		player.resume()
		player.prepare(listOf(file("broken.wav"), file("a.wav")))
		eventually("settled") { player.settled(listOf(file("broken.wav"), file("a.wav"))) }
		player.press(1, file("broken.wav"), 0)
		assertEquals(listOf("broken.wav"), unplayable)
		assertTrue(engine.plays.isEmpty())
	}

	@Test
	fun lessNeededSoundsMakeRoomForAPressedOne() {
		// One sound takes 4410 frames of 2 channels at 44.1 kHz, counted at 48 kHz: 19200 bytes.
		val player = player(budget = 40_000)
		player.resume()
		player.prepare(listOf(file("a.wav"), file("b.wav"), file("c.wav")))
		eventually("the first two fit") { player.settled(listOf(file("a.wav"), file("b.wav"), file("c.wav"))) }
		assertEquals(2, engine.events.count { it.startsWith("load") })
		player.press(1, file("c.wav"), 0)
		eventually("pressed") { engine.plays == listOf("c.wav") }
		assertTrue(engine.events.toString(), engine.events.contains("unload b.wav"))
		assertFalse(engine.events.contains("unload a.wav"))
	}

	@Test
	fun hidingTheScreenClosesTheOutputAndStopsDecoding() {
		engine.decodeGate = CountDownLatch(1)
		val player = player()
		player.resume()
		player.prepare(listOf(file("a.wav")))
		assertTrue(engine.decodeEntered.await(5, TimeUnit.SECONDS))
		player.pause()
		awaitStream()
		assertFalse(engine.open)
		Thread.sleep(30) // The decoder looks whether it should stop every 5 ms.
		engine.decodeGate!!.countDown()
		Thread.sleep(30)
		assertFalse("Nothing is loaded while hidden", engine.events.any { it.startsWith("load") })
		player.resume()
		eventually("loaded again") { player.settled(listOf(file("a.wav"))) }
	}

	@Test
	fun aPreviewStopsForTheEditorAndWaitsUntilItHasGivenTheEngineBack() {
		var stopped = false
		ownership.previewStarting { stopped = true }
		val player = player()
		assertTrue(stopped)
		player.resume()
		player.press(1, file("a.wav"), 0)
		eventually("played") { engine.plays.isNotEmpty() }
		var opened = false
		stream.submit { ownership.whenNoPlayScreen { opened = true } }.get()
		assertFalse(opened)
		player.release()
		awaitStream()
		assertTrue(opened)
		assertFalse(engine.open)
		assertTrue(engine.events.contains("unload a.wav"))
		player.press(1, file("a.wav"), 0)
		assertEquals(1, engine.plays.size)
	}

	@Test
	fun soundsAPreviewLeftAreLetGo() {
		engine.names[0] = "left.wav"
		ownership.handOver("/other", mapOf("/other/left.wav" to 0))
		val player = player()
		player.resume()
		awaitStream()
		assertTrue(engine.events.contains("unload left.wav"))
	}

	@Test
	fun anOutputThatDoesNotOpenKeepsTheEditorSilentAndAlive() {
		val refusing = PackPreviewTest.PreviewEngine().apply { startRefused = true }
		val player = player(refusing)
		player.resume()
		player.press(1, file("a.wav"), 0)
		awaitStream()
		Thread.sleep(30)
		assertTrue(refusing.plays.isEmpty())
	}

	// Playback

	private val grid = PackGrid(2, 2, 2)
	private val sounds = PackSounds(SoundFileIndex(emptyList()), emptyList())

	private fun reading(keySound: String, autoPlay: String): DraftReading {
		val names = keySound.lines().mapNotNull { it.split(' ').getOrNull(3) }
		return DraftReading(
			PackDraft(
				InfoDocument(PackText.of("")), KeySoundDocument(PackText.of(keySound), grid),
				AutoPlayDocument.of(autoPlay, grid), names.associateWith(::file),
			),
			sounds, grid,
		)
	}

	private fun record(reading: DraftReading, from: Int): List<Int> = runBlocking(Dispatchers.Default) {
		val heard = CopyOnWriteArrayList<Int>()
		val player = PackEditPlayer(engine, stream, ownership).also(players::add)
		player.resume()
		PackEditPlayback(reading, reading.autoPlay!!, player).play(from) { heard += it }
		heard
	}

	@Test
	fun playingFromAStepPlaysItsTurnOfTheSoundsAndFollowsChainMoves() {
		val reading = reading("1 1 1 a.wav\n1 1 1 b.wav 1 2\n2 1 1 c.wav\n", "t 1 1\nd 20\nt 1 1\nd 150\nt 1 1\n")
		assertEquals(listOf(1, 2), record(reading, from = 1))
		assertEquals(listOf("b.wav", "c.wav"), engine.plays)
	}

	@Test
	fun aHeldSoundEndsAtItsReleaseOnWhateverChain() {
		val reading = reading("1 1 1 a.wav 0\n", "o 1 1\nd 10\nc 2\nd 10\nf 1 1\n")
		record(reading, from = 0)
		assertEquals(listOf("a.wav"), engine.plays)
		assertEquals(listOf(1), engine.stoppedKeys)
	}

	@Test
	fun cancellingEndsTheSongAtOnce() = runBlocking {
		val reading = reading("1 1 1 a.wav\n", "t 1 1\nd 60000\nt 1 1\n")
		val player = PackEditPlayer(engine, stream, ownership).also(players::add)
		player.resume()
		val started = CompletableDeferred<Unit>()
		val job = launch(Dispatchers.Default) { PackEditPlayback(reading, reading.autoPlay!!, player).play(0) { started.complete(Unit) } }
		started.await()
		job.cancelAndJoin()
		assertEquals(listOf("a.wav"), engine.plays)
	}

	/** Stop is pressed on the main thread while the song's thread is already at its next press. */
	@Test
	fun nothingIsPressedAfterTheSongWasStopped() = runBlocking(Dispatchers.Default) {
		val reading = reading("1 1 1 a.wav\n", "t 1 1\nt 1 1\nt 1 1\n")
		val player = PackEditPlayer(engine, stream, ownership).also(players::add)
		player.resume()
		val playback = PackEditPlayback(reading, reading.autoPlay!!, player)
		playback.play(0) { step -> if (step == 1) playback.stop() }
		assertEquals(listOf("a.wav"), engine.plays)
	}

	@Test
	fun aPadRestartsOnItsOwnChainAndALoopEndsWithAnyNewPress() {
		val player = player()
		player.resume()
		player.prepare(listOf(file("a.wav"), file("b.wav")))
		eventually("ready") { player.settled(listOf(file("a.wav"), file("b.wav"))) }
		val pads = EditPads(player)
		pads.press(PadPlace(0, 0, 0), file("a.wav"), 0)
		pads.press(PadPlace(1, 0, 0), file("b.wav"), -1)
		assertTrue("A one-shot on another chain rings on", engine.stoppedKeys.isEmpty())
		pads.press(PadPlace(0, 0, 0), file("a.wav"), 0)
		assertEquals("The loop ends, and the pad's own sound restarts", listOf(2, 1), engine.stoppedKeys)
	}
}
