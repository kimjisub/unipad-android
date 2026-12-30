package com.kimjisub.launchpad.unipack.runner

import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.audio.AudioSafety
import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.unipack.struct.Sound
import java.util.PriorityQueue
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.concurrent.thread

/**
 * Plays the opening of a pack's auto play on the main screen, once. Each instance is one start: after
 * [stop] nothing it was still reading or decoding is heard or kept.
 *
 * Sounds are prepared in the order auto play first uses them, at most [aheadMs] of song time ahead,
 * and those of the first [prebufferMs] before the first press. A sound is released once its last
 * press in the preview has ended, and what is prepared at once stays within [budgetBytes]. A sound
 * that cannot be read is skipped; when the very first one cannot, the preview starts at the next. A
 * sound of the first [prebufferMs] that does not fit beside those before it is skipped too, as nothing
 * is released before the start. A sound given up after [lateLimitMs] is not kept when it is ready later.
 *
 * It ends after [lengthMs], or sooner when auto play has no more presses by then and every sound it
 * started has ended, so a short auto play gives the output and audio focus back as soon as it is over.
 *
 * The output opens and closes on [streamThread] and only while [ownership] lets the preview drive the
 * engine; the caller's thread never waits for it.
 */
class PackPreview(
	private val timeline: PreviewTimeline,
	private val engine: SoundRunner.Engine,
	private val listener: Listener,
	private val ownership: AudioEngineOwnership = AudioEngineOwnership.shared,
	private val streamThread: Executor = AudioStreamThread,
	private val lengthMs: Long = LENGTH_MS,
	private val aheadMs: Long = AHEAD_MS,
	private val prebufferMs: Long = PREBUFFER_MS,
	private val budgetBytes: Long = BUDGET_BYTES,
	private val lateLimitMs: Long = LATE_LIMIT_MS,
) : PackPreviewController.Player {
	interface Listener {
		/** The first sound was handed to the engine. Called on the preview's clock thread. */
		fun onFirstSound() {}

		/** The preview played to its end, or found nothing it could play. Not called after [stop]. */
		fun onFinished()
	}

	/** What was heard, for device measurements: presses due, those that came late or never, and the worst delay. */
	data class Stats(val presses: Int, val late: Int, val missed: Int, val maxLateMs: Long, val firstSoundNs: Long)

	private val lock = ReentrantLock()
	private val changed = lock.newCondition()
	private var stopped = false // guarded by lock
	private var outputReady = false // guarded by lock
	private val loaded = HashMap<String, Int>() // guarded by lock; Sound.UNDECODABLE when it failed
	private val bytes = HashMap<String, Long>() // guarded by lock
	private val lengths = HashMap<String, Long>() // guarded by lock; milliseconds
	private var liveBytes = 0L // guarded by lock
	private val unwanted = HashSet<String>() // guarded by lock; past their last press before they were ready
	private val voices = HashMap<Int, Pair<Int, Long>>() // guarded by lock; pad to stop key and loop
	private var startNs = 0L // guarded by lock; 0 until the first press is due
	private var startMs = 0L // guarded by lock; song time of the first press that plays
	private var firstReadyMs = -1L // guarded by lock; first use of the first sound prepared, before the start
	private var serial = 0
	private val stopSelf: () -> Unit = { stop(null) }

	@Volatile
	var stats = Stats(0, 0, 0, 0, 0)
		private set

	override fun start() {
		serial = ownership.previewStarting(stopSelf)
		val mySerial = serial
		streamThread.execute {
			ownership.whenNoPlayScreen {
				lock.withLock { if (stopped) return@whenNoPlayScreen }
				// The stream thread is shared with the play screen: nothing thrown here may leave it.
				try {
					// Sounds an earlier preview handed to a play screen that never came for them; every play
					// screen takes its handover as it opens, so none is on its way now. Failing to let go of
					// them does not keep this preview from playing.
					ownership.takeHandover()?.sounds?.values?.forEach(engine::unloadSound)
				} catch (e: Throwable) {
					Log.err("Preview could not release an earlier handover", e)
				}
				val opened = try {
					// A preview stopped just before this one left the output open for it.
					(engine.outputToken() != null || engine.start()).also { if (it) ownership.previewOutputOpened() }
				} catch (e: Throwable) {
					Log.err("Preview output failed", e)
					false
				}
				lock.withLock {
					outputReady = opened
					changed.signalAll()
				}
				if (opened) {
					Log.play("Preview output ready (serial $mySerial)")
				} else {
					Log.err("Preview could not open the audio output")
					finish()
				}
			}
		}
		thread(name = "UniPadPreviewLoad", isDaemon = true) { guarded { load() } }
		thread(name = "UniPadPreviewClock", isDaemon = true) { guarded { play() } }
	}

	/**
	 * Silences the preview at once and lets go of what it prepared. With [handOverTo] the prepared
	 * sounds stay loaded for the play screen of that pack, and the output stays open for it.
	 */
	override fun stop(handOverTo: String?) {
		val sounds: Map<String, Int>
		lock.withLock {
			if (stopped) return
			stopped = true
			voices.values.forEach { engine.stopVoice(it.first) }
			voices.clear()
			sounds = loaded.filterValues { it >= 0 }
			loaded.clear()
			changed.signalAll()
		}
		ownership.previewStopped(stopSelf)
		val stale = if (handOverTo != null) ownership.handOver(handOverTo, sounds) else null
		val release = if (handOverTo != null) emptyMap() else sounds
		val mySerial = serial
		streamThread.execute {
			try {
				stale?.sounds?.values?.forEach(engine::unloadSound)
				release.values.forEach(engine::unloadSound)
				// The play screen opens its own output; a newer preview keeps this one rather than reopening.
				if (handOverTo == null && ownership.previewOutputToClose(mySerial)) engine.stop()
			} catch (e: Throwable) {
				Log.err("Preview release failed", e)
			}
		}
	}

	private fun finish() {
		val first = lock.withLock { !stopped }
		if (!first) return
		stop(null)
		listener.onFinished()
	}

	private inline fun guarded(block: () -> Unit) {
		try {
			block()
		} catch (e: Throwable) {
			Log.err("Preview failed", e)
			finish()
		}
	}

	/**
	 * Song time since the first press. Before the start it is where the preview will start: the first
	 * sound prepared, and while none is, any sound may be prepared, as the first ones may be unreadable.
	 */
	private fun songMs(): Long = lock.withLock {
		when {
			startNs != 0L -> startMs + (System.nanoTime() - startNs) / 1_000_000
			firstReadyMs >= 0 -> firstReadyMs
			else -> Long.MAX_VALUE / 2
		}
	}

	/** Waits up to [ms] or until [stop]; returns false once stopped. */
	private fun pause(ms: Long): Boolean = lock.withLock {
		if (!stopped && ms > 0) changed.await(ms, TimeUnit.MILLISECONDS)
		!stopped
	}

	private fun isStopped() = lock.withLock { stopped }

	private fun load() {
		for (use in timeline.files) {
			while (use.firstMs > songMs() + aheadMs) if (!pause(5)) return
			val estimate = estimateBytes(use)
			if (estimate == null) {
				settle(use.path, Sound.UNDECODABLE, 0)
				continue
			}
			// Waits for released sounds to make room. A sound larger than the whole budget is skipped, and so
			// is one the start waits for that does not fit, as nothing is released before the start.
			if (estimate > budgetBytes || !awaitRoom(use, estimate)) {
				if (isStopped()) return
				settle(use.path, Sound.UNDECODABLE, 0)
				continue
			}
			if (lock.withLock { use.path in unwanted }) {
				settle(use.path, Sound.UNDECODABLE, 0)
				continue
			}
			val decoded = try {
				engine.decode(use.file) { isStopped() }
			} catch (_: OboeAudioEngine.DecodeInterruptedException) {
				return
			} catch (e: Exception) {
				Log.err("Preview decode failed: ${use.file.name}", e)
				null
			}
			lock.withLock {
				while (!stopped && !outputReady) changed.await(50, TimeUnit.MILLISECONDS)
				if (stopped) return
				// Given up on while it was decoding: its last press has passed, so it is not kept.
				val id = if (use.path in unwanted) Sound.UNDECODABLE else try {
					decoded?.let(engine::load) ?: Sound.UNDECODABLE
				} catch (_: OutOfMemoryError) {
					Sound.UNDECODABLE
				}
				val size = if (id >= 0 && decoded != null) decoded.numFrames.toLong() * decoded.channels * 2 else 0
				loaded[use.path] = if (id >= 0) id else Sound.UNDECODABLE
				if (id >= 0 && firstReadyMs < 0) firstReadyMs = use.firstMs
				bytes[use.path] = size
				if (id >= 0 && decoded != null) lengths[use.path] = decoded.numFrames * 1000L / decoded.sampleRate.coerceAtLeast(1)
				liveBytes += size
				changed.signalAll()
			}
		}
	}

	/** Waits until [estimate] fits in the budget; false when it cannot before the start, or once stopped. */
	private fun awaitRoom(use: PreviewTimeline.FileUse, estimate: Long): Boolean {
		while (true) {
			val beforeStart = lock.withLock {
				if (liveBytes + estimate <= budgetBytes) return true
				startNs == 0L && (firstReadyMs < 0 || use.firstMs <= firstReadyMs + prebufferMs)
			}
			if (beforeStart || !pause(5)) return false
		}
	}

	private fun settle(path: String, id: Int, size: Long) = lock.withLock {
		loaded[path] = id
		bytes[path] = size
		liveBytes += size
		changed.signalAll()
	}

	private fun estimateBytes(use: PreviewTimeline.FileUse): Long? {
		val facts = (engine.inspect(use.file) as? AudioInspection.Readable)?.facts ?: return null
		val cost = AudioSafety.cost(facts)
		return if (cost.exclusion == null) cost.value * 2 else null
	}

	/** The id of [path] once its result is in, waiting for it while not stopped. Null when stopped. */
	private fun awaitResult(path: String): Int? = lock.withLock {
		while (!stopped) {
			loaded[path]?.let { return it }
			changed.await(50, TimeUnit.MILLISECONDS)
		}
		null
	}

	private fun play() {
		// The first sound that can be prepared starts the preview, with what the next prebufferMs needs.
		var firstMs = -1L
		for (use in timeline.files) {
			val id = awaitResult(use.path) ?: return
			if (id >= 0) {
				firstMs = use.firstMs
				break
			}
		}
		if (firstMs < 0) {
			finish()
			return
		}
		for (use in timeline.files) {
			if (use.firstMs < firstMs || use.firstMs > firstMs + prebufferMs) continue
			awaitResult(use.path) ?: return
		}
		lock.withLock {
			while (!stopped && !outputReady) changed.await(50, TimeUnit.MILLISECONDS)
			if (stopped) return
			startMs = firstMs
			startNs = System.nanoTime()
		}
		val endMs = firstMs + lengthMs
		val lastUse = timeline.files.associate { it.path to it.lastMs }
		val releaseAt = PriorityQueue<Pair<Long, String>>(compareBy { it.first })
		var presses = 0
		var late = 0
		var missed = 0
		var maxLateMs = 0L
		var firstSoundNs = 0L
		// Song time each pad's sound ends, Long.MAX_VALUE for one that loops until its release.
		val soundEnds = HashMap<Int, Long>()
		var pressesPastEnd = false
		for (e in timeline.events) {
			if (e.atMs < firstMs) continue
			if (e.atMs > endMs) {
				pressesPastEnd = true
				break
			}
			val dueNs = lock.withLock { startNs + (e.atMs - startMs) * 1_000_000 }
			while (true) {
				val left = (dueNs - System.nanoTime()) / 1_000_000
				if (left <= 0) break
				if (!pause(minOf(left, 5))) return
			}
			releaseDue(releaseAt)
			if (!e.press) {
				lock.withLock {
					if (stopped) return
					val voice = voices[e.pad]
					if (voice != null && voice.second == -1L) {
						engine.stopVoice(voice.first)
						voices.remove(e.pad)
						soundEnds.remove(e.pad)
					}
				}
				continue
			}
			lock.withLock {
				if (stopped) return
				voices.remove(e.pad)?.let { engine.stopVoice(it.first) }
			}
			soundEnds.remove(e.pad)
			val sound = e.sound ?: continue
			val path = sound.file.absolutePath
			presses++
			var id = lock.withLock { loaded[path] }
			if (id == null) {
				// Not ready in time: it plays as soon as it is, so the delay is what a listener hears. Sounds
				// that have ended keep being released meanwhile, as this one may be waiting for their room.
				late++
				val giveUpNs = System.nanoTime() + lateLimitMs * 1_000_000
				while (id == null) {
					releaseDue(releaseAt)
					id = lock.withLock { if (stopped) return else loaded[path] }
					if (id == null && System.nanoTime() > giveUpNs) {
						missed++
						id = Sound.UNDECODABLE
					} else if (id == null && !pause(5)) return
				}
				maxLateMs = maxOf(maxLateMs, (System.nanoTime() - dueNs) / 1_000_000)
			}
			val soundId = id
			if (soundId >= 0) lock.withLock {
				if (stopped) return
				val key = engine.play(soundId, 1f, 1f, sound.loop.coerceAtLeast(Int.MIN_VALUE.toLong()).toInt())
				voices[e.pad] = key to sound.loop
				val playedMs = startMs + (System.nanoTime() - startNs) / 1_000_000
				val length = lengths[path] ?: 0
				soundEnds[e.pad] = if (sound.loop < 0) Long.MAX_VALUE else playedMs + length * (sound.loop + 1)
				if (firstSoundNs == 0L) {
					firstSoundNs = System.nanoTime()
					listener.onFirstSound()
				}
			}
			// A sound given up on was never heard, so its last press frees it whether or not it loops.
			if (lastUse[path] == e.atMs && (sound.loop == 0L || soundId < 0)) {
				val length = lock.withLock { lengths[path] ?: 0 }
				releaseAt.add(e.atMs + length + RELEASE_AFTER_END_MS to path)
			}
			stats = Stats(presses, late, missed, maxLateMs, firstSoundNs)
		}
		// Auto play shorter than the preview ends with its last sound, not at the preview's length.
		val lastEndMs = soundEnds.values.maxOrNull() ?: 0L
		val untilMs = if (pressesPastEnd || lastEndMs >= endMs - END_MARGIN_MS) endMs else lastEndMs + END_MARGIN_MS
		while (songMs() < untilMs) if (!pause(minOf(50, untilMs - songMs()))) return
		finish()
	}

	/** Releases sounds whose last press in the preview has ended, making room for the next ones. */
	private fun releaseDue(releaseAt: PriorityQueue<Pair<Long, String>>) {
		val now = songMs()
		while (releaseAt.isNotEmpty() && releaseAt.peek()!!.first < now) {
			val path = releaseAt.poll()!!.second
			lock.withLock {
				if (stopped) return
				val id = loaded.remove(path)
				if (id == null) {
					// Still being prepared: it is let go as soon as it is ready instead of being kept.
					unwanted.add(path)
					return@withLock
				}
				// Two pads may press a sound for the last time at once; it counts off the budget only once.
				liveBytes -= bytes.remove(path) ?: 0
				// A sound may still be ringing on another pad; stopping is left to its own release.
				if (id >= 0) engine.unloadSound(id)
				loaded[path] = Sound.UNDECODABLE
				changed.signalAll()
			}
		}
	}

	companion object {
		const val LENGTH_MS = 30_000L
		const val AHEAD_MS = 5_000L
		const val PREBUFFER_MS = 500L
		const val BUDGET_BYTES = 10_000_000L
		private const val RELEASE_AFTER_END_MS = 500L
		private const val LATE_LIMIT_MS = 5_000L
		// Kept after the last sound's end, so what the output still holds is heard before it closes.
		private const val END_MARGIN_MS = 200L
	}
}
