package com.kimjisub.launchpad

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.TextView
import com.kimjisub.launchpad.basefeatures.FeatureScreen
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.SplashActivity
import com.kimjisub.launchpad.manager.AppVisibility
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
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
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class AutoMappingDeviceTest : BaseUITest() {
    private val confirmation get() = str(R.string.autoMappingConfirm)
    private val restoreLabel get() = str(R.string.autoPlayRestore)
    private val original = "d 20\non 1 1\non 2 1\nd 50\non 3 1\nd 99\n"

    private fun enterPack() {
        launchToMainScreen()
        File(TestUniPack.folder(context), "autoPlay").writeText(original)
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
            Until.gone(By.res(Pattern.compile(".*:id/snackbar_text"))), noticeWaitMs(),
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
    fun restoreNoticeLiesOverTheMenuAndLeavesRestorePressable() {
        assertRestoreNoticeOverMenu("restore_notice_over_menu")
    }

    /** A tablet's notice is wider than the menu by default; over the menu it must still keep off the pads. */
    @Test
    fun restoreNoticeStaysOverTheMenuOnATabletSizedWindow() {
        // About 960 x 600 dp: the smallest tablet layout, where a notice is narrower than the window.
        withWindow("1000x1600", 266) { assertRestoreNoticeOverMenu("restore_notice_over_menu_tablet") }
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
            assertTrue("Restore row ${back.visibleBounds} did not return to $before",
                device.wait(Condition<UiDevice, Boolean> { back.visibleBounds == before }, 2000L))
        }
    }

    /** The preceding notice must not discard the restore's starting position when it makes way for it. */
    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun restoringWhileTheMappingNoticeShowsKeepsRestoreClearOfTheNextNotice() {
        assertConsecutiveNoticesKeepRestoreClear(tapExposedTop = true)
    }

    /** The rows must move up by at least the mapping notice's height, so the whole Restore row can be pressed. */
    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun mappingNoticeLeavesTheWholeRestoreRowPressable() {
        assertConsecutiveNoticesKeepRestoreClear(tapExposedTop = false)
    }

    private fun assertConsecutiveNoticesKeepRestoreClear(tapExposedTop: Boolean) {
        val setting = "accessibility_non_interactive_ui_timeout_ms"
        val previous = device.executeShellCommand("settings get secure $setting").trim()
        try {
            device.executeShellCommand("settings put secure $setting 20000")
            withWindow("1080x1140", 420) {
                mapAndRestoreUntilNoticeShows(overlapNotices = true, tapExposedTop = tapExposedTop)
                assertRestorePressableAboveNotice("restore_notice_narrow_window_queued_$tapExposedTop", noticeTimeout = 25_000L)
            }
        } finally {
            device.executeShellCommand(if (previous == "null") "settings delete secure $setting"
                else "settings put secure $setting $previous")
        }
    }

    /** Presses the Restore row while the restore notice shows over the menu's bottom, then lets the notice go. */
    private fun assertRestorePressableAboveNotice(capture: String, noticeTimeout: Long = noticeWaitMs()) {
        val notice = settledNotice()
        val menu = device.findObject(By.res("play_options")).visibleBounds
        // The rows move up after the notice is laid out, while it is still sliding in.
        val row = menuRow(restoreLabel)
        val rowClear = device.wait(Condition<UiDevice, Boolean> { !Rect.intersects(drawnRow(restoreLabel), notice) }, 1000L)
        val rowBounds = drawnRow(restoreLabel)
        println("Restore row $rowBounds (touch area ${row.visibleBounds}), notice $notice")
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

    /** Returns where the Restore row was when Restore was pressed, before its notice showed. */
    private fun mapAndRestoreUntilNoticeShows(overlapNotices: Boolean = false, tapExposedTop: Boolean = false): Rect {
        var pressedAt = Rect()
        enterPack()
        clickRow(str(R.string.autoMapping))
        clickRow(str(R.string.autoMappingApply))
        val file = File(TestUniPack.folder(context), "autoPlay")
        assertTrue("Mapping never saved", waitUntil(30_000L) { file.readText() != original })
        assertTrue("Mapping did not finish", waitUntil(30_000L) { device.hasObject(By.text(str(R.string.autoMapping))) })
        val rememberPosition: (UiObject2) -> Unit = { pressedAt = it.visibleBounds }
        if (overlapNotices) {
            assertNotNull("Mapping notice missing", device.wait(Until.findObject(By.text(str(R.string.autoMappingSaved))), 5000L))
            val mappingNotice = settledNotice()
            val row = menuRow(restoreLabel).also(rememberPosition).visibleBounds
            // Without the lift the notice covers part of this row. Tapping its visible top still reaches the queued
            // restore, without scrolling away that restore's overlap.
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
        return pressedAt
    }

    /** The notice lies over the open menu, which already hides the pads under it, and covers no pad left visible. */
    private fun assertRestoreNoticeOverMenu(capture: String) {
        mapAndRestoreUntilNoticeShows()
        assertNoticeOverMenuClearOfPads()
        assertRestorePressableAboveNotice(capture)
    }

    private fun assertNoticeOverMenuClearOfPads() {
        // The whole notice, not only its text: its outer frame is what takes the taps and hides what is under it.
        val notice = settledNotice()
        val menu = device.findObject(By.res("play_options")).visibleBounds
        // The opaque menu already hides the pads under it, so a notice wholly inside it covers none left visible.
        assertTrue("Notice $notice is not wholly over the menu $menu", menu.contains(notice))
        val visiblePads = nativePadBounds().filterNot { menu.contains(it) }
        assertTrue("No visible pads found", visiblePads.isNotEmpty())
        // Where the notice meets a pad left visible, the meeting must lie under the menu.
        assertTrue("Notice $notice covers a visible pad", visiblePads.none { pad ->
            Rect(pad).let { overlap -> overlap.intersect(notice) && !menu.contains(overlap) }
        })
    }

    /**
     * Where the row with [label] is drawn on screen, clipped to what shows. UiAutomator reports a clickable row shorter
     * than 48 dp widened to that touch minimum, past what is drawn; only the drawn row has to stay clear of a notice.
     */
    private fun drawnRow(label: String): Rect {
        var drawn: Rect? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()
            fun roots(view: View): List<ViewRootForTest> = (view as? ViewRootForTest)?.let(::listOf)
                ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { roots(group.getChildAt(it)) } }
                ?: emptyList()
            val window = IntArray(2).also(activity.window.decorView::getLocationOnScreen)
            drawn = roots(activity.window.decorView).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
                .firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true }
                ?.boundsInWindow?.let {
                    Rect(it.left.roundToInt(), it.top.roundToInt(), it.right.roundToInt(), it.bottom.roundToInt())
                        .apply { offset(window[0], window[1]) }
                }
        }
        return checkNotNull(drawn) { "Menu row not drawn: $label" }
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
    fun cancellingKeepsTheOriginalAndShowsNoRestoreWithoutBackup() {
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
        takeScreenshot("automapping_cancelled_menu")
        assertNoRestoreRow()
    }

    /** Fit → one-line notice with Undo → Undo swaps back at once → the Restore row still asks before swapping again. */
    @Test
    fun undoAfterFittingSwapsBackWithoutAsking() {
        enterPack()
        assertNoRestoreRow()
        takeScreenshot("undo_menu_without_backup")
        clickRow(str(R.string.autoMapping))
        clickRow(str(R.string.autoMappingApply))
        val file = File(TestUniPack.folder(context), "autoPlay")
        assertNotNull("Fitted notice missing", device.wait(Until.findObject(By.text(str(R.string.autoMappingSaved))), 30_000L))
        val fitted = file.readText()
        assertTrue(fitted, fitted != original)
        assertNoticeOverMenuClearOfPads()
        menuRow(restoreLabel)
        takeScreenshot("undo_fitted_notice")

        device.findObject(By.res(Pattern.compile(".*:id/snackbar_action")).text(str(R.string.undo))).click()
        assertTrue("Undo did not swap back", waitUntil(30_000L) { file.readText() == original })
        assertFalse("Undo must not ask first", device.hasObject(By.text(str(R.string.autoPlayRestoreConfirm))))
        assertNotNull("Restored notice missing", device.wait(Until.findObject(By.text(str(R.string.autoPlayRestored))), 30_000L))
        takeScreenshot("undo_restored_notice")

        clickRow(restoreLabel)
        assertTrue("Restore row must ask first", device.wait(Until.hasObject(By.text(str(R.string.autoPlayRestoreConfirm))), 5000L))
        takeScreenshot("undo_restore_confirmation")
        clickRow(str(R.string.autoPlayRestoreApply))
        assertTrue("Restore row did not swap again", waitUntil(30_000L) { file.readText() == fitted })
    }

    /** A notice over the menu goes with it: left behind it would lie over the pads. */
    @Test
    fun closingTheMenuTakesTheNoticeAlong() {
        enterPack()
        clickRow(str(R.string.autoMapping))
        clickRow(str(R.string.autoMappingApply))
        assertNotNull("Fitted notice missing", device.wait(Until.findObject(By.text(str(R.string.autoMappingSaved))), 30_000L))
        val notice = settledNotice()
        val menu = device.findObject(By.res("play_options")).visibleBounds
        assertTrue("Notice $notice is not over the menu $menu", menu.contains(notice))
        val samples = mutableListOf<ClosingSample>()
        val rowsBefore = withSlowedAnimations(device) {
            device.waitForIdle()
            val rowsBefore = closingSample().rowTop
            assertNotNull("Fit row not drawn", rowsBefore)
            pressBackAtOnce()
            // Frame by frame while the menu slides away, uncovering the pads under it: a notice still drawn must lie
            // within the menu where it is drawn at that moment.
            val deadline = SystemClock.uptimeMillis() + 10_000L
            do {
                samples += closingSample()
                SystemClock.sleep(8)
            } while (samples.last().run { noticeShown || menuFrame != null } && SystemClock.uptimeMillis() < deadline)
            rowsBefore
        }
        println("Closing menu $menu: " + samples.joinToString { "${it.noticeFrame}/${it.noticeShown} in ${it.menuFrame}" })
        // With animations off the menu is gone at once, and nothing below would have been looked at.
        assertTrue("The menu was never seen part of the way out: $menu",
            samples.count { it.rowTop != null && it.menuFrame != null && it.menuFrame != menu } >= 3)
        assertFalse("Notice stayed after the menu closed", samples.last().noticeShown)
        assertTrue("Play option panel did not close", device.wait(Until.gone(By.res("play_options")), 5000L))
        takeScreenshot("notice_gone_with_menu")
        val outside = samples.filter { it.noticeShown && it.menuFrame?.contains(it.noticeFrame!!) != true }
        assertTrue("Closing notice lay outside the menu as drawn (open: $menu): " +
            outside.joinToString { "${it.noticeFrame} in ${it.menuFrame}" }, outside.isEmpty())
        // The rows made room for the notice; they slide out as they are instead of dropping back into that room.
        val rowTops = samples.mapNotNull { it.rowTop }
        assertTrue("Menu rows moved from $rowsBefore while the menu closed: $rowTops", rowTops.all { it == rowsBefore })
    }

    /**
     * Undo's own result waits behind the notice whose Undo was pressed until that one has slid out. Closing the menu in
     * between must drop the waiting one too: shown later, it would lie over the pads the menu uncovered.
     */
    @Test
    fun closingTheMenuDropsTheNoticeStillWaitingBehindAnother() {
        val screen = FeatureScreen()
        enterPack()
        clickRow(str(R.string.autoMapping))
        clickRow(str(R.string.autoMappingApply))
        assertNotNull("Fitted notice missing", device.wait(Until.findObject(By.text(str(R.string.autoMappingSaved))), 30_000L))
        val file = File(TestUniPack.folder(context), "autoPlay")
        val vm = screen.vm()
        settledNotice()
        val before = file.readText()
        val shown = mutableListOf<String>()
        withSlowedAnimations(device) {
            val pressed = screen.onMain {
                noticeBar()!!.also { it.findViewById<View>(com.google.android.material.R.id.snackbar_action).performClick() }
            }
            assertTrue("Undo did not end", waitUntil(30_000L) { screen.onMain { !vm.autoMappingActive } })
            assertTrue("Undo did not swap", file.readText() != before)
            // Its result is out by now; with the pressed notice still in the window it has to wait.
            assertTrue("The result did not have to wait behind the pressed notice", screen.onMain { noticeBar() === pressed })
            pressBackAtOnce()
            // Long enough for the pressed notice to leave and the one behind it to come up.
            val start = SystemClock.uptimeMillis()
            while (SystemClock.uptimeMillis() - start < 6000L) {
                val sample = closingSample()
                if (sample.noticeShown && sample.menuFrame?.contains(sample.noticeFrame!!) != true) {
                    shown += "+${SystemClock.uptimeMillis() - start}ms ${sample.noticeFrame} in ${sample.menuFrame}"
                }
                SystemClock.sleep(8)
            }
        }
        takeScreenshot("waiting_notice_dropped_with_menu")
        assertFalse("Play option panel did not close", device.hasObject(By.res("play_options")))
        assertTrue("A notice lay over the pads after the menu closed: ${shown.take(3)} … ${shown.lastOrNull()}", shown.isEmpty())
    }

    /**
     * A pressed notice takes touches until it has slid out, and the swap can be over before that. Undo swaps the
     * autoplay with its backup, so a second tap acting again would bring the fitted one back.
     */
    @Test
    fun tappingUndoTwiceKeepsTheAutoPlayFromBeforeFitting() {
        val screen = FeatureScreen()
        enterPack()
        clickRow(str(R.string.autoMapping))
        clickRow(str(R.string.autoMappingApply))
        assertNotNull("Fitted notice missing", device.wait(Until.findObject(By.text(str(R.string.autoMappingSaved))), 30_000L))
        settledNotice()
        val file = File(TestUniPack.folder(context), "autoPlay")
        assertTrue("Fitting did not change the autoplay", file.readText() != original)
        val vm = screen.vm()
        withSlowedAnimations(device) {
            val pressed = screen.onMain { noticeBar()!! }
            fun tapUndo() {
                val (x, y) = screen.onMain {
                    val undo = pressed.findViewById<View>(com.google.android.material.R.id.snackbar_action)
                    IntArray(2).also(undo::getLocationOnScreen).let { (left, top) -> left + undo.width / 2 to top + undo.height / 2 }
                }
                assertTrue("Undo was not tapped", device.click(x, y))
            }
            tapUndo()
            assertTrue("Undo did not swap back", waitUntil(30_000L) { file.readText() == original && screen.onMain { !vm.autoMappingActive } })
            tapUndo()
            assertTrue("The pressed notice had left before the second tap", screen.onMain { noticeBar() === pressed })
            // A swap starts with the tap itself.
            val swappedAgain = waitUntil(1000L) { screen.onMain { vm.autoMappingActive } || file.readText() != original }
            assertFalse("The second tap swapped the autoplay again", swappedAgain)
        }
        assertNotNull("Restored notice missing", device.wait(Until.findObject(By.text(str(R.string.autoPlayRestored))), 10_000L))
        takeScreenshot("undo_tapped_twice")
        assertEquals("The notice says restored", original, file.readText())
    }

    /** Back without waiting for the screen to settle, which would let the whole slide pass unseen. */
    private fun pressBackAtOnce() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val now = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            assertTrue("Back was not sent", automation.injectInputEvent(KeyEvent(now, now, action, KeyEvent.KEYCODE_BACK, 0), false))
        }
    }

    /** The notice in the window, drawn or not. Read on the main thread. */
    private fun noticeBar(): View? {
        val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()
        val content = activity.findViewById<View>(android.R.id.content)
        var frame: View? = activity.findViewById(com.google.android.material.R.id.snackbar_text)
        while (frame != null && frame.parent !== content) frame = frame.parent as? View
        return frame
    }

    /** [rowTop] is where the fit row starts, wherever the menu has slid to. */
    private class ClosingSample(val noticeFrame: Rect?, val noticeShown: Boolean, val menuFrame: Rect?, val rowTop: Int?)

    /** The notice frame on screen and whether it is still drawn, and the menu on screen while it is drawn. */
    private fun closingSample(): ClosingSample {
        var result: ClosingSample? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()
            val frame = noticeBar()
            val bounds = frame?.let { view ->
                IntArray(2).also(view::getLocationOnScreen).let { (x, y) -> Rect(x, y, x + view.width, y + view.height) }
            }
            // A bar sliding out goes past the bottom of the screen; only what is on it can cover anything.
            val screen = Rect().also(activity.window.decorView::getGlobalVisibleRect)
            val shown = frame != null && frame.isShown && frame.alpha > 0f && bounds!!.intersect(screen)
            fun roots(view: View): List<ViewRootForTest> = (view as? ViewRootForTest)?.let(::listOf)
                ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { roots(group.getChildAt(it)) } }
                ?: emptyList()
            val window = IntArray(2).also(activity.window.decorView::getLocationOnScreen)
            val nodes = roots(activity.window.decorView).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
            val menuFrame = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "play_options" }
                ?.boundsInWindow?.let {
                    Rect(it.left.roundToInt(), it.top.roundToInt(), it.right.roundToInt(), it.bottom.roundToInt())
                        .apply { offset(window[0], window[1]) }
                }
            val label = str(R.string.autoMapping)
            val rowTop = nodes.firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true }
                ?.positionInWindow?.y?.roundToInt()
            result = ClosingSample(bounds, shown, menuFrame, rowTop)
        }
        return result!!
    }

    private fun assertNoRestoreRow() {
        // Neither on screen nor anywhere further down the menu.
        menuRow(str(R.string.autoMapping))
        assertFalse("Restore must not show without a backup", device.hasObject(By.text(restoreLabel)))
        assertFalse("Restore must not show without a backup",
            scrollUntilFound(By.res("play_options"), Direction.DOWN, By.text(restoreLabel)) != null)
        // Back to where the menu was, for the rows pressed next.
        assertNotNull(scrollUntilFound(By.res("play_options"), Direction.UP, By.text(str(R.string.autoMapping))))
    }

    /**
     * How long a result notice can stay up, plus its slide out. From Android 10 it lasts as long as the reader
     * asked text and controls to stay on screen (Accessibility, "Time to take action"): 20 s on some lent phones.
     */
    private fun noticeWaitMs(): Long {
        val shown = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) LONG_NOTICE_MS
        else context.getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(
            LONG_NOTICE_MS, AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_ICONS or
                AccessibilityManager.FLAG_CONTENT_TEXT,
        )
        return shown + NOTICE_EXIT_MS
    }

    private companion object {
        /** Material's LENGTH_LONG, which the notices with Undo use. */
        const val LONG_NOTICE_MS = 2750
        const val NOTICE_EXIT_MS = 3000L
        const val SOUND_FILES = 500
    }
}
