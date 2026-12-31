package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.ui.compose.MainTab

/**
 * What the first-play guide on the main screen points at, on the way to a first song: the Store tab, a
 * pack in its list, the chosen pack's download button, then its play button. Nothing remembers how far it
 * came: the step follows from what is there, so it goes on where it was after another tab or a restart.
 */
enum class StoreGuideStep {
	OPEN, PICK, GET, PLAY;

	/** The pack whose panel is open in the Store. */
	data class ChosenPack(val downloaded: Boolean, val failed: Boolean)

	companion object {
		/**
		 * The step to point at, or null for none: a running download shows its own progress and a failed one
		 * its own way on, and once a pack is in the library only playing it is left.
		 */
		fun of(tab: MainTab, chosen: ChosenPack?, downloading: Boolean, libraryEmpty: Boolean): StoreGuideStep? = when {
			downloading -> null
			tab == MainTab.LIBRARY -> OPEN.takeIf { libraryEmpty }
			tab != MainTab.STORE -> null
			!libraryEmpty -> PLAY.takeIf { chosen?.downloaded == true }
			chosen == null -> PICK
			chosen.downloaded || chosen.failed -> null
			else -> GET
		}
	}
}
