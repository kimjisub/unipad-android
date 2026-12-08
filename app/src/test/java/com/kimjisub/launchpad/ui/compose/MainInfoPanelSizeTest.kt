package com.kimjisub.launchpad.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Test

/** A pack's size keeps three digits, so a narrow fact tile does not cut it. */
class MainInfoPanelSizeTest {
	@Test
	fun sizesKeepThreeDigits() {
		assertEquals("0.12 MB", shortSize("0.12 MB"))
		assertEquals("8.40 MB", shortSize("8.40 MB"))
		assertEquals("12.9 MB", shortSize("12.93 MB"))
		assertEquals("128 MB", shortSize("128.41 MB"))
		assertEquals("1234 MB", shortSize("1234.50 MB"))
	}

	@Test
	fun anythingElseIsLeftAsItIs() {
		assertEquals("", shortSize(""))
		assertEquals("12 MB", shortSize("12 MB"))
		assertEquals("12,93 MB", shortSize("12,93 MB"))
	}
}
