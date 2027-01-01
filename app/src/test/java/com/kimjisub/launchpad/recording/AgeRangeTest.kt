package com.kimjisub.launchpad.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AgeRangeTest {
	@Test
	fun aRangeThatMayReachBelow13IsUnder13() {
		val cases = mapOf(
			AgeRange(0, 12) to true,
			AgeRange(12, 15) to true,
			AgeRange(null, 12) to true,
			AgeRange(null, 17) to true,
			AgeRange(13, 15) to false,
			AgeRange(18, null) to false,
			AgeRange(null, null) to null,
		)
		assertEquals(cases.values.toList(), cases.keys.map { it.isUnder13 })
	}

	@Test
	fun aRangePrintsNoAge() = assertFalse(AgeRange(11, 12).toString().any { it.isDigit() })
}
