package com.kimjisub.launchpad

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kimjisub.launchpad.unipack.TOKEN_SPLIT
import com.kimjisub.launchpad.unipack.isTokenGap
import com.kimjisub.launchpad.unipack.splitTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PackLinesDeviceTest {
    /** Android's regex engine reads `\s` more widely than the JVM's, so the unit test alone does not settle this. */
    @Test
    fun everyCharacterSeparatesTokensAsThisDevicesPatternDoes() {
        // The pattern lines were split by before they were split without one.
        val before = Regex("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u202F\\u205F\\u3000]+")
        val characters = Char.MIN_VALUE..Char.MAX_VALUE
        for (pattern in listOf(before, TOKEN_SPLIT)) {
            val different = characters.filter { isTokenGap(it) != pattern.matches(it.toString()) }
            assertTrue(different.joinToString { "U+%04X".format(it.code) }, different.isEmpty())
        }
        for (gap in characters.filter(::isTokenGap)) for (line in listOf("o${gap}1", "$gap o$gap$gap 1$gap", "$gap")) {
            assertEquals("U+%04X".format(gap.code), line.split(before), line.splitTokens())
        }
    }
}
