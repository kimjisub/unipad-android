package com.kimjisub.launchpad.diagnostics

import android.app.Activity
import com.kimjisub.launchpad.tool.CrashContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class StartStallRecorderTest {

	private class Recorded : CrashContext {
		val keys = CopyOnWriteArrayList<Pair<String, String>>()
		val logs = CopyOnWriteArrayList<String>()
		var beforeLog: () -> Unit = {}
		override fun setKey(key: String, value: String) { keys += key to value }
		override fun log(message: String) {
			beforeLog()
			logs += message
		}
	}

	/** A main thread that is busy in the given periods, on a clock that only waiting moves. */
	private class FakeMain(vararg busy: LongRange) : StartStallRecorder.MainThread {
		@Volatile var clock = 0L
		val busy = CopyOnWriteArrayList(busy.toList())
		/** Nothing of the app runs in this period, the recorder's thread included. */
		@Volatile var frozen = LongRange.EMPTY
		/** The recorder's thread alone does not run in this period. */
		@Volatile var recorderHeldUp = LongRange.EMPTY
		var onStack: () -> Unit = {}

		override fun now() = clock
		override fun cpuTime() = clock / 10
		override fun stack(): List<StackTraceElement> {
			val stack = if (freeFrom(clock) == clock) listOf(StackTraceElement("android.os.MessageQueue", "nativePollOnce", "MessageQueue.java", -2))
			else List(50) { StackTraceElement("com.example.Work", "step$it", "Work.kt", it) }
			onStack()
			return stack
		}

		private operator fun LongRange.invoke(time: Long) = if (time in first until last) last else time

		private fun freeFrom(time: Long): Long {
			val later = (busy + listOf(frozen)).fold(time) { at, period -> period(at) }
			return if (later == time) time else freeFrom(later)
		}

		override fun ask(inMs: Long): StartStallRecorder.Answer {
			val due = clock + inMs
			return object : StartStallRecorder.Answer {
				override val at get() = freeFrom(due).takeIf { it <= clock }
				override fun await(ms: Long) {
					if (at == null) clock = recorderHeldUp(frozen(minOf(freeFrom(due), clock + ms)))
				}
			}
		}
	}

	private class FirstScreen : Activity()
	private class NextScreen : Activity()
	/** Never starts, as an activity that only passes something on. */
	private class PassingOn : Activity()

	private val recorded = Recorded()
	private val screen = FirstScreen()

	/** The recorder with its first screen resumed; the test runs [StartStallRecorder.watch] itself. */
	private fun recorder(main: FakeMain) = StartStallRecorder(recorded, main).apply {
		skipOwnThread()
		onActivityStarted(screen)
		onActivityResumed(screen)
	}

	/** The fake clock has one user: without this the recorder's own thread would move it as well. */
	private fun StartStallRecorder.skipOwnThread() =
		StartStallRecorder::class.java.getDeclaredField("watching").apply { isAccessible = true }.setBoolean(this, true)

	private fun awaitOwnThread() =
		Thread.getAllStackTraces().keys.filter { it.name == "UniPadStartStall" }.forEach { it.join(10_000) }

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
		recorder(FakeMain(900L..6_100L)).watch()

		assertEquals("Start stall at FirstScreen resumed, recorder stood still 0 ms, cpu 200 ms", recorded.logs.first())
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
	fun aDeviceWithoutTimeForTheAppShowsInHowLongTheRecorderStoodStill() {
		recorder(FakeMain(0L..9_000L).apply { recorderHeldUp = 2_900L..4_500L }).watch()

		assertEquals("Start stall at FirstScreen resumed, recorder stood still 1500 ms, cpu 350 ms", recorded.logs.first())
		assertEquals("Start stall ended: FirstScreen resumed, 8000 ms, cpu 800 ms", recorded.logs.last())
	}

	@Test
	fun aStallOfTheWholeAppIsRecordedAsOneWheneverItBegins() {
		for (begin in 0L..1_200L step 100) {
			recorded.logs.clear()
			recorder(FakeMain().apply { frozen = begin..begin + 5_000 }).watch()

			val ended = recorded.logs.single { it.startsWith("Start stall ended") }
			assertTrue("Frozen from $begin: $ended", Regex("FirstScreen resumed, \\d+ ms, whole app (4[789]|50)\\d\\d ms, cpu ").containsMatchIn(ended))
		}
	}

	@Test
	fun theAppsOwnWorkIsNotCalledAStallOfTheWholeApp() {
		// The work ends just before the limit and the recorder wakes just after it.
		recorder(FakeMain(900L..2_900L).apply { recorderHeldUp = 2_750L..3_100L }).watch()
		assertEquals(emptyList<String>(), recorded.logs)

		// The work ends just after the limit, before the recorder wakes.
		recorder(FakeMain(900L..3_050L).apply { recorderHeldUp = 2_900L..3_100L }).watch()
		assertEquals(listOf("Start stall ended: FirstScreen resumed, 2050 ms, cause unknown, cpu 210 ms"), recorded.logs)
	}

	@Test
	fun aRecorderHeldUpAloneRecordsNothing() {
		recorder(FakeMain().apply { recorderHeldUp = 300L..8_000L }).watch()

		assertEquals(emptyList<String>(), recorded.logs)
	}

	@Test
	fun theStackIsReadBeforeAnythingThatCanWait() {
		val main = FakeMain(900L..3_500L)
		recorded.beforeLog = { main.clock += 1_000 }

		recorder(main).watch()

		assertTrue("${recorded.logs}", recorded.logs.any { "Work.step0" in it })
	}

	@Test
	fun aStackReadWhileTheMainThreadWentOnIsNotRecorded() {
		val main = FakeMain(900L..3_050L)
		main.onStack = { main.clock = 3_060 }

		recorder(main).watch()

		assertEquals(listOf("Start stall ended: FirstScreen resumed, 2050 ms, cause unknown, cpu 206 ms"), recorded.logs)
	}

	@Test
	fun theRecordNamesTheScreenWhoseStackItHolds() {
		val main = FakeMain(900L..7_000L)
		val recorder = recorder(main)
		main.onStack = { recorder.onActivityResumed(NextScreen()) }

		recorder.watch()

		assertEquals("NextScreen resumed, over 2000 ms", recorded.keys.first().second)
		assertEquals("NextScreen resumed, 6000 ms, cpu 600 ms", recorded.keys.last().second)
	}

	@Test
	fun aStallThatNeverEndsKeepsItsFirstRecord() {
		recorder(FakeMain(0L..Long.MAX_VALUE / 2)).watch()

		assertEquals(listOf(StartStallRecorder.KEY to "FirstScreen resumed, over 2000 ms"), recorded.keys)
	}

	@Test
	fun onlyAFewStallsAreRecorded() {
		recorder(FakeMain(*Array(10) { it * 5_000L..it * 5_000L + 4_000 })).watch()

		assertEquals(StartStallRecorder.MAX_STALLS, recorded.logs.count { it.startsWith("Start stall at") })
	}

	@Test
	fun anAppOutOfSightRecordsNothing() {
		val main = FakeMain(0L..20_000L)
		val recorder = recorder(main)
		main.onStack = { recorder.onActivityStopped(screen) }

		recorder.watch()

		assertEquals(emptyList<String>(), recorded.logs)
	}

	@Test
	fun aScreenOpenedOverAnotherIsStillInSight() {
		val recorder = recorder(FakeMain(0L..5_000L))
		val next = NextScreen()
		recorder.onActivityStarted(next)
		recorder.onActivityStopped(screen)

		recorder.watch()

		assertEquals(1, recorded.logs.count { it.startsWith("Start stall at") })
	}

	@Test
	fun theMinuteBeginsWithTheFirstScreenThatShows() {
		val main = FakeMain().apply { frozen = 400L..600_000L }
		val recorder = StartStallRecorder(recorded, main)

		// As when a plugged-in Launchpad starts the app: nobody sees what follows.
		recorder.onActivityCreated(PassingOn(), null)
		recorder.onActivityDestroyed(PassingOn())
		awaitOwnThread()
		assertEquals(0L, main.clock)
		assertEquals(emptyList<String>(), recorded.logs)

		main.clock = 700_000
		main.busy += 700_500L..706_000L
		recorder.onActivityCreated(screen, null)
		recorder.onActivityStarted(screen)
		awaitOwnThread()
		assertEquals("Start stall ended: FirstScreen created, 5000 ms, cpu 500 ms", recorded.logs.last())
		assertFalse(recorded.keys.any { "PassingOn" in it.second })
	}
}
