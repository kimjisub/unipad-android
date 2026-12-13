package com.kimjisub.launchpad

import com.kimjisub.launchpad.manager.LaunchpadColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LogoLedPixelsTest {
    private val unlit = 0xFF2A3A52.toInt()
    private val sskinUnlit = 0xFFBEBEBE.toInt()

    private fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun exactColourMatches() {
        assertTrue(logoPixelMatches(unlit, unlit))
        assertTrue(logoPixelMatches(sskinUnlit, sskinUnlit))
    }

    @Test
    fun eachRgbChannelMayBeOneStepOffEitherWay() {
        for (delta in listOf(-1, 1)) {
            assertTrue("red $delta", logoPixelMatches(argb(0xFF, 0x2A + delta, 0x3A, 0x52), unlit))
            assertTrue("green $delta", logoPixelMatches(argb(0xFF, 0x2A, 0x3A + delta, 0x52), unlit))
            assertTrue("blue $delta", logoPixelMatches(argb(0xFF, 0x2A, 0x3A, 0x52 + delta), unlit))
        }
        // The colour the Android 12 phone drew for the unlit default theme.
        assertTrue(logoPixelMatches(0xFF293A52.toInt(), unlit))
    }

    @Test
    fun allThreeChannelsOneStepOffTogetherStillMatch() {
        assertTrue(logoPixelMatches(argb(0xFF, 0x29, 0x3B, 0x51), unlit))
        assertTrue(logoPixelMatches(argb(0xFF, 0x2B, 0x39, 0x53), unlit))
        assertTrue(logoPixelMatches(0xFF283951.toInt(), 0xFF293A52.toInt()))
        // The Compose capture of a 0xFF333333 tint on another Android 12 phone; two steps is still wrong.
        assertTrue(logoPixelMatches(0xFF323232.toInt(), 0xFF333333.toInt()))
        assertFalse(logoPixelMatches(0xFF313131.toInt(), 0xFF333333.toInt()))
    }

    @Test
    fun channelBoundariesDoNotBorrowIntoNeighbours() {
        // 0x00 and 0xFF are where a whole-Int difference would carry into the next channel.
        assertTrue(logoPixelMatches(argb(0xFF, 0x01, 0x00, 0xFF), argb(0xFF, 0x00, 0x01, 0xFE)))
        assertTrue(logoPixelMatches(argb(0xFF, 0xFE, 0xFF, 0x00), argb(0xFF, 0xFF, 0xFE, 0x01)))
        assertFalse(logoPixelMatches(argb(0xFF, 0x00, 0xFF, 0x00), argb(0xFF, 0x01, 0x00, 0x00)))
        // These two are only 1 apart as whole Ints, yet blue is 0xFF off.
        assertFalse(logoPixelMatches(argb(0xFF, 0x00, 0x00, 0xFF), argb(0xFF, 0x00, 0x01, 0x00)))
        assertFalse(logoPixelMatches(argb(0xFF, 0x00, 0x00, 0xFF), argb(0xFF, 0x00, 0x00, 0x00)))
    }

    @Test
    fun anySingleChannelTwoStepsOffIsRejected() {
        for (delta in listOf(-2, 2)) {
            assertFalse("red $delta", logoPixelMatches(argb(0xFF, 0x2A + delta, 0x3A, 0x52), unlit))
            assertFalse("green $delta", logoPixelMatches(argb(0xFF, 0x2A, 0x3A + delta, 0x52), unlit))
            assertFalse("blue $delta", logoPixelMatches(argb(0xFF, 0x2A, 0x3A, 0x52 + delta), unlit))
        }
        // Two channels within 1 do not excuse a third that is 2 off.
        assertFalse(logoPixelMatches(argb(0xFF, 0x29, 0x3B, 0x54), unlit))
    }

    @Test
    fun alphaMustMatchExactly() {
        assertFalse(logoPixelMatches(argb(0xFE, 0x2A, 0x3A, 0x52), unlit))
        assertFalse(logoPixelMatches(argb(0x00, 0x2A, 0x3A, 0x52), unlit))
        assertFalse(logoPixelMatches(unlit, argb(0xFE, 0x2A, 0x3A, 0x52)))
    }

    @Test
    fun litColoursAndOtherThemesAreRejected() {
        val red = LaunchpadColor.ARGB[5].toInt()
        val blue = LaunchpadColor.ARGB[45].toInt()
        assertFalse("previous lit red as unlit", logoPixelMatches(red, unlit))
        assertFalse("previous lit blue as unlit", logoPixelMatches(blue, unlit))
        assertFalse("unlit as lit red", logoPixelMatches(unlit, red))
        assertFalse("red as blue", logoPixelMatches(red, blue))
        assertFalse("sskin unlit as default unlit", logoPixelMatches(sskinUnlit, unlit))
        assertFalse("default unlit as sskin unlit", logoPixelMatches(unlit, sskinUnlit))
        // The dark edge the Android 12 phone drew around the logo.
        assertFalse(logoPixelMatches(0xFF161E2B.toInt(), unlit))
    }

    @Test
    fun histogramCountsOnlyMatchingColours() {
        // The unlit default theme on the Android 12 phone layout: 554 + 9 near pixels, 104 edge pixels.
        val phone = mapOf(0xFF293A52.toInt() to 554, 0xFF161E2B.toInt() to 104, 0xFF293A51.toInt() to 9)
        assertEquals(563, logoPixelMatchCount(phone, unlit))
        assertEquals(0, logoPixelMatchCount(phone, LaunchpadColor.ARGB[5].toInt()))
        assertEquals(0, logoPixelMatchCount(phone, sskinUnlit))
        assertEquals(0, logoPixelMatchCount(emptyMap(), unlit))
    }

    @Test
    fun bothLogoScreenTestsCompareThroughTheSharedFunction() {
        val dir = File("src/androidTest/java/com/kimjisub/launchpad/basefeatures")
        val evidence = File(dir, "LogoLedEvidenceTest.kt").readText()
        val offTheme = File(dir, "LogoLedOffThemeTest.kt").readText()
        assertTrue(evidence.contains("logoPixelMatches(shot.getPixel(x, y), expected)"))
        assertFalse(evidence.contains("getPixel(x, y) == expected"))
        assertTrue(offTheme.contains("logoPixelMatchCount(colors, expected) >= 4"))
        assertFalse(offTheme.contains("colors[expected]"))
    }
}
