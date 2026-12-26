package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.unipack.AutoPlayLine
import com.kimjisub.launchpad.unipack.AutoPlayTimeline
import com.kimjisub.launchpad.unipack.PackGrid

/**
 * Writes what a hand plays as auto play. Times are any millisecond clock that does not go back; the
 * recording starts at the first press.
 *
 * A chain moved by a sound is not written, as reading the file moves it again. The hand may still press
 * a moment before the screen has followed such a move, so each press is checked against the chain the
 * file would be on there, and gets a chain line only where the two differ.
 */
class AutoPlayRecorder(private val grid: PackGrid, private val wormholeOf: (PadPlace, Int) -> Int) {
	private val lines = ArrayList<String>()
	private val timeline = AutoPlayTimeline(ArrayList(), grid) { c, x, y, turn -> wormholeOf(PadPlace(c, x, y), turn) }
	private var lastMs = 0L

	var presses = 0
		private set

	/** [held]: the release is recorded too, as the sound plays for as long as the pad is held. */
	fun press(atMs: Long, pad: PadPlace, held: Boolean) {
		if (presses == 0) {
			lastMs = atMs
			write(AutoPlayLine.Chain(pad.chain))
		} else {
			waitUntil(atMs)
			if (timeline.chain != pad.chain) write(AutoPlayLine.Chain(pad.chain))
		}
		presses++
		write(AutoPlayLine.Press(pad.x, pad.y, release = !held))
	}

	fun release(atMs: Long, x: Int, y: Int) {
		if (presses == 0) return
		waitUntil(atMs)
		write(AutoPlayLine.Release(x, y))
	}

	/** The person chose [chain]; a chain chosen before the first press is only where the song starts. */
	fun chain(atMs: Long, chain: Int) {
		if (presses == 0) return
		waitUntil(atMs)
		write(AutoPlayLine.Chain(chain))
	}

	/** The recording, or null when nothing was pressed. */
	fun finish(): AutoPlayDocument? =
		if (presses == 0) null else AutoPlayDocument.of(lines.joinToString("\n", postfix = "\n"), grid)

	private fun waitUntil(atMs: Long) {
		val wait = (atMs - lastMs).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
		if (wait == 0) return
		lastMs += wait
		write(AutoPlayLine.Wait(wait))
	}

	private fun write(line: AutoPlayLine) {
		lines.add(when (line) {
			is AutoPlayLine.Press -> "${if (line.release) "t" else "o"} ${line.x + 1} ${line.y + 1}"
			is AutoPlayLine.Release -> "f ${line.x + 1} ${line.y + 1}"
			is AutoPlayLine.Chain -> "c ${line.chain + 1}"
			is AutoPlayLine.Wait -> "d ${line.ms}"
			AutoPlayLine.Blank, is AutoPlayLine.Bad -> return
		})
		timeline.add(line)
	}
}
