package com.kimjisub.launchpad.activity

import com.kimjisub.launchpad.network.fb.StoreVO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The one short text a store row shows beside its bar while a pack comes in. */
class StoreItemProgressTest {
	private val item = StoreItemState(StoreVO(code = "pack")).apply { downloading = true }

	private fun shown(importing: Boolean, fraction: Float?): String {
		item.importing = importing
		item.downloadFraction = fraction
		return item.progressText("Importing")
	}

	@Test
	fun receivingShowsOnlyThePercent() {
		assertEquals("0%", shown(importing = false, fraction = 0f))
		assertEquals("42%", shown(importing = false, fraction = 0.42f))
		assertEquals("100%", shown(importing = false, fraction = 1f))
	}

	@Test
	fun decodingShowsTheWordWithItsOwnPercent() {
		assertEquals("Importing 0%", shown(importing = true, fraction = 0f))
		assertEquals("Importing 66%", shown(importing = true, fraction = 0.66f))
	}

	@Test
	fun anUnknownShareShowsTheWordAlone() {
		assertEquals("Importing", shown(importing = false, fraction = null))
		assertEquals("Importing", shown(importing = true, fraction = null))
		assertNull(item.percent)
	}
}
