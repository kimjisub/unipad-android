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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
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
import com.kimjisub.launchpad.activity.ThemeActivity
import com.kimjisub.launchpad.ui.compose.FirstPlayStep
import com.kimjisub.launchpad.ui.compose.StorePackActions
import com.kimjisub.launchpad.ui.compose.StorePackPanelContent
import com.kimjisub.launchpad.ui.compose.StorePackStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** The Store's pack card at the size a 640x360 dp phone with a navigation bar at its side gives it, with the first-play steps on top. */
@RunWith(AndroidJUnit4::class)
class StorePackPanelLayoutTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private var host: ActivityScenario<ThemeActivity>? = null
    private var language by mutableStateOf("en")
    private var status by mutableStateOf<StorePackStatus>(StorePackStatus.Failed)
    private var fontScale by mutableStateOf(1f)
    private var step by mutableStateOf(FirstPlayStep.GET)

    @After fun close() {
        host?.close()
    }

    /** Nothing has to be scrolled to: the reason and both actions show in full, and so does the last detail. */
    @Test fun failedCardFitsWithoutScrolling() {
        show()
        for (code in listOf("en", "ko")) {
            language = code
            assertWhole(code, R.string.store_fail_title, R.string.store_fail_body, R.string.store_fail_retry, R.string.store_fail_file, R.string.SPP_downloadCount)
            assertWhole(code, COUNT)
        }
    }

    @Test fun downloadedCardFitsWithoutScrolling() {
        status = StorePackStatus.Downloaded(canPlay = true)
        step = FirstPlayStep.OPEN
        show()
        for (code in listOf("en", "ko")) {
            language = code
            assertWhole(code, R.string.store_done_label, R.string.importPlayNow, R.string.store_done_list, R.string.SPP_downloadCount)
            assertWhole(code, COUNT)
        }
    }

    /** A language with longer text may scroll the details, but never hides what happened or what to do next. */
    @Test fun statusAndActionsShowInFullInEveryLanguage() {
        show()
        for (code in LANGUAGES) {
            language = code
            assertWhole(code, R.string.store_fail_title, R.string.store_fail_body, R.string.store_fail_retry, R.string.store_fail_file)
        }
    }

    /** 200% text: what happened is on top even after scrolling down meanwhile, and it and "Play now" keep one line. */
    @Test fun largeTextResultComesBackToTheTop() {
        fontScale = 2f
        step = FirstPlayStep.OPEN
        for (code in listOf("en", "ko")) {
            language = code
            status = StorePackStatus.Downloading(percent = 42, fraction = 0.42f, received = "5.20", total = "12.46")
            if (host == null) show()
            compose.onNode(hasText(context().getString(R.string.store_download_stay), substring = true), useUnmergedTree = true).performScrollTo()
            compose.waitForIdle()
            status = StorePackStatus.Downloaded(canPlay = true)
            assertWhole(code, R.string.store_done_label, R.string.importPlayNow)
            for (id in listOf(R.string.store_done_label, R.string.importPlayNow)) assertOneLine(code, id)
        }
    }

    /** 200% text: the second action is at the end of the scroll and shows in full there. */
    @Test fun largeTextSecondActionIsReachable() {
        fontScale = 2f
        show()
        for (code in listOf("en", "ko")) {
            language = code
            for ((state, second, primary) in listOf(
                Triple(StorePackStatus.Failed, R.string.store_fail_file, R.string.store_fail_retry),
                Triple(StorePackStatus.Downloaded(canPlay = true), R.string.store_done_list, R.string.importPlayNow),
            )) {
                status = state
                compose.waitForIdle()
                compose.onNode(hasText(context().getString(second))).performScrollTo()
                assertWhole(code, second, primary)
            }
        }
    }

    private fun show() {
        host = ActivityScenario.launch(ThemeActivity::class.java).onActivity { it.setContent { Card() } }
    }

    @Composable
    private fun Card() {
        val localized = context()
        CompositionLocalProvider(
            LocalContext provides localized,
            LocalConfiguration provides localized.resources.configuration,
            LocalDensity provides Density(LocalDensity.current.density, fontScale = fontScale),
        ) {
            Box(Modifier.requiredSize(CARD_WIDTH, CARD_HEIGHT)) {
                StorePackPanelContent(
                    title = "Layout fixture",
                    subtitle = "Device test",
                    downloadCount = COUNT,
                    isLED = true,
                    isAutoPlay = true,
                    status = status,
                    guideStep = step,
                    actions = StorePackActions({}, {}, {}, {}, {}),
                )
            }
        }
    }

    private fun context(): Context = app.createConfigurationContext(
        Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) },
    )

    private fun assertWhole(code: String, vararg texts: Int) = assertWhole(code, *texts.map { context().getString(it) }.toTypedArray())

    private fun assertWhole(code: String, vararg texts: String) {
        compose.waitForIdle()
        for (text in texts) {
            val node = compose.onNode(hasText(text), useUnmergedTree = true)
            assertTrue("$code: \"$text\" is cut off: ${node.shown()} of ${node.size()}", node.whole())
        }
    }

    private fun assertOneLine(code: String, id: Int) {
        val layouts = mutableListOf<TextLayoutResult>()
        val text = context().getString(id)
        compose.onNode(hasText(text), useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals("$code: lines of \"$text\"", 1, layouts.single().lineCount)
    }

    /** Bounds in the root are clipped to what shows, so a node shown in full keeps its own size. */
    private fun SemanticsNodeInteraction.shown(): Rect = fetchSemanticsNode().boundsInRoot
    private fun SemanticsNodeInteraction.size() = fetchSemanticsNode().size
    private fun SemanticsNodeInteraction.whole() = shown().height >= size().height - 1f && shown().width >= size().width - 1f

    private companion object {
        const val COUNT = "1,191,430"

        // 2/5 of (640 dp less a 48 dp navigation bar and a 37 dp cutout), less the panel's left margin,
        // and 360 dp less its top and bottom margins.
        val CARD_WIDTH = 205.dp
        val CARD_HEIGHT = 328.dp
        val LANGUAGES = listOf(
            "en", "ko", "de", "es", "fil", "fr", "hi", "id", "it", "ja", "ms", "my", "pt-BR", "ru", "th", "tr", "vi", "zh-CN",
        )
    }
}
