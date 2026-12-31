package com.kimjisub.launchpad.basefeatures

import android.content.pm.ActivityInfo
import androidx.core.graphics.drawable.toBitmap
import android.os.LocaleList
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import com.kimjisub.design.view.ChainView
import com.kimjisub.design.view.PadView
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.DisplayOverlays
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.MidiSelectActivity
import com.kimjisub.launchpad.activity.SettingsActivity
import com.kimjisub.launchpad.activity.ThemeActivity
import com.kimjisub.launchpad.activity.TransferActivity
import com.kimjisub.launchpad.adapter.ThemeTool
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.restore
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.regex.Pattern
import com.kimjisub.launchpad.activity.cappedFontScale

@RunWith(AndroidJUnit4::class)
class AppearanceAndInsetsTest : PlaybackScreenTest() {
    @Test fun languageAndSkinSelectionPersistAndPlayLoadsSelectedSkin() {
        assumeTrue("Requires API 33: LocaleManager.applicationLocales", android.os.Build.VERSION.SDK_INT >= 33)
        val prefs = PreferenceManager(screen.context)
        val theme = prefs.selectedTheme
        val localeManager = screen.context.getSystemService(android.app.LocaleManager::class.java)
        val oldLocales = localeManager.applicationLocales
        try {
            var settings = screen.launch(SettingsActivity::class.java)
            screen.node(By.text(screen.text(R.string.midi_connect_title)))
            // The language row is in the Information category; Settings open on Device.
            screen.clickSettingsCategory(R.string.settings_info)
            localeManager.applicationLocales = LocaleList(Locale.KOREAN)
            screen.awaitActivity(SettingsActivity::class.java, "ko")
            assertNotNull("Korean language row missing", screen.scrollTo(By.text("한국어"), Direction.DOWN))
            assertEquals("ko", screen.onMain { screen.resumed().resources.configuration.locales[0].language })
            screen.capture("settings-korean")
            localeManager.applicationLocales = LocaleList(Locale.ENGLISH)
            screen.awaitActivity(SettingsActivity::class.java, "en")
            // Locale handling may retain scroll state. Reopen without saved state to exercise
            // the language row in a newly created Settings screen, whether it fits or needs scrolling.
            val previousSettings = screen.resumed()
            settings.close()
            settings = screen.launch(SettingsActivity::class.java)
            val reopenedSettings = screen.resumed()
            assertNotSame("Settings did not create a new screen", previousSettings, reopenedSettings)
            assertTrue("Previous Settings was not destroyed", screen.onMain { previousSettings.isDestroyed })
            // Read the Device row now: opening Information replaces it, and a gone node cannot be read.
            val topRow = screen.node(By.text(screen.text(R.string.midi_connect_title))).text
            screen.clickSettingsCategory(R.string.settings_info)
            assertNotNull("Settings scroll container missing", screen.device.findObject(By.scrollable(true)))
            val languageVisible = screen.device.hasObject(By.text("English"))
            screen.capture("settings-english-fresh-top")
            android.util.Log.i("LanguageRowRegression", "fresh_settings=true locale=en top_row=$topRow language_visible=$languageVisible")
            assertNotNull("English language row missing", screen.scrollTo(By.text("English"), Direction.DOWN))
            android.util.Log.i("LanguageRowRegression", "language_row_found=true direction=DOWN")
            screen.capture("settings-english-language-row")
            assertEquals("en", screen.onMain { screen.resumed().resources.configuration.locales[0].language })
            screen.clickSettingsCategory(R.string.settings_theme)
            screen.node(By.desc(screen.text(R.string.theme_add_title)))
            val choices = ThemeTool.getThemePackList(screen.context)
            val selected = choices.first { it.id != theme }
            screen.node(By.text(selected.name)).click()
            screen.clickText(R.string.apply)
            screen.await("Selected skin was not persisted after Apply") { prefs.selectedTheme == selected.id }
            assertEquals(selected.id, prefs.selectedTheme)
            screen.device.pressBack()
            screen.clickSettingsCategory(R.string.settings_theme)
            screen.assertAppliedSkinOffersNoApply(
                applied = selected.name, other = choices.first { it.id != selected.id }.name,
                message = "Applied skin offered Apply again",
            )
            screen.capture("selected-skin")
            screen.device.pressBack()
            settings.close()
            screen.openPlay()
            val expected = com.kimjisub.launchpad.manager.loadTheme(screen.context, selected.id, fullLoad = true)
            assertNotNull(expected.btn)
            // Verify the selected skin reached the rendered pad background, not just its preference.
            val actual = screen.onMain {
                val pad = screen.views(screen.resumed().window.decorView).filterIsInstance<PadView>().first()
                pad.findViewById<android.widget.ImageView>(com.kimjisub.design.R.id.background).drawable
            }
            assertNotNull(actual)
            assertTrue("Selected skin did not reach rendered pad pixels", expected.btn!!.toBitmap().sameAs(actual.toBitmap()))
            screen.capture("play-selected-skin")
        } finally {
            prefs.restore(PreferenceManager::selectedTheme, theme)
            localeManager.applicationLocales = oldLocales
        }
    }

    @Test fun rotationKeepsPackAndChainAndPadsStayClearOfBarsAndCutout() {
        onPhoneSizedDisplay { rotateDisplay ->
            DisplayOverlays.with(screen.device, DisplayOverlays.THREE_BUTTON_NAVIGATION, DisplayOverlays.HOLE_CUTOUT) {
                screen.openPlay()
                val vm = screen.vm()
                screen.onMain { vm.chain.value = 1 }
                val activity = screen.resumed()
                val oldOrientation = screen.onMain { activity.requestedOrientation }
                try {
                    awaitSideBarAndCutout()
                    screen.freshControls()
                    for (orientation in listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE)) {
                        screen.onMain { activity.requestedOrientation = orientation }
                        val expected = if (orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) android.view.Surface.ROTATION_90 else android.view.Surface.ROTATION_270
                        if (rotateDisplay) DisplaySettings.keepUserRotation(screen.device, "lock $expected")
                        awaitSideBarAndCutout(expected)
                        screen.freshControls()
                        screen.instrumentation.waitForIdleSync()
                        assertSame(vm, screen.vm())
                        assertEquals(FeatureScreen.TITLE, screen.onMain { vm.unipack.title })
                        assertEquals(1, screen.onMain { vm.chain.value })
                        screen.onMain {
                            val decor = activity.window.decorView
                            val safe = freeArea(decor)!!
                            val controls = screen.views(decor).filter { it is PadView || it is ChainView }.filter { it.width > 0 && it.height > 0 }
                            assertEquals("Incomplete pad grid", 64, controls.count { it is PadView })
                            assertTrue("Chain buttons missing", controls.any { it is ChainView })
                            controls.forEach { assertTrue("Control ${screen.bounds(it)} outside $safe", safe.contains(screen.bounds(it))) }
                        }
                        screen.node(By.desc(screen.text(R.string.menu)))
                        screen.capture("rotation-$orientation")
                    }
                    pressPad(0)
                } finally {
                    screen.onMain { activity.requestedOrientation = oldOrientation }
                }
            }
        }
    }

    @Test fun mainScreenButtonsStayClearOfSideNavigationBarAndCutout() {
        onPhoneSizedDisplay { rotateDisplay ->
            // A landscape phone with 3-button navigation puts the bar on a side, and a punch-hole camera
            // takes the opposite side; both are emulated through the system's own overlays. The main
            // screen opts into edge-to-edge on older versions too and receives both as insets.
            DisplayOverlays.with(screen.device, DisplayOverlays.THREE_BUTTON_NAVIGATION, DisplayOverlays.HOLE_CUTOUT) {
                screen.launch(MainActivity::class.java)
                screen.node(By.text(FeatureScreen.TITLE))
                assertControlsClearOfSideBarAndCutout("main", rotateDisplay) {
                    screen.node(By.desc(screen.text(R.string.store)))
                    screen.node(By.desc(screen.text(R.string.import_unipack)))
                    screen.node(By.res("main_pack_${FeatureScreen.PACK_ID}"))
                }
            }
        }
    }

    @Test fun settingsScreenStaysClearOfSideNavigationBarAndCutout() {
        onPhoneSizedDisplay { rotateDisplay ->
            DisplayOverlays.with(screen.device, DisplayOverlays.THREE_BUTTON_NAVIGATION, DisplayOverlays.HOLE_CUTOUT) {
                screen.launch(SettingsActivity::class.java)
                assertControlsClearOfSideBarAndCutout("settings-info", rotateDisplay) {
                    screen.node(By.text(screen.text(R.string.midi_connect_title)))
                }
                screen.clickText(R.string.settings_storage)
                assertControlsClearOfSideBarAndCutout("settings-storage", rotateDisplay) {
                    screen.node(By.text(screen.text(R.string.transfer_button)))
                }
            }
        }
    }

    @Test fun themeScreenStaysClearOfSideNavigationBarAndCutout() {
        onPhoneSizedDisplay { rotateDisplay ->
            DisplayOverlays.with(screen.device, DisplayOverlays.THREE_BUTTON_NAVIGATION, DisplayOverlays.HOLE_CUTOUT) {
                screen.launch(ThemeActivity::class.java)
                assertControlsClearOfSideBarAndCutout("theme", rotateDisplay) {
                    screen.node(By.desc(screen.text(R.string.theme_add_title)))
                }
            }
        }
    }

    @Test fun transferScreenStaysClearOfSideNavigationBarAndCutout() {
        onPhoneSizedDisplay { rotateDisplay ->
            DisplayOverlays.with(screen.device, DisplayOverlays.THREE_BUTTON_NAVIGATION, DisplayOverlays.HOLE_CUTOUT) {
                launchTransfer(screen.workspace)
                assertControlsClearOfSideBarAndCutout("transfer", rotateDisplay) {
                    screen.node(By.text(FeatureScreen.PACK_ID))
                    screen.node(By.text(screen.text(R.string.transfer_start)))
                }
            }
        }
    }

    @Test fun midiSelectScreenStaysClearOfSideNavigationBarAndCutout() {
        onPhoneSizedDisplay { rotateDisplay ->
            DisplayOverlays.with(screen.device, DisplayOverlays.THREE_BUTTON_NAVIGATION, DisplayOverlays.HOLE_CUTOUT) {
                screen.launch(MidiSelectActivity::class.java)
                assertControlsClearOfSideBarAndCutout("midi-select", rotateDisplay) {
                    screen.node(By.text(screen.text(android.R.string.ok)))
                    screen.node(By.text(screen.text(R.string.midi_lp_mk2)))
                }
            }
        }
    }

    // Twelve rounds in all, split in four so each test, run alone, ends within the connected
    // runner's 10-minute limit on an Android 12 phone, where one round took 63 to 103 seconds and
    // the runner itself 140 to 170.
    @Test fun midiSelectRotatesAfterReopeningFromReverseLandscape() = reopenMidiSelectFromReverseLandscape()

    @Test fun midiSelectRotatesAfterReopeningFromReverseLandscapeAgain() = reopenMidiSelectFromReverseLandscape()

    @Test fun midiSelectRotatesAfterReopeningFromReverseLandscapeThirdTime() = reopenMidiSelectFromReverseLandscape()

    @Test fun midiSelectRotatesAfterReopeningFromReverseLandscapeFourthTime() = reopenMidiSelectFromReverseLandscape()

    private fun reopenMidiSelectFromReverseLandscape() {
        // Repeat the preceding screen's reverse rotation and overlay teardown. Overlapping the
        // overlay changes and a forced rotation left API 33's view wider than its native window.
        repeat(3) {
            screen.install()
            mainScreenButtonsStayClearOfSideNavigationBarAndCutout()
            screen.close()
            screen.install()
            midiSelectScreenStaysClearOfSideNavigationBarAndCutout()
            screen.close()
        }
    }

    /**
     * Uses the device's existing settings; no cutout/navigation overlay is changed during rotation.
     * Whatever navigation mode the device has is printed and named in every failure, since this
     * test covers a side bar only when the device itself uses three-button navigation, and the
     * gesture handle along the bottom when it uses gesture navigation (navigation_mode=2).
     */
    @Test fun midiSelectRotatesWithExistingNavigationSettings() {
        onPhoneSizedDisplay { rotateDisplay ->
            val navigationMode = screen.device.executeShellCommand("settings get secure navigation_mode").trim()
            println("Existing navigation_mode=$navigationMode")
            repeat(10) { iteration ->
                for (type in listOf(MainActivity::class.java, MidiSelectActivity::class.java)) {
                    screen.install()
                    screen.launch(type)
                    for (orientation in listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE)) {
                        val expected = if (orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) android.view.Surface.ROTATION_90 else android.view.Surface.ROTATION_270
                        screen.onMain { screen.resumed().requestedOrientation = orientation }
                        if (rotateDisplay) DisplaySettings.keepUserRotation(screen.device, "lock $expected")
                        screen.await("Requested rotation did not reach window") {
                            screen.onMain { screen.resumed().display!!.rotation == expected }
                        }
                        // A half turn keeps the window's frame; until the rotation animation ends, lists
                        // and controls read mirrored, so wait for that before dragging a list, and check
                        // where the controls are again before reading their bounds.
                        screen.controlsWhereLaidOut(heldMs = ROTATION_ANIMATION_START_MS)
                        // With gesture navigation the handle's strip runs along the bottom. A list may
                        // run on under it as long as its end scrolls clear, as with the tablet's bottom bar.
                        screen.device.findObjects(By.pkg(screen.context.packageName).scrollable(true)).forEach(::scrollToEnd)
                        val controls = screen.controlsWhereLaidOut()
                        val safe = screen.onMain { freeArea(screen.resumed().window.decorView)!! }
                        assertTrue("No controls on ${type.simpleName} (navigation_mode=$navigationMode)", controls.isNotEmpty())
                        val name = "existing-navigation-${iteration}-${type.simpleName}-${orientation}"
                        screen.capture(name)
                        com.kimjisub.launchpad.TestCaptures.save(screen.device, "basefeatures-captures/$name-windows.txt") {
                            it.writeText(screen.device.executeShellCommand("dumpsys window windows"))
                            true
                        }
                        val outside = controls.map { it to it.visibleBounds }.filterNot { (_, bounds) -> safe.contains(bounds) }
                        if (outside.isNotEmpty()) {
                            // The hierarchy names each control the screenshot shows, with its class and parents.
                            com.kimjisub.launchpad.TestCaptures.save(screen.device, "basefeatures-captures/$name.xml") {
                                screen.device.dumpWindowHierarchy(it)
                                true
                            }
                            val rotation = if (orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) "landscape" else "reverse-landscape"
                            fail(outside.joinToString(
                                "; ",
                                prefix = "${type.simpleName} (iteration ${iteration + 1} of 10, $rotation, navigation_mode=$navigationMode, capture $name): ",
                            ) { (control, bounds) ->
                                "control ${describe(control)} $bounds outside $safe"
                            })
                        }
                    }
                    screen.close()
                }
            }
        }
    }

    @Test fun settingsScreenEndsAboveTabletNavigationBar() {
        onTabletWithButtonBar {
            screen.launch(SettingsActivity::class.java)
            assertControlsAboveBottomBar("settings-info") {
                screen.node(By.text(screen.text(R.string.midi_connect_title)))
            }
            screen.clickText(R.string.settings_storage)
            assertControlsAboveBottomBar("settings-storage") {
                screen.node(By.text(screen.text(R.string.transfer_button)))
            }
        }
    }

    @Test fun themeScreenEndsAboveTabletNavigationBar() {
        onTabletWithButtonBar {
            screen.launch(ThemeActivity::class.java)
            assertControlsAboveBottomBar("theme") {
                screen.node(By.desc(screen.text(R.string.theme_add_title)))
            }
        }
    }

    @Test fun transferScreenEndsAboveTabletNavigationBar() {
        withTransferSource { source ->
            onTabletWithButtonBar {
                launchTransfer(source)
                assertControlsAboveBottomBar("transfer") {
                    // The screen lists the folders in the order the file system returns them, so any
                    // of them marks the list as drawn; the first one created can be further down.
                    screen.node(By.text(TRANSFER_FOLDER_PATTERN))
                    screen.node(By.text(screen.text(R.string.transfer_start)))
                }
            }
        }
    }

    @Test fun midiSelectScreenEndsAboveTabletNavigationBar() {
        onTabletWithButtonBar {
            screen.launch(MidiSelectActivity::class.java)
            assertControlsAboveBottomBar("midi-select") {
                screen.node(By.text(screen.text(android.R.string.ok)))
            }
        }
    }

    @Test fun emptyLibraryGuideStaysClearOfGestureNavigation() {
        // At the largest font size the guide no longer fits a landscape phone and scrolls; its end must
        // then stop above the gesture handle.
        val fontScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        try {
            screen.device.executeShellCommand("settings put system font_scale $LARGEST_FONT_SCALE")
            screen.cleanPacks()
            val legacyWindow = android.os.Build.VERSION.SDK_INT < 33
            // Older One UI may hide the bar while the previous Settings window is being rebuilt.
            // Keep the window under test in front during both the navigation change and restore.
            if (legacyWindow) screen.launch(MainActivity::class.java)
            DisplayOverlays.with(screen.device, DisplayOverlays.GESTURAL_NAVIGATION) {
                if (!legacyWindow) screen.launch(MainActivity::class.java)
                val guide = By.text(screen.text(R.string.empty_title))
                screen.node(guide)
                screen.await("Gesture navigation did not reach the window") {
                    screen.onMain {
                        val activity = screen.resumed()
                        val safe = freeArea(activity.window.decorView)
                        safe != null && safe.bottom < activity.windowManager.maximumWindowMetrics.bounds.bottom
                    }
                }
                assertEquals(cappedFontScale(LARGEST_FONT_SCALE.toFloat()), screen.onMain { screen.resumed().resources.configuration.fontScale })
                scrollToEnd(guide)
                screen.node(By.clickable(true).hasDescendant(By.text(screen.text(R.string.empty_file))))
                val controls = screen.freshControls()
                val safe = screen.onMain { freeArea(screen.resumed().window.decorView)!! }
                screen.capture("empty-library-gesture-navigation")
                controls.forEach {
                    val bounds = it.visibleBounds
                    assertTrue("Empty library control ${it.contentDescription ?: it.text} $bounds outside $safe", safe.contains(bounds))
                }
            }
        } finally {
            if (fontScale == "null") screen.device.executeShellCommand("settings delete system font_scale")
            else screen.device.executeShellCommand("settings put system font_scale $fontScale")
        }
    }

    @Test fun mainScreenSearchKeyboardCoversInfoPanelWithoutSqueezingIt() {
        screen.launch(MainActivity::class.java)
        screen.node(By.text(FeatureScreen.TITLE))
        val panel = By.res("main_info_panel")
        val before = screen.node(panel).visibleBounds
        openSearchKeyboard()
        screen.capture("main-search-keyboard")
        assertEquals("Information panel changed size under the search keyboard", before, screen.node(panel).visibleBounds)
    }

    @Test fun mainScreenSearchResultsScrollAboveKeyboard() {
        screen.launch(MainActivity::class.java)
        screen.node(By.text(FeatureScreen.TITLE))
        val keyboardTop = openSearchKeyboard()
        // The list ends with the guiding actions after the last result.
        assertScrollsAboveKeyboard("main-search-results", By.clickable(true).hasDescendant(By.text(screen.text(R.string.guide_import_external))), keyboardTop)
    }

    @Test fun mainScreenNoSearchResultsScrollAboveKeyboard() {
        screen.launch(MainActivity::class.java)
        screen.node(By.text(FeatureScreen.TITLE))
        val keyboardTop = openSearchKeyboard()
        screen.node(By.focused(true)).text = NO_MATCH
        // The "no results" message itself may start under the keyboard, out of the node tree.
        screen.await("Search did not filter the pack out") { !screen.device.hasObject(By.text(FeatureScreen.TITLE)) }
        assertScrollsAboveKeyboard("main-no-search-results", By.text(screen.text(R.string.main_search_clear)), keyboardTop)
    }

    @Test fun transferScreenSearchResultsScrollAboveKeyboardOnTablet() {
        // On a landscape phone the keyboard reaches up to the search field and leaves none of the list
        // in view, so this is checked where some rows stay above it.
        withTransferSource { source ->
            // Directory enumeration order varies between device file systems.
            val names = WorkspaceManager.packFolders(source).map { it.name }
            val first = names.first()
            val query = TRANSFER_FOLDER_PREFIX + if (first.startsWith("${TRANSFER_FOLDER_PREFIX}1")) "0" else "1"
            val lastMatch = names.last { it.startsWith(query) }
            onTabletWithButtonBar {
                launchTransfer(source)
                screen.node(By.text(first))
                val keyboardTop = openSearchKeyboard { screen.click(By.clazz("android.widget.EditText")) }
                // Ten of the packs match, still more than the strip above the keyboard shows.
                screen.node(By.focused(true)).text = query
                screen.await("Search did not filter the packs") { !screen.device.hasObject(By.text(first)) }
                assertScrollsAboveKeyboard("transfer-search-results", By.text(lastMatch), keyboardTop)
            }
        }
    }

    /**
     * Opens a search field with [open] (by default the main screen's) and waits for its keyboard to
     * finish opening; returns the keyboard's top on screen.
     */
    private fun openSearchKeyboard(open: () -> Unit = {
        if (android.os.Build.VERSION.SDK_INT < 33) {
            // Navigation restoration can leave older windows with the previous touch transform.
            // Invoke the displayed button's action; keyboard and scrolling checks remain unchanged.
            screen.accessibilityClick(By.desc(screen.text(R.string.transfer_search)), "Main search click")
        } else screen.clickDescription(R.string.transfer_search)
    }): Int {
        open()
        return screen.awaitKeyboardTopOnScreen()
    }

    /**
     * Drags the results up, as a finger would, in the strip left between the search field and the
     * keyboard until [target] fits above it or stops moving, then checks its bottom clears the keyboard.
     * A target outside the list's viewport may only appear in the node tree once dragged into view.
     */
    private fun assertScrollsAboveKeyboard(name: String, target: BySelector, keyboardTop: Int) {
        val field = screen.node(By.focused(true)).visibleBounds
        var bounds: android.graphics.Rect? = null
        for (drag in 1..MAX_DRAGS) {
            screen.device.swipe(field.centerX(), keyboardTop - DRAG_MARGIN_PX, field.centerX(), field.bottom + DRAG_MARGIN_PX, DRAG_STEPS)
            screen.instrumentation.waitForIdleSync()
            val moved = screen.device.findObject(target)?.visibleBounds
            // A target can precede other actions; keep it in view instead of dragging past it.
            if (moved != null && moved.top >= field.bottom && moved.bottom <= keyboardTop) {
                bounds = moved
                break
            }
            if (moved != null && moved == bounds) break
            bounds = moved
        }
        screen.capture("$name-keyboard")
        assertNotNull("$target never came into view above the keyboard from $keyboardTop", bounds)
        assertTrue("$target $bounds stays under the keyboard from $keyboardTop", bounds!!.bottom <= keyboardTop)
    }

    /** Scrolls the list holding [content] to its end; a list that fits its viewport does not scroll. */
    private fun scrollToEnd(content: BySelector) {
        val list = screen.device.findObject(By.pkg(screen.context.packageName).scrollable(true).hasDescendant(content)) ?: return
        scrollToEnd(list)
    }

    private fun scrollToEnd(list: UiObject2) {
        // After switching navigation modes and rotating, the launcher's swipe-up monitor can still
        // consume a drag near the bottom edge. Start in the middle and scroll to the same list end.
        list.setGestureMarginsPercentage(0.1f, 0.1f, 0.1f, 0.5f)
        // Compose may report no scroll event before reaching the end. Check the rendered rows instead.
        var rows = rowBounds(list)
        for (drag in 1..MAX_DRAGS) {
            list.scroll(Direction.DOWN, 1f)
            screen.instrumentation.waitForIdleSync()
            val moved = rowBounds(list)
            if (moved == rows) break
            rows = moved
        }
    }

    /**
     * A drag can keep recycling rows after the main looper first becomes idle. Accept the bounds
     * only once two reads agree; a stale row invalidates the whole snapshot. This uses the same
     * readiness deadline as the other screen checks and still fails if the rows never settle.
     */
    private fun rowBounds(list: UiObject2): List<android.graphics.Rect> {
        var previous: List<android.graphics.Rect>? = null
        var settled: List<android.graphics.Rect>? = null
        screen.await("Scrollable list rows did not settle after a drag") {
            try {
                val bounds = list.findObjects(By.clickable(true)).map { it.visibleBounds }
                val unchanged = bounds == previous
                previous = bounds
                if (unchanged) settled = bounds
                unchanged
            } catch (_: StaleObjectException) {
                previous = null
                false
            }
        }
        return checkNotNull(settled)
    }

    /**
     * Turns the resumed screen to each landscape rotation, waits until the side navigation bar and the
     * cutout reach its window, and checks every control [ready] waited for, and every other one on
     * screen, lies outside both.
     */
    private fun assertControlsClearOfSideBarAndCutout(name: String, rotateDisplay: Boolean, ready: () -> Unit) {
        for (orientation in listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE)) {
            // Wait for rendered controls and the newly enabled overlays before forcing another
            // window transition, including when the previous test left the screen reversed.
            ready()
            awaitSideBarAndCutout()
            screen.freshControls()
            screen.onMain { screen.resumed().requestedOrientation = orientation }
            val expected = if (orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) android.view.Surface.ROTATION_90 else android.view.Surface.ROTATION_270
            if (rotateDisplay) DisplaySettings.keepUserRotation(screen.device, "lock $expected")
            awaitSideBarAndCutout(expected)
            screen.instrumentation.waitForIdleSync()
            screen.awaitScreenDrawn("$name-side-bar-$orientation")
            ready()
            val controls = screen.freshControls()
            val safe = screen.onMain { freeArea(screen.resumed().window.decorView)!! }
            assertTrue("No $name controls found", controls.isNotEmpty())
            screen.capture("$name-side-bar-$orientation")
            controls.forEach {
                val bounds = it.visibleBounds
                assertTrue("$name control ${it.contentDescription ?: it.resourceName ?: it.text} $bounds outside $safe", safe.contains(bounds))
            }
        }
    }

    private fun awaitSideBarAndCutout(expectedRotation: Int? = null) {
        screen.await("Side navigation bar and cutout did not reach the window (rotation=$expectedRotation)") {
            screen.onMain {
                val activity = screen.resumed()
                val rotation = activity.display!!.rotation
                val landscape = rotation == android.view.Surface.ROTATION_90 || rotation == android.view.Surface.ROTATION_270
                val display = activity.windowManager.maximumWindowMetrics.bounds
                val safe = freeArea(activity.window.decorView)
                landscape && (expectedRotation == null || rotation == expectedRotation) &&
                    safe != null && safe.left > display.left && safe.right < display.right
            }
        }
    }

    /** A side bar needs phone dimensions and portrait natural orientation, including on a tablet. */
    private fun <T> onPhoneSizedDisplay(block: (rotateDisplay: Boolean) -> T): T {
        val settings = DisplaySettings.read(screen.device)
        val (width, height) = settings.size
        val shortest = minOf(width, height)
        if (width < height && shortest * 160 / settings.density <= PHONE_SMALLEST_WIDTH_DP) return block(false)
        // A naturally landscape tablet needs portrait natural dimensions as well as phone density.
        // It can still ignore activity requests, so its display is rotated in each assertion too,
        // where a rotation lock survives the density change. Before Android 15 the rebuilt
        // navigation bar overwrites any lock (DisplaySettings.keepsRotationLock), so there the
        // rotation is left free and the activity's own landscape requests turn the display.
        val lock = DisplaySettings.landscapeLock
        return DisplaySettings.with(
            screen.device,
            size = shortest to maxOf(width, height),
            density = shortest * 160 / PHONE_SMALLEST_WIDTH_DP,
            rotation = lock,
        ) { block(lock != null) }
    }

    /** Tablet metrics settle before switching navigation mode, and restore after its teardown. */
    private fun <T> onTabletWithButtonBar(block: () -> T): T {
        val (width, height) = DisplaySettings.read(screen.device).size
        val density = minOf(width, height) * 160 / TABLET_SMALLEST_WIDTH_DP
        // Older phones support size/density overrides, without the API 33 window-config wait.
        if (android.os.Build.VERSION.SDK_INT < 33) {
            return DisplaySettings.withPhoneDisplay(screen.device, width to height, density) {
                DisplayOverlays.with(screen.device, DisplayOverlays.THREE_BUTTON_NAVIGATION, block = block)
            }
        }
        return DisplaySettings.with(
            screen.device,
            density = density,
            rotation = DisplaySettings.landscapeLock,
        ) {
            DisplayOverlays.with(screen.device, DisplayOverlays.THREE_BUTTON_NAVIGATION, block = block)
        }
    }

    /**
     * Waits until the resumed screen is laid out as a tablet with the navigation bar along its bottom,
     * scrolls every scrollable list on it to its end and checks every control [ready] waited for, and
     * every other one on screen, lies above the bar.
     */
    private fun assertControlsAboveBottomBar(name: String, ready: () -> Unit) {
        screen.await("Tablet layout with a bottom navigation bar did not reach the window") {
            screen.onMain {
                val activity = screen.resumed()
                val safe = freeArea(activity.window.decorView)
                // Before API 36 an activity's landscape request can retain the reverse
                // landscape orientation even when the user's rotation is locked to 90 degrees.
                val rotation = activity.display!!.rotation
                activity.resources.configuration.smallestScreenWidthDp >= TABLET_SMALLEST_WIDTH_DP &&
                    (rotation == android.view.Surface.ROTATION_90 || rotation == android.view.Surface.ROTATION_270) &&
                    safe != null && safe.bottom < activity.windowManager.maximumWindowMetrics.bounds.bottom
            }
        }
        screen.instrumentation.waitForIdleSync()
        screen.awaitScreenDrawn("$name-bottom-bar")
        ready()
        screen.device.findObjects(By.pkg(screen.context.packageName).scrollable(true)).forEach(::scrollToEnd)
        val controls = screen.freshControls()
        val safe = screen.onMain { freeArea(screen.resumed().window.decorView)!! }
        assertTrue("No $name controls found", controls.isNotEmpty())
        screen.capture("$name-bottom-bar")
        controls.forEach {
            val bounds = it.visibleBounds
            assertTrue("$name control ${it.contentDescription ?: it.resourceName ?: it.text} $bounds outside $safe", safe.contains(bounds))
        }
    }

    /** A source folder holding more packs than one screen shows, removed afterwards. */
    private fun withTransferSource(block: (File) -> Unit) {
        val source = File(screen.context.cacheDir, "transfer-insets")
        try {
            source.deleteRecursively()
            repeat(TRANSFER_FOLDERS) { assertTrue(File(source, transferFolderName(it)).mkdirs()) }
            block(source)
        } finally {
            source.deleteRecursively()
        }
    }

    private fun launchTransfer(source: File) = screen.launch(TransferActivity::class.java) {
        putExtra(TransferActivity.EXTRA_SOURCE_TYPE, "workspace")
        putExtra(TransferActivity.EXTRA_SOURCE_PATH, source.path)
    }

    private fun transferFolderName(index: Int) = "$TRANSFER_FOLDER_PREFIX%02d".format(index)

    /** A control's description, resource name or text, then its class, so a failure says which control it is. */
    private fun describe(control: UiObject2): String {
        val label = control.contentDescription ?: control.resourceName ?: control.text
            ?: control.children.firstNotNullOfOrNull { it.contentDescription ?: it.text }
        return "${label ?: "(unlabelled)"} [${control.className}]"
    }

    /** The window's area on screen that neither a system bar nor the display cutout covers. */
    private fun freeArea(decor: android.view.View): android.graphics.Rect? {
        val insets = ViewCompat.getRootWindowInsets(decor)
            ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()) ?: return null
        return screen.bounds(decor).apply { left += insets.left; top += insets.top; right -= insets.right; bottom -= insets.bottom }
    }

    private companion object {
        /** Longer than the system takes to start its rotation animation once the display reports the rotation. */
        const val ROTATION_ANIMATION_START_MS = 500L
        const val NO_MATCH = "zz-no-pack-matches"
        const val LARGEST_FONT_SCALE = "2.0"
        const val MAX_DRAGS = 20
        const val TRANSFER_FOLDER_PREFIX = "insets-pack-"
        val TRANSFER_FOLDER_PATTERN: Pattern = Pattern.compile("${Pattern.quote(TRANSFER_FOLDER_PREFIX)}\\d{2}")
        const val DRAG_MARGIN_PX = 8
        const val DRAG_STEPS = 20
        const val TABLET_SMALLEST_WIDTH_DP = 720
        const val PHONE_SMALLEST_WIDTH_DP = 480
        const val TRANSFER_FOLDERS = 30
    }
}
