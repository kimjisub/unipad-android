package com.kimjisub.launchpad.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundPlayTest {
	private var now = 1_000L
	private val tasks = mutableListOf<Pair<Runnable, Long>>()
	private val starts = mutableListOf<Long>()
	private val stops = mutableListOf<Long>()
	private var ended = 0
	private var refuse = false
	private val play: BackgroundPlay = BackgroundPlay(
		clock = { now },
		schedule = { task, delay -> tasks += task to now + delay },
		cancel = { task -> tasks.removeAll { it.first === task } },
		service = object : BackgroundPlay.Service {
			override fun start(session: Long): Boolean { starts += session; return !refuse }
			override fun stop(session: Long) { stops += session }
		},
		// As the play screen does: the hold ends, and with it this stretch.
		onEnded = { ended++; play.end() },
	)

	private fun advanceTo(time: Long) {
		while (true) {
			val next = tasks.filter { it.second <= time }.minByOrNull { it.second } ?: break
			tasks.remove(next)
			now = next.second
			next.first.run()
		}
		now = time
	}

	@Test fun tenMinutesWithoutInputEndsItAndStopsTheService() {
		assertTrue(play.begin())
		advanceTo(now + BackgroundPlay.IDLE_LIMIT_MS - 1)
		assertEquals(0, ended)
		advanceTo(now + 1)
		assertEquals(1, ended)
		assertFalse(play.active)
		assertEquals(starts, stops)
		assertTrue("Nothing left scheduled", tasks.isEmpty())
	}

	@Test fun inputPushesTheLimitBack() {
		val begun = now
		play.begin()
		advanceTo(begun + 5 * 60_000)
		play.input()
		advanceTo(begun + BackgroundPlay.IDLE_LIMIT_MS)
		assertEquals("Five minutes since the last input", 0, ended)
		advanceTo(begun + 5 * 60_000 + BackgroundPlay.IDLE_LIMIT_MS)
		assertEquals(1, ended)
	}

	@Test fun endingStopsItsServiceOnceAndCancelsTheLimit() {
		play.begin()
		play.end()
		play.end()
		assertEquals(starts, stops)
		assertTrue(tasks.isEmpty())
		advanceTo(now + 2 * BackgroundPlay.IDLE_LIMIT_MS)
		assertEquals(0, ended)
	}

	@Test fun aRefusedStartLeavesNothingRunning() {
		refuse = true
		assertFalse(play.begin())
		assertFalse(play.active)
		assertTrue(tasks.isEmpty())
		assertTrue(stops.isEmpty())
	}

	@Test fun aStopReportedForAnEarlierStretchIsIgnored() {
		play.begin()
		val first = starts.single()
		play.end()
		play.begin()
		assertNotEquals(first, starts.last())
		play.stopped(first)
		assertEquals(0, ended)
		assertTrue(play.active)
		play.stopped(starts.last())
		assertEquals(1, ended)
		assertFalse(play.active)
	}

	@Test fun beginningTwiceStartsOneService() {
		play.begin()
		play.begin()
		assertEquals(1, starts.size)
		assertEquals(1, tasks.size)
	}

	@Test fun repeatedStretchesNeverLeaveMoreThanOneRunning() {
		repeat(20) {
			play.begin()
			assertEquals("At most one stretch's service at a time", 1, starts.size - stops.size)
			play.end()
		}
		assertEquals(starts, stops)
		assertTrue(tasks.isEmpty())
	}
}
