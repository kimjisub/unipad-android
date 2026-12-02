package com.kimjisub.launchpad.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FontScaleCapTest {
	@Test
	fun capIsTheLargestAndroid13Step() {
		assertEquals(1.3f, MAX_FONT_SCALE, 0f)
	}

	@Test
	fun settingsUpToTheCapAreFollowed() {
		for (scale in listOf(0.85f, 1f, 1.15f, 1.29f, 1.3f)) {
			assertEquals("setting $scale", scale, cappedFontScale(scale), 0f)
			assertFalse("setting $scale", fontScaleAboveCap(scale))
		}
	}

	@Test
	fun settingsAboveTheCapDrawAtTheCap() {
		for (scale in listOf(1.31f, 1.5f, 1.8f, 2f)) {
			assertEquals("setting $scale", MAX_FONT_SCALE, cappedFontScale(scale), 0f)
			assertTrue("setting $scale", fontScaleAboveCap(scale))
		}
	}
}
