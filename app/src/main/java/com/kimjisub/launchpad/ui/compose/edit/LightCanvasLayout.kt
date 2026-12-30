package com.kimjisub.launchpad.ui.compose.edit

/**
 * The pads with a Launchpad's round buttons around them, eight to a side, and its logo in the top right
 * corner, in the room [PackEditLayout] has for pads. With 8 x 8 pads every button lines up with a pad.
 */
data class LightCanvasLayout(val grid: EditRect, val cell: Float, private val sides: EditRect, private val band: Float) {
	val logo: EditRect get() = EditRect(sides.right, sides.y - band, band, band)

	/** Button [number], 0-based and clockwise from the left end of the top row, as keyLED counts them. */
	fun round(number: Int): EditRect {
		val at = number % PER_SIDE
		val across = sides.width / PER_SIDE
		val down = sides.height / PER_SIDE
		return when (number / PER_SIDE) {
			0 -> EditRect(sides.x + at * across, sides.y - band, across, band)
			1 -> EditRect(sides.right, sides.y + at * down, band, down)
			2 -> EditRect(sides.right - (at + 1) * across, sides.bottom, across, band)
			else -> EditRect(sides.x - band, sides.bottom - (at + 1) * down, band, down)
		}
	}

	companion object {
		private const val PER_SIDE = 8

		fun of(area: EditRect, rows: Int, columns: Int): LightCanvasLayout {
			val padRows = maxOf(1, rows)
			val padColumns = maxOf(1, columns)
			val short = minOf(area.width, area.height)
			// As wide as a pad, but still to be hit beside very many pads and no wider than needed beside few.
			val band = minOf(area.width / (padColumns + 2), area.height / (padRows + 2)).coerceIn(short * 0.08f, short * 0.12f)
			val cell = minOf((area.width - 2 * band) / padColumns, (area.height - 2 * band) / padRows)
			val width = cell * padColumns
			val height = cell * padRows
			val sideWidth = maxOf(width, minOf(area.width - 2 * band, PER_SIDE * band))
			val sideHeight = maxOf(height, minOf(area.height - 2 * band, PER_SIDE * band))
			val sides = EditRect(area.x + (area.width - sideWidth) / 2, area.y + (area.height - sideHeight) / 2, sideWidth, sideHeight)
			val grid = EditRect(sides.x + (sideWidth - width) / 2, sides.y + (sideHeight - height) / 2, width, height)
			return LightCanvasLayout(grid, cell, sides, band)
		}
	}
}

/**
 * How the palette's 128 colours stand in [width]: shades of one colour come in fours and stay in one row.
 * With [room] for its height the colours are as large as fit without scrolling; null scrolls anyway.
 */
internal fun paletteColumns(width: Float, room: Float?): Int {
	val possible = listOf(8, 12, 16).filter { it == 8 || width / it >= PALETTE_CELL }
	return possible.firstOrNull { room != null && paletteRows(it) * PALETTE_ROOMY <= room } ?: possible.last()
}

internal fun paletteRows(columns: Int): Int = (128 + columns - 1) / columns

private const val PALETTE_CELL = 22f
private const val PALETTE_ROOMY = 26f
