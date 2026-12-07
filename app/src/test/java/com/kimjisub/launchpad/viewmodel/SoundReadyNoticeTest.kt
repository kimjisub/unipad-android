package com.kimjisub.launchpad.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

/** "All sounds are ready" is told once, for a few seconds, and not over or after other guidance. */
class SoundReadyNoticeTest {
	private val notice = SoundReadyNotice()

	@Test
	fun waitsUntilEverySoundIsReady() {
		assertEquals(false, notice.begin(allReady = false))
		assertEquals(false, notice.speaking)
		assertEquals(true, notice.begin(allReady = true))
		assertEquals(true, notice.speaking)
	}

	@Test
	fun ending_stopsHoldingTheSentence() {
		notice.begin(allReady = true)
		notice.end()
		assertEquals(false, notice.speaking)
	}

	@Test
	fun otherGuidanceThatComesAndGoes_doesNotBringItBack() {
		notice.begin(allReady = true)
		// Other guidance appears: the screen ends the sentence at once.
		notice.end()
		assertEquals(false, notice.begin(allReady = true, passingGuidance = true))
		// It goes again.
		assertEquals(false, notice.begin(allReady = true))
		assertEquals(false, notice.speaking)
	}

	@Test
	fun lastingGuidanceShownWhenEverySoundIsReady_takesItsTurn() {
		// Auto play's "ready, press play" is shown when the last sound is prepared…
		assertEquals(false, notice.begin(allReady = true, lastingGuidance = true))
		assertEquals(true, notice.told)
		// …and minutes later play is pressed and it goes: the old news is not told then.
		assertEquals(false, notice.begin(allReady = true))
		assertEquals(false, notice.speaking)
	}

	@Test
	fun passingGuidanceShownWhenEverySoundIsReady_isWaitedFor() {
		// A pad pressed just before the last sound is prepared shows "still preparing" for three seconds…
		assertEquals(false, notice.begin(allReady = true, passingGuidance = true))
		assertEquals(false, notice.told)
		// …and once it goes the sentence is told, once.
		assertEquals(true, notice.begin(allReady = true))
		assertEquals(true, notice.speaking)
		notice.end()
		assertEquals(false, notice.begin(allReady = true))
	}

	@Test
	fun lastingGuidanceUnderAPassingNotice_stillTakesItsTurn() {
		// A press notice stands in for auto play's line while it lasts; the line under it still counts.
		assertEquals(false, notice.begin(allReady = true, lastingGuidance = true, passingGuidance = true))
		assertEquals(false, notice.begin(allReady = true, lastingGuidance = true))
		assertEquals(false, notice.begin(allReady = true))
	}
}
