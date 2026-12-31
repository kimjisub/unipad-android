package com.kimjisub.launchpad.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.unipack.runner.AutoPlayRunner
import com.kimjisub.launchpad.unipack.struct.AutoPlay

/**
 * The first phrase of a new player's first pack: step practice lights the next pad, and this counts the
 * lit pads they pressed until the phrase is over. It takes the place of the first-pad tip: after it, or when
 * the person goes on without it, the tour is next, and closing it ends [guide].
 */
class FirstPhrase(private val guide: FirstPlayGuide?) {
	enum class Stage { OFF, PLAYING, DONE }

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
	val onScreen: Boolean get() = stage != Stage.OFF

	/** Step practice is on and lights the first pad. */
	fun begin(presses: Int) {
		if (stage != Stage.OFF) return
		played = 0
		total = presses
		stage = Stage.PLAYING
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
		if (playing || mode != null && onScreen) leave()
	}

	/** The phrase goes without being closed: the person did something else, or left the screen. */
	fun leave() {
		if (playing) {
			if (played > 0) guide?.directPressRequestedSound() else guide?.firstPlayOver()
		}
		stage = Stage.OFF
	}

	/** The close button and Back: the whole guide ends. */
	fun close() {
		val shown = onScreen
		leave()
		if (shown) guide?.end()
	}

	companion object {
		private const val MAX_PRESSES = 12

		/** Fewer than this is no phrase; the pack gets the first-pad tip. */
		const val MIN_PRESSES = 4

		/**
		 * How many presses [song] opens with, up to [MAX_PRESSES], that step practice asks for one pad at a
		 * time, on [chain], each on a pad whose sound is [ready]. It stops before the first chord, chain
		 * change or silent pad, so a phrase this long never asks for two pads or another button.
		 */
		fun openingPresses(song: List<AutoPlay.Element>, chain: Int, ready: (x: Int, y: Int) -> Boolean): Int {
			var presses = 0
			var last: FirstPlayTip.Pad? = null
			var sinceLastMs = 0L
			for (element in song) when (element) {
				is AutoPlay.Element.Delay -> sinceLastMs += element.delay
				is AutoPlay.Element.On -> {
					val pad = FirstPlayTip.Pad(element.x, element.y)
					if (last != null && sinceLastMs < AutoPlayRunner.STEP_GROUP_THRESHOLD_MS) {
						if (pad != last) return presses - 1
						continue
					}
					if (presses == MAX_PRESSES || element.currChain != chain || !ready(pad.x, pad.y)) return presses
					presses++
					last = pad
					sinceLastMs = 0
				}
				is AutoPlay.Element.Off, is AutoPlay.Element.Chain -> {}
			}
			return presses
		}
	}
}
