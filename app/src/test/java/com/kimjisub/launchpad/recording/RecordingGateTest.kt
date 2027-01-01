package com.kimjisub.launchpad.recording

import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingGateTest {
	private val gate = RecordingGate()
	private val written = mutableListOf<Int>()

	private fun record(vararg numbers: Int) = numbers.forEach { gate.record { written += it } }

	@Test
	fun recordsMadeWhileWaitingComeFirstAndInOrder() {
		record(1, 2)
		gate.open()
		record(3)
		assertEquals(listOf(1, 2, 3), written)
	}

	@Test
	fun recordsMadeWhileWaitingAreForgottenWhenItCloses() {
		record(1)
		gate.close()
		record(2)
		gate.open()
		record(3)
		assertEquals(listOf(3), written)
	}

	@Test
	fun aLongWaitKeepsTheNewestRecords() {
		record(*IntArray(RecordingGate.MAX_HELD + 1) { it })
		gate.open()
		assertEquals((1..RecordingGate.MAX_HELD).toList(), written)
	}
}
