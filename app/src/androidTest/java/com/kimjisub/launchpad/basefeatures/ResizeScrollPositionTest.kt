package com.kimjisub.launchpad.basefeatures

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.activity.SettingsActivity
import com.kimjisub.launchpad.activity.FBStoreActivity
import com.kimjisub.launchpad.manager.PreferenceManager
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

    /**
     * The library must scroll in the wide window and fit whole in the tall one, so that returning to
     * the wide window has to restore a position the tall one could not keep. How many rows the tall
     * window holds depends on the system: on Android 13 it keeps the taskbar in gesture navigation and
     * leaves the camera cutout edge black, about two rows fewer than on Android 15. So the rows the tall
     * window holds are counted first and the fixture is cut to them, up to [LIBRARY_PACKS].
     */
    @Test fun libraryKeepsItsFirstVisibleRow() = withTablet {
        repeat(LIBRARY_PACKS) { index ->
            val target = File(screen.workspace, "resize-pack-$index")
            screen.pack().copyRecursively(target, overwrite = true)
            File(target, "info").appendText("\ntitle=Resize Pack ${index.toString().padStart(2, '0')}\n")
        }
        screen.launch(MainActivity::class.java)
        screen.node(By.textStartsWith("Resize Pack"))
        rotate(portrait = true)
        // Counted at the list's end: at its start, rows behind the bottom padding that keeps the last
        // row above the navigation bar still lie inside the list's bounds. One row is the original pack.
        scroll().performScrollToIndex(LIBRARY_PACKS)
        val fit = minOf(LIBRARY_PACKS, wholeRows("main_pack_") - 1)
        rotate(portrait = false)
        println("Resize scroll library: the tall window holds ${fit + 1} whole rows")
        if (fit < LIBRARY_PACKS) {
            // close() also removes the original pack, so it is installed again with the rows that stay.
            screen.close()
            (fit until LIBRARY_PACKS).forEach { index ->
                File(screen.workspace, "resize-pack-$index").deleteRecursively()
                screen.repo.delete("resize-pack-$index")
            }
            screen.install()
            screen.launch(MainActivity::class.java)
            screen.node(By.textStartsWith("Resize Pack"))
        }
        verifyRoundTrips("library", lazy = true, libraryPacks = fit)
        val prefs = PreferenceManager(screen.context)
        val originalOrder = prefs.sortOrder
        try {
            compose.onNodeWithContentDescription(screen.text(R.string.sort_order)).performClick()
            compose.waitUntil(timeoutMillis = 10000) { offset() == 0f }
            rotate(portrait = true)
            rotate(portrait = false)
            assertEquals("Sorting must clear the old resize position", 0f, offset(), 0.02f)
        } finally {
            prefs.sortOrder = originalOrder
        }
    }

    @Test fun settingsKeepsItsScrollOffset() = withTablet {
        screen.launch(SettingsActivity::class.java)
        verifyRoundTrips("settings", lazy = false)
    }

    @Test fun playOptionsKeepTheirScrollOffset() = withTablet {
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        // This rule owns frame advancement, including the loading screen's coroutine.
        compose.waitUntil(timeoutMillis = 10000) {
            screen.onMain { !screen.vm().unipackLoading && !screen.vm().soundLoadingActive && screen.vm().uiLoaded }
        }
        screen.device.pressBack()
        compose.waitForIdle()
        assertTrue("Back must open the options panel", screen.onMain { screen.vm().isOptionWindowVisible })
        verifyRoundTrips("options", lazy = false)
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
            prefs.prevStoreCount = previousStoreCount
        }
    }

    private fun scroll() = compose.onAllNodes(hasScrollAction()).let { it[it.fetchSemanticsNodes().lastIndex] }
    private fun offset(): Float = scroll().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun verifyRoundTrips(name: String, lazy: Boolean, libraryPacks: Int = 0) {
        compose.waitForIdle()
        if (lazy) scroll().performScrollToIndex(if (name == "store") 22 else minOf(12, libraryPacks))
        else repeat(4) { scroll().performTouchInput { swipeUp() } }
        compose.waitForIdle()
        val before = offset()
        assertTrue("Fixture must be scrolled: $before", before > 0)
        val firstRow = firstVisibleRow(name, lazy)
        screen.capture("resize-$name-before")
        rotate(portrait = true)
        screen.capture("resize-$name-tall")
        val tallRange = scroll().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
        println("Resize scroll $name tall: offset=${offset()} max=$tallRange")
        if (name == "library") {
            // Trailing padding can leave a few pixels of range even when every row is visible.
            assertEquals("All added library rows must be visible in the taller window", libraryPacks,
                visibleTexts().count { it.text.startsWith("Resize Pack") })
            assertTrue("The original pack must also be visible", visibleTexts().any { it.text == FeatureScreen.TITLE })
        }
        rotate(portrait = false)
        screen.capture("resize-$name-after-rotation")
        assertEquals("$name lost scroll position after rotation", before, offset(), 0.02f)
        assertEquals("$name changed the first visible row", firstRow, firstVisibleRow(name, lazy))
        screen.device.executeShellCommand("wm size 2560x3200")
        settle()
        screen.capture("resize-$name-wide")
        screen.device.executeShellCommand("wm size 1600x2560")
        settle()
        screen.capture("resize-$name-after-window-resize")
        assertEquals("$name lost scroll position after window resize", before, offset(), 0.02f)
        assertEquals(firstRow, firstVisibleRow(name, lazy))
        println("Resize scroll $name: offset=$before first=$firstRow preserved across rotation and resize")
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

    /**
     * Rows whose whole height lies inside the list, read through their [prefix] test tags. A row's
     * boundsInWindow is clipped to the list, so a row cut off at its edge would pass as whole; its
     * unclipped position and size are compared instead.
     */
    private fun wholeRows(prefix: String): Int {
        compose.waitForIdle()
        val bounds = scroll().fetchSemanticsNode().boundsInWindow
        val matcher = SemanticsMatcher("pack row") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }
        return compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().count {
            val top = it.positionInWindow.y
            it.size.height > 0 && top >= bounds.top && top + it.size.height <= bounds.bottom
        }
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

    private fun settle() {
        SystemClock.sleep(600)
        screen.freshControls()
        compose.waitForIdle()
    }

    private fun withTablet(action: () -> Unit) {
        fun original(command: String) = Regex("Override (?:size|density): (.+)").find(screen.device.executeShellCommand(command))?.groupValues?.get(1)?.trim() ?: "reset"
        val size = original("wm size")
        val density = original("wm density")
        try {
            screen.device.executeShellCommand("wm density 320")
            screen.device.executeShellCommand("wm size 1600x2560")
            screen.device.setOrientationLeft()
            action()
        } finally {
            screen.close()
            screen.workspace.listFiles().orEmpty().filter { it.name.startsWith("resize-pack-") }.forEach { it.deleteRecursively(); screen.repo.delete(it.name) }
            screen.device.executeShellCommand("wm size $size")
            screen.device.executeShellCommand("wm density $density")
            screen.device.unfreezeRotation()
        }
    }

    private companion object {
        const val LIBRARY_PACKS = 15
    }
}
