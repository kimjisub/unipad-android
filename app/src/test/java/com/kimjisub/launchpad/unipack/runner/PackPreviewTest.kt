package com.kimjisub.launchpad.unipack.runner

import com.kimjisub.launchpad.audio.AudioFileFacts
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.Sound
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PackPreviewTest {

	/** Records what the preview asks of the engine. Ids are handed out in load order. */
	internal class PreviewEngine(
		private val unreadable: Set<String> = emptySet(),
		private val frames: Int = 4_410,
		private val sampleRate: Int = 44_100,
	) : SoundRunner.Engine {
		private val ids = HashMap<OboeAudioEngine.DecodedAudio, String>()
		val names = HashMap<Int, String>()
		val plays = CopyOnWriteArrayList<String>()
		val stoppedKeys = CopyOnWriteArrayList<Int>()
		val unloaded = CopyOnWriteArrayList<Int>()
		val events = CopyOnWriteArrayList<String>()
		@Volatile var open = false
		/** What start() throws, as a device whose native audio library did not load would. */
		@Volatile var startThrows: Throwable? = null
		@Volatile var startRefused = false
		@Volatile var decodeGate: CountDownLatch? = null
		/** Holds the decode of one file by name until counted down, the others going on as usual. */
		val fileGates = java.util.concurrent.ConcurrentHashMap<String, CountDownLatch>()
		/** What unloadSound throws, as a native release failing would. */
		@Volatile var unloadThrows: Throwable? = null
		val decodeEntered = CountDownLatch(1)

		override fun inspect(file: File): AudioInspection = AudioInspection.Readable(AudioFileFacts(sampleRate, 2, frames.toLong()))
		override fun start(): Boolean {
			startThrows?.let { throw it }
			if (startRefused) return false
			events += "start"; open = true; return true
		}
		override fun stop() { events += "stop"; open = false }
		override fun outputToken(): Int? = if (open) 1 else null
		override fun decode(file: File, interrupted: () -> Boolean): OboeAudioEngine.DecodedAudio? {
			decodeEntered.countDown()
			(decodeGate ?: fileGates[file.name])?.let { gate ->
				while (!gate.await(5, TimeUnit.MILLISECONDS)) if (interrupted()) throw OboeAudioEngine.DecodeInterruptedException()
			}
			if (file.name in unreadable) return null
			return OboeAudioEngine.DecodedAudio(ShortArray(1), frames, 2, sampleRate).also { synchronized(this) { ids[it] = file.name } }
		}
		@Synchronized override fun load(decoded: OboeAudioEngine.DecodedAudio): Int {
			val id = names.size
			names[id] = ids.getValue(decoded)
			events += "load ${names[id]}"
			return id
		}
		override fun unloadSound(soundId: Int) {
			unloadThrows?.let { throw it }
			unloaded += soundId; events += "unload ${names[soundId]}"
		}
		override fun unloadAll() { events += "unloadAll" }
		@Synchronized override fun play(soundId: Int, volumeL: Float, volumeR: Float, loop: Int): Int {
			plays += names.getValue(soundId)
			events += "play ${names[soundId]}"
			return plays.size
		}
		override fun stopVoice(stopKey: Int) { stoppedKeys += stopKey }
		override fun stopAllVoices() {}
	}

	companion object {
		/** A one-chain pack whose pad (0, i) plays file "i.wav", with auto play from [lines]. */
		fun pack(lines: List<AutoPlay.Element>, pads: Int = 8, loops: Map<Int, Long> = emptyMap()): UniPack {
			val table = Array(1) { Array(8) { arrayOfNulls<ArrayDeque<Sound>>(8) } }
			for (i in 0 until pads) table[0][0][i] = ArrayDeque(listOf(Sound(File("/pack/sounds/$i.wav"), loops[i] ?: 0L)))
			return mockk<UniPack>(relaxed = true).also {
				every { it.soundTable } returns table
				every { it.autoPlayTable } returns AutoPlay(ArrayList(lines))
				every { it.soundGet(any(), any(), any(), any()) } answers {
					table.getOrNull(arg(0))?.getOrNull(arg(1))?.getOrNull(arg(2))?.firstOrNull()
				}
			}
		}

		/** A one-chain pack whose pad (0, i) plays the file [files] names for it. */
		fun packOf(files: List<String>, lines: List<AutoPlay.Element>): UniPack {
			val table = Array(1) { Array(8) { arrayOfNulls<ArrayDeque<Sound>>(8) } }
			files.forEachIndexed { i, name -> table[0][0][i] = ArrayDeque(listOf(Sound(File("/pack/sounds/$name"), 0L))) }
			return mockk<UniPack>(relaxed = true).also {
				every { it.soundTable } returns table
				every { it.autoPlayTable } returns AutoPlay(ArrayList(lines))
				every { it.soundGet(any(), any(), any(), any()) } answers {
					table.getOrNull(arg(0))?.getOrNull(arg(1))?.getOrNull(arg(2))?.firstOrNull()
				}
			}
		}

		/** The most sounds the engine held at once. */
		fun peakLoaded(events: List<String>): Int {
			var live = 0
			var peak = 0
			for (e in events) {
				if (e.startsWith("load")) live++
				if (e.startsWith("unload ")) live--
				peak = maxOf(peak, live)
			}
			return peak
		}

		fun on(y: Int) = AutoPlay.Element.On(0, y, 0, 0)
		fun off(y: Int) = AutoPlay.Element.Off(0, y, 0)
		fun delay(ms: Int) = AutoPlay.Element.Delay(ms)
	}

	private val stream = Executors.newSingleThreadExecutor()

	private fun awaitStream() {
		val done = CountDownLatch(1)
		stream.execute { done.countDown() }
		assertTrue(done.await(5, TimeUnit.SECONDS))
	}

	private class Finished : PackPreview.Listener {
		val done = CountDownLatch(1)
		override fun onFinished() = done.countDown()
	}

	private fun preview(timeline: PreviewTimeline, engine: PreviewEngine, listener: PackPreview.Listener, ownership: AudioEngineOwnership = AudioEngineOwnership(), lengthMs: Long = 400, budget: Long = PackPreview.BUDGET_BYTES, lateLimitMs: Long = 5_000) =
		PackPreview(timeline, engine, listener, ownership, stream, lengthMs = lengthMs, aheadMs = 200, prebufferMs = 50, budgetBytes = budget, lateLimitMs = lateLimitMs)

	@Test
	fun timelineStartsAtTheFirstSoundAndFollowsSongTime() {
		// A press on a pad without a sound comes first; a negative wait never moves time back.
		val p = pack(listOf(on(7), delay(100), on(0), delay(50), delay(-30), on(1), off(1), delay(1_000), on(2)), pads = 3)
		val t = PreviewTimeline.of(p, limitMs = 500)
		assertEquals(listOf(0L, 50L, 50L), t.events.map { it.atMs })
		assertEquals(listOf("0.wav", "1.wav"), t.files.map { it.file.name })
		assertTrue(t.audible)
	}

	@Test
	fun timelineWithoutSoundsIsNotAudible() {
		val p = pack(listOf(on(7), delay(100), on(6)), pads = 3)
		assertFalse(PreviewTimeline.of(p, 1_000).audible)
	}

	@Test
	fun playsPressesInOrderAndFinishesAfterItsLength() {
		val engine = PreviewEngine()
		val listener = Finished()
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(60), on(1), delay(60), on(2))), 1_000)
		preview(t, engine, listener).start()
		assertTrue(listener.done.await(5, TimeUnit.SECONDS))
		assertEquals(listOf("0.wav", "1.wav", "2.wav"), engine.plays)
		awaitStream()
		// Every prepared sound is released and the output closed again.
		assertEquals(3, engine.unloaded.toSet().size)
		assertFalse(engine.open)
	}

	@Test
	fun anUnreadableFirstSoundIsSkippedAndThePreviewStartsAtTheNext() {
		val engine = PreviewEngine(unreadable = setOf("0.wav"))
		val listener = Finished()
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(5_000), on(1), delay(60), on(2))), 10_000)
		val started = System.nanoTime()
		preview(t, engine, listener, lengthMs = 200).start()
		assertTrue(listener.done.await(5, TimeUnit.SECONDS))
		assertEquals(listOf("1.wav", "2.wav"), engine.plays)
		// It did not wait out the five seconds before the second press.
		assertTrue((System.nanoTime() - started) / 1_000_000 < 3_000)
	}

	@Test
	fun stopSilencesAtOnceAndALateDecodeIsNeverHeardOrKept() {
		val engine = PreviewEngine()
		val listener = Finished()
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(100), on(1))), 1_000)
		val p = preview(t, engine, listener)
		engine.decodeGate = CountDownLatch(1)
		p.start()
		assertTrue(engine.decodeEntered.await(5, TimeUnit.SECONDS))
		p.stop(null)
		engine.decodeGate!!.countDown()
		Thread.sleep(300)
		awaitStream()
		assertTrue(engine.plays.isEmpty())
		assertTrue(engine.events.none { it.startsWith("load") })
		// The listener hears of an end only when the preview ended by itself.
		assertEquals(1, listener.done.count)
	}

	@Test
	fun stopWhilePlayingStopsItsVoicesAndReleasesItsSounds() {
		val engine = PreviewEngine()
		val firstSound = CountDownLatch(1)
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(5_000), on(1))), 10_000)
		val p = preview(t, engine, object : PackPreview.Listener {
			override fun onFirstSound() = firstSound.countDown()
			override fun onFinished() {}
		}, lengthMs = 10_000)
		p.start()
		assertTrue(firstSound.await(5, TimeUnit.SECONDS))
		p.stop(null)
		assertEquals(listOf(1), engine.stoppedKeys)
		awaitStream()
		assertEquals(listOf("0.wav"), engine.plays)
		assertTrue(engine.events.contains("unload 0.wav"))
		assertFalse(engine.open)
	}

	@Test
	fun preparedSoundsStayWithinTheBudget() {
		// Each sound is 0.1 s of stereo at 48 kHz: 19,200 bytes. A budget of two sounds makes the third wait
		// until the first has been released after its press.
		val engine = PreviewEngine(frames = 4_800, sampleRate = 48_000)
		val listener = Finished()
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(50), on(1), delay(50), on(2), delay(50), on(3))), 10_000)
		preview(t, engine, listener, lengthMs = 3_000, budget = 2 * 19_200).start()
		assertTrue(listener.done.await(10, TimeUnit.SECONDS))
		var live = 0
		var peak = 0
		for (e in engine.events) {
			if (e.startsWith("load")) live++
			if (e.startsWith("unload")) live--
			peak = maxOf(peak, live)
		}
		assertTrue("peak $peak in ${engine.events}", peak <= 2)
		assertEquals(4, engine.plays.size)
	}

	@Test
	fun handOverKeepsTheSoundsAndTheOutputForThePlayScreen() {
		val engine = PreviewEngine()
		val ownership = AudioEngineOwnership()
		val firstSound = CountDownLatch(1)
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(5_000), on(1))), 10_000)
		val p = preview(t, engine, object : PackPreview.Listener {
			override fun onFirstSound() = firstSound.countDown()
			override fun onFinished() {}
		}, ownership, lengthMs = 10_000)
		p.start()
		assertTrue(firstSound.await(5, TimeUnit.SECONDS))
		p.stop("/pack")
		awaitStream()
		val handover = ownership.takeHandover()!!
		assertEquals("/pack", handover.packPath)
		assertEquals(setOf(File("/pack/sounds/0.wav").absolutePath), handover.sounds.keys)
		assertTrue(engine.unloaded.isEmpty())
		assertTrue(engine.open)
	}

	@Test
	fun aHandoverNoPlayScreenTookIsReleasedWhenTheNextPreviewStarts() {
		val engine = PreviewEngine()
		val ownership = AudioEngineOwnership()
		val firstSound = CountDownLatch(1)
		val listener = object : PackPreview.Listener {
			override fun onFirstSound() = firstSound.countDown()
			override fun onFinished() {}
		}
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(5_000), on(1))), 10_000)
		val first = preview(t, engine, listener, ownership, lengthMs = 10_000)
		first.start()
		assertTrue(firstSound.await(5, TimeUnit.SECONDS))
		first.stop("/pack")
		awaitStream()
		assertTrue(engine.unloaded.isEmpty())
		// The play screen never opened; the next preview lets go of what was kept for it.
		val next = preview(t, engine, object : PackPreview.Listener { override fun onFinished() {} }, ownership, lengthMs = 10_000)
		next.start()
		awaitStream()
		assertEquals(listOf(0), engine.unloaded.toList())
		assertEquals(null, ownership.takeHandover())
		next.stop(null)
		awaitStream()
	}

	@Test
	fun soundsTheStartNeedsThatDoNotFitAreSkippedAndThePreviewStillStarts() {
		// Three sounds of 19,200 bytes start together, with room for two. Nothing can be released before the
		// start, so the third is skipped rather than waited for.
		val engine = PreviewEngine(frames = 4_800, sampleRate = 48_000)
		val listener = Finished()
		val t = PreviewTimeline.of(pack(listOf(on(0), on(1), on(2), delay(100), on(3))), 10_000)
		preview(t, engine, listener, lengthMs = 1_500, budget = 2 * 19_200).start()
		assertTrue("the preview never started", listener.done.await(5, TimeUnit.SECONDS))
		assertEquals(listOf("0.wav", "1.wav", "3.wav"), engine.plays.toList())
		assertTrue(engine.events.toString(), peakLoaded(engine.events) <= 2)
	}

	@Test
	fun aSoundTwoPadsPressForTheLastTimeAtOnceCountsOffTheBudgetOnce() {
		// Pads 0 and 1 share a.wav and press it together for the last time; b.wav stays in use. With room for
		// two sounds, c.wav and d.wav cannot both be prepared beside b.wav.
		val engine = PreviewEngine(frames = 4_800, sampleRate = 48_000)
		val listener = Finished()
		val p = packOf(listOf("a.wav", "a.wav", "b.wav", "c.wav", "d.wav"), listOf(on(0), on(1), on(2), delay(700), on(3), on(4), delay(1_300), on(2)))
		val t = PreviewTimeline.of(p, 10_000)
		preview(t, engine, listener, lengthMs = 2_500, budget = 2 * 19_200).start()
		assertTrue(listener.done.await(10, TimeUnit.SECONDS))
		assertTrue(engine.events.toString(), peakLoaded(engine.events) <= 2)
		assertTrue(engine.plays.toString(), engine.plays.containsAll(listOf("a.wav", "b.wav", "c.wav", "d.wav")))
	}

	@Test
	fun anOutputThatCannotOpenEndsThePreviewInsteadOfLeavingTheStreamThread() {
		val engine = PreviewEngine()
		engine.startThrows = NoClassDefFoundError("com/kimjisub/launchpad/audio/OboeAudioEngine")
		val listener = Finished()
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(60), on(1))), 1_000)
		preview(t, engine, listener, lengthMs = 5_000).start()
		// The row's control returns to stopped; nothing was heard.
		assertTrue(listener.done.await(5, TimeUnit.SECONDS))
		awaitStream()
		assertTrue(engine.plays.isEmpty())
	}

	@Test
	fun aPreviewStoppedBeforeItOpenedClosesTheOutputTheEarlierOneLeftForIt() {
		val engine = PreviewEngine()
		val ownership = AudioEngineOwnership()
		val firstSound = CountDownLatch(1)
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(5_000), on(1))), 10_000)
		val a = preview(t, engine, object : PackPreview.Listener {
			override fun onFirstSound() = firstSound.countDown()
			override fun onFinished() {}
		}, ownership, lengthMs = 10_000)
		a.start()
		assertTrue(firstSound.await(5, TimeUnit.SECONDS))
		// Another pack is chosen, and that choice ends before its preview reached the output.
		val gate = CountDownLatch(1)
		stream.execute { gate.await() }
		a.stop(null)
		val b = preview(t, engine, Finished(), ownership, lengthMs = 10_000)
		b.start()
		b.stop(null)
		gate.countDown()
		awaitStream()
		assertFalse("the output stayed open with no preview", engine.open)
	}

	@Test
	fun aShortAutoPlayEndsWithItsLastSoundInsteadOfAtThePreviewsLength() {
		// Two presses of 0.1 s sounds: auto play is over after about 0.2 s, the preview's length is 10 s.
		val engine = PreviewEngine()
		val listener = Finished()
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(60), on(1))), 20_000)
		val started = System.nanoTime()
		preview(t, engine, listener, lengthMs = 10_000).start()
		assertTrue("the preview waited out its length", listener.done.await(3, TimeUnit.SECONDS))
		// Not before the last sound ended.
		assertTrue((System.nanoTime() - started) / 1_000_000 >= 160)
		assertEquals(listOf("0.wav", "1.wav"), engine.plays)
		awaitStream()
		assertFalse("the output stayed open", engine.open)
	}

	@Test
	fun aSoundThatLoopsUntilReleasedKeepsThePreviewToItsLength() {
		val engine = PreviewEngine()
		val listener = Finished()
		val t = PreviewTimeline.of(pack(listOf(on(0)), loops = mapOf(0 to -1L)), 20_000)
		val started = System.nanoTime()
		preview(t, engine, listener, lengthMs = 800).start()
		assertTrue(listener.done.await(5, TimeUnit.SECONDS))
		assertTrue((System.nanoTime() - started) / 1_000_000 >= 800)
	}

	@Test
	fun aHandoverThatCannotBeReleasedDoesNotKeepThePreviewFromPlaying() {
		val engine = PreviewEngine()
		val ownership = AudioEngineOwnership()
		ownership.handOver("/another", mapOf("/another/sounds/x.wav" to 41))
		engine.unloadThrows = IllegalStateException("native release failed")
		val heard = CountDownLatch(1)
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(5_000), on(1))), 10_000)
		val p = preview(t, engine, object : PackPreview.Listener {
			override fun onFirstSound() = heard.countDown()
			override fun onFinished() {}
		}, ownership, lengthMs = 10_000)
		p.start()
		assertTrue("the preview never played", heard.await(5, TimeUnit.SECONDS))
		engine.unloadThrows = null
		p.stop(null)
		awaitStream()
	}

	@Test
	fun aSoundGivenUpOnIsNotKeptWhenItIsReadyLater() {
		// 1.wav is pressed once, at 0.1 s, and is still decoding when the preview gives up on it. It is ready
		// only after that press's release time has passed; the preview goes on with 0.wav after it.
		val engine = PreviewEngine()
		val gate = CountDownLatch(1)
		engine.fileGates["1.wav"] = gate
		val listener = Finished()
		val t = PreviewTimeline.of(pack(listOf(on(0), delay(100), on(1), delay(1_000), on(0), delay(2_000), on(0))), 10_000)
		val p = preview(t, engine, listener, lengthMs = 5_000, lateLimitMs = 100)
		p.start()
		val deadline = System.nanoTime() + 5_000_000_000L
		while (engine.plays.count { it == "0.wav" } < 2 && System.nanoTime() < deadline) Thread.sleep(5)
		assertEquals(2, engine.plays.count { it == "0.wav" })
		// The second press of 0.wav came after 1.wav's release time, which was handled just before it.
		gate.countDown()
		Thread.sleep(300)
		val loads = engine.events.count { it == "load 1.wav" }
		val unloads = engine.events.count { it == "unload 1.wav" }
		assertEquals("1.wav still holds room: ${engine.events}", loads, unloads)
		assertEquals(1, listener.done.count)
		assertFalse(engine.plays.contains("1.wav"))
		p.stop(null)
		awaitStream()
	}
}
