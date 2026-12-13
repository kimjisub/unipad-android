package com.kimjisub.launchpad.viewmodel

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThrottledUpdateTest {

	private class Run(val requests: Int, val applies: Int, val lastApplied: Int)

	/** [requests] calls spread evenly over [durationMs] of virtual time (a multiple of it), each after counting one more. */
	private fun run(requests: Int, durationMs: Long, intervalMs: Long = 100): Run {
		val scope = TestScope()
		var counted = 0
		var applies = 0
		var lastApplied = -1
		val update = ThrottledUpdate(scope, intervalMs, now = { scope.testScheduler.currentTime }) {
			applies++
			lastApplied = counted
		}
		val step = requests / durationMs
		for (i in 1..requests) {
			counted = i
			update.request()
			if (i % step == 0L) {
				scope.advanceTimeBy(1)
				scope.runCurrent()
			}
		}
		scope.advanceUntilIdle()
		return Run(requests, applies, lastApplied)
	}

	@Test
	fun appliesDependOnTheTimeTakenNotOnTheNumberOfRequests() {
		val few = run(requests = 4_000, durationMs = 2_000)
		val many = run(requests = 40_000, durationMs = 2_000)

		// One every 100 ms over 2 s, plus the first and the last.
		val bound = 2_000 / 100 + 2
		assertTrue("4,000 requests applied ${few.applies} times", few.applies <= bound)
		assertTrue("40,000 requests applied ${many.applies} times", many.applies <= bound)
		assertTrue("Progress must still be shown while requests keep coming", many.applies >= 2_000 / 100 / 2)
	}

	@Test
	fun theLastRequestIsAlwaysApplied() {
		for (requests in listOf(1, 2, 99, 5_000, 50_001)) {
			val result = run(requests, durationMs = 1)
			assertEquals("Requests: $requests", requests, result.lastApplied)
		}
	}

	@Test
	fun aRequestAfterALongPauseIsAppliedWithoutTheInterval() {
		val scope = TestScope()
		var applies = 0
		val update = ThrottledUpdate(scope, 100, now = { scope.testScheduler.currentTime }) { applies++ }
		update.request()
		scope.advanceTimeBy(1_000)
		scope.runCurrent()
		assertEquals(1, applies)
		update.request()
		scope.advanceTimeBy(2)
		scope.runCurrent()
		assertEquals(2, applies)
	}

	@Test
	fun applyNowShowsTheLatestValuesAndARequestAfterItIsStillApplied() {
		val scope = TestScope()
		var counted = 0
		var lastApplied = -1
		val update = ThrottledUpdate(scope, 100, now = { scope.testScheduler.currentTime }) { lastApplied = counted }
		counted = 1
		update.request()
		counted = 2
		update.applyNow()
		assertEquals(2, lastApplied)
		counted = 3
		update.request()
		scope.advanceUntilIdle()
		assertEquals(3, lastApplied)
	}
}
