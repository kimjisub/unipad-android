package com.kimjisub.launchpad.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Test

class ProcessStartRecorderTest {
	private fun mark(pid: Int, startedAt: Long = pid * 10L) =
		ProcessStartMark(pid, startedAt, 3, startedAt..startedAt + 1, startedAt + 2..startedAt + 3)

	@Test fun marksSurviveSavingAndReading() {
		val marks = listOf(mark(7), ProcessStartMark(8, 1_796_543_044_560, -1, 387_828L..387_900L, 387_829L..387_901L))
		assertEquals(marks, ProcessStartRecorder.decode(ProcessStartRecorder.encode(marks)))
		assertEquals(emptyList<ProcessStartMark>(), ProcessStartRecorder.decode(null))
		assertEquals(emptyList<ProcessStartMark>(), ProcessStartRecorder.decode(""))
	}

	@Test fun unreadableEntriesAreDroppedAlone() {
		assertEquals(listOf(mark(7)), ProcessStartRecorder.decode("1,2,3;x,1,3,2,3,4,5;" +
			ProcessStartRecorder.encode(listOf(mark(7))) + ";1,2,3,4,5,6,7,8"))
		// A pid or boot count too large for its field is damage, not another pid or boot.
		assertEquals(emptyList<ProcessStartMark>(), ProcessStartRecorder.decode("4294967303,15,3,1000,1200,5000,5200"))
		assertEquals(emptyList<ProcessStartMark>(), ProcessStartRecorder.decode("7,15,4294967299,1000,1200,5000,5200"))
	}

	@Test fun theNewestMarksAreKeptAndAReusedPidsOlderMarkIsReplaced() {
		val kept = ProcessStartRecorder.KEPT
		var marks = emptyList<ProcessStartMark>()
		for (pid in 1..kept + 2) marks = ProcessStartRecorder.add(marks, mark(pid))
		assertEquals((kept + 2 downTo 3).toList(), marks.map { it.pid })

		marks = ProcessStartRecorder.add(marks, mark(5, startedAt = 999))
		assertEquals(listOf(5) + (kept + 2 downTo 3).filter { it != 5 }, marks.map { it.pid })
		assertEquals(999L, marks.first().startedAt)
	}

	@Test fun startsWithoutAScreenAfterAnExitDoNotPushOutItsMarkBeforeItIsReported() {
		// Exits are reported only once a screen opens; processes started without one (a push, a scheduled
		// upload) save their marks meanwhile. Thirty of them, and the reporting process, leave the exit's mark.
		val exit = SystemExit(reason = 9, status = 0, description = null, importance = 400, timestamp = 100, pid = 7,
			processName = "app")
		val start = ProcessStart("app", forkedAtNs = 70_500_000, reason = 5, state = 0)
		var marks = ProcessStartRecorder.add(emptyList(), mark(7))
		for (pid in 101..130) marks = ProcessStartRecorder.add(marks, mark(pid, startedAt = 200))
		marks = ProcessStartRecorder.add(marks, mark(131, startedAt = 300))
		val found = SystemExitPolicy.startOf(exit, listOf(exit), marks, listOf(start), currentPid = 131, Boot(3, 0))
		assertEquals(ExitStart(start, 70), found)
	}
}
