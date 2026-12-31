package com.kimjisub.launchpad.ui.compose

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the first-play guide's bubble goes: whole on the screen, beside its target and never over it. */
class GuidePlacementTest {
	private val phone = IntRect(8, 8, 906, 403)
	private val grid = IntRect(260, 8, 655, 403)

	/** Text of 200 by 20 that wraps, with nothing narrower than 60 possible. */
	private fun size(width: Int): IntSize? = when {
		width < 60 -> null
		width >= 200 -> IntSize(200, 48)
		else -> IntSize(width, maxOf(48, 20 * ((200 + width - 1) / width)))
	}

	private fun place(area: IntRect, target: IntRect, keepClear: IntRect? = null) =
		placeGuideBubble(area, target, keepClear, gap = 14, maxWidth = 320, tailReach = 20, sizeIn = ::size)

	@Test fun aPadInTheFirstColumnGetsItsBubbleInTheFreeSpaceBesideThePads() {
		val place = place(phone, grid.gridCell(3, 0, 8, 8), keepClear = grid)!!
		assertEquals(GuideSide.LEFT, place.side)
		assertFalse(place.bounds.overlaps(grid))
	}

	@Test fun aRoundButtonInTheLowerRightCornerGetsItOnTheLeft() {
		assertEquals(GuideSide.LEFT, place(phone, IntRect(830, 330, 894, 394))!!.side)
	}

	@Test fun aListGetsItOnTheRight() {
		assertEquals(GuideSide.RIGHT, place(phone, IntRect(60, 0, 560, 411))!!.side)
	}

	@Test fun aWideTargetInANarrowWindowGetsItAboveOrBelow() {
		val upright = IntRect(8, 8, 403, 906)
		assertEquals(GuideSide.BELOW, place(upright, IntRect(0, 0, 411, 500))!!.side)
		assertEquals(GuideSide.ABOVE, place(upright, IntRect(0, 500, 411, 914))!!.side)
	}

	/** A menu row in an upright window: a word a line in the sliver beside it, or three lines under it. */
	@Test fun aSliverBesideTheTargetIsLeftForRoomBelowIt() {
		val area = IntRect(8, 8, 403, 906)
		val row = IntRect(155, 210, 387, 262)
		fun words(width: Int) = if (width < 60) null else IntSize(minOf(width, 320), 21 * ((800 + width - 1) / width))
		fun place(keepClear: IntRect?) = placeGuideBubble(area, row, keepClear, gap = 14, maxWidth = 320, tailReach = 20, sizeIn = ::words)!!
		assertEquals(GuideSide.BELOW, place(keepClear = null).side)
		assertEquals("Clear of the pads comes first", GuideSide.LEFT, place(keepClear = IntRect(147, 8, 403, 906)).side)
	}

	@Test fun everyPadKeepsItsBubbleOnTheScreenAndClearOfItself() {
		for ((area, pads) in listOf(phone to grid, IntRect(8, 8, 632, 352) to IntRect(148, 8, 492, 352), IntRect(8, 8, 403, 906) to IntRect(8, 260, 403, 655))) {
			for (row in 0 until 8) for (column in 0 until 8) {
				val pad = pads.gridCell(row, column, 8, 8)
				val place = place(area, pad, keepClear = pads)
				assertNotNull("$area: no place for the pad at $row, $column", place)
				val bounds = place!!.bounds
				assertFalse("$area: the bubble $bounds covers its pad $pad", bounds.overlaps(pad))
				assertTrue("$area: the bubble $bounds is cut off", bounds == bounds.intersect(area))
			}
		}
	}

	@Test fun theStoreTabsBubbleStandsBesideItAndBelowTheActionsUnderTheList() {
		val tab = IntRect(8, 68, 56, 116)
		val actions = IntRect(72, 12, 560, 71)
		val place = place(phone, tab, keepClear = actions)!!
		assertEquals(GuideSide.RIGHT, place.side)
		assertFalse("${place.bounds} covers the actions", place.bounds.overlaps(actions))
		assertTrue("the tail misses the tab", place.bounds.top + 20 <= tab.bottom)
	}

	@Test fun aTargetThatFillsTheScreenHasNoSide() {
		assertNull(place(phone, IntRect(0, 0, 914, 411)))
	}

	@Test fun cellsCoverTheGridWithoutGaps() {
		val odd = IntRect(3, 5, 398, 400)
		assertEquals(odd.topLeft, odd.gridCell(0, 0, 8, 8).topLeft)
		assertEquals(odd.bottomRight, odd.gridCell(7, 7, 8, 8).bottomRight)
		assertEquals(odd.gridCell(2, 3, 8, 8).right, odd.gridCell(2, 4, 8, 8).left)
	}
}
