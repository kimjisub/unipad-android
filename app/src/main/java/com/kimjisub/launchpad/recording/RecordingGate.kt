package com.kimjisub.launchpad.recording

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * The one place that says whether usage, performance and crash records may be made in this process.
 * Everything the app records passes through [record]; [RecordingSwitch] alone moves the state.
 *
 * Until the switch has decided, records wait in memory in their order, so a short wait at the first
 * launch loses neither the crash keys nor an event. Nothing here is written to the device.
 */
class RecordingGate {
	enum class State { WAITING, ON, OFF }

	private val current = MutableStateFlow(State.WAITING)
	private val held = ArrayDeque<() -> Unit>()

	val state: State get() = current.value
	val isOn: Boolean get() = state == State.ON

	/** Runs [write] when recording is on, drops it when off, and keeps it while the switch has not decided. */
	fun record(write: () -> Unit) = synchronized(held) {
		when (state) {
			State.ON -> write()
			State.OFF -> Unit
			State.WAITING -> {
				if (held.size == MAX_HELD) held.removeFirst()
				held.addLast(write)
			}
		}
	}

	fun open() = synchronized(held) {
		current.value = State.ON
		while (held.isNotEmpty()) held.removeFirst()()
	}

	fun close() = synchronized(held) {
		held.clear()
		current.value = State.OFF
	}

	suspend fun awaitDecision(): State = current.first { it != State.WAITING }

	companion object {
		val process = RecordingGate()
		const val MAX_HELD = 200
	}
}
