package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.manager.FeatureStep
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.unipack.struct.AutoPlay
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
		override var playTipShown = false
		override var directPressRequestedSound = false
		override var tour: String? = null
	}

	private val guide = FirstPlayGuide(MemoryStore())
	private val phrase = FirstPhrase(guide)

	private fun playing(presses: Int = 3) = phrase.apply { begin(presses) }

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

	@Test fun closingLeavesNoTourAndGoingOnWithoutItDoes() {
		playing().close()
		assertEquals(null, guide.tour)
		guide.showAgain()
		playing().leave()
		assertFalse(guide.directPressCounted)
		assertEquals(FeatureStep.PRACTICE, guide.tour)
	}

	@Test fun aPhraseThatNeverBeganLeavesTheGuideItsTip() {
		assertFalse(phrase.padPlayed())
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

	/** A song written as "x,y" presses on chain 0 (or "x,y@chain") and delays in ms. */
	private fun song(text: String) = text.split(' ').map { word ->
		if (',' !in word) AutoPlay.Element.Delay(word.toInt())
		else word.split(',', '@').map(String::toInt).let { AutoPlay.Element.On(it[0], it[1], it.getOrElse(2) { 0 }, 0) }
	}

	private fun presses(text: String, ready: (Int, Int) -> Boolean = { _, _ -> true }) = FirstPhrase.openingPresses(song(text), chain = 0, ready)

	@Test fun aSongOfSinglePressesGivesAPhraseOfTwelve() {
		assertEquals(12, presses((1..30).joinToString(" ") { "${it % 8},0 200" }))
		assertEquals("a shorter song is the whole phrase", 5, presses("100 0,0 200 1,0 200 0,0 200 2,0 200 3,0"))
		assertEquals(0, FirstPhrase.openingPresses(emptyList(), 0) { _, _ -> true })
	}

	@Test fun itStopsBeforeAChord() {
		assertEquals(2, presses("0,0 200 1,0 200 2,0 3,0 200 4,0 200"))
		assertEquals("pads 49 ms apart are lit together", 1, presses("0,0 200 1,0 49 2,0 200 3,0"))
		assertEquals("pads 50 ms apart are lit in turn", 3, presses("0,0 200 1,0 50 2,0"))
		assertEquals("a chord right after the twelfth press", 11, presses((1..12).joinToString(" ") { "${it % 8},0 200" }.removeSuffix(" 200") + " 7,7"))
		assertEquals("a quick repeat of one pad is one press", 2, presses("0,0 20 0,0 200 1,0"))
	}

	@Test fun itStopsBeforeAnotherChainAndASilentPad() {
		assertEquals(2, presses("0,0 200 1,0 200 2,0@1 200 3,0"))
		assertEquals("the song opens on another chain", 0, presses("0,0@1 200 1,0@1"))
		assertEquals(1, presses("0,0 200 1,0 200 2,0") { x, _ -> x != 1 })
	}
}
