package com.kimjisub.launchpad

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import com.kimjisub.launchpad.basefeatures.FeatureScreen
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.SplashActivity
import com.kimjisub.launchpad.manager.AppVisibility
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.challenge.ListedSection
import com.kimjisub.launchpad.unipack.challenge.ListedSections
import com.kimjisub.launchpad.unipack.challenge.SectionCatalog
import com.kimjisub.launchpad.unipack.challenge.SectionFingerprint
import com.kimjisub.launchpad.unipack.challenge.SectionInspector
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.filters.SdkSuppress
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.dsl.module
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class AutoMappingDeviceTest : BaseUITest() {
    private val confirmation get() = str(R.string.autoMappingConfirm)
    private val restoreLabel get() = str(R.string.autoPlayRestore)
    private val original = "d 20\non 1 1\non 2 1\nd 50\non 3 1\nd 99\n"

    private fun enterPack(beforeOpening: () -> Unit = {}) {
        launchToMainScreen()
        File(TestUniPack.folder(context), "autoPlay").writeText(original)
        beforeOpening()
        openTestPackInPlay()
        openPlayOptions()
    }

    private fun menuRow(label: String): UiObject2 {
        val selector = By.text(label)
        val row = device.wait(Until.findObject(selector), 2000L)
            ?: scrollUntilFound(By.res("play_options"), Direction.DOWN, selector)
        assertNotNull("Menu row missing: $label", row)
        return row!!
    }

    private fun clickRow(label: String, beforeClick: (UiObject2) -> Unit = {}) {
        // Wait for save/restore notices to leave first, and for the menu rows to settle back after them.
        assertTrue("Notice still covers control: $label", device.wait(
            Until.gone(By.res(Pattern.compile(".*:id/snackbar_text"))), 5000L,
        ))
        device.waitForIdle()
        menuRow(label).also(beforeClick).click()
    }

    @Test
    fun confirmingAndRestoringKeepsBothVersionsAcrossReopening() {
        enterPack()
        takeScreenshot("automapping_before_menu")
        clickRow(str(R.string.autoMapping))
        takeScreenshot("automapping_confirmation")
        assertTrue("Mapping must ask before changing the pack", device.wait(Until.hasObject(By.text(confirmation)), 5000L))
        assertEquals(original, File(TestUniPack.folder(context), "autoPlay").readText())
        clickRow(str(R.string.autoMappingApply))
        val file = File(TestUniPack.folder(context), "autoPlay")
        assertTrue("Mapping never saved", waitUntil(30_000L) { file.readText() != original })
        assertTrue("Mapping did not finish", waitUntil(30_000L) { device.hasObject(By.text(str(R.string.autoMapping))) })
        val mapped = file.readText()
        assertTrue(mapped, mapped.startsWith("d 1000\nt 1 1\nt 2 1\nd 100\nt 3 1"))
        takeScreenshot("automapping_saved")
        quitPlayToMain()
        openTestPackInPlay()
        openPlayOptions()
        clickRow(restoreLabel)
        takeScreenshot("automapping_restore_confirmation")
        clickRow(str(R.string.autoPlayRestoreApply))
        assertTrue("Restore did not persist", waitUntil(30_000L) { file.readText() == original })
        // Shown last, and on narrow windows over the bottom rows: waiting for it to appear lets the next tap wait for it to leave.
        assertTrue("Restore did not finish", device.wait(Until.hasObject(By.text(str(R.string.autoPlayRestored))), 30_000L))
        clickRow(restoreLabel)
        clickRow(str(R.string.autoPlayRestoreApply))
        assertTrue("Second restore did not swap back", waitUntil(30_000L) { file.readText() == mapped })
        takeScreenshot("automapping_restored_again")
    }

    @Test
    fun restoreNoticeSitsBesideTheMenuAndLeavesRestorePressable() {
        assertRestoreNoticeBesideMenu("restore_notice_beside_menu")
    }

    /** Tablets centre the notice; beside the menu it must still start and end inside the window. */
    @Test
    fun restoreNoticeStaysWholeBesideTheMenuOnATabletSizedWindow() {
        // About 960 x 600 dp: the smallest tablet layout, where a notice is narrower than the window.
        withWindow("1000x1600", 266) { assertRestoreNoticeBesideMenu("restore_notice_beside_menu_tablet") }
    }

    /**
     * A small split screen (about 434 x 411 dp, half a landscape phone) has no room for the notice beside the menu, so
     * it lies over the menu's bottom, where "Restore previous autoplay" sits after mapping. The rows move up clear of it.
     */
    @Test
    fun restoreNoticeLeavesRestorePressableInANarrowWindow() {
        withWindow("1080x1140", 420) {
            val before = mapAndRestoreUntilNoticeShows()
            assertRestorePressableAboveNotice("restore_notice_narrow_window")
            // Once the notice goes, the rows return to where they were: one notice after another must not walk them up.
            val back = menuRow(restoreLabel)
            assertTrue("Restore row ${back.visibleBounds} did not return to ${before.restore}",
                device.wait(Condition<UiDevice, Boolean> { back.visibleBounds == before.restore }, 2000L))
        }
    }

    /**
     * In a pack with a listed section, mapping takes the "Section challenge" row away and restoring brings it back
     * above the play controls, after the notice is up. The rows below it must still clear the notice.
     */
    @Test
    fun restoreNoticeLeavesRestorePressableInANarrowWindowWhenTheChallengeRowReturns() {
        val screen = FeatureScreen()
        try {
            withWindow("1080x1140", 420) {
                val before = mapAndRestoreUntilNoticeShows(listSection = true)
                assertTrue("Restoring did not bring the challenge row back while the notice showed", waitUntil(5000L) {
                    screen.onMain { screen.vm().challenge.offered != null } && device.hasObject(By.text(str(R.string.autoPlayRestored)))
                })
                assertRestorePressableAboveNotice("restore_notice_narrow_window_challenge")
                // The header sits above the challenge row, so it shows whether the menu went back to where it was.
                val back = menuTitle()
                assertTrue("Menu title ${back?.visibleBounds} did not return to ${before.title}",
                    device.wait(Condition<UiDevice, Boolean> { menuTitle()?.visibleBounds == before.title }, 2000L))
            }
        } finally {
            useSections(ListedSections.all)
        }
    }

    /** The preceding notice must not discard the restore's starting position when it makes way for it. */
    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun restoringWhileTheMappingNoticeShowsKeepsTheChallengeControlsClear() {
        assertConsecutiveNoticesKeepRestoreClear(tapExposedTop = true)
    }

    /** Removing the challenge row must not reduce the lift below the height of the mapping notice. */
    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun mappingNoticeLeavesRestorePressableWhenTheChallengeRowDisappears() {
        assertConsecutiveNoticesKeepRestoreClear(tapExposedTop = false)
    }

    private fun assertConsecutiveNoticesKeepRestoreClear(tapExposedTop: Boolean) {
        val setting = "accessibility_non_interactive_ui_timeout_ms"
        val previous = device.executeShellCommand("settings get secure $setting").trim()
        try {
            device.executeShellCommand("settings put secure $setting 20000")
            withWindow("1080x1140", 420) {
                mapAndRestoreUntilNoticeShows(listSection = true, overlapNotices = true, tapExposedTop = tapExposedTop)
                val screen = FeatureScreen()
                assertTrue("Restoring did not bring the challenge row back", waitUntil(5000L) {
                    screen.onMain { screen.vm().challenge.offered != null }
                })
                assertRestorePressableAboveNotice("restore_notice_narrow_window_queued_$tapExposedTop", noticeTimeout = 25_000L)
            }
        } finally {
            device.executeShellCommand(if (previous == "null") "settings delete secure $setting"
                else "settings put secure $setting $previous")
            useSections(ListedSections.all)
        }
    }

    /** Presses the Restore row while the restore notice shows over the menu's bottom, then lets the notice go. */
    private fun assertRestorePressableAboveNotice(capture: String, noticeTimeout: Long = 10_000L) {
        val notice = settledNotice()
        val menu = device.findObject(By.res("play_options")).visibleBounds
        // The rows move up after the notice is laid out, while it is still sliding in.
        val row = menuRow(restoreLabel)
        val rowClear = device.wait(Condition<UiDevice, Boolean> { !Rect.intersects(row.visibleBounds, notice) }, 1000L)
        val rowBounds = row.visibleBounds
        println("Restore row $rowBounds, notice $notice")
        val noticeStillUp = device.hasObject(By.text(str(R.string.autoPlayRestored)))
        row.click()
        val confirmationOpened = device.wait(Until.hasObject(By.text(str(R.string.autoPlayRestoreConfirm))), 5000L)
        takeScreenshot(capture)
        assertTrue("This window must leave no room beside the menu: notice $notice, menu $menu", Rect.intersects(notice, menu))
        assertTrue("Restore row $rowBounds lies under the notice $notice", rowClear)
        assertTrue("Notice left before the row could be pressed", noticeStillUp)
        assertTrue("Restore row did not open its confirmation while the notice showed", confirmationOpened)
        device.pressBack()
        assertTrue("Confirmation did not close", device.wait(Until.gone(By.text(str(R.string.autoPlayRestoreConfirm))), 5000L))
        assertTrue("Notice did not leave", device.wait(Until.gone(By.res(Pattern.compile(".*:id/snackbar_text"))), noticeTimeout))
    }

    /** Where the notice frame rests once it has slid in. */
    private fun settledNotice(): Rect {
        var last = noticeAndWindowOnScreen().first
        repeat(20) {
            SystemClock.sleep(50)
            val now = noticeAndWindowOnScreen().first
            if (now == last) return now
            last = now
        }
        return last
    }

    private fun menuTitle(): UiObject2? =
        device.findObject(By.res("play_options"))?.findObject(By.text(str(R.string.menu)))

    /** Offers a section of [original]'s auto play: its second press to its last, which come apart in time. */
    private fun listOriginalSection() {
        val pack = UniPackFolder(TestUniPack.folder(context)).load().loadDetail()
        val elements = pack.autoPlayTable!!.elements
        val presses = elements.indices.filter { elements[it] is AutoPlay.Element.On }
        val section = (SectionInspector.inspect(pack, presses[1], presses.last()) as SectionInspector.Result.Accepted).section
        useSections(listOf(ListedSection(
            1, section.chain, section.start, section.end, section.targets.size,
            SectionFingerprint(SectionFingerprint.layout(pack, section), SectionFingerprint.sounds(pack, section)),
        )))
    }

    private fun useSections(sections: List<ListedSection>) = loadKoinModules(module { single { SectionCatalog(sections) } })

    /** Runs [block] with the screen set to [size] pixels at [density], then puts the screen back. */
    private fun withWindow(size: String, density: Int, block: () -> Unit) {
        fun override(command: String, label: String) = device.executeShellCommand(command).lineSequence()
            .firstOrNull { it.startsWith(label) }?.substringAfter(":")?.trim()
        val oldSize = override("wm size", "Override size:")
        val oldDensity = override("wm density", "Override density:")
        try {
            device.executeShellCommand("wm size $size")
            device.executeShellCommand("wm density $density")
            block()
        } finally {
            device.executeShellCommand("wm size ${oldSize ?: "reset"}")
            device.executeShellCommand("wm density ${oldDensity ?: "reset"}")
        }
    }

    /** Where the Restore row and the menu's title were when Restore was pressed, before its notice showed. */
    private data class MenuBefore(val restore: Rect, val title: Rect?)

    private fun mapAndRestoreUntilNoticeShows(
        listSection: Boolean = false,
        overlapNotices: Boolean = false,
        tapExposedTop: Boolean = false,
    ): MenuBefore {
        var pressedAt = Rect()
        var title: Rect? = null
        enterPack(if (listSection) ::listOriginalSection else ({}))
        if (listSection) {
            val screen = FeatureScreen()
            assertTrue("The listed section was not offered", waitUntil(10_000L) { screen.onMain { screen.vm().challenge.offered != null } })
        }
        clickRow(str(R.string.autoMapping))
        clickRow(str(R.string.autoMappingApply))
        val file = File(TestUniPack.folder(context), "autoPlay")
        assertTrue("Mapping never saved", waitUntil(30_000L) { file.readText() != original })
        assertTrue("Mapping did not finish", waitUntil(30_000L) { device.hasObject(By.text(str(R.string.autoMapping))) })
        if (listSection) {
            val screen = FeatureScreen()
            assertTrue("Mapping must take the challenge row away", waitUntil(10_000L) { screen.onMain { screen.vm().challenge.offered == null } })
        }
        val rememberPosition: (UiObject2) -> Unit = {
            pressedAt = it.visibleBounds
            title = menuTitle()?.visibleBounds
        }
        if (overlapNotices) {
            assertNotNull("Mapping notice missing", device.wait(Until.findObject(By.text(str(R.string.autoMappingSaved))), 5000L))
            val mappingNotice = settledNotice()
            val row = menuRow(restoreLabel).also(rememberPosition).visibleBounds
            // The old code also clips this row when mapping removes the challenge row. Use its visible top
            // so this regression reaches the queued restore, without scrolling away that restore's overlap.
            val tapY = if (tapExposedTop) minOf(row.centerY(), mappingNotice.top - 5) else row.centerY()
            if (!tapExposedTop) assertTrue("Mapping notice $mappingNotice covers Restore $row", row.bottom <= mappingNotice.top)
            assertTrue("No part of Restore can be pressed above $mappingNotice: $row", tapY >= row.top)
            println("Mapping notice $mappingNotice, restore row $row, tapping ${row.centerX()},$tapY")
            takeScreenshot("mapping_notice_before_queued_restore_$tapExposedTop")
            device.click(row.centerX(), tapY)
            assertTrue("Restore confirmation missing", device.wait(Until.hasObject(By.text(str(R.string.autoPlayRestoreConfirm))), 5000L))
            // A dialog is a separate accessibility window. Read the underlying view rather than the active window's nodes.
            var mappingStillUp = false
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()
                val text = activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
                mappingStillUp = text?.isShown == true && text.text.toString() == str(R.string.autoMappingSaved)
            }
            assertTrue("Mapping notice left before restore was confirmed", mappingStillUp)
            menuRow(str(R.string.autoPlayRestoreApply)).click()
        } else {
            clickRow(restoreLabel, rememberPosition)
            clickRow(str(R.string.autoPlayRestoreApply))
        }
        assertTrue("Restore did not persist", waitUntil(30_000L) { file.readText() == original })
        assertNotNull("Restore notice missing", device.wait(Until.findObject(By.text(str(R.string.autoPlayRestored))), 30_000L))
        return MenuBefore(pressedAt, title)
    }

    private fun assertRestoreNoticeBesideMenu(capture: String) {
        mapAndRestoreUntilNoticeShows()
        // The notice is up for about two seconds: read where it is and press the row before anything slower.
        val (notice, window) = noticeAndWindowOnScreen()
        val menu = device.findObject(By.res("play_options")).visibleBounds
        val noticeStillUp = device.hasObject(By.text(str(R.string.autoPlayRestored)))
        menuRow(restoreLabel).click()
        val confirmationOpened = device.wait(Until.hasObject(By.text(str(R.string.autoPlayRestoreConfirm))), 5000L)
        takeScreenshot(capture)
        assertTrue("Notice $notice is not wholly inside the window $window", window.contains(notice))
        // The whole notice, not only its text: its outer frame is what took the taps.
        assertFalse("Notice $notice overlaps the menu $menu", Rect.intersects(notice, menu))
        assertTrue("Notice left before the row could be pressed", noticeStillUp)
        assertTrue("Restore row did not open its confirmation while the notice showed", confirmationOpened)
    }

    /** The notice frame and the window it is shown in, on screen and not clipped to what is visible. */
    private fun noticeAndWindowOnScreen(): Pair<Rect, Rect> {
        var result: Pair<Rect, Rect>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()
            val content = activity.findViewById<View>(android.R.id.content)
            val text = activity.findViewById<View>(com.google.android.material.R.id.snackbar_text)
            var frame: View = text
            while (frame.parent !== content) frame = frame.parent as View
            fun onScreen(view: View) = IntArray(2).also(view::getLocationOnScreen)
                .let { (x, y) -> Rect(x, y, x + view.width, y + view.height) }
            result = onScreen(frame) to onScreen(content)
        }
        return result!!
    }

    @Test
    fun legacyBackupEnablesRestoreAndCanBeUndoneAfterReopening() {
        assertLegacyRestore("autoPlay")
    }

    @Test
    fun legacyBackupWithLowercaseAutoPlayRestoresAndCanBeUndone() {
        assertLegacyRestore("autoplay")
    }

    private fun assertLegacyRestore(autoPlayName: String) {
        launchToMainScreen()
        val root = TestUniPack.folder(context)
        val file = File(root, autoPlayName)
        val capturePrefix = if (autoPlayName == "autoPlay") "legacy_canonical" else "legacy_lowercase"
        if (autoPlayName != "autoPlay") {
            assertTrue("Could not rename autoplay", File(root, "autoPlay").renameTo(file))
        }
        val legacy = File(root, "autoPlay_۲۰۲۶_۰۹_۰۱-۱۲_۳۰_۰۰")
        val mapped = "d 1000\nt 1 1\nd 100\nt 2 1\nd 100\nt 3 1\n"
        file.writeText(mapped)
        legacy.writeText(original)
        fun assertFiles(current: String, previous: String?) {
            assertEquals(current, file.readText())
            assertEquals(original, legacy.readText())
            val backup = File(root, autoPlayName + "_previous")
            if (previous == null) assertTrue(!backup.exists()) else assertEquals(previous, backup.readText())
            println("Legacy restore files: " + root.listFiles()!!.sortedBy { it.name }
                .joinToString { "${it.name}(${it.length()})" })
        }
        assertFiles(mapped, null)
        openTestPackInPlay()
        openPlayOptions()
        val restoreRow = menuRow(restoreLabel)
        takeScreenshot("${capturePrefix}_before_restore")
        assertTrue("Legacy backup must enable restore", restoreRow.isEnabled)
        clickRow(restoreLabel)
        clickRow(str(R.string.autoPlayRestoreApply))
        assertTrue("Legacy restore did not persist", waitUntil(30_000L) { file.readText() == original })
        assertTrue("Restore did not finish", waitUntil(30_000L) { device.hasObject(By.text(str(R.string.autoMapping))) })
        assertFiles(original, mapped)
        takeScreenshot("${capturePrefix}_restored")
        quitPlayToMain()
        openTestPackInPlay()
        openPlayOptions()
        clickRow(restoreLabel)
        clickRow(str(R.string.autoPlayRestoreApply))
        assertTrue("Undo did not persist", waitUntil(30_000L) { file.readText() == mapped })
        assertTrue("Undo did not finish", waitUntil(30_000L) { device.hasObject(By.text(str(R.string.autoMapping))) })
        assertFiles(mapped, original)
        takeScreenshot("${capturePrefix}_undone")
    }

    @Test
    fun returningThroughTheLauncherIcon_savesWhileThePackListCoversPlay() {
        // An explicit open has a different task-root intent from the launcher. Returning through
        // the real icon then opens a new list above PlayActivity instead of resuming Play directly.
        launchToMainScreen(Intent(context, SplashActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val file = File(TestUniPack.folder(context), "autoPlay")
        val input = "t 1 1\nd 50\n".repeat(3000)
        file.writeText(input)
        // Two distinct files let the in-flight read finish while the next waits for visibility.
        TestUniPack.giveEachPressItsOwnSound(context, 2)
        openTestPackInPlay()
        openPlayOptions()
        val screen = FeatureScreen()
        val vm = screen.vm()
        HeldFirstDurationRead(vm).use { firstRead ->
            clickRow(str(R.string.autoMapping))
            clickRow(str(R.string.autoMappingApply))
            assertTrue("Mapping did not start reading", firstRead.started.await(30, TimeUnit.SECONDS))
            assertTrue("The input must still be mapping before leaving", screen.onMain { vm.autoMappingActive })
            assertEquals("Mapping must not have saved before leaving", input, file.readText())
            takeScreenshot("automapping_before_launcher_return")
            device.pressHome()
            assertTrue("Home did not hide PlayActivity", waitUntil(10_000L) {
                screen.onMain { !vm.screenVisible && !AppVisibility.process.visible.value }
            })
            firstRead.release.countDown()
            assertTrue("The in-flight read did not finish", waitUntil(10_000L) {
                screen.onMain { vm.autoMappingProgress >= 2 }
            })
            assertEquals("The next file must wait while the app is hidden", 1, firstRead.reads.get())
            assertTrue("Mapping must remain pending while hidden", screen.onMain { vm.autoMappingActive })
            assertEquals(input, file.readText())
            // Use the real launcher icon: a bare activity intent does not reproduce its task flags.
            // UiDevice's package-manager lookup can name Settings instead of the actual home app.
            val homeActivity = device.executeShellCommand(
                "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME",
            ).trim()
            val launcherPackage = homeActivity.lineSequence().last().substringBefore('/')
            assertTrue("Could not resolve the default home activity: $homeActivity", '/' in homeActivity)
            screen.node(By.pkg(launcherPackage))
            // A package selector can match a small child such as the app-drawer indicator.
            // Swipe across the display, not that child's bounds, with one device-timed gesture.
            val width = device.displayWidth
            val height = device.displayHeight
            val label = context.applicationInfo.loadLabel(context.packageManager).toString()
            val selector = By.pkg(launcherPackage).text(label)
            fun launcherTexts() = device.findObjects(By.pkg(launcherPackage)).mapNotNull { runCatching { it.text }.getOrNull() }.toSet()
            // The names once they stop changing: the home screen is still filling in when the launcher first shows.
            fun settledTexts(): Set<String> {
                var last = launcherTexts()
                repeat(10) {
                    SystemClock.sleep(300)
                    val now = launcherTexts()
                    if (now == last) return now
                    last = now
                }
                return last
            }
            // A swipe that starts on One UI's dock can leave the home screen in place (Galaxy S10e, Android 12):
            // the drawer is open once the launcher settles on other names or shows the icon. Retry from higher up.
            val home = settledTexts()
            val drawerOpened = listOf(height * 9 / 10, height * 3 / 4, height * 3 / 4).any { fromY ->
                device.executeShellCommand("input swipe ${width / 2} $fromY ${width / 2} ${height / 4} 150")
                device.wait(Condition<UiDevice, Boolean> { it.hasObject(selector) || launcherTexts() != home }, 3_000L) &&
                    (screen.has(selector) || settledTexts() != home)
            }
            assertTrue("The app drawer did not open: ${launcherTexts()}", drawerOpened)
            val drawerList = By.pkg(launcherPackage).scrollable(true)
            // The drawer opens with an animation: wait for the icon or a list to scroll before looking further.
            device.wait(Condition<UiDevice, Boolean> { it.hasObject(selector) || it.hasObject(drawerList) }, 10_000L)
            // Samsung's One UI Home pages its app drawer sideways and reopens it on the page last shown: page back
            // to the first page, then forward to the last. Paging comes first because its pager may be marked
            // scrollable, and scrolling it down swipes up, which closes the drawer (Galaxy S10e, Android 12).
            // A drawer that does not page leaves the names unchanged and stops after one swipe each way.
            pages@ for (fromX in listOf(width / 10, width * 9 / 10)) {
                for (page in 0 until 10) {
                    if (screen.has(selector)) break@pages
                    val before = launcherTexts()
                    device.executeShellCommand("input swipe $fromX ${height / 2} ${width - fromX} ${height / 2} 200")
                    SystemClock.sleep(500)
                    if (launcherTexts() == before) break
                }
            }
            if (!screen.has(selector) && device.hasObject(drawerList)) scrollUntilFound(drawerList, Direction.DOWN, selector)
            val icon = screen.node(selector)
            takeScreenshot("automapping_launcher_icon")
            icon.click()
            screen.closeTaskbarTip(launcherPackage)
            screen.awaitActivity(MainActivity::class.java)
            takeScreenshot("automapping_list_after_launcher_return")
            assertTrue("The pack list must cover the same PlayActivity", screen.onMain {
                !vm.screenVisible
            })
            assertTrue("Mapping did not save behind the pack list", waitUntil(120_000L) {
                screen.onMain { !vm.autoMappingActive }
            })
            assertTrue(screen.resumed() is MainActivity)
            assertEquals("d 1000\n" + "t 1 1\nd 100\n".repeat(2999) + "t 1 1\n", file.readText())
            assertEquals(input, File(file.parentFile, "autoPlay_previous").readText())
            takeScreenshot("automapping_saved_behind_list")
        }
    }

    @Test
    fun lockingAndRotatingDuringMapping_resumesAndSavesAfterUnlock() {
        launchToMainScreen()
        val file = File(TestUniPack.folder(context), "autoPlay")
        val input = "t 1 1\nd 50\n".repeat(1000)
        file.writeText(input)
        // Pad 1 1 cycles through these files, so the mapping is still reading when the test leaves.
        TestUniPack.giveEachPressItsOwnSound(context, SOUND_FILES)
        openTestPackInPlay()
        openPlayOptions()
        val screen = FeatureScreen()
        val vm = screen.vm()
        clickRow(str(R.string.autoMapping))
        clickRow(str(R.string.autoMappingApply))
        assertTrue("Mapping did not start", waitUntil(30_000L) {
            screen.onMain { vm.autoMappingActive && vm.autoMappingProgress > 0 }
        })
        takeScreenshot("automapping_before_lock")
        val activity = screen.resumed()
        val orientation = screen.onMain { activity.requestedOrientation }
        DisplaySettings.OrientationOverride(device, context).use { display ->
            try {
                device.sleep()
                assertTrue("Lock did not hide the play screen", waitUntil(10_000L) {
                    screen.onMain { !vm.screenVisible }
                })
                // The duration read already in flight may finish before the next read waits.
                val paused = screen.onMain { vm.autoMappingProgress }
                SystemClock.sleep(1000)
                screen.onMain {
                    assertTrue("Mapping must remain pending while locked", vm.autoMappingActive)
                    assertTrue("Only the in-flight read may finish behind the lock screen", vm.autoMappingProgress <= paused + 2)
                }
                assertEquals(input, file.readText())

                device.wakeUp()
                device.executeShellCommand("wm dismiss-keyguard")
                assertTrue("Unlock did not resume mapping", waitUntil(30_000L) {
                    screen.onMain { vm.screenVisible && vm.autoMappingProgress > paused }
                })
                takeScreenshot("automapping_after_unlock")
                val rotation = device.displayRotation
                val requested = if (DisplaySettings.rotationShowing(device, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) == rotation)
                    ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                screen.onMain { activity.requestedOrientation = requested }
                display.show(requested)
                assertTrue("Rotation did not keep mapping on the play screen", waitUntil(10_000L) {
                    device.displayRotation != rotation && screen.onMain { vm.screenVisible && vm.autoMappingActive }
                })
                takeScreenshot("automapping_after_rotation")
                assertTrue("Mapping saved notice missing", device.wait(
                    Until.hasObject(By.text(str(R.string.autoMappingSaved))), 120_000L,
                ))
                takeScreenshot("automapping_saved_after_unlock_and_rotation")
                assertTrue("Mapping remained active after saving", waitUntil(10_000L) {
                    screen.onMain { !vm.autoMappingActive }
                })
                assertEquals("d 1000\n" + "t 1 1\nd 100\n".repeat(999) + "t 1 1\n", file.readText())
                assertEquals(input, File(file.parentFile, "autoPlay_previous").readText())
            } finally {
                device.wakeUp()
                device.executeShellCommand("wm dismiss-keyguard")
                screen.onMain { activity.requestedOrientation = orientation }
            }
        }
    }

    @Test
    fun pressingAPadFirstSavesTheSameWaitsAsAnUntouchedPack() {
        launchToMainScreen()
        val root = TestUniPack.folder(context)
        File(root, "sounds/long.wav").writeBytes(TestUniPack.silentWav(400))
        File(root, "sounds/short.wav").writeBytes(TestUniPack.silentWav(250))
        File(root, "keySound").writeText("1 1 1 long.wav\n1 1 1 short.wav\n")
        val file = File(root, "autoPlay")
        val input = "t 1 1\nd 100\nt 1 1\nd 100\nt 1 1\n"
        fun savedAfterPresses(presses: Int): String {
            file.writeText(input)
            openTestPackInPlay()
            val screen = FeatureScreen()
            repeat(presses) { press ->
                val next = listOf("short.wav", "long.wav")[press % 2]
                tapPad(0, 0)
                assertTrue("The press did not use up its sound's turn", waitUntil(5000L) {
                    screen.onMain { screen.vm().unipack.soundGet(0, 0, 0)?.file?.name == next }
                })
            }
            openPlayOptions()
            clickRow(str(R.string.autoMapping))
            clickRow(str(R.string.autoMappingApply))
            assertTrue("Mapping did not save", waitUntil(30_000L) {
                file.readText() != input && screen.onMain { !screen.vm().autoMappingActive }
            })
            takeScreenshot("automapping_after_${presses}_presses")
            quitPlayToMain()
            return file.readText()
        }
        val expected = "d 1000\nt 1 1\nd 400\nt 1 1\nd 250\nt 1 1\n"
        assertEquals("untouched pack", expected, savedAfterPresses(0))
        assertEquals("after one press", expected, savedAfterPresses(1))
    }

    @Test
    fun cancellingKeepsTheOriginalAndExplainsMissingBackup() {
        enterPack()
        clickRow(str(R.string.autoMapping))
        assertTrue("Mapping confirmation missing", device.wait(Until.hasObject(By.text(confirmation)), 5000L))
        clickRow(str(R.string.cancel))
        // Mapping changes the file only seconds after it starts. The question leaves once the app has
        // handled the tap, and mapping started by it would be running or already saved by then.
        assertTrue("Cancel did not close the confirmation", device.wait(Until.gone(By.text(confirmation)), 5000L))
        val screen = FeatureScreen()
        screen.onMain {
            val vm = screen.vm()
            assertFalse("Cancel started mapping", vm.autoMappingActive || vm.autoPlayBackupAvailable)
        }
        assertEquals(original, File(TestUniPack.folder(context), "autoPlay").readText())
        // On a short screen (Galaxy S10e) the restore row ends the visible menu and its explanation is below it.
        val noBackup = By.text(str(R.string.autoPlayNoBackup))
        takeScreenshot("automapping_cancelled_menu")
        assertNotNull(
            "No-backup explanation missing",
            device.wait(Until.findObject(noBackup), 5000L) ?: scrollUntilFound(By.res("play_options"), Direction.DOWN, noBackup),
        )
        assertTrue("Restore must be disabled", !menuRow(restoreLabel).isEnabled)
        takeScreenshot("automapping_cancelled_no_backup")
    }

    private companion object {
        const val SOUND_FILES = 500
    }
}
