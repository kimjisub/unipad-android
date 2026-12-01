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
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** The Store's pack card at the size a 640x360 dp phone gives it, with the first-play steps on top. */
@RunWith(AndroidJUnit4::class)
class StorePackPanelLayoutTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private var host: ActivityScenario<ThemeActivity>? = null
    private var language by mutableStateOf("en")
    private var status by mutableStateOf<StorePackStatus>(StorePackStatus.Failed)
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
        }
    }

    @Test fun downloadedCardFitsWithoutScrolling() {
        status = StorePackStatus.Downloaded(canPlay = true)
        step = FirstPlayStep.OPEN
        show()
        for (code in listOf("en", "ko")) {
            language = code
            assertWhole(code, R.string.store_done_label, R.string.importPlayNow, R.string.store_done_list, R.string.SPP_downloadCount)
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

    private fun show() {
        host = ActivityScenario.launch(ThemeActivity::class.java).onActivity { it.setContent { Card() } }
    }

    @Composable
    private fun Card() {
        val localized = context()
        CompositionLocalProvider(
            LocalContext provides localized,
            LocalConfiguration provides localized.resources.configuration,
            LocalDensity provides Density(LocalDensity.current.density, fontScale = 1f),
        ) {
            Box(Modifier.requiredSize(CARD_WIDTH, CARD_HEIGHT)) {
                StorePackPanelContent(
                    title = "Layout fixture",
                    subtitle = "Device test",
                    downloadCount = "1,191,430",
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

    private fun assertWhole(code: String, vararg texts: Int) {
        compose.waitForIdle()
        for (id in texts) {
            val text = context().getString(id)
            val node = compose.onNode(hasText(text), useUnmergedTree = true)
            assertTrue("$code: \"$text\" is cut off: ${node.shown()} of ${node.size()}", node.whole())
        }
    }

    /** Bounds in the root are clipped to what shows, so a node shown in full keeps its own size. */
    private fun SemanticsNodeInteraction.shown(): Rect = fetchSemanticsNode().boundsInRoot
    private fun SemanticsNodeInteraction.size() = fetchSemanticsNode().size
    private fun SemanticsNodeInteraction.whole() = shown().height >= size().height - 1f && shown().width >= size().width - 1f

    private companion object {
        // (640 dp x 2/5) less the panel's left margin, and 360 dp less its top and bottom margins.
        val CARD_WIDTH = 240.dp
        val CARD_HEIGHT = 328.dp
        val LANGUAGES = listOf(
            "en", "ko", "de", "es", "fil", "fr", "hi", "id", "it", "ja", "ms", "my", "pt-BR", "ru", "th", "tr", "vi", "zh-CN",
        )
    }
}
