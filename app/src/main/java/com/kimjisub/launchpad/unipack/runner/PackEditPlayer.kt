package com.kimjisub.launchpad.unipack.runner

import androidx.annotation.MainThread
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.audio.AudioSafety
import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.tool.Log
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * Plays single sounds for the pack editor, whose sounds come and go while it is open. It holds the audio
 * engine as a play screen does (see [AudioEngineOwnership]): a preview stops when this is made, and
 * waits until [release] has given the engine back.
 *
 * Sounds are prepared one at a time in the order [prepare] last asked for, within [budgetBytes]; a
 * pressed sound goes first and plays as soon as it is ready, unless that takes longer than
 * [LATE_LIMIT_MS]. When room is needed the sounds furthest down the list make way.
 *
 * As in [SoundRunner], the output opens and closes on [streamThread] only, and nothing is decoded while
 * the screen is hidden.
 */
class PackEditPlayer(
	private val engine: SoundRunner.Engine = SoundRunner.OboeEngine,
	private val streamThread: Executor = AudioStreamThread,
	private val ownership: AudioEngineOwnership = AudioEngineOwnership.shared,
	private val budgetBytes: Long = BUDGET_BYTES,
	private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
	/** A sound turned out not to be playable. Called on the loading thread. */
	private val onUnplayable: (File) -> Unit = {},
) {
	private class Loaded(val id: Int, val bytes: Long)
	private class Press(val file: File, val loop: Int, val atMs: Long)

	// The engine's start, stop, loads and unloads run under engineLock, which the main thread never
	// takes: opening an output can take seconds. State the main thread needs is under lock.
	private val engineLock = Any()
	private var output = false // guarded by engineLock
	private var released = false // guarded by engineLock

	private val lock = ReentrantLock()
	private val changed = lock.newCondition()
	private var closing = false // guarded by lock
	private var visible = false // guarded by lock
	private var ready = false // guarded by lock; the engine has been started, so sounds can be loaded
	private var wanted: List<File> = emptyList() // guarded by lock
	private val loaded = HashMap<File, Loaded>() // guarded by lock
	private val unplayable = HashSet<File>() // guarded by lock
	/** Files of the current list that did not fit beside the more needed ones; tried again with a new list. */
	private val tooBig = HashSet<File>() // guarded by lock
	private var tooBigFor: List<File>? = null // guarded by lock
	private val waiting = LinkedHashMap<Int, Press>() // guarded by lock; presses whose sound is not ready, by key
	private val voices = HashMap<Int, Pair<Int, Int>>() // guarded by lock; key to stop key and loop

	private val handover: AudioEngineOwnership.Handover?

	init {
		ownership.playScreenOpening()
		handover = ownership.takeHandover()
		thread(name = "UniPadEditLoad", isDaemon = true) { load() }
	}

	/** The screen is shown: opens the output. */
	@MainThread
	fun resume() = show(true)

	/** The screen is hidden: silent at once, and the output is closed. */
	@MainThread
	fun pause() {
		stopAll()
		show(false)
	}

	private fun show(shown: Boolean) {
		lock.withLock {
			if (closing || visible == shown) return
			visible = shown
			changed.signalAll()
		}
		onStreamThread { applyOutput() }
	}

	/** Replaces the list of sounds to have ready, the most needed first. */
	fun prepare(files: List<File>) = lock.withLock {
		wanted = files
		changed.signalAll()
	}

	/** Whether nothing more can be done for [files]: each is ready, does not play, or found no room. */
	fun settled(files: Collection<File>): Boolean = lock.withLock { files.all { it in loaded || it in unplayable || it in tooBig } }

	/** Presses [key] (a pad or a row): stops what it plays and plays [file] with keySound's stored [loop]. */
	fun press(key: Int, file: File, loop: Long) = lock.withLock {
		voices.remove(key)?.let { engine.stopVoice(it.first) }
		waiting.remove(key)
		if (closing || file in unplayable) return@withLock
		val press = Press(file, loop.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(), clockMs())
		val sound = loaded[file]
		if (sound != null && ready) play(key, press, sound) else {
			waiting[key] = press
			changed.signalAll()
		}
	}

	/** Lets [key] go: a sound that repeats while held stops, others play on. */
	fun release(key: Int) = lock.withLock {
		if (waiting[key]?.loop == LOOP_WHILE_HELD) waiting.remove(key)
		if (voices[key]?.second == LOOP_WHILE_HELD) voices.remove(key)?.let { engine.stopVoice(it.first) }
	}

	fun stopAll() = lock.withLock {
		waiting.clear()
		voices.clear()
		if (ready) engine.stopAllVoices()
	}

	/** Gives everything back; the player cannot be used again. */
	fun release() {
		lock.withLock {
			if (closing) return
			closing = true
			waiting.clear()
			voices.clear()
			changed.signalAll()
		}
		onStreamThread { releaseEngine() }
	}

	private fun play(key: Int, press: Press, sound: Loaded) {
		val stopKey = engine.play(sound.id, 1f, 1f, press.loop)
		if (stopKey != 0) voices[key] = stopKey to press.loop
	}

	private fun applyOutput() {
		if (released) return
		val shown = lock.withLock { visible && !closing }
		if (shown == output) return
		if (!shown) {
			engine.stop()
			output = false
			return
		}
		output = engine.start()
		if (!output) {
			Log.err("The editor could not open the audio output")
			return
		}
		ownership.playScreenOutputTaken()
		lock.withLock {
			if (!ready) handover?.sounds?.values?.forEach(engine::unloadSound)
			ready = true
			changed.signalAll()
		}
	}

	private fun releaseEngine() {
		if (released) return
		released = true
		try {
			val started = lock.withLock {
				loaded.values.forEach { engine.unloadSound(it.id) }
				loaded.clear()
				ready
			}
			if (started) engine.unloadAll() else handover?.sounds?.values?.forEach(engine::unloadSound)
			if (output) engine.stop()
			output = false
		} finally {
			ownership.playScreenReleased()
			ownership.releaseUnclaimedNow(engine)
		}
	}

	private fun onStreamThread(change: () -> Unit) = streamThread.execute {
		try {
			synchronized(engineLock) { change() }
		} catch (e: Throwable) {
			Log.err("Editor audio output change failed", e)
		}
	}

	// Loading

	private fun load() {
		while (true) {
			val file = next() ?: return
			try {
				prepareFile(file)
			} catch (_: OboeAudioEngine.DecodeInterruptedException) {
				// Hidden or closing; the file is looked at again when the screen is back.
			} catch (e: Throwable) {
				Log.err("Editor sound failed: ${file.name}", e)
				reject(file)
			}
		}
	}

	/** The next file to prepare, waiting for one; null once closed. */
	private fun next(): File? = lock.withLock {
		while (!closing) {
			dropLatePresses()
			if (visible && ready) {
				val pressed = waiting.values.mapTo(HashSet()) { it.file }
				order().firstOrNull { it !in loaded && it !in unplayable && (it !in tooBig || it in pressed) }?.let { return it }
			}
			changed.await(IDLE_WAIT_MS, TimeUnit.MILLISECONDS)
		}
		null
	}

	/** What is needed, in order: pressed sounds, then the list. */
	private fun order(): List<File> {
		if (tooBigFor !== wanted) {
			tooBigFor = wanted
			tooBig.clear()
		}
		return waiting.values.map { it.file } + wanted
	}

	private fun dropLatePresses() {
		val now = clockMs()
		waiting.values.removeAll { now - it.atMs > LATE_LIMIT_MS }
	}

	private fun prepareFile(file: File) {
		val facts = (engine.inspect(file) as? AudioInspection.Readable)?.facts ?: return reject(file)
		val cost = AudioSafety.cost(facts)
		if (cost.exclusion != null) return reject(file)
		if (!makeRoom(file, cost.value * 2)) return
		val decoded = engine.decode(file) { lock.withLock { !visible || closing } } ?: return reject(file)
		synchronized(engineLock) {
			if (released) return
			val id = engine.load(decoded)
			if (id < 0) return reject(file)
			lock.withLock {
				val sound = Loaded(id, decoded.numFrames.toLong() * decoded.channels * 2)
				loaded[file] = sound
				dropLatePresses()
				for ((key, press) in waiting.filterValues { it.file == file }) {
					waiting.remove(key)
					play(key, press, sound)
				}
				changed.signalAll()
			}
		}
	}

	/** Unloads less needed sounds until [bytes] fit; false when they do not fit beside the more needed ones. */
	private fun makeRoom(file: File, bytes: Long): Boolean {
		val leaving = lock.withLock {
			val order = order()
			val mine = order.indexOf(file)
			var room = budgetBytes - loaded.values.sumOf { it.bytes }
			val leaving = ArrayList<File>()
			val lessNeeded = loaded.keys
				.map { it to order.indexOf(it).let { place -> if (place < 0) Int.MAX_VALUE else place } }
				.filter { it.second > mine }
				.sortedByDescending { it.second }
			for ((other) in lessNeeded) {
				if (room >= bytes) break
				room += loaded.getValue(other).bytes
				leaving.add(other)
			}
			if (room < bytes) {
				// A pressed sound plays even when it alone is over the budget; the limit of one file still holds.
				if (waiting.values.none { it.file == file }) {
					tooBig.add(file)
					return false
				}
			}
			leaving.map { loaded.remove(it)!! }
		}
		synchronized(engineLock) { if (!released) leaving.forEach { engine.unloadSound(it.id) } }
		return true
	}

	private fun reject(file: File) {
		lock.withLock {
			unplayable.add(file)
			waiting.values.removeAll { it.file == file }
			changed.signalAll()
		}
		onUnplayable(file)
	}

	companion object {
		/** keySound's stored loop for "until the pad is let go". */
		const val LOOP_WHILE_HELD = -1
		const val LATE_LIMIT_MS = 2_000L
		const val BUDGET_BYTES = 96_000_000L
		private const val IDLE_WAIT_MS = 500L
	}
}
