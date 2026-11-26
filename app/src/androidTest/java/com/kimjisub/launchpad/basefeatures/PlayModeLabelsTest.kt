package com.kimjisub.launchpad.basefeatures

import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ScreenReaderOrder
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.ui.compose.PlayModeSelectorTags
import com.kimjisub.launchpad.viewmodel.PlayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The play menu's mode names are longer in some languages ("Reproducción Automática"). Each name
 * must be drawn whole, never cut short or broken inside a word, on a small landscape phone with
 * double-sized text as well as on a default phone, and each mode must still be selectable.
 * Accessibility exposes the full text even when it is cut, so the drawn lines are read.
 * Screen readers must hear the modes as one group of buttons with the current mode, and only it,
 * selected; free play (no mode chosen) has none selected. Every mode, the selected one included,
 * must offer Android screen readers a press action, as pressing the current mode again returns to
 * free play; that return is made through the accessibility press, as a screen reader makes it.
 */
@RunWith(AndroidJUnit4::class)
class PlayModeLabelsTest : PlaybackScreenTest() {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun spanishSmallLarge() = check("es", SMALL, 2f)
    @Test fun spanishDefault() = check("es", DEFAULT, 1f)
    @Test fun indonesianSmallLarge() = check("in", SMALL, 2f)
    @Test fun indonesianDefault() = check("in", DEFAULT, 1f)
    @Test fun portugueseSmallLarge() = check("pt-BR", SMALL, 2f)
    @Test fun portugueseDefault() = check("pt-BR", DEFAULT, 1f)
    @Test fun englishDefault() = check("en", DEFAULT, 1f)
    @Test fun koreanDefault() = check("ko", DEFAULT, 1f)

    @Test fun selectedModesCanBeTurnedOffWithScreenReader() {
        launchLoadedPlay()
        openOptions()
        MODES.forEach { (mode, label) ->
            compose.onNode(hasText(screen.text(label)) and hasAnyAncestor(hasTestTag(PlayModeSelectorTags.SELECTOR)))
                .performScrollTo().performClick()
            compose.waitUntil(timeoutMillis = 10000) {
                screen.onMain { screen.vm().playMode == mode && !screen.vm().isOptionWindowVisible }
            }
            openOptions()
            screen.capture("screen-reader-$mode-selected")
            // Inspect Android's exported actions before invoking one: Compose performClick bypasses them.
            assertScreenReaderState(mode)
            assertTrue("The screen reader press on the selected '${screen.text(label)}' was refused",
                screenReaderNode(screen.text(label)).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            compose.waitUntil(timeoutMillis = 10000) {
                screen.onMain { screen.vm().playMode == PlayMode.None && !screen.vm().isOptionWindowVisible }
            }
            openOptions()
            assertSelectionAnnounced()
            screen.capture("screen-reader-$mode-free-play")
        }
    }

    private fun check(language: String, display: Pair<Pair<Int, Int>, Int>, scale: Float) {
        val oldLanguage = AppLanguage.get()
        val oldScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        try {
            screen.device.executeShellCommand("settings put system font_scale $scale")
            AppLanguage.set(language)
            DisplaySettings.withPhoneDisplay(screen.device, display.first, display.second) {
                // Step practice needs a future note after timed guidance has passed the first one.
                File(screen.pack(), "autoPlay").writeText("delay 500\ntouch 1 1\ndelay 60000\ntouch 1 1\ndelay 60000\n")
                // Async loading and layout need Compose frames, which the sleeping screen helper cannot advance.
                launchLoadedPlay()
                assertEquals(scale, screen.resumed().resources.configuration.fontScale, 0.01f)
                openOptions()
                val captureName = "play-mode-$language-${display.first.first}x${display.first.second}-${display.second}-$scale"
                val keepOneRow = scale == 1f && language in listOf("en", "ko")
                screen.capture(captureName)
                assertLabelsAndTargets(keepOneRow)
                MODES.forEach { (mode, label) ->
                    compose.onNode(hasText(screen.text(label)) and hasAnyAncestor(hasTestTag(PlayModeSelectorTags.SELECTOR)))
                        .performScrollTo().performClick()
                    compose.waitUntil(timeoutMillis = 10000) {
                        screen.onMain { screen.vm().playMode == mode && !screen.vm().isOptionWindowVisible }
                    }
                    openOptions()
                    assertLabelsAndTargets(keepOneRow)
                    if (language == "es" && scale == 2f && mode == PlayMode.AutoPlay) {
                        screen.capture("$captureName-selected-autoplay")
                    }
                }
            }
        } finally {
            screen.device.executeShellCommand(
                if (oldScale == "null") "settings delete system font_scale" else "settings put system font_scale $oldScale"
            )
            AppLanguage.set(oldLanguage)
        }
    }

    private fun launchLoadedPlay() {
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        compose.waitUntil(timeoutMillis = 10000) {
            screen.onMain { !screen.vm().unipackLoading && !screen.vm().soundLoadingActive && screen.vm().uiLoaded }
        }
    }

    private fun openOptions() {
        compose.onNodeWithContentDescription(screen.text(R.string.menu)).performClick()
        compose.waitForIdle()
        compose.onNode(hasTestTag(PlayModeSelectorTags.SELECTOR)).assertIsDisplayed()
    }

    private fun assertLabelsAndTargets(keepOneRow: Boolean) {
        assertSelectionAnnounced()
        val targets = MODES.map { (_, resource) ->
            val label = screen.text(resource)
            assertDrawnWhole(label)
            val target = compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag(PlayModeSelectorTags.SELECTOR)))
                .performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val density = screen.onMain { screen.resumed().resources.displayMetrics.density }
            println("Mode '$label' displayed option height: ${target.height / density}dp")
            assertTrue("'$label' displayed option height ${target.height / density}dp is below the previous 44dp option",
                target.height >= BASELINE_OPTION_HEIGHT_DP * density - 1)
            target
        }
        if (keepOneRow) {
            targets.forEach { target ->
                assertEquals("Short default mode names must keep their side-by-side layout",
                    targets.first().top, target.top, 1f)
            }
        }
    }

    private fun assertSelectionAnnounced() {
        val current = screen.onMain { screen.vm().playMode }
        assertScreenReaderState(current)
        val inSelector = hasAnyAncestor(hasTestTag(PlayModeSelectorTags.SELECTOR))
        compose.onNode(hasTestTag(PlayModeSelectorTags.SELECTOR))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
        MODES.forEach { (mode, resource) ->
            val option = compose.onNode(hasText(screen.text(resource)) and inSelector)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            if (mode == current) option.assertIsSelected() else option.assertIsNotSelected()
        }
        val expected = if (MODES.any { (mode, _) -> mode == current }) 1 else 0
        compose.onAllNodes(isSelected() and inSelector).assertCountEquals(expected)
    }

    /**
     * What Android hands a screen reader for each mode: its selected state and a press action.
     * Compose passes a selected button's state as checked, with "Selected" or "Not selected" as
     * its spoken state.
     */
    private fun assertScreenReaderState(current: PlayMode) {
        MODES.forEach { (mode, resource) ->
            val label = screen.text(resource)
            val deadline = SystemClock.uptimeMillis() + 5000
            while (true) {
                val node = AccessibilityNodeInfoCompat.wrap(screenReaderNode(label, deadline))
                val actions = node.actionList.map { it.id }
                val pressable = node.isClickable && AccessibilityNodeInfo.ACTION_CLICK in actions
                val state = node.stateDescription?.toString()
                val checked = node.checked == AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE
                if (node.isCheckable && checked == (mode == current) && !state.isNullOrBlank() && pressable) {
                    println("Screen reader '$label': checked=$checked, state=$state, clickable=${node.isClickable}, actions=$actions")
                    break
                }
                check(SystemClock.uptimeMillis() < deadline) {
                    "'$label' (current mode $current) gives screen readers checkable=${node.isCheckable}, " +
                        "checked=$checked, state=$state, clickable=${node.isClickable}, actions=$actions; " +
                        "expected checked=${mode == current} with a spoken state and a press action"
                }
                SystemClock.sleep(100)
            }
        }
    }

    /**
     * The node a screen reader focuses for [label], scrolled into view: the visible node showing it,
     * or its nearest screen-reader-focusable ancestor. The tree is walked, as Compose answers no text search.
     */
    private fun screenReaderNode(
        label: String,
        deadline: Long = SystemClock.uptimeMillis() + 5000,
    ): AccessibilityNodeInfo {
        compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag(PlayModeSelectorTags.SELECTOR))).performScrollTo()
        val automation = screen.instrumentation.uiAutomation
        while (true) {
            compose.waitForIdle()
            // A Compose scroll can settle before Android updates its cached accessibility tree.
            if (Build.VERSION.SDK_INT >= 34) automation.clearCache()
            val found = mutableListOf<Pair<AccessibilityNodeInfo, AccessibilityNodeInfo?>>()
            fun visit(node: AccessibilityNodeInfo, focusable: AccessibilityNodeInfo?) {
                if (!node.isVisibleToUser) return
                val speaker = if (AccessibilityNodeInfoCompat.wrap(node).isScreenReaderFocusable) node else focusable
                if (node.text?.toString() == label) found += node to speaker
                for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it, speaker) }
            }
            val root = ScreenReaderOrder.activeRoot(automation, (deadline - SystemClock.uptimeMillis()).coerceAtLeast(1L))
            if (root.refresh()) visit(root, null)
            check(found.size <= 1) { "'$label' is shown by ${found.size} visible nodes" }
            found.singleOrNull()?.let { (text, speaker) -> return speaker ?: text }
            check(SystemClock.uptimeMillis() < deadline) { "'$label' is not visible in Android's accessibility tree after scrolling" }
            SystemClock.sleep(100)
        }
    }

    private fun assertDrawnWhole(label: String) {
        val node = compose.onNode(
            hasText(label) and hasAnyAncestor(hasTestTag(PlayModeSelectorTags.SELECTOR)),
            useUnmergedTree = true,
        ).performScrollTo()
        node.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        println("Mode '$label': lines=${layout.lineCount}, size=${layout.size}, " +
            "paragraph=${layout.multiParagraph.width}x${layout.multiParagraph.height}, overflow=${layout.hasVisualOverflow}")
        assertFalse("'$label' is cut short", layout.multiParagraph.didExceedMaxLines)
        for (line in 0 until layout.lineCount) {
            assertFalse("'$label' is ellipsized", layout.isLineEllipsized(line))
            // Text layout sizes round to whole pixels; allow that rounding at the glyph boundaries.
            assertTrue("'$label' is clipped vertically", layout.getLineBottom(line) <= layout.size.height + 1)
            assertTrue("'$label' is clipped horizontally",
                layout.getLineRight(line) - layout.getLineLeft(line) <= layout.size.width + 1)
            val end = layout.getLineEnd(line)
            assertTrue("'$label' breaks inside a word at $end",
                end >= label.length || label[end].isWhitespace() || label[end - 1].isWhitespace())
        }
    }

    private companion object {
        const val BASELINE_OPTION_HEIGHT_DP = 44f
        val SMALL = (720 to 1440) to 320
        val DEFAULT = (1080 to 2400) to 420
        val MODES = listOf(
            PlayMode.GuidePlay to R.string.guidePlay,
            PlayMode.StepPractice to R.string.stepPractice,
            PlayMode.AutoPlay to R.string.autoPlay,
        )
    }
}
