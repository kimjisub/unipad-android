package com.kimjisub.launchpad.unipack.runner

import com.kimjisub.launchpad.audio.AudioFileFacts
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.struct.Sound
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SoundRunnerTest {

	private val uncaught = CopyOnWriteArrayList<Throwable>()
	private val scopeJob = SupervisorJob()

	/** Mirrors viewModelScope: a supervisor scope where an escaping failure reaches the uncaught handler (a crash on Android). */
	private val scope = CoroutineScope(scopeJob + Dispatchers.IO + CoroutineExceptionHandler { _, e -> uncaught.add(e) })

	@After
	fun tearDown() {
		scope.cancel()
	}

	/**
	 * Stands in for the native engine. It tracks how much decoded PCM exists on the Java side
	 * before being handed to load(), which is the memory a large pack has to fit at once.
	 */
	private class FakeEngine(
		private val samplesPerFile: Int = 1_000,
		private val failingFiles: Set<String> = emptySet(),
		private val throwingDecodes: Map<String, Throwable> = emptyMap(),
		private val throwOnLoadCall: Int = -1,
		private val loadFailure: Throwable = RuntimeException("simulated engine registration failure"),
	) : SoundRunner.Engine {
		private val lock = Any()
		private var nextId = 0
		private var pendingBuffers = 0
		private var pendingSamples = 0L

		var peakPendingBuffers = 0
			private set
		var peakPendingSamples = 0L
			private set
		val liveIds = mutableSetOf<Int>()
		val loadCalls = AtomicInteger(0)
		val decodesInFlight = AtomicInteger(0)
		val callsInFlight = AtomicInteger(0)

		@Volatile
		var decodeGate: CountDownLatch? = null
		val decodeEntered = CountDownLatch(1)

		/** Names of the files in the order their decoders opened, and of those released before finishing. */
		val decodesOpened = CopyOnWriteArrayList<String>()
		val decodesInterrupted = CopyOnWriteArrayList<String>()

		/** Whether the output stream is open; Android 17 mutes an open stream while the app is hidden. */
		@Volatile
		var streamOpen = false
			private set

		/** While closed, opening the output waits for it, as a slow audio device does. */
		@Volatile
		var startGate: CountDownLatch? = null
		@Volatile
		var startEntered = CountDownLatch(1)

		/** Output opens, closes and full releases in the order they ran. */
		val streamEvents = CopyOnWriteArrayList<String>()

		override fun inspect(file: File) = AudioInspection.Readable(AudioFileFacts(44_100, 1, 1))
		override fun start(): Boolean {
			startEntered.countDown()
			startGate?.await(30, TimeUnit.SECONDS)
			streamEvents.add("start")
			streamOpen = true
			return true
		}
		override fun stop() {
			streamEvents.add("stop")
			streamOpen = false
		}

		override fun decode(file: File, interrupted: () -> Boolean): OboeAudioEngine.DecodedAudio? {
			decodesInFlight.incrementAndGet()
			callsInFlight.incrementAndGet()
			try {
				decodesOpened.add(file.name)
				decodeEntered.countDown()
				// A closed gate stands for a long file still being decoded, step by step as the real decoder does.
				val deadline = System.currentTimeMillis() + 5_000
				while (decodeGate?.count?.let { it > 0 } == true && System.currentTimeMillis() < deadline) {
					if (interrupted()) {
						decodesInterrupted.add(file.name)
						throw OboeAudioEngine.DecodeInterruptedException()
					}
					Thread.sleep(2)
				}
				throwingDecodes[file.name]?.let { throw it }
				if (file.name in failingFiles) return null
				synchronized(lock) {
					pendingBuffers++
					pendingSamples += samplesPerFile
					peakPendingBuffers = maxOf(peakPendingBuffers, pendingBuffers)
					peakPendingSamples = maxOf(peakPendingSamples, pendingSamples)
				}
				// numFrames carries the size; the array stays tiny so the test itself allocates nothing large.
				return OboeAudioEngine.DecodedAudio(ShortArray(1), samplesPerFile, 1, 44_100)
			} finally {
				decodesInFlight.decrementAndGet()
				callsInFlight.decrementAndGet()
			}
		}

		override fun load(decoded: OboeAudioEngine.DecodedAudio): Int {
			callsInFlight.incrementAndGet()
			try {
				if (loadCalls.incrementAndGet() == throwOnLoadCall) throw loadFailure
				synchronized(lock) {
					pendingBuffers--
					pendingSamples -= decoded.numFrames.toLong() * decoded.channels
					return nextId++.also { liveIds.add(it) }
				}
			} finally {
				callsInFlight.decrementAndGet()
			}
		}

		override fun unloadSound(soundId: Int) {
			synchronized(lock) { liveIds.remove(soundId) }
		}

		override fun unloadAll() {
			streamEvents.add("unloadAll")
			synchronized(lock) { liveIds.clear() }
		}

		override fun play(soundId: Int, volumeL: Float, volumeR: Float, loop: Int) = 0
		override fun stopVoice(stopKey: Int) {}
		override fun stopAllVoices() {}
	}

	private class RecordingListener(private val engine: FakeEngine? = null) : SoundRunner.LoadingListener {
		var report: SoundRunner.LoadReport? = null
		val ticks = AtomicInteger(0)
		val ended = CountDownLatch(1)
		val failed = CountDownLatch(1)
		val failureCount = AtomicInteger(0)
		@Volatile
		var failure: Throwable? = null
		/** Engine calls still running when the failure was reported; loading has not really ended if this is not 0. */
		@Volatile
		var engineCallsAtFailure = -1

		override fun onStart(soundCount: Int) {}
		override fun onProgressTick() {
			ticks.incrementAndGet()
		}
		override fun onReport(report: SoundRunner.LoadReport) { this.report = report }
		override fun onEnd() = ended.countDown()
		override fun onException(throwable: Throwable) {
			engineCallsAtFailure = engine?.callsInFlight?.get() ?: -1
			failure = throwable
			failureCount.incrementAndGet()
			failed.countDown()
		}
	}

	/** A 1-chain pack of [fileCount] files laid across an 8x8 grid, each file mapped to [padsPerFile] pads. */
	private fun pack(fileCount: Int, padsPerFile: Int = 1): UniPack {
		val table = Array(1) { Array(8) { arrayOfNulls<ArrayDeque<Sound>>(8) } }
		var pad = 0
		for (f in 0 until fileCount) {
			val file = File("/pack/sounds/$f.wav")
			repeat(padsPerFile) {
				val x = (pad / 8) % 8
				val y = pad % 8
				val cell = table[0][x][y] ?: ArrayDeque<Sound>().also { table[0][x][y] = it }
				cell.add(Sound(file = file, loop = 0))
				pad++
			}
		}
		return mockk<UniPack>(relaxed = true).also {
			every { it.chain } returns 1
			every { it.buttonX } returns 8
			every { it.buttonY } returns 8
			every { it.soundTable } returns table
		}
	}

	private fun UniPack.sounds(): List<Sound> =
		soundTable!!.flatMap { chain -> chain.flatMap { col -> col.flatMap { it ?: emptyList() } } }

	private fun awaitDecodesDrained(engine: FakeEngine) {
		val deadline = System.currentTimeMillis() + 5_000
		while (engine.decodesInFlight.get() > 0 && System.currentTimeMillis() < deadline) Thread.sleep(5)
		// Give a coroutine that just returned from decode the chance to (wrongly) reach load().
		Thread.sleep(100)
	}

	private fun awaitLoadJobsFinished() = runBlocking {
		withTimeout(5_000) { scopeJob.children.toList().joinAll() }
	}

	/**
	 * A failure while loading must end loading the way it always has: reported once to the
	 * listener (which shows a message and closes the screen) and contained in the load job
	 * instead of failing the caller's scope, which crashes the app.
	 */
	private fun assertFailureContainedAndCleanedUp(
		unipack: UniPack,
		engine: FakeEngine,
		listener: RecordingListener,
		runner: SoundRunner,
		expected: Throwable,
	) {
		val reported = listener.failed.await(5, TimeUnit.SECONDS)
		assertTrue("failure was not reported; escaped the load job instead: $uncaught", reported)
		awaitLoadJobsFinished()

		assertTrue("failure escaped the load job: $uncaught", uncaught.isEmpty())
		// Coroutine stack-trace recovery may rethrow a copy, so compare what the user-facing report sees.
		assertEquals(expected.javaClass, listener.failure?.javaClass)
		assertEquals(expected.message, listener.failure?.message)
		assertEquals(1, listener.failureCount.get())
		assertEquals("loading reported success after a failure", 1L, listener.ended.count)
		assertEquals("engine calls still running when the failure was reported", 0, listener.engineCallsAtFailure)

		val loadsBeforeDestroy = engine.loadCalls.get()
		runner.destroy()
		assertTrue(runner.awaitStreamThread())
		assertTrue("sounds left in the engine: ${engine.liveIds}", engine.liveIds.isEmpty())
		assertTrue(unipack.sounds().all { it.id == Sound.NOT_LOADED })
		awaitDecodesDrained(engine)
		assertEquals("files were loaded after destroy()", loadsBeforeDestroy, engine.loadCalls.get())
	}

	private val decodePermits = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)

	@Test
	fun largePack_holdsOnlyInFlightDecodesOnTheJavaHeap() {
		val fileCount = 60
		val samplesPerFile = 44_100 * 2 * 30 // 30 s stereo, ~5 MB as 16-bit PCM
		val unipack = pack(fileCount, padsPerFile = 2)
		val engine = FakeEngine(samplesPerFile = samplesPerFile)
		val listener = RecordingListener()

		SoundRunner(unipack, ChainObserver(), listener, scope, engine)

		assertTrue("loading did not finish", listener.ended.await(10, TimeUnit.SECONDS))
		println(
			"SoundRunnerTest peak decoded-not-loaded: ${engine.peakPendingBuffers} of $fileCount files, " +
				"${engine.peakPendingSamples * 2 / 1_000_000} MB of ${fileCount.toLong() * samplesPerFile * 2 / 1_000_000} MB " +
				"(permits=$decodePermits)",
		)
		assertTrue(
			"peak ${engine.peakPendingBuffers} decoded buffers waited on the heap; expected at most $decodePermits",
			engine.peakPendingBuffers <= decodePermits,
		)
		assertEquals(null, listener.failure)
		// Pads sharing a file are one file to prepare.
		assertEquals(fileCount, listener.ticks.get())
		assertEquals(fileCount, engine.liveIds.size)

		val idsByFile = unipack.sounds().groupBy({ it.file }, { it.id })
		assertEquals(fileCount, idsByFile.size)
		for ((file, ids) in idsByFile) {
			assertTrue("$file was not loaded", ids.all { it >= 0 })
			assertEquals("pads sharing $file must share one engine sound", 1, ids.toSet().size)
		}
		assertEquals(fileCount, idsByFile.values.map { it.first() }.toSet().size)
	}

	@Test
	fun smallPack_loadsEverySound() {
		val unipack = pack(fileCount = 1)
		val engine = FakeEngine()
		val listener = RecordingListener()

		SoundRunner(unipack, ChainObserver(), listener, scope, engine)

		assertTrue(listener.ended.await(5, TimeUnit.SECONDS))
		assertEquals(1, listener.ticks.get())
		assertEquals(setOf(0), unipack.sounds().map { it.id }.toSet())
	}

	@Test
	fun everyDecodeFailed_reportsItAndStillEndsSoThePadsStayUsable() {
		val unipack = pack(fileCount = 2)
		val engine = FakeEngine(failingFiles = setOf("0.wav", "1.wav"))
		val listener = RecordingListener(engine)
		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		try {
			runBlocking { withTimeout(5_000) { scopeJob.children.toList().joinAll() } }
			assertEquals("No decodable sound is a report, not a loading failure", 0, listener.failureCount.get())
			assertEquals("Loading must end so the pads and lights stay usable", 0L, listener.ended.count)
			assertTrue(listener.report!!.allFailed)
			assertEquals(2, listener.report!!.failures.size)
			assertTrue(uncaught.isEmpty())
		} finally {
			runner.destroy()
		}
	}

	@Test
	fun failedDecode_leavesOnlyThatFileSilent() {
		val unipack = pack(fileCount = 3)
		val engine = FakeEngine(failingFiles = setOf("1.wav"))
		val listener = RecordingListener()

		SoundRunner(unipack, ChainObserver(), listener, scope, engine)

		assertTrue(listener.ended.await(5, TimeUnit.SECONDS))
		assertEquals(3, listener.ticks.get())
		val idByName = unipack.sounds().associate { it.file.name to it.id }
		assertEquals(Sound.UNDECODABLE, idByName["1.wav"])
		assertTrue(idByName["0.wav"]!! >= 0)
		assertTrue(idByName["2.wav"]!! >= 0)
		assertEquals(2, engine.liveIds.size)
	}

	@Test
	fun destroyWhileDecoding_loadsNothingAfterwardsAndLeavesNoSoundBehind() {
		val unipack = pack(fileCount = 30)
		val engine = FakeEngine().apply { decodeGate = CountDownLatch(1) }
		val listener = RecordingListener()

		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		assertTrue("no decode started", engine.decodeEntered.await(5, TimeUnit.SECONDS))

		runner.destroy()
		val loadsAtDestroy = engine.loadCalls.get()
		engine.decodeGate!!.countDown()
		awaitDecodesDrained(engine)
		assertTrue(runner.awaitStreamThread())

		assertEquals("files were loaded after destroy()", loadsAtDestroy, engine.loadCalls.get())
		assertTrue("sounds left in the engine: ${engine.liveIds}", engine.liveIds.isEmpty())
		assertTrue(unipack.sounds().all { it.id == Sound.NOT_LOADED })
		assertEquals(1L, listener.ended.count)
		assertEquals(null, listener.failure)
	}

	@Test
	fun hiddenScreen_closesTheDecoderInProgressAndRestartsThatFileOnReturn() {
		val unipack = pack(fileCount = 5)
		val engine = FakeEngine().apply { decodeGate = CountDownLatch(1) }
		val listener = RecordingListener()
		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		assertTrue(engine.decodeEntered.await(5, TimeUnit.SECONDS))
		val first = engine.decodesOpened.single()

		runner.pauseStream()
		awaitDecodesDrained(engine)
		assertEquals("the decoder in progress must close while the screen is hidden", listOf(first), engine.decodesInterrupted)
		engine.decodeGate!!.countDown()
		Thread.sleep(200)

		assertEquals("no decoder may open while the screen is hidden", listOf(first), engine.decodesOpened)
		assertEquals("a stopped decode must not be loaded", 0, engine.loadCalls.get())
		assertEquals(1L, listener.ended.count)

		runner.resumeStream()

		assertTrue("loading must finish after the screen returns", listener.ended.await(5, TimeUnit.SECONDS))
		assertEquals("the stopped file must be decoded again first", listOf(first, first), engine.decodesOpened.take(2))
		assertEquals(6, engine.decodesOpened.size)
		assertEquals(5, engine.loadCalls.get())
		assertEquals(null, listener.failure)
		assertEquals("a stopped decode is not a failed file", 5, listener.report!!.loadedFiles)
		assertTrue(listener.report!!.failures.isEmpty())
		assertTrue(unipack.sounds().all { it.id >= 0 })
		runner.destroy()
	}

	@Test
	fun destroyWhileDecoding_closesTheDecoderWithoutWaitingForTheFile() {
		val unipack = pack(fileCount = 5)
		val engine = FakeEngine().apply { decodeGate = CountDownLatch(1) }
		val listener = RecordingListener(engine)
		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		assertTrue(engine.decodeEntered.await(5, TimeUnit.SECONDS))

		runner.destroy()
		awaitLoadJobsFinished()

		assertEquals(engine.decodesOpened, engine.decodesInterrupted)
		assertEquals(0, engine.loadCalls.get())
		assertEquals(0, listener.failureCount.get())
		assertTrue(uncaught.isEmpty())
		engine.decodeGate!!.countDown()
	}

	@Test
	fun leavingWhileLoadingIsHeld_endsTheLoadWithoutAFailure() {
		val unipack = pack(fileCount = 5)
		val engine = FakeEngine().apply { decodeGate = CountDownLatch(1) }
		val listener = RecordingListener()
		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		assertTrue(engine.decodeEntered.await(5, TimeUnit.SECONDS))
		runner.pauseStream()
		engine.decodeGate!!.countDown()
		awaitDecodesDrained(engine)

		runner.destroy()

		runBlocking { withTimeout(5_000) { scopeJob.children.toList().joinAll() } }
		// Destruction is queued separately from the loader coroutine.
		assertTrue(runner.awaitStreamThread())
		assertEquals(0, listener.failureCount.get())
		assertEquals(1L, listener.ended.count)
		assertTrue(engine.liveIds.isEmpty())
		assertTrue(uncaught.isEmpty())
	}

	@Test
	fun reopenAfterDestroy_loadsThePackAgain() {
		val unipack = pack(fileCount = 20)
		val engine = FakeEngine().apply { decodeGate = CountDownLatch(1) }

		val first = SoundRunner(unipack, ChainObserver(), RecordingListener(), scope, engine)
		assertTrue(engine.decodeEntered.await(5, TimeUnit.SECONDS))
		first.destroy()
		engine.decodeGate!!.countDown()
		awaitDecodesDrained(engine)
		assertTrue(first.awaitStreamThread())
		assertTrue(engine.liveIds.isEmpty())

		engine.decodeGate = null
		val listener = RecordingListener()
		val second = SoundRunner(unipack, ChainObserver(), listener, scope, engine)

		assertTrue(listener.ended.await(5, TimeUnit.SECONDS))
		assertEquals(20, engine.liveIds.size)
		assertTrue(unipack.sounds().all { it.id >= 0 })
		assertNotEquals(0, engine.loadCalls.get())

		second.destroy()
		assertTrue(second.awaitStreamThread())
		assertTrue(engine.liveIds.isEmpty())
		assertFalse(unipack.sounds().any { it.id >= 0 })
	}

	@Test
	fun engineRegistrationFailure_isReportedOnceAndDoesNotEscapeTheScope() {
		val unipack = pack(fileCount = 30)
		val failure = RuntimeException("simulated engine registration failure")
		val engine = FakeEngine(throwOnLoadCall = 10, loadFailure = failure)
		val listener = RecordingListener(engine)

		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)

		assertFailureContainedAndCleanedUp(unipack, engine, listener, runner, failure)
	}

	@Test
    fun outOfMemoryWhileDecoding_reportsOnlyThatFileAndContinuesWithoutCrashing() {
        val unipack = pack(fileCount = 30)
        val engine = FakeEngine(throwingDecodes = mapOf("12.wav" to OutOfMemoryError("simulated decode allocation failure")))
        val listener = RecordingListener(engine)
        val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
        assertTrue(listener.ended.await(5, TimeUnit.SECONDS))
        awaitLoadJobsFinished()
        assertEquals(null, listener.failure)
        assertEquals(29, listener.report!!.loadedFiles)
        assertEquals(listOf(SoundRunner.FailureReason.MEMORY), listener.report!!.failures.map { it.reason })
        assertTrue(uncaught.isEmpty())
        runner.destroy()
        assertTrue(runner.awaitStreamThread())
        assertTrue(engine.liveIds.isEmpty())
        assertTrue(unipack.sounds().all { it.id == Sound.NOT_LOADED })
    }

	@Test
	fun reopenAfterFailedLoad_loadsThePackAgain() {
		val unipack = pack(fileCount = 20)
		val failing = FakeEngine(throwOnLoadCall = 5)
		val failedListener = RecordingListener(failing)
		val first = SoundRunner(unipack, ChainObserver(), failedListener, scope, failing)
		val reported = failedListener.failed.await(5, TimeUnit.SECONDS)
		assertTrue("failure was not reported; escaped the load job instead: $uncaught", reported)
		awaitLoadJobsFinished()
		first.destroy()
		assertTrue(first.awaitStreamThread())
		assertTrue(failing.liveIds.isEmpty())

		val engine = FakeEngine()
		val listener = RecordingListener(engine)
		val second = SoundRunner(unipack, ChainObserver(), listener, scope, engine)

		assertTrue(listener.ended.await(5, TimeUnit.SECONDS))
		assertEquals(null, listener.failure)
		assertEquals(20, engine.liveIds.size)
		assertTrue(unipack.sounds().all { it.id >= 0 })
		second.destroy()
		assertTrue(second.awaitStreamThread())
		assertTrue(engine.liveIds.isEmpty())
		awaitLoadJobsFinished()
		assertTrue("failure escaped the load job: $uncaught", uncaught.isEmpty())
	}

	@Test
	fun pausedStream_closesWithoutUnloadingAndResumesWithoutReloading() {
		val unipack = pack(fileCount = 10)
		val engine = FakeEngine()
		val listener = RecordingListener(engine)
		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		assertTrue(listener.ended.await(5, TimeUnit.SECONDS))
		assertTrue(engine.streamOpen)
		val ids = unipack.sounds().map { it.id }

		runner.pauseStream()
		assertTrue(runner.awaitStreamThread())
		assertFalse("stream left open while the screen is hidden", engine.streamOpen)
		assertEquals(10, engine.liveIds.size)

		runner.resumeStream()
		assertTrue(runner.awaitStreamThread())
		assertTrue("stream did not reopen when the screen came back", engine.streamOpen)
		assertEquals("sounds were reloaded on return", 10, engine.loadCalls.get())
		assertEquals(ids, unipack.sounds().map { it.id })
		runner.destroy()
	}

	@Test
	fun pausedBeforeLoading_keepsTheStreamClosedAndFinishesOnReturn() {
		val unipack = pack(fileCount = 10)
		val engine = FakeEngine().apply { decodeGate = CountDownLatch(1) }
		val listener = RecordingListener(engine)
		// The screen can be hidden before or after the loader opens the stream; both end closed.
		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		runner.pauseStream()
		engine.decodeGate!!.countDown()
		awaitDecodesDrained(engine)

		Thread.sleep(200)
		assertTrue(runner.awaitStreamThread())
		assertFalse("stream opened while the screen was hidden", engine.streamOpen)
		assertEquals("the whole pack loaded while the screen was hidden", 1L, listener.ended.count)

		runner.resumeStream()
		assertTrue(listener.ended.await(5, TimeUnit.SECONDS))
		assertTrue(runner.awaitStreamThread())
		assertTrue(engine.streamOpen)
		assertTrue(unipack.sounds().all { it.id >= 0 })
		runner.destroy()
	}

	@Test
	fun resumeAfterDestroy_leavesTheStreamClosed() {
		val unipack = pack(fileCount = 3)
		val engine = FakeEngine()
		val listener = RecordingListener(engine)
		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		assertTrue(listener.ended.await(5, TimeUnit.SECONDS))

		runner.pauseStream()
		runner.destroy()
		runner.resumeStream()
		assertTrue(runner.awaitStreamThread())
		assertFalse("a destroyed runner reopened the stream", engine.streamOpen)
	}

	/**
	 * Runs [call] on its own thread, as the screen would, while the engine is still opening the output.
	 * It must finish without that open ending: the gate is opened only after the verdict. The verdict is
	 * the thread's state, not how long it took; the join limit only stops a blocked call from hanging the run.
	 */
	private fun assertReturnsWhileOutputOpens(engine: FakeEngine, call: () -> Unit) {
		val gate = engine.startGate!!
		val eventsBefore = engine.streamEvents.toList()
		val screen = Thread(call, "screen")
		screen.start()
		screen.join(10_000)
		val state = screen.state
		val stack = screen.stackTrace.joinToString("\n\t")
		val stillOpening = engine.streamEvents == eventsBefore
		gate.countDown()
		screen.join(10_000)
		assertTrue("the output open ended before the verdict", stillOpening)
		assertEquals("the screen waited for the output to open:\n\t$stack", Thread.State.TERMINATED, state)
	}

	private fun slowOpeningEngine() = FakeEngine().apply {
		startGate = CountDownLatch(1)
		startEntered = CountDownLatch(1)
	}

	@Test
	fun hiddenWhileOutputOpens_returnsAtOnceAndEndsClosed() {
		val unipack = pack(fileCount = 3)
		val engine = slowOpeningEngine()
		val listener = RecordingListener(engine)
		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		assertTrue("the output never started opening", engine.startEntered.await(10, TimeUnit.SECONDS))

		assertReturnsWhileOutputOpens(engine) { runner.pauseStream() }

		assertTrue(runner.awaitStreamThread())
		assertFalse("stream left open while the screen is hidden", engine.streamOpen)
		assertEquals(listOf("start", "stop"), engine.streamEvents)

		runner.resumeStream()
		assertTrue("loading must finish after the screen returns", listener.ended.await(10, TimeUnit.SECONDS))
		assertTrue(runner.awaitStreamThread())
		assertTrue("stream did not reopen when the screen came back", engine.streamOpen)
		assertTrue(unipack.sounds().all { it.id >= 0 })
		runner.destroy()
	}

	@Test
	fun leftWhileOutputOpens_returnsAtOnceAndReleasesEverything() {
		val unipack = pack(fileCount = 3)
		val engine = slowOpeningEngine()
		val listener = RecordingListener(engine)
		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		assertTrue("the output never started opening", engine.startEntered.await(10, TimeUnit.SECONDS))

		assertReturnsWhileOutputOpens(engine) { runner.destroy() }

		assertTrue(runner.awaitStreamThread())
		awaitLoadJobsFinished()
		assertFalse("a closed screen left the stream open", engine.streamOpen)
		assertEquals(listOf("start", "unloadAll", "stop"), engine.streamEvents)
		assertEquals("files were loaded after leaving", 0, engine.loadCalls.get())
		assertTrue(engine.liveIds.isEmpty())
		assertEquals(0, listener.failureCount.get())
		assertTrue(uncaught.isEmpty())

		runner.resumeStream()
		assertTrue(runner.awaitStreamThread())
		assertFalse("a destroyed runner reopened the stream", engine.streamOpen)
	}

	@Test
	fun retryWhileOutputOpens_releasesTheFirstLoadBeforeTheSecondOpens() {
		val unipack = pack(fileCount = 5)
		val engine = slowOpeningEngine()
		val first = SoundRunner(unipack, ChainObserver(), RecordingListener(), scope, engine)
		assertTrue("the output never started opening", engine.startEntered.await(10, TimeUnit.SECONDS))

		assertReturnsWhileOutputOpens(engine) { first.destroy() }
		val listener = RecordingListener(engine)
		val second = SoundRunner(unipack, ChainObserver(), listener, scope, engine)

		assertTrue("the retried load did not finish", listener.ended.await(10, TimeUnit.SECONDS))
		assertTrue(second.awaitStreamThread())
		assertEquals(
			"the first load's release must run before the retry opens the output",
			listOf("start", "unloadAll", "stop", "start"),
			engine.streamEvents,
		)
		assertTrue(engine.streamOpen)
		assertEquals(5, engine.liveIds.size)
		assertTrue(unipack.sounds().all { it.id >= 0 })
		second.destroy()
	}

	@Test
	fun returnWhileOutputReopens_returnsAtOnceAndEndsOpen() {
		val unipack = pack(fileCount = 3)
		val engine = FakeEngine()
		val listener = RecordingListener(engine)
		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		assertTrue(listener.ended.await(10, TimeUnit.SECONDS))
		runner.pauseStream()
		assertTrue(runner.awaitStreamThread())
		assertFalse(engine.streamOpen)
		engine.startEntered = CountDownLatch(1)
		engine.startGate = CountDownLatch(1)

		assertReturnsWhileOutputOpens(engine) { runner.resumeStream() }

		assertTrue(runner.awaitStreamThread())
		assertTrue("stream did not reopen when the screen came back", engine.streamOpen)
		assertEquals(listOf("start", "stop", "start"), engine.streamEvents)
		runner.destroy()
	}

	@Test
	fun hiddenAndBackWhileOutputOpens_endsOpenWithoutAnotherOpen() {
		val unipack = pack(fileCount = 3)
		val engine = slowOpeningEngine()
		val listener = RecordingListener(engine)
		val runner = SoundRunner(unipack, ChainObserver(), listener, scope, engine)
		assertTrue("the output never started opening", engine.startEntered.await(10, TimeUnit.SECONDS))

		assertReturnsWhileOutputOpens(engine) {
			runner.pauseStream()
			runner.resumeStream()
		}

		assertTrue(listener.ended.await(10, TimeUnit.SECONDS))
		assertTrue(runner.awaitStreamThread())
		assertTrue(engine.streamOpen)
		assertEquals("only the latest request is applied", listOf("start"), engine.streamEvents)
		runner.destroy()
	}
}
