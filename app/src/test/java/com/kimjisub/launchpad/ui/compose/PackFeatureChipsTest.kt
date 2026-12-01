package com.kimjisub.launchpad.ui.compose

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class PackFeatureChipsTest {
	@Test
	fun shortNamesKeepTheirOneLineWidth() {
		assertEquals(57.dp, packFeatureColumnWidth(natural = 56.dp, allowed = 70.dp, rowWidth = 600.dp))
	}

	@Test
	fun aLongNameWrapsAtTheWidestAllowedWord() {
		// "Automatische Wiedergabe" on one line is wider than "Automatische" alone.
		assertEquals(91.dp, packFeatureColumnWidth(natural = 150.dp, allowed = 90.dp, rowWidth = 600.dp))
	}

	@Test
	fun theColumnNeverTakesMoreThanTwoFifthsOfTheRow() {
		assertEquals(81.dp, packFeatureColumnWidth(natural = 150.dp, allowed = 120.dp, rowWidth = 200.dp))
	}
}
