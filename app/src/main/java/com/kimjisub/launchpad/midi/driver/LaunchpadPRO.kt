package com.kimjisub.launchpad.midi.driver

import com.kimjisub.launchpad.tool.Log

class LaunchpadPRO : DriverRef() {
	companion object {
		internal val circleCode = arrayOf(
			intArrayOf(11, -80, 91),
			intArrayOf(11, -80, 92),
			intArrayOf(11, -80, 93),
			intArrayOf(11, -80, 94),
			intArrayOf(11, -80, 95),
			intArrayOf(11, -80, 96),
			intArrayOf(11, -80, 97),
			intArrayOf(11, -80, 98),
			intArrayOf(11, -80, 89),
			intArrayOf(11, -80, 79),
			intArrayOf(11, -80, 69),
			intArrayOf(11, -80, 59),
			intArrayOf(11, -80, 49),
			intArrayOf(11, -80, 39),
			intArrayOf(11, -80, 29),
			intArrayOf(11, -80, 19),
			intArrayOf(11, -80, 8),
			intArrayOf(11, -80, 7),
			intArrayOf(11, -80, 6),
			intArrayOf(11, -80, 5),
			intArrayOf(11, -80, 4),
			intArrayOf(11, -80, 3),
			intArrayOf(11, -80, 2),
			intArrayOf(11, -80, 1),
			intArrayOf(11, -80, 10),
			intArrayOf(11, -80, 20),
			intArrayOf(11, -80, 30),
			intArrayOf(11, -80, 40),
			intArrayOf(11, -80, 50),
			intArrayOf(11, -80, 60),
			intArrayOf(11, -80, 70),
			intArrayOf(11, -80, 80)
		)
	}

	override fun getInitSysEx(): Pair<List<ByteArray>, Int> {
		// Launchpad Pro (original, PID 81~96) uses SysEx header 02 10
		// 1) Live/Ableton mode (0x21 0x00) — launchpad.py uses this for pad control
		// 2) Session layout (0x22 0x00) — note mapping: 81-89, 71-79, ... 11-19
		return Pair(listOf(
			byteArrayOf(0xF0.toByte(), 0x00, 0x20, 0x29, 0x02, 0x10, 0x21, 0x00, 0xF7.toByte()),
			byteArrayOf(0xF0.toByte(), 0x00, 0x20, 0x29, 0x02, 0x10, 0x22, 0x00, 0xF7.toByte()),
		), 0)
	}

	override fun initialize() {
		val (messages, _) = getInitSysEx()
		// Send to all cables (0 and 1) to ensure the correct port receives the SysEx
		for (cable in 0..1) {
			sendRawSignals(messages, cableNumber = cable)
		}
	}

	override fun getSignal(cmd: Int, sig: Int, note: Int, velocity: Int) {
		if (cmd == 9 || cmd == 8) {
			// A note-off releases like a note-on with velocity 0, whatever its release velocity.
			val down = cmd == 9 && velocity != 0
			val x = 9 - note / 10
			val y = note % 10
			// Notes 91..98 (x = 0) are the top row and would map to pad row -1 (same as #52 in MK2).
			if (x in 1..8 && y in 1..8)
				onPadTouch(x - 1, y - 1, down, if (down) velocity else 0)
		} else if (cmd == 11 && sig == -80) {
			if (note in 91..98) {
				onFunctionKeyTouch(note - 91, velocity != 0)
			}
			if (note in 19..89 && note % 10 == 9) {
				val c = 9 - note / 10 - 1
				onChainTouch(c, velocity != 0)
				onFunctionKeyTouch(c + 8, velocity != 0)
			}
			if (note in 1..8) {
				onChainTouch(8 - note + 16 - 8, velocity != 0)
				onFunctionKeyTouch(8 - note + 16, velocity != 0)
			}
			if (note in 10..80 && note % 10 == 0) {
				onChainTouch(note / 10 - 1 + 24 - 8, velocity != 0)
				onFunctionKeyTouch(note / 10 - 1 + 24, velocity != 0)
			}
		} else {
			onUnknownReceived(cmd, sig, note, velocity)
			if (cmd == 7 && sig == 46 && note == 0 && velocity == -9)
				Log.midiDetail("PRO > Live Mode")
			else if (cmd == 23 && sig == 47 && note == 0 && velocity == -9)
				Log.midiDetail("PRO > Note Mode")
			else if (cmd == 23 && sig == 47 && note == 1 && velocity == -9)
				Log.midiDetail("PRO > Drum Mode")
			else if (cmd == 23 && sig == 47 && note == 2 && velocity == -9)
				Log.midiDetail("PRO > Fade Mode")
			else if (cmd == 23 && sig == 47 && note == 3 && velocity == -9)
				Log.midiDetail("PRO > Programmer Mode")
		}
	}

	override fun sendPadLed(x: Int, y: Int, velocity: Int) {
		// x/y come from the pack's info file (buttonX/buttonY) and are not clamped upstream; an
		// out-of-grid pad would address the ring, or on a 16-note layout put a status byte in a
		// data position.
		if (x !in 0..7 || y !in 0..7) return
		sendSignal(9, -112, 10 * (8 - x) + y + 1, velocity)
	}

	override fun sendChainLed(c: Int, velocity: Int) {
		// getSignal reports chains 0..23 (right column, bottom row, left column)
		if (c in 0..23)
			sendFunctionKeyLed(c + 8, velocity)
	}

	override fun sendFunctionKeyLed(f: Int, velocity: Int) {
		if (f in 0..31)
			sendSignal(circleCode[f][0], circleCode[f][1], circleCode[f][2], velocity)
		// Launchpad Pro programmer's reference: the side LED is index 99 (63h), reachable only by the
		// "light LED" SysEx.
		else if (f == LOGO_FUNCTION_KEY)
			sendSysExInOrder(
				byteArrayOf(0xF0.toByte(), 0x00, 0x20, 0x29, 0x02, 0x10, 0x0A, 0x63, velocity.coerceIn(0, 127).toByte(), 0xF7.toByte())
			)
	}


	override fun sendClearLed() {
		for (i in 0..7)
			for (j in 0..7)
				sendPadLed(i, j, 0)
		for (i in 0..LOGO_FUNCTION_KEY)
			sendFunctionKeyLed(i, 0)
	}
}