package com.kimjisub.launchpad

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.activity.PackEditActivity
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/** The pack editor on the real screens, from the pencil on the main screen and back to it. */
@RunWith(AndroidJUnit4::class)
class PackEditDeviceTest : BaseUITest() {
    private val pack get() = TestUniPack.folder(context)

    /** Every file of the pack with its SHA-256. */
    private fun hashes(): Map<String, String> = pack.walkTopDown().filter { it.isFile }.associate { file ->
        file.relativeTo(pack).path to MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
    }

    /** The first full-screen window on a device gets the system's own notice over it: one button, or on older Samsungs a swipe and a button for each of its pages. */
    private fun closeFullScreenNotice() {
        repeat(4) {
            if (device.hasObject(By.res("edit_save"))) return
            device.swipe(1, device.displayHeight / 2, device.displayWidth / 2, device.displayHeight / 2, 40)
            device.wait(Until.findObject(By.clazz("android.widget.Button").clickable(true)), 3_000L)?.click()
            device.wait(Until.hasObject(By.res("edit_save")), 2_000L)
        }
    }

    private fun openEditor() {
        launchToMainScreen()
        selectTestPack()
        assertTrue("No pencil in the pack's panel", clickFresh { device.findObject(By.desc(str(R.string.pack_edit_open))) })
        if (!device.wait(Until.hasObject(By.res("edit_save")), 10_000L)) closeFullScreenNotice()
        assertTrue("The editor did not open", device.wait(Until.hasObject(By.res("edit_save")), 10_000L))
    }

    private fun press(selector: BySelector) {
        if (!device.wait(Until.hasObject(selector), 2_000L)) scrollUntilFound(By.res("edit_panel").hasDescendant(By.scrollable(true)), Direction.DOWN, selector)
        assertTrueWithLabels("Could not press $selector", clickFresh(5_000L) { device.findObject(selector) })
    }

    private fun found(selector: BySelector): UiObject2 {
        val node = device.wait(Until.findObject(selector), 5_000L)
        assertNotNull("$selector is not on the screen; labels: ${visibleLabels()}", node)
        return node!!
    }

    private fun save() {
        val before = hashes()
        press(By.res("edit_save"))
        // The save clears its working folder last, once the new files are in place and read back. The folder is
        // also absent before the save starts, so a changed file has to be seen first. A file can move while it is read.
        assertTrue("The save did not finish", waitUntil(20_000L) {
            runCatching { hashes() != before }.getOrDefault(false) && !File(pack, ".unipad-edit").exists()
        })
    }

    /** Answers the system picker with [file] instead of opening it. */
    private fun <T> withPicked(file: File, block: () -> T): T {
        val uri = Uri.fromFile(file)
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? =
                if (intent.action != Intent.ACTION_OPEN_DOCUMENT) null
                else Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().apply { clipData = ClipData.newRawUri("", uri) })
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.addMonitor(monitor)
        try {
            return block()
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    // ActivityMonitor.onStartActivity needs API 26.
    @Test
    @SdkSuppress(minSdkVersion = 26)
    fun aSoundAddedAndATitleChangedAreSavedReadAgainAndShownOnTheMainScreen() {
        val picked = File(context.cacheDir, "my kick.wav").apply { writeBytes(TestUniPack.silentWav(230)) }
        val before = hashes()
        openEditor()
        takeScreenshot("pack_edit_sound")
        press(By.res("edit_pad_2_3"))
        withPicked(picked) {
            press(By.res("edit_add_sound"))
            found(By.res("edit_sound_1"))
        }
        assertEquals("Nothing reaches the pack before the save", before, hashes())
        press(By.res("edit_tab_info"))
        found(By.res("edit_info_title")).text = "Edited title"
        device.waitForIdle()
        takeScreenshot("pack_edit_info")
        // The keyboard may cover the button; Back only closes it.
        if (device.executeShellCommand("dumpsys input_method").contains("mInputShown=true")) device.pressBack()
        save()

        val after = hashes()
        assertEquals(before.keys + "sounds/my_kick.wav", after.keys)
        for (kept in before.keys - setOf("info", "keySound")) assertEquals(kept, before[kept], after[kept])
        val saved = UniPackFolder(pack).load().loadDetail()
        assertEquals("Edited title", saved.title)
        assertEquals(listOf("silence.wav", "my_kick.wav"), saved.soundTable!![0][1][2]!!.map { it.file.name })
        assertTrue(File(pack, "sounds/my_kick.wav").readBytes().contentEquals(picked.readBytes()))

        press(By.res("edit_back"))
        assertTrue("Leaving after a save must not ask", waitForMainScreen())
        assertTrue("The main screen shows the old title", device.wait(Until.hasObject(By.text("Edited title")), 10_000L))
        takeScreenshot("pack_edit_back_on_main")
        picked.delete()
    }

    @Test
    fun discardingChangesLeavesEveryByteOfThePack() {
        val before = hashes()
        openEditor()
        press(By.res("edit_pad_1_1"))
        press(By.res("edit_remove_sound"))
        press(By.res("edit_tab_auto_play"))
        found(By.res("edit_step_1"))
        takeScreenshot("pack_edit_auto_play")
        press(By.res("edit_longer"))
        press(By.res("edit_remove_step"))
        device.pressBack()
        assertTrue("Leaving did not ask", device.wait(Until.hasObject(By.text(str(R.string.pack_edit_leave_title))), 5_000L))
        takeScreenshot("pack_edit_leave")
        press(By.text(str(R.string.pack_edit_keep)))
        assertTrue("Keep editing left the editor", device.wait(Until.hasObject(By.res("edit_save")), 5_000L))
        press(By.res("edit_back"))
        press(By.res("edit_discard"))
        assertTrue(waitForMainScreen())
        assertEquals(before, hashes())
    }

    @Test
    fun aRecordingReplacesTheAutoPlayAndKeepsTheOldOne() {
        val old = File(pack, "autoPlay").readText()
        openEditor()
        press(By.res("edit_tab_auto_play"))
        press(By.res("edit_record"))
        press(By.res("edit_record_confirm"))
        assertTrue("Recording did not start", device.wait(Until.hasObject(By.res("edit_stop_record")), 5_000L))
        val pads = listOf("edit_pad_1_1", "edit_pad_3_4").map { found(By.res(it)).visibleCenter }
        device.click(pads[0].x, pads[0].y)
        SystemClock.sleep(400)
        device.click(pads[1].x, pads[1].y)
        press(By.res("edit_stop_record"))
        found(By.res("edit_step_2"))
        assertEquals("Nothing is written before the save", old, File(pack, "autoPlay").readText())
        save()
        val lines = File(pack, "autoPlay").readLines()
        assertEquals(lines.toString(), listOf("c 1", "t 1 1", "t 3 4"), lines.filterNot { it.startsWith("d ") })
        assertTrue(lines.toString(), lines.single { it.startsWith("d ") }.substring(2).toInt() in 300..5_000)
        assertEquals(old, File(pack, "autoPlay_previous").readText())
    }

    @Test
    fun aPaintedLightIsSavedAndReadAgain() {
        val before = hashes()
        openEditor()
        press(By.res("edit_tab_light"))
        press(By.res("edit_pad_1_1"))
        found(By.res("edit_light_0"))
        takeScreenshot("pack_edit_lights")
        press(By.res("edit_light_open"))
        found(By.res("edit_frame_1"))
        press(By.res("edit_color_5"))
        // A drag along the second row is one stroke.
        val from = found(By.res("edit_pad_2_1")).visibleCenter
        val to = found(By.res("edit_pad_2_4")).visibleCenter
        device.swipe(from.x, from.y, to.x, to.y, 20)
        press(By.res("edit_round_9"))
        takeScreenshot("pack_edit_light_painted")
        assertEquals("Nothing reaches the pack before the save", before, hashes())
        save()

        val after = hashes()
        assertEquals(before.keys, after.keys)
        assertEquals(setOf("keyLED/1 1 1 1"), after.keys.filter { after[it] != before[it] }.toSet())
        val lit = UniPackFolder(pack).load().loadDetail().ledAnimationTable!![0][0][0]!!.single().ledEvents
            .takeWhile { it !is LedAnimation.LedEvent.Delay }.map { (it as LedAnimation.LedEvent.On).let { on -> Triple(on.x, on.y, on.velocity) } }
        assertEquals(setOf(Triple(0L, 0L, 5), Triple(1L, 0L, 5), Triple(1L, 1L, 5), Triple(1L, 2L, 5), Triple(1L, 3L, 5), Triple(-1L, 8L, 5)), lit.toSet())
        press(By.res("edit_back"))
        found(By.res("edit_light_0"))
        press(By.res("edit_back"))
        assertTrue("Leaving after a save must not ask", waitForMainScreen())
    }

    @Test
    fun theDraftSurvivesTheScreenBeingMadeAgain() {
        openEditor()
        press(By.res("edit_pad_1_1"))
        press(By.res("edit_remove_sound"))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<PackEditActivity>().single().recreate()
        }
        assertTrue(device.wait(Until.hasObject(By.res("edit_undo").enabled(true)), 10_000L))
        assertFalse("The removed sound came back", device.hasObject(By.res("edit_sound_0")))
        press(By.res("edit_undo"))
        found(By.res("edit_sound_0"))
        press(By.res("edit_back"))
        assertTrue("With the change undone, leaving must not ask", waitForMainScreen())
    }

    /** Down to a size without most of the test pack's lines, and back up again. */
    @Test
    fun anotherPackSizeIsSavedReadAgainAndTakenBack() {
        val before = hashes()
        openEditor()
        press(By.res("edit_tab_info"))
        press(By.res("edit_rows"))
        found(By.res("edit_number")).text = "4"
        press(By.res("edit_number_apply"))
        press(By.res("edit_confirm"))
        assertTrue("The grid kept its rows", device.wait(Until.gone(By.res("edit_pad_5_1")), 5_000L))
        press(By.res("edit_stretched"))
        takeScreenshot("pack_edit_size")
        save()
        val saved = UniPackFolder(pack).load().loadDetail()
        assertEquals(listOf(4, 8, TestUniPack.CHAINS), listOf(saved.buttonX, saved.buttonY, saved.chain))
        assertFalse(saved.squareButton)
        assertEquals("Lines outside the size stay in their files", before - "info", hashes() - "info")

        press(By.res("edit_undo"))
        press(By.res("edit_undo"))
        found(By.res("edit_pad_8_8"))
        save()
        assertEquals(before, hashes())
    }

    @Test
    fun aRenamedSoundIsSavedWithTheLinesThatPlayIt() {
        openEditor()
        press(By.res("edit_pad_2_2"))
        press(By.res("edit_pack_listen"))
        press(By.res("edit_rename"))
        found(By.res("edit_name")).text = "quiet one"
        press(By.res("edit_name_apply"))
        takeScreenshot("pack_edit_renamed")
        save()
        assertEquals(listOf("quiet_one.wav"), File(pack, "sounds").list()!!.toList())
        val saved = UniPackFolder(pack).load().loadDetail()
        assertEquals("quiet_one.wav", saved.soundGet(1, 7, 7)!!.file.name)
        assertFalse(File(pack, "keySound").readText().contains("silence.wav"))
    }

    @Test
    fun aStepAddedOnAPadIsSavedBetweenTheOthers() {
        val old = UniPackFolder(pack).load().loadDetail().autoPlayTable!!.elements.filterIsInstance<AutoPlay.Element.On>()
        openEditor()
        press(By.res("edit_tab_auto_play"))
        // The first step is chosen already; pressing it again would ask for its wait.
        press(By.res("edit_step_after"))
        press(By.res("edit_chain_2"))
        press(By.res("edit_pad_7_8"))
        found(By.res("edit_step_2").checked(true)) // Compose reports a chosen row this way.
        takeScreenshot("pack_edit_step_added")
        save()
        val new = UniPackFolder(pack).load().loadDetail().autoPlayTable!!.elements.filterIsInstance<AutoPlay.Element.On>()
        fun places(steps: List<AutoPlay.Element.On>) = steps.map { listOf(it.currChain, it.x, it.y) }
        assertEquals(places(old).toMutableList().apply { add(1, listOf(1, 6, 7)) }, places(new))
    }
}
