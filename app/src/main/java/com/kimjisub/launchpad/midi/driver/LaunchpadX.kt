package com.kimjisub.launchpad.midi.driver

open class LaunchpadX : DriverRef() {
	internal override val receiveCableNumber: Int get() = 1

	companion object {
		internal val circleCode = arrayOf(
			intArrayOf(27, -80, 91),
			intArrayOf(27, -80, 92),
			intArrayOf(27, -80, 93),
			intArrayOf(27, -80, 94),
			intArrayOf(27, -80, 95),
			intArrayOf(27, -80, 96),
			intArrayOf(27, -80, 97),
			intArrayOf(27, -80, 98),
			intArrayOf(27, -80, 89),
			intArrayOf(27, -80, 79),
			intArrayOf(27, -80, 69),
			intArrayOf(27, -80, 59),
			intArrayOf(27, -80, 49),
			intArrayOf(27, -80, 39),
			intArrayOf(27, -80, 29),
			intArrayOf(27, -80, 19),
			intArrayOf(27, -80, 8),
			intArrayOf(27, -80, 7),
			intArrayOf(27, -80, 6),
			intArrayOf(27, -80, 5),
			intArrayOf(27, -80, 4),
			intArrayOf(27, -80, 3),
			intArrayOf(27, -80, 2),
			intArrayOf(27, -80, 1),
			intArrayOf(27, -80, 10),
			intArrayOf(27, -80, 20),
			intArrayOf(27, -80, 30),
			intArrayOf(27, -80, 40),
			intArrayOf(27, -80, 50),
			intArrayOf(27, -80, 60),
			intArrayOf(27, -80, 70),
			intArrayOf(27, -80, 80)
		)
	}

	override fun getInitSysEx(): Pair<List<ByteArray>, Int> {
		return Pair(listOf(
			byteArrayOf(0xF0.toByte(), 0x00, 0x20, 0x29, 0x02, 0x0C, 0x10, 0x00, 0xF7.toByte()),
			byteArrayOf(0xF0.toByte(), 0x00, 0x20, 0x29, 0x02, 0x0C, 0x0E, 0x01, 0xF7.toByte()),
		), 1)
	}

	override fun initialize() {
		val (messages, cable) = getInitSysEx()
		sendRawSignals(messages, cableNumber = cable)
	}

	override fun getSignal(cmd: Int, sig: Int, note: Int, velocity: Int) {
		// Cable 1: 25 is a note-on, 24 a note-off.
		if (cmd == 25 || cmd == 24) {
			// A note-off releases like a note-on with velocity 0, whatever its release velocity.
			val down = cmd == 25 && velocity != 0
			val x = 9 - note / 10
			val y = note % 10
			if (x in 1..8 && y in 1..8)
				onPadTouch(x - 1, y - 1, down, if (down) velocity else 0)
		} else if (cmd == 27 && sig == -80) {
			if (note in 91..98) {
				onFunctionKeyTouch(note - 91, velocity != 0)
			}
			if (note in 19..89 && note % 10 == 9) {
				val c = 9 - note / 10 - 1
				onChainTouch(c, velocity != 0)
				onFunctionKeyTouch(c + 8, velocity != 0)
			}
			if (note in 1..8) {
				onChainTouch(16 - note, velocity != 0)
				onFunctionKeyTouch(24 - note, velocity != 0)
			}
			if (note in 10..80 && note % 10 == 0) {
				onChainTouch(note / 10 + 15, velocity != 0)
				onFunctionKeyTouch(note / 10 + 23, velocity != 0)
			}
		} else {
			onUnknownReceived(cmd, sig, note, velocity)
		}
	}

	override fun sendPadLed(x: Int, y: Int, velocity: Int) {
		// x/y come from the pack's info file (buttonX/buttonY) and are not clamped upstream; an
		// out-of-grid pad would address the ring, or on a 16-note layout put a status byte in a
		// data position.
		if (x !in 0..7 || y !in 0..7) return
		sendSignal(25, -112, 10 * (8 - x) + y + 1, velocity)
	}

	override fun sendChainLed(c: Int, velocity: Int) {
		// getSignal reports chains 0..23 (right column, bottom row, left column)
		if (c in 0..23)
			sendFunctionKeyLed(c + 8, velocity)
	}

	override fun sendFunctionKeyLed(f: Int, velocity: Int) {
		if (f in 0..31)
			sendSignal(circleCode[f][0], circleCode[f][1], circleCode[f][2], velocity)
		// Launchpad X and Mini [MK3] programmer's reference: the logo is CC 99.
		else if (f == LOGO_FUNCTION_KEY)
			sendSignal(27, -80, 99, velocity)
	}


	override fun sendClearLed() {
		for (i in 0..7)
			for (j in 0..7)
				sendPadLed(i, j, 0)
		for (i in 0..LOGO_FUNCTION_KEY)
			sendFunctionKeyLed(i, 0)
	}
}
