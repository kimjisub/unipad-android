package com.kimjisub.launchpad.unipack.runner

import androidx.annotation.MainThread
import androidx.annotation.VisibleForTesting
import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.audio.AudioFileInspector
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.audio.AudioExclusion
import com.kimjisub.launchpad.audio.AudioReference
import com.kimjisub.launchpad.audio.AudioPackBounds
import com.kimjisub.launchpad.audio.AudioSelection
import com.kimjisub.launchpad.audio.AudioSelector
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.Sound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicIntegerArray

class SoundRunner(
	private val unipack: UniPack,
	private val chain: ChainObserver,
	private val loadingListener: LoadingListener,
	private val scope: CoroutineScope,
	private val engine: Engine = OboeEngine,
	// Every runner of the process must share one, so a pack's teardown runs before the next pack opens.
	private val streamThread: Executor = AudioStreamThread,
	// Decides between this screen and the main screen's pack preview; see AudioEngineOwnership.
	private val ownership: AudioEngineOwnership = AudioEngineOwnership.shared,
) {

	private data class PendingSound(val sound: Sound, val chain: Int, val x: Int, val y: Int, val line: Int)

	private var stopKey: Array<Array<Array<Int>>>

	private data class HeldPad(val x: Int, val y: Int, val owner: Any)
	// Releases follow their press, even if another input plays the same pad on a different chain.
	private val heldLoops = mutableMapOf<HeldPad, Int>()
	@Volatile
	private var engineStarted = false

	// The loader thread and the stream thread both change the process-wide engine. Every engine
	// start and stop, sound load and release happens under this lock, so once the sounds are released
	// nothing more is loaded and no id is freed twice. The main thread never takes it: opening and
	// closing the output run on [streamThread], which applies whatever the screen asked for last.
	private val engineLock = Any()
	private var destroyed = false // guarded by engineLock
	private var streamOpen = false // guarded by engineLock
	private val streamPaused = MutableStateFlow(false) // written by pauseStream/resumeStream only
	private var outputLost = false // guarded by engineLock

	// Each chain's distinct files and how many of them were prepared, for the chain buttons' screen-reader
	// text. Written by the loader, read from the main thread.
	private val chainFileCounts = AtomicIntegerArray(unipack.chain)
	private val chainFilesLoaded = AtomicIntegerArray(unipack.chain)

	/** Prepared files of chain [c] out of all its files, rounded down, or null for a chain without sounds. */
	fun chainLoadedPercent(c: Int): Int? {
		if (c !in 0 until chainFileCounts.length()) return null
		val total = chainFileCounts.get(c)
		return if (total > 0) chainFilesLoaded.get(c) * 100 / total else null
	}
	@Volatile
	private var closing = false
	private val loadJob: Job

	enum class FailureReason { LIMIT, UNREADABLE, DECODE, MEMORY }
	data class FileFailure(
		val file: File,
		val reason: FailureReason,
		val exclusion: AudioExclusion? = null,
		val originalName: String = file.name,
	)
	data class LoadReport(val usedFiles: Int, val loadedFiles: Int, val failures: List<FileFailure>, val reservedCost: Long) {
		val allFailed: Boolean get() = usedFiles > 0 && loadedFiles == 0
		val compatibilityFailed: Boolean get() = failures.any { it.reason == FailureReason.DECODE || it.reason == FailureReason.MEMORY }
	}

	/**
	 * The distinct files auto play's own presses use, by the chain each press is written for: [loaded]
	 * of the [files] were prepared, and the others failed or were excluded.
	 */
	data class AutoPlaySounds(val files: Int, val loaded: Int) {
		val complete: Boolean get() = loaded == files
	}

	class AudioOutputUnavailableException : RuntimeException("Failed to open audio output")

	private val wormholeLock = Any()
	private val wormholeJobs = mutableSetOf<Job>()
	private var applyingWormhole = false // guarded by wormholeLock
	private val cancelWormholesOnChainSelection: (Int, Int) -> Unit = { _, _ ->
		synchronized(wormholeLock) {
			// A scheduled wormhole must not cancel the other wormholes in the same chord.
			if (!applyingWormhole) cancelPendingWormholes()
		}
	}

	interface LoadingListener {
		/** [soundCount] is the number of distinct files the pack's sounds use. */
		fun onStart(soundCount: Int)
		/** One file's result is settled: prepared, failed or excluded. */
		fun onProgressTick()
		/** The file whose result follows in [onProgressTick] was prepared; called just before it. */
		fun onFileLoaded() {}
		fun onEnd()
		fun onReport(report: LoadReport) {}
		/** Every file auto play uses has its result; the rest of the pack may still be loading. Called once. */
		fun onAutoPlaySoundsSettled(sounds: AutoPlaySounds) {}
		/**
		 * The output failed to open again after the screen came back ([available] false), or opened again
		 * after such a failure (true). Called on the stream thread. A failure of the very first opening
		 * goes to [onException] instead.
		 */
		fun onOutputChanged(available: Boolean) {}
		fun onException(throwable: Throwable)
	}

	/** The part of the audio engine this runner drives; lets loading run in unit tests without the native library. */
	interface Engine {
		fun start(): Boolean
		fun stop()
		fun inspect(file: File): AudioInspection = AudioFileInspector.inspect(file)
		/**
		 * Decodes [file], releasing the decoder and throwing [OboeAudioEngine.DecodeInterruptedException]
		 * as soon as [interrupted] answers true.
		 */
		fun decode(file: File, interrupted: () -> Boolean): OboeAudioEngine.DecodedAudio?
		fun load(decoded: OboeAudioEngine.DecodedAudio): Int
		fun unloadSound(soundId: Int)
		fun unloadAll()
		fun play(soundId: Int, volumeL: Float, volumeR: Float, loop: Int): Int
		fun stopVoice(stopKey: Int)
		fun stopAllVoices()

		/** See [OboeAudioEngine.outputToken]. */
		fun outputToken(): Int? = 1
	}

	internal object OboeEngine : Engine {
		override fun start() = OboeAudioEngine.start()
		override fun stop() = OboeAudioEngine.stop()
		override fun decode(file: File, interrupted: () -> Boolean) = OboeAudioEngine.decodeOnly(file, interrupted)
		override fun load(decoded: OboeAudioEngine.DecodedAudio) = OboeAudioEngine.loadDecoded(decoded)
		override fun unloadSound(soundId: Int) = OboeAudioEngine.unloadSound(soundId)
		override fun unloadAll() = OboeAudioEngine.unloadAll()
		override fun play(soundId: Int, volumeL: Float, volumeR: Float, loop: Int) =
			OboeAudioEngine.play(soundId, volumeL, volumeR, loop)
		override fun stopVoice(stopKey: Int) = OboeAudioEngine.stopVoice(stopKey)
		override fun stopAllVoices() = OboeAudioEngine.stopAllVoices()
		override fun outputToken() = OboeAudioEngine.outputToken()
	}

	// What the preview of a pack left loaded for this screen; released here if the output never opens.
	private val handover: AudioEngineOwnership.Handover?

	init {
		// First, before anything here can fail: the preview stops, and its release is queued ahead of this
		// runner's first start. release() gives the engine back.
		ownership.playScreenOpening()
		handover = ownership.takeHandover()
		try {
			chain.addSelectionObserver(cancelWormholesOnChainSelection)
			val table = unipack.soundTable
			// Take references before playback can rotate a pad's mapping during asynchronous loading.
			val pending = mutableListOf<PendingSound>()
			if (table != null) {
				for (i in 0 until unipack.chain)
					for (j in 0 until unipack.buttonX)
						for (k in 0 until unipack.buttonY)
							for ((line, sound) in (table[i][j][k] ?: continue).withIndex()) {
								pending.add(PendingSound(sound, i, j, k, line))
							}
			}
			val soundsToLoad = pending.map { it.sound }

			stopKey = Array(unipack.chain) {
				Array(unipack.buttonX) {
					Array(unipack.buttonY) {
						0
					}
				}
			}

			loadJob = scope.launch(Dispatchers.IO) {
				try {
					// Paths are resolved here, off the caller's thread. A file shared by several pads or chains
					// is one file to prepare and counts once.
					val uniqueFiles = soundsToLoad.groupBy { it.file.absolutePath }
					Log.play("soundCount: ${soundsToLoad.size}, files: ${uniqueFiles.size}")
					loadingListener.onStart(uniqueFiles.size)
					// Each chain's files in the order its pads list them; the visible chain's next file goes first.
					val chainFiles = Array(unipack.chain) { LinkedHashSet<String>() }
					for (p in pending) chainFiles[p.chain].add(p.sound.file.absolutePath)
					chainFiles.forEachIndexed { c, files -> chainFileCounts.set(c, files.size) }
					val started = withContext(streamThread.asCoroutineDispatcher()) {
						synchronized(engineLock) {
							if (destroyed) return@withContext null
							// start() also creates the native engine the sounds load into, so it runs even when
							// the screen was hidden first; the stream is then closed again until resumeStream().
							engine.start().also {
								engineStarted = it
								if (it) ownership.playScreenOutputTaken()
								streamOpen = it
								applyStreamState()
							}
						}
					} ?: return@launch
					if (!started) {
						throw AudioOutputUnavailableException()
					}

					// Sounds the preview of this pack already prepared are used as they are; any it prepared that
					// this plan does not admit, or a handover meant for another pack, are released.
					val handed = handover?.takeIf { it.packPath == unipack.getPathString() }?.sounds.orEmpty()
					val unused = HashMap(handover?.sounds.orEmpty()).apply { keys.retainAll { it !in handed } }

					val references = pending.map { AudioReference(it.chain, it.x, it.y, it.line, it.sound.file.absolutePath) }
					// Inspect and reserve the complete plan before any decoder can run. Neither a decoder's
					// completion order nor an allocation failure can change a later admission decision.
					val plan = AudioSelector.select(references, AudioPackBounds(unipack.chain, unipack.buttonX, unipack.buttonY)) {
						ensureActive()
						engine.inspect(File(it))
					}
					val failures = mutableListOf<FileFailure>()
					var loadedFiles = 0
					// Auto play waits for these files only, whatever their result; the other files never hold it back.
					val autoPlayFiles = autoPlayFiles(pending).filterTo(HashSet()) { it in uniqueFiles }
					val autoPlayWaiting = HashSet(autoPlayFiles)
					var autoPlayLoaded = 0
					fun reportAutoPlaySounds() = loadingListener.onAutoPlaySoundsSettled(AutoPlaySounds(autoPlayFiles.size, autoPlayLoaded))
					if (autoPlayWaiting.isEmpty()) reportAutoPlaySounds()
					// Gives every sound of the file its result at once, whichever chain or pad uses it.
					fun settle(selection: AudioSelection, soundId: Int, reason: FailureReason?): Boolean {
						val sounds = uniqueFiles.getValue(selection.identity)
						synchronized(engineLock) {
							if (destroyed) return false
							sounds.forEach { it.id = if (reason == null) soundId else Sound.UNDECODABLE }
						}
						if (reason == null) {
							loadedFiles++
							chainFiles.forEachIndexed { c, files -> if (selection.identity in files) chainFilesLoaded.incrementAndGet(c) }
							loadingListener.onFileLoaded()
						} else {
							failures.add(FileFailure(File(selection.identity), reason, selection.exclusion, sounds.first().originalName))
						}
						loadingListener.onProgressTick()
						if (autoPlayWaiting.remove(selection.identity)) {
							if (reason == null) autoPlayLoaded++
							if (autoPlayWaiting.isEmpty()) reportAutoPlaySounds()
						}
						return true
					}
					// Files the plan already turned away have their result before any decoding starts.
					val waiting = LinkedHashMap<String, AudioSelection>()
					for (selection in plan.files) {
						val exclusion = selection.exclusion
						if (exclusion == null) waiting[selection.identity] = selection
						else if (!settle(selection, Sound.UNDECODABLE, failureReason(exclusion))) return@launch
					}
					for ((path, id) in handed) if (path !in waiting) unused[path] = id
					if (unused.isNotEmpty()) synchronized(engineLock) {
						if (destroyed) return@launch
						unused.values.forEach(engine::unloadSound)
					}
					// One decoder at a time keeps PCM growth, down-mixing and the native copy from overlapping
					// across files. Real-device peak-memory verification remains necessary.
					while (waiting.isNotEmpty()) {
						// A decoder keeps the process in binder calls without a pause, so Android cannot freeze it
						// once it is cached and kills it within seconds. The load waits for the screen instead;
						// see decodeWhileVisible for the file in progress when the screen is hidden.
						streamPaused.first { !it }
						ensureActive()
						// The chain on screen goes first. A chain change during a decode takes effect from the
						// next file: the file in progress is finished rather than restarted.
						val identity = chainFiles.getOrNull(chain.value)?.firstOrNull { it in waiting } ?: waiting.keys.first()
						val selection = waiting.remove(identity)!!
						val file = File(identity)
						var reason: FailureReason?
						var soundId = Sound.UNDECODABLE
						val handedId = handed[identity]
						if (handedId != null) {
							if (!settle(selection, handedId, null)) return@launch
							continue
						}
						try {
							val decoded = try {
								decodeWhileVisible(file)
							} catch (e: CancellationException) {
								throw e
							} catch (e: Exception) {
								Log.err("Sound decode failed: ${file.name}", e)
								null
							}
							ensureActive()
							soundId = synchronized(engineLock) {
								if (destroyed) return@launch
								decoded?.let(engine::load) ?: Sound.UNDECODABLE
							}
							reason = if (soundId < 0) FailureReason.DECODE else null
						} catch (e: CancellationException) {
							throw e
						} catch (_: OutOfMemoryError) {
							reason = FailureReason.MEMORY
						}
						if (!settle(selection, soundId, reason)) return@launch
					}
					ensureActive()
					val report = LoadReport(plan.files.size, loadedFiles, failures.toList(), plan.reservedCost)
					loadingListener.onReport(report)
					// Even when no sound could be prepared, the pads, chains and lights stay usable.
					loadingListener.onEnd()
				} catch (e: CancellationException) {
					// destroy() cancelled the load; this is not a loading failure to report.
					throw e
				} catch (e: Throwable) {
					// OutOfMemoryError and UnsatisfiedLinkError are Errors, not RuntimeExceptions, and
					// used to take the process down instead of reaching onException.
					Log.err("[08] doInBackground", e)
					loadingListener.onException(e)
				}
			}
		} catch (e: Throwable) {
			// No screen holds this runner, so destroy() never comes: the engine is given back here, or every
			// later preview would wait for it until the app restarts.
			chain.removeSelectionObserver(cancelWormholesOnChainSelection)
			closing = true
			streamThread.execute {
				try {
					synchronized(engineLock) {
						destroyed = true
						handover?.sounds?.values?.forEach(engine::unloadSound)
					}
				} catch (t: Throwable) {
					Log.err("Releasing a play screen that failed to open failed", t)
				} finally {
					ownership.playScreenReleased()
					ownership.releaseUnclaimedNow(engine, packPath())
				}
			}
			throw e
		}
	}

	/**
	 * Every file mapped to a pad that auto play presses, on the chain the press is written for. All the
	 * sounds of such a pad count, as repeats and overlaps rotate through them; a press outside the
	 * pack's grid plays nothing.
	 */
	private fun autoPlayFiles(pending: List<PendingSound>): Set<String> {
		val presses = unipack.autoPlayTable?.elements.orEmpty()
			.filterIsInstance<AutoPlay.Element.On>()
			.mapTo(HashSet()) { Triple(it.currChain, it.x, it.y) }
		if (presses.isEmpty()) return emptySet()
		return pending.filter { Triple(it.chain, it.x, it.y) in presses }.mapTo(HashSet()) { it.sound.file.absolutePath }
	}

	/**
	 * Only the admission limits (length, one file, the whole pack) exclude a file for capacity; a format
	 * the device cannot play, sample rate and channel count included, is a failure to read it.
	 */
	private fun failureReason(exclusion: AudioExclusion): FailureReason = when (exclusion) {
		AudioExclusion.INVALID_FORMAT, AudioExclusion.READ_FAILURE,
		AudioExclusion.SAMPLE_RATE, AudioExclusion.CHANNELS -> FailureReason.UNREADABLE
		AudioExclusion.DURATION, AudioExclusion.SINGLE_LIMIT, AudioExclusion.PACK_LIMIT -> FailureReason.LIMIT
	}

	/**
	 * Decodes [file] while the screen is visible. Hiding the screen releases the decoder at once
	 * and drops the partial result, and the same file starts over when the screen returns: the
	 * media service still calls into the app while it closes a decoder, and Android kills an app
	 * frozen in the middle of such a call when it thaws it.
	 */
	private suspend fun decodeWhileVisible(file: File): OboeAudioEngine.DecodedAudio? {
		val job = currentCoroutineContext().job
		while (true) {
			try {
				return engine.decode(file) { streamPaused.value || !job.isActive }
			} catch (_: OboeAudioEngine.DecodeInterruptedException) {
				Log.play("Sound decode stopped (screen hidden or closed): ${file.name}")
				streamPaused.first { !it }
				job.ensureActive()
			}
		}
	}

	fun soundOn(x: Int, y: Int, followWormhole: Boolean = true, owner: Any = Unit) {
		val restarted = stopKey[chain.value][x][y]
		// Until the engine has started nothing can be playing, and when its native library failed
		// to load, any call into it throws and would take the app down.
		if (engineStarted) engine.stopVoice(restarted)
		heldLoops.entries.removeAll { it.value == restarted }
		soundOff(x, y, owner)
		val sound: Sound = unipack.soundGet(chain.value, x, y) ?: return
		// An unavailable sound keeps only its own turn silent, including during loading: the pad
		// still moves on to its next sound and still follows the sound's chain move.
		if (sound.id >= 0) {
			val key = engine.play(
				soundId = sound.id,
				volumeL = 1.0f,
				volumeR = 1.0f,
				// The native engine uses an Int; every negative count except -1 plays once.
				loop = sound.loop.coerceAtLeast(Int.MIN_VALUE.toLong()).toInt(),
			)
			stopKey[chain.value][x][y] = key
			if (sound.loop == -1L) heldLoops[HeldPad(x, y, owner)] = key
		}
		unipack.soundPush(chain.value, x, y)
		// Auto play has its own chain commands; live input alone schedules the delayed move.
		if (followWormhole && sound.wormhole != Sound.NO_WORMHOLE) {
			val move = scope.launch(Dispatchers.Main, start = CoroutineStart.LAZY) {
				delay(100)
				synchronized(wormholeLock) {
					ensureActive()
					applyingWormhole = true
					try {
						chain.value = sound.wormhole
					} finally {
						applyingWormhole = false
					}
				}
			}
			synchronized(wormholeLock) { wormholeJobs.add(move) }
			move.invokeOnCompletion { synchronized(wormholeLock) { wormholeJobs.remove(move) } }
			move.start()
		}
	}

	fun soundOff(x: Int, y: Int, owner: Any = Unit) {
		val key = heldLoops.remove(HeldPad(x, y, owner)) ?: return
		engine.stopVoice(key)
	}

	/** Silences every voice, including infinite loops, while keeping the stream and sounds loaded. */
	fun stopAll() {
		heldLoops.clear()
		if (engineStarted) engine.stopAllVoices()
	}

	/**
	 * Closes the output stream while the screen is hidden. Android 17 mutes an open stream of an app
	 * nobody can see, and with strict audio hardening aborts the process from the stream's callback
	 * thread. Loaded sounds stay in the engine, so [resumeStream] plays again without reloading. A
	 * load still running stops decoding its current file and starts that file over on [resumeStream].
	 * Both only record the request; the output is closed and reopened on [streamThread].
	 */
	@MainThread
	fun pauseStream() {
		if (closing || streamPaused.value) return
		streamPaused.value = true
		onStreamThread { applyStreamState() }
	}

	@MainThread
	fun resumeStream() {
		if (closing || !streamPaused.value) return
		streamPaused.value = false
		onStreamThread { applyStreamState() }
	}

	/**
	 * Opens or closes the output to match the screen's latest request; runs on [streamThread] under
	 * [engineLock]. Before the loader has started the engine there is nothing to open: the loader
	 * applies the request itself once it has.
	 */
	private fun applyStreamState() {
		if (destroyed || !engineStarted) return
		val wanted = !streamPaused.value
		if (wanted == streamOpen) return
		if (wanted) {
			streamOpen = engine.start()
			if (!streamOpen) Log.err("Failed to reopen the audio stream")
			if (outputLost == streamOpen) {
				outputLost = !streamOpen
				loadingListener.onOutputChanged(streamOpen)
			}
		} else {
			engine.stop()
			streamOpen = false
		}
	}

	/** Queues [change] on [streamThread]; a failure there is logged, as the thread serves every pack. */
	private fun onStreamThread(change: () -> Unit) {
		streamThread.execute {
			try {
				synchronized(engineLock) { change() }
			} catch (e: Throwable) {
				Log.err("Audio stream change failed", e)
			}
		}
	}

	/** Waits until every stream change and release asked for so far has run. */
	@VisibleForTesting
	internal fun awaitStreamThread(timeoutSeconds: Long = 10): Boolean {
		val done = CountDownLatch(1)
		streamThread.execute { done.countDown() }
		return done.await(timeoutSeconds, TimeUnit.SECONDS)
	}

	/** Drops chain moves whose originating playback or chain selection is no longer current. */
	fun cancelPendingWormholes() {
		synchronized(wormholeLock) {
			val pending = wormholeJobs.toList()
			wormholeJobs.clear()
			pending.forEach { it.cancel() }
		}
	}

	fun destroy() {
		cancelPendingWormholes()
		chain.removeSelectionObserver(cancelWormholesOnChainSelection)
		loadJob.cancel()
		if (closing) return
		closing = true
		// Queued behind an output still opening; the screen leaves without waiting for it.
		onStreamThread { release() }
	}

	private fun release() {
		if (destroyed) return
		destroyed = true
		try {
			releaseEngine()
		} finally {
			ownership.playScreenReleased()
			// The output a preview left open, when this screen never opened it as its own. A handover for
			// another pack, played while this screen was closing, stays for that pack's screen.
			ownership.releaseUnclaimedNow(engine, packPath())
		}
	}

	private fun packPath(): String? = try {
		unipack.getPathString()
	} catch (_: RuntimeException) {
		null
	}

	private fun releaseEngine() {
		// Collect unique sound IDs to avoid double-unload
		val unloadedIds = mutableSetOf<Int>()
		unipack.soundTable?.let { table ->
			for (i in table)
				for (j in i)
					for (arrayList in j) {
						if (arrayList != null) {
							for (sound in arrayList) {
								if (sound.id >= 0 && unloadedIds.add(sound.id)) {
									try {
										engine.unloadSound(sound.id)
									} catch (e: RuntimeException) {
										Log.err("Sound unload failed", e)
									}
								}
								// The engine reuses freed slots for the next pack's sounds.
								sound.id = Sound.NOT_LOADED
							}
						}
					}
		}
		if (engineStarted) {
			engine.unloadAll()
			engine.stop()
			streamOpen = false
		} else {
			// Without an output the handed sounds were never used: the screen closed first, or it failed to open.
			handover?.sounds?.values?.forEach {
				try {
					engine.unloadSound(it)
				} catch (e: RuntimeException) {
					Log.err("Sound unload failed", e)
				}
			}
		}
	}
}
