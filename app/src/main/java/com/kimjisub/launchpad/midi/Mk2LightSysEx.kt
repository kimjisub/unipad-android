package com.kimjisub.launchpad.midi

/**
 * The Launchpad MK2 SysEx messages that set lights, which light show software sends to a Launchpad MK2
 * instead of note messages.
 *
 * Source: Novation, "Launchpad MK2 Programmer's Reference Manual" v1.03, "Lighting LEDs Using SysEx
 * Messages" and "RGB Mode" (pages 11 and 12) and the SysEx table (page 16). Every message is
 * F0 00 20 29 02 18 <command> ... F7. The LED number is the Session layout note (11 to 89) with the top
 * round buttons as 104 to 111. Columns are 0 to 8 from the left (8 is the right-hand buttons); rows are 0
 * to 8 from the bottom (8 is the top buttons).
 * - 0A <LED> <palette color>, up to 80 times
 * - 0B <LED> <red> <green> <blue>, each 0 to 63, up to 80 times
 * - 0C <column> <palette color>, 0D <row> <palette color>, up to 9 times
 * - 0E <palette color>: every button; 0 turns every light off
 * Flash (23), pulse (28) and scrolling text (14) are not shown: the pad screen draws steady colors only.
 */
internal object Mk2LightSysEx {
    private val HEADER = byteArrayOf(0x00, 0x20, 0x29, 0x02, 0x18)

    private const val HEADER_SIZE = 6
    /** The longest message kept: an RGB message for all 80 buttons, without F0 and F7. */
    const val LONGEST = HEADER_SIZE + 80 * 4

    /**
     * [body] is a SysEx without F0 and F7. Returns the lights it sets in order, or null when it is not a
     * light message handled here. A group with a button that does not exist, a value out of range, or
     * fewer bytes than a whole group is skipped; the other groups still apply.
     */
    fun changes(body: ByteArray): List<Pair<Int, PadLight>>? {
        if (body.size < HEADER_SIZE || HEADER.indices.any { body[it] != HEADER[it] }) return null
        val data = IntArray(body.size - HEADER_SIZE) { body[HEADER_SIZE + it].toInt() and 0xff }
        return when (body[HEADER_SIZE - 1].toInt()) {
            0x0a -> groups(data, 2) { (led, color) -> ledIndex(led)?.let { listOf(it to PadLight.palette(color)) } }
            0x0b -> groups(data, 4) { (led, red, green, blue) ->
                if (red > 63 || green > 63 || blue > 63) null
                else ledIndex(led)?.let { listOf(it to PadLight.mk2Rgb(red, green, blue)) }
            }
            0x0c -> groups(data, 2) { (column, color) -> column(column)?.map { it to PadLight.palette(color) } }
            0x0d -> groups(data, 2) { (row, color) -> row(row)?.map { it to PadLight.palette(color) } }
            0x0e -> data.firstOrNull()?.let { color -> (0 until Mk2Layout.SIZE).map { it to PadLight.palette(color) } }.orEmpty()
            else -> null
        }
    }

    private fun groups(data: IntArray, size: Int, cells: (IntArray) -> List<Pair<Int, PadLight>>?) =
        (0 until data.size / size).flatMap { cells(data.copyOfRange(it * size, it * size + size)).orEmpty() }

    private fun ledIndex(led: Int): Int? = if (led in 104..111) Mk2Layout.index(0xb0, led) else Mk2Layout.index(0x90, led)

    /** Column 0 to 7: that grid column and the top button above it; column 8: the right-hand buttons. */
    private fun column(column: Int): List<Int>? = when (column) {
        in 0..7 -> (1..8).map { row -> row * 10 + column + 1 } + (104 + column)
        8 -> (1..8).map { row -> row * 10 + 9 }
        else -> null
    }?.map { ledIndex(it)!! }

    /** Row 0 to 7 from the bottom: that grid row and the right-hand button beside it; row 8: the top buttons. */
    private fun row(row: Int): List<Int>? = when (row) {
        in 0..7 -> (1..9).map { column -> (row + 1) * 10 + column }
        8 -> (104..111).toList()
        else -> null
    }?.map { ledIndex(it)!! }
}
