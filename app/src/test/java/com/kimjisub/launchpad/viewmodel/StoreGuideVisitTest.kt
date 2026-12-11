package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.manager.FirstPlayGuide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the Store shows the first-play guide's pick-a-song tip and steps, and what closing the tip ends. */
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

	@Test fun aNewInstallComingFromTheEmptyListSeesTheTipAndTheStepsOnce() {
		val guide = newInstall()
		val visit = StoreGuideVisit(guide, fromGuide = true)
		assertTrue(visit.tipVisible)
		assertTrue(visit.stepsVisible)
		assertTrue("the tip is recorded as shown as soon as it is on screen", store.storeTipShown)

		val next = StoreGuideVisit(guide, fromGuide = true)
		assertFalse("the tip showed once already", next.tipVisible)
		assertFalse("steps belong only to the tip", next.stepsVisible)
	}

	@Test fun anotherWayIntoTheStoreShowsNoTipAndLeavesItOwed() {
		val guide = newInstall()
		val visit = StoreGuideVisit(guide, fromGuide = false)
		assertFalse(visit.tipVisible)
		assertFalse(visit.stepsVisible)
		assertFalse(store.storeTipShown)
		assertTrue(guide.storeTipDue(packCount = 0))
	}

	@Test fun anExistingUserGetsNoTipEvenFromTheEmptyList() {
		val visit = StoreGuideVisit(existingUser(), fromGuide = true)
		assertFalse(visit.tipVisible)
		assertFalse(visit.stepsVisible)
	}

	@Test fun pickingAPackHidesTheTipButTheGuideGoesOnToThePlayScreen() {
		val guide = newInstall()
		val visit = StoreGuideVisit(guide, fromGuide = true)
		visit.onPackPicked()
		assertFalse(visit.tipVisible)
		assertFalse("the chosen pack has no steps", visit.stepsVisible)
		assertTrue(guide.running)
		assertTrue(guide.playTipDue)
	}

	@Test fun hidingTheTipEndsTheWholeGuideSoThePlayTipNeverShows() {
		val guide = newInstall()
		val visit = StoreGuideVisit(guide, fromGuide = true)
		visit.hide()
		assertFalse(visit.tipVisible)
		assertFalse(visit.stepsVisible)
		assertFalse(guide.running)
		assertFalse(guide.playTipDue)
		assertFalse(guide.directPressCounted)
		assertFalse(guide.progressVisible)
	}

	@Test fun aRelaunchDoesNotBringBackATipAlreadyShown() {
		StoreGuideVisit(newInstall(), fromGuide = true)
		// A new process reads the same saved state.
		val relaunched = FirstPlayGuide(store).apply { recordLaunch { true } }
		assertFalse(StoreGuideVisit(relaunched, fromGuide = true).tipVisible)
		assertTrue(relaunched.playTipDue)
	}

	@Test fun aRecreatedScreenKeepsTheTipAsItWasWithoutCountingItAgain() {
		val guide = newInstall()
		StoreGuideVisit(guide, fromGuide = true)
		assertTrue(StoreGuideVisit(guide, fromGuide = true, restoredTip = true).tipVisible)
		assertFalse(StoreGuideVisit(guide, fromGuide = true, restoredTip = false).tipVisible)
	}

	@Test fun showAgainInSettingsBringsTheTipBackForTheNextVisitFromTheEmptyList() {
		val guide = newInstall()
		StoreGuideVisit(guide, fromGuide = true).hide()
		guide.showAgain()
		val visit = StoreGuideVisit(guide, fromGuide = true)
		assertEquals(listOf(true, true), listOf(visit.tipVisible, visit.stepsVisible))
	}
}
