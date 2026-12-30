package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.viewmodel.StoreGuideVisit.ChosenPack
import com.kimjisub.launchpad.viewmodel.StoreGuideVisit.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the Store shows the first-play guide, what it points at, and what closing it ends. */
class StoreGuideVisitTest {

	private class MemoryStore : FirstPlayGuide.Store {
		override var install: String? = null
		override var ended = true
		override var storeTipShown = false
		override var playTipShown = false
		override var directPressRequestedSound = false
	}

	private val store = MemoryStore()

	private fun newInstall() = FirstPlayGuide(store).apply {
		recordLaunch { false }
		settle(packCount = 0)
	}

	private fun existingUser() = FirstPlayGuide(store).apply {
		recordLaunch { true }
		settle(packCount = 3)
	}

	private fun StoreGuideVisit.first() = step(chosen = null, downloading = false, libraryEmpty = true)

	@Test fun aNewInstallComingFromTheEmptyListIsGuidedOnce() {
		val guide = newInstall()
		assertEquals(Step.PICK, StoreGuideVisit(guide, fromGuide = true).first())
		assertTrue("it is recorded as shown as soon as it is on screen", store.storeTipShown)
		assertNull("it showed once already", StoreGuideVisit(guide, fromGuide = true).first())
	}

	@Test fun anotherWayIntoTheStoreShowsNothingAndLeavesItOwed() {
		val guide = newInstall()
		assertNull(StoreGuideVisit(guide, fromGuide = false).first())
		assertFalse(store.storeTipShown)
		assertTrue(guide.storeTipDue(packCount = 0))
	}

	@Test fun anExistingUserGetsNothingEvenFromTheEmptyList() {
		assertNull(StoreGuideVisit(existingUser(), fromGuide = true).first())
	}

	@Test fun itGoesFromTheListToTheDownloadThenToPlaying() {
		val visit = StoreGuideVisit(newInstall(), fromGuide = true)
		val chosen = ChosenPack(downloaded = false, failed = false)
		assertEquals(Step.PICK, visit.first())
		assertEquals(Step.GET, visit.step(chosen, downloading = false, libraryEmpty = true))
		assertEquals("closing the pack points at the list again", Step.PICK, visit.first())
		assertNull("a running download is not covered", visit.step(chosen, downloading = true, libraryEmpty = true))
		assertNull("nor is the list while it runs", visit.step(null, downloading = true, libraryEmpty = true))
		val received = chosen.copy(downloaded = true)
		assertNull("the library has not read the pack yet", visit.step(received, downloading = false, libraryEmpty = true))
		assertEquals(Step.PLAY, visit.step(received, downloading = false, libraryEmpty = false))
		assertNull("with a pack to play, no other is asked for", visit.step(chosen, downloading = false, libraryEmpty = false))
		assertNull(visit.step(null, downloading = false, libraryEmpty = false))
	}

	@Test fun aFailedDownloadKeepsItsMessageClear() {
		val visit = StoreGuideVisit(newInstall(), fromGuide = true)
		assertNull(visit.step(ChosenPack(downloaded = false, failed = true), downloading = false, libraryEmpty = true))
	}

	@Test fun leavingTheStoreEndsItThereButTheGuideGoesOnToThePlayScreen() {
		val guide = newInstall()
		val visit = StoreGuideVisit(guide, fromGuide = true)
		visit.leave()
		assertNull(visit.first())
		assertTrue(guide.running)
		assertTrue(guide.playTipDue)
	}

	@Test fun closingItEndsTheWholeGuideSoThePlayTipNeverShows() {
		val guide = newInstall()
		val visit = StoreGuideVisit(guide, fromGuide = true)
		visit.close()
		assertNull(visit.first())
		assertFalse(guide.running)
		assertFalse(guide.playTipDue)
		assertFalse(guide.directPressCounted)
	}

	@Test fun aRelaunchDoesNotBringItBack() {
		StoreGuideVisit(newInstall(), fromGuide = true)
		// A new process reads the same saved state.
		val relaunched = FirstPlayGuide(store).apply { recordLaunch { true } }
		assertFalse(StoreGuideVisit(relaunched, fromGuide = true).active)
		assertTrue(relaunched.playTipDue)
	}

	@Test fun aRecreatedScreenKeepsItAsItWasWithoutCountingItAgain() {
		val guide = newInstall()
		StoreGuideVisit(guide, fromGuide = true)
		assertTrue(StoreGuideVisit(guide, fromGuide = true, restored = true).active)
		assertFalse(StoreGuideVisit(guide, fromGuide = true, restored = false).active)
	}

	@Test fun showAgainInSettingsBringsItBackForTheNextVisitFromTheEmptyList() {
		val guide = newInstall()
		StoreGuideVisit(guide, fromGuide = true).close()
		guide.showAgain()
		assertEquals(Step.PICK, StoreGuideVisit(guide, fromGuide = true).first())
	}
}
