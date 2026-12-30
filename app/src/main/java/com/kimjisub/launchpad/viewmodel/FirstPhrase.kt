package com.kimjisub.launchpad.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kimjisub.launchpad.manager.FirstPlayGuide

/**
 * The first phrase a new player plays after "Play now": step practice lights the next pad, and this
 * counts the lit pads they pressed until the phrase is over. It takes the place of the first-pad tip,
 * so finishing or closing it ends [guide].
 */
class FirstPhrase(private val guide: FirstPlayGuide?) {
	enum class Stage {
		OFF,

		/** Asked for; the pack's sounds are still being prepared. */
		WAITING,
		PLAYING,
		DONE,
	}

	var stage by mutableStateOf(Stage.OFF)
		private set
	var played by mutableIntStateOf(0)
		private set
	var total by mutableIntStateOf(0)
		private set

	/** The pads step practice lights now: the ones to press next. */
	var next by mutableStateOf(emptyList<FirstPlayTip.Pad>())
		private set

	val playing: Boolean get() = stage == Stage.PLAYING
	val onScreen: Boolean get() = playing || stage == Stage.DONE

	fun request() {
		if (stage == Stage.OFF) stage = Stage.WAITING
	}

	/** Step practice is on and the first pad is lit. */
	fun begin(presses: Int) {
		if (stage != Stage.WAITING) return
		played = 0
		total = presses
		stage = Stage.PLAYING
	}

	/** The phrase cannot be played after all; nothing was shown, so the guide keeps its own tip. */
	fun skip() {
		if (stage == Stage.WAITING) stage = Stage.OFF
	}

	/** A guide light went on or off at [pad]; a null pad is all of them going off. */
	fun guideLight(pad: FirstPlayTip.Pad?, on: Boolean) {
		next = when {
			pad == null -> emptyList()
			on -> next - pad + pad
			else -> next - pad
		}
	}

	/** A lit pad was pressed. True when it was the phrase's last one. */
	fun padPlayed(): Boolean {
		if (!playing) return false
		played++
		if (played < total) return false
		stage = Stage.DONE
		guide?.directPressRequestedSound()
		return true
	}

	/** Practice was turned off (null) or a mode was chosen by hand: the person went on without the phrase. */
	fun modeChanged(mode: PlayMode?) {
		if (playing || mode != null && onScreen) close()
	}

	fun close() {
		if (onScreen) {
			if (played > 0) guide?.directPressRequestedSound() else guide?.end()
		}
		stage = Stage.OFF
	}
}
