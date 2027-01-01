package com.kimjisub.launchpad.recording

import com.kimjisub.launchpad.tool.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * The one place that says whether usage, performance and crash records may be made in this process.
 * Everything the app records passes through [record]; [RecordingSwitch] alone moves the state.
 *
 * Until the switch has decided, records wait in memory in their order, so a short wait at the first
 * launch loses neither the crash keys nor an event. A wait that outgrows [MAX_HELD] loses its oldest
 * records, but no key's value. Nothing here is written to the device.
 */
class RecordingGate {
	enum class State { WAITING, ON, OFF }

	private class Held(val key: String?, val write: () -> Unit)

	private val current = MutableStateFlow(State.WAITING)
	private val held = ArrayDeque<Held>()

	/** The last value of each key among the records [held] had no more room for; they come before all of it. */
	private val keysBeforeHeld = mutableMapOf<String, Held>()

	val state: State get() = current.value
	val isOn: Boolean get() = state == State.ON

	/**
	 * Runs [write] when recording is on, drops it when off, and keeps it while the switch has not decided.
	 * Name the [key] when [write] sets one: some are set once per process, and every later report needs them.
	 */
	fun record(key: String? = null, write: () -> Unit) = synchronized(held) {
		when (state) {
			State.ON -> write()
			State.OFF -> Unit
			State.WAITING -> {
				if (held.size == MAX_HELD) held.removeFirst().let { if (it.key != null) keysBeforeHeld[it.key] = it }
				held.addLast(Held(key, write))
			}
		}
	}

	fun open() = synchronized(held) {
		current.value = State.ON
		for (record in keysBeforeHeld.values + held) try {
			record.write()
		} catch (e: Exception) {
			// Whoever made the record is long past catching this, and the records after it are still good.
			Log.err("A held record was dropped", e)
		}
		forgetHeld()
	}

	fun close() = synchronized(held) {
		forgetHeld()
		current.value = State.OFF
	}

	private fun forgetHeld() {
		keysBeforeHeld.clear()
		held.clear()
	}

	suspend fun awaitDecision(): State = current.first { it != State.WAITING }

	companion object {
		val process = RecordingGate()
		const val MAX_HELD = 200
	}
}
