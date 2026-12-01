package com.kimjisub.launchpad.ui.compose

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainLayoutTest {
	@Test
	fun wideScreenKeepsTheSidePanelAndOneLineTitles() {
		val layout = MainLayout.of(914.dp, 1f)
		assertFalse(layout.onePanel)
		assertEquals(208.dp, layout.sidebarWidth)
		assertEquals(1, layout.titleMaxLines)
		assertFalse(layout.compactSort)
		assertEquals(78.dp, layout.playWidth)
	}

	@Test
	fun smallScreenNarrowsThePanelAndLetsTitlesWrap() {
		val layout = MainLayout.of(640.dp, 1f)
		assertFalse(layout.onePanel)
		assertEquals(164.dp, layout.sidebarWidth)
		assertEquals(2, layout.titleMaxLines)
		assertTrue(layout.compactSort)
	}

	@Test
	fun largestTextMovesThePanelActionsUnderTheList() {
		for (width in listOf(914.dp, 640.dp)) {
			val layout = MainLayout.of(width, 2f)
			assertTrue("$width", layout.onePanel)
			assertEquals(104.dp, layout.playWidth)
			assertEquals(2, layout.titleMaxLines)
		}
	}

	@Test
	fun aPhoneHeldUprightHasNoRoomForTheSidePanel() {
		assertTrue(MainLayout.of(411.dp, 1f).onePanel)
	}

	@Test
	fun slightlyLargerTextKeepsTwoPanelsWhereTheListStillFits() {
		assertFalse(MainLayout.of(914.dp, 1.3f).onePanel)
		assertTrue(MainLayout.of(640.dp, 1.3f).onePanel)
	}
}
