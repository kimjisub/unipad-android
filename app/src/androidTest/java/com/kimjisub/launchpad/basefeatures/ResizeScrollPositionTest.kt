package com.kimjisub.launchpad.basefeatures

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.IntSize
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.activity.SettingsActivity
import com.kimjisub.launchpad.activity.FBStoreActivity
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.restore
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.FirebaseStoreCatalog
import com.kimjisub.launchpad.network.fb.StoreVO
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.dsl.module
import java.io.File

/** Real screens on a tablet: compare the first visible row across rotation and window resizing. */
@RunWith(AndroidJUnit4::class)
class ResizeScrollPositionTest : PlaybackScreenTest() {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun libraryKeepsItsFirstVisibleRow() = withTablet {
        addLibraryPacks()
        screen.launch(MainActivity::class.java)
        screen.node(By.textStartsWith("Resize Pack"))
        verifyRoundTrips("library", lazy = true)
        val prefs = PreferenceManager(screen.context)
        val originalOrder = prefs.sortOrder
        try {
            // Choosing the sort in use again turns its direction around.
            val sortNames = listOf(R.string.sort_title, R.string.sort_producer, R.string.sort_download_date)
            compose.onNodeWithContentDescription(screen.text(R.string.sort_order)).performClick()
            compose.onNode(hasText(screen.text(sortNames[prefs.sortMethod.coerceIn(sortNames.indices)]))).performClick()
            compose.waitUntil(timeoutMillis = 10000) { prefs.sortOrder != originalOrder && offset() == 0f }
            rotate(portrait = true)
            rotate(portrait = false)
            assertEquals("Sorting must clear the old resize position", 0f, offset(), 0.02f)
        } finally {
            prefs.restore(PreferenceManager::sortOrder, originalOrder)
        }
    }

    /**
     * A window narrowing past the width where the information panel goes under the list, and widening
     * back, keeps the list where it was: the list moves between the two arrangements, it is not made
     * again. The display is a phone's, about 713dp wide, then 433dp, in landscape.
     */
    @Test fun libraryKeepsItsRowWhenThePanelMovesUnderIt() = withDisplay(PHONE_WIDE) {
        addLibraryPacks()
        screen.launch(MainActivity::class.java)
        screen.node(By.textStartsWith("Resize Pack"))
        lazyList = true
        compose.waitForIdle()
        scroll().performScrollToIndex(12)
        settle()
        val before = offset()
        assertTrue("Fixture must be scrolled: $before", before > 0)
        val firstRow = firstVisibleRow("library", lazy = true)
        assertTrue("The window must start with the panel beside the list", windowWidthDp() >= 560)
        screen.capture("resize-library-panel-beside")
        for ((size, narrow) in listOf(PHONE_NARROW to true, PHONE_WIDE to false)) {
            screen.device.executeShellCommand("wm size $size")
            screen.await("The window did not become ${if (narrow) "narrow" else "wide"} again") { (windowWidthDp() < 560) == narrow }
            settle()
            screen.capture(if (narrow) "resize-library-panel-under" else "resize-library-panel-beside-again")
            val where = if (narrow) "when the panel moved under it" else "when the panel came back beside it"
            assertEquals("The library lost its scroll position $where", before, offset(), 0.02f)
            assertEquals("The library changed its first visible row $where", firstRow, firstVisibleRow("library", lazy = true))
        }
    }

    /**
     * Searching while the window crosses the width where the panel goes under the list keeps the
     * search field focused and the keyboard open, so typing goes on. Moving the list clears focus.
     */
    @Test fun searchKeepsItsFocusAndKeyboardWhenThePanelMovesUnderIt() = withDisplay(PHONE_WIDE) {
        addLibraryPacks()
        screen.launch(MainActivity::class.java)
        screen.node(By.textStartsWith("Resize Pack"))
        compose.onNodeWithContentDescription(screen.text(R.string.transfer_search)).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Resize")
        compose.waitForIdle()
        screen.awaitKeyboardTopOnScreen()
        compose.onNode(hasSetTextAction() and isFocused()).assertExists()
        assertTrue("The window must start with the panel beside the list", windowWidthDp() >= 560)
        for ((size, narrow) in listOf(PHONE_NARROW to true, PHONE_WIDE to false)) {
            screen.device.executeShellCommand("wm size $size")
            screen.await("The window did not become ${if (narrow) "narrow" else "wide"} again") { (windowWidthDp() < 560) == narrow }
            settle()
            val where = if (narrow) "when the panel moved under it" else "when the panel came back beside it"
            screen.await("The search keyboard closed $where") { screen.keyboardTopOnScreen() < screen.device.displayHeight }
            compose.waitForIdle()
            screen.capture(if (narrow) "resize-search-panel-under" else "resize-search-panel-beside-again")
            compose.onNode(hasSetTextAction() and isFocused()).assertExists("The search field lost focus $where")
            compose.onNode(hasSetTextAction() and hasText("Resize")).assertExists("The search query was lost $where")
        }
    }

    /**
     * A search keyboard the user put away with Back stays away when the window crosses the width
     * where the panel goes under the list, and the panel stays in view. The field keeps its focus
     * and its query. The keyboard is watched through each move so even a brief return fails.
     */
    @Test fun searchLeavesAKeyboardPutAwayDownWhenThePanelMovesUnderIt() = withDisplay(PHONE_WIDE) {
        addLibraryPacks()
        screen.launch(MainActivity::class.java)
        screen.node(By.textStartsWith("Resize Pack"))
        compose.onNodeWithContentDescription(screen.text(R.string.transfer_search)).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Resize")
        compose.waitForIdle()
        screen.awaitKeyboardTopOnScreen()
        screen.device.pressBack()
        screen.await("Back did not put the search keyboard away") { !keyboardShown() }
        settle()
        compose.onNode(hasSetTextAction() and isFocused() and hasText("Resize")).assertExists("Back must leave the search open")
        assertTrue("The window must start with the panel beside the list", windowWidthDp() >= 560)
        screen.capture("resize-search-keyboard-away-panel-beside")
        for ((size, narrow) in listOf(PHONE_NARROW to true, PHONE_WIDE to false)) {
            val where = if (narrow) "when the panel moved under it" else "when the panel came back beside it"
            screen.device.executeShellCommand("wm size $size")
            // Watched from the command until a while after the window has the new width. The test's
            // clock lets the app compose only while the test waits for it, so each look waits first.
            val start = SystemClock.uptimeMillis()
            var changedAt = 0L
            while (changedAt == 0L || SystemClock.uptimeMillis() - changedAt < KEYBOARD_WATCH_MILLIS) {
                compose.waitForIdle()
                assertFalse("The keyboard the user put away came back $where", keyboardShown())
                if (changedAt == 0L && (windowWidthDp() < 560) == narrow) changedAt = SystemClock.uptimeMillis()
                assertTrue("The window did not become ${if (narrow) "narrow" else "wide"} again", changedAt > 0 || SystemClock.uptimeMillis() - start < 10_000)
                SystemClock.sleep(50)
            }
            settle()
            assertFalse("The keyboard the user put away came back $where", keyboardShown())
            screen.capture(if (narrow) "resize-search-keyboard-away-panel-under" else "resize-search-keyboard-away-panel-beside-again")
            compose.onNodeWithTag("main_info_panel", useUnmergedTree = true).assertExists("The panel is hidden $where")
            compose.onNode(hasSetTextAction() and isFocused()).assertExists("The search field lost focus $where")
            compose.onNode(hasSetTextAction() and hasText("Resize")).assertExists("The search query was lost $where")
        }
    }

    /**
     * Every settings category fits a tablet's window, so this one runs on a phone's display: on its
     * side it is too short for the community places, and upright or on a larger display they all fit.
     */
    @Test fun settingsKeepsItsScrollOffset() = withDisplay(PHONE_WIDE) {
        screen.launch(SettingsActivity::class.java)
        compose.onNode(hasText(screen.text(R.string.community)) and hasClickAction()).performScrollTo().performClick()
        // The categories beside the content scroll too.
        scrolled = hasScrollAction() and hasAnyDescendant(hasText(screen.text(R.string.discord)))
        verifyRoundTrips("settings", lazy = false, display = PHONE_WIDE, larger = PHONE_LARGER)
    }

    /**
     * The play menu shows all of itself where it can, so this one runs in a window too small for that, where
     * its modes and switches scroll between the title and quit.
     */
    @Test fun playOptionsKeepTheirScrollOffset() = withDisplay(SMALL_WINDOW) {
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        // This rule owns frame advancement, including the loading screen's coroutine.
        compose.waitUntil(timeoutMillis = 10000) {
            screen.onMain { !screen.vm().unipackLoading && !screen.vm().soundLoadingActive && screen.vm().uiLoaded }
        }
        screen.device.pressBack()
        compose.waitForIdle()
        assertTrue("Back must open the options panel", screen.onMain { screen.vm().isOptionWindowVisible })
        verifyRoundTrips("options", lazy = false, display = SMALL_WINDOW, larger = SMALL_WINDOW_LARGER)
    }

    @Test fun storeKeepsItsFirstVisibleRow() = withTablet {
        val prefs = PreferenceManager(screen.context)
        val previousStoreCount = prefs.prevStoreCount
        val fixture = object : StoreCatalog {
            override fun attach(listener: StoreCatalog.Listener) {
                (0 until 30).reversed().forEach { index ->
                    val key = "resize-store-$index"
                    listener.onAdded(StoreVO(code = key, title = "Resize Store $index", producerName = "Test"), key)
                }
                listener.onCount(30)
            }
            override fun detach() {}
        }
        loadKoinModules(module { factory<StoreCatalog> { fixture } })
        try {
            screen.launch(FBStoreActivity::class.java)
            verifyRoundTrips("store", lazy = true)
        } finally {
            screen.close()
            loadKoinModules(module { factory<StoreCatalog> { FirebaseStoreCatalog() } })
            prefs.restore(PreferenceManager::prevStoreCount, previousStoreCount)
        }
    }

    /** Whether the screen under check scrolls a lazy list, which is then the only list it scrolls. */
    private var lazyList = false

    /** What the screen under check scrolls, where that is neither its lazy list nor its last scrolling part. */
    private var scrolled: SemanticsMatcher? = null

    // The main screen also scrolls its tool rail and its information panel; only the pack list
    // scrolls to an index.
    private fun scroll() = compose.onAllNodes(scrolled ?: if (lazyList) hasScrollToIndexAction() else hasScrollAction())
        .let { it[it.fetchSemanticsNodes().lastIndex] }
    private fun offset(): Float = scroll().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    /** Turns the [display] upright and back, then makes it [larger] and restores it: the position must stay. */
    private fun verifyRoundTrips(name: String, lazy: Boolean, display: String = TABLET, larger: String = TABLET_LARGER) {
        lazyList = lazy
        compose.waitForIdle()
        if (lazy) scroll().performScrollToIndex(if (name == "store") 22 else 12)
        else repeat(4) { scroll().performTouchInput { swipeUp() } }
        compose.waitForIdle()
        val before = offset()
        assertTrue("Fixture must be scrolled: $before", before > 0)
        val viewport = viewport()
        val firstRow = firstVisibleRow(name, lazy)
        screen.capture("resize-$name-before")
        rotate(portrait = true)
        screen.capture("resize-$name-tall")
        val tallRange = scroll().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
        println("Resize scroll $name tall: offset=${offset()} max=$tallRange")
        if (name == "library") {
            // Trailing padding can leave a few pixels of range even when every row is visible.
            assertEquals("All added library rows must be visible in the taller window", LIBRARY_PACKS,
                visibleTexts().count { it.text.startsWith("Resize Pack") })
            assertTrue("The original pack must also be visible", visibleTexts().any { it.text == FeatureScreen.TITLE })
        }
        if (name == "settings") assertEquals("All content must fit the taller window, which then moves it to the top", 0f, tallRange, 0f)
        rotate(portrait = false)
        awaitViewport(name, viewport)
        screen.capture("resize-$name-after-rotation")
        assertEquals("$name lost scroll position after rotation", before, offset(), 0.02f)
        assertEquals("$name changed the first visible row", firstRow, firstVisibleRow(name, lazy))
        screen.device.executeShellCommand("wm size $larger")
        settle()
        screen.capture("resize-$name-wide")
        screen.device.executeShellCommand("wm size $display")
        settle()
        awaitViewport(name, viewport)
        screen.capture("resize-$name-after-window-resize")
        assertEquals("$name lost scroll position after window resize", before, offset(), 0.02f)
        assertEquals(firstRow, firstVisibleRow(name, lazy))
        println("Resize scroll $name: offset=$before first=$firstRow preserved across rotation and resize")
    }

    private fun viewport(): IntSize = scroll().fetchSemanticsNode().size

    /**
     * Waits until the list is measured at [expected] again before its position is compared. On Android
     * 13 the taskbar comes back some time after `wm size` restores the display: until then the window
     * is a taskbar taller, the offset is clamped to the shorter range (538 read as 418), and the screen
     * restores the position only once the list has its earlier height. A list that never gets that
     * height back fails here with the size it kept.
     */
    private fun awaitViewport(name: String, expected: IntSize) {
        var seen: IntSize? = null
        screen.await({ "$name list did not return to its height before resizing: expected $expected, last $seen" }) {
            compose.waitForIdle()
            viewport().also { seen = it } == expected
        }
        compose.waitForIdle()
    }

    private data class VisibleText(val bounds: Rect, val text: String)

    private fun visibleTexts(): List<VisibleText> {
        compose.waitForIdle()
        val bounds = scroll().fetchSemanticsNode().boundsInWindow
        return compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().map { node ->
                VisibleText(node.boundsInWindow, node.config[SemanticsProperties.Text].joinToString { it.text })
            }.filter { it.bounds.width > 0 && it.bounds.height > 0 &&
                it.bounds.left >= bounds.left && it.bounds.top >= bounds.top && it.bounds.bottom <= bounds.bottom }
    }

    private fun firstVisibleRow(name: String, lazy: Boolean): String {
        if (!lazy) return visibleTexts()
            .minWithOrNull(compareBy<VisibleText> { it.bounds.top }.thenBy { it.bounds.left })?.text
            ?: error("No visible scroll content")
        // Producer names can repeat. Compare the actual first row's stable identity instead.
        val prefix = if (name == "store") "store_pack_" else "main_pack_"
        val bounds = scroll().fetchSemanticsNode().boundsInWindow
        val matcher = SemanticsMatcher("pack row") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }
        return compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.boundsInWindow to it.config[SemanticsProperties.TestTag] }
            .filter { (r, _) -> r.width > 0 && r.height > 0 && r.bottom > bounds.top && r.top < bounds.bottom }
            .minByOrNull { it.first.top }?.second ?: error("No visible pack row")
    }

    private fun rotate(portrait: Boolean) {
        screen.onMain { screen.resumed().requestedOrientation = if (portrait) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        if (portrait) screen.device.setOrientationNatural() else screen.device.setOrientationLeft()
        screen.await("Rotation did not finish") { screen.onMain { screen.resumed().resources.configuration.orientation ==
            if (portrait) Configuration.ORIENTATION_PORTRAIT else Configuration.ORIENTATION_LANDSCAPE } }
        settle()
    }

    /**
     * Whether the keyboard is up, as the window manager places it or as the app is told: under a
     * `wm size` override some keyboards (Samsung's) sit outside the smaller display yet still
     * report themselves open to the app, which then hides the panel for them.
     */
    private fun keyboardShown() = screen.keyboardTopOnScreen() < screen.device.displayHeight || screen.onMain {
        ViewCompat.getRootWindowInsets(screen.resumed().window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    }

    private fun settle() {
        SystemClock.sleep(600)
        screen.freshControls()
        compose.waitForIdle()
    }

    private fun addLibraryPacks() = repeat(LIBRARY_PACKS) { index ->
        val target = File(screen.workspace, "resize-pack-$index")
        screen.pack().copyRecursively(target, overwrite = true)
        File(target, "info").appendText("\ntitle=Resize Pack ${index.toString().padStart(2, '0')}\n")
    }

    private fun windowWidthDp(): Int = screen.onMain { screen.resumed().resources.configuration.screenWidthDp }

    private fun withTablet(action: () -> Unit) = withDisplay(TABLET, action)

    /** Runs [action] on a display of [size] pixels at density 320 in landscape, then restores it. */
    private fun withDisplay(size: String, action: () -> Unit) {
        fun original(command: String) = Regex("Override (?:size|density): (.+)").find(screen.device.executeShellCommand(command))?.groupValues?.get(1)?.trim() ?: "reset"
        val originalSize = original("wm size")
        val density = original("wm density")
        try {
            screen.device.executeShellCommand("wm density 320")
            screen.device.executeShellCommand("wm size $size")
            screen.device.setOrientationLeft()
            action()
        } finally {
            screen.close()
            screen.workspace.listFiles().orEmpty().filter { it.name.startsWith("resize-pack-") }.forEach { it.deleteRecursively(); screen.repo.delete(it.name) }
            screen.device.executeShellCommand("wm size $originalSize")
            screen.device.executeShellCommand("wm density $density")
            screen.device.unfreezeRotation()
        }
    }

    private companion object {
        const val TABLET = "1600x2560"
        const val TABLET_LARGER = "2560x3200"
        /** A phone display at density 320: about 713dp beside the navigation bar in landscape. */
        const val PHONE_WIDE = "720x1600"
        /** The same phone narrowed to about 433dp, below the width where the panel goes under the list. */
        const val PHONE_NARROW = "720x1040"
        /** A larger display that still counts as a phone's: 540dp on its shorter side. */
        const val PHONE_LARGER = "1080x1920"
        /** About 320 x 240 dp on its side, a small pop-up window. */
        const val SMALL_WINDOW = "480x640"
        const val SMALL_WINDOW_LARGER = "720x1600"
        /** How long a keyboard put away is watched after the window takes each new width; the app answers a move within a frame or two. */
        const val KEYBOARD_WATCH_MILLIS = 3000L

        /**
         * Packs added to the library: the wide window must scroll and the tall one must show every row.
         * Android 13 keeps the taskbar in gesture navigation and keeps the window out of the camera
         * cutout, so the tall window is two rows shorter there. The counts are fixed rather than read
         * from the screen, so a list that shrinks still fails.
         */
        val LIBRARY_PACKS = if (Build.VERSION.SDK_INT == Build.VERSION_CODES.TIRAMISU) 13 else 15
    }
}
