package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.ui.compose.MainTab
import com.kimjisub.launchpad.viewmodel.StoreGuideStep.ChosenPack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the first-play guide points at on the main screen, from the empty library to a received pack. */
class StoreGuideStepTest {
	private val chosen = ChosenPack(downloaded = false, failed = false)

	private fun step(tab: MainTab, chosen: ChosenPack? = null, downloading: Boolean = false, libraryEmpty: Boolean = true) =
		StoreGuideStep.of(tab, chosen, downloading, libraryEmpty)

	@Test fun anEmptyLibraryLeadsToTheStoreTab() {
		assertEquals(StoreGuideStep.OPEN, step(MainTab.LIBRARY))
		assertNull("the library has a pack", step(MainTab.LIBRARY, libraryEmpty = false))
		assertNull(step(MainTab.SETTINGS))
	}

	@Test fun theStoreGoesFromTheListToTheDownloadThenToPlaying() {
		assertEquals(StoreGuideStep.PICK, step(MainTab.STORE))
		assertEquals(StoreGuideStep.GET, step(MainTab.STORE, chosen))
		assertEquals("closing the pack points at the list again", StoreGuideStep.PICK, step(MainTab.STORE, null))
		val received = chosen.copy(downloaded = true)
		assertNull("the library has not read the pack yet", step(MainTab.STORE, received))
		assertEquals(StoreGuideStep.PLAY, step(MainTab.STORE, received, libraryEmpty = false))
	}

	@Test fun leavingTheStoreAndComingBackGoesOnWhereItWas() {
		assertEquals(StoreGuideStep.OPEN, step(MainTab.LIBRARY, chosen))
		assertEquals(StoreGuideStep.GET, step(MainTab.STORE, chosen))
	}

	@Test fun aRunningDownloadIsCoveredOnNoTab() {
		for (tab in MainTab.entries) for (pack in listOf(null, chosen)) assertNull("$tab", step(tab, pack, downloading = true))
	}

	@Test fun aFailedDownloadKeepsItsMessageClear() {
		assertNull(step(MainTab.STORE, chosen.copy(failed = true)))
	}

	@Test fun withAPackToPlayNoOtherIsAskedFor() {
		assertNull(step(MainTab.STORE, chosen, libraryEmpty = false))
		assertNull(step(MainTab.STORE, libraryEmpty = false))
	}
}
