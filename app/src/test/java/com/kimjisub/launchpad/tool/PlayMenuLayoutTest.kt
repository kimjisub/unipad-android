package com.kimjisub.launchpad.tool

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.kimjisub.launchpad.tool.PlayMenuLayout.Cell
import com.kimjisub.launchpad.tool.PlayMenuLayout.Form
import com.kimjisub.launchpad.tool.PlayMenuLayout.Menu
import com.kimjisub.launchpad.tool.PlayMenuLayout.Needs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The open play menu's place at each window size, in dp (one pixel is one dp here). */
class PlayMenuLayoutTest {

	private data class Screen(val name: String, val width: Int, val height: Int, val insets: IntRect = IntRect.Zero) {
		override fun toString() = name
	}

	/** Left, top, right and bottom of [IntRect] are the bars and cutouts on that side. */
	private val cutouts = IntRect(40, 0, 40, 0)
	private val cutoutAndButtons = IntRect(40, 0, 48, 0)

	private val screens = listOf(
		Screen("846x411", 846, 411), Screen("740x360", 740, 360), Screen("640x360", 640, 360),
		Screen("1280x800", 1280, 800), Screen("1024x768", 1024, 768), Screen("768x1024", 768, 1024),
		Screen("800x1280", 800, 1280), Screen("700x700", 700, 700), Screen("600x480 split", 600, 480),
		Screen("411x846", 411, 846),
	) + listOf(846 to 411, 740 to 360, 640 to 360).flatMap { (w, h) ->
		listOf(
			Screen("${w}x$h cutouts", w, h, cutouts),
			Screen("${w}x$h cutout+buttons", w, h, cutoutAndButtons),
			Screen("${w}x$h buttons left", w, h, IntRect(42, 0, 0, 0)),
		)
	} + listOf(
		Screen("1280x800 bars", 1280, 800, IntRect(0, 24, 0, 48)), Screen("411x846 bars", 411, 846, IntRect(0, 40, 0, 48)),
	)

	/** Korean and English names at the default font size, and long Russian names at the largest one (1.3). */
	private enum class Names(val rowWidth: Int, val rowHeight: Int, val cells: List<Cell>) {
		KOREAN(132, 48, listOf(Cell(56, 60), Cell(52, 72))),
		ENGLISH(132, 48, listOf(Cell(78, 60), Cell(52, 72))),
		RUSSIAN_LARGE(186, 57, listOf(Cell(120, 64), Cell(72, 80), Cell(66, 96))),
	}

	private fun needs(names: Names = Names.KOREAN, rows: Int = 5, problems: List<Int> = listOf(0, 0), switches: Int = 8) = Needs(
		bar = 48, titleWidth = 96, buttons = 2, problems = problems, rows = rows, rowWidth = names.rowWidth, rowHeight = names.rowHeight,
		switches = switches, cells = names.cells, margin = 8, gap = 4, maxListWidth = maxOf(240, names.rowWidth),
		maxCellWidth = maxOf(76, names.cells.first().width), comfortableHeight = 400, maxSwitchGap = 10,
	)

	/** The pads and visible chains as the play screen lays them out with the menu closed. */
	private fun stage(screen: Screen, proLight: Boolean): IntRect {
		val width = screen.width - 16
		val height = screen.height - screen.insets.top - screen.insets.bottom - 16
		val sides = PlayLayout.chainSides(proLight, chains = 6)
		val margin = PlayLayout.sideMargin(screen.insets.left, screen.insets.right, menuStrip = 56)
		val size = PlayLayout.buttonSize(PlayLayout.Area(width, height, margin), 8, 8, square = true, sides = sides)
		val column = IntSize(size.chain, 8 * size.chain)
		val row = IntSize(8 * size.chain, size.chain)
		val at = PlayLayout.place(width, height, IntSize(8 * size.x, 8 * size.y), row, column, row, column)
		return listOfNotNull(
			IntRect(at.pads, IntSize(8 * size.x, 8 * size.y)),
			IntRect(at.right, column).takeIf { sides.right }, IntRect(at.left, column).takeIf { sides.left },
			IntRect(at.top, row).takeIf { sides.top }, IntRect(at.bottom, row).takeIf { sides.bottom },
		).reduce { a, b -> IntRect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom)) }
			.translate(IntOffset(8, screen.insets.top + 8))
	}

	private fun choose(screen: Screen, needs: Needs = needs(), proLight: Boolean = false): Menu =
		PlayMenuLayout.choose(IntSize(screen.width, screen.height), screen.insets, stage(screen, proLight), needs)

	private fun screen(name: String) = screens.single { it.name == name }

	private fun IntRect.contains(other: IntRect) = left <= other.left && top <= other.top && right >= other.right && bottom >= other.bottom

	/**
	 * A 640x360 phone that loses width on both sides, in the language with the longest names at the largest
	 * font size: what is between the bars scrolls a little. Close and quit stay whole.
	 */
	private fun smallestWithLargestText(screen: Screen, names: Names) =
		names == Names.RUSSIAN_LARGE && screen.width == 640 && screen.insets.left > 0 && screen.insets.right > 0

	private fun lines(count: Int, columns: Int) = (count + columns - 1) / columns

	/** Nothing is cut, covered or under a bar, and every target is at least 48 dp each way. */
	private fun assertUsable(what: String, screen: Screen, needs: Needs, menu: Menu) {
		val safe = IntRect(screen.insets.left, screen.insets.top, screen.width - screen.insets.right, screen.height - screen.insets.bottom)
		assertTrue("$what: list ${menu.list} leaves $safe", safe.contains(menu.list))
		assertTrue("$what: switches ${menu.switches} leave $safe", safe.contains(menu.switches))
		assertTrue("$what: list ${menu.list} and switches ${menu.switches} overlap", !menu.list.overlaps(menu.switches))
		menu.stage?.let {
			assertTrue("$what: pads $it leave $safe", safe.contains(it))
			assertTrue("$what: the menu covers the pads $it", !it.overlaps(menu.list) && !it.overlaps(menu.switches))
		}
		// The bars are cut from the parts' ends first, so they are whole as long as the parts hold them.
		val stacked = menu.form.stacked
		val listBars = if (stacked) needs.bar else 2 * needs.bar
		val switchBars = if (stacked) needs.bar else PlayMenuLayout.buttonsHeight(needs, menu.switches.width)
		assertTrue("$what: title, close or quit is cut", menu.list.height >= listBars && menu.switches.height >= switchBars)
		assertTrue("$what: close and the title do not fit", menu.list.width >= (if (stacked) needs.titleWidth + needs.buttons * needs.bar else needs.titleWidth))
		assertTrue("$what: close does not fit", menu.switches.width >= needs.bar)
		assertTrue("$what: a mode is narrower than its name", menu.list.width / menu.rowColumns >= needs.rowWidth)
		val cellWidth = menu.switches.width / menu.switchColumns
		val cell = needs.cells.firstOrNull { it.width <= cellWidth }
		assertNotNull("$what: a switch is narrower ($cellWidth) than its name", cell)
		assertTrue("$what: a target is under 48 dp", needs.rowHeight >= 48 && cellWidth >= 48 && cell!!.height >= 48)
		if (menu.fits) {
			val rows = needs.problems[menu.rowColumns - 1] + lines(needs.rows, menu.rowColumns) * needs.rowHeight
			assertTrue("$what: modes are cut", menu.list.height - listBars >= rows)
			val switches = lines(needs.switches, menu.switchColumns) * (cell!!.height + menu.switchGap)
			assertTrue("$what: switches are cut", menu.switches.height - switchBars >= switches)
		}
	}

	@Test
	fun everySizeShowsTheWholeMenuClearOfThePads() {
		for (names in Names.entries) for (proLight in listOf(false, true)) for (screen in screens) {
			val needs = needs(names)
			val menu = choose(screen, needs, proLight)
			val closed = stage(screen, proLight)
			val scale = menu.stage?.let { "%.2f".format(it.width / closed.width.toFloat()) } ?: "covered"
			val moved = if (menu.stage == closed) "" else " (moved)"
			val what = "$screen $names${if (proLight) " pro" else ""}"
			println("$what: ${menu.form}, modes in ${menu.rowColumns}, switches in ${menu.switchColumns}, pads $scale$moved")
			assertUsable(what, screen, needs, menu)
			if (!smallestWithLargestText(screen, names)) assertTrue("$what has to scroll", menu.fits)
		}
	}

	@Test
	fun problemsAndShortListsFitAsWell() {
		// Failed sounds; those and lines not read; a lost output; it and failed sounds; all three.
		val problemHeights = listOf(listOf(48, 48), listOf(96, 96), listOf(88, 48), listOf(136, 96), listOf(184, 144))
		for (names in Names.entries) for (rows in 1..5) for (problems in problemHeights) for (proLight in listOf(false, true)) for (screen in screens) {
			val needs = needs(names, rows, problems)
			val menu = choose(screen, needs, proLight)
			val what = "$screen $names pro=$proLight rows=$rows problems=$problems"
			assertUsable(what, screen, needs, menu)
			// On a phone's side all three at once scroll between the title and quit, as do two with the largest text.
			val most = if (names == Names.RUSSIAN_LARGE) 48 else 96
			if (!smallestWithLargestText(screen, names) && (screen.height > 411 || problems[1] <= most)) assertTrue("$what has to scroll", menu.fits)
		}
	}

	@Test
	fun approvedPhone_leavesThePadsAloneWithTwoColumnsOfSwitches() {
		val phone = screen("740x360 buttons left")
		val menu = choose(phone)
		assertEquals(Form.SIDES, menu.form)
		assertEquals("The pads must not move", stage(phone, proLight = false), menu.stage)
		assertEquals(1 to 2, menu.rowColumns to menu.switchColumns)
		assertTrue("The list is left of the pads", menu.list.right < menu.stage!!.left)
		assertTrue("The switches are right of them", menu.switches.left > menu.stage.right)
	}

	@Test
	fun aTabletShortOfWidthPutsTheSwitchesInOneColumn() {
		val tablet = screen("1024x768")
		val menu = choose(tablet)
		assertEquals(Form.SIDES, menu.form)
		assertEquals(1, menu.switchColumns)
		assertEquals("The pads must not move", stage(tablet, proLight = false), menu.stage)
	}

	@Test
	fun tallWindowsPutTheMenuAboveAndBelow() {
		for (name in listOf("768x1024", "800x1280", "411x846")) {
			val menu = choose(screen(name))
			assertEquals(name, Form.STACKED, menu.form)
			assertTrue("$name: the list is above the pads", menu.list.bottom < menu.stage!!.top)
			assertTrue("$name: the switches are below them", menu.switches.top > menu.stage.bottom)
		}
	}

	@Test
	fun aWindowTooSmallForBothCoversThePadsAndKeepsCloseAndQuit() {
		for ((w, h) in listOf(320 to 360, 360 to 320, 480 to 320, 280 to 653, 240 to 240)) {
			val tiny = Screen("${w}x$h", w, h)
			val menu = choose(tiny)
			val needs = needs()
			val safe = IntRect(0, 0, w, h)
			if (menu.stage == null) {
				assertTrue("$tiny: ${menu.form}", menu.form == Form.FULL_SIDES || menu.form == Form.FULL_STACKED)
				assertTrue("$tiny: parts leave the window", safe.contains(menu.list) && safe.contains(menu.switches))
				assertTrue("$tiny: parts overlap", !menu.list.overlaps(menu.switches))
				val stacked = menu.form.stacked
				assertTrue("$tiny: a bar is cut", menu.list.height >= needs.bar * (if (stacked) 1 else 2) && menu.switches.height >= needs.bar)
			} else assertUsable(tiny.name, tiny, needs, menu)
		}
		assertNull("A 360 dp square has no room for pads beside the menu", choose(Screen("360x320", 360, 320)).stage)
	}

	/** A notice of several lines, 128 dp high, over a window where the menu covers the pads. */
	@Test
	fun aNoticeOverASmallWindowLeavesEveryBarWholeAboveIt() {
		for ((w, h) in listOf(320 to 360, 360 to 320, 480 to 320, 280 to 653)) {
			val needs = needs()
			val menu = choose(Screen("${w}x$h", w, h))
			if (menu.stage != null) continue
			val notice = IntRect(0, h - 128, w, h)
			val clear = PlayMenuLayout.clearOf(notice, menu, needs)
			val what = "${w}x$h ${menu.form}: $clear"
			assertTrue("$what is under the notice", clear.list.bottom <= notice.top && clear.switches.bottom <= notice.top)
			assertTrue("$what: parts overlap", !clear.list.overlaps(clear.switches))
			val stacked = menu.form.stacked
			assertTrue("$what: a bar is cut", clear.list.height >= needs.bar * (if (stacked) 1 else 2) &&
				clear.switches.height >= if (stacked) needs.bar else PlayMenuLayout.buttonsHeight(needs, clear.switches.width))
		}
	}

	@Test
	fun aNoticeOverThePadsLeavesTheMenuWhereItIs() {
		val phone = screen("740x360")
		val menu = choose(phone)
		val pads = menu.stage!!
		assertEquals(menu, PlayMenuLayout.clearOf(IntRect(pads.left, pads.bottom - 56, pads.right, pads.bottom), menu, needs()))
	}

	/** Under a problem, a very low window still shows a mode and that more follow. */
	@Test
	fun aVeryLowWindowStillShowsTheModesUnderAProblem() {
		val needs = needs(problems = listOf(48, 48))
		val menu = PlayMenuLayout.choose(IntSize(320, 240), IntRect(0, 0, 0, 16), IntRect(80, 4, 260, 220), needs)
		val bars = if (menu.form.stacked) 1 else 2
		assertTrue("$menu", menu.list.height - bars * needs.bar >= 48 + needs.rowHeight)
	}

	@Test
	fun thePadsAreNeverDrawnSmallerThanTheLimitOrOutOfShape() {
		for (names in Names.entries) for (proLight in listOf(false, true)) for (screen in screens) {
			val from = stage(screen, proLight)
			val to = choose(screen, needs(names), proLight).stage ?: continue
			val scale = to.width / from.width.toFloat()
			assertTrue("$screen: $scale", scale <= 1f && scale > PlayMenuLayout.MIN_STAGE_SCALE - 0.01f)
			assertEquals("$screen is out of shape", scale, to.height / from.height.toFloat(), 0.01f)
		}
	}
}
