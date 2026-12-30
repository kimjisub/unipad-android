package com.kimjisub.launchpad.tool

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Where the open play menu goes, in pixels of the play screen's window. The menu has two parts: the
 * list (pack title, problems, play modes) and the round switches. They take the free space on both
 * sides of the pads, or above and below them in a tall window. Where that space is too small the pads
 * are drawn smaller while the menu is open, and where they would get too small to follow, the menu
 * takes the whole window. The close and quit controls are in fixed bars of the two parts, never in
 * what scrolls.
 */
object PlayMenuLayout {

	enum class Form {
		/** The list left of the pads with quit at its bottom, the switches right of them under close. */
		SIDES,
		/** The list above the pads with close in its title bar, the switches below them over quit. */
		STACKED,
		/** As [SIDES], with nothing of the pads between the parts. */
		FULL_SIDES,
		/** As [STACKED], with nothing of the pads between the parts. */
		FULL_STACKED;

		val stacked: Boolean get() = this == STACKED || this == FULL_STACKED
	}

	/** The size one round switch with its name needs. Names wrapped onto more lines make narrower, taller cells. */
	data class Cell(val width: Int, val height: Int)

	/**
	 * What the menu's content needs, measured with the texts and font size in use.
	 *
	 * @param bar height of the title, close and quit bars, and the side of one of their buttons
	 * @param titleWidth the least width of the title beside the buttons
	 * @param buttons buttons in the close bar: close, and the trace options where the pack has them
	 * @param problems height of the problem rows between the title and the modes, with the modes in one
	 * column of [rowWidth] and in two
	 * @param cells from the widest (names on one line) to the narrowest
	 */
	data class Needs(
		val bar: Int,
		val titleWidth: Int,
		val buttons: Int,
		val problems: List<Int>,
		val rows: Int,
		val rowWidth: Int,
		val rowHeight: Int,
		val switches: Int,
		val cells: List<Cell>,
		/** Between the menu and the window's safe edges. */
		val margin: Int,
		/** Between the menu and the pads. */
		val gap: Int,
		val maxListWidth: Int,
		val maxCellWidth: Int,
		/** Beside the pads of a tall window the parts are at least this high where they can be. */
		val comfortableHeight: Int,
		val maxSwitchGap: Int,
	)

	/**
	 * [stage] is where the pads and their visible chains are drawn while the menu is open, null where the
	 * menu covers them. [fits] is false where a part has to scroll between its bars.
	 */
	data class Menu(
		val form: Form,
		val list: IntRect,
		val switches: IntRect,
		val stage: IntRect?,
		val rowColumns: Int,
		val switchColumns: Int,
		/** Every line of switches is this high, whether its names wrap or not. */
		val switchHeight: Int,
		val switchGap: Int,
		val fits: Boolean,
	)

	/** The pads are never drawn smaller than this for the menu; below it the menu takes the window. */
	const val MIN_STAGE_SCALE = 0.6f

	private const val MAX_ROW_COLUMNS = 2
	private const val MAX_SIDE_SWITCH_COLUMNS = 4

	// Preferences between forms that keep the pads about the same size: the pads left untouched, then
	// one column of modes, names on one line, two columns of switches beside the pads or four below.
	private const val UNTOUCHED_BONUS = 0.05f
	private const val ROW_COLUMN_COST = 0.06f
	private const val WRAP_COST = 0.02f
	private const val SWITCH_COLUMN_COST = 0.03f

	/**
	 * @param insets the cutout and system bars on each side of [window]
	 * @param stage the pads with their visible chains, as laid out with the menu closed
	 */
	fun choose(window: IntSize, insets: IntRect, stage: IntRect, needs: Needs): Menu {
		val safe = IntRect(
			insets.left + needs.margin, insets.top + needs.margin,
			max(insets.left + needs.margin, window.width - insets.right - needs.margin),
			max(insets.top + needs.margin, window.height - insets.bottom - needs.margin),
		)
		val beside = mutableListOf<Pair<Menu, Float>>()
		for (rowColumns in 1..MAX_ROW_COLUMNS) needs.cells.forEachIndexed { wrap, cell ->
			val cost = (rowColumns - 1) * ROW_COLUMN_COST + wrap * WRAP_COST
			for (columns in 1..MAX_SIDE_SWITCH_COLUMNS) {
				sides(safe, stage, needs, rowColumns, cell, columns)?.let { (menu, scale) ->
					beside += menu to scale - cost - abs(columns - 2) * SWITCH_COLUMN_COST
				}
			}
			for (columns in 1..needs.switches) {
				stacked(safe, stage, needs, rowColumns, cell, columns)?.let { (menu, scale) ->
					beside += menu to scale - cost - abs(columns - 4) * SWITCH_COLUMN_COST
				}
			}
		}
		return beside.maxByOrNull { it.second }?.first ?: full(safe, needs)
	}

	/**
	 * [menu] while a notice lies at [notice], over the window's bottom: the parts under it end above it.
	 * Stacked parts with nothing of the pads between them both give way, in proportion to what they
	 * scroll, so the lower one keeps its bar whole too.
	 */
	fun clearOf(notice: IntRect, menu: Menu, needs: Needs): Menu {
		val end = notice.top - needs.gap
		fun IntRect.above() = if (notice.overlaps(this)) copy(bottom = end.coerceIn(top, bottom)) else this
		if (menu.form != Form.FULL_STACKED || !notice.overlaps(menu.switches)) {
			return menu.copy(list = menu.list.above(), switches = menu.switches.above())
		}
		val listRows = menu.list.height - needs.bar
		val scrolled = (listRows + menu.switches.height - needs.bar).coerceAtLeast(1)
		val room = (end - menu.list.top - 2 * needs.bar - needs.gap).coerceAtLeast(0)
		val list = menu.list.copy(bottom = menu.list.top + needs.bar + (room.toLong() * listRows / scrolled).toInt())
		val top = list.bottom + needs.gap
		return menu.copy(list = list, switches = menu.switches.copy(top = top, bottom = max(top, end)))
	}

	private fun rowsOf(count: Int, columns: Int) = (count + columns - 1) / columns

	private fun rowsHeight(needs: Needs, columns: Int) = needs.problems[columns - 1] + rowsOf(needs.rows, columns) * needs.rowHeight

	/** Buttons that do not fit side by side over the switches are put one under the other. */
	fun buttonsHeight(needs: Needs, width: Int) = if (width >= needs.buttons * needs.bar) needs.bar else needs.buttons * needs.bar

	private fun sideListHeight(needs: Needs, rowColumns: Int) = 2 * needs.bar + rowsHeight(needs, rowColumns)

	private fun switchGap(needs: Needs, spare: Int, rows: Int) = (spare / rows).coerceIn(0, needs.maxSwitchGap)

	/** Moves [stage] into [room], smaller if it must be and otherwise as near to its place as it can be. */
	private fun fitStage(stage: IntRect, room: IntRect): Pair<IntRect, Float>? {
		if (room.width <= 0 || room.height <= 0 || stage.width <= 0 || stage.height <= 0) return null
		val scale = minOf(1f, room.width / stage.width.toFloat(), room.height / stage.height.toFloat())
		if (scale < MIN_STAGE_SCALE) return null
		val size = IntSize((stage.width * scale).toInt(), (stage.height * scale).toInt())
		val at = IntOffset(
			(stage.center.x - size.width / 2).coerceIn(room.left, room.right - size.width),
			(stage.center.y - size.height / 2).coerceIn(room.top, room.bottom - size.height),
		)
		return IntRect(at, size) to scale
	}

	private fun sides(safe: IntRect, stage: IntRect, needs: Needs, rowColumns: Int, cell: Cell, columns: Int): Pair<Menu, Float>? {
		val listWidth = rowColumns * needs.rowWidth
		val switchWidth = max(columns * cell.width, needs.bar)
		val switchRows = rowsOf(needs.switches, columns)
		val switchHeight = buttonsHeight(needs, switchWidth) + switchRows * cell.height
		val needed = max(sideListHeight(needs, rowColumns), switchHeight)
		if (needed > safe.height) return null
		val untouched = stage.left - needs.gap - safe.left >= listWidth && safe.right - stage.right - needs.gap >= switchWidth
		val (target, scale) = if (untouched) stage to 1f + UNTOUCHED_BONUS else fitStage(
			stage, IntRect(safe.left + listWidth + needs.gap, safe.top, safe.right - switchWidth - needs.gap, safe.bottom),
		) ?: return null
		val height = max(needed, needs.comfortableHeight).coerceAtMost(safe.height)
		val top = (target.center.y - height / 2).coerceIn(safe.top, safe.bottom - height)
		val listRight = target.left - needs.gap
		val switchLeft = target.right + needs.gap
		return Menu(
			Form.SIDES,
			list = IntRect(max(safe.left, listRight - max(listWidth, needs.maxListWidth)), top, listRight, top + height),
			switches = IntRect(switchLeft, top, min(safe.right, switchLeft + max(switchWidth, columns * needs.maxCellWidth)), top + height),
			stage = target,
			rowColumns = rowColumns,
			switchColumns = columns, switchHeight = cell.height,
			switchGap = switchGap(needs, height - switchHeight, switchRows),
			fits = true,
		) to scale
	}

	private fun stacked(safe: IntRect, stage: IntRect, needs: Needs, rowColumns: Int, cell: Cell, columns: Int): Pair<Menu, Float>? {
		val needed = maxOf(rowColumns * needs.rowWidth, columns * cell.width, needs.titleWidth + needs.buttons * needs.bar)
		if (needed > safe.width) return null
		val listHeight = needs.bar + rowsHeight(needs, rowColumns)
		val switchRows = rowsOf(needs.switches, columns)
		val switchHeight = switchRows * cell.height + needs.bar
		val untouched = stage.top - needs.gap - safe.top >= listHeight && safe.bottom - stage.bottom - needs.gap >= switchHeight
		val (target, scale) = if (untouched) stage to 1f + UNTOUCHED_BONUS else fitStage(
			stage, IntRect(safe.left, safe.top + listHeight + needs.gap, safe.right, safe.bottom - switchHeight - needs.gap),
		) ?: return null
		val width = max(needed, 2 * needs.maxListWidth).coerceAtMost(safe.width)
		val left = (target.center.x - width / 2).coerceIn(safe.left, safe.right - width)
		val gap = switchGap(needs, safe.bottom - target.bottom - needs.gap - switchHeight, switchRows)
		return Menu(
			Form.STACKED,
			list = IntRect(left, target.top - needs.gap - listHeight, left + width, target.top - needs.gap),
			switches = IntRect(left, target.bottom + needs.gap, left + width, target.bottom + needs.gap + switchHeight + switchRows * gap),
			stage = target,
			rowColumns = rowColumns,
			switchColumns = columns, switchHeight = cell.height,
			switchGap = gap,
			fits = true,
		) to scale
	}

	/** The whole window: the arrangement that leaves the least to scroll. */
	private fun full(safe: IntRect, needs: Needs): Menu {
		class Option(val menu: Menu, val hidden: Int, val cost: Float) {
			/** What shows of the modes under the problems, up to a line and the start of the next, which tells that the list scrolls. */
			val modesShown: Int = (menu.list.height - (if (menu.form.stacked) 1 else 2) * needs.bar - needs.problems[menu.rowColumns - 1])
				.coerceAtMost(needs.rowHeight + needs.rowHeight / 4)
		}
		val options = mutableListOf<Option>()
		for (rowColumns in 1..MAX_ROW_COLUMNS) needs.cells.forEachIndexed { wrap, cell ->
			val cost = (rowColumns - 1) * ROW_COLUMN_COST + wrap * WRAP_COST
			for (columns in 1..needs.switches) {
				val switchWidth = max(columns * cell.width, needs.bar)
				val rows = rowsOf(needs.switches, columns)
				if (rowColumns * needs.rowWidth + needs.gap + switchWidth <= safe.width) {
					val listWidth = min(safe.width - needs.gap - switchWidth, max(rowColumns * needs.rowWidth, needs.maxListWidth))
					val switchRoom = min(safe.width - needs.gap - listWidth, max(switchWidth, columns * needs.maxCellWidth))
					val listHeight = sideListHeight(needs, rowColumns)
					val switchHeight = buttonsHeight(needs, switchRoom) + rows * cell.height
					val height = max(max(listHeight, switchHeight), needs.comfortableHeight).coerceAtMost(safe.height)
					val left = safe.left + (safe.width - listWidth - needs.gap - switchRoom) / 2
					val top = safe.top + (safe.height - height) / 2
					val hidden = max(0, listHeight - height) + max(0, switchHeight - height)
					options += Option(Menu(
						Form.FULL_SIDES,
						list = IntRect(left, top, left + listWidth, top + height),
						switches = IntRect(left + listWidth + needs.gap, top, left + listWidth + needs.gap + switchRoom, top + height),
						stage = null, rowColumns = rowColumns, switchColumns = columns, switchHeight = cell.height,
						switchGap = switchGap(needs, height - switchHeight, rows), fits = hidden == 0,
					), hidden, cost + abs(columns - 2) * SWITCH_COLUMN_COST)
				}
				if (maxOf(rowColumns * needs.rowWidth, switchWidth, needs.titleWidth + needs.buttons * needs.bar) <= safe.width) {
					options += Option(fullStacked(safe, needs, rowColumns, cell, columns), hidden = max(
						0, 2 * needs.bar + rowsHeight(needs, rowColumns) + rows * cell.height + needs.gap - safe.height,
					), cost + abs(columns - 4) * SWITCH_COLUMN_COST)
				}
			}
		}
		return options.minWithOrNull(compareByDescending<Option> { it.modesShown }.thenBy { it.hidden }.thenBy { it.cost })?.menu
			// Narrower than the menu's own rows: one column of each, cut to the window's width.
			?: fullStacked(safe, needs, 1, needs.cells.last(), (safe.width / needs.cells.last().width).coerceAtLeast(1))
	}

	private fun fullStacked(safe: IntRect, needs: Needs, rowColumns: Int, cell: Cell, columns: Int): Menu {
		val rows = rowsOf(needs.switches, columns)
		val listHeight = needs.bar + rowsHeight(needs, rowColumns)
		val switchHeight = rows * cell.height + needs.bar
		val spare = safe.height - listHeight - switchHeight - needs.gap
		val width = maxOf(2 * needs.maxListWidth, columns * cell.width, rowColumns * needs.rowWidth).coerceAtMost(safe.width)
		val left = safe.left + (safe.width - width) / 2
		// What is missing is taken from what scrolls, in proportion, so each part keeps its bar whole.
		val scrolled = (rowsHeight(needs, rowColumns) + rows * cell.height).coerceAtLeast(1)
		val room = (safe.height - 2 * needs.bar - needs.gap).coerceAtLeast(0)
		val listEnd = if (spare >= 0) listHeight else needs.bar + (room.toLong() * rowsHeight(needs, rowColumns) / scrolled).toInt()
		val gap = switchGap(needs, max(0, spare), rows)
		val switchTop = safe.top + listEnd + needs.gap
		return Menu(
			Form.FULL_STACKED,
			list = IntRect(left, safe.top, left + width, safe.top + listEnd),
			switches = IntRect(left, switchTop, left + width, if (spare >= 0) switchTop + switchHeight + rows * gap else safe.bottom),
			stage = null, rowColumns = rowColumns, switchColumns = columns, switchHeight = cell.height, switchGap = gap, fits = spare >= 0,
		)
	}
}
