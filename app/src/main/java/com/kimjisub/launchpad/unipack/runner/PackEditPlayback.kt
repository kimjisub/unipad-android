package com.kimjisub.launchpad.unipack.runner

import com.kimjisub.launchpad.unipack.edit.AutoPlayReading
import com.kimjisub.launchpad.unipack.edit.DraftReading
import com.kimjisub.launchpad.unipack.edit.PadPlace
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import kotlinx.coroutines.delay
import java.io.File

/**
 * Pads over the player's voices, as [SoundRunner] has them: a press restarts its own pad on its own
 * chain, and letting a pad go ends the repeating sound its last press started, whatever chain that was on.
 */
internal class EditPads(private val player: PackEditPlayer) {
	private val held = HashMap<Int, Int>()

	fun press(pad: PadPlace, file: File, loop: Long) {
		val key = (pad.chain shl 16) or place(pad.x, pad.y)
		held.put(place(pad.x, pad.y), key)?.takeIf { it != key }?.let(player::release)
		player.press(key, file, loop)
	}

	fun release(x: Int, y: Int) {
		held.remove(place(x, y))?.let(player::release)
	}

	private fun place(x: Int, y: Int) = (x shl 8) or y
}

/**
 * Plays a draft's auto play from one of its steps, for the pack editor. Song time runs as in
 * [AutoPlayRunner]: an event comes at the sum of the waits above it, but never before the event above it.
 */
internal class PackEditPlayback(
	private val reading: DraftReading,
	private val autoPlay: AutoPlayReading,
	private val player: PackEditPlayer,
	private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
	private var stopped = false // guarded by this

	/** After this nothing more is pressed, whatever the playing thread was about to do; the caller silences the player. */
	fun stop() = synchronized(this) { stopped = true }

	private inline fun unlessStopped(press: () -> Unit) = synchronized(this) { if (!stopped) press() }

	/** Returns when the song ends or its coroutine is cancelled; see [stop]. */
	suspend fun play(fromStep: Int, onStep: (Int) -> Unit) {
		val steps = autoPlay.steps
		val first = steps.getOrNull(fromStep) ?: return
		val files = steps.map { reading.soundAt(it.pad, it.turn)?.file }
		player.prepare(upcoming(files, fromStep))
		val opening = opening(files, fromStep)
		val giveUp = clockMs() + PREPARE_LIMIT_MS
		while (!player.settled(opening) && clockMs() < giveUp) delay(POLL_MS)

		val pads = EditPads(player)
		val start = clockMs()
		var waits = 0L
		var songMs = 0L
		var step = fromStep
		for (index in first.element until autoPlay.elements.size) {
			when (val element = autoPlay.elements[index]) {
				is AutoPlay.Element.Delay -> {
					waits += element.delay
					songMs = maxOf(songMs, waits)
				}
				is AutoPlay.Element.On -> {
					waitUntil(start + songMs)
					onStep(step)
					val pad = PadPlace(element.currChain, element.x, element.y)
					reading.soundAt(pad, element.num)?.let { sound ->
						sound.file?.let { unlessStopped { pads.press(pad, it, sound.mapped.loop) } }
					}
					step++
					if (step % REFILL_STEPS == 0) unlessStopped { player.prepare(upcoming(files, step)) }
				}
				is AutoPlay.Element.Off -> {
					waitUntil(start + songMs)
					unlessStopped { pads.release(element.x, element.y) }
				}
				is AutoPlay.Element.Chain -> {}
			}
		}
		waitUntil(start + songMs + TAIL_MS)
	}

	private suspend fun waitUntil(atMs: Long) {
		while (true) {
			val left = atMs - clockMs()
			if (left <= 0) return
			delay(left)
		}
	}

	private fun upcoming(files: List<File?>, from: Int): List<File> =
		files.asSequence().drop(from).filterNotNull().distinct().take(MAX_UPCOMING).toList()

	/** What the first [OPENING_MS] need. */
	private fun opening(files: List<File?>, from: Int): Set<File> {
		var ms = 0L
		val needed = LinkedHashSet<File>()
		for (i in from until files.size) {
			files[i]?.let(needed::add)
			ms += autoPlay.steps[i].gapMs ?: 0
			if (ms > OPENING_MS) break
		}
		return needed
	}

	companion object {
		private const val OPENING_MS = 1_000L
		private const val PREPARE_LIMIT_MS = 4_000L
		private const val POLL_MS = 10L
		private const val REFILL_STEPS = 8
		private const val MAX_UPCOMING = 300

		/** The last sound is let ring this long before playing counts as over. */
		private const val TAIL_MS = 1_000L
	}
}
