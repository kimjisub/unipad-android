package com.kimjisub.launchpad

import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.manager.PreferenceAppUpdateStore
import com.kimjisub.launchpad.manager.UpdateStatus
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeoutException
import java.util.regex.Pattern
import kotlin.math.abs

/**
 * A short information panel shows that it goes on: when its facts scroll, the bottom edge of the
 * scrolling part cuts through a fact, so part of one is always in view. An edge on an empty band
 * looks like the end of the panel and the facts below it are never found.
 */
class InfoPanelEdgeTest : BaseUITest() {
    @Test fun packPanelOnA640x360Phone() = checkPackPanel(SMALL, 1f)
    @Test fun packPanelOnA640x360PhoneWithLargeText() = checkPackPanel(SMALL, 1.3f)
    @Test fun packPanelOnA868x411Phone() = checkPackPanel(WIDE, 1f)
    @Test fun packPanelOnA868x411PhoneWithLargeText() = checkPackPanel(WIDE, 1.3f)
    @Test fun libraryPanelWithTheUpdateNoticeOnA640x360Phone() = checkLibraryPanel(SMALL, 1f)
    @Test fun libraryPanelWithTheUpdateNoticeOnA640x360PhoneWithLargeText() = checkLibraryPanel(SMALL, 1.3f)
    @Test fun libraryPanelWithTheUpdateNoticeOnA868x411PhoneWithLargeText() = checkLibraryPanel(WIDE, 1.3f)

    private fun checkPackPanel(display: Display, scale: Float) = onDisplay(display, scale) { name ->
        launchOnDisplay(display, scale)
        selectTestPack()
        val panel = device.wait(Until.findObject(By.res("main_detail_${TestUniPack.FOLDER_NAME}")), 5000L)
        assertNotNull("pack panel missing", panel)
        val facts = listOf(
            R.string.MPP_padSize, R.string.MPP_chain, R.string.MPP_soundFiles, R.string.MPP_ledEvents,
            R.string.MPP_playCount, R.string.MPP_lastPlayed, R.string.MPP_fileSize, R.string.MPP_downloadedDate,
        )
        // The sound and light counts are measured after the panel opens and can change a tile's row.
        assertTrue("counts still measuring", device.wait(Until.gone(By.text(str(R.string.measuring))), 10000L))
        device.waitForIdle()
        takeScreenshot("info_edge_pack_$name")
        assertEdgeCutsAFact(panel!!.visibleBounds, facts, "pack panel $name")
    }

    private fun checkLibraryPanel(display: Display, scale: Float) = onDisplay(display, scale) { name ->
        val source = ControlledSource().apply { answer = UpdateStatus.Available }
        try {
            PreferenceAppUpdateStore(context).apply {
                lastAutoCheckAt = null; declinedAt = null; installPostponedAt = null; downloadRequested = false
            }
            MainActivity.appUpdateSourceForTest = { source }
            launchOnDisplay(display, scale)
            assertTrue("update notice missing", device.wait(Until.hasObject(By.res("app_update_notice")), 10000L))
            val panel = device.wait(Until.findObject(By.res("main_info_panel")), 5000L)
            assertNotNull("library panel missing", panel)
            device.waitForIdle()
            takeScreenshot("info_edge_library_$name")
            assertEdgeCutsAFact(panel!!.visibleBounds, listOf(R.string.MTP_count, R.string.MTP_size, R.string.MPT_playCount), "library panel $name")
        } finally {
            MainActivity.appUpdateSourceForTest = null
        }
    }

    /** A visible library can still be the portrait window from before the launch rotation. */
    private fun launchOnDisplay(display: Display, scale: Float) {
        launchToMainScreen()
        val ready = waitUntil(DisplaySettings.APPLY_TIMEOUT_MS) {
            // Check the display as well as the activity: during rotation their configurations
            // can disagree, and a coordinate read from the old window misses the pack row.
            val displayReady = device.displayWidth == display.size.second &&
                device.displayHeight == display.size.first &&
                // Older window-manager dumps use other formats; the activity is checked below.
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || DisplaySettings.applied(
                    device.executeShellCommand("dumpsys window displays"),
                    display.size, display.density, "free", "free",
                ))
            displayReady && try {
                ActivityReadiness.onMain(1000L) {
                    val activity = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().singleOrNull()
                    val config = activity?.resources?.configuration
                    val decor = activity?.window?.decorView
                    config?.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                        config.densityDpi == display.density && abs(config.fontScale - scale) < 0.01f &&
                        decor != null && decor.isShown && decor.hasWindowFocus() && decor.isLaidOut &&
                        !decor.isLayoutRequested && decor.width > decor.height
                }
            } catch (_: TimeoutException) {
                false // Keep the display deadline when the main thread cannot answer this poll.
            }
        }
        if (!ready) ActivityReadiness.capture(context, device, "info-panel-display-${display.name}_$scale")
        assertTrue("Information panel display did not settle (${display.name}, font scale $scale)", ready)
    }

    /**
     * The panel's scrolling part either holds every fact whole, or its bottom edge runs through a fact
     * that shows at least [MIN_SHOWN_DP] of itself. An area with less room than that under the header
     * still ends on something: on a fact that starts right under the header's last line, or on the
     * header itself. Never on an empty band under the header.
     */
    private fun assertEdgeCutsAFact(panel: Rect, facts: List<Int>, label: String) {
        val density = context.resources.displayMetrics.density
        val names = facts.map { str(it) }
        val tiles = names.flatMap { device.findObjects(By.pkg(PACKAGE_NAME).desc(it)) }
            .map(UiObject2::getVisibleBounds)
            .filter { !it.isEmpty && Rect.intersects(it, panel) }
        val area = device.findObjects(By.pkg(PACKAGE_NAME).scrollable(true))
            .map(UiObject2::getVisibleBounds)
            .filter { panel.contains(it) }
            .maxByOrNull { it.height() }
        val found = tiles.joinToString { "${it.top}-${it.bottom}" }
        println("Info panel edge, $label: panel=$panel area=$area tiles=[$found] density=$density")
        if (area == null) {
            // Nothing scrolls: every fact the panel has must be in view.
            assertTrue("$label: no scrolling part and no fact in view", tiles.isNotEmpty())
            return
        }
        val cut = tiles.filter { abs(it.bottom - area.bottom) <= 2 }
        if (cut.any { it.height() >= MIN_SHOWN_DP * density }) return
        // The header's last line: the lowest text in the area outside the facts.
        val headerBottom = device.findObjects(By.pkg(PACKAGE_NAME).text(Pattern.compile("(?s).+")))
            .map(UiObject2::getVisibleBounds)
            .filter { text -> !text.isEmpty && Rect.intersects(text, area) && tiles.none { Rect.intersects(it, text) } }
            .maxOfOrNull { it.bottom }
        println("Info panel edge, $label: header ends at $headerBottom")
        val factRightUnderHeader = headerBottom != null && cut.any { it.top - headerBottom <= CLOSE_DP * density }
        val headerCut = headerBottom != null && abs(headerBottom - area.bottom) <= 2
        assertTrue(
            "$label: the scrolling part ends at ${area.bottom} on no fact (facts at [$found], header ends at $headerBottom)",
            factRightUnderHeader || headerCut,
        )
    }

    private fun onDisplay(display: Display, scale: Float, block: (String) -> Unit) {
        val name = "${display.name}_${scale}"
        DisplaySettings.withPhoneDisplay(device, display.size, display.density) {
            val originalScale = device.executeShellCommand("settings get system font_scale").trim()
            val originalLanguage = AppLanguage.get()
            try {
                device.executeShellCommand("settings put system font_scale $scale")
                AppLanguage.set("ko")
                block(name)
            } finally {
                device.executeShellCommand(
                    if (originalScale == "null") "settings delete system font_scale" else "settings put system font_scale $originalScale",
                )
                AppLanguage.set(originalLanguage)
            }
        }
    }

    private class Display(val name: String, val size: Pair<Int, Int>, val density: Int)

    private companion object {
        /** 360 × 640 dp, a Galaxy Note10 at its lowest resolution. */
        val SMALL = Display("640x360", 720 to 1280, 320)
        /** 411 × 868 dp, the same phone at its default resolution. */
        val WIDE = Display("868x411", 1080 to 2280, 420)
        const val MIN_SHOWN_DP = 12
        /** How close under the header's last line a fact starts when the facts close up to it. */
        const val CLOSE_DP = 4
    }
}
