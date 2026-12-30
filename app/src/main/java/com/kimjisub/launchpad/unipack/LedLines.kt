package com.kimjisub.launchpad.unipack

import com.kimjisub.launchpad.manager.LaunchpadColor.ARGB
import com.kimjisub.launchpad.midi.driver.DriverRef
import com.kimjisub.launchpad.unipack.struct.LedAnimation.LedEvent

/*
 * How a keyLED file's name and one of its lines are read. As with PackLines.kt, [UniPackFolder] plays
 * packs by these rules and the pack editor changes files by them.
 */

/** The name of one file in the keyLED folder: `chain x y [loop] [anything]`. Indexes are 0-based. */
internal sealed interface LedFileName {
	/** Fewer than three tokens: not a light, and not reported. */
	data object Skipped : LedFileName

	/** Not a number where one belongs. */
	data object BadFormat : LedFileName

	/** [problem] is the part the pack has no place for, null when it has. A [loop] of 0 repeats until the pad is let go. */
	data class Light(val chain: Int, val x: Int, val y: Int, val loop: Int, val problem: String?) : LedFileName

	companion object {
		fun read(name: String, grid: PackGrid): LedFileName {
			val split = name.trim().splitTokens()
			if (split.size <= 2) return Skipped
			return try {
				val c = zeroBased(split[0])
				val x = zeroBased(split[1])
				val y = zeroBased(split[2])
				val loop = if (split.size >= 4) packInt(split[3]) else 1
				Light(
					c, x, y, loop,
					problem = when {
						c !in 0 until grid.chains -> "chain"
						x !in 0 until grid.rows -> "x"
						y !in 0 until grid.columns -> "y"
						loop < 0 -> "loop"
						else -> null
					},
				)
			} catch (_: NumberFormatException) {
				BadFormat
			}
		}
	}
}

/** One line of a keyLED file. */
internal sealed interface LedLine {
	/** Blank, or a round button that does not exist; not reported. */
	data object Skipped : LedLine
	data object BadFormat : LedLine
	class Event(val event: LedEvent) : LedLine

	companion object {
		/** A round button's x; its y is the button's 0-based number, or [DriverRef.LOGO_FUNCTION_KEY] for the logo. */
		const val ROUND_X = -1

		private const val LOGO_TOKEN = "l"

		fun read(line: String): LedLine {
			val s = line.trimLine()
			if (s.isEmpty()) return Skipped
			val split = s.trim().splitTokens()
			return try {
				when (split[0]) {
					"on", "o" -> on(split)
					"off", "f" -> off(split)
					"delay", "d" -> Event(LedEvent.Delay(packInt(split[1])))
					"chain", "c" -> Event(LedEvent.Chain(storedZeroBased(split[1])))
					else -> BadFormat
				}
			} catch (_: NumberFormatException) {
				BadFormat
			} catch (_: IndexOutOfBoundsException) {
				BadFormat
			}
		}

		private fun on(split: List<String>): LedLine {
			val xToken = split[1]
			val x: Long
			val y: Long
			val colorTokens: List<String>
			if (isRound(xToken)) {
				// Round/chain LED: o * {y} ... or o mc {y} ...
				if (split.size !in 4..5) return BadFormat
				x = ROUND_X.toLong()
				y = (roundLedIndex(split[2]) ?: return Skipped).toLong()
				colorTokens = split.drop(3)
			} else if (xToken == LOGO_TOKEN) {
				x = ROUND_X.toLong()
				y = DriverRef.LOGO_FUNCTION_KEY.toLong()
				colorTokens = logoColorTokens(split)
			} else {
				x = storedZeroBased(xToken)
				y = storedZeroBased(split[2])
				colorTokens = split.drop(3)
			}
			return when (colorTokens.size) {
				1 -> Event(LedEvent.On(x, y, rgbColor(colorTokens[0])))
				2 -> {
					val velocity = packInt(colorTokens[1])
					Event(LedEvent.On(x, y, if (isAuto(colorTokens[0])) ARGB[velocity].toInt() else rgbColor(colorTokens[0]), velocity))
				}
				else -> BadFormat
			}
		}

		private fun off(split: List<String>): LedLine {
			val xToken = split[1]
			return when {
				isRound(xToken) -> Event(LedEvent.Off(ROUND_X, roundLedIndex(split[2]) ?: return Skipped))
				xToken == LOGO_TOKEN -> Event(LedEvent.Off(ROUND_X, DriverRef.LOGO_FUNCTION_KEY))
				else -> Event(LedEvent.Off(storedZeroBased(xToken), storedZeroBased(split[2])))
			}
		}

		private fun isRound(token: String) = token == "*" || token == "mc"
		private fun isAuto(token: String) = token == "auto" || token == "a"

		private fun rgbColor(token: String): Int {
			if (token.length !in 1..6 || !token.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) throw NumberFormatException("Expected one to six ASCII hex digits")
			return token.toInt(16) + -0x1000000
		}

		/**
		 * `mc 1`..`mc 32` as a round LED index. Anything else is dropped without a warning, as the drivers
		 * dropped it before; index 32 would otherwise light the logo.
		 */
		private fun roundLedIndex(token: String): Int? =
			zeroBased(token).takeIf { it in 0 until DriverRef.ROUND_BUTTON_COUNT }

		/**
		 * The colour tokens of a logo line, read as iOS reads them: `o l color`, `o l auto velocity`, and the
		 * forms with a placeholder where other lines have y, `o l _ color` and `o l _ color|auto velocity`.
		 */
		private fun logoColorTokens(split: List<String>): List<String> = when (split.size) {
			3 -> listOf(split[2])
			4 -> if (isAuto(split[2])) listOf(split[2], split[3]) else listOf(split[3])
			5 -> listOf(split[3], split[4])
			else -> emptyList()
		}
	}
}
