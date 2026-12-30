package com.kimjisub.launchpad.ui.compose.edit

import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.edit.LedCell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pads, the 32 round buttons and the logo in every window the editor must fit. */
class LightCanvasLayoutTest {
	private val windows = listOf(
		914f to 411f, 798f to 411f, 740f to 360f, 640f to 360f, 592f to 336f, 508f to 336f, 1024f to 768f, 1280f to 728f, 1024f to 360f,
		768f to 1024f, 700f to 700f, 411f to 914f, 360f to 640f, 434f to 411f, 300f to 336f, 274f to 360f, 506f to 696f,
	)
	private val packs = listOf(8 to 8, 8 to 9, 10 to 10, 4 to 8, 8 to 4, 1 to 1, 1 to 16, 16 to 1, 64 to 64)

	private fun forEvery(check: (String, EditRect, Int, Int, LightCanvasLayout) -> Unit) {
		for ((width, height) in windows) for ((rows, columns) in packs) {
			val area = PackEditLayout.of(width, height, rows + 2, columns + 2, 1).area
			val layout = LightCanvasLayout.of(area, rows, columns)
			check("${width}x$height, pads ${rows}x$columns: $layout", area, rows, columns, layout)
		}
	}

	private fun parts(layout: LightCanvasLayout) = (0 until 32).map(layout::round) + layout.logo + layout.grid

	private fun overlap(a: EditRect, b: EditRect) = a.x < b.right - TINY && b.x < a.right - TINY && a.y < b.bottom - TINY && b.y < a.bottom - TINY

	@Test
	fun nothingOverlapsAndEverythingIsInItsRoom() = forEvery { what, area, _, _, layout ->
		val parts = parts(layout)
		for (part in parts) assertTrue("$part outside: $what", part.x >= area.x - TINY && part.y >= area.y - TINY && part.right <= area.right + TINY && part.bottom <= area.bottom + TINY)
		for (i in parts.indices) for (j in 0 until i) assertFalse("${parts[i]} on ${parts[j]}: $what", overlap(parts[i], parts[j]))
	}

	@Test
	fun roundButtonsStayLargeEnoughToHit() = forEvery { what, area, _, _, layout ->
		val least = minOf(area.width, area.height) * 0.08f
		for (n in 0 until 32) assertTrue("$n: $what", minOf(layout.round(n).width, layout.round(n).height) >= least - TINY)
	}

	@Test
	fun withEightByEightPadsEveryButtonLinesUpWithAPad() {
		val layout = LightCanvasLayout.of(PackEditLayout.of(640f, 360f, 10, 10, 1).area, 8, 8)
		assertTrue("${layout.cell}", layout.cell >= 34f)
		for (n in 0 until 8) {
			assertEquals(layout.grid.x + n * layout.cell, layout.round(n).x, TINY)
			assertEquals(layout.grid.y + n * layout.cell, layout.round(8 + n).y, TINY)
			assertEquals(layout.grid.x + (7 - n) * layout.cell, layout.round(16 + n).x, TINY)
			assertEquals(layout.grid.y + (7 - n) * layout.cell, layout.round(24 + n).y, TINY)
			assertEquals(layout.cell, layout.round(n).height, TINY)
		}
	}

	@Test
	fun aPointFindsWhatIsDrawnThere() = forEvery { what, _, rows, columns, layout ->
		val pack = PackGrid(1, rows, columns)
		fun at(rect: EditRect) = layout.cellAt(rect.x + rect.width / 2, rect.y + rect.height / 2, pack)
		for (n in 0 until 32) assertEquals(what, LedCell.round(n), at(layout.round(n)))
		assertEquals(what, LedCell.LOGO, at(layout.logo))
		val last = EditRect(layout.grid.right - layout.cell, layout.grid.bottom - layout.cell, layout.cell, layout.cell)
		assertEquals(what, LedCell(rows - 1, columns - 1), at(last))
		assertEquals(what, LedCell(0, 0), layout.cellAt(layout.grid.x, layout.grid.y, pack))
		assertNull(what, layout.cellAt(-1f, -1f, pack))
	}

	@Test
	fun thePaletteKeepsShadesInARowAndColoursLargeEnough() {
		// On a phone as wide as the panel allows, on a tablet as large as the panel's height allows.
		for ((width, columns) in listOf(168f to 8, 218f to 8, 264f to 12, 325f to 12, 373f to 16, 408f to 16)) {
			assertEquals("$width", columns, paletteColumns(width, room = 200f))
			assertEquals("$width", columns, paletteColumns(width, room = null))
			assertEquals("$width", 8, paletteColumns(width, room = 560f))
		}
		assertEquals(12, paletteColumns(396f, room = 300f))
		for (columns in listOf(8, 12, 16)) assertTrue(paletteRows(columns) * columns in 128 until 128 + columns)
	}

	private companion object {
		const val TINY = 0.01f
	}
}
