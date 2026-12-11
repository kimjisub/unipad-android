package com.kimjisub.launchpad.ui.compose

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the information panel goes, and how much room it keeps for the title and Play. */
class MainBrowseLayoutTest {
	@Test
	fun panelGoesUnderTheListOnlyInSplitWindows() {
		// A phone's half of a split screen and a fold's.
		assertTrue(mainPanelUnderList(411.dp))
		assertTrue(mainPanelUnderList(546.dp))
		assertTrue(mainPanelUnderList(559.dp))
		assertFalse(mainPanelUnderList(560.dp))
		// A 640x360 phone keeps 592dp beside its navigation bar, and the panel beside the list.
		assertFalse(mainPanelUnderList(592.dp))
		assertFalse(mainPanelUnderList(640.dp))
	}

	@Test
	fun panelUnderTheListKeepsRoomForTitleAndPlay() {
		// A tall window gives the panel two fifths of it.
		assertEquals(360f, mainStackedPanelHeight(900.dp).value, 0.01f)
		// A short split window still keeps 200dp, so the title and the 64dp Play button both fit.
		assertEquals(200f, mainStackedPanelHeight(400.dp).value, 0.01f)
		// A very short one gives the panel at most 55% so a list row stays visible above it.
		assertEquals(165f, mainStackedPanelHeight(300.dp).value, 0.01f)
	}

	@Test
	fun factsThatFitStayWholeAndShrinkNoFurtherThanCompact() {
		// Room to spare: the tiles keep their size.
		assertEquals(FactPlacement(64.dp, 12.dp), factPlacement(900.dp, 100.dp, 4, 22.dp, 64.dp, 12.dp))
		assertEquals(FactPlacement(52.dp, 8.dp), factPlacement(400.dp, 80.dp, 2, 0.dp, 52.dp, 8.dp))
		// (360 - 100 - 12 - 8 * 3 - 20) / 4 = 51: the tiles shrink so everything, the path too, fits.
		assertEquals(FactPlacement(51.dp, 12.dp), factPlacement(360.dp, 100.dp, 4, 20.dp, 64.dp, 12.dp))
	}

	@Test
	fun aShortPanelEndsInsideATileNotOnAGap() {
		// With the usual 12dp above them the facts would start 8dp above the edge, too little to see.
		val placement = factPlacement(180.dp, 160.dp, 4, 18.dp, 64.dp, 12.dp)
		val shows = 180.dp - 160.dp - placement.space
		assertTrue("first tile shows ${shows.value}dp", shows >= 16.dp)

		for (header in 0..240 step 7) for (extra in 0..700) for (rows in 1..8) for (tail in listOf(0, 18)) {
			val viewport = (header + extra).dp
			val p = factPlacement(viewport, header.dp, rows, tail.dp, 64.dp, 12.dp)
			val factsTop = header.dp + p.space
			val content = factsTop + p.tile * rows + 8.dp * (rows - 1) + tail.dp
			if (content <= viewport) continue
			val at = "header $header, area $viewport, $rows rows, tail $tail: $p"
			assertTrue(at, p.tile in 44.dp..64.dp && p.space in 0.dp..16.dp)
			if (extra < 16) {
				// Too little under the header for 16dp of a tile: the tiles start right below it, so
				// the edge still cuts the first one instead of an empty band.
				assertEquals(at, 0f, p.space.value, 0f)
				continue
			}
			val cut = (0 until rows).any { row ->
				val top = factsTop + (p.tile + 8.dp) * row
				viewport >= top + 16.dp && viewport <= top + p.tile - 8.dp
			}
			assertTrue("$at ends on no tile", cut)
			// The usual 4-16dp above the tiles is kept whenever it can show 16dp of one.
			if (extra >= 20) assertTrue(at, p.space >= 4.dp)
		}
	}

	@Test
	fun aHeaderAlmostAsTallAsTheAreaLeavesNoEmptyBand() {
		// A 640x360 pack panel's 176dp area under a header 10-11dp shorter than it: the usual 12dp
		// above the tiles would end the area on the empty band under the header.
		for (header in 156..176) {
			val p = factPlacement(176.dp, header.dp, 4, 18.dp, 64.dp, 12.dp)
			val shows = 176.dp - header.dp - p.space
			val at = "header $header: $p"
			if (header <= 160) assertTrue(at, shows >= 16.dp) else assertEquals(at, 0f, p.space.value, 0f)
		}
	}

	@Test
	fun aHeaderTallerThanTheAreaKeepsTheCompactFacts() {
		assertEquals(FactPlacement(44.dp, 12.dp), factPlacement(150.dp, 160.dp, 4, 18.dp, 64.dp, 12.dp))
	}
}
