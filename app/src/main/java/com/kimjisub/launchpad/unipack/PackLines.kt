package com.kimjisub.launchpad.unipack

import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.Sound

/*
 * How one line of a pack's text tables is read. [UniPackFolder] plays packs by these rules and the
 * pack editor changes lines by them, so an edited line always means what the play screen will do.
 */

/**
 * What separates the tokens of a text table. `\s` in Java regex is ASCII-only, so a line separated by a
 * no-break space (U+00A0) or an ideographic space (U+3000, Korean IME) was one token and dropped,
 * while iOS and web split it. The class lists the Unicode spaces explicitly; U+0085, U+2028 and U+2029
 * are in Android's `\s` but not in the JVM's.
 *
 * For a name or one edited line. Whole files are split by [splitTokens]: on Android every match holds
 * native memory until the garbage collector frees it, and a light show runs to hundreds of thousands of lines.
 */
internal val TOKEN_SPLIT = Regex("[\\s\\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+")

/** Whether [TOKEN_SPLIT] matches [c]. */
internal fun isTokenGap(c: Char): Boolean = when (c) {
	' ', in '\t'..'\r' -> true
	'\u0085', '\u00A0', '\u1680', in '\u2000'..'\u200A', '\u2028', '\u2029', '\u202F', '\u205F', '\u3000' -> true
	else -> false
}

/** `split(TOKEN_SPLIT)` without a regex: a gap at either end leaves an empty token there. */
internal fun String.splitTokens(): List<String> {
	val tokens = ArrayList<String>(6)
	var start = 0
	var i = 0
	while (i < length) {
		if (!isTokenGap(this[i])) {
			i++
			continue
		}
		tokens.add(substring(start, i))
		while (i < length && isTokenGap(this[i])) i++
		start = i
	}
	tokens.add(substring(start))
	return tokens
}

/** trim() plus the UTF-8 BOM, which Windows Notepad puts before the first key. */
internal fun String.trimLine(): String = trim { it.isWhitespace() || it == '\uFEFF' }

/** `[+-]?[0-9]+`; toInt() alone would also take the digits of other scripts. */
private fun isInteger(token: String): Boolean {
	val digits = if (token.startsWith('+') || token.startsWith('-')) 1 else 0
	if (token.length == digits) return false
	for (i in digits until token.length) if (token[i] !in '0'..'9') return false
	return true
}

internal fun packInt(token: String): Int {
	if (!isInteger(token)) throw NumberFormatException("Expected ASCII decimal digits")
	return token.toInt()
}

internal fun packIntOrNull(token: String): Int? = try {
	packInt(token)
} catch (_: NumberFormatException) {
	null
}

/** Input tokens are 32-bit; their 0-based stored value may be one smaller. */
internal fun storedZeroBased(token: String): Long = packInt(token).toLong() - 1L

/** An index used only for validation before a bounded table access. */
internal fun zeroBased(token: String): Int = storedZeroBased(token)
	.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

/** A pack's table size: [rows] is `buttonX`, counted from the top, and [columns] is `buttonY`. */
data class PackGrid(val chains: Int, val rows: Int, val columns: Int) {
	companion object {
		const val MAX_CHAINS = 24
		const val MAX_SIDE = 64
	}
}

/** One keySound line. Indexes, [Sound.loop] and [Sound.wormhole] are the stored, 0-based values. */
internal sealed interface KeySoundLine {
	/** Blank or too short to say anything; not reported. */
	data object Skipped : KeySoundLine
	data object BadFormat : KeySoundLine

	/**
	 * [place] is what is wrong with the pad, null when the pack has it. [wormholeMoved]: the line names a
	 * chain the pack lacks, and [wormhole] is the nearest one it has.
	 */
	data class Mapped(
		val chain: Int,
		val x: Int,
		val y: Int,
		val name: String,
		val loop: Long,
		val wormhole: Int,
		val wormholeMoved: Boolean,
		val place: String?,
	) : KeySoundLine

	companion object {
		fun read(line: String, grid: PackGrid): KeySoundLine {
			val s = line.trimLine()
			if (s.isEmpty()) return Skipped
			val split = s.splitTokens()
			if (split.size <= 2) return Skipped
			return try {
				val c = zeroBased(split[0])
				val x = zeroBased(split[1])
				val y = zeroBased(split[2])
				val name = split[3]
				val loop = if (split.size >= 5) storedZeroBased(split[4]) else 0L
				val written = if (split.size >= 6) zeroBased(split[5]) else Sound.NO_WORMHOLE
				// A chain the pack lacks moves to the nearest chain it has, as on iOS and the web. Kept raw,
				// it became autoPlay's current chain and practice mode lit a button past the round button table.
				val moved = written != Sound.NO_WORMHOLE && written !in 0 until grid.chains
				Mapped(
					c, x, y, name, loop,
					wormhole = if (moved) written.coerceIn(0, grid.chains - 1) else written,
					wormholeMoved = moved,
					place = when {
						c !in 0 until grid.chains -> "chain"
						x !in 0 until grid.rows -> "x"
						y !in 0 until grid.columns -> "y"
						else -> null
					},
				)
			} catch (_: NumberFormatException) {
				BadFormat
			} catch (_: IndexOutOfBoundsException) {
				BadFormat
			}
		}
	}
}

/** One autoPlay line, with 0-based indexes inside the pack's grid. */
internal sealed interface AutoPlayLine {
	data object Blank : AutoPlayLine

	/** Not read; [what] is the part that is incorrect. */
	data class Bad(val what: String) : AutoPlayLine

	/** `on` and `touch`; [release]: the line also lets the pad go. */
	data class Press(val x: Int, val y: Int, val release: Boolean) : AutoPlayLine
	data class Release(val x: Int, val y: Int) : AutoPlayLine
	data class Chain(val chain: Int) : AutoPlayLine
	data class Wait(val ms: Int) : AutoPlayLine

	companion object {
		fun read(line: String, grid: PackGrid): AutoPlayLine {
			val s = line.trimLine()
			if (s.isEmpty()) return Blank
			val split = s.splitTokens()
			return try {
				when (val option = split[0]) {
					"on", "o", "touch", "t", "off", "f" -> {
						val x = zeroBased(split[1])
						val y = zeroBased(split[2])
						when {
							x !in 0 until grid.rows -> Bad("x")
							y !in 0 until grid.columns -> Bad("y")
							option == "off" || option == "f" -> Release(x, y)
							else -> Press(x, y, release = option == "touch" || option == "t")
						}
					}
					"chain", "c" -> zeroBased(split[1]).let { if (it in 0 until grid.chains) Chain(it) else Bad("chain") }
					"delay", "d" -> Wait(packInt(split[1]))
					else -> Bad("format")
				}
			} catch (_: NumberFormatException) {
				Bad("format")
			} catch (_: IndexOutOfBoundsException) {
				Bad("format")
			}
		}
	}
}

/**
 * Turns autoPlay lines into what is played, appended to [elements] as each line is given.
 *
 * A sound's wormhole moves the chain [WORMHOLE_DELAY_MS] of song time after its press, as a hand press
 * does. Presses before that keep the current chain and continue its queues, silent where that chain
 * maps nothing. A wait is split where a switch falls inside it, so the song keeps its length. Song time
 * follows the runner: an event comes at the sum of the waits above it, but never before the event above
 * it (a negative wait only shortens the waits after it).
 *
 * [wormholeOf] answers the wormhole of the sound a press plays: chain, x, y and the press's turn.
 */
internal class AutoPlayTimeline(
	private val elements: MutableList<AutoPlay.Element>,
	grid: PackGrid,
	private val wormholeOf: (Int, Int, Int, Int) -> Int,
) {
	private val turns = Array(grid.rows) { IntArray(grid.columns) }
	private var delaySum = 0L
	private var songTime = 0L
	private val pendingSwitches = ArrayDeque<Pair<Long, Int>>()

	/** The chain the next press lands on. */
	var chain = 0
		private set

	fun add(line: AutoPlayLine) {
		when (line) {
			is AutoPlayLine.Press -> press(line.x, line.y, line.release)
			is AutoPlayLine.Release -> elements.add(AutoPlay.Element.Off(line.x, line.y, chain))
			is AutoPlayLine.Chain -> {
				pendingSwitches.clear()
				applyChain(line.chain, scheduled = false)
			}
			is AutoPlayLine.Wait -> wait(line.ms)
			AutoPlayLine.Blank, is AutoPlayLine.Bad -> {}
		}
	}

	/** Switches still pending at the normal end of the file apply at the final song time. */
	fun finish() {
		while (pendingSwitches.isNotEmpty()) applyChain(pendingSwitches.removeFirst().second, scheduled = true)
	}

	private fun applyChain(c: Int, scheduled: Boolean) {
		elements.add(AutoPlay.Element.Chain(c, scheduled))
		chain = c
		turns.forEach { row -> row.fill(0) }
	}

	private fun wait(delay: Int) {
		val end = delaySum + delay
		// Every pending switch is due after songTime, so a split part is never empty.
		while (delay > 0 && pendingSwitches.isNotEmpty() && pendingSwitches.first().first <= end) {
			val (due, c) = pendingSwitches.removeFirst()
			elements.add(AutoPlay.Element.Delay((due - delaySum).toInt()))
			delaySum = due
			applyChain(c, scheduled = true)
		}
		if (end != delaySum || delay == 0) elements.add(AutoPlay.Element.Delay((end - delaySum).toInt()))
		delaySum = end
		songTime = maxOf(songTime, delaySum)
	}

	// `touch` is `on` + `off` in one line: it releases the pad on the chain it pressed, and its
	// sound's wormhole is scheduled as for `on`.
	private fun press(x: Int, y: Int, release: Boolean) {
		val turn = turns[x][y]++
		elements.add(AutoPlay.Element.On(x, y, chain, turn))
		if (release) elements.add(AutoPlay.Element.Off(x, y, chain))
		val wormhole = wormholeOf(chain, x, y, turn)
		if (wormhole != Sound.NO_WORMHOLE) pendingSwitches.addLast(songTime + WORMHOLE_DELAY_MS to wormhole)
	}

	private companion object {
		const val WORMHOLE_DELAY_MS = 100L
	}
}
