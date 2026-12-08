package com.kimjisub.launchpad.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * "All sounds are ready", which only screen readers hear: told once for each preparation of the pack's
 * sounds, for a few seconds, while no other guidance is being told.
 *
 * It belongs to the view model, which prepares the sounds: a screen recreated around the same view model
 * (a rotation) does not tell it again, while a pack opened again after the process ended prepares its
 * sounds from the start and tells it again.
 */
class SoundReadyNotice {
	/** It was told for this preparation; nothing tells it a second time. */
	var told = false
		private set

	/** The sentence is what the announcer holds now. */
	var speaking by mutableStateOf(false)
		private set

	/**
	 * Starts telling it once every sound is ready and no other guidance is shown. Returns whether it
	 * started; the caller ends it with [end] after a few seconds, or as soon as other guidance appears.
	 *
	 * Guidance shown at the moment every sound becomes ready decides by how long it stays:
	 * - [lastingGuidance] (auto play's line, a lost output) stays until the person acts, maybe minutes;
	 *   it takes this sentence's turn, which is not told when it goes, as the news would be old then.
	 * - [passingGuidance] (a press notice, gone within seconds, or a release notice, gone once the finger
	 *   lifts) ends with the person's own press; the sentence waits for it and is told once it has gone.
	 */
	fun begin(allReady: Boolean, lastingGuidance: Boolean = false, passingGuidance: Boolean = false): Boolean {
		if (!allReady || told) return false
		if (lastingGuidance) {
			told = true
			return false
		}
		if (passingGuidance) return false
		told = true
		speaking = true
		return true
	}

	/** Stops holding the sentence. Other guidance that came and went does not bring it back. */
	fun end() {
		speaking = false
	}
}
