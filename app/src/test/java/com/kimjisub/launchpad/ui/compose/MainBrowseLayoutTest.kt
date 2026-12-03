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
	fun panelStaysNarrowUpToTextOnePointThreeTimes() {
		assertEquals(0.6f, mainPanelWeight(1f), 0f)
		assertEquals(0.6f, mainPanelWeight(1.3f), 0f)
		// Larger text needs the wider panel for dates and sizes.
		assertEquals(0.8f, mainPanelWeight(1.5f), 0f)
		assertEquals(0.8f, mainPanelWeight(2f), 0f)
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
	fun factTilesShareThePanelBetweenCompactAndRoomy() {
		assertEquals(44f, factTileHeight(200.dp, 4).value, 0.01f)
		assertEquals(64f, factTileHeight(900.dp, 4).value, 0.01f)
		// (400 - 96 - 8 * 4) / 4 = 68 -> 64; (360 - 96 - 32) / 4 = 58
		assertEquals(58f, factTileHeight(360.dp, 4).value, 0.01f)
		assertEquals(44f, factTileHeight(360.dp, 0).value, 0.01f)
	}
}
