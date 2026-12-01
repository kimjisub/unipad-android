package com.kimjisub.launchpad.basefeatures

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchKeyboardLayoutTest : PlaybackScreenTest() {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun searchAndResultStayAboveKeyboardAtDefaultFont() = checkSearchWithKeyboard("1.0")

    @Test fun searchAndResultStayAboveKeyboardAtLargestFont() = checkSearchWithKeyboard("2.0")

    @Test fun unsetFontScaleIsRestoredAfterSearch() {
        val original = screen.device.executeShellCommand("settings get system font_scale").trim()
        try {
            // Prepare after Compose's test environment starts, so this is the value the test saves.
            screen.device.executeShellCommand("settings delete system font_scale")
            checkSearchWithKeyboard("2.0", expectedPrevious = "null")
            val entries = screen.device.executeShellCommand("settings list system")
                .lineSequence().filter { it.startsWith("font_scale=") }.toList()
            println("font_scale_entries_after_restore=$entries")
            // Android may persist its default 1.0 again when a resumed activity observes the
            // deletion. Either an absent setting or that default is valid; 2.0 and "null" are not.
            assertTrue("An originally unset font scale must return to its default: $entries",
                entries.isEmpty() || entries == listOf("font_scale=1.0"))
            screen.await("The activity retained the test font scale after restoring an unset setting") {
                screen.onMain { screen.resumed().resources.configuration.fontScale == 1f }
            }
        } finally {
            restoreFontScale(original)
        }
    }

    /**
     * With the keyboard up the search and its result come first: the field and enough of the matching row
     * to press stay above the keyboard. Back then hides the keyboard, closes the search and drops the
     * selection, one step each, without leaving the list.
     */
    private fun checkSearchWithKeyboard(fontScale: String, expectedPrevious: String? = null) {
        val previous = screen.device.executeShellCommand("settings get system font_scale").trim()
        println("font_scale_before_test=$previous requested=$fontScale")
        if (expectedPrevious != null) assertEquals("Font scale preparation did not reach the test", expectedPrevious, previous)
        try {
            // Complete the launch/landscape transition before changing font scale. Overlapping
            // them can leave the activity behind a system input sink despite a ready view tree.
            screen.launch(MainActivity::class.java)
            screen.freshControls()
            screen.device.executeShellCommand("settings put system font_scale $fontScale")
            compose.waitForIdle()
            screen.node(By.text(FeatureScreen.TITLE))
            screen.await("Font scale did not reach the activity") {
                screen.onMain { screen.resumed().resources.configuration.fontScale == fontScale.toFloat() }
            }
            val prefix = "search-keyboard-font-${fontScale.replace('.', '-')}"
            compose.onNode(hasTestTag("main_search")).performClick()
            compose.onNode(hasSetTextAction()).performTextInput(QUERY)
            compose.waitForIdle()
            val keyboardTop = screen.awaitKeyboardTopOnScreen()
            val windowTop = screen.onMain { screen.bounds(screen.resumed().window.decorView).top }
            val minTarget = 48 * screen.context.resources.displayMetrics.density
            screen.capture("$prefix-keyboard")
            val field = compose.onNode(hasTestTag("main_search")).fetchSemanticsNode()
            assertTrue("The search field must stay above the keyboard", field.boundsInWindow.bottom + windowTop <= keyboardTop)
            assertEquals("The search field must stay fully visible", field.size.height.toFloat(), field.boundsInWindow.height, 1f)
            val row = compose.onNode(hasTestTag("main_pack_${FeatureScreen.PACK_ID}")).fetchSemanticsNode()
            assertTrue("The matching pack must show at least 48dp above the keyboard: ${row.boundsInWindow}, keyboard $keyboardTop",
                row.boundsInWindow.top + windowTop + minTarget <= keyboardTop)
            // The list's end, its last guide button, still scrolls fully above the keyboard; with one panel the
            // bottom bar gives way instead of staying under it.
            val lastLabel = screen.text(if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
                R.string.guide_restore_packs else R.string.guide_import_external)
            val list = compose.onNode(hasTestTag("main_list"))
            list.performScrollToNode(hasText(lastLabel))
            // Scrolling the node into the list's own bounds is not enough: those reach under the keyboard.
            repeat(4) {
                list.performTouchInput { swipeUp() }
                compose.waitForIdle()
            }
            screen.capture("$prefix-list-end")
            val lastButton = compose.onNode(hasText(lastLabel) and hasClickAction()).fetchSemanticsNode()
            assertTrue("The list's last button must scroll above the keyboard: ${lastButton.boundsInWindow}, keyboard $keyboardTop",
                lastButton.boundsInWindow.bottom + windowTop <= keyboardTop)
            assertEquals("The list's last button must stay fully visible", lastButton.size.height.toFloat(), lastButton.boundsInWindow.height, 1f)
            if (!screen.has(By.res("main_left_panel"))) {
                assertTrue("With one panel the bottom bar must not stay under the keyboard",
                    compose.onAllNodes(hasText(screen.text(R.string.setting)) and hasClickAction()).fetchSemanticsNodes().isEmpty())
            }
            list.performScrollToIndex(0)
            compose.waitForIdle()
            screen.click(By.res("main_pack_${FeatureScreen.PACK_ID}"))
            // This rule recomposes only when the test waits for Compose, so a tap from outside it shows after this.
            compose.waitForIdle()
            screen.node(By.res("main_play_${FeatureScreen.PACK_ID}"))
            screen.capture("$prefix-selected")

            screen.device.pressBack()
            screen.await("Back did not hide the keyboard") { screen.keyboardTopOnScreen() >= screen.device.displayHeight }
            compose.waitForIdle()
            compose.onNode(hasSetTextAction() and hasText(QUERY)).assertExists()
            screen.capture("$prefix-keyboard-dismissed")

            screen.device.pressBack()
            screen.await("Back did not close the search") {
                compose.onAllNodes(hasSetTextAction() and hasText(QUERY)).fetchSemanticsNodes().isEmpty()
            }
            compose.waitForIdle()
            assertTrue("Closing the search dropped the selection", screen.has(By.res("main_play_${FeatureScreen.PACK_ID}")))

            screen.device.pressBack()
            screen.await("Back did not drop the selection") {
                compose.waitForIdle()
                !screen.has(By.res("main_play_${FeatureScreen.PACK_ID}"))
            }
            assertTrue("Back left the list", screen.has(By.res("main_pack_${FeatureScreen.PACK_ID}")))
            screen.capture("$prefix-search-closed")
        } finally {
            restoreFontScale(previous)
        }
    }

    private fun restoreFontScale(previous: String) {
        screen.device.executeShellCommand(if (previous == "null") "settings delete system font_scale"
            else "settings put system font_scale $previous")
    }

    private companion object {
        const val QUERY = "Base"
    }
}
