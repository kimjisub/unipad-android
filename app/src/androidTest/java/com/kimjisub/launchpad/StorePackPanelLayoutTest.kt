package com.kimjisub.launchpad

import android.content.Context
import android.content.res.Configuration
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.activity.ThemeActivity
import com.kimjisub.launchpad.activity.StoreUnreachable
import com.kimjisub.launchpad.ui.compose.StoreGuideTipContent
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import org.junit.Before
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** The two texts this change adds, in the narrow store panel at 200% text size. */
@RunWith(AndroidJUnit4::class)
class StorePackPanelLayoutTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private var host: ActivityScenario<ThemeActivity>? = null
    private var language by mutableStateOf("en")
    private var failure by mutableStateOf(false)

    @Before fun wake() { ActivityReadiness.wakeForTest(UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())) }

    @After fun close() { host?.close() }

    @Test fun largeTextKeepsWordsWhole() {
        show()
        for (code in SPACED_LANGUAGES) {
            language = code
            for ((failed, id) in listOf(false to R.string.first_play_store_title, true to R.string.store_listfail_title)) {
                failure = failed
                compose.waitForIdle()
                val text = context().getString(id)
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNode(hasText(text), useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                if (code in listOf("ko", "fil")) {
                    assertTrue(TestCaptures.screenshot(UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()),
                        "store-words/$code-${if (failed) "failed" else "guide"}.png"))
                }
                for (line in 0 until layout.lineCount - 1) {
                    val end = layout.getLineEnd(line)
                    assertTrue("$code: $text breaks inside a word at $end",
                        text[end - 1].isWhitespace() || text[end - 1] == '-')
                }

            }
        }
    }

    @Test fun largeTextGuideCanReachHideAtTheEnd() {
        show()
        for (code in listOf("en", "ko")) {
            language = code
            compose.waitForIdle()
            val hide = compose.onNode(hasText(context().getString(R.string.first_play_store_hide)))
            hide.performScrollTo()
            val node = hide.fetchSemanticsNode()
            assertTrue("$code: Hide tip is clipped", node.boundsInRoot.height >= node.size.height - 1)
        }
    }

    private fun show() {
        host = ActivityScenario.launch(ThemeActivity::class.java)
        ActivityReadiness.await(app, UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()), 10000, ThemeActivity::class.java)
        host!!.onActivity { it.setContent { Panel() } }
        compose.waitUntil(10000) {
            compose.onAllNodesWithTag("store_layout_fixture", useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
    }

    @Composable private fun Panel() {
        val localized = context()
        CompositionLocalProvider(
            LocalContext provides localized,
            LocalConfiguration provides localized.resources.configuration,
            LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
        ) {
            UniPadTheme {
                Box(Modifier.requiredSize(202.dp, 328.dp).testTag("store_layout_fixture")) {
                    if (failure) StoreUnreachable({}, {}, Modifier)
                    else StoreGuideTipContent(true, {}, offline = true)
                }
            }
        }
    }

    private fun context(): Context = app.createConfigurationContext(
        Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) },
    )

    private companion object {
        val SPACED_LANGUAGES = listOf("en", "ko", "de", "es", "fil", "fr", "hi", "id", "it", "ms", "pt-BR", "ru", "tr", "vi")
    }
}
