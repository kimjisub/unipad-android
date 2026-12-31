package com.kimjisub.launchpad.midi.controller

/**
 * Decides when the play screen lets go of controller input, its lights and the sound it started.
 *
 * Normally the screen lets go once it is paused, or shortly after its window loses focus. Two cases
 * keep them, both for a virtual MIDI device (another app on this phone):
 * - Beside that app in multi-window mode, while the screen is still visible, so pads pressed in the
 *   other window keep playing. Android 7–9 pause the visible window that lost focus; Android 10 and
 *   later keep it resumed but unfocused. This ends when [keepWhileUnfocused] stops being true.
 * - Hidden (that app full screen, Home, lock), while [hidden] keeps playing out of sight. It begins
 *   as the screen pauses, while still visible, as Android requires of the service it starts; on
 *   Android 7–9 a screen paused beside the other app is still in sight, so it begins at the stop,
 *   or when the split ends.
 *   It ends when the screen is shown again, the device goes, or [endHidden] is called.
 * A screen that is closing is never held: the screen shown next takes the device before this one
 * would stop.
 *
 * Events and callbacks belong to the main thread.
 */
internal class ControllerInputHold(
	private val keepWhileUnfocused: () -> Boolean,
	private val target: Target,
	private val hidden: Hidden? = null,
	/** Android 7–9: a window beside the other app is paused once that app has focus. */
	private val pausesBesideOtherApp: Boolean = false,
) {
	interface Target {
		/** Receives input and sends lights; [redraw] when the device's lights may be stale. */
		fun take(redraw: Boolean)

		/** Stops input, the sound it started, and the device's lights. */
		fun release()

		/** The screen's delayed stop for a window left unfocused, as for an ordinary focus loss. */
		fun scheduleUnfocusedStop()

		fun cancelUnfocusedStop()
	}

	/** Playing on while the screen is out of sight. */
	interface Hidden {
		/** Whether input may go on once the screen is hidden: a virtual device is connected. */
		fun allowed(): Boolean

		/** Starts playing on out of sight; false when it could not start. */
		fun begin(): Boolean

		/** Playing on out of sight ended; [outOfSight] when the screen is still stopped. */
		fun end(outOfSight: Boolean)
	}

	private var started = false
	private var resumed = false
	// Only a focus loss the window reported schedules a stop.
	private var focused = true
	private var held = false
	// The focus loss whose delayed stop was skipped for the hold; it is owed once the hold ends.
	private var stopSkipped = false

	/** True between [Hidden.begin] succeeding and [Hidden.end]. */
	var playingHidden = false
		private set

	/** True while input is received: resumed, or paused but kept beside the other app or out of sight. */
	val receiving: Boolean get() = resumed || held

	/** Android 7–9 can show the screen again beside the other app without resuming it (after unlock). */
	fun onStart() {
		started = true
		// Shown again: the screen's own rules apply. Input taken while hidden stays until the resume,
		// with lights that stayed current.
		stopPlayingHidden()
		if (!resumed && !held && keepWhileUnfocused()) {
			held = true
			target.take(redraw = true)
		}
	}

	fun onResume() {
		resumed = true
		stopPlayingHidden()
		val wasHeld = held
		held = false
		target.take(redraw = !wasHeld)
	}

	fun onPause(finishing: Boolean) {
		resumed = false
		target.cancelUnfocusedStop()
		if (!started || finishing) {
			target.release()
			return
		}
		val beside = keepWhileUnfocused()
		if (!(beside && pausesBesideOtherApp)) beginPlayingHidden()
		if (beside || playingHidden) held = true else target.release()
	}

	fun onStop() {
		started = false
		if (!held) return
		// Android 7–9 beside the other app: still visible at the pause. They let a hidden app start the service.
		beginPlayingHidden()
		if (playingHidden) return
		held = false
		target.release()
	}

	fun onFocusChanged(hasFocus: Boolean) {
		focused = hasFocus
		stopSkipped = !hasFocus && (keepWhileUnfocused() || playingHidden)
		if (hasFocus || stopSkipped) target.cancelUnfocusedStop() else target.scheduleUnfocusedStop()
	}

	/** Call when the connection or the multi-window mode changes. */
	fun reevaluate() {
		if (playingHidden) {
			if (hidden?.allowed() != true) endHidden()
			return
		}
		if (keepWhileUnfocused()) {
			// Already unfocused beside the other app when the device connects: its delayed stop is skipped.
			if (resumed && !focused && !stopSkipped) {
				stopSkipped = true
				target.cancelUnfocusedStop()
			}
			return
		}
		if (held) {
			// Android 7–9 end the split for the paused screen before it stops behind the other app:
			// it begins playing out of sight while still in sight. A resume right after ends it.
			if (started && !resumed && pausesBesideOtherApp) beginPlayingHidden()
			if (playingHidden) return
			held = false
			target.release()
		}
		if (stopSkipped) {
			stopSkipped = false
			if (resumed && !focused) target.scheduleUnfocusedStop()
		}
	}

	/**
	 * Ends playing on out of sight (its notification's stop, no input for a while, sound taken by
	 * another app), letting go of input the screen no longer keeps. Nothing when it is not playing.
	 */
	fun endHidden() {
		if (!playingHidden) return
		playingHidden = false
		if (held && !(started && keepWhileUnfocused())) {
			held = false
			target.release()
		}
		hidden?.end(outOfSight = !started)
	}

	private fun beginPlayingHidden() {
		if (playingHidden || hidden?.allowed() != true) return
		playingHidden = hidden.begin()
	}

	private fun stopPlayingHidden() {
		if (!playingHidden) return
		playingHidden = false
		hidden?.end(outOfSight = false)
	}
}
