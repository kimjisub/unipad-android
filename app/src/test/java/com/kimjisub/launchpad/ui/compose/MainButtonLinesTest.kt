package com.kimjisub.launchpad.ui.compose

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pack panel's buttons and Play stay whole and inside the panel, whatever its width. */
class MainButtonLinesTest {
	@Test
	fun bookmarkYoutubeAndEditStandBesidePlayOnTheDrawnPhone() {
		assertEquals(listOf(3), mainButtonLines(227.dp, 3))
		assertEquals(8.dp, mainButtonGap(227.dp, 3, withPlay = true))
	}

	@Test
	fun aWebsiteButtonTakesTheRowBelowOnANarrowPanel() {
		assertEquals(listOf(4, 0), mainButtonLines(227.dp, 4))
		// A 640 x 360 phone's panel.
		assertEquals(listOf(3, 0), mainButtonLines(150.dp, 3))
		assertEquals(listOf(3, 1), mainButtonLines(150.dp, 4))
		assertEquals(listOf(4), mainButtonLines(300.dp, 4))
	}

	@Test
	fun everyLineFitsAndNoButtonIsLost() {
		for (width in 64..420) for (buttons in 0..4) {
			val lines = mainButtonLines(width.dp, buttons)
			assertEquals("$width $buttons", buttons, lines.sum())
			lines.forEachIndexed { index, count ->
				val withPlay = index == lines.lastIndex
				val gap = mainButtonGap(width.dp, count, withPlay)
				val used: Dp = MainTouchSize * count + gap * (count - 1).coerceAtLeast(0) + if (withPlay) MainPlaySize else 0.dp
				assertTrue("$width $buttons $lines", used <= width.dp + 0.01.dp && gap >= 0.dp)
			}
		}
	}
}
