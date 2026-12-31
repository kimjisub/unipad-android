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

/** To whom the first-play guide shows, and when it stops. */
class FirstPlayGuideTest {
	@get:Rule val tmp = TemporaryFolder()

	private class MemoryStore : FirstPlayGuide.Store {
		override var install: String? = null
		override var ended = true
		override var playTipShown = false
		override var directPressRequestedSound = false
		override var tour: String? = null
	}

	private class BrokenStore : FirstPlayGuide.Store {
		override var install: String?
			get() = throw ClassCastException("unreadable")
			set(_) = throw IllegalStateException("unwritable")
		override var ended: Boolean
			get() = throw ClassCastException("unreadable")
			set(_) = Unit
		override var playTipShown = false
		override var directPressRequestedSound = false
		override var tour: String? = null
	}

	private val store = MemoryStore()

	private fun guide() = FirstPlayGuide(store)

	private fun newInstall(): FirstPlayGuide = guide().apply {
		recordLaunch { false }
		settle(packCount = 0)
	}

	private fun relaunched() = guide().apply {
		recordLaunch { true }
		settle(packCount = 0)
	}

	@Test fun aNewInstallWithNoPacksAndNoEarlierLaunchIsGuided() {
		assertTrue(newInstall().playTipDue)
	}

	@Test fun closingItEndsItForGoodWithoutCountingAPress() {
		val guide = newInstall()
		guide.end()
		assertFalse(guide.playTipDue)
		assertFalse(guide.directPressCounted)
		assertFalse("A closed guide came back after a restart", relaunched().playTipDue)
	}

	@Test fun aGuideThatWasNotClosedGoesOnAfterARestart() {
		newInstall()
		assertTrue("A record of this version's own launch does not make a new install an existing user", relaunched().playTipDue)
	}

	@Test fun thePlayTipShowsOnceAndNothingLeadsToItAgain() {
		val guide = newInstall()
		guide.playTipShown()
		assertFalse(guide.playTipDue)
		assertTrue("The tip on the screen still ends the guide itself", guide.running)
		assertFalse(relaunched().playTipDue)
	}

	@Test fun aDirectPressThatRequestsASoundEndsTheGuideAndIsCounted() {
		val guide = newInstall()
		guide.playTipShown()
		guide.directPressRequestedSound()
		assertFalse(guide.running)
		assertTrue(guide.directPressCounted)
		assertFalse(guide.playTipDue)
	}

	@Test fun anUpdateFromAVersionThatLeftItsLaunchRecordIsAnExistingUserEvenWithoutPacks() {
		assertFalse(relaunched().playTipDue)
		assertEquals(FirstPlayGuide.INSTALL_EXISTING, store.install)
	}

	@Test fun deletingEveryPackAfterTheGuideEndedShowsNothingAgain() {
		val guide = newInstall()
		guide.directPressRequestedSound()
		guide.settle(packCount = 0)
		assertFalse(guide.playTipDue)
	}

	@Test fun packsWithoutAnEarlierLaunchRecordMakeAnExistingUser() {
		val guide = guide()
		guide.recordLaunch { false }
		guide.settle(packCount = 2)
		assertFalse(guide.playTipDue)
	}

	@Test fun nothingShowsBeforeThePackCountIsKnown() {
		val guide = guide()
		guide.recordLaunch { false }
		assertFalse(guide.playTipDue)
	}

	@Test fun aLaunchRecordThatCannotBeReadMeansAnExistingUser() {
		val guide = guide()
		guide.recordLaunch { throw SecurityException("no access") }
		guide.settle(packCount = 0)
		assertFalse(guide.playTipDue)
	}

	@Test fun aGuideStateThatCannotBeReadShowsNothingAndDoesNotThrow() {
		val guide = FirstPlayGuide(BrokenStore())
		guide.recordLaunch { false }
		guide.settle(packCount = 0)
		guide.showAgain()
		assertFalse(guide.playTipDue)
	}

	@Test fun showAgainBringsItBackForAnExistingUser() {
		val guide = guide()
		guide.recordLaunch { true }
		guide.showAgain()
		assertTrue(guide.playTipDue)
	}

	@Test fun showAgainAfterTheGuideEndedBringsItBackOnceMore() {
		val guide = newInstall()
		guide.playTipShown()
		guide.directPressRequestedSound()
		guide.showAgain()
		assertTrue(guide.playTipDue)
		guide.end()
		assertFalse("Closing it again ends it again", guide.playTipDue)
	}

	@Test fun theTourFollowsTheFirstPlayAndIsKeptUntilTheGuideIsClosed() {
		val guide = newInstall()
		assertEquals(null, guide.tour)
		guide.directPressRequestedSound()
		assertEquals(FeatureStep.PRACTICE, guide.tour)
		guide.tour = FeatureStep.TRACE
		assertEquals(FeatureStep.TRACE, relaunched().tour)
		guide.end()
		assertEquals(null, relaunched().tour)
	}

	@Test fun goingOnWithoutTheFirstPlayLeadsToTheTourWithoutCountingAPress() {
		val guide = newInstall()
		guide.firstPlayOver()
		assertFalse(guide.running)
		assertFalse(guide.directPressCounted)
		assertEquals(FeatureStep.PRACTICE, guide.tour)
	}

	@Test fun anExistingUserGetsNoTourUntilAskingForTheGuide() {
		assertEquals(null, relaunched().tour)
		store.tour = "A_STEP_OF_ANOTHER_VERSION"
		assertEquals(null, guide().tour)
	}

	@Test fun showAgainStartsOverFromTheFirstPlay() {
		val guide = newInstall()
		guide.directPressRequestedSound()
		guide.showAgain()
		assertTrue(guide.playTipDue)
		assertEquals(null, guide.tour)
	}

	@Test fun aReinstallStartsFromAnEmptyStateAsANewInstall() {
		newInstall().end()
		val reinstalled = FirstPlayGuide(MemoryStore()).apply {
			recordLaunch { false }
			settle(packCount = 0)
		}
		assertTrue(reinstalled.playTipDue)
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
