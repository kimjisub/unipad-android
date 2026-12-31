package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.manager.FeatureStep
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.viewmodel.FeatureTour.Point
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel.MenuPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the tour points at follows from the screen, and where it is outlives the screen. */
class FeatureTourTest {
	private class MemoryStore : FirstPlayGuide.Store {
		override var install: String? = FirstPlayGuide.INSTALL_NEW
		override var ended = false
		override var playTipShown = false
		override var directPressRequestedSound = false
		override var tour: String? = null
	}

	private val guide = FirstPlayGuide(MemoryStore()).apply { firstPlayOver() }
	private val all = FeatureStep.entries.filter { !it.onMainScreen }

	private fun tour(offered: List<FeatureStep> = all) = FeatureTour(guide).apply { start(offered) }

	private fun FeatureTour.at(menu: MenuPage? = null, mode: PlayMode = PlayMode.None, outputLost: Boolean = false) = point(menu, mode, outputLost)

	@Test fun practiceIsTurnedOnPlayedAndTurnedOffByThePerson() {
		val tour = tour()
		assertEquals(Point.OPEN_FOR_PRACTICE, tour.at())
		assertEquals(Point.CHOOSE_PRACTICE, tour.at(MenuPage.MAIN))
		tour.modeChanged(PlayMode.StepPractice)
		assertTrue(tour.inPractice)
		repeat(FeatureTour.PRACTICE_PRESSES) {
			assertEquals(Point.PRESS, tour.at(mode = PlayMode.StepPractice))
			tour.padPlayed()
		}
		assertEquals(Point.OPEN_TO_STOP, tour.at(mode = PlayMode.StepPractice))
		assertEquals(Point.STOP_PRACTICE, tour.at(MenuPage.MAIN, PlayMode.StepPractice))
		tour.modeChanged(PlayMode.None)
		assertFalse(tour.inPractice)
		assertEquals(FeatureStep.MODES, tour.step)
		assertEquals(Point.FEATURE, tour.at(MenuPage.MAIN))
		assertEquals(Point.OPEN_FOR_FEATURES, tour.at())
	}

	@Test fun theOtherEntriesAreCountedAndLeadToTheMainScreen() {
		val tour = tour().apply { next() }
		val seen = generateSequence { tour.step?.let { step -> Triple(step, tour.position, tour.isLast).also { tour.next() } } }.toList()
		assertEquals(all.drop(1), seen.map { it.first })
		assertEquals((1..6).map { it to 6 }, seen.map { it.second })
		assertEquals(listOf(FeatureStep.CHAINS), seen.filter { it.third }.map { it.first })
		assertEquals(FeatureStep.LIBRARY, guide.tour)
		assertNull(tour.at())
		assertNull(tour.at(MenuPage.MAIN))
	}

	@Test fun theChainButtonsAreShownWithTheMenuClosed() {
		val tour = tour(listOf(FeatureStep.CHAINS))
		assertEquals(Point.FEATURE, tour.at())
		assertNull(tour.at(MenuPage.MAIN))
		assertNull(tour.at(mode = PlayMode.AutoPlay))
	}

	@Test fun itWaitsWhileAnotherModePlaysOrAPageOfTheMenuIsOpen() {
		val tour = tour()
		tour.modeChanged(PlayMode.AutoPlay)
		assertEquals(FeatureStep.PRACTICE, tour.step)
		assertNull(tour.at(mode = PlayMode.AutoPlay))
		assertEquals(Point.CHOOSE_PRACTICE, tour.at(MenuPage.MAIN, PlayMode.AutoPlay))
		assertNull(tour.at(MenuPage.SOUND_FAILURES))
		tour.next()
		assertNull(tour.at(mode = PlayMode.GuidePlay))
		assertEquals(Point.FEATURE, tour.at(MenuPage.MAIN, PlayMode.GuidePlay))
	}

	@Test fun practiceIsNotAskedForWithoutSoundOutput() {
		val tour = tour()
		assertNull(tour.at(outputLost = true))
		assertNull(tour.at(MenuPage.MAIN, outputLost = true))
	}

	@Test fun leavingPracticeForAnotherModeGoesOnToTheNextStep() {
		val tour = tour()
		tour.modeChanged(PlayMode.StepPractice)
		tour.modeChanged(PlayMode.AutoPlay)
		assertEquals(FeatureStep.MODES, tour.step)
	}

	@Test fun aPackWithoutAutoPlaySkipsThePracticeAndTheModes() {
		val tour = tour(all - FeatureStep.PRACTICE - FeatureStep.MODES)
		assertEquals(FeatureStep.LIGHTS, tour.step)
		assertEquals(1 to 5, tour.position)
		assertEquals(Point.OPEN_FOR_FEATURES, tour.at())
	}

	@Test fun anotherScreenGoesOnWhereItWasLeft() {
		tour().apply { next(); next(); next() }
		assertEquals(FeatureStep.HIDE_UI, tour().step)
		assertEquals("The next pack lacks that entry", FeatureStep.CHAINS, tour(listOf(FeatureStep.MODES, FeatureStep.CHAINS)).step)
	}

	@Test fun nothingLeftOnThisScreenLeadsToTheMainScreen() {
		tour().apply { repeat(6) { next() } }
		assertNull(tour(listOf(FeatureStep.HIDE_UI)).step)
		assertEquals(FeatureStep.LIBRARY, guide.tour)
	}

	@Test fun closingItIsForGood() {
		val tour = tour()
		tour.close()
		assertNull(tour.at())
		assertNull(guide.tour)
		assertNull(tour().step)
	}

	@Test fun skippingItLeavesTheMainScreensPart() {
		val tour = FeatureTour(guide).apply { skip() }
		assertNull(tour.step)
		assertEquals(FeatureStep.LIBRARY, guide.tour)
		guide.end()
		tour.skip()
		assertNull("A closed guide came back", guide.tour)
	}

	@Test fun itNeedsTheFirstPlayToBeOver() {
		guide.showAgain()
		assertNull(tour().step)
	}
}
