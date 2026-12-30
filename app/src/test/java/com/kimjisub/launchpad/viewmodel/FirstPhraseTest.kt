package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.viewmodel.FirstPhrase.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The first phrase counts lit pads to its end, and ends the first-play guide however it is left. */
class FirstPhraseTest {
	private class MemoryStore : FirstPlayGuide.Store {
		override var install: String? = FirstPlayGuide.INSTALL_NEW
		override var ended = false
		override var storeTipShown = false
		override var playTipShown = false
		override var directPressRequestedSound = false
	}

	private val guide = FirstPlayGuide(MemoryStore())
	private val phrase = FirstPhrase(guide)

	private fun playing(presses: Int = 3) = phrase.apply { request(); begin(presses) }

	@Test fun thePhraseIsDoneAtItsLastPressAndEndsTheGuide() {
		playing()
		assertFalse(phrase.padPlayed())
		assertFalse(phrase.padPlayed())
		assertEquals(2, phrase.played)
		assertTrue(guide.running)
		assertTrue(phrase.padPlayed())
		assertEquals(Stage.DONE, phrase.stage)
		assertFalse(guide.running)
		assertTrue(guide.directPressCounted)
		assertFalse("Presses after the end are free play", phrase.padPlayed())
		assertEquals(3, phrase.played)
	}

	@Test fun theNextPadsFollowTheGuideLights() {
		val first = FirstPlayTip.Pad(1, 2)
		val second = FirstPlayTip.Pad(3, 4)
		phrase.guideLight(first, on = true)
		phrase.guideLight(second, on = true)
		phrase.guideLight(second, on = true)
		assertEquals(listOf(first, second), phrase.next)
		phrase.guideLight(first, on = false)
		assertEquals(listOf(second), phrase.next)
		phrase.guideLight(null, on = false)
		assertEquals(emptyList<FirstPlayTip.Pad>(), phrase.next)
	}

	@Test fun itBeginsOnlyWhenAskedFor() {
		phrase.begin(3)
		assertEquals(Stage.OFF, phrase.stage)
		assertFalse(phrase.padPlayed())
	}

	@Test fun closingEndsTheGuideAndCountsAPressOnlyIfThereWasOne() {
		playing().close()
		assertEquals(Stage.OFF, phrase.stage)
		assertFalse(guide.running)
		assertFalse(guide.directPressCounted)
	}

	@Test fun closingAfterAPressCountsIt() {
		playing().padPlayed()
		phrase.close()
		assertTrue(guide.directPressCounted)
	}

	@Test fun aPhraseThatNeverBeganLeavesTheGuideItsTip() {
		phrase.request()
		phrase.skip()
		assertEquals(Stage.OFF, phrase.stage)
		phrase.request()
		phrase.close()
		assertTrue(guide.playTipDue)
	}

	@Test fun turningPracticeOffClosesARunningPhraseButKeepsTheFinishedOne() {
		playing().modeChanged(null)
		assertEquals(Stage.OFF, phrase.stage)
		playing(presses = 1).padPlayed()
		phrase.modeChanged(null)
		assertEquals(Stage.DONE, phrase.stage)
		phrase.modeChanged(PlayMode.AutoPlay)
		assertEquals(Stage.OFF, phrase.stage)
	}
}
