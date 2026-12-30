package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.viewmodel.PlayNow.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The offered pack from the press to the play screen: it opens once, and only for a person still there. */
class PlayNowTest {
	private val playNow = PlayNow().apply { watched = true }

	@Test fun aPressFetchesThePackAndOpensItOnceWithoutAnotherPress() {
		assertTrue(playNow.start(online = true))
		assertFalse("A second press while receiving starts nothing", playNow.start(online = true))
		playNow.progress(0.4f)
		assertEquals(State.Receiving(0.4f), playNow.state)
		playNow.progress(null)
		playNow.installed("/packs/a")
		assertTrue(playNow.opening)
		assertEquals("/packs/a", playNow.takeReady())
		assertNull("The pack is handed out once", playNow.takeReady())
		assertTrue("It counts as opening until the library is back", playNow.opening)
		playNow.returned()
		assertEquals(State.Idle, playNow.state)
	}

	@Test fun nothingOpensForAPersonWhoLeftWhileItWasReceived() {
		playNow.start(online = true)
		playNow.watched = false
		playNow.installed("/packs/a")
		playNow.watched = true
		assertNull(playNow.takeReady())
		assertEquals(State.Idle, playNow.state)
	}

	@Test fun leavingBetweenTheInstallAndTheOpeningDropsTheOpening() {
		playNow.start(online = true)
		playNow.installed("/packs/a")
		playNow.watched = false
		playNow.watched = true
		assertNull(playNow.takeReady())
	}

	@Test fun aPersonWhoCameBackToTheProgressStillGetsThePlayScreen() {
		playNow.start(online = true)
		playNow.watched = false
		playNow.watched = true
		playNow.installed("/packs/a")
		assertEquals("/packs/a", playNow.takeReady())
	}

	@Test fun coveringTheLibraryWithThePlayScreenDoesNotUndoTheOpening() {
		playNow.start(online = true)
		playNow.installed("/packs/a")
		playNow.takeReady()
		playNow.watched = false
		assertTrue(playNow.opening)
	}

	@Test fun offlineAndAFailureStayInPlaceAndCanBeTriedAgain() {
		assertFalse(playNow.start(online = false))
		assertEquals(State.Failed, playNow.state)
		assertTrue(playNow.start(online = true))
		playNow.failed()
		assertEquals(State.Failed, playNow.state)
		assertTrue(playNow.start(online = true))
	}

	@Test fun cancellingReturnsToTheOfferAndLateResultsChangeNothing() {
		playNow.start(online = true)
		assertTrue(playNow.cancel())
		playNow.progress(0.9f)
		playNow.failed()
		playNow.installed("/packs/a")
		assertEquals(State.Idle, playNow.state)
		assertFalse("Nothing is left to cancel", playNow.cancel())
	}

	@Test fun aStoreDownloadNobodyAskedToPlayOpensNothing() {
		playNow.progress(0.5f)
		playNow.installed("/packs/a")
		playNow.failed()
		assertEquals(State.Idle, playNow.state)
	}
}
