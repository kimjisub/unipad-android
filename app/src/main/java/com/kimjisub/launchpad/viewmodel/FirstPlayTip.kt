package com.kimjisub.launchpad.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kimjisub.launchpad.manager.FirstPlayGuide
import kotlin.math.abs

/**
 * The play screen's first-pad tip for one screen session, over the guide state in [guide] (none
 * when null). It shows once, when the pack is ready to play, and outlines one pad whose sound is
 * loaded on the current chain (one that also lights, when there is one), or none when no such pad
 * is known. The tip never presses, plays or
 * moves anything itself; it only follows what the person and the pack do.
 */
class FirstPlayTip(private val guide: FirstPlayGuide?) {

	/** A pad by the pack's coordinates: [x] from top to bottom, [y] from left to right. */
	data class Pad(val x: Int, val y: Int)

	var visible by mutableStateOf(false)
		private set

	/** The outlined pad, or null for the general "tap any pad" wording without an outline. */
	var target by mutableStateOf<Pad?>(null)
		private set

	private var recordedShown = false

	/**
	 * The pack is loaded and playable: puts the tip up if the guide still owes it, with [findTarget]
	 * on the current chain. It counts as shown only once its words are drawn ([textDrawn]), so one
	 * that stayed behind the menu or a system window is still owed the next time.
	 */
	fun start(findTarget: () -> Pad?) {
		if (visible || guide?.playTipDue != true) return
		target = findTarget()
		visible = true
	}

	/** The tip's words are on the screen: from now on the guide no longer owes it. */
	fun textDrawn() {
		if (!visible || recordedShown) return
		recordedShown = true
		guide?.playTipShown()
	}

	/** The chain changed: the outline moves to a ready pad of the new chain, or goes. */
	fun chainChanged(findTarget: () -> Pad?) {
		if (visible) target = findTarget()
	}

	/**
	 * A person pressed a pad on the screen or the controller. Only a press that [requestedSound]
	 * folds the tip and counts as a direct press, which ends the first play; a pad without a sound leaves it all as it was.
	 */
	fun padPressed(requestedSound: Boolean) {
		if (!visible || !requestedSound) return
		guide?.directPressRequestedSound()
		fold()
	}

	/** Auto play was turned on: the tip folds and the first play is over, without counting a direct press. */
	fun autoPlayStarted() {
		if (!visible) return
		guide?.firstPlayOver()
		fold()
	}

	/** The tip's close button, or the system back: the guide ends. */
	fun close() {
		guide?.end()
		fold()
	}

	private fun fold() {
		visible = false
		target = null
	}

	companion object {
		/**
		 * The ready pad with the most free screen beside it for the tip's words: the leftmost column
		 * first, then the pad closest to the middle row. A ready pad that also [lights] comes before every ready pad
		 * that does not, so a press shows something even with the sound down; without one, the nearest
		 * ready pad. Null when no pad of the chain has a loaded sound.
		 */
		fun nearestReadyPad(
			rows: Int,
			columns: Int,
			lights: (x: Int, y: Int) -> Boolean = { _, _ -> false },
			ready: (x: Int, y: Int) -> Boolean,
		): Pad? {
			val middle = (rows - 1) / 2.0
			val readyPads = (0 until columns).asSequence().flatMap { y ->
				(0 until rows).sortedBy { x -> abs(x - middle) }.asSequence().map { x -> Pad(x, y) }
			}.filter { ready(it.x, it.y) }
			return readyPads.firstOrNull { lights(it.x, it.y) } ?: readyPads.firstOrNull()
		}
	}
}
