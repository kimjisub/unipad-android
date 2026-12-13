package com.kimjisub.launchpad.midi

import android.os.SystemClock

/** Observed facts for one connection. These never select a driver or send MIDI. */
data class MidiConnectionStatus(
	val sessionId: Int? = null,
	val deviceName: String = "",
	val phase: Phase = Phase.NONE,
	val manuallyChosen: Boolean = false,
	val firmware: String? = null,
	val modelUnknown: Boolean = false,
	val padActive: Boolean = false,
) {
	enum class Phase { NONE, PERMISSION, WAITING, WAITING_LONG, INPUT, DISCONNECTED }

	val connected: Boolean
		get() = phase == Phase.WAITING || phase == Phase.WAITING_LONG || phase == Phase.INPUT
}

/** The input path keeps the input state and a short pulse for each accepted pad press. */
internal class MidiInputObservation(private val connectedAt: Long) {
	@Volatile private var lastPadAt: Long? = null

	fun pad(x: Int, y: Int) {
		if (x in 0..7 && y in 0..7) lastPadAt = SystemClock.elapsedRealtime()
	}

	fun active(now: Long): Boolean = lastPadAt?.let { now - it in 0 until 350 } ?: false

	fun phase(now: Long): MidiConnectionStatus.Phase = when {
		lastPadAt != null -> MidiConnectionStatus.Phase.INPUT
		now - connectedAt >= 20_000 -> MidiConnectionStatus.Phase.WAITING_LONG
		else -> MidiConnectionStatus.Phase.WAITING
	}
}
