package com.kimjisub.launchpad

import android.app.Activity
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.google.android.gms.oss.licenses.v2.OssLicensesMenuActivity
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceFirstPlayGuideStore
import com.kimjisub.launchpad.manager.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * Settings Tests
 * Tests for settings functionality
 *
 * Settings is reached from the main screen's Settings icon (the FAB menu is gone). The screen is
 * Compose: a category rail (Info / Storage / Theme) and switch rows found by their title text.
 */
@RunWith(AndroidJUnit4::class)
class SettingsTest : BaseUITest() {

    private val prefs by lazy { PreferenceManager(context) }

    private companion object {
        const val SYSTEM_SETTINGS_PACKAGE = "com.android.settings"
        const val FIRST_PLAY_GUIDE_PREFS = "first_play_guide"
        const val MAX_SETTING_SCROLLS = 8
    }

    /**
     * In a window about as wide as half a phone in split screen, the categories shrink to named
     * icons, so the storage rows keep a readable width instead of one letter per line, and the
     * theme list stays wide enough for the theme names.
     */
    @Test
    fun narrowWindowLeavesTheSettingsContentReadable() {
        val sizes = device.executeShellCommand("wm size").lines()
        val override = sizes.firstOrNull { it.startsWith("Override size:") }?.substringAfter(":")?.trim()
        val (width, height) = sizes.first { it.startsWith("Physical size:") }.substringAfter(":").trim()
            .split("x").map { it.toInt() }
        // The landscape screen about 460 dp wide, as half a phone in split screen, whatever the device.
        val long = 460 * context.resources.displayMetrics.densityDpi / 160
        val short = minOf(minOf(width, height), long * 9 / 10)
        try {
            device.executeShellCommand(if (width > height) "wm size ${long}x${short}" else "wm size ${short}x${long}")
            launchToMainScreen()
            device.findObject(By.desc(str(R.string.setting))).click()
            assertTrue("The settings tab is not the chosen one", waitForTab("settings"))
            val storage = device.wait(Until.findObject(By.pkg(PACKAGE_NAME).desc(str(R.string.settings_storage))), 5000L)
            assertNotNull("The storage category has no name in a narrow window", storage)
            storage!!.click()
            val row = device.wait(Until.findObject(By.pkg(PACKAGE_NAME).text(str(R.string.workspace_app_storage))), 5000L)
            assertNotNull("The storage rows did not appear", row)
            takeScreenshot("settings_narrow_window")
            // Its name fits on one line; squeezed, it ran down the screen a letter at a time, and
            // beside a button it still folded onto two or three.
            val dp = context.resources.displayMetrics.density
            assertTrue("The storage row's name is ${row!!.visibleBounds.height()} px tall", row.visibleBounds.height() <= 30 * dp)
            // The mark that the app's storage goes with the app keeps its room beside the count.
            val mark = device.wait(Until.findObject(By.pkg(PACKAGE_NAME).desc(str(R.string.workspace_desc_app_storage))), 3000L)
            assertNotNull("The app storage mark is missing in a narrow window", mark)
            assertTrue("The app storage mark is ${mark!!.visibleBounds.width()} px wide", mark.visibleBounds.width() >= 10 * dp)

            // The themes beside the settings tab keep their names readable too.
            device.findObject(By.pkg(PACKAGE_NAME).desc(str(R.string.settings_theme))).click()
            val name = device.wait(Until.findObject(By.pkg(PACKAGE_NAME).text(str(R.string.theme_name))), 5000L)
            assertNotNull("The default theme is not listed", name)
            takeScreenshot("theme_narrow_window")
            val readable = 60 * context.resources.displayMetrics.density
            assertTrue("The theme name is squeezed to ${name!!.visibleBounds.width()} px", name.visibleBounds.width() >= readable)
        } finally {
            device.executeShellCommand("wm size ${override ?: "reset"}")
        }
    }

    @Test
    fun testSettingsActivityNavigation() {
        launchToMainScreen()
        takeScreenshot("before_settings_navigation")

        openSettings()
        takeScreenshot("settings_activity")

        // Back leads from the settings tab to the library tab beside the same rail.
        device.pressBack()
        assertTrue("Could not return to the library", waitForTab("library"))
        takeScreenshot("back_from_settings")
    }

    @Test
    fun testMovePacksOpensInsideSettingsTab() {
        launchToMainScreen()
        openSettings()
        openCategory(R.string.settings_storage)
        val move = device.wait(Until.findObject(By.pkg(PACKAGE_NAME).text(str(R.string.transfer_button))), 5000L)
        assertNotNull("No storage location offers moving its packs", move)
        move!!.click()

        // Moving packs opens beside the rail, the settings tab still chosen, instead of over it.
        assertTrue(
            "The move screen did not open",
            device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).text(str(R.string.transfer_start))), 5000L)
        )
        assertTrue("The move screen covered the rail", device.hasObject(By.res("main_rail")))
        assertTrue("The settings tab is not the chosen one beside the move screen", waitForTab("settings"))
        takeScreenshot("move_inside_settings")

        // The arrow is named for screen readers, and it returns to the storage category, still in
        // the settings tab.
        val back = device.findObject(By.pkg(PACKAGE_NAME).desc(str(R.string.menu_back)))
        assertNotNull("The move screen's back arrow has no name", back)
        back.click()
        assertTrue(
            "Back did not return to the storage category",
            device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).text(str(R.string.transfer_button))), 5000L)
        )
        assertTrue("Back left the settings tab", waitForTab("settings"))
    }

    @Test
    fun testMissingTapOrderChoiceShowsNumbersWithoutSaving() {
        withTapOrderChoice(null) {
            repeat(2) {
                launchToMainScreen()
                openSettings()
                openCategory(R.string.settings_play)
                takeScreenshot("tap_order_missing_choice_$it")
                assertTrue("An absent choice should show numbers", settingChecked(R.string.trace_log_classic))
                assertTrue("Opening settings saved a default", !context.getSharedPreferences("data", 0).contains("TraceLogClassic"))
            }
        }
    }

    @Test
    fun testBothTapOrderChoicesSurviveSettingsReopening() {
        for (stored in listOf(false, true)) withTapOrderChoice(stored) {
            repeat(2) {
                launchToMainScreen()
                openSettings()
                openCategory(R.string.settings_play)
                assertEquals("Stored tap order choice changed", stored, settingChecked(R.string.trace_log_classic))
                assertEquals(stored, prefs.traceLogClassic)
                takeScreenshot("tap_order_stored_${stored}_$it")
            }
        }
    }

    /**
     * Settings › Play's first row turns both first-play tips back on. Tapping it opens nothing, leaves
     * the screen where it was and changes no other setting.
     */
    @Test
    fun showFirstPlayTipsAgainOpensNothingAndChangesNoOtherSetting() {
        val guidePrefs = context.getSharedPreferences(FIRST_PLAY_GUIDE_PREFS, 0)
        val savedGuide = guidePrefs.all.toMap()
        val guide = FirstPlayGuide(PreferenceFirstPlayGuideStore(context))
        try {
            assertTrue(
                "Could not store an ended guide",
                guidePrefs.edit().clear()
                    .putString("install", FirstPlayGuide.INSTALL_EXISTING)
                    .putBoolean("ended", true)
                    .putBoolean("store_tip_shown", true)
                    .putBoolean("play_tip_shown", true)
                    .commit()
            )
            assertTrue("The ended guide still offers the play tip", !guide.playTipDue)

            launchToMainScreen()
            openSettings()
            openCategory(R.string.settings_play)
            val settingsActivity = resumedActivity()
            val otherSettings = context.getSharedPreferences("data", 0).all.toMap()

            settingRow(R.string.first_play_set_title).click()
            device.waitForIdle()
            Thread.sleep(1000L)
            takeScreenshot("settings_first_play_tips_again")

            assertTrue("The play tip did not come back", waitUntil { guide.playTipDue })
            assertTrue("The Store tip did not come back for an empty library", guide.storeTipDue(0))
            assertTrue("A direct press was counted by the Settings row", !guide.directPressCounted)
            assertEquals("Tapping the row opened another screen", settingsActivity, resumedActivity())
            assertNotNull("The row left the screen", device.findObject(By.textStartsWith(str(R.string.first_play_set_title))))
            assertEquals("Tapping the row changed another setting", otherSettings, context.getSharedPreferences("data", 0).all.toMap())
        } finally {
            val editor = guidePrefs.edit().clear()
            savedGuide.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                }
            }
            // A failed restore must not hide the test's own failure; the next test starts from what is saved.
            editor.commit()
        }
    }

    private fun withTapOrderChoice(value: Boolean?, action: () -> Unit) {
        val data = context.getSharedPreferences("data", 0)
        val original = if (data.contains("TraceLogClassic")) data.getBoolean("TraceLogClassic", false) else null
        fun store(choice: Boolean?) {
            val editor = data.edit()
            if (choice == null) editor.remove("TraceLogClassic") else editor.putBoolean("TraceLogClassic", choice)
            assertTrue("Could not store test preference", editor.commit())
        }
        try {
            store(value)
            action()
        } finally {
            store(original)
        }
    }

    @Test
    fun testSettingsModification() {
        val original = prefs.traceLogClassic
        try {
            launchToMainScreen()
            takeScreenshot("settings_mod_start")

            openSettings()
            openCategory(R.string.settings_play)
            takeScreenshot("settings_opened")

            // Toggle a play setting and check both the switch and the stored preference
            settingRow(R.string.trace_log_classic).click()
            assertTrue("Switch did not toggle", waitUntil { settingChecked(R.string.trace_log_classic) != original })
            assertEquals("Preference not written", !original, prefs.traceLogClassic)
            takeScreenshot("settings_item_clicked")

            // Move between categories
            device.findObject(By.text(str(R.string.settings_storage))).click()
            assertTrue(
                "Storage category did not open",
                device.wait(Until.gone(By.textStartsWith(str(R.string.trace_log_classic))), 5000L)
            )
            takeScreenshot("settings_item2_clicked")

            openCategory(R.string.settings_play)
            assertTrue(
                "Play category did not reopen",
                device.wait(Until.hasObject(By.textStartsWith(str(R.string.trace_log_classic))), 5000L)
            )

            settingRow(R.string.trace_log_classic).click()
            assertTrue("Switch did not toggle back", waitUntil { settingChecked(R.string.trace_log_classic) == original })
            assertEquals("Preference not restored", original, prefs.traceLogClassic)
            takeScreenshot("settings_scrolled_up")

            device.pressBack()
            assertTrue("Could not return to the main screen from settings", waitForMainScreen())
            takeScreenshot("settings_mod_end")
        } finally {
            prefs.restore(PreferenceManager::traceLogClassic, original)
        }
    }

    /**
     * Test #30: App settings persistence test
     * - Verifies that a changed setting is shown again after the app is closed and relaunched.
     *
     * The app process cannot be killed here: the instrumentation runs inside it. The app is left
     * (Home) and relaunched with a cleared task, so SettingsActivity is rebuilt from preferences.
     */
    @Test
    fun testSettingsPersistence() {
        val original = prefs.slideMode
        try {
            launchToMainScreen()
            takeScreenshot("settings_persistence_start")

            openSettings()
            openCategory(R.string.settings_play)
            takeScreenshot("settings_persistence_opened")

            settingRow(R.string.slide_mode).click()
            assertTrue("Switch did not toggle", waitUntil { settingChecked(R.string.slide_mode) != original })
            takeScreenshot("settings_persistence_item1_clicked")

            device.pressHome()
            device.wait(Until.gone(By.pkg(PACKAGE_NAME)), 5000L)
            takeScreenshot("settings_persistence_app_killed")

            launchToMainScreen()
            takeScreenshot("settings_persistence_app_restarted")

            openSettings()
            openCategory(R.string.settings_play)
            assertTrue(
                "Changed setting was not kept after relaunch",
                waitUntil { settingChecked(R.string.slide_mode) == !original }
            )
            assertEquals("Preference not kept", !original, prefs.slideMode)
            takeScreenshot("settings_persistence_reopened")

            settingRow(R.string.slide_mode).click()
            assertTrue("Switch did not toggle back", waitUntil { settingChecked(R.string.slide_mode) == original })

            device.pressBack()
            assertTrue("Failed to return to main screen after settings persistence test", waitForMainScreen())
            takeScreenshot("settings_persistence_end")
        } finally {
            prefs.restore(PreferenceManager::slideMode, original)
        }
    }

    /**
     * The info rows are drawn from string resources in the device language, not English literals:
     * the language row names the language in its own words and the push identifier hint is translated.
     */
    @Test
    fun testInfoRowsFollowDeviceLanguage() {
        launchToMainScreen()
        openSettings()
        openCategory(R.string.settings_info)

        settingRow(R.string.tap_to_copy)
        assertNotNull(
            "Language row '${str(R.string.language)}' not found",
            device.findObject(By.text(str(R.string.language)))
        )
        takeScreenshot("settings_info_language_${context.resources.configuration.locales[0].language}")

        if (context.resources.configuration.locales[0].language != "en") {
            assertNull("Push identifier hint is still English", device.findObject(By.text("Tap to copy")))
        }
    }

    /**
     * From Android 13 the language row opens the system's language screen for UniPad, which lists
     * UniPad's translations and stays open; going back returns to UniPad's settings even while the
     * Settings app keeps another screen open behind it. Below 13 the row only names the translators
     * and tapping it leaves Settings as it was.
     */
    @Test
    fun testLanguageRowOpensSystemAppLanguageScreen() {
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        try {
            if (modern) openOtherSystemSettingsScreen()
            launchToMainScreen()
            openSettings()
            openCategory(R.string.settings_info)

            settingRow(R.string.language).click()

            if (!modern) {
                assertSettingsStillOpen("language")
                takeScreenshot("settings_language_row_without_system_screen")
                return
            }
            // AOSP names it "한국어"; Samsung adds the region, "한국어(대한민국)".
            val korean = By.pkg(SYSTEM_SETTINGS_PACKAGE).text(Pattern.compile("^한국어.*"))
            val list = device.wait(Until.findObject(By.pkg(SYSTEM_SETTINGS_PACKAGE).scrollable(true)), 10000L)
            assertNotNull("The system language screen for UniPad did not open", list)
            assertNotNull(
                "The system language screen does not list Korean",
                list!!.scrollUntil(Direction.DOWN, Until.findObject(korean))
            )
            Thread.sleep(1500L)
            assertTrue("The system language screen closed by itself", device.hasObject(korean))
            takeScreenshot("settings_language_system_screen")

            device.pressBack()
            assertTrue(
                "Did not return to settings from the system language screen",
                device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).text(str(R.string.settings_storage))), 5000L)
            )
        } finally {
            if (modern) device.executeShellCommand("am force-stop $SYSTEM_SETTINGS_PACKAGE")
        }
    }

    /** Leaves the Settings app on its Wi-Fi screen in the background, as after a user visited it. */
    private fun openOtherSystemSettingsScreen() {
        device.executeShellCommand("am start -a ${Settings.ACTION_WIFI_SETTINGS}")
        assertTrue(
            "The Settings app did not open",
            device.wait(Until.hasObject(By.pkg(SYSTEM_SETTINGS_PACKAGE)), 10000L)
        )
        device.pressHome()
        assertTrue(
            "The Settings app stayed in front after Home",
            device.wait(Until.gone(By.pkg(SYSTEM_SETTINGS_PACKAGE)), 5000L)
        )
    }

    /**
     * With no app on the device for a link (no browser, no mail app), the GitHub row and a community
     * item report it and leave Settings open instead of crashing the app.
     *
     * The handlers are disabled for the test and enabled again after it. A crash kills this process
     * before the finally block runs; enable them by hand then (`pm enable --user 0 <package>`).
     */
    @Test
    fun testLinksWithoutHandlingAppKeepSettingsOpen() {
        val browser = "-a android.intent.action.VIEW -d https://github.com/kimjisub/unipad-android"
        val mail = "-a android.intent.action.SENDTO -d mailto:0226unipad@gmail.com"
        withoutHandlers(browser, mail) {
            launchToMainScreen()
            openSettings()
            openCategory(R.string.settings_info)

            tapWithoutHandlerKeepsSettingsOpen(browser, "GitHub", "settings_github_without_browser") {
                settingRow(R.string.github).click()
            }

            openCategory(R.string.community)
            assertTrue("Community list not found", device.wait(Until.hasObject(By.text(str(R.string.officialHomepage))), 5000L))
            tapWithoutHandlerKeepsSettingsOpen(mail, "community e-mail", "settings_email_without_mail_app") {
                settingRow(R.string.email).click()
            }
        }
    }

    /**
     * Taps a link with [tap] while no app handles [query] and checks Settings stays open.
     *
     * Samsung's One UI can enable a disabled app again the moment its link is tapped (its
     * `auto_disabler` turned Gmail back on, which then opened over Settings). Such a tap never
     * tested the case without a handler: the app it opened is closed and disabled again and the
     * tap repeated, at most [attempts] times. A handler that keeps coming back fails the test,
     * since the case could not be prepared; it never counts as a pass.
     */
    private fun tapWithoutHandlerKeepsSettingsOpen(query: String, link: String, screenshot: String, attempts: Int = 3, tap: () -> Unit) {
        val returned = mutableListOf<List<String>>()
        repeat(attempts) { attempt ->
            assertEquals("An app handles the $link link before it is tapped", emptyList<String>(), handlersOf(query))
            tap()
            device.waitForIdle()
            Thread.sleep(1500L)
            val handlers = handlersOf(query)
            if (handlers.isEmpty()) {
                takeScreenshot(screenshot)
                assertSettingsStillOpen(link)
                return
            }
            returned += handlers
            takeScreenshot("${screenshot}_handler_enabled_again_${attempt + 1}")
            println("The system enabled $handlers again when the $link link was tapped (attempt ${attempt + 1} of $attempts)")
            // Each was disabled for this test or before it; withoutHandlers enables the former afterwards.
            handlers.forEach {
                device.executeShellCommand("am force-stop $it")
                device.executeShellCommand("pm disable-user --user 0 $it")
            }
            assertTrue(
                "Settings did not return after closing $handlers",
                device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).text(str(R.string.settings_storage))), 5000L)
            )
        }
        fail("The system enabled a handler again on every one of $attempts taps of the $link link ($returned); " +
            "the case without a handling app could not be prepared")
    }

    /**
     * The license row opens the library's current license screen (the older one is deprecated), and
     * that screen reads the bundled license list instead of failing. A debug build bundles a
     * single "Debug License Info" entry; a release build bundles the full list. The screen takes the
     * app's window theme, so its status bar is shown or hidden the same way as on Settings.
     */
    @Test
    fun testOpenSourceLicenseRowOpensLicenseList() {
        launchToMainScreen()
        openSettings()
        openCategory(R.string.settings_info)

        val settingsStatusBarVisible = resumedActivityStatusBarVisible()
        settingRow(R.string.openSourceLicense).click()

        assertTrue(
            "The license screen did not open",
            waitUntil(5000L) { resumedActivity() is OssLicensesMenuActivity }
        )
        assertTrue(
            "The license list was not shown",
            device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).text("Debug License Info")), 5000L)
        )
        assertEquals(
            "The license screen shows the status bar differently from Settings",
            settingsStatusBarVisible,
            resumedActivityStatusBarVisible()
        )
        takeScreenshot("settings_open_source_licenses")

        device.pressBack()
        assertTrue(
            "Did not return to settings from the license screen",
            device.wait(Until.hasObject(By.text(str(R.string.settings_storage))), 5000L)
        )
    }

    private fun resumedActivity(): Activity? {
        var activity: Activity? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()
        }
        return activity
    }

    /**
     * Whether the resumed screen shows the status bar. Before Android 11 the inset is no measure of it:
     * the main screen hides the bar through system UI visibility with a stable layout, which keeps
     * reporting the bar's height while it is hidden, so read the fullscreen flags there instead.
     */
    private fun resumedActivityStatusBarVisible(): Boolean? {
        val window = resumedActivity()?.window ?: return null
        var visible: Boolean? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            visible = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                @Suppress("DEPRECATION") // The only record of a hidden status bar before Android 11.
                val hidden = window.attributes.flags and WindowManager.LayoutParams.FLAG_FULLSCREEN != 0 ||
                    window.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_FULLSCREEN != 0
                !hidden
            } else {
                ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.statusBars())
            }
        }
        return visible
    }

    private fun assertSettingsStillOpen(link: String) {
        device.waitForIdle()
        Thread.sleep(1500L)
        assertTrue(
            "Settings did not stay open after tapping the $link link",
            device.hasObject(By.pkg(PACKAGE_NAME).text(str(R.string.settings_storage)))
        )
    }

    /** Chooses a settings category by its name in the category list and waits for it to be shown. */
    private fun openCategory(titleRes: Int) {
        val category = device.wait(Until.findObject(By.pkg(PACKAGE_NAME).text(str(titleRes))), 5000L)
        assertNotNull("Settings category '${str(titleRes)}' not found", category)
        category!!.click()
        device.waitForIdle()
    }

    /** The settings list. The category rail on its left is scrollable too, so take the rightmost one. */
    private fun settingsList(): UiObject2? {
        device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).scrollable(true)), 5000L)
        return device.findObjects(By.pkg(PACKAGE_NAME).scrollable(true)).maxByOrNull { it.visibleBounds.left }
    }

    /**
     * The title text of a settings row (tapping it toggles the row), scrolled into view when it is
     * below. It scrolls a little at a time and looks after each step: where the list sends no scroll
     * events, `scrollUntil` swipes several full pages before looking and passes a row in the middle.
     */
    private fun settingRow(titleRes: Int): UiObject2 {
        val selector = By.textStartsWith(str(titleRes))
        device.wait(Until.findObject(selector), 2000L)?.let { return it }
        repeat(MAX_SETTING_SCROLLS) {
            settingsList()?.scroll(Direction.DOWN, 0.3f)
            device.wait(Until.findObject(selector), 500L)?.let { return it }
        }
        throw AssertionError("Setting '${str(titleRes)}' not found")
    }

    private fun settingChecked(titleRes: Int): Boolean = isSwitchNextToChecked(settingRow(titleRes))
}
