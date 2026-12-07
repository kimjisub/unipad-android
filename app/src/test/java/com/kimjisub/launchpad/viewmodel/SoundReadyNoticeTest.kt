package com.kimjisub.launchpad.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

/** "All sounds are ready" is told once, for a few seconds, and not over or after other guidance. */
class SoundReadyNoticeTest {
	private val notice = SoundReadyNotice()

	@Test
	fun waitsUntilEverySoundIsReady() {
		assertEquals(false, notice.begin(allReady = false, otherGuidance = false))
		assertEquals(false, notice.speaking)
		assertEquals(true, notice.begin(allReady = true, otherGuidance = false))
		assertEquals(true, notice.speaking)
	}

	@Test
	fun ending_stopsHoldingTheSentence() {
		notice.begin(allReady = true, otherGuidance = false)
		notice.end()
		assertEquals(false, notice.speaking)
	}

	@Test
	fun otherGuidanceThatComesAndGoes_doesNotBringItBack() {
		notice.begin(allReady = true, otherGuidance = false)
		// Other guidance appears: the screen ends the sentence at once.
		notice.end()
		assertEquals(false, notice.begin(allReady = true, otherGuidance = true))
		// It goes again.
		assertEquals(false, notice.begin(allReady = true, otherGuidance = false))
		assertEquals(false, notice.speaking)
	}

	@Test
	fun guidanceShownWhenEverySoundIsReady_takesItsTurn() {
		// Auto play's "ready, press play" is shown when the last sound is prepared…
		assertEquals(false, notice.begin(allReady = true, otherGuidance = true))
		assertEquals(true, notice.told)
		// …and minutes later play is pressed and it goes: the old news is not told then.
		assertEquals(false, notice.begin(allReady = true, otherGuidance = false))
		assertEquals(false, notice.speaking)
	}
}
