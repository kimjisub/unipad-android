package com.kimjisub.launchpad

import android.os.Build
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every category of the settings tab in every language the app ships, at the largest text the
 * app draws: no word of it is cut off or dropped to an ellipsis, and the app's own storage keeps
 * its warning mark and, on Android 13+ where the app has a language of its own, is named in that
 * language. One case per language group keeps a failure's report short; each language gets a
 * screenshot per category.
 */
@RunWith(AndroidJUnit4::class)
class SettingsTabLanguagesTest : BaseUITest() {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun latinLanguages() = check("en", "de", "es", "fr", "it", "pt-BR", "fil", "in", "ms", "tr", "vi")
    @Test fun otherScripts() = check("ko", "ja", "zh-CN", "ru", "hi", "th", "my")

    private fun check(vararg languages: String) {
        val oldLanguage = AppLanguage.get()
        val oldScale = device.executeShellCommand("settings get system font_scale").trim()
        val cut = mutableListOf<String>()
        try {
            // Above the app's cap: the screens draw at the cap, the largest they ever show.
            device.executeShellCommand("settings put system font_scale 2.0")
            for (language in languages) {
                AppLanguage.set(language)
                launchToMainScreen()
                compose.onNode(hasTestTag("main_tab_settings")).performClick()
                compose.waitUntil(10000) { exists(hasTestTag("main_tab_settings") and isSelected()) }
                for (category in CATEGORIES) {
                    val name = str(category)
                    compose.onNode(hasText(name) and hasAnyAncestor(hasTestTag("main_settings"))).performClick()
                    compose.waitForIdle()
                    takeScreenshot("settings_tab_${language}_${CATEGORIES.indexOf(category)}")
                    cut += cutTexts().map { "$language / $name: $it" }
                    if (category == R.string.settings_storage) {
                        // The app's own folder carries its mark whatever language the app is in.
                        val mark = hasContentDescription(str(R.string.workspace_desc_app_storage)) and
                            hasAnyAncestor(hasTestTag("main_settings"))
                        if (!exists(mark)) cut += "$language / $name: the app storage mark is missing"
                        // Below Android 13 the app offers no language of its own (the test sets one
                        // that reaches the screens only), so folder names follow the device there.
                        val appStorage = hasText(str(R.string.workspace_app_storage)) and
                            hasAnyAncestor(hasTestTag("main_settings"))
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !exists(appStorage)) {
                            cut += "$language / $name: the app storage is not named in this language"
                        }
                    }
                }
            }
        } finally {
            device.executeShellCommand(if (oldScale == "null") "settings delete system font_scale"
                else "settings put system font_scale $oldScale")
            AppLanguage.set(oldLanguage)
        }
        assertTrue("Settings tab problems:\n${cut.joinToString("\n")}", cut.isEmpty())
    }

    /** Texts of the settings tab drawn with an ellipsis, with lines left out or wider than their box. */
    private fun cutTexts(): List<String> =
        compose.onAllNodes(hasAnyAncestor(hasTestTag("main_settings")) and
            SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .mapNotNull { node -> layoutOf(node)?.let { layout -> describeCut(layout) } }

    private fun layoutOf(node: SemanticsNode): TextLayoutResult? {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        return layouts.firstOrNull()
    }

    private fun describeCut(layout: TextLayoutResult): String? {
        val text = layout.layoutInput.text.text
        if (layout.multiParagraph.didExceedMaxLines) return "'$text' leaves out lines"
        for (line in 0 until layout.lineCount) {
            if (layout.isLineEllipsized(line)) return "'$text' ends in an ellipsis"
            if (layout.getLineRight(line) - layout.getLineLeft(line) > layout.size.width + 1f) return "'$text' is wider than its box"
        }
        return null
    }

    private fun exists(matcher: SemanticsMatcher): Boolean =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private companion object {
        val CATEGORIES = listOf(
            R.string.settings_device, R.string.settings_play, R.string.settings_storage,
            R.string.community, R.string.settings_info,
        )
    }
}
