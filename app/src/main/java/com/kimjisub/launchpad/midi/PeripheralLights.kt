package com.kimjisub.launchpad.midi

import com.kimjisub.launchpad.manager.LaunchpadColor

/**
 * One button's light: the color drawn ([argb], 0 when off) and the palette number the screen reader says
 * ([code], 0 when off). A palette light keeps its own number; an RGB light carries the closest one.
 */
data class PadLight(val argb: Long, val code: Int) {
    companion object {
        val OFF = PadLight(0L, 0)

        /** [code] is a palette number, 0 to 127. */
        fun palette(code: Int): PadLight = if (code == 0) OFF else PadLight(LaunchpadColor.ARGB[code], code)

        /**
         * [red], [green] and [blue] are Launchpad MK2 RGB brightness, 0 (off) to 63 (full). Each is spread
         * linearly over 0 to 255 and rounded: (value * 255 + 31) / 63, so 63 is 255 and 32 is 130.
         */
        fun mk2Rgb(red: Int, green: Int, blue: Int): PadLight {
            if (red == 0 && green == 0 && blue == 0) return OFF
            fun scale(value: Int) = ((value * 255 + 31) / 63).toLong()
            val argb = 0xFF000000 or (scale(red) shl 16) or (scale(green) shl 8) or scale(blue)
            return PadLight(argb, nearestCode(argb))
        }

        /** The lit palette entry that looks closest on a black pad; partly transparent entries are darkened by their alpha. */
        private fun nearestCode(argb: Long): Int = (1..127).minBy { code ->
            val entry = LaunchpadColor.ARGB[code]
            val alpha = entry shr 24 and 255
            (0..2).sumOf { channel ->
                val shift = channel * 8
                val difference = (entry shr shift and 255) * alpha / 255 - (argb shr shift and 255)
                difference * difference
            }
        }
    }
}

/** At most one latest light and one dirty flag per position; no output or touch callbacks. */
class PeripheralLights {
    private val lights = Array(Mk2Layout.SIZE) { PadLight.OFF }
    private val dirty = BooleanArray(Mk2Layout.SIZE)
    @Volatile var lastSignalNanos: Long? = null
        private set

    @Synchronized fun accept(status: Int, number: Int, value: Int): Boolean {
        if (value !in 0..127) return false
        val index = Mk2Layout.index(status, number) ?: return false
        set(index, if (status == 0x80) PadLight.OFF else PadLight.palette(value))
        lastSignalNanos = System.nanoTime()
        return true
    }

    /** Applies the changes of one message in order, so a later cell wins over an earlier one at the same position. */
    @Synchronized fun accept(changes: List<Pair<Int, PadLight>>) {
        if (changes.isEmpty()) return
        for ((index, light) in changes) if (index in lights.indices) set(index, light)
        lastSignalNanos = System.nanoTime()
    }

    private fun set(index: Int, light: PadLight) {
        lights[index] = light
        dirty[index] = true
    }

    /** Palette numbers, the closest one for an RGB light. */
    @Synchronized fun snapshot(): IntArray = IntArray(lights.size) { lights[it].code }
    @Synchronized fun argb(index: Int): Long = lights.getOrNull(index)?.argb ?: 0L
    @Synchronized fun drainChanges(): Map<Int, PadLight> = buildMap {
        for (index in dirty.indices) if (dirty[index]) {
            put(index, lights[index])
            dirty[index] = false
        }
    }
    @Synchronized fun clear() {
        lights.fill(PadLight.OFF)
        dirty.fill(true)
        lastSignalNanos = null
    }
}
