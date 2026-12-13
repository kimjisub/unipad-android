package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.ui.compose.FirstPlayTipForm
import com.kimjisub.launchpad.viewmodel.FirstPlayTip.Pad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstPlayTipTest {

	private class MemoryStore : FirstPlayGuide.Store {
		override var install: String? = null
		override var ended = true
		override var storeTipShown = false
		override var playTipShown = false
		override var directPressRequestedSound = false
	}

	private val store = MemoryStore()
	private val guide = FirstPlayGuide(store, tipsOffered = true).apply {
		recordLaunch { false }
		settle(0)
	}

	@Test fun theOutlineGoesToTheReadyPadNearestTheTip() {
		val ready = setOf(Pad(0, 5), Pad(6, 1), Pad(2, 1), Pad(4, 1))
		assertEquals(
			"Leftmost column first, then nearest the middle row",
			Pad(4, 1),
			FirstPlayTip.nearestReadyPad(8, 8) { x, y -> Pad(x, y) in ready },
		)
	}

	/** Chain 1 of the default recommended pack, by 0-based (row, column): sounds, and the pads that also light. */
	private val packSounds = setOf(Pad(0, 0), Pad(0, 1), Pad(1, 0), Pad(2, 7), Pad(3, 0), Pad(3, 4), Pad(3, 5), Pad(3, 6), Pad(4, 7))
	private val packLights = setOf(Pad(0, 1), Pad(2, 7), Pad(3, 4), Pad(3, 5), Pad(3, 6), Pad(4, 7))

	@Test fun aReadyPadThatLightsComesBeforeANearerSilentOne() {
		assertEquals(
			"Row 1 column 2 lights; row 4 column 1 is nearer but shows nothing on a muted phone",
			Pad(0, 1),
			FirstPlayTip.nearestReadyPad(8, 8, lights = { x, y -> Pad(x, y) in packLights }) { x, y -> Pad(x, y) in packSounds },
		)
	}

	@Test fun withoutAnyLightTheNearestReadyPadStaysTheChoice() {
		assertEquals(
			Pad(3, 0),
			FirstPlayTip.nearestReadyPad(8, 8, lights = { _, _ -> false }) { x, y -> Pad(x, y) in packSounds },
		)
	}

	@Test fun aLightWithoutASoundIsNeverOutlined() {
		val ready = setOf(Pad(5, 6))
		val lights = setOf(Pad(3, 0), Pad(4, 1))
		assertEquals(
			Pad(5, 6),
			FirstPlayTip.nearestReadyPad(8, 8, lights = { x, y -> Pad(x, y) in lights }) { x, y -> Pad(x, y) in ready },
		)
		assertNull(FirstPlayTip.nearestReadyPad(8, 8, lights = { x, y -> Pad(x, y) in lights }) { _, _ -> false })
	}

	@Test fun noReadyPadMeansNoOutline() {
		assertNull(FirstPlayTip.nearestReadyPad(8, 8) { _, _ -> false })
	}

	@Test fun theTipShowsOnceAndIsRecordedAsShown() {
		val tip = FirstPlayTip(guide)
		tip.start { Pad(3, 0) }
		assertTrue(tip.visible)
		assertEquals(Pad(3, 0), tip.target)
		assertFalse("Not shown until its words are drawn", store.playTipShown)
		tip.textDrawn()
		assertTrue(store.playTipShown)
		val nextSession = FirstPlayTip(guide)
		nextSession.start { Pad(3, 0) }
		assertFalse("Shown once, it does not come back on its own", nextSession.visible)
	}

	@Test fun aTipWhoseWordsNeverFitIsStillOwedNextTime() {
		val tip = FirstPlayTip(guide)
		tip.start { Pad(3, 0) }
		assertFalse(store.playTipShown)
		val nextSession = FirstPlayTip(guide)
		nextSession.start { Pad(3, 0) }
		assertTrue("The screen had no room for the words, so the tip comes back", nextSession.visible)
	}

	@Test fun anExistingUserGetsNoTip() {
		val existing = FirstPlayGuide(MemoryStore(), tipsOffered = true).apply { recordLaunch { true } }
		val tip = FirstPlayTip(existing)
		tip.start { Pad(0, 0) }
		assertFalse(tip.visible)
		val none = FirstPlayTip(null)
		none.start { Pad(0, 0) }
		assertFalse(none.visible)
	}

	@Test fun aChainChangePicksTheOutlineAgainOrDropsIt() {
		val tip = FirstPlayTip(guide)
		tip.start { Pad(3, 0) }
		tip.chainChanged { Pad(2, 5) }
		assertEquals(Pad(2, 5), tip.target)
		tip.chainChanged { null }
		assertTrue("Without a known pad the general wording stays", tip.visible)
		assertNull(tip.target)
	}

	@Test fun aSilentDirectPressLeavesTheTipAndTheGuide() {
		val tip = FirstPlayTip(guide)
		tip.start { Pad(3, 0) }
		tip.padPressed(requestedSound = false)
		assertTrue(tip.visible)
		assertEquals(Pad(3, 0), tip.target)
		assertTrue(guide.running)
		assertFalse(guide.directPressCounted)
	}

	@Test fun aDirectPressThatRequestsASoundFoldsTheTipEndsAndCounts() {
		val tip = FirstPlayTip(guide)
		tip.start { Pad(3, 0) }
		tip.padPressed(requestedSound = true)
		assertFalse(tip.visible)
		assertNull(tip.target)
		assertFalse(guide.running)
		assertTrue(guide.directPressCounted)
	}

	@Test fun autoPlayFoldsTheTipAndEndsTheGuideWithoutCounting() {
		val tip = FirstPlayTip(guide)
		tip.start { Pad(3, 0) }
		tip.autoPlayStarted()
		assertFalse(tip.visible)
		assertFalse(guide.running)
		assertFalse(guide.directPressCounted)
	}

	@Test fun closeEndsTheGuideWithoutCounting() {
		val tip = FirstPlayTip(guide)
		tip.start { null }
		tip.close()
		assertFalse(tip.visible)
		assertFalse(guide.running)
		assertFalse(guide.directPressCounted)
	}

	@Test fun pressesAfterTheTipFoldedChangeNothing() {
		val tip = FirstPlayTip(guide)
		tip.start { Pad(3, 0) }
		tip.autoPlayStarted()
		tip.padPressed(requestedSound = true)
		assertFalse("Only a press while the tip is up is counted", guide.directPressCounted)
	}

	@Test fun theFullTipWhenItFitsThenTheShortOneThenNone() {
		val full = FirstPlayTipForm.Need(minWidth = 150, height = 200)
		val short = FirstPlayTipForm.Need(minWidth = 60, height = 80)
		assertEquals(FirstPlayTipForm.FULL, FirstPlayTipForm.choose(full, short, maxWidth = 150, maxHeight = 200))
		assertEquals(FirstPlayTipForm.SHORT, FirstPlayTipForm.choose(full.copy(height = 201), short, maxWidth = 150, maxHeight = 200))
		assertEquals(FirstPlayTipForm.NONE, FirstPlayTipForm.choose(full.copy(height = 300), short.copy(height = 201), maxWidth = 150, maxHeight = 200))
	}

	@Test fun aColumnTooNarrowForTheLongestWordFallsBackRatherThanBreakingWords() {
		val full = FirstPlayTipForm.Need(minWidth = 150, height = 200)
		val short = FirstPlayTipForm.Need(minWidth = 60, height = 80)
		assertEquals("Tall enough but a word would break", FirstPlayTipForm.SHORT, FirstPlayTipForm.choose(full, short, maxWidth = 149, maxHeight = 1000))
		assertEquals(FirstPlayTipForm.NONE, FirstPlayTipForm.choose(full, short, maxWidth = 59, maxHeight = 1000))
	}
}
