package com.kimjisub.launchpad.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kimjisub.launchpad.manager.FirstPlayGuide

/**
 * The first-play guide during one visit to the Store. Only a visit from the empty pack list's
 * "get a pack" button (`fromGuide`) shows the pick-a-song tip, and only the first time; the guide's
 * steps stay on the pack card for that visit while the guide runs. That button is on the empty list
 * only, so such a visit starts with no packs.
 *
 * [restoredTip] is the tip's visibility saved before the screen was recreated; null on a new visit.
 */
class StoreGuideVisit(private val guide: FirstPlayGuide, fromGuide: Boolean, restoredTip: Boolean? = null) {

	var tipVisible by mutableStateOf(restoredTip ?: (fromGuide && guide.storeTipDue(packCount = 0)))
		private set

	var stepsVisible by mutableStateOf(fromGuide && guide.progressVisible)
		private set

	init {
		// Counted as shown once it is on screen, so leaving the Store at once does not bring it back.
		if (restoredTip == null && tipVisible) guide.storeTipShown()
	}

	/** A pack's card takes the tip's place for the rest of the visit; the guide goes on to the play screen. */
	fun onPackPicked() {
		tipVisible = false
	}

	/** "Hide tip" ends the whole guide, so the play screen's tip does not show either. A running download goes on. */
	fun hide() {
		guide.end()
		tipVisible = false
		stepsVisible = false
	}
}
