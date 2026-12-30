package com.kimjisub.launchpad.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kimjisub.launchpad.manager.FirstPlayGuide

/**
 * The first-play guide during one visit to the Store. Only a visit from the empty pack list's
 * store button (`fromGuide`) shows it, and only the first time. That button is on the empty list
 * only, so such a visit starts with no packs. It points at the list, then at the chosen pack's
 * download button, then at its play button.
 *
 * [restored] is whether it ran before the screen was recreated; null on a new visit.
 */
class StoreGuideVisit(private val guide: FirstPlayGuide, fromGuide: Boolean, restored: Boolean? = null) {
	/** What the guide points at. */
	enum class Step { PICK, GET, PLAY }

	/** The pack whose panel is open. */
	data class ChosenPack(val downloaded: Boolean, val failed: Boolean)

	var active by mutableStateOf(restored ?: (fromGuide && guide.storeTipDue(packCount = 0)))
		private set

	init {
		// Counted as shown once it is on screen, so leaving the Store at once does not bring it back.
		if (restored == null && active) guide.storeTipShown()
	}

	/**
	 * The step to point at, or null for none: a running download shows its own progress and a failed one
	 * its own way on, and once a pack is in the library only playing it is left.
	 */
	fun step(chosen: ChosenPack?, downloading: Boolean, libraryEmpty: Boolean): Step? = when {
		!active || downloading -> null
		!libraryEmpty -> Step.PLAY.takeIf { chosen?.downloaded == true }
		chosen == null -> Step.PICK
		chosen.downloaded || chosen.failed -> null
		else -> Step.GET
	}

	/** The person went on to another tab or to the received pack; the guide goes on in the play screen. */
	fun leave() {
		active = false
	}

	/** Closing it ends the whole guide, so the play screen's tip does not show either. A running download goes on. */
	fun close() {
		guide.end()
		active = false
	}
}
