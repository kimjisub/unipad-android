package com.kimjisub.launchpad.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The store pack a new player is handed: its store [code], what it is called and weighs, and how many
 * presses of its auto play make the first phrase.
 */
data class StarterPack(val code: String, val title: String, val megabytes: Int, val phrasePresses: Int)

/**
 * The pack "Play now" receives; this line alone changes it. A good one starts with single presses on
 * one chain, sounds at once, and has lights that neither stay on nor reach the next pad to press.
 */
val FirstPlayPack = StarterPack(code = "_Spectre", title = "Alan Walker - Spectre", megabytes = 18, phrasePresses = 12)

/**
 * "Play now" on the empty library: from the press until the play screen opens. It opens only for a
 * person still looking at the empty library when the pack is ready ([watched]); for anyone who left,
 * the pack just waits in the library.
 */
class PlayNow {
	sealed interface State {
		data object Idle : State

		/** The pack is on its way; [fraction] is null while its size is unknown or it is being unpacked. */
		data class Receiving(val fraction: Float?) : State
		data object Failed : State

		/** Installed under the person's eyes: the play screen is to open once. */
		data class Ready(val path: String) : State

		/** The play screen is opening; the empty library stays behind it until it is back in front. */
		data object Opening : State
	}

	var state by mutableStateOf<State>(State.Idle)
		private set

	/** The empty library is in front with nothing over it. Leaving also drops an opening that has not begun. */
	var watched = false
		set(value) {
			field = value
			if (!value && state is State.Ready) state = State.Idle
		}

	val receiving: Boolean get() = state is State.Receiving

	/** The play screen is about to cover the empty library. */
	val opening: Boolean get() = state is State.Ready || state == State.Opening

	/** True when the pack is to be fetched now; a second press changes nothing. */
	fun start(online: Boolean): Boolean {
		if (receiving || opening) return false
		state = if (online) State.Receiving(null) else State.Failed
		return online
	}

	fun progress(fraction: Float?) {
		if (receiving) state = State.Receiving(fraction)
	}

	fun installed(path: String) {
		if (receiving) state = if (watched) State.Ready(path) else State.Idle
	}

	fun failed() {
		if (receiving) state = State.Failed
	}

	/** True when something was on its way and is to be stopped. */
	fun cancel(): Boolean {
		if (!receiving) return false
		state = State.Idle
		return true
	}

	/** The pack to open now, handed out once. */
	fun takeReady(): String? {
		val path = (state as? State.Ready)?.path ?: return null
		state = State.Opening
		return path
	}

	/** The main screen is in front again. */
	fun returned() {
		if (state == State.Opening) state = State.Idle
	}
}
