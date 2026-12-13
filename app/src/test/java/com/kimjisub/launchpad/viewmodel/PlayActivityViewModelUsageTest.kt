package com.kimjisub.launchpad.viewmodel

import android.os.SystemClock
import com.kimjisub.launchpad.analytics.RecordingUsageSink
import com.kimjisub.launchpad.analytics.ScreenLayout
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.analytics.UsageEvent
import com.kimjisub.launchpad.analytics.UsageParam
import com.kimjisub.launchpad.audio.AudioFileFacts
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.diagnostics.PlayCrashKeys
import com.kimjisub.launchpad.tool.CrashContext
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Assert.assertNotEquals
import io.mockk.verify
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.io.File as JFile

/**
 * What the play screen tells usage analytics: `pack_load` when the pack is read and its sounds are
 * ready, `play_start` at the first sound, `play_end` on leaving. The view model outlives a rebuilt
 * activity, so it, not the activity, owns the session.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayActivityViewModelUsageTest {

	@get:Rule
	val tmp = TemporaryFolder()

	private val main = FakeMainDispatcher()
	private val sink = RecordingUsageSink()
	private val created = mutableListOf<PlayActivityViewModel>()
	private val crashKeyValues = mutableMapOf<String, String>()
	private val crashKeys = PlayCrashKeys(object : CrashContext {
		override fun setKey(key: String, value: String) { crashKeyValues[key] = value }
		override fun log(message: String) = Unit
	})

	/** Loads without the native audio library; [startOk] false makes the engine fail to start. */
	private class FakeEngine(private val startOk: Boolean = true) : SoundRunner.Engine {
		override fun inspect(file: File) = AudioInspection.Readable(AudioFileFacts(44_100, 1, 1))
		override fun start() = startOk
		override fun stop() {}
		override fun decode(file: JFile, interrupted: () -> Boolean) = OboeAudioEngine.DecodedAudio(ShortArray(1), 1, 1, 44_100)
		override fun load(decoded: OboeAudioEngine.DecodedAudio) = 1
		override fun unloadSound(soundId: Int) {}
		override fun unloadAll() {}
		override fun play(soundId: Int, volumeL: Float, volumeR: Float, loop: Int) = 0
		override fun stopVoice(stopKey: Int) {}
		override fun stopAllVoices() {}
	}

	/** Decoding waits until the test lets it finish, which keeps the pack in its not-yet-ready state. */
	private class SlowEngine : SoundRunner.Engine by FakeEngine() {
		private val mayFinish = CountDownLatch(1)

		fun finishDecoding() = mayFinish.countDown()

		override fun decode(file: JFile, interrupted: () -> Boolean): OboeAudioEngine.DecodedAudio {
			mayFinish.await(10, TimeUnit.SECONDS)
			return OboeAudioEngine.DecodedAudio(ShortArray(1), 1, 1, 44_100)
		}
	}

	@Before
	fun setUp() {
		Dispatchers.setMain(main)
		// Auto play paces itself with this clock, which stands still in a plain JVM test.
		mockkStatic(SystemClock::class)
		every { SystemClock.elapsedRealtime() } answers { System.nanoTime() / 1_000_000 }
	}

	@After
	fun tearDown() {
		stopPlayViewModels(created, drain = { main.runAll() }, restore = {
			unmockkStatic(SystemClock::class)
			unmockkConstructor(UniPackFolder::class)
			Dispatchers.resetMain()
		}) { runCatching { leave(it) } }
	}

	/** Runs what reaches the main thread, as the looper would, until [done] or the timeout. */
	private fun runUntil(timeoutMs: Long = 5_000, done: () -> Boolean) {
		val deadline = System.nanoTime() + timeoutMs * 1_000_000
		while (!done() && System.nanoTime() < deadline) {
			main.runAll()
			Thread.sleep(5)
		}
		main.runAll()
	}

	private fun runFor(durationMs: Long) = runUntil(durationMs) { false }

	private fun playStarts() = sink.named(UsageEvent.PLAY_START).map { it.parameters }

	private fun createPack(withSounds: Boolean = true, autoPlay: String? = null, withInfo: Boolean = true): File {
		val root = tmp.newFolder()
		if (withInfo) File(root, "info").writeText("title=Test\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=1\nsquareButton=true\n")
		// keySound is required by UniPack; a pack without sounds has it empty.
		File(root, "keySound").writeText(if (withSounds) "1 1 1 a.wav\n" else "")
		if (withSounds) {
			File(root, "sounds").mkdir()
			File(root, "sounds/a.wav").writeText("")
		}
		autoPlay?.let { File(root, "autoPlay").writeText(it) }
		return root
	}

	private fun newVm(engine: SoundRunner.Engine = FakeEngine()): PlayActivityViewModel {
		val vm = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), sink.analytics, engine, crashKeys = crashKeys)
		created += vm
		return vm
	}

	private fun load(vm: PlayActivityViewModel, pack: File) {
		runBlocking { withTimeout(5_000) { vm.loadUnipackOnce(pack.path).await() } }
	}

	/** What PlayActivity does once the pack is read and the layout exists. */
	private fun startPlayback(vm: PlayActivityViewModel) {
		vm.initState()
		vm.initPlayback()
		vm.showScreenForLoading()
	}

	private fun leave(vm: PlayActivityViewModel) {
		PlayActivityViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(vm)
	}

	private fun names() = sink.events.map { it.name }

	private fun loadSuccess() = sink.events.first { it.name == UsageEvent.PACK_LOAD }

	@Test
	fun aHumanPressAfterAutoPlayIsRecordedOnceWithoutAnotherPlayStart() {
		val vm = newVm()
		load(vm, createPack(autoPlay = LONG_AUTO_PLAY))
		startPlayback(vm)
		sink.awaitEvent(UsageEvent.PACK_LOAD)
		runUntil { vm.soundResultsSettled }
		vm.switchPlayMode(PlayMode.AutoPlay)
		runUntil { playStarts().isNotEmpty() }
		assertEquals(emptyList<String>(), sink.named(UsageEvent.PLAY_FIRST_INPUT).map { it.name })
		vm.switchPlayMode(PlayMode.None)
		repeat(3) {
			vm.padTouch(0, 0, true)
			vm.padTouch(0, 0, false)
		}
		leave(vm)

		assertEquals(1, sink.named(UsageEvent.PLAY_FIRST_INPUT).size)
		assertEquals(listOf(mapOf(UsageParam.TRIGGER to "autoplay")), playStarts())
	}

	@Test
	fun theFirstPressRecordsWhetherItCameFromTheScreenOrAController() {
		val pressOn = mapOf<String, (PlayActivityViewModel) -> Unit>(
			"screen" to { it.padTouch(0, 0, true); it.padTouch(0, 0, false) },
			"midi" to { it.controllerPadTouch(0, 0, true); it.controllerPadTouch(0, 0, false) },
		)
		for ((source, press) in pressOn) {
			val recorded = sink.events.size
			val vm = newVm()
			load(vm, createPack())
			startPlayback(vm)
			runUntil { sink.events.drop(recorded).any { it.name == UsageEvent.PACK_LOAD } }
			press(vm)
			pressOn.values.forEach { it(vm) }
			leave(vm)

			val firstInputs = sink.events.drop(recorded).filter { it.name == UsageEvent.PLAY_FIRST_INPUT }
			assertEquals(source, listOf(mapOf(UsageParam.TRIGGER to "pad", UsageParam.INPUT_SOURCE to source)), firstInputs.map { it.parameters })
		}
	}

	@Test
	fun aPackIsNotCountedAsLoadedUntilItsSoundsAreReady() {
		val vm = newVm()
		load(vm, createPack())
		assertEquals("reading the files is not the end of loading", emptyList<String>(), names())

		startPlayback(vm)
		sink.awaitEvent(UsageEvent.PACK_LOAD)

		assertEquals(listOf(UsageEvent.PACK_LOAD), names())
		assertEquals("success", loadSuccess().parameters[UsageParam.RESULT])
		assertEquals("lt_1s", loadSuccess().parameters[UsageParam.DURATION_BUCKET])
	}

	@Test
	fun firstPadPressStartsOneSessionAndLeavingEndsItOnce() {
		val vm = newVm()
		load(vm, createPack())
		startPlayback(vm)
		sink.awaitEvent(UsageEvent.PACK_LOAD)

		vm.padTouch(0, 0, true)
		vm.padTouch(0, 0, false)
		vm.screenVisible = false // the app goes to the background and comes back: the same session
		vm.screenVisible = true
		vm.padTouch(1, 1, true)
		vm.padTouch(1, 1, false)
		assertEquals(listOf(UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_FIRST_INPUT), names())
		assertEquals(mapOf(UsageParam.TRIGGER to "pad"), sink.named(UsageEvent.PLAY_START).single().parameters)

		leave(vm)
		leave(vm)

		assertEquals(listOf(UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_FIRST_INPUT, UsageEvent.PLAY_END), names())
		assertEquals(mapOf(UsageParam.DURATION_BUCKET to "lt_1s"), sink.named(UsageEvent.PLAY_END).single().parameters)
	}

	@Test
	fun playStartCarriesTheWindowTheActivityLastReported() {
		val vm = newVm()
		vm.screenLayoutChanged(ScreenLayout.of(2_000, 1_200, false))
		load(vm, createPack())
		startPlayback(vm)
		sink.awaitEvent(UsageEvent.PACK_LOAD)
		vm.screenLayoutChanged(ScreenLayout.of(900, 1_100, true)) // turned to portrait and moved into split screen

		vm.padTouch(0, 0, true)

		assertEquals(
			mapOf(
				UsageParam.TRIGGER to "pad",
				UsageParam.ORIENTATION to "portrait",
				UsageParam.SCREEN_SHORT_SIDE to "840dp_plus",
				UsageParam.WINDOW_MODE to "multi_window",
			),
			sink.named(UsageEvent.PLAY_START).single().parameters,
		)
	}

	@Test
	fun crashReportsCarryTheWindowWhileThePlayScreenIsOpenAndNotAfter() {
		val vm = newVm()
		vm.screenLayoutChanged(ScreenLayout.of(1_280, 800, false))
		assertEquals(
			mapOf("play_orientation" to "landscape", "play_screen_short_side" to "600dp_839dp", "play_window_mode" to "full_screen"),
			crashKeyValues,
		)

		leave(vm)

		assertEquals(setOf(""), crashKeyValues.values.toSet())
	}

	@Test
	fun padOutsideThePackGridIsNotAPlayStart() {
		val vm = newVm()
		load(vm, createPack())
		startPlayback(vm)
		sink.awaitEvent(UsageEvent.PACK_LOAD)

		vm.padTouch(-1, 0, true)
		vm.padTouch(0, 99, true)

		assertEquals(listOf(UsageEvent.PACK_LOAD), names())
	}

	@Test
	fun leavingBeforeTheFirstSoundSendsNoPlayEvents() {
		val vm = newVm()
		load(vm, createPack())
		startPlayback(vm)
		sink.awaitEvent(UsageEvent.PACK_LOAD)

		leave(vm)

		assertEquals(listOf(UsageEvent.PACK_LOAD), names())
	}

	@Test
	fun leavingWhileThePackIsStillLoadingIsOneCancelledLoad() {
		val vm = newVm()
		load(vm, createPack())

		leave(vm)
		startPlayback(vm)

		assertEquals(listOf(UsageEvent.PACK_LOAD), names())
		assertEquals("cancelled", loadSuccess().parameters[UsageParam.RESULT])
	}

	@Test
	fun aRebuiltActivityDoesNotStartASecondLoad() {
		val vm = newVm()
		val pack = createPack()
		repeat(3) {
			load(vm, pack) // each rebuilt PlayActivity asks the same view model again
			startPlayback(vm)
		}
		sink.awaitEvent(UsageEvent.PACK_LOAD)
		vm.padTouch(0, 0, true)
		leave(vm)

		assertEquals(listOf(UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_FIRST_INPUT, UsageEvent.PLAY_END), names())
	}

	@Test
	fun aPackWithoutAnInfoFileIsAnInvalidPackAndNeverPlays() {
		val vm = newVm()
		load(vm, createPack(withInfo = false))

		vm.padTouch(0, 0, true)
		leave(vm)

		assertEquals(listOf(UsageEvent.PACK_LOAD), names())
		assertEquals(
			mapOf(UsageParam.RESULT to "failure", UsageParam.ERROR_TYPE to "invalid_pack"),
			loadSuccess().parameters,
		)
	}

	@Test
	fun anUnreadablePackIsAFileAccessFailure() {
		mockkConstructor(UniPackFolder::class)
		every { anyConstructed<UniPackFolder>().load() } throws IOException("/private/path/Secret Pack: Permission denied")
		val vm = newVm()

		try {
			load(vm, createPack())
			fail("the load should have thrown")
		} catch (_: IOException) {
		}
		leave(vm)

		assertEquals(
			listOf(sink.pack(UsageEvent.PACK_LOAD, UsageParam.RESULT to "failure", UsageParam.ERROR_TYPE to "file_access")),
			sink.events,
		)
	}

	@Test
	fun anAudioEngineThatCannotStartIsASoundEngineFailure() {
		val vm = newVm(FakeEngine(startOk = false))
		load(vm, createPack())
		startPlayback(vm)
		sink.awaitEvent(UsageEvent.PACK_LOAD)

		vm.padTouch(0, 0, true)
		leave(vm)

		assertEquals(listOf(UsageEvent.PACK_LOAD), names())
		assertEquals(
			mapOf(UsageParam.RESULT to "failure", UsageParam.ERROR_TYPE to "sound_engine"),
			loadSuccess().parameters,
		)
	}

	@Test
	fun outputStartFailureShowsTheAudioState() {
		val vm = newVm(FakeEngine(startOk = false))
		val notices = mutableListOf<Int>()
		val callback = mockk<PlayActivityViewModel.UiCallback>(relaxed = true)
		every { callback.showStartFailure(any()) } answers { notices += firstArg<Int>() }
		vm.uiCallback = callback
		load(vm, createPack())
		startPlayback(vm)
		runUntil { notices.isNotEmpty() }
		assertEquals(1, notices.size)
		assertEquals(com.kimjisub.launchpad.R.string.pack_problem_audio, notices.single())
		verify(exactly = 1) { callback.showStartFailure(notices.single()) }
	}

	@Test fun engineMemoryFailureKeepsItsRecoveryStateWithoutAnAttachedScreen() =
		startFailureWithoutScreen(OutOfMemoryError("injected engine allocation failure"), com.kimjisub.launchpad.R.string.pack_problem_memory)

	@Test fun engineSetupFailureKeepsItsRecoveryStateWithoutAnAttachedScreen() =
		startFailureWithoutScreen(UnsatisfiedLinkError("injected engine setup failure"), com.kimjisub.launchpad.R.string.pack_problem_start)

	private fun startFailureWithoutScreen(failure: Throwable, title: Int) {
		val engine = object : SoundRunner.Engine by FakeEngine() {
			override fun start(): Boolean = throw failure
		}
		val vm = newVm(engine)
		vm.uiCallback = null
		load(vm, createPack())
		startPlayback(vm)
		runUntil { vm.packFailureTitle != null }
		assertEquals(title, vm.packFailureTitle)
		assertFalse(vm.enable)
		assertFalse(vm.soundLoadingActive)
	}

    @Test fun aPartialDecodeFailureIsNotRecordedAsSuccessfulCompatibility() {
        val engine = object : SoundRunner.Engine by FakeEngine() {
            override fun decode(file: JFile, interrupted: () -> Boolean): OboeAudioEngine.DecodedAudio? =
                if (file.name == "a.wav") null else OboeAudioEngine.DecodedAudio(shortArrayOf(1), 1, 1, 44_100)
        }
        val vm = newVm(engine)
        val root = createPack()
        File(root, "sounds/b.wav").writeText("")
        File(root, "keySound").writeText("1 1 1 a.wav\n1 1 2 b.wav\n")
        load(vm, root)
        startPlayback(vm)
        sink.awaitEvent(UsageEvent.PACK_LOAD)
        assertEquals("failure", loadSuccess().parameters[UsageParam.RESULT])
        assertEquals("sound_engine", loadSuccess().parameters[UsageParam.ERROR_TYPE])
    }

	@Test
	fun aPartialDecodeFailureStillRecordsThePlayableSession() {
		assertPartialFailureRecordsPlay(memoryFailure = false)
	}

	@Test
	fun aPartialMemoryFailureStillRecordsThePlayableSession() {
		assertPartialFailureRecordsPlay(memoryFailure = true)
	}

	private fun assertPartialFailureRecordsPlay(memoryFailure: Boolean) {
		val engine = object : SoundRunner.Engine by FakeEngine() {
			override fun decode(file: JFile, interrupted: () -> Boolean): OboeAudioEngine.DecodedAudio? {
				if (file.name == "a.wav") {
					if (memoryFailure) throw OutOfMemoryError("simulated decode failure")
					return null
				}
				return OboeAudioEngine.DecodedAudio(shortArrayOf(1), 1, 1, 44_100)
			}
		}
		val vm = newVm(engine)
		val root = createPack()
		File(root, "sounds/b.wav").writeText("")
		File(root, "keySound").writeText("1 1 1 a.wav\n1 1 2 b.wav\n")
		load(vm, root)
		startPlayback(vm)
		runUntil { vm.soundLoadReport != null && !vm.soundLoadingActive }
		assertEquals(1, vm.soundLoadReport?.loadedFiles)
		repeat(2) {
			vm.padTouch(0, 1, true)
			vm.padTouch(0, 1, false)
		}
		leave(vm)
		leave(vm)

		assertEquals(
			listOf(UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_FIRST_INPUT, UsageEvent.PLAY_END),
			names(),
		)
		assertEquals(
			mapOf(UsageParam.RESULT to "failure", UsageParam.ERROR_TYPE to "sound_engine"),
			loadSuccess().parameters,
		)
		assertEquals("screen", sink.named(UsageEvent.PLAY_FIRST_INPUT).single().parameters[UsageParam.INPUT_SOURCE])
	}

    @Test
    fun autoPlayWaitsForRequiredSoundResultsAndDoesNotQueueAStart() {
        val engine = SlowEngine()
        val vm = newVm(engine)
        try {
            load(vm, createPack(autoPlay = "c 1\nt 1 1\nd 2000\n"))
            startPlayback(vm)
            runUntil { vm.soundLoadingActive }
            vm.switchPlayMode(PlayMode.AutoPlay)
            main.runAll()
            assertEquals("A loading play request must not start the song", false, vm.isAutoPlayPlaying)
            assertEquals(PlayMode.AutoPlay, vm.playMode)
            assertEquals(PlayActivityViewModel.AutoPlaySoundNotice.LOADING, vm.autoPlaySoundNotice)
            vm.autoPlayResume()
            main.runAll()
            assertEquals("The dimmed play button must not start the song", false, vm.isAutoPlayPlaying)
            engine.finishDecoding()
            runUntil { !vm.soundLoadingActive }
            assertEquals("Finishing a sound must not replay the earlier request", false, vm.isAutoPlayPlaying)
            assertEquals(PlayActivityViewModel.AutoPlaySoundNotice.READY, vm.autoPlaySoundNotice)
            vm.autoPlayResume()
            main.runAll()
            assertEquals(true, vm.isAutoPlayPlaying)
            assertEquals(null, vm.autoPlaySoundNotice)
        } finally {
            engine.finishDecoding()
        }
    }

    /** Decodes each named file only once the test releases it; [broken] files fail, [tooLong] ones are excluded. */
    private class PerFileEngine(
        private val broken: Set<String> = emptySet(),
        private val tooLong: Set<String> = emptySet(),
    ) : SoundRunner.Engine by FakeEngine() {
        private val gates = java.util.concurrent.ConcurrentHashMap<String, CountDownLatch>()
        private fun gate(name: String) = gates.getOrPut(name) { CountDownLatch(1) }
        fun release(name: String) = gate(name).countDown()
        fun releaseAll() = listOf("a.wav", "b.wav", "c.wav").forEach(::release)

        override fun inspect(file: File) =
            AudioInspection.Readable(AudioFileFacts(44_100, 1, if (file.name in tooLong) 601L * 44_100 else 1))

        override fun decode(file: JFile, interrupted: () -> Boolean): OboeAudioEngine.DecodedAudio? {
            gate(file.name).await(10, TimeUnit.SECONDS)
            return if (file.name in broken) null else OboeAudioEngine.DecodedAudio(ShortArray(1), 1, 1, 44_100)
        }
    }

    /**
     * Pads 1 1 (a.wav) and, with [twoNeeded], 1 3 (c.wav) are pressed by auto play; pad 1 2 (b.wav) is
     * not, and its result never holds auto play back.
     */
    private fun startWithNeededSounds(engine: PerFileEngine, twoNeeded: Boolean = false): PlayActivityViewModel {
        val vm = newVm(engine)
        val root = createPack(autoPlay = "c 1\nt 1 1\n" + (if (twoNeeded) "t 1 3\n" else "") + "d 60000\n")
        File(root, "sounds/b.wav").writeText("")
        File(root, "sounds/c.wav").writeText("")
        File(root, "keySound").writeText("1 1 1 a.wav\n1 1 2 b.wav\n1 1 3 c.wav\n")
        load(vm, root)
        startPlayback(vm)
        runUntil { vm.soundLoadingActive }
        return vm
    }

    @Test
    fun autoPlayWaitsOnlyForTheFilesItPresses() {
        val engine = PerFileEngine()
        try {
            val vm = startWithNeededSounds(engine)
            vm.switchPlayMode(PlayMode.AutoPlay)
            main.runAll()
            assertEquals("Waiting for a needed file", PlayActivityViewModel.AutoPlaySoundNotice.LOADING, vm.autoPlaySoundNotice)
            assertEquals(true, vm.autoPlayWaitingForSounds)
            engine.release("a.wav")
            runUntil { vm.autoPlaySounds != null }
            assertEquals(SoundRunner.AutoPlaySounds(1, 1), vm.autoPlaySounds)
            assertEquals("A file auto play never presses is still loading", true, vm.soundLoadingActive)
            assertEquals("The chain button tells one of its three files is ready", 33, vm.chainSoundPercent(0))
            assertEquals(PlayActivityViewModel.AutoPlaySoundNotice.NEEDED_READY, vm.autoPlaySoundNotice)
            assertEquals("Nothing starts by itself", false, vm.isAutoPlayPlaying)
            vm.autoPlayResume()
            main.runAll()
            assertEquals("▶ starts once the needed files have their results", true, vm.isAutoPlayPlaying)
            assertEquals(null, vm.autoPlaySoundNotice)
        } finally {
            engine.releaseAll()
        }
    }

    @Test
    fun aNeededFileThatCannotBeReadLetsAutoPlayStartWithoutIt() {
        val engine = PerFileEngine(broken = setOf("a.wav"))
        try {
            val vm = startWithNeededSounds(engine, twoNeeded = true)
            vm.switchPlayMode(PlayMode.AutoPlay)
            engine.release("a.wav")
            engine.release("b.wav")
            runUntil { vm.soundLoadingProgress == 2 }
            assertEquals("One needed file still waits", null, vm.autoPlaySounds)
            vm.autoPlayResume()
            main.runAll()
            assertEquals(false, vm.isAutoPlayPlaying)
            engine.release("c.wav")
            runUntil { vm.autoPlaySounds != null }
            assertEquals(SoundRunner.AutoPlaySounds(2, 1), vm.autoPlaySounds)
            assertEquals(PlayActivityViewModel.AutoPlaySoundNotice.READY_WITHOUT_SOME, vm.autoPlaySoundNotice)
            vm.autoPlayResume()
            main.runAll()
            assertEquals(true, vm.isAutoPlayPlaying)
            assertEquals(PlayActivityViewModel.AutoPlaySoundNotice.PLAYING_WITHOUT_SOME, vm.autoPlaySoundNotice)
        } finally {
            engine.releaseAll()
        }
    }

    @Test
    fun aNeededFileOverTheLimitLetsAutoPlayStartAtOnceWithoutSound() {
        val engine = PerFileEngine(tooLong = setOf("a.wav"))
        try {
            val vm = startWithNeededSounds(engine)
            runUntil { vm.autoPlaySounds != null }
            assertEquals("The limit decides before any decoding", SoundRunner.AutoPlaySounds(1, 0), vm.autoPlaySounds)
            assertEquals(true, vm.soundLoadingActive)
            vm.switchPlayMode(PlayMode.AutoPlay)
            main.runAll()
            assertEquals(true, vm.isAutoPlayPlaying)
            assertEquals(PlayActivityViewModel.AutoPlaySoundNotice.PLAYING_WITHOUT_SOUND, vm.autoPlaySoundNotice)
        } finally {
            engine.releaseAll()
        }
    }

    @Test
    fun theDimmedPlayButtonBelongsToAutoPlayOnly() {
        val engine = PerFileEngine()
        try {
            val vm = startWithNeededSounds(engine)
            vm.switchPlayMode(PlayMode.GuidePlay)
            main.runAll()
            assertEquals("Practice modes never wait for sounds", false, vm.autoPlayWaitingForSounds)
            vm.switchPlayMode(PlayMode.StepPractice)
            main.runAll()
            assertEquals(false, vm.autoPlayWaitingForSounds)
        } finally {
            engine.releaseAll()
        }
    }

    @Test
    fun theChosenModeCanBeTurnedOffAfterTheOutputIsLost() {
        val reopenFails = java.util.concurrent.atomic.AtomicBoolean(false)
        val engine = object : SoundRunner.Engine by FakeEngine() {
            override fun start() = !reopenFails.get()
        }
        val vm = newVm(engine)
        load(vm, createPack(autoPlay = LONG_AUTO_PLAY))
        startPlayback(vm)
        vm.screenVisible = true
        runUntil { vm.soundResultsSettled }
        vm.switchPlayMode(PlayMode.AutoPlay)
        main.runAll()
        reopenFails.set(true)
        hideAndShow(vm)
        runUntil { vm.audioOutputLost }
        vm.audioFocusPolicy.onFocusChange(android.media.AudioManager.AUDIOFOCUS_GAIN)
        assertEquals("Focus gain cannot clear a failed audio output", true, vm.playbackAudioUnavailable)
        assertEquals(PlayMode.AutoPlay, vm.playMode)
        // The menu has no separate "off": choosing the selected mode again turns it off.
        vm.switchPlayMode(PlayMode.AutoPlay)
        main.runAll()
        assertEquals(PlayMode.None, vm.playMode)
    }

    /** The stream thread applies the latest request only, so the output closes before it is shown again. */
    private fun hideAndShow(vm: PlayActivityViewModel) {
        vm.screenVisible = false
        assertEquals(true, vm.soundRunner!!.awaitStreamThread())
        vm.screenVisible = true
        assertEquals(true, vm.soundRunner!!.awaitStreamThread())
    }

    @Test
    fun anOutputThatCannotOpenAgainStopsAutoPlayUntilItOpens() {
        val opens = AtomicInteger(0)
        val reopenFails = java.util.concurrent.atomic.AtomicBoolean(false)
        val engine = object : SoundRunner.Engine by FakeEngine() {
            override fun start() = opens.incrementAndGet() > 0 && !reopenFails.get()
        }
        val vm = newVm(engine)
        load(vm, createPack(autoPlay = LONG_AUTO_PLAY))
        startPlayback(vm)
        vm.screenVisible = true
        runUntil { vm.soundResultsSettled }
        vm.switchPlayMode(PlayMode.AutoPlay)
        main.runAll()
        assertEquals(true, vm.isAutoPlayPlaying)
        assertEquals(false, vm.audioOutputLost)
        reopenFails.set(true)
        hideAndShow(vm)
        runUntil { vm.audioOutputLost }
        assertEquals("opened ${opens.get()} times", true, vm.audioOutputLost)
        assertEquals("Auto play stops with the output", false, vm.isAutoPlayPlaying)
        vm.autoPlayResume()
        main.runAll()
        assertEquals("▶ cannot start a song nobody can hear", false, vm.isAutoPlayPlaying)
        vm.switchPlayMode(PlayMode.GuidePlay)
        main.runAll()
        assertEquals("No mode can start a song nobody can hear", PlayMode.AutoPlay, vm.playMode)
        vm.cyclePlayMode()
        main.runAll()
        assertEquals("The controller key turns the chosen mode off instead of moving on", PlayMode.None, vm.playMode)
        vm.cyclePlayMode()
        main.runAll()
        assertEquals("…and starts nothing", PlayMode.None, vm.playMode)
        vm.switchPlayMode(PlayMode.AutoPlay)
        main.runAll()
        assertEquals(PlayMode.None, vm.playMode)
        reopenFails.set(false)
        hideAndShow(vm)
        runUntil { !vm.audioOutputLost }
        assertEquals(false, vm.audioOutputLost)
        assertEquals("Auto play does not start again by itself", false, vm.isAutoPlayPlaying)
    }

    @Test
    fun theModeKeyLightsRedForAMomentWhenNoModeCanStart() {
        val reopenFails = java.util.concurrent.atomic.AtomicBoolean(false)
        val engine = object : SoundRunner.Engine by FakeEngine() {
            override fun start() = !reopenFails.get()
        }
        val vm = newVm(engine)
        load(vm, createPack(autoPlay = LONG_AUTO_PLAY))
        startPlayback(vm)
        vm.screenVisible = true
        runUntil { vm.soundResultsSettled }
        fun modeKey() = vm.channelManager.get(-1, PlayActivityViewModel.MODE_KEY)
        vm.toggleOptionWindow(true)
        main.runAll()
        assertEquals("The open menu lights the mode key", PlayActivityViewModel.LED_YELLOW, modeKey()?.code)
        vm.toggleOptionWindow(false)
        reopenFails.set(true)
        hideAndShow(vm)
        runUntil { vm.audioOutputLost }
        assertEquals(PlayMode.None, vm.playMode)
        assertEquals(null, modeKey())
        vm.cyclePlayMode()
        main.runAll()
        assertEquals(PlayMode.None, vm.playMode)
        assertEquals("A press that starts nothing lights the key red", PlayActivityViewModel.LED_RED, modeKey()?.code)
        runUntil { modeKey() == null }
        assertEquals("…for a moment only", null, modeKey())
        vm.toggleOptionWindow(true)
        main.runAll()
        assertEquals("No mode can start, so the open menu leaves the key dark", null, modeKey())
        vm.cyclePlayMode()
        main.runAll()
        assertEquals("The red light shows over the open menu too", PlayActivityViewModel.LED_RED, modeKey()?.code)
        runUntil { modeKey() == null }
        reopenFails.set(false)
        hideAndShow(vm)
        runUntil { !vm.audioOutputLost }
        assertEquals("The key lights again once a mode can start", PlayActivityViewModel.LED_YELLOW, modeKey()?.code)
    }

    @Test
    fun aSecondRefusedPressKeepsItsOwnRedLight() {
        val reopenFails = java.util.concurrent.atomic.AtomicBoolean(false)
        val engine = object : SoundRunner.Engine by FakeEngine() {
            override fun start() = !reopenFails.get()
        }
        val vm = newVm(engine)
        load(vm, createPack(autoPlay = LONG_AUTO_PLAY))
        startPlayback(vm)
        vm.screenVisible = true
        runUntil { vm.soundResultsSettled }
        fun modeKey() = vm.channelManager.get(-1, PlayActivityViewModel.MODE_KEY)
        reopenFails.set(true)
        hideAndShow(vm)
        runUntil { vm.audioOutputLost }
        vm.cyclePlayMode()
        main.runAll()
        runFor(300)
        // The second press cancels the first one's timer, whose ending must not put out the new light.
        vm.cyclePlayMode()
        main.runAll()
        runFor(300)
        assertEquals("The second press's light went out with the first one's", PlayActivityViewModel.LED_RED, modeKey()?.code)
        runUntil { modeKey() == null }
        assertEquals(null, modeKey())
    }

    @Test
    fun aNewViewModelTellsThatEverySoundIsReady() {
        val first = newVm()
        assertEquals(true, first.soundReadyNotice.begin(allReady = true))
        first.soundReadyNotice.end()
        assertEquals("Told once for the sounds this view model prepared", false, first.soundReadyNotice.begin(allReady = true))
        // A pack opened again after the process ended prepares its sounds in a new view model.
        assertEquals(true, newVm().soundReadyNotice.begin(allReady = true))
    }

    @Test
    fun aPressBeforeItsSoundIsReadyIsToldAndAHeldOneIsAskedToPressAgain() {
        val engine = SlowEngine()
        val vm = newVm(engine)
        try {
            load(vm, createPack())
            startPlayback(vm)
            runUntil { vm.soundLoadingActive }
            vm.padTouch(0, 0, true)
            main.runAll()
            assertEquals(true, vm.soundPendingPressNoticeVisible)
            assertEquals(false, vm.soundReleaseNoticeVisible)
            engine.finishDecoding()
            runUntil { !vm.soundLoadingActive }
            assertEquals("A press still held when its sound is ready must be asked to press again", true, vm.soundReleaseNoticeVisible)
            vm.padTouch(0, 0, false)
            main.runAll()
            assertEquals(false, vm.soundReleaseNoticeVisible)
            vm.padTouch(0, 0, true)
            vm.padTouch(0, 0, false)
            main.runAll()
            assertEquals("A press of a ready sound is not a press before its sound", false, vm.soundReleaseNoticeVisible)
        } finally {
            engine.finishDecoding()
        }
    }

	@Test
	fun aPackWhoseSoundsAllFailNeverRecordsPlay() {
		val engine = object : SoundRunner.Engine by FakeEngine() {
			override fun decode(file: JFile, interrupted: () -> Boolean): OboeAudioEngine.DecodedAudio? = null
		}
		val vm = newVm(engine)
		load(vm, createPack())
		startPlayback(vm)
		runUntil { vm.soundLoadReport != null && !vm.soundLoadingActive }
		assertEquals(true, vm.soundLoadReport?.allFailed)
		vm.padTouch(0, 0, true)
		vm.padTouch(0, 0, false)
		leave(vm)

		assertEquals(listOf(UsageEvent.PACK_LOAD), names())
		assertEquals(
			mapOf(UsageParam.RESULT to "failure", UsageParam.ERROR_TYPE to "sound_engine"),
			loadSuccess().parameters,
		)
	}

	@Test
	fun decodingMemoryFailureKeepsTheMemoryReasonAndRetryOnScreen() {
		val engine = object : SoundRunner.Engine by FakeEngine() {
			override fun decode(file: JFile, interrupted: () -> Boolean): OboeAudioEngine.DecodedAudio = throw OutOfMemoryError("simulated decode failure")
		}
		val vm = newVm(engine)
		val notices = mutableListOf<Int>()
		val callback = mockk<PlayActivityViewModel.UiCallback>(relaxed = true)
		every { callback.showStartFailure(any()) } answers { notices += firstArg<Int>() }
		vm.uiCallback = callback
		load(vm, createPack())
		startPlayback(vm)
		runUntil { vm.soundLoadReport != null }
        assertEquals(emptyList<Int>(), notices)
        assertEquals(true, vm.soundLoadReport?.allFailed)
        assertEquals(listOf(SoundRunner.FailureReason.MEMORY), vm.soundLoadReport!!.failures.map { it.reason })
        assertEquals("Nothing opens over the pads; the menu holds the failure", false, vm.isOptionWindowVisible)
        verify(exactly = 0) { callback.showStartFailure(any()) }
	}

	/** A pack of only LEDs or auto play has nothing to decode; its load still ends and a press still starts a session. */
	@Test
	fun aPackWithoutSoundsLoadsAndPlaysLikeAnyOther() {
		val vm = newVm()
		load(vm, createPack(withSounds = false))
		startPlayback(vm)
		sink.awaitEvent(UsageEvent.PACK_LOAD)

		vm.padTouch(0, 0, true)

		assertEquals(listOf(UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_FIRST_INPUT), names())
	}

	@Test
	fun autoPlayStartsTheSessionOnceHoweverOftenItIsSwitchedOn() {
		val vm = newVm()
		load(vm, createPack(autoPlay = LONG_AUTO_PLAY))
		startPlayback(vm)
		sink.awaitEvent(UsageEvent.PACK_LOAD)
		runUntil { vm.soundResultsSettled }

		vm.switchPlayMode(PlayMode.AutoPlay)
		runUntil { playStarts().isNotEmpty() }
		vm.switchPlayMode(PlayMode.None)
		vm.switchPlayMode(PlayMode.AutoPlay)
		runFor(AUTO_PLAY_NOTE_MS * 3)
		vm.padTouch(0, 0, true)
		leave(vm)

		assertEquals(listOf(UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_FIRST_INPUT, UsageEvent.PLAY_END), names())
		assertEquals(listOf(mapOf(UsageParam.TRIGGER to "autoplay")), playStarts())
	}

	/** Step practice and guide play only show where to press; nothing sounds until the person presses. */
	@Test
	fun enteringStepPracticeOrGuidePlayIsNotAPlayStartButThePressThatFollowsIs() {
		for (mode in listOf(PlayMode.StepPractice, PlayMode.GuidePlay)) {
			val recorded = sink.events.size
			val vm = newVm()
			load(vm, createPack(autoPlay = LONG_AUTO_PLAY))
			startPlayback(vm)
			runUntil { sink.events.drop(recorded).any { it.name == UsageEvent.PACK_LOAD } }

			vm.switchPlayMode(mode)
			runFor(AUTO_PLAY_NOTE_MS * 3)
			assertEquals("$mode alone", listOf(UsageEvent.PACK_LOAD), names().drop(recorded))

			vm.padTouch(0, 0, true)
			leave(vm)

			assertEquals("$mode", listOf(UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_FIRST_INPUT, UsageEvent.PLAY_END), names().drop(recorded))
			assertEquals("$mode", mapOf(UsageParam.TRIGGER to "pad"), playStarts().last())
		}
	}

	/** Nobody touches a pad: the first sound comes from auto play, whatever mode was entered before it. */
	@Test
	fun autoPlayChosenAfterStepPracticeWithoutAPressIsAnAutoPlayStart() {
		val vm = newVm()
		load(vm, createPack(autoPlay = LONG_AUTO_PLAY))
		startPlayback(vm)
		sink.awaitEvent(UsageEvent.PACK_LOAD)

		vm.switchPlayMode(PlayMode.StepPractice)
		runFor(AUTO_PLAY_NOTE_MS * 3)
		vm.switchPlayMode(PlayMode.AutoPlay)
		runUntil { playStarts().isNotEmpty() }
		leave(vm)

		assertEquals(listOf(UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_END), names())
		assertEquals(listOf(mapOf(UsageParam.TRIGGER to "autoplay")), playStarts())
	}

	/** The option panel can switch auto play on while the sounds are still decoding. */
	@Test
	fun autoPlaySwitchedOnBeforeTheSoundsAreReadyWaitsForPlayOnceTheyAre() {
		val engine = SlowEngine()
		val vm = newVm(engine)
		load(vm, createPack(autoPlay = LONG_AUTO_PLAY))
		startPlayback(vm)

		vm.switchPlayMode(PlayMode.AutoPlay)
		runFor(AUTO_PLAY_NOTE_MS * 3)
		assertEquals("auto play pressing pads of a pack that is not ready", emptyList<String>(), names())

		engine.finishDecoding()
		sink.awaitEvent(UsageEvent.PACK_LOAD)
		runUntil { vm.soundResultsSettled }
		runFor(AUTO_PLAY_NOTE_MS * 3)
		assertEquals("prepared sounds must not start auto play by themselves", emptyList<Map<String, String>>(), playStarts())
		vm.autoPlayResume()
		runUntil { playStarts().isNotEmpty() }
		leave(vm)

		assertEquals(listOf(UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_END), names())
		assertEquals(listOf(mapOf(UsageParam.TRIGGER to "autoplay")), playStarts())
	}

	@Test
	fun autoPlaySwitchedOnBeforeTheSoundsAreReadyAndLeftBeforeTheyAreIsOnlyACancelledLoad() {
		val engine = SlowEngine()
		val vm = newVm(engine)
		load(vm, createPack(autoPlay = LONG_AUTO_PLAY))
		startPlayback(vm)

		vm.switchPlayMode(PlayMode.AutoPlay)
		runFor(AUTO_PLAY_NOTE_MS * 3)
		leave(vm)
		engine.finishDecoding()
		runFor(AUTO_PLAY_NOTE_MS * 3)

		assertEquals(listOf(sink.pack(UsageEvent.PACK_LOAD, UsageParam.RESULT to "cancelled")), sink.events)
	}

	@Test
	fun aRealPressBeforeTheSoundsAreReadyIsNotAPlayStartButTheFirstOneAfterIs() {
		val engine = SlowEngine()
		val vm = newVm(engine)
		load(vm, createPack())
		startPlayback(vm)

		vm.padTouch(0, 0, true)
		vm.padTouch(0, 0, false)
		assertEquals(emptyList<String>(), names())

		engine.finishDecoding()
		sink.awaitEvent(UsageEvent.PACK_LOAD)
		assertEquals("becoming ready is not a press", listOf(UsageEvent.PACK_LOAD), names())

		vm.padTouch(0, 0, true)

		assertEquals(listOf(mapOf(UsageParam.TRIGGER to "pad")), playStarts())
	}

	@Test
	fun changingModesAfterThePlayStartedAddsNoSecondStart() {
		val vm = newVm()
		load(vm, createPack(autoPlay = LONG_AUTO_PLAY))
		startPlayback(vm)
		sink.awaitEvent(UsageEvent.PACK_LOAD)

		vm.padTouch(0, 0, true)
		vm.padTouch(0, 0, false)
		for (mode in listOf(PlayMode.StepPractice, PlayMode.AutoPlay, PlayMode.GuidePlay, PlayMode.AutoPlay, PlayMode.None)) {
			vm.switchPlayMode(mode)
			runFor(AUTO_PLAY_NOTE_MS * 3)
		}
		leave(vm)

		assertEquals(listOf(UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_FIRST_INPUT, UsageEvent.PLAY_END), names())
		assertEquals(listOf(mapOf(UsageParam.TRIGGER to "pad")), playStarts())
	}

	/** Analytics that cannot start, as when Firebase fails to initialise, must not cost the person the pack. */
	@Test
	fun aBrokenAnalyticsSinkDoesNotStopLoadingOrPlaying() {
		val reported = CopyOnWriteArrayList<String>()
		val broken = UsageAnalytics { name, _ ->
			reported += name
			throw IllegalStateException("Firebase is not initialised")
		}
		val played = AtomicInteger()
		val engine = object : SoundRunner.Engine by FakeEngine() {
			override fun play(soundId: Int, volumeL: Float, volumeR: Float, loop: Int) = played.incrementAndGet()
		}
		val vm = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), broken, engine).also { created += it }

		load(vm, createPack())
		startPlayback(vm)
		runUntil { UsageEvent.PACK_LOAD in reported }
		vm.padTouch(0, 0, true)
		vm.padTouch(0, 0, false)
		leave(vm)

		assertEquals("the pad's sound was played", 1, played.get())
		assertEquals(listOf(UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_FIRST_INPUT, UsageEvent.PLAY_END), reported.toList())
	}

	private companion object {
		const val AUTO_PLAY_NOTE_MS = 40L

		/** Presses one pad after another for some twenty seconds, so auto play is still running whenever a test looks. */
		val LONG_AUTO_PLAY = (0 until 256).joinToString("") { i ->
			val pad = "${i / 8 % 8 + 1} ${i % 8 + 1}"
			"o $pad\nd $AUTO_PLAY_NOTE_MS\nf $pad\nd $AUTO_PLAY_NOTE_MS\n"
		}
	}
}
