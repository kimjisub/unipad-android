package com.kimjisub.launchpad.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Test

class ProcessStartRecorderTest {
	private fun mark(pid: Int, startedAt: Long = pid * 10L) =
		ProcessStartMark(pid, startedAt, startedAt..startedAt + 1, startedAt + 2..startedAt + 3)

	@Test fun marksSurviveSavingAndReading() {
		val marks = listOf(mark(7), ProcessStartMark(8, 1_796_543_044_560, 387_828L..387_900L, 387_829L..387_901L))
		assertEquals(marks, ProcessStartRecorder.decode(ProcessStartRecorder.encode(marks)))
		assertEquals(emptyList<ProcessStartMark>(), ProcessStartRecorder.decode(null))
		assertEquals(emptyList<ProcessStartMark>(), ProcessStartRecorder.decode(""))
	}

	@Test fun unreadableEntriesAreDroppedAlone() {
		assertEquals(listOf(mark(7)), ProcessStartRecorder.decode("1,2,3;x,1,2,3,4,5;" +
			ProcessStartRecorder.encode(listOf(mark(7))) + ";1,2,3,4,5,6,7"))
	}

	@Test fun theNewestMarksAreKeptAndAReusedPidsOlderMarkIsReplaced() {
		var marks = emptyList<ProcessStartMark>()
		for (pid in 1..ProcessStartRecorder.KEPT + 2) marks = ProcessStartRecorder.add(marks, mark(pid))
		assertEquals((ProcessStartRecorder.KEPT + 2 downTo 3).toList(), marks.map { it.pid })

		marks = ProcessStartRecorder.add(marks, mark(5, startedAt = 999))
		assertEquals(listOf(5, 10, 9, 8, 7, 6, 4, 3), marks.map { it.pid })
		assertEquals(999L, marks.first().startedAt)
	}
}
