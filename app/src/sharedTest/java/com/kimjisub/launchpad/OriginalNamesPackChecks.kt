package com.kimjisub.launchpad

import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import java.io.File

internal fun assertOriginalNamesPack(root: File, expectedLedVelocities: List<Int>) {
    val pack = UniPackFolder(root)
    pack.load().loadDetail()
    assertNull(pack.errorDetail)
    assertEquals(listOf("lower", "upper", "composed", "decomposed"), (0..3).map {
        pack.soundTable!![0][0][it]!!.first().file.readText()
    })
    val restoredLedVelocities = pack.ledAnimationTable!![0][0][0]!!.map {
        (it.ledEvents.first() as LedAnimation.LedEvent.On).velocity
    }
    println("Original names LED comparison before=$expectedLedVelocities after=$restoredLedVelocities")
    assertEquals("Restoring the pack changed its LED queue", expectedLedVelocities, restoredLedVelocities)
    assertEquals("delay 10\n", pack.autoPlayFile!!.readText())
    assertEquals(1, root.walkTopDown().count { it.isFile && it.readText() == "delay 20\n" })
}

