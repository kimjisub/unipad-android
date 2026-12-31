package com.kimjisub.launchpad.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kimjisub.launchpad.manager.FeatureStep
import com.kimjisub.launchpad.manager.FirstPlayGuide

/**
 * The play screen's part of the tour that follows the first play: step practice, turned on and off by the
 * person, then what the menu's other entries do, one after another. It turns nothing on or off itself.
 * Where it is, is kept in [guide], so another pack or a restart goes on from there.
 */
class FeatureTour(private val guide: FirstPlayGuide?) {
	/** What the guide points at now. */
	enum class Point {
		/** The menu button, on the way to step practice. */
		OPEN_FOR_PRACTICE,
		CHOOSE_PRACTICE,
		/** The lit pads, until [PRACTICE_PRESSES] of them were pressed. */
		PRESS,
		/** The menu button, on the way to turning practice off. */
		OPEN_TO_STOP,
		STOP_PRACTICE,
		/** The menu button, on the way to the other entries. */
		OPEN_FOR_FEATURES,
		/** What [step] is about. */
		FEATURE,
	}

	/** The step on this screen, or null while there is none. */
	var step by mutableStateOf<FeatureStep?>(null)
		private set

	/** Lit pads pressed since the person turned step practice on. */
	var played by mutableIntStateOf(0)
		private set
	private var practising by mutableStateOf(false)
	private var available = emptyList<FeatureStep>()

	/** The place of [step] among the explained entries of this pack, from 1, and how many there are. */
	val position: Pair<Int, Int>
		get() = available.filter { it != FeatureStep.PRACTICE }.let { it.indexOf(step) + 1 to it.size }
	val isLast: Boolean get() = step == available.lastOrNull()

	/** Step practice the person turned on for the tour is on: it makes no sound by itself. */
	val inPractice: Boolean get() = step == FeatureStep.PRACTICE && practising

	/** The first play is over: goes on where the tour was, at the first step [offered] by this pack from there. */
	fun start(offered: List<FeatureStep>) {
		val saved = guide?.tour
		if (step != null || saved == null || saved.onMainScreen) return
		available = offered
		goTo(offered.firstOrNull { it >= saved })
	}

	/** The person read about [step]. */
	fun next() {
		val now = step ?: return
		goTo(available.firstOrNull { it > now })
	}

	/** "Keep playing" instead of the tour: only the main screen's part is left. */
	fun skip() {
		if (guide?.tour != null) goTo(null)
	}

	/** The close button and Back: the tour is over for good. */
	fun close() {
		step = null
		guide?.end()
	}

	/** The person, or the end of the song, changed the play mode to [mode]. */
	fun modeChanged(mode: PlayMode) {
		if (step != FeatureStep.PRACTICE) return
		if (mode == PlayMode.StepPractice) {
			practising = true
			played = 0
		} else if (practising) next()
	}

	/** Step practice's lit pad was pressed. */
	fun padPlayed() {
		if (inPractice && played < PRACTICE_PRESSES) played++
	}

	/** Without a further step here the main screen's part is next. */
	private fun goTo(next: FeatureStep?) {
		practising = false
		step = next
		guide?.tour = next ?: FeatureStep.LIBRARY
	}

	/**
	 * What to point at, following from what is on the screen, or null for nothing: while another mode plays
	 * the tour waits. [menu] is the open menu's page. Without sound output ([outputLost]) practice cannot start.
	 */
	fun point(menu: PlayActivityViewModel.MenuPage?, mode: PlayMode, outputLost: Boolean): Point? {
		val step = step ?: return null
		if (menu != null && menu != PlayActivityViewModel.MenuPage.MAIN) return null
		val open = menu != null
		if (step != FeatureStep.PRACTICE) return when {
			open != (step == FeatureStep.CHAINS) -> if (open || mode == PlayMode.None) Point.FEATURE else null
			open || mode != PlayMode.None -> null
			else -> Point.OPEN_FOR_FEATURES
		}
		if (practising && mode == PlayMode.StepPractice) return when {
			open -> Point.STOP_PRACTICE
			played < PRACTICE_PRESSES -> Point.PRESS
			else -> Point.OPEN_TO_STOP
		}
		return when {
			outputLost || mode == PlayMode.StepPractice -> null
			open -> Point.CHOOSE_PRACTICE
			mode == PlayMode.None -> Point.OPEN_FOR_PRACTICE
			else -> null
		}
	}

	companion object {
		const val PRACTICE_PRESSES = 4
	}
}
