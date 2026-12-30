package com.kimjisub.launchpad.midi

import com.kimjisub.launchpad.manager.LaunchpadColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Launchpad MK2 light SysEx as light show software sends it (Launchpad MK2 Programmer's Reference Manual
 * v1.03, pages 11 to 12 and the table on page 16): F0 00 20 29 02 18 <command> ... F7.
 */
class Mk2LightSysExTest {
    private val lights = PeripheralLights()
    private val rules = PeripheralPadProtocol(lights)

    @Test fun oneRgbCellLightsInThatColor() {
        rules.receiveAll(*mk2(0x0b, 81, 63, 0, 0))
        assertEquals(0xFFFF0000, lights.argb(0))
        assertEquals(nearest(0xFFFF0000), lights.snapshot()[0])
        assertNotEquals(0, lights.snapshot()[0])
        assertTrue((1 until 80).all { lights.argb(it) == 0L })
        assertTrue(lights.lastSignalNanos != null)
    }

    @Test fun rgbChannelsScaleSixBitsToEightBits() {
        // 0..63 is spread over 0..255 rounding to the nearest step: 63 is full, 32 is 130, 1 is 4.
        rules.receiveAll(*mk2(0x0b, 81, 0, 63, 0, 82, 0, 0, 63, 83, 63, 32, 0, 84, 1, 1, 1))
        assertEquals(0xFF00FF00, lights.argb(0))
        assertEquals(0xFF0000FF, lights.argb(1))
        assertEquals(0xFFFF8200, lights.argb(2))
        assertEquals(0xFF040404, lights.argb(3))
        // A dim light is still on, so the screen reader says a color number, not "off".
        assertNotEquals(0, lights.snapshot()[3])
        rules.receiveAll(*mk2(0x0b, 81, 0, 0, 0))
        assertEquals(0L, lights.argb(0))
        assertEquals(0, lights.snapshot()[0])
    }

    @Test fun eightyRgbCellsInOneMessageLightEveryButton() {
        val leds = (0 until 80).map { Mk2Layout.address(it)!!.number }
        val body = leds.flatMapIndexed { index, led -> listOf(led, index % 64, (index * 7) % 64, 63 - index % 64) }
        rules.receiveAll(*mk2(0x0b, *body.toIntArray()))
        for (index in 0 until 80) {
            val expected = argb(index % 64, (index * 7) % 64, 63 - index % 64)
            assertEquals("cell $index", expected, lights.argb(index))
        }
    }

    @Test fun setAllLightsEveryButtonAndZeroTurnsEveryButtonOff() {
        rules.receiveAll(*mk2(0x0e, 5))
        assertTrue(lights.snapshot().all { it == 5 })
        assertTrue((0 until 80).all { lights.argb(it) == LaunchpadColor.ARGB[5] })
        rules.receiveAll(*mk2(0x0b, 81, 63, 63, 63))
        rules.receiveAll(*mk2(0x0e, 0))
        assertTrue(lights.snapshot().all { it == 0 })
        assertTrue((0 until 80).all { lights.argb(it) == 0L })
    }

    @Test fun paletteMessageSetsSeveralButtonsIncludingTopAndRightButtons() {
        rules.receiveAll(*mk2(0x0a, 81, 5, 104, 9, 111, 13, 89, 21, 19, 0x7f))
        assertEquals(5, lights.snapshot()[0])
        assertEquals(9, lights.snapshot()[64])
        assertEquals(13, lights.snapshot()[71])
        assertEquals(21, lights.snapshot()[72])
        assertEquals(127, lights.snapshot()[79])
        assertEquals(LaunchpadColor.ARGB[127], lights.argb(79))
    }

    @Test fun columnsCountFromTheLeftAndRowsFromTheBottom() {
        rules.receiveAll(*mk2(0x0c, 0, 5))
        // Column 0: the left column of the grid and the first top button.
        assertEquals((0 until 8).map { it * 8 } + 64, lit())
        rules.receiveAll(*mk2(0x0e, 0))
        // Column 8: the right-hand round buttons.
        rules.receiveAll(*mk2(0x0c, 8, 9))
        assertEquals((72 until 80).toList(), lit())
        rules.receiveAll(*mk2(0x0e, 0))
        // Row 0: the bottom grid row and the bottom right-hand button.
        rules.receiveAll(*mk2(0x0d, 0, 5))
        assertEquals((56 until 64).toList() + 79, lit())
        rules.receiveAll(*mk2(0x0e, 0))
        // Row 8: the top round buttons. Two rows in one message.
        rules.receiveAll(*mk2(0x0d, 8, 9, 7, 13))
        assertEquals((0 until 8).toList() + (64 until 72) + 72, lit())
        assertEquals(9, lights.snapshot()[64])
        assertEquals(13, lights.snapshot()[0])
        // Columns and rows past 8 light nothing.
        rules.receiveAll(*mk2(0x0e, 0))
        rules.receiveAll(*mk2(0x0c, 9, 5, 0x7f, 5))
        rules.receiveAll(*mk2(0x0d, 9, 5))
        assertTrue(lit().isEmpty())
    }

    @Test fun theLaterMessageWinsBetweenNotesAndRgb() {
        rules.receiveAll(0x90, 81, 5)
        rules.receiveAll(*mk2(0x0b, 81, 0, 0, 63))
        assertEquals(0xFF0000FF, lights.argb(0))
        rules.receiveAll(0x90, 81, 9)
        assertEquals(9, lights.snapshot()[0])
        assertEquals(LaunchpadColor.ARGB[9], lights.argb(0))
        rules.receiveAll(*mk2(0x0b, 81, 63, 0, 0))
        rules.receiveAll(0x80, 81, 0)
        assertEquals(0L, lights.argb(0))
        // Both in one read, in order.
        rules.receiveAll(0x90, 82, 5, *mk2(0x0b, 82, 0, 63, 0), 0xb0, 104, 9, *mk2(0x0b, 104, 0, 0, 63))
        assertEquals(0xFF00FF00, lights.argb(1))
        assertEquals(0xFF0000FF, lights.argb(64))
    }

    @Test fun brokenCellsAreSkippedAndTheRestOfTheMessageStillLights() {
        // LED numbers outside the 80 buttons, and a color of 64 or more, drop only that cell.
        rules.receiveAll(*mk2(0x0b, 10, 63, 0, 0, 99, 63, 0, 0, 112, 63, 0, 0, 0, 63, 0, 0, 81, 64, 0, 0, 82, 0, 0, 0x7f, 83, 63, 0, 0))
        assertEquals(listOf(2), lit())
        rules.receiveAll(*mk2(0x0a, 20, 5, 90, 5, 103, 5, 84, 5))
        assertEquals(listOf(2, 3), lit())
        // A last group cut short is dropped; the whole groups before it are kept.
        rules.receiveAll(*mk2(0x0b, 85, 0, 63, 0, 86, 63, 0))
        assertEquals(0xFF00FF00, lights.argb(4))
        assertEquals(0L, lights.argb(5))
        rules.receiveAll(*mk2(0x0a, 86, 5, 87))
        assertEquals(listOf(2, 3, 4, 5), lit())
        rules.receiveAll(*mk2(0x0e))
        rules.receiveAll(*mk2(0x0b))
        assertEquals(listOf(2, 3, 4, 5), lit())
        // A message cut off by another status byte lights nothing; the note after it still does.
        rules.receiveAll(0xf0, 0x00, 0x20, 0x29, 0x02, 0x18, 0x0b, 88, 63, 0x90, 18, 5)
        assertEquals(0L, lights.argb(7))
        assertEquals(5, lights.snapshot()[63])
        // A message longer than 80 cells is dropped whole, and the stream recovers.
        val tooLong = (0 until 81).flatMap { listOf(81, 63, 63, 63) }
        rules.receiveAll(*mk2(0x0b, *tooLong.toIntArray()), 0x90, 81, 9)
        assertEquals(9, lights.snapshot()[0])
    }

    @Test fun otherSysExChangesNoLight() {
        // Launchpad Pro's header, another manufacturer, flash, pulse and scrolling text.
        rules.receiveAll(0xf0, 0x00, 0x20, 0x29, 0x02, 0x10, 0x0b, 81, 63, 0, 0, 0xf7)
        rules.receiveAll(0xf0, 0x00, 0x20, 0x2a, 0x02, 0x18, 0x0b, 81, 63, 0, 0, 0xf7)
        rules.receiveAll(0xf0, 0x41, 0x10, 0x42, 0x12, 0x40, 0x00, 0x7f, 0x00, 0x41, 0xf7)
        rules.receiveAll(*mk2(0x23, 0, 81, 5))
        rules.receiveAll(*mk2(0x28, 0, 81, 5))
        rules.receiveAll(*mk2(0x14, 5, 0, 'H'.code, 'i'.code))
        rules.receiveAll(*mk2(0x0f, 81, 5))
        assertTrue(lit().isEmpty())
        assertTrue((0 until 80).all { lights.argb(it) == 0L })
    }

    @Test fun identityRequestIsStillAnsweredAroundLightMessages() {
        val replies = rules.receiveAll(*mk2(0x0b, 81, 63, 0, 0), 0xf0, 0x7e, 0x7f, 0x06, 0x01, 0xf7, *mk2(0x0e, 5))
        assertEquals(1, replies.size)
        assertEquals(listOf(0xf0, 0x7e, 0x00, 0x06, 0x02), replies[0].take(5))
        assertTrue(lights.snapshot().all { it == 5 })
    }

    @Test fun clearingTheSessionTurnsRgbLightsOff() {
        rules.receiveAll(*mk2(0x0b, 81, 63, 0, 0))
        rules.clearReceived()
        assertEquals(0L, lights.argb(0))
        assertEquals(0, lights.snapshot()[0])
    }

    private fun lit() = lights.snapshot().indices.filter { lights.snapshot()[it] != 0 }

    private fun argb(red: Int, green: Int, blue: Int): Long {
        fun scale(value: Int) = ((value * 255 + 31) / 63).toLong()
        return if (red == 0 && green == 0 && blue == 0) 0L
        else 0xFF000000 or (scale(red) shl 16) or (scale(green) shl 8) or scale(blue)
    }

    /** The palette number shown on a black pad closest to [argb]: transparent entries are darkened by their alpha. */
    private fun nearest(argb: Long): Int = (1..127).minBy { code ->
        val entry = LaunchpadColor.ARGB[code]
        val alpha = (entry shr 24 and 255)
        (0..2).sumOf { channel ->
            val shift = channel * 8
            val shown = (entry shr shift and 255) * alpha / 255
            val difference = shown - (argb shr shift and 255)
            difference * difference
        }
    }

    private fun mk2(command: Int, vararg data: Int) = intArrayOf(0xf0, 0x00, 0x20, 0x29, 0x02, 0x18, command, *data, 0xf7)

    private fun PeripheralPadProtocol.receiveAll(vararg values: Int): List<List<Int>> {
        val bytes = ByteArray(values.size) { values[it].toByte() }
        return receive(bytes, 0, bytes.size).map { reply -> reply.map { it.toInt() and 255 } }
    }
}
