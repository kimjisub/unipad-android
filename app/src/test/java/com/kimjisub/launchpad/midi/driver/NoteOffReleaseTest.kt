package com.kimjisub.launchpad.midi.driver

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A pad is released by a standard note-off as well as by a note-on with velocity 0, whatever the
 * note-off's release velocity. The USB receive path hands each USB-MIDI packet to the driver as it
 * came, so the driver itself has to treat the note-off code index number as a release.
 */
class NoteOffReleaseTest {

	private class Events : DriverRef.OnReceiveSignalListener {
		val events = mutableListOf<String>()
		override fun onReceived(cmd: Int, sig: Int, note: Int, velocity: Int) {}
		override fun onUnknownReceived(cmd: Int, sig: Int, note: Int, velocity: Int) {}
		override fun onPadTouch(x: Int, y: Int, upDown: Boolean, velocity: Int) {
			events += "pad $x,$y ${if (upDown) "down $velocity" else "up $velocity"}"
		}
		override fun onChainTouch(c: Int, upDown: Boolean) {
			events += "chain $c ${if (upDown) "down" else "up"}"
		}
		override fun onFunctionKeyTouch(f: Int, upDown: Boolean) {
			events += "fn $f ${if (upDown) "down" else "up"}"
		}
	}

	/** [note] is the top-left pad of the model; [cable] is the USB-MIDI cable its pads arrive on. */
	private data class Model(val name: String, val create: () -> DriverRef, val note: Int, val cable: Int)

	private val models = listOf(
		Model("S", ::LaunchpadS, note = 0x00, cable = 0),
		Model("MK2", ::LaunchpadMK2, note = 81, cable = 0),
		Model("PRO", ::LaunchpadPRO, note = 81, cable = 0),
		Model("MK3", ::LaunchpadMK3, note = 81, cable = 0),
		Model("X", ::LaunchpadX, note = 81, cable = 1),
		Model("MiniMK3", ::LaunchpadMiniMK3, note = 81, cable = 1),
	)

	private fun run(model: Model, vararg packets: IntArray): List<String> {
		val events = Events()
		val driver = model.create().setOnGetSignalListener(events)
		for (p in packets) driver.getSignal(p[0], p[1], p[2], p[3])
		return events.events
	}

	private fun noteOn(cable: Int, note: Int, velocity: Int) =
		intArrayOf((cable shl 4) or 0x9, 0x90.toByte().toInt(), note, velocity)

	private fun noteOff(cable: Int, note: Int, velocity: Int) =
		intArrayOf((cable shl 4) or 0x8, 0x80.toByte().toInt(), note, velocity)

	@Test
	fun noteOffWithReleaseVelocityReleasesPad() {
		val wrong = models.mapNotNull { model ->
			val events = run(model, noteOn(model.cable, model.note, 100), noteOff(model.cable, model.note, 64))
			if (events == listOf("pad 0,0 down 100", "pad 0,0 up 0")) null else "${model.name}: $events"
		}
		assertEquals(emptyList<String>(), wrong)
	}

	@Test
	fun noteOffWithZeroVelocityReleasesPad() {
		val wrong = models.mapNotNull { model ->
			val events = run(model, noteOn(model.cable, model.note, 100), noteOff(model.cable, model.note, 0))
			if (events == listOf("pad 0,0 down 100", "pad 0,0 up 0")) null else "${model.name}: $events"
		}
		assertEquals(emptyList<String>(), wrong)
	}

	@Test
	fun noteOnWithZeroVelocityStillReleasesPad() {
		val wrong = models.mapNotNull { model ->
			val events = run(model, noteOn(model.cable, model.note, 100), noteOn(model.cable, model.note, 0))
			if (events == listOf("pad 0,0 down 100", "pad 0,0 up 0")) null else "${model.name}: $events"
		}
		assertEquals(emptyList<String>(), wrong)
	}

	@Test
	fun noteOffOnAnotherCableIsIgnored() {
		val wrong = models.mapNotNull { model ->
			val other = 1 - model.cable
			val events = run(model, noteOn(model.cable, model.note, 100), noteOff(other, model.note, 64))
			if (events == listOf("pad 0,0 down 100")) null else "${model.name}: $events"
		}
		assertEquals(emptyList<String>(), wrong)
	}

	@Test
	fun otherChannelMessagesDoNotTouchPads() {
		// Polyphonic key pressure (CIN A) and pitch bend (CIN E) on the pad cable.
		val wrong = models.mapNotNull { model ->
			val events = run(
				model,
				intArrayOf((model.cable shl 4) or 0xA, 0xA0.toByte().toInt(), model.note, 0),
				intArrayOf((model.cable shl 4) or 0xE, 0xE0.toByte().toInt(), model.note, 0),
			)
			if (events.isEmpty()) null else "${model.name}: $events"
		}
		assertEquals(emptyList<String>(), wrong)
	}

	@Test
	fun noteOffReleasesSideButtonOfSAndMk2() {
		// The S and MK2 send their right-hand round buttons as notes: column 9 of each row.
		val cases = listOf(
			Model("S", ::LaunchpadS, note = 0x08, cable = 0),
			Model("MK2", ::LaunchpadMK2, note = 89, cable = 0),
		)
		val wrong = cases.mapNotNull { model ->
			val events = run(model, noteOn(0, model.note, 127), noteOff(0, model.note, 64))
			val expected = listOf("chain 0 down", "fn 8 down", "chain 0 up", "fn 8 up")
			if (events == expected) null else "${model.name}: $events"
		}
		assertEquals(emptyList<String>(), wrong)
	}
}
