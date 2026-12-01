package com.kimjisub.launchpad

import android.graphics.Rect
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.manager.PreferenceAppUpdateStore
import com.kimjisub.launchpad.manager.UpdateStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same pack and geometry, including the accessibility name of every compact state. */
class AppUpdateLayoutTest : BaseUITest() {
    @Test fun englishDefault() = checkLayout("en", 1f)
    @Test fun koreanDefault() = checkLayout("ko", 1f)
    @Test fun englishLarge() = checkLayout("en", 2f)
    @Test fun koreanLarge() = checkLayout("ko", 2f)

    @Test fun offlineLookupCanRetryWithoutClaimingUpToDate() {
        val source = ControlledSource().apply { error = java.io.IOException("offline") }
        try {
            MainActivity.appUpdateSourceForTest = { source }
            launchToMainScreen()
            val check = device.wait(Until.findObject(By.text(str(R.string.update_check))), 5000L)
            assertNotNull(check)
            check.click()
            assertTrue(device.wait(Until.hasObject(By.text(str(R.string.update_check_failed))), 10000L))
            assertFalse(device.hasObject(By.text(str(R.string.update_none))))
            takeScreenshot("update_lookup_failed")
            source.error = null
            device.findObject(By.text(str(R.string.update_check_again))).click()
            assertTrue(device.wait(Until.hasObject(By.text(str(R.string.update_none))), 10000L))
            device.pressBack()
            findTestPackRow()
        } finally { MainActivity.appUpdateSourceForTest = null }
    }

    @Test fun unsupportedPlayKeepsTheStoreFallbackBehindATap() {
        val source = ControlledSource().apply { answer = UpdateStatus.Unsupported }
        try {
            MainActivity.appUpdateSourceForTest = { source }
            launchToMainScreen()
            assertFalse(device.hasObject(By.text(str(R.string.update_unsupported))))
            val check = device.wait(Until.findObject(By.text(str(R.string.update_check))), 5000L)
            assertNotNull(check)
            check.click()
            assertTrue(device.wait(Until.hasObject(By.text(str(R.string.update_unsupported))), 10000L))
            assertNotNull(device.findObject(By.text(str(R.string.update_check_in_store))))
            takeScreenshot("update_play_unsupported")
            device.pressBack()
            findTestPackRow()
        } finally { MainActivity.appUpdateSourceForTest = null }
    }

    @Test fun backgroundStatusesKeepSearchSelectionSettingsAndImportInFront() {
        val source = ControlledSource()
        try {
            MainActivity.appUpdateSourceForTest = { source }
            launchToMainScreen()
            device.wait(Until.findObject(By.res("main_search")), 5000L).click()
            val field = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5000L)
            assertNotNull("search field missing", field)
            field.text = TestUniPack.TITLE
            findTestPackRow()
            source.emit(UpdateStatus.Downloaded)
            assertTrue("search lost focus", device.findObject(By.clazz("android.widget.EditText")).isFocused)
            assertEquals(TestUniPack.TITLE, device.findObject(By.clazz("android.widget.EditText")).text)
            assertFalse(device.hasObject(By.res("app_update_dialog")))
            takeScreenshot("update_ready_during_search")
            // Back hides the keyboard, then closes the search.
            closeMainSearchWithBack()
            selectTestPack()
            source.emit(UpdateStatus.Failed)
            val selectionKept = device.hasObject(testPackPlayButton())
            if (!selectionKept) {
                takeScreenshot("update-selection-failure")
                ActivityReadiness.captureState(context, device, "update-selection-failure", "state")
                TestCaptures.save(device, "update-selection-failure/input.txt") { it.writeText(device.executeShellCommand("dumpsys input")); true }
                TestCaptures.save(device, "update-selection-failure/windows.txt") { it.writeText(device.executeShellCommand("dumpsys window windows")); true }
            }
            assertTrue("selection was lost", selectionKept)
            assertFalse(device.hasObject(By.res("app_update_dialog")))
            device.pressBack()
            openSettings()
            source.emit(UpdateStatus.Downloaded)
            assertTrue("settings were left", device.hasObject(By.text(str(R.string.settings_storage))))
            assertFalse(device.hasObject(By.res("app_update_dialog")))
            device.pressBack()
            assertTrue(waitForMainScreen())
            clickMainAction(R.string.main_import)
            assertTrue("file picker did not open", waitUntil(10000L) { device.currentPackageName != PACKAGE_NAME })
            val picker = device.currentPackageName
            source.emit(UpdateStatus.Downloaded)
            assertEquals("file picker was left", picker, device.currentPackageName)
            device.pressBack()
            assertTrue(waitForMainScreen())
            assertFalse(device.hasObject(By.res("app_update_dialog")))
            assertTrue(device.wait(Until.hasObject(noticeSaying(R.string.update_ready_title)), 5000L))
        } finally { MainActivity.appUpdateSourceForTest = null }
    }

    @Test fun automaticStatusKeepsKeyboardFocusOnTheUpdateControl() {
        val source = ControlledSource()
        // Compose reports focus moving without marking every node changed; a kept copy would say the old place.
        fun fresh() { if (android.os.Build.VERSION.SDK_INT >= 34) ScreenReader.automation().clearCache() }
        fun control(): androidx.test.uiautomator.UiObject2? {
            fresh()
            return device.findObject(By.res("app_update_notice")) ?: device.findObject(By.res("app_update_check"))
        }
        try {
            MainActivity.appUpdateSourceForTest = { source }
            launchToMainScreen()
            val passed = mutableListOf<String>()
            repeat(20) {
                if (control()?.isFocused != true) {
                    device.pressKeyCode(android.view.KeyEvent.KEYCODE_TAB)
                    device.waitForIdle()
                    fresh()
                    passed += device.findObject(By.focused(true))?.let { "${it.resourceName ?: it.contentDescription ?: it.className} ${it.visibleBounds}" } ?: "nothing"
                }
            }
            assertTrue("could not focus the update control, Tab went through: $passed", control()?.isFocused == true)
            source.emit(UpdateStatus.Downloaded)
            assertTrue(device.wait(Until.hasObject(noticeSaying(R.string.update_ready_title)), 5000L))
            assertTrue("an automatic result moved keyboard focus", control()?.isFocused == true)
            assertFalse(device.hasObject(By.res("app_update_dialog")))
        } finally { MainActivity.appUpdateSourceForTest = null }
    }

    /**
     * With large text a phone has one list panel; an update to tell about sits between the list and the bar
     * of common actions without covering either. A tablet runs this as a phone.
     */
    @Test fun largeTextUpdateNoticeStaysBetweenListAndActions() {
        if (context.resources.configuration.smallestScreenWidthDp < 600) checkUpdateNoticeBetweenListAndActions()
        else DisplaySettings.withPhoneDisplay(device, 1080 to 2400, 420) { checkUpdateNoticeBetweenListAndActions() }
    }

    /** On a 640 × 360 dp screen the library scrolls; a pack selected then is still shown from its top. */
    // Wide enough that a navigation bar and a cutout on the sides still leave room for the side panel.
    @Test fun selectedPackStartsAtItsTopAfterTheLibraryWasScrolled() = DisplaySettings.withPhoneDisplay(device, 1080 to 2400, 480) {
        val source = ControlledSource()
        try {
            MainActivity.appUpdateSourceForTest = { source }
            launchToMainScreen()
            val panel = device.wait(Until.findObject(By.res("main_left_panel")), 5000L)
            assertNotNull("no side panel on a ${device.displayWidth}x${device.displayHeight} screen", panel)
            val body = panel!!.findObject(By.scrollable(true))
            assertNotNull("the library must be taller than its area", body)
            body.scroll(androidx.test.uiautomator.Direction.DOWN, 1f)
            device.waitForIdle()
            findTestPackRow().click()
            assertTrue("pack was not selected", device.wait(Until.hasObject(By.res("main_play_${TestUniPack.FOLDER_NAME}")), 5000L))
            device.waitForIdle()
            takeScreenshot("selected_after_library_scroll")
            val logo = device.findObject(By.desc(str(R.string.cd_logo))).visibleBounds
            val label = device.findObject(By.text(str(R.string.main_selected_eyebrow)))
            assertNotNull("the selected pack's label is scrolled away", label)
            val height = 16 * 480f / 160f
            assertTrue("the selected pack's label is cut: ${label!!.visibleBounds}, logo $logo",
                label.visibleBounds.top >= logo.bottom && label.visibleBounds.height() >= height - 2)
        } finally { MainActivity.appUpdateSourceForTest = null }
    }

    private fun checkUpdateNoticeBetweenListAndActions() {
        val originalLanguage = AppLanguage.get()
        val originalScale = device.executeShellCommand("settings get system font_scale").trim()
        val source = ControlledSource()
        try {
            device.executeShellCommand("settings put system font_scale 2.0")
            AppLanguage.set("en")
            MainActivity.appUpdateSourceForTest = { source }
            launchToMainScreen()
            assertFalse("large text kept the side panel", device.hasObject(By.res("main_left_panel")))
            source.emit(UpdateStatus.Downloaded)
            val notice = device.wait(Until.findObject(noticeSaying(R.string.update_ready_title)), 5000L)
            assertNotNull("update notice missing from the one-panel screen", notice)
            val row = findTestPackRow().visibleBounds
            // A short list does not scroll, so it is found by its tag.
            val list = device.findObject(By.res("main_list"))
            assertNotNull("pack list not found", list)
            assertTrue("the row is outside the list", list!!.visibleBounds.contains(row.centerX(), row.centerY()))
            val settings = device.findObject(mainAction(R.string.setting)).visibleBounds
            takeScreenshot("update_notice_one_panel")
            val bounds = notice!!.visibleBounds
            assertTrue("the list extends behind the update notice: ${list.visibleBounds}, $bounds", list.visibleBounds.bottom <= bounds.top)
            assertTrue("the update notice covers the actions: $bounds, $settings", bounds.bottom <= settings.top)
        } finally {
            MainActivity.appUpdateSourceForTest = null
            device.executeShellCommand(if (originalScale == "null") "settings delete system font_scale" else "settings put system font_scale $originalScale")
            AppLanguage.set(originalLanguage)
        }
    }

    private fun checkLayout(language: String, scale: Float) {
        val originalLanguage = AppLanguage.get()
        val originalScale = device.executeShellCommand("settings get system font_scale").trim()
        val source = ControlledSource()
        try {
            device.executeShellCommand("settings put system font_scale $scale")
            AppLanguage.set(language)
            PreferenceAppUpdateStore(context).apply {
                lastAutoCheckAt = null; declinedAt = null; installPostponedAt = null; downloadRequested = false
            }
            MainActivity.appUpdateSourceForTest = { source }
            launchToMainScreen()
            val original = positions()
            takeScreenshot("update_${language}_${scale}_none")
            source.answer = UpdateStatus.Available
            PreferenceAppUpdateStore(context).lastAutoCheckAt = null
            launchToMainScreen()
            assertTrue("offer missing", waitForState(R.string.update_offer_title))
            val automaticChoices = device.hasObject(By.res("app_update_card"))
            val statePositions = mutableListOf(positions())
            takeScreenshot("update_${language}_${scale}_offer")
            val notice = device.findObject(noticeSaying(R.string.update_offer_title))
            if (notice != null) {
                assertTrue("notice must become enabled", waitUntil(5000L) {
                    device.findObject(By.res("app_update_notice"))?.isEnabled == true
                })
                assertTrue("notice target is too small", notice.visibleBounds.height() >= 48 * context.resources.displayMetrics.density - 2)
                TestCaptures.save(device, "notice-${language}-${scale}.xml") { file -> device.dumpWindowHierarchy(file); true }
                assertTrue("notice could not be tapped", clickFresh(5000L) {
                    device.findObject(By.res("app_update_notice"))?.takeIf { it.isEnabled }
                })
            }
            assertTrue("update choices did not appear", device.wait(Until.hasObject(By.res("app_update_card")), 5000L))
            val download = By.text(str(R.string.update_download))
            if (!device.hasObject(download)) {
                device.findObject(By.scrollable(true))?.scrollUntil(androidx.test.uiautomator.Direction.DOWN, Until.findObject(download))
            }
            assertTrue("tap did not open download choices", device.wait(Until.hasObject(download), 5000L))
            takeScreenshot("update_${language}_${scale}_choices")
            if (notice != null) device.pressBack()
            for ((status, title, suffix) in listOf(
                Triple(UpdateStatus.Downloading(0.4f), R.string.update_downloading_title, "downloading"),
                Triple(UpdateStatus.Downloaded, R.string.update_ready_title, "ready"),
                Triple(UpdateStatus.Failed, R.string.update_failed, "failed"),
            )) {
                source.push(status)
                assertTrue("state missing: $suffix", waitForState(title))
                statePositions += positions()
                takeScreenshot("update_${language}_${scale}_$suffix")
            }
            assertFalse("automatic lookup opened the choices", automaticChoices)
            assertFalse("a background event opened choices", device.hasObject(By.res("app_update_card")))
            statePositions.forEach { assertEquals("update state moved the main contents", original, it) }
            openSettings()
        } finally {
            MainActivity.appUpdateSourceForTest = null
            device.executeShellCommand(if (originalScale == "null") "settings delete system font_scale" else "settings put system font_scale $originalScale")
            AppLanguage.set(originalLanguage)
        }
    }

    private fun waitForState(title: Int): Boolean = waitUntil(10000L) { device.hasObject(By.text(str(title))) }

    /** The small update notice itself, not the update choices' title that shares its text. */
    private fun noticeSaying(title: Int) = By.res("app_update_notice").hasDescendant(By.text(str(title)))

    /**
     * Where the main contents start. With large text an update notice takes room from the list's end,
     * so only each one's top-left corner must stay.
     */
    private fun positions(): List<Pair<Int, Int>> = listOf(
        By.res("main_search"), By.res("main_sort"), mainAction(R.string.setting),
        By.res("main_pack_${TestUniPack.FOLDER_NAME}"),
    ).map { selector ->
        val node = device.wait(Until.findObject(selector), 5000L)
        assertNotNull("main content missing: $selector", node)
        Rect(node.visibleBounds).let { it.left to it.top }
    }
}
