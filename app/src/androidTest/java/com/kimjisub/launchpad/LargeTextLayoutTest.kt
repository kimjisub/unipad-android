package com.kimjisub.launchpad

import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.fail
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.kimjisub.launchpad.activity.MainActivity
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertEquals
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ErrorCollector
import org.junit.runner.RunWith

/**
 * Real screens at the phone's default and largest accessibility settings, and on a 640 × 360 screen,
 * restored after each case: a long title and producer stay readable in full where the list shortens them,
 * and the pack's and library's information and their Close buttons are reachable.
 */
@RunWith(AndroidJUnit4::class)
class LargeTextLayoutTest : BaseUITest() {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val errors = ErrorCollector()

    @Test fun englishDefault() = checkScreens("en", 1f, 420)
    @Test fun koreanDefault() = checkScreens("ko", 1f, 420)
    @Test fun englishLarge420() = checkScreens("en", 2f, 420)
    @Test fun koreanLarge420() = checkScreens("ko", 2f, 420)
    @Test fun englishLarge540() = checkScreens("en", 2f, 540)
    @Test fun koreanLarge540() = checkScreens("ko", 2f, 540)
    @Test fun englishSmallScreen() = checkScreens("en", 1f, 480, SMALL_SCREEN)
    @Test fun koreanSmallScreenLarge() = checkScreens("ko", 2f, 480, SMALL_SCREEN)

    /** With [display] the whole display is set to that phone size (portrait pixels) at [density]. */
    private fun checkScreens(language: String, scale: Float, density: Int, display: Pair<Int, Int>? = null) {
        if (display != null) DisplaySettings.withPhoneDisplay(device, display, density) { checkScreensAt(language, scale, density, display) }
        else checkScreensAt(language, scale, density, null)
    }

    private fun checkScreensAt(language: String, scale: Float, density: Int, display: Pair<Int, Int>?) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val oldLanguage = AppLanguage.get()
        val oldScale = device.executeShellCommand("settings get system font_scale").trim()
        val oldDensity = device.executeShellCommand("wm density")
            .lineSequence().firstOrNull { it.startsWith("Override density:") }?.substringAfter(":")?.trim()
        val prefix = "large_text_${language}_${scale}_${density}${display?.let { "_${it.first}x${it.second}" }.orEmpty()}"
        try {
            TestUniPack.install(context, title = TITLE, producer = PRODUCER)
            seedPackHistory()
            // A sparse file exercises a multi-digit capacity without allocating its contents.
            java.io.RandomAccessFile(java.io.File(TestUniPack.folder(context), "capacity.bin"), "rw").use {
                it.setLength(1234L * 1024 * 1024)
            }
            device.executeShellCommand("settings put system font_scale $scale")
            if (display == null) device.executeShellCommand("wm density $density")
            AppLanguage.set(language)
            launchMainScreen()
            instrumentation.runOnMainSync {
                val config = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().single().resources.configuration
                assertEquals("Font scale not applied", scale, config.fontScale, 0.01f)
                assertEquals("Display density not applied", density, config.densityDpi)
                assertEquals("Language not applied", language, config.locales[0].language)
                println("Device API ${android.os.Build.VERSION.SDK_INT}, ${device.displayWidth}x${device.displayHeight}, language=$language, fontScale=${config.fontScale}, density=${config.densityDpi}")
            }
            assertInitialPackLayout(prefix)
            waitForCapacity("1234 ${str(R.string.mb)}")
            takeScreenshot("${prefix}_main")
            if (scale == 1f && display == null) {
                assertEquals("Default pack row height changed", 64f * density / 160f,
                    compose.onNode(hasTestTag("main_pack_${TestUniPack.FOLDER_NAME}")).fetchSemanticsNode().boundsInRoot.height, 1f)
            }
            val producer = compose.onNode(
                hasText(PRODUCER) and hasAnyAncestor(hasTestTag("main_pack_${TestUniPack.FOLDER_NAME}")),
                useUnmergedTree = true,
            )
            errors.checkSucceeds {
                producer.assertIsDisplayed()
                val layouts = mutableListOf<TextLayoutResult>()
                producer.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                assertTrue("Producer's line is clipped: $layout", layout.getLineBottom(0) <= layout.size.height)
                assertTrue("Producer's visible bounds clip its line", producer.fetchSemanticsNode().boundsInRoot.height >= layout.getLineBottom(0) - 1f)
                null
            }
            checkLibrary(prefix)
            checkActions(prefix)
            checkFooter(prefix)
            openDetailPanel()
            takeScreenshot("${prefix}_detail")
            checkSelectedPack(prefix)
            deselectTestPack(prefix)
            openSettings()
            takeScreenshot("${prefix}_settings")
            errors.checkSucceeds {
                val theme = compose.onNode(hasText(str(R.string.settings_theme)))
                if (scale > 1f) theme.performScrollTo()
                theme.assertIsDisplayed()
                takeScreenshot("${prefix}_settings_scrolled")
                theme.performClick()
                assertTrue("Theme screen did not open", device.wait(Until.hasObject(By.desc(str(R.string.theme_add_title))), 5000L))
                takeScreenshot("${prefix}_theme")
                null
            }
            if (scale == 1f) {
                // Short metadata makes the default-screen pixel comparison independent of marquee timing.
                TestUniPack.install(context)
                seedPackHistory()
                launchMainScreen()
                assertInitialPackLayout("${prefix}_comparison")
                waitForCapacity("0 ${str(R.string.mb)}")
                takeScreenshot("${prefix}_comparison_main")
                openDetailPanel()
                compose.waitForIdle()
                takeScreenshot("${prefix}_comparison_detail")
            }
        } finally {
            device.executeShellCommand(if (oldScale == "null") "settings delete system font_scale"
                else "settings put system font_scale $oldScale")
            if (display == null) device.executeShellCommand("wm density ${oldDensity ?: "reset"}")
            AppLanguage.set(oldLanguage)
            TestUniPack.install(context)
        }
    }

    private fun launchMainScreen() {
        launchToMainScreen()
        // Pack loading can finish after the activity's window appears. Synchronize the rule's
        // clock with that state before UiAutomator reads bounds or taps the initial layout.
        compose.waitUntil(5000L) {
            compose.onAllNodes(hasTestTag("main_pack_${TestUniPack.FOLDER_NAME}"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    /** Check the first UiAutomator bounds before later Compose assertions can change the layout. */
    private fun assertInitialPackLayout(prefix: String) {
        val deadline = android.os.SystemClock.uptimeMillis() + 5000L
        // Preserve the first bounds even if accessibility publishes the sort button later.
        val row = findTestPackRow().visibleBounds
        // Share the row lookup's existing budget rather than extending the initial read deadline.
        val sort = device.wait(Until.findObject(By.res("main_sort")),
            (deadline - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L))
        takeScreenshot("${prefix}_initial_pack_layout")
        assertNotNull("Pack row exists but the sort bar is missing: row=$row", sort)
        val sortBounds = sort!!.visibleBounds
        assertTrue("Pack row $row overlaps the sort bar $sortBounds",
            !sortBounds.isEmpty && row.top >= sortBounds.bottom)
        println("Initial pack layout: sort=$sortBounds, row=$row")
    }

    /** Whether large text or a narrow screen left one list panel with its actions in a bar underneath. */
    private fun onePanel(): Boolean = compose.onAllNodes(hasTestTag("main_left_panel")).fetchSemanticsNodes().isEmpty()

    private fun openDetailPanel() {
        compose.onNode(hasTestTag("main_pack_${TestUniPack.FOLDER_NAME}"))
            .performScrollTo().performClick()
        compose.onNode(hasTestTag("main_play_${TestUniPack.FOLDER_NAME}"))
            .assertIsDisplayed()
    }

    /**
     * Taps the selected pack again to close its detail panel and checks, straight after, that the panel
     * closed while the main screen stayed in front. Once in a large-text run this tap opened the file
     * picker instead, so a failure records where the tap landed and what was laid out at that moment.
     */
    private fun deselectTestPack(prefix: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // Blocking keeps the picker from covering the main screen, so the layout below is what was tapped.
        val picker = instrumentation.addMonitor(
            IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                addDataType("*/*")
            },
            null, true,
        )
        try {
            val row = compose.onNode(hasTestTag("main_pack_${TestUniPack.FOLDER_NAME}")).performScrollTo()
            val rowBounds = row.fetchSemanticsNode().boundsInRoot
            var tap = Offset.Unspecified
            var tapArea = IntSize.Zero
            row.performTouchInput {
                tap = center
                tapArea = visibleSize
                click()
            }
            compose.waitForIdle()
            val detailOpen = compose.onAllNodes(hasTestTag("main_play_${TestUniPack.FOLDER_NAME}"))
                .fetchSemanticsNodes().isNotEmpty()
            var mainResumed = false
            instrumentation.runOnMainSync {
                mainResumed = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .any { it is MainActivity }
            }
            if (!detailOpen && mainResumed && picker.hits == 0) return
            takeScreenshot("${prefix}_deselect_failure")
            val layout = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
                .joinToString("\n") { root ->
                    generateSequence(listOf(root)) { level -> level.flatMap { it.children }.ifEmpty { null } }
                        .flatten()
                        .filter { it.config.contains(SemanticsProperties.TestTag) || it.config.contains(SemanticsActions.OnClick) }
                        .joinToString("\n") { "  ${it.config.getOrNull(SemanticsProperties.TestTag)} " +
                            "${it.config.getOrNull(SemanticsProperties.Text) ?: it.config.getOrNull(SemanticsProperties.ContentDescription)} " +
                            "${it.boundsInRoot}" }
                }
            fail("Tapping the selected pack did not return to the main list: detailOpen=$detailOpen, " +
                "mainResumed=$mainResumed, filePickerStarts=${picker.hits}, rowBefore=$rowBounds, " +
                "tap=${rowBounds.topLeft + tap} within $tapArea, laid out:\n$layout")
        } finally {
            instrumentation.removeMonitor(picker)
        }
    }

    /**
     * Waits until the side panel shows the library's size, which is measured after the list appears. The
     * one-panel layout shows it only in the library dialog, which [checkLibrary] reads.
     */
    private fun waitForCapacity(value: String) {
        if (onePanel()) return
        compose.waitUntil(10000L) {
            compose.onAllNodes(hasText(value, substring = true) and hasAnyAncestor(hasTestTag("main_left_panel")), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun seedPackHistory() {
        val dao = com.kimjisub.launchpad.db.AppDatabase.getInstance(context).unipackDAO()
        dao.delete(TestUniPack.FOLDER_NAME)
        dao.insert(com.kimjisub.launchpad.db.ent.Unipack(
            TestUniPack.FOLDER_NAME, false, 0,
            fixtureDate(2022), fixtureDate(2021),
        ))
    }

    private fun fixtureDate(year: Int): java.util.Date = java.util.Date.from(
        java.time.LocalDate.of(year, 1, 1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant(),
    )

    /**
     * The library's numbers and version: in the side panel and behind Library info, or with one panel only
     * behind the bar's Library button, which opens them in a dialog whose Close button is reachable.
     */
    private fun checkLibrary(prefix: String) {
        if (!onePanel()) {
            errors.checkSucceeds {
                compose.onNode(hasContentDescription(str(R.string.cd_logo))).assertIsDisplayed()
                for (text in listOf(BuildConfig.VERSION_NAME, plural(R.plurals.main_library_packs, 1))) {
                    val node = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag("main_left_panel")), useUnmergedTree = true)
                    scrollIfNeeded(node)
                    assertReadable(node)
                }
                null
            }
        }
        clickAction(if (onePanel()) R.string.main_library else R.string.main_library_info)
        val dialog = hasAnyAncestor(hasTestTag("main_library_info"))
        val labels = listOf(str(R.string.MPT_playCount), str(R.string.MTP_count), str(R.string.MTP_size),
            "0", "1", "1234 ${str(R.string.mb)}", BuildConfig.VERSION_NAME)
        for ((index, text) in labels.withIndex()) {
            errors.checkSucceeds {
                val node = compose.onNode(hasText(text) and dialog, useUnmergedTree = true)
                scrollIfNeeded(node)
                takeScreenshot("${prefix}_library_$index")
                assertReadable(node)
                null
            }
        }
        closeDialog("main_library_info")
    }

    /** Store, Import and Settings in the side panel or the bar, each readable and big enough to press. */
    private fun checkActions(prefix: String) {
        val actions = listOf(R.string.store, R.string.main_import, R.string.setting) +
            if (onePanel()) R.string.main_library else R.string.main_library_info
        takeScreenshot("${prefix}_actions")
        for (action in actions) {
            errors.checkSucceeds {
                val button = compose.onNode(hasText(str(action)) and hasClickAction())
                button.assertIsDisplayed()
                assertTrue("'${str(action)}' is lower than 48dp",
                    button.fetchSemanticsNode().boundsInRoot.height >= 48 * context.resources.displayMetrics.density - 1f)
                assertReadable(compose.onNode(hasText(str(action)) and hasAnyAncestor(hasClickAction()), useUnmergedTree = true))
                null
            }
        }
    }

    private fun checkFooter(prefix: String) {
        val labels = buildList {
            add(R.string.guide_download_new)
            add(R.string.guide_import_external)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) add(R.string.guide_restore_packs)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            compose.onNode(hasText(str(R.string.guide_restore_packs)), useUnmergedTree = true)
                .assertDoesNotExist()
        }
        for (label in labels) {
            errors.checkSucceeds {
                // The list is lazy: a long row can leave the actions after it not composed until scrolled to.
                compose.onNode(hasTestTag("main_list")).performScrollToNode(hasText(str(label)))
                val node = compose.onNode(hasText(str(label)), useUnmergedTree = true)
                node.performScrollTo()
                takeScreenshot("${prefix}_footer_${label}")
                assertReadable(node)
                null
            }
        }
        // The checks after this one find the pack's row, which a scrolled lazy list may no longer compose.
        compose.onNode(hasTestTag("main_list")).performScrollToIndex(0)
    }

    /**
     * The selected pack's whole title and producer, wrapped in the side panel, then its information and
     * actions in the dialog it opens; with one panel the bar's Pack info opens that dialog directly.
     */
    private fun checkSelectedPack(prefix: String) {
        if (!onePanel()) {
            val summary = hasAnyAncestor(hasTestTag("main_detail_${TestUniPack.FOLDER_NAME}"))
            for (text in listOf(TITLE, PRODUCER)) {
                errors.checkSucceeds {
                    val node = compose.onNode(hasText(text) and summary, useUnmergedTree = true)
                    scrollIfNeeded(node)
                    assertReadable(node)
                    null
                }
            }
        }
        clickAction(if (onePanel()) R.string.main_pack_info else R.string.main_pack_manage)
        compose.waitUntil(10000L) {
            compose.onAllNodes(hasText(str(R.string.measuring)), useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        }
        takeScreenshot("${prefix}_manage")
        checkDetailPanel(prefix)
        closeDialog("main_pack_manage")
    }

    /** Presses an action, scrolling to it first when it sits in a scrolling part of the screen. */
    private fun clickAction(label: Int) {
        val matcher = hasText(str(label)) and hasClickAction()
        val action = compose.onNode(matcher)
        if (compose.onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) action.performScrollTo()
        action.performClick()
        compose.waitForIdle()
    }

    /** The dialog's Close button can be scrolled to and pressed, and the dialog then goes away. */
    private fun closeDialog(tag: String) {
        errors.checkSucceeds {
            val close = compose.onNode(hasText(str(R.string.main_close)) and hasClickAction())
            scrollIfNeeded(close)
            close.assertIsDisplayed()
            close.performClick()
            compose.waitUntil(5000L) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isEmpty() }
            null
        }
        if (compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()) device.pressBack()
    }

    private fun plural(id: Int, count: Int) = AppLanguage.localized(context).resources.getQuantityString(id, count, count)

    private fun checkDetailPanel(prefix: String) {
        val panel = hasAnyAncestor(hasTestTag("main_pack_manage"))
        errors.checkSucceeds {
            val node = compose.onNode(hasText(TITLE) and panel, useUnmergedTree = true)
            scrollIfNeeded(node)
            assertReadable(node)
            null
        }
        for (label in listOf(R.string.MPP_downloadedDate, R.string.MPP_lastPlayed,
            R.string.MPP_padSize, R.string.MPP_chain, R.string.MPP_soundFiles, R.string.MPP_ledEvents)) {
            errors.checkSucceeds {
                val node = compose.onNode(hasText(str(label)) and panel, useUnmergedTree = true)
                scrollIfNeeded(node)
                takeScreenshot("${prefix}_detail_${label}")
                assertReadable(node)
                null
            }
        }
        // Literal values come from the fixture's 8x8 pads, two chains, 128 sound mappings and one LED file.
        for ((index, value) in listOf("8 × 8", "2", "128", "1", "0").withIndex()) {
            errors.checkSucceeds {
                val node = compose.onNode(hasText(value) and panel, useUnmergedTree = true)
                scrollIfNeeded(node)
                takeScreenshot("${prefix}_property_$index")
                assertReadable(node)
                null
            }
        }
        for (date in listOf("01/01/2021", "01/01/2022")) {
            errors.checkSucceeds {
                val node = compose.onNode(hasText(date) and panel, useUnmergedTree = true)
                scrollIfNeeded(node)
                takeScreenshot("${prefix}_date_${date.replace('/', '_')}")
                assertReadable(node)
                val layouts = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertEquals("Date wraps into fragments", 1, layouts.single().lineCount)
                null
            }
        }
    }

    private fun scrollIfNeeded(node: SemanticsNodeInteraction) {
        val scrollable = generateSequence(node.fetchSemanticsNode().parent) { it.parent }
            .any { it.config.contains(SemanticsActions.ScrollBy) }
        if (scrollable) node.performScrollTo()
    }

    private fun assertReadable(node: SemanticsNodeInteraction) {
        assertDisplayed(compose, node, if (onePanel()) "main_pack_manage" else "main_left_panel")
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        println("Text '${layout.layoutInput.text}': size=${layout.size}, paragraph=${layout.multiParagraph.width}x${layout.multiParagraph.height}, overflow=${layout.hasVisualOverflow}")
        assertTrue("Text has omitted lines: ${layout.layoutInput.text}", !layout.multiParagraph.didExceedMaxLines)
        // Paragraph width can retain its wider constraint after Text measures to content width.
        // The rendered line extents and visible bounds identify actual clipping.
        for (line in 0 until layout.lineCount) {
            assertTrue("Text line is clipped horizontally: ${layout.layoutInput.text}",
                layout.getLineRight(line) - layout.getLineLeft(line) <= layout.size.width + 1f)
            assertTrue("Visible bounds clip text horizontally: ${layout.layoutInput.text}",
                node.fetchSemanticsNode().boundsInRoot.width >=
                    layout.getLineRight(line) - layout.getLineLeft(line) - 1f)
            assertTrue("Text line is clipped vertically: ${layout.layoutInput.text}",
                layout.getLineBottom(line) <= layout.size.height + 1f)
        }
        assertTrue("Visible bounds clip text: ${layout.layoutInput.text}",
            node.fetchSemanticsNode().boundsInRoot.height >= layout.getLineBottom(layout.lineCount - 1) - 1f)
    }

    companion object {
        private const val TITLE = "A very long performance pack title for larger text checks"
        private const val PRODUCER = "A very long producer name for larger text checks"
        /** 640 × 360 dp at 480 dpi. */
        private val SMALL_SCREEN = 1080 to 1920
    }
}
