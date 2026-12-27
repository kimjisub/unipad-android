package com.kimjisub.launchpad.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sessions the playback service keeps for the hidden play screen, and how each one ends. */
class PlayRequestsTest {
	private val requests = PlayRequests()
	private val stopped = mutableListOf<Long>()

	private fun request(session: Long) = BackgroundPlayService.Request(session, "Pack") { stopped += it }

	// The screen lets go of A and hides again with B before A's service instance is destroyed.
	@Test fun anEarlierInstanceDestroyedLateDoesNotEndALaterSession() {
		requests.ask(request(1))
		assertTrue(requests.letGo(1))
		val b = request(2)
		requests.ask(b)
		requests.end(1)
		assertSame("The later session is still asked for", b, requests.current)
		assertTrue("Nothing told the screen to stop", stopped.isEmpty())
		requests.end(2)
		assertEquals(listOf(2L), stopped)
		assertNull(requests.current)
	}

	@Test fun aStopFromAnEarlierNotificationIsIgnored() {
		requests.ask(request(1))
		requests.ask(request(2))
		requests.end(1)
		assertTrue(stopped.isEmpty())
		assertEquals(2L, requests.current?.session)
	}

	@Test fun anEndIsToldOnce() {
		requests.ask(request(3))
		requests.end(3)
		requests.end(3)
		assertEquals(listOf(3L), stopped)
	}

	@Test fun lettingGoOfAnEarlierSessionKeepsTheLaterOne() {
		requests.ask(request(1))
		requests.ask(request(2))
		assertFalse(requests.letGo(1))
		assertEquals(2L, requests.current?.session)
		assertTrue(requests.letGo(2))
		assertNull(requests.current)
		assertTrue("Letting go never tells the screen", stopped.isEmpty())
	}
}
