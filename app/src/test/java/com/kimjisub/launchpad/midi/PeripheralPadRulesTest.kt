package com.kimjisub.launchpad.midi

import com.kimjisub.launchpad.manager.LaunchpadColor
import org.junit.Assert.*
import org.junit.Test

class PeripheralPadRulesTest {
    @Test fun allEightyButtonsRoundTripWithoutUsbHeaders() {
        val addresses = (0 until 80).map { Mk2Layout.address(it)!! }
        assertEquals(80, addresses.toSet().size)
        addresses.forEachIndexed { index, address ->
            assertEquals(index, Mk2Layout.index(address.status, address.number))
            val down = Mk2Layout.message(index, true)!!
            val up = Mk2Layout.message(index, false)!!
            assertEquals(3, down.size)
            assertEquals(127, down[2].toInt())
            assertEquals(0, up[2].toInt())
            assertEquals(if (index in 64..71) 0xb0 else 0x80, up[0].toInt() and 255)
        }
        assertEquals(81, addresses[0].number)
        assertEquals(18, addresses[63].number)
        assertEquals(104, addresses[64].number)
        assertEquals(111, addresses[71].number)
        assertEquals(89, addresses[72].number)
        assertEquals(19, addresses[79].number)
        assertNull(Mk2Layout.address(-1))
        assertNull(Mk2Layout.address(80))
        assertNull(Mk2Layout.index(0x91, 81))
        assertNull(Mk2Layout.index(0x90, 91))
        assertNull(Mk2Layout.index(0xb0, 103))
    }

    @Test fun splitRunningStatusRealtimeAndSystemMessagesKeepBoundaries() {
        val received = mutableListOf<List<Int>>()
        val parser = MidiStreamDecoder { status, number, value -> received.add(listOf(status, number, value)) }
        parser.acceptAll(byteArrayOf(0x90.toByte(), 81))
        parser.acceptAll(byteArrayOf(0xf8.toByte(), 5, 82, 6, 0xc0.toByte(), 7, 8, 0x90.toByte(), 83, 9))
        assertEquals(listOf(listOf(0x90,81,5), listOf(0x90,82,6), listOf(0x90,83,9)), received)
        parser.acceptAll(byteArrayOf(0xf1.toByte(), 3, 84, 10))
        assertEquals(3, received.size)
        parser.acceptAll(byteArrayOf(0x90.toByte(), 81, 0x91.toByte(), 82, 7, 0x90.toByte(), 83, 8))
        assertEquals(listOf(0x91,82,7), received[3])
        assertEquals(listOf(0x90,83,8), received[4])
        parser.accept(byteArrayOf(0x90.toByte(), 81, 5), -1, 3)
        assertEquals(5, received.size)
    }

    @Test fun oversizedSysexStoresNoPayloadAndRecoversAtNewStatusOrEnd() {
        val received = mutableListOf<Int>()
        val parser = MidiStreamDecoder { _, number, _ -> received.add(number) }
        parser.acceptAll(byteArrayOf(0xf0.toByte()))
        // Far past the 4,096-byte bound: the decoder keeps no payload and reports nothing from it.
        repeat(10000) { parser.acceptAll(byteArrayOf(1, 0xf8.toByte(), 2)) }
        assertTrue(received.isEmpty())
        parser.acceptAll(byteArrayOf(0x90.toByte(), 81, 5, 0xf0.toByte(), 1, 0xf7.toByte(), 82, 6, 0x90.toByte(), 83, 7))
        assertEquals(listOf(81,83), received)
    }

    @Test fun identityRequestGetsTheLaunchpadMk2IdentityForAllOrItsOwnDeviceId() {
        val reply = listOf(0xf0,0x7e,0x00,0x06,0x02,0x00,0x20,0x29,0x69,0x00,0x00,0x00,0x00,0x01,0x03,0x08,0xf7)
        val lights = PeripheralLights()
        val rules = PeripheralPadProtocol(lights)
        assertEquals(listOf(reply), rules.receiveAll(0xf0,0x7e,0x7f,0x06,0x01,0xf7))
        assertEquals(listOf(reply), rules.receiveAll(0xf0,0x7e,0x00,0x06,0x01,0xf7))
        // Another device's number, another universal message, a reply, and a manufacturer message.
        assertTrue(rules.receiveAll(0xf0,0x7e,0x01,0x06,0x01,0xf7).isEmpty())
        assertTrue(rules.receiveAll(0xf0,0x7e,0x0f,0x06,0x01,0xf7).isEmpty())
        assertTrue(rules.receiveAll(0xf0,0x7e,0x7f,0x06,0x03,0xf7).isEmpty())
        assertTrue(rules.receiveAll(0xf0,0x7f,0x7f,0x06,0x01,0xf7).isEmpty())
        assertTrue(rules.receiveAll(*reply.toIntArray()).isEmpty())
        assertTrue(rules.receiveAll(0xf0,0x00,0x20,0x29,0x00,0x70,0xf7).isEmpty())
        assertTrue(rules.receiveAll(0xf0,0x7e,0x7f,0x06,0x01,0x00,0xf7).isEmpty())
        assertTrue(lights.snapshot().all { it == 0 })
    }

    @Test fun brokenIdentityRequestsAreIgnoredAndTheStreamRecovers() {
        val lights = PeripheralLights()
        val rules = PeripheralPadProtocol(lights)
        // Cut off by a new status byte, missing its end, or with an end but no start.
        assertTrue(rules.receiveAll(0xf0,0x7e,0x7f,0x06,0x90,81,5).isEmpty())
        assertEquals(5, lights.snapshot()[0])
        assertTrue(rules.receiveAll(0xf0,0x7e,0x7f,0x06).isEmpty())
        assertTrue(rules.receiveAll(0x01,0xf2,0xf7).isEmpty())
        assertTrue(rules.receiveAll(0x7e,0x7f,0x06,0x01,0xf7).isEmpty())
        // A complete question inside a long SysEx is not a question.
        assertTrue(rules.receiveAll(0xf0,*IntArray(5000) { 0x7e },0x7e,0x7f,0x06,0x01,0xf7).isEmpty())
        // Out-of-range windows are ignored without throwing.
        val request = byteArrayOf(0xf0.toByte(),0x7e,0x7f,0x06,0x01,0xf7.toByte())
        assertTrue(rules.receive(request,-1,6).isEmpty())
        assertTrue(rules.receive(request,2,6).isEmpty())
        assertTrue(rules.receive(request,0,-1).isEmpty())
        assertEquals(1, rules.receive(request,0,6).size)
    }

    @Test fun identityRequestsBetweenLightsAndRealtimeBytesKeepEveryMessage() {
        val lights = PeripheralLights()
        val rules = PeripheralPadProtocol(lights)
        val replies = rules.receiveAll(0x90,81,5, 0xf0,0x7e,0xf8,0x7f,0x06,0xfe,0x01,0xf7, 82,6,
            0x90,83,7, 0xf0,0x7e,0x7f,0x06,0x01,0xf7, 0xb0,104,9)
        assertEquals(2, replies.size)
        // SysEx cancels running status, as the MIDI specification requires: the 82,6 after it is not a light.
        assertEquals(5, lights.snapshot()[0])
        assertEquals(0, lights.snapshot()[1])
        assertEquals(7, lights.snapshot()[2])
        assertEquals(9, lights.snapshot()[64])
        // A batch of questions gets one reply each.
        val many = IntArray(6 * 200) { intArrayOf(0xf0,0x7e,0x7f,0x06,0x01,0xf7)[it % 6] }
        assertEquals(200, rules.receiveAll(*many).size)
    }

    @Test fun lightsUseAllPaletteEntriesAndNeverOwnTouches() {
        val lights = PeripheralLights()
        for (color in 0..127) {
            lights.accept(0x90, 81, color)
            assertEquals(color, lights.snapshot()[0])
            assertEquals(LaunchpadColor.ARGB[color], lights.argb(0))
        }
        lights.accept(0x80,81,120)
        assertEquals(0, lights.snapshot()[0])
        lights.accept(0x90,81,3)
        lights.accept(0x90,81,0)
        lights.accept(0xb0,104,25)
        lights.accept(0x91,81,127)
        lights.accept(0x90,81,128)
        lights.accept(0xb0,103,127)
        assertEquals(0, lights.snapshot()[0])
        assertEquals(25, lights.snapshot()[64])
        repeat(10000) { lights.accept(0x90,81,it % 128) }
        assertTrue(lights.drainChanges().size <= 80)
        assertTrue(lights.drainChanges().isEmpty())
        lights.clear()
        assertTrue(lights.snapshot().all { it == 0 })
    }

    @Test fun invalidLightPositionDoesNotThrow() {
        val lights = PeripheralLights()
        assertEquals(0L, lights.argb(-1))
        assertEquals(0L, lights.argb(80))
        assertEquals(0L, lights.argb(Int.MAX_VALUE))
    }

    @Test fun twoFingersMoveOutsideAndCancelReleaseOnlyLastOwner() {
        val pointers = PadPointers()
        assertEquals(listOf(PadChange(0,true)), pointers.move(4,0))
        assertTrue(pointers.move(5,0).isEmpty())
        assertEquals(listOf(PadChange(1,true)), pointers.move(4,1))
        assertEquals(listOf(PadChange(0,false)), pointers.move(5,null))
        assertEquals(listOf(PadChange(1,false),PadChange(2,true)), pointers.move(4,2))
        assertEquals(listOf(PadChange(2,false)), pointers.cancel())
        assertTrue(pointers.cancel().isEmpty())
        assertTrue(pointers.move(1,80).isEmpty())
        repeat(1000) { pointers.move(it,0) }
        assertTrue(pointers.pointerCount <= 32)
        assertEquals(listOf(PadChange(0,false)), pointers.cancel())
    }

    private fun MidiStreamDecoder.acceptAll(bytes: ByteArray) = accept(bytes, 0, bytes.size)
    private fun PeripheralPadProtocol.receiveAll(vararg values: Int): List<List<Int>> {
        val bytes = ByteArray(values.size) { values[it].toByte() }
        return receive(bytes, 0, bytes.size).map { reply -> reply.map { it.toInt() and 255 } }
    }
}
