package com.kimjisub.launchpad

import kotlin.math.abs

/**
 * Whether a screenshot pixel shows the logo LED colour [expected].
 *
 * Tinting the logo mask can come out one step off per colour channel on some GPUs (an unlit
 * 0xFF2A3A52 was drawn as 0xFF293A52 on one Android 12 phone), so each of red, green and blue may
 * differ by at most 1. Alpha must match exactly. Channels are compared one by one, never as a whole
 * Int or as a summed distance, so a pixel two steps off in any channel still fails.
 */
internal fun logoPixelMatches(actual: Int, expected: Int): Boolean {
    if (actual ushr 24 != expected ushr 24) return false
    return intArrayOf(16, 8, 0).all { shift -> abs((actual shr shift and 0xFF) - (expected shr shift and 0xFF)) <= 1 }
}

/** How many pixels of a colour histogram (colour to pixel count) match [expected]. */
internal fun logoPixelMatchCount(histogram: Map<Int, Int>, expected: Int): Int =
    histogram.entries.sumOf { (color, count) -> if (logoPixelMatches(color, expected)) count else 0 }
