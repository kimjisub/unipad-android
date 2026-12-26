package com.kimjisub.launchpad.ui.compose.edit

import kotlin.math.ceil
import kotlin.math.floor

/** A rectangle in dp, from the top left of the area inside the system bars and the display cutout. */
data class EditRect(val x: Float, val y: Float, val width: Float, val height: Float) {
	val right: Float get() = x + width
	val bottom: Float get() = y + height
}

/**
 * Where everything of the pack editor goes. [grid] is exactly the pads, each a square of [cell] with its
 * gap; [chains] is empty for a pack with one chain. [save] lies inside [panel], whose bottom row it ends.
 */
data class PackEditLayout(
	val sideBySide: Boolean,
	val rail: EditRect,
	val grid: EditRect,
	val cell: Float,
	val chains: EditRect,
	val chainColumns: Int,
	val panel: EditRect,
	val panelPadding: Float,
	val save: EditRect,
) {
	/** Too low for a list between fixed parts at this text size: everything above the bottom row scrolls together. */
	fun shortPanel(fontScale: Float): Boolean = panel.height < SHORT_PANEL * fontScale

	companion object {
		const val TOUCH = 48f
		private const val EDGE = 10f
		private const val GAP = 8f
		private const val SHORT_PANEL = 300f
		private const val SIDE_BY_SIDE_WIDTH = 500f
		private const val SIDE_BY_SIDE_RATIO = 1f

		/** An extra column of chain buttons may take this share of the pads' size before they scroll instead. */
		private const val CHAIN_COLUMN_COST = 0.88f

		/**
		 * A window at least as wide as tall has the rail, the pads and the panel side by side, where the lists
		 * get the whole height; an upright or very narrow one has the panel under the pads. [rows] is the pack's `buttonX` and [columns] its `buttonY`.
		 */
		fun of(width: Float, height: Float, rows: Int, columns: Int, chains: Int): PackEditLayout {
			val sideBySide = width >= SIDE_BY_SIDE_WIDTH && width >= height * SIDE_BY_SIDE_RATIO
			val rail = EditRect(0f, 0f, if (width < 640f) 56f else 64f, height)
			val edge = minOf(EDGE, height / 20)
			val left = rail.right + 4f
			val panel = if (sideBySide) {
				val panelWidth = (width * 0.32f).coerceIn(if (width < 560f) 184f else 204f, 380f)
				EditRect(width - edge - panelWidth, edge, panelWidth, height - 2 * edge)
			} else {
				// Tall enough for a list over the bottom row, but never more than half of a low window.
				val panelHeight = (height * 0.42f).coerceIn(minOf(216f, height * 0.52f), 460f)
				EditRect(left, height - edge - panelHeight, width - edge - left, panelHeight)
			}
			val areaRight = if (sideBySide) panel.x - GAP else width - edge
			val areaBottom = if (sideBySide) height - edge else panel.y - GAP
			val areaWidth = areaRight - left
			val areaHeight = areaBottom - edge

			val padRows = maxOf(1, rows)
			val padColumns = maxOf(1, columns)
			fun cellWith(chainColumns: Int): Float {
				val chainWidth = if (chainColumns == 0) 0f else GAP + chainColumns * TOUCH
				return minOf((areaWidth - chainWidth) / padColumns, areaHeight / padRows).coerceAtLeast(1f)
			}
			val visibleRows = maxOf(1, floor(areaHeight / TOUCH).toInt())
			val chainColumns = if (chains <= 1) 0 else {
				val wanted = ceil(chains / visibleRows.toFloat()).toInt()
				(wanted downTo 2).firstOrNull { cellWith(it) >= cellWith(1) * CHAIN_COLUMN_COST } ?: 1
			}
			val cell = cellWith(chainColumns)
			val gridWidth = cell * padColumns
			val gridHeight = cell * padRows
			val chainWidth = if (chainColumns == 0) 0f else GAP + chainColumns * TOUCH
			val gridX = left + (areaWidth - gridWidth - chainWidth) / 2
			val grid = EditRect(gridX, edge + (areaHeight - gridHeight) / 2, gridWidth, gridHeight)
			val chainRect = if (chainColumns == 0) EditRect(grid.right, grid.y, 0f, 0f) else {
				val needed = ceil(chains / chainColumns.toFloat()) * TOUCH
				// Beside the pads from their top; a column taller than the pads uses the whole height.
				val chainHeight = minOf(needed, areaHeight)
				val y = if (chainHeight <= gridHeight) grid.y else edge + (areaHeight - chainHeight) / 2
				EditRect(grid.right + GAP, y, chainColumns * TOUCH, chainHeight)
			}
			val padding = if (panel.width < 230f || panel.height < 230f) 12f else 16f
			val saveSize = if (panel.width < 230f || panel.height < 260f) 56f else 64f
			return PackEditLayout(
				sideBySide, rail, grid, cell, chainRect, chainColumns, panel, padding,
				save = EditRect(panel.right - padding - saveSize, panel.bottom - padding - saveSize, saveSize, saveSize),
			)
		}
	}
}
