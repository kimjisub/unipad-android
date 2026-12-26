package com.kimjisub.launchpad.ui.compose.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.ceil

/** The editor's parts in every window it must fit, in dp left inside the system bars and cutouts. */
class PackEditLayoutTest {
	private class Window(val name: String, val width: Float, val height: Float, val sideBySide: Boolean)

	private val windows = listOf(
		Window("20:9 phone", 914f, 411f, true),
		Window("20:9 phone, buttons and cutout", 822f, 411f, true),
		Window("18.5:9 phone", 846f, 411f, true),
		Window("18.5:9 phone, buttons", 798f, 411f, true),
		Window("small 18.5:9 phone", 740f, 360f, true),
		Window("small 18.5:9 phone, buttons", 698f, 360f, true),
		Window("16:9 phone", 640f, 360f, true),
		Window("16:9 phone, buttons", 592f, 360f, true),
		Window("16:9 phone, buttons and status bar", 592f, 336f, true),
		Window("16:9 phone, buttons and cutout", 568f, 360f, true),
		Window("16:9 phone, buttons and a deep cutout", 537f, 360f, true),
		Window("16:9 phone, cutout and status bar", 508f, 336f, true),
		Window("4:3 tablet", 1024f, 768f, true),
		Window("4:3 tablet, bars", 1024f, 696f, true),
		Window("4:3 tablet upright", 768f, 1024f, false),
		Window("16:10 tablet", 1280f, 800f, true),
		Window("16:10 tablet, bars", 1280f, 728f, true),
		Window("16:10 tablet upright", 800f, 1280f, false),
		Window("16:10 small tablet upright", 600f, 960f, false),
		Window("fold, 1:1", 700f, 700f, false),
		Window("fold, inner", 841f, 701f, true),
		Window("fold, inner upright", 673f, 841f, false),
		Window("fold, bars", 717f, 640f, true),
		Window("phone upright", 411f, 914f, false),
		Window("small phone upright", 360f, 640f, false),
		Window("half of a 20:9 phone", 434f, 411f, false),
		Window("half of an 18.5:9 phone", 350f, 360f, false),
		Window("half of a 16:9 phone", 300f, 336f, false),
		Window("a third of a phone", 274f, 360f, false),
		Window("half of a tablet", 506f, 696f, false),
		Window("upper half of a tablet", 1024f, 360f, true),
	)
	private val packs = listOf(8 to 8, 8 to 9, 10 to 10, 4 to 8, 8 to 4, 1 to 1, 1 to 16, 16 to 1, 64 to 64)
	private val chainCounts = listOf(1, 2, 6, 8, 16, 24)

	private fun forEveryLayout(check: (String, Window, Int, Int, Int, PackEditLayout) -> Unit) {
		for (window in windows) for ((rows, columns) in packs) for (chains in chainCounts) {
			val layout = PackEditLayout.of(window.width, window.height, rows, columns, chains)
			check("${window.name} ${window.width}x${window.height}, pads ${rows}x$columns, chains $chains: $layout", window, rows, columns, chains, layout)
		}
	}

	private fun overlap(a: EditRect, b: EditRect) =
		a.width > 0 && b.width > 0 && a.x < b.right - TINY && b.x < a.right - TINY && a.y < b.bottom - TINY && b.y < a.bottom - TINY

	private fun inside(a: EditRect, b: EditRect) =
		a.x >= b.x - TINY && a.y >= b.y - TINY && a.right <= b.right + TINY && a.bottom <= b.bottom + TINY

	@Test
	fun nothingOverlapsAndEverythingIsInTheWindow() = forEveryLayout { what, window, _, _, _, layout ->
		val parts = listOf(layout.rail, layout.grid, layout.chains, layout.panel)
		val all = EditRect(0f, 0f, window.width, window.height)
		for (part in parts) assertTrue("$part outside: $what", inside(part, all))
		for (i in parts.indices) for (j in 0 until i) assertFalse("${parts[i]} on ${parts[j]}: $what", overlap(parts[i], parts[j]))
	}

	@Test
	fun wideWindowsPutThePanelBesideAndOthersUnder() = forEveryLayout { what, window, _, _, _, layout ->
		assertEquals(what, window.sideBySide, layout.sideBySide)
		if (layout.sideBySide) assertTrue(what, layout.panel.x >= layout.grid.right) else assertTrue(what, layout.panel.y >= layout.grid.bottom)
	}

	@Test
	fun saveIsAlwaysWhollyInThePanelAndLeavesRoomAbove() = forEveryLayout { what, _, _, _, _, layout ->
		assertTrue(what, inside(layout.save, layout.panel))
		assertTrue(what, layout.save.width >= PackEditLayout.TOUCH && layout.save.height >= PackEditLayout.TOUCH)
		assertTrue("Nothing shows above the bottom row: $what", layout.save.y - layout.panel.y >= 72f)
		// The bottom row's two other buttons stand beside it, on the auto play tab.
		assertTrue(what, layout.save.x - layout.panel.x - layout.panelPadding >= 2 * PackEditLayout.TOUCH)
	}

	@Test
	fun railAndChainButtonsAreLargeEnoughToTouch() = forEveryLayout { what, _, _, _, chains, layout ->
		assertTrue(what, layout.rail.width >= PackEditLayout.TOUCH)
		if (chains > 1) {
			assertEquals(what, layout.chainColumns * PackEditLayout.TOUCH, layout.chains.width, TINY)
			assertTrue("At least two chain buttons show: $what", layout.chains.height >= 2 * PackEditLayout.TOUCH - TINY)
			// Either all of them show, or the column fills the height and scrolls.
			val rows = ceil(chains / layout.chainColumns.toFloat())
			if (rows * PackEditLayout.TOUCH > layout.chains.height + TINY) assertTrue(what, layout.chains.height >= layout.grid.height - TINY)
		} else assertEquals(what, 0f, layout.chains.width)
	}

	@Test
	fun padsAreSquareAndTheGridHasThePacksShape() = forEveryLayout { what, _, rows, columns, _, layout ->
		assertTrue(what, layout.cell >= 1f)
		assertTrue(what, abs(layout.grid.width - layout.cell * columns) < TINY && abs(layout.grid.height - layout.cell * rows) < TINY)
	}

	/** The approved drawing: 846 x 411 dp with a 48 dp button bar, 8 x 8 pads and 6 chains. */
	@Test
	fun theDrawnPhoneKeepsItsProportions() {
		val layout = PackEditLayout.of(798f, 411f, 8, 8, 6)
		assertEquals(49f, layout.cell, 1.5f)
		assertEquals(255f, layout.panel.width, 6f)
		assertEquals(64f, layout.save.width)
		assertEquals(1, layout.chainColumns)
		assertFalse(layout.shortPanel(1.3f))
	}

	@Test
	fun twentyFourChainsAllShowOnATabletAndScrollOnASmallPhone() {
		assertEquals(2, PackEditLayout.of(1280f, 800f, 8, 8, 24).chainColumns)
		assertTrue(PackEditLayout.of(592f, 360f, 8, 8, 24).chains.height >= 336f)
	}

	/** Pads stay large enough to tell apart on the smallest windows. */
	@Test
	fun eightByEightPadsKeepASize() {
		for (window in windows) {
			val cell = PackEditLayout.of(window.width, window.height, 8, 8, 8).cell
			assertTrue("${window.name}: $cell", cell >= if (window.width >= 560f && window.sideBySide) 28f else if (window.sideBySide) 22f else 15f)
		}
	}

	private companion object {
		const val TINY = 0.01f
	}
}
