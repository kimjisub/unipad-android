package com.kimjisub.launchpad.manager

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** When the first-play guide shows its two tips and the empty list's steps, and when it stops. */
class FirstPlayGuideTest {
	@get:Rule val tmp = TemporaryFolder()

	private class MemoryStore : FirstPlayGuide.Store {
		override var install: String? = null
		override var ended = true
		override var storeTipShown = false
		override var playTipShown = false
		override var directPressRequestedSound = false
	}

	private class BrokenStore : FirstPlayGuide.Store {
		override var install: String?
			get() = throw ClassCastException("unreadable")
			set(_) = throw IllegalStateException("unwritable")
		override var ended: Boolean
			get() = throw ClassCastException("unreadable")
			set(_) = Unit
		override var storeTipShown = false
		override var playTipShown = false
		override var directPressRequestedSound = false
	}

	private val store = MemoryStore()

	private fun guide() = FirstPlayGuide(store, tipsOffered = true)

	private fun newInstall(): FirstPlayGuide = guide().apply {
		recordLaunch { false }
		settle(packCount = 0)
	}

	private fun FirstPlayGuide.shows() = listOf(storeTipDue(packCount = 0), playTipDue, progressVisible)

	@Test fun thisReleaseLeavesAFreshInstallUndecided() {
		val guide = FirstPlayGuide(store)
		guide.recordLaunch { false }
		guide.settle(packCount = 0)
		assertEquals(FirstPlayGuide.INSTALL_PENDING, store.install)
		assertEquals(listOf(false, false, false), guide.shows())
	}

	@Test fun newInstallWithNoPacksAndNoEarlierLaunchShowsBothTipsAndTheSteps() {
		assertEquals(listOf(true, true, true), newInstall().shows())
	}

	@Test fun pickingAPackInTheStoreHidesTheStoreTipButTheGuideGoesOn() {
		val guide = newInstall()
		guide.storeTipShown()
		assertEquals(listOf(false, true, true), guide.shows())
		assertTrue(guide.running)
	}

	@Test fun closingTheStoreTipEndsTheGuideSoThePlayTipNeverShows() {
		val guide = newInstall()
		guide.storeTipShown()
		guide.end()
		assertEquals(listOf(false, false, false), guide.shows())
		assertFalse(guide.directPressCounted)
	}

	@Test fun closingThePlayTipEndsTheGuide() {
		val guide = newInstall()
		guide.playTipShown()
		guide.end()
		assertEquals(listOf(false, false, false), guide.shows())
		assertFalse(guide.directPressCounted)
	}

	@Test fun aDirectPressThatRequestsASoundEndsTheGuideAndIsCounted() {
		val guide = newInstall()
		guide.playTipShown()
		guide.directPressRequestedSound()
		assertFalse(guide.running)
		assertTrue(guide.directPressCounted)
		assertEquals(listOf(false, false, false), guide.shows())
	}

	@Test fun turningOnAutoPlayEndsTheGuideWithoutCountingADirectPress() {
		val guide = newInstall()
		guide.playTipShown()
		guide.end()
		assertFalse(guide.running)
		assertFalse(guide.directPressCounted)
	}

	@Test fun aFirstPackFromAFileSkipsTheStoreTipButKeepsThePlayTip() {
		val guide = newInstall()
		assertFalse("The Store tip is for an empty list only", guide.storeTipDue(packCount = 1))
		assertTrue(guide.playTipDue)
	}

	@Test fun aRelaunchDoesNotShowATipAgainThatWasShownOnce() {
		val first = newInstall()
		first.storeTipShown()
		first.playTipShown()
		val relaunched = guide().apply { recordLaunch { true } }
		assertEquals(listOf(false, false, false), relaunched.shows())
	}

	@Test fun aRelaunchStillShowsATipThatWasNotShownYet() {
		val first = newInstall()
		first.storeTipShown()
		val relaunched = guide().apply { recordLaunch { true } }
		assertTrue("A record of this version's own launch does not make a new install an existing user", relaunched.playTipDue)
	}

	@Test fun aBuildWithoutTheTipsLeavesAFreshInstallUndecided() {
		val off = FirstPlayGuide(store, tipsOffered = false)
		off.recordLaunch { false }
		off.settle(packCount = 0)
		assertEquals(FirstPlayGuide.INSTALL_PENDING, store.install)
		assertEquals(listOf(false, false, false), off.shows())

		// The first build that offers the tips decides from the packs this person has by then.
		val later = guide()
		later.recordLaunch { true }
		later.settle(packCount = 3)
		assertEquals(FirstPlayGuide.INSTALL_EXISTING, store.install)
		assertEquals(listOf(false, false, false), later.shows())
	}

	@Test fun aBuildWithoutTheTipsStillMarksAnUpdateAsAnExistingUser() {
		val off = FirstPlayGuide(store, tipsOffered = false)
		off.recordLaunch { true }
		off.settle(packCount = 0)
		assertEquals(FirstPlayGuide.INSTALL_EXISTING, store.install)
		assertTrue(store.ended)
	}

	@Test fun anUpdateFromAVersionThatLeftItsLaunchRecordIsAnExistingUser() {
		val guide = guide()
		guide.recordLaunch { true }
		guide.settle(packCount = 0)
		assertEquals(listOf(false, false, false), guide.shows())
		assertEquals(FirstPlayGuide.INSTALL_EXISTING, store.install)
	}

	@Test fun deletingEveryPackAfterTheGuideEndedShowsNothingAgain() {
		val guide = newInstall()
		guide.playTipShown()
		guide.directPressRequestedSound()
		guide.settle(packCount = 0)
		assertEquals(listOf(false, false, false), guide.shows())
	}

	@Test fun deletingEveryPackAfterThePlayTipShowedHidesTheSteps() {
		val guide = newInstall()
		guide.playTipShown()
		assertFalse("No tip is left to show, so the list shows no steps", guide.progressVisible)
	}

	@Test fun packsWithoutAnEarlierLaunchRecordMakeAnExistingUser() {
		val guide = guide()
		guide.recordLaunch { false }
		guide.settle(packCount = 2)
		assertEquals(listOf(false, false, false), guide.shows())
	}

	@Test fun nothingShowsBeforeThePackCountIsKnown() {
		val guide = guide()
		guide.recordLaunch { false }
		assertEquals(listOf(false, false, false), guide.shows())
	}

	@Test fun aLaunchRecordThatCannotBeReadMeansAnExistingUser() {
		val guide = guide()
		guide.recordLaunch { throw SecurityException("no access") }
		guide.settle(packCount = 0)
		assertEquals(listOf(false, false, false), guide.shows())
	}

	@Test fun aGuideStateThatCannotBeReadShowsNothingAndDoesNotThrow() {
		val guide = FirstPlayGuide(BrokenStore())
		guide.recordLaunch { false }
		guide.settle(packCount = 0)
		guide.showAgain()
		assertEquals(listOf(false, false, false), guide.shows())
	}

	@Test fun showAgainTurnsBothTipsBackOnForAnExistingUser() {
		val guide = guide()
		guide.recordLaunch { true }
		guide.showAgain()
		assertTrue("The Store tip comes back when the list is empty", guide.storeTipDue(packCount = 0))
		assertFalse("but not when there are packs", guide.storeTipDue(packCount = 3))
		assertTrue(guide.playTipDue)
		assertTrue(guide.progressVisible)
	}

	@Test fun showAgainAfterTheGuideEndedBringsTheTipsBackOnceMore() {
		val guide = newInstall()
		guide.storeTipShown()
		guide.playTipShown()
		guide.directPressRequestedSound()
		guide.showAgain()
		assertEquals(listOf(true, true, true), guide.shows())
		guide.playTipShown()
		guide.end()
		assertEquals("Closing it again ends it again", listOf(false, false, false), guide.shows())
	}

	@Test fun aReinstallStartsFromAnEmptyStateAsANewInstall() {
		newInstall().apply { playTipShown(); end() }
		val reinstalled = FirstPlayGuide(MemoryStore(), tipsOffered = true).apply {
			recordLaunch { false }
			settle(packCount = 0)
		}
		assertEquals(listOf(true, true, true), reinstalled.shows())
	}

	@Test fun theFirstLaunchDecisionIsKeptOnLaterLaunches() {
		val guide = guide()
		guide.recordLaunch { false }
		guide.recordLaunch { true }
		guide.settle(packCount = 0)
		assertEquals(FirstPlayGuide.INSTALL_NEW, store.install)
		guide.settle(packCount = 5)
		assertEquals("A later pack count does not change it", FirstPlayGuide.INSTALL_NEW, store.install)
	}

	private fun context(external: File?): Context = mockk {
		every { getExternalFilesDir(null) } returns external
		every { filesDir } returns File(tmp.root, "files").apply { mkdirs() }
		every { getDatabasePath(any()) } answers { File(File(tmp.root, "databases"), firstArg<String>()) }
	}

	@Test fun noDatabaseAndNoPackFolderMeansNoEarlierLaunch() {
		assertFalse(FirstPlayGuide.hasEarlierLaunchRecord(context(tmp.newFolder("external"))))
	}

	@Test fun thePackDatabaseOfAnEarlierVersionIsAnEarlierLaunch() {
		File(tmp.root, "databases").mkdirs()
		File(tmp.root, "databases/UniPad.db").writeText("")
		assertTrue(FirstPlayGuide.hasEarlierLaunchRecord(context(tmp.newFolder("external"))))
	}

	@Test fun eachPackFolderNameOfEarlierVersionsIsAnEarlierLaunch() {
		for (name in listOf("UniPack", "Unipad")) {
			val external = tmp.newFolder("external-$name")
			File(external, name).mkdirs()
			assertTrue(name, FirstPlayGuide.hasEarlierLaunchRecord(context(external)))
		}
		File(tmp.root, "files/UniPack").mkdirs()
		assertTrue("internal", FirstPlayGuide.hasEarlierLaunchRecord(context(tmp.newFolder("external-none"))))
	}

	@Test fun unavailableAppStorageIsUncertainAndCountsAsAnExistingUser() {
		val guide = guide()
		guide.recordLaunch { FirstPlayGuide.hasEarlierLaunchRecord(context(external = null)) }
		guide.settle(packCount = 0)
		assertEquals(FirstPlayGuide.INSTALL_EXISTING, store.install)
	}
}
