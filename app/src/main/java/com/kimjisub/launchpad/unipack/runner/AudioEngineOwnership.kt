package com.kimjisub.launchpad.unipack.runner

import com.kimjisub.launchpad.tool.Log
import java.util.concurrent.Executor

/**
 * Decides who drives the process-wide audio engine: a play screen's [SoundRunner] or the main screen's
 * pack preview, never both. The engine's stop, start and unloadAll reach every sound and voice, so a
 * late step of one must never land on the other's.
 *
 * - A play screen wins. Creating its runner stops a running preview at once, and the preview's own
 *   release is queued on the stream thread ahead of the runner's first start.
 * - A preview waits until every play screen has released the engine (a play screen that is closing
 *   releases after the main screen is already back), then opens the output on the stream thread.
 * - A preview stopped by Play can hand the sounds it prepared to the play screen of the same pack
 *   instead of releasing them, and leaves the output open for it.
 * - An output a preview opened stays the preview's until a play screen's runner opens it as its own.
 *   What nobody came for, the output and the handed sounds, is released by [releaseUnclaimed].
 *
 * Only [AudioStreamThread] runs the queued steps, so they happen in the order they were asked for.
 */
class AudioEngineOwnership {

	private val lock = Any()
	private var playScreens = 0 // guarded by lock
	private val waiting = ArrayList<Runnable>() // guarded by lock; run on the stream thread
	private var preview: (() -> Unit)? = null // guarded by lock
	private var handover: Handover? = null // guarded by lock
	private var previewSerial = 0 // guarded by lock
	private var previewOutput = false // guarded by lock; the output is open and a preview opened it

	/** Sounds a stopped preview left loaded for the play screen of [packPath]: file path to engine id. */
	class Handover(val packPath: String, val sounds: Map<String, Int>)

	/** Called on the main thread as a play screen's runner is created, before it touches the engine. */
	fun playScreenOpening() {
		val stopPreview = synchronized(lock) {
			playScreens++
			preview
		}
		stopPreview?.invoke()
	}

	/** Called on the stream thread once that runner has released the engine; runs previews that waited. */
	fun playScreenReleased() {
		val ready = synchronized(lock) {
			playScreens--
			if (playScreens > 0) return
			waiting.toList().also { waiting.clear() }
		}
		ready.forEach { it.run() }
	}

	/** Runs [open] now when no play screen holds the engine, or when the last one releases it. Stream thread. */
	internal fun whenNoPlayScreen(open: Runnable) {
		synchronized(lock) {
			if (playScreens > 0) {
				waiting.add(open)
				return
			}
		}
		open.run()
	}

	/** Registers the running preview's stop; returns its serial. Main thread. */
	internal fun previewStarting(stop: () -> Unit): Int = synchronized(lock) {
		preview = stop
		++previewSerial
	}

	internal fun previewStopped(stop: () -> Unit) {
		synchronized(lock) { if (preview === stop) preview = null }
	}

	/** A preview opened the output, or found it open. Stream thread. */
	internal fun previewOutputOpened() = synchronized(lock) { previewOutput = true }

	/** A play screen's runner opened the output; its own release closes it. Stream thread. */
	internal fun playScreenOutputTaken() = synchronized(lock) { previewOutput = false }

	/**
	 * Whether the preview of [serial], just stopped, closes the output now: a preview opened it, no newer
	 * preview was asked for, and no play screen is opening. When true the output is no longer the preview's.
	 * Stream thread.
	 */
	internal fun previewOutputToClose(serial: Int): Boolean = synchronized(lock) {
		if (!previewOutput || previewSerial != serial || playScreens > 0) return false
		previewOutput = false
		true
	}

	/**
	 * Releases what nobody came for, on [streamThread]: sounds handed to a play screen that never took
	 * them (it was left while loading, or failed to load) and the output a preview left open. Nothing is
	 * touched while a preview runs or a play screen holds the engine.
	 *
	 * A play screen of [forPack] that is closing late lets go only of what was meant for its own pack:
	 * sounds handed over for another pack, chosen and played in the meantime, stay for that play screen
	 * with the output. Without [forPack] whatever was left goes.
	 */
	fun releaseUnclaimed(engine: SoundRunner.Engine, streamThread: Executor = AudioStreamThread, forPack: String? = null) {
		streamThread.execute { releaseUnclaimedNow(engine, forPack) }
	}

	/** [releaseUnclaimed] on the stream thread itself. */
	internal fun releaseUnclaimedNow(engine: SoundRunner.Engine, forPack: String? = null) {
		val (sounds, close) = synchronized(lock) {
			if (playScreens > 0 || preview != null) return
			if (forPack != null && handover.let { it != null && it.packPath != forPack }) return
			val sounds = handover?.sounds?.values.orEmpty()
			handover = null
			val close = previewOutput
			previewOutput = false
			sounds to close
		}
		try {
			sounds.forEach(engine::unloadSound)
			if (close) engine.stop()
		} catch (e: Throwable) {
			Log.err("Releasing what the preview left failed", e)
		}
	}

	/** Keeps [sounds] for the play screen of [packPath]; an older unclaimed handover is returned to be released. */
	internal fun handOver(packPath: String, sounds: Map<String, Int>): Handover? = synchronized(lock) {
		handover.also { handover = Handover(packPath, sounds) }
	}

	/**
	 * The sounds handed over for [packPath], if any. A handover for another pack is returned too, with
	 * [Handover.packPath] telling it apart, so the caller releases it rather than leaving it loaded.
	 */
	internal fun takeHandover(): Handover? = synchronized(lock) { handover.also { handover = null } }

	companion object {
		val shared = AudioEngineOwnership()
	}
}
