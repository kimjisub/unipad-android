package com.kimjisub.launchpad.viewmodel

import android.os.SystemClock
import com.kimjisub.launchpad.analytics.RecordingUsageSink
import com.kimjisub.launchpad.analytics.UsageEvent
import com.kimjisub.launchpad.audio.AudioFileFacts
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Opening a pack of thousands of sound files used to send the main thread two tasks per file (one for
 * the prepared count, one for the settled count), all queued behind whatever the screen was doing. The
 * progress the screen shows must still end at the pack's whole file count, failed files included.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayActivityViewModelSoundProgressTest {

	@get:Rule
	val tmp = TemporaryFolder()

	private val main = FakeMainDispatcher()
	private val sink = RecordingUsageSink()
	private val created = mutableListOf<PlayActivityViewModel>()

	/** Prepares every file at once without the native library; the [failing] names cannot be decoded. */
	private class FakeEngine(private val failing: Set<String> = emptySet()) : SoundRunner.Engine {
		override fun inspect(file: File) = AudioInspection.Readable(AudioFileFacts(44_100, 1, 1))
		override fun start() = true
		override fun stop() {}
		override fun decode(file: File, interrupted: () -> Boolean) =
			if (file.name in failing) null else OboeAudioEngine.DecodedAudio(ShortArray(1), 1, 1, 44_100)
		override fun load(decoded: OboeAudioEngine.DecodedAudio) = 1
		override fun unloadSound(soundId: Int) {}
		override fun unloadAll() {}
		override fun play(soundId: Int, volumeL: Float, volumeR: Float, loop: Int) = 0
		override fun stopVoice(stopKey: Int) {}
		override fun stopAllVoices() {}
	}

	@Before
	fun setUp() {
		Dispatchers.setMain(main)
		mockkStatic(SystemClock::class)
		every { SystemClock.elapsedRealtime() } answers { System.nanoTime() / 1_000_000 }
	}

	@After
	fun tearDown() {
		stopPlayViewModels(created, drain = { main.runAll() }, restore = {
			unmockkStatic(SystemClock::class)
			Dispatchers.resetMain()
		}) { PlayActivityViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(it) }
	}

	/** A one-chain pack of [files] distinct sound files spread over the 8x8 pads. */
	private fun createPack(files: Int): File {
		val root = tmp.newFolder()
		File(root, "info").writeText("title=Test\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=1\n")
		File(root, "sounds").mkdir()
		File(root, "keySound").writeText(
			(0 until files).joinToString("\n", postfix = "\n") { i ->
				File(root, "sounds/$i.wav").writeText("")
				"1 ${i / 8 % 8 + 1} ${i % 8 + 1} $i.wav"
			}
		)
		return root
	}

	private fun open(files: Int, engine: SoundRunner.Engine): PlayActivityViewModel {
		val vm = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), sink.analytics, engine)
		created += vm
		runBlocking { withTimeout(10_000) { vm.loadUnipackOnce(createPack(files).path).await() } }
		vm.initState()
		main.runAll()
		return vm
	}

	/**
	 * Waits, without running anything on the main thread, until the loader recorded the pack's load and
	 * then sent nothing more for a while: the main thread is busy for the whole load.
	 */
	private fun awaitLoadWithBusyMain() {
		val deadline = System.nanoTime() + 30_000_000_000L
		while (sink.events.none { it.name == UsageEvent.PACK_LOAD }) {
			check(System.nanoTime() < deadline) { "The pack's sounds did not finish loading" }
			Thread.sleep(5)
		}
		var last = -1
		while (main.posted != last) {
			last = main.posted
			Thread.sleep(300)
		}
	}

	private fun runUntil(done: () -> Boolean) {
		val deadline = System.nanoTime() + 10_000_000_000L
		while (!done() && System.nanoTime() < deadline) {
			main.runAll()
			Thread.sleep(5)
		}
		main.runAll()
	}

	private fun loadWithBusyMain(files: Int, failing: Set<String>): Pair<PlayActivityViewModel, Int> {
		val vm = open(files, FakeEngine(failing))
		val before = main.posted
		vm.initPlayback()
		vm.showScreenForLoading()
		awaitLoadWithBusyMain()
		val sent = main.posted - before
		runUntil { !vm.soundLoadingActive }
		return vm to sent
	}

	@Test
	fun thousandsOfFiles_sendTheMainThreadAFewTasksAndEndAtTheirCount() {
		val files = 3_000
		val (vm, sent) = loadWithBusyMain(files, failing = emptySet())

		assertTrue("Tasks sent to the main thread while $files files loaded: $sent", sent <= MAX_TASKS)
		assertEquals(files, vm.soundLoadingMax)
		assertEquals("The progress ends at the pack's file count", files, vm.soundLoadingProgress)
		assertEquals(files, vm.soundLoadedFiles)
		assertEquals(100, vm.soundLoadingPercent)
		assertEquals(files, vm.soundLoadReport?.loadedFiles)
	}

	@Test
	fun failedFiles_stillEndTheProgressAtTheWholeFileCount() {
		val files = 3_000
		val failing = (0 until files step 7).mapTo(HashSet()) { "$it.wav" }
		val (vm, sent) = loadWithBusyMain(files, failing)

		assertTrue("Tasks sent to the main thread while $files files loaded: $sent", sent <= MAX_TASKS)
		assertEquals("Failed files count as settled", files, vm.soundLoadingProgress)
		assertEquals("Only prepared files count as prepared", files - failing.size, vm.soundLoadedFiles)
		assertEquals(files - failing.size, vm.soundLoadReport?.loadedFiles)
		assertEquals(failing.size, vm.soundLoadReport?.failures?.size)
	}

	@Test
	fun theProgressRisesWhileFilesLoadAndStopsAtTheFileCount() {
		val files = 3_000
		val vm = open(files, FakeEngine())
		val seen = mutableListOf<Int>()
		vm.initPlayback()
		vm.showScreenForLoading()
		val deadline = System.nanoTime() + 30_000_000_000L
		while (vm.soundLoadingActive && System.nanoTime() < deadline) {
			main.runAll { if (seen.lastOrNull() != vm.soundLoadingProgress) seen += vm.soundLoadingProgress }
			Thread.sleep(1)
		}
		main.runAll()

		assertEquals(false, vm.soundLoadingActive)
		assertEquals(files, vm.soundLoadingProgress)
		assertEquals("The progress never goes back: $seen", seen.sorted(), seen)
		assertEquals(files, seen.last())
	}

	private companion object {
		/**
		 * Loading start, auto play's sounds, the report, the end and the progress waiting behind them: what
		 * reaches the main thread must not grow with the file count (it was two tasks per file).
		 */
		const val MAX_TASKS = 10
	}
}
