package com.kimjisub.launchpad.diagnostics

import android.app.Activity
import com.kimjisub.launchpad.tool.CrashContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StartStallRecorderTest {

	private class Recorded : CrashContext {
		val keys = mutableListOf<Pair<String, String>>()
		val logs = mutableListOf<String>()
		override fun setKey(key: String, value: String) { keys += key to value }
		override fun log(message: String) { logs += message }
	}

	/** A main thread that is busy in the given periods, on a clock that only waiting moves. */
	private class FakeMain(private vararg val busy: LongRange) : StartStallRecorder.MainThread {
		var clock = 0L
		var wakesLate = 0L
		/** Nothing of the app runs in this period, this thread included. */
		var frozen = LongRange.EMPTY
		var onAsk: () -> Unit = {}
		override fun now() = clock
		override fun cpuTime() = clock / 10
		override fun stack() = List(50) { StackTraceElement("com.example.Work", "step$it", "Work.kt", it) }
		override fun sleep(ms: Long) { pass(ms) }
		private fun pass(ms: Long) {
			val overlaps = !frozen.isEmpty() && clock < frozen.last && clock + ms >= frozen.first
			clock = if (overlaps) maxOf(clock + ms, frozen.last) else clock + ms
		}
		override fun ask(): StartStallRecorder.Answer {
			onAsk()
			val freeAt = busy.firstOrNull { clock in it }?.last ?: clock
			return StartStallRecorder.Answer { ms ->
				val answered = freeAt <= clock + ms
				val before = clock
				pass(if (answered) maxOf(0, freeAt - clock) else ms + wakesLate)
				answered || (!frozen.isEmpty() && clock == frozen.last && before < clock)
			}
		}
	}

	private class FirstScreen : Activity()

	private val recorded = Recorded()
	private val screen = FirstScreen()

	/** The recorder with its first screen resumed; the test runs [StartStallRecorder.watch] itself. */
	private fun recorder(main: FakeMain) = StartStallRecorder(recorded, main).apply {
		onActivityStarted(screen)
		onActivityResumed(screen)
	}

	@Test
	fun aStartWithoutAStallRecordsNothingAndEndsAfterAMinute() {
		val main = FakeMain(3_000L..4_900L)

		recorder(main).watch()

		assertEquals(emptyList<String>(), recorded.logs)
		assertEquals(emptyList<Pair<String, String>>(), recorded.keys)
		assertTrue(main.clock in StartStallRecorder.WATCH_MS until StartStallRecorder.WATCH_MS + 3_000)
	}

	@Test
	fun aStallIsRecordedWithItsScreenStackAndLength() {
		recorder(FakeMain(0L..5_100L)).watch()

		assertEquals("Start stall at FirstScreen resumed, woke 0 ms late, cpu 200 ms", recorded.logs.first())
		assertEquals("  at com.example.Work.step0(Work.kt:0)", recorded.logs[1])
		assertEquals(StartStallRecorder.STACK_LINES, recorded.logs.count { it.startsWith("  at ") })
		assertEquals("Start stall ended: FirstScreen resumed, 5100 ms, cpu 510 ms", recorded.logs.last())
		assertEquals(
			listOf(
				StartStallRecorder.KEY to "FirstScreen resumed, over 2000 ms",
				StartStallRecorder.KEY to "FirstScreen resumed, 5100 ms, cpu 510 ms",
			),
			recorded.keys,
		)
	}

	@Test
	fun aDeviceWithoutTimeForTheAppShowsInHowLateTheRecorderWoke() {
		recorder(FakeMain(0L..9_000L).apply { wakesLate = 3_000 }).watch()

		assertEquals("Start stall at FirstScreen resumed, woke 3000 ms late, cpu 500 ms", recorded.logs.first())
	}

	@Test
	fun aStallOfTheWholeAppIsRecordedAlthoughTheMainThreadAnswersAtOnceAfterwards() {
		recorder(FakeMain(0L..500L).apply { frozen = 300L..5_300L }).watch()

		assertEquals(listOf("Start stall ended: FirstScreen resumed, whole app, 5300 ms, cpu 530 ms"), recorded.logs)
		assertEquals(listOf(StartStallRecorder.KEY to "FirstScreen resumed, whole app, 5300 ms, cpu 530 ms"), recorded.keys)
	}

	@Test
	fun aStallOfTheWholeAppBetweenTwoQuestionsIsRecorded() {
		recorder(FakeMain().apply { frozen = 400L..6_000L }).watch()

		assertEquals(listOf("Start stall ended: FirstScreen resumed, whole app, 6000 ms, cpu 600 ms"), recorded.logs)
	}

	@Test
	fun aStallThatNeverEndsKeepsItsFirstRecord() {
		recorder(FakeMain(0L..Long.MAX_VALUE / 2)).watch()

		assertEquals(listOf(StartStallRecorder.KEY to "FirstScreen resumed, over 2000 ms"), recorded.keys)
	}

	@Test
	fun onlyAFewStallsAreRecorded() {
		recorder(FakeMain(*Array(10) { it * 5_000L..it * 5_000L + 3_000 })).watch()

		assertEquals(StartStallRecorder.MAX_STALLS, recorded.logs.count { it.startsWith("Start stall at") })
	}

	@Test
	fun anAppOutOfSightRecordsNothing() {
		val main = FakeMain(0L..20_000L)
		val recorder = recorder(main)
		main.onAsk = {
			main.onAsk = {}
			recorder.onActivityStopped(screen)
		}

		recorder.watch()

		assertEquals(emptyList<String>(), recorded.logs)
	}

	@Test
	fun aScreenOpenedOverAnotherIsStillInSight() {
		val recorder = recorder(FakeMain(0L..5_000L))
		val next = FirstScreen()
		recorder.onActivityStarted(next)
		recorder.onActivityStopped(screen)

		recorder.watch()

		assertEquals(1, recorded.logs.count { it.startsWith("Start stall at") })
	}
}
