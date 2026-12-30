package com.kimjisub.launchpad

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.SystemClock
import com.kimjisub.launchpad.basefeatures.FeatureScreen
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.SplashActivity
import com.kimjisub.launchpad.manager.AppVisibility
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class AutoMappingDeviceTest : BaseUITest() {
    private val original = "d 20\non 1 1\non 2 1\nd 50\non 3 1\nd 99\n"

    private fun enterPack() {
        launchToMainScreen()
        File(TestUniPack.folder(context), "autoPlay").writeText(original)
        openTestPackInPlay()
        openPlayOptions()
    }

    // Fitting has no control on the play screen; what it does to the pack is checked through the view model.
    private fun startMapping() = FeatureScreen().run { onMain { vm().autoMapping() } }

    private fun startRestore() = FeatureScreen().run { onMain { vm().restoreAutoPlay() } }

    private fun awaitFinished(message: String) =
        assertTrue(message, waitUntil(30_000L) { FeatureScreen().run { onMain { !vm().autoMappingActive } } })

    @Test
    fun fittingAndRestoringKeepBothVersionsAcrossReopening() {
        enterPack()
        startMapping()
        val file = File(TestUniPack.folder(context), "autoPlay")
        assertTrue("Mapping never saved", waitUntil(30_000L) { file.readText() != original })
        awaitFinished("Mapping did not finish")
        val mapped = file.readText()
        assertTrue(mapped, mapped.startsWith("d 1000\nt 1 1\nt 2 1\nd 100\nt 3 1"))
        takeScreenshot("automapping_saved")
        quitPlayToMain()
        openTestPackInPlay()
        openPlayOptions()
        startRestore()
        assertTrue("Restore did not persist", waitUntil(30_000L) { file.readText() == original })
        assertTrue("Restore was not told", device.wait(Until.hasObject(By.text(str(R.string.autoPlayRestored))), 30_000L))
        startRestore()
        assertTrue("Second restore did not swap back", waitUntil(30_000L) { file.readText() == mapped })
        takeScreenshot("automapping_restored_again")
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
        assertTrue("Legacy backup must enable restore", waitUntil(10_000L) { FeatureScreen().run { onMain { vm().autoPlayBackupAvailable } } })
        startRestore()
        assertTrue("Legacy restore did not persist", waitUntil(30_000L) { file.readText() == original })
        awaitFinished("Restore did not finish")
        assertFiles(original, mapped)
        takeScreenshot("${capturePrefix}_restored")
        quitPlayToMain()
        openTestPackInPlay()
        openPlayOptions()
        startRestore()
        assertTrue("Undo did not persist", waitUntil(30_000L) { file.readText() == mapped })
        awaitFinished("Undo did not finish")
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
            startMapping()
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
        startMapping()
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
            startMapping()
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

    private companion object {
        const val SOUND_FILES = 500
    }
}
