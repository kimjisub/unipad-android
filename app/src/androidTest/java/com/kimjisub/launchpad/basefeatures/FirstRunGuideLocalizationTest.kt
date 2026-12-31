package com.kimjisub.launchpad.basefeatures

import android.content.res.Configuration
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.MainActivity
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.Locale

/** Check the real empty library, with the same short labels in every language. */
class FirstRunGuideLocalizationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var screen: FeatureScreen

    @Before fun setUp() {
        screen = FeatureScreen()
        screen.assertDedicatedWorkspace()
        screen.cleanPacks()
    }

    @After fun tearDown() = screen.close()

    @Test fun indonesian() = check("in")
    @Test fun spanish() = check("es")
    @Test fun portuguese() = check("pt-BR")
    @Test fun english() = check("en")
    @Test fun korean() = check("ko")
    @Test fun german() = check("de")
    @Test fun filipino() = check("fil")
    @Test fun french() = check("fr")
    @Test fun hindi() = check("hi")
    @Test fun italian() = check("it")
    @Test fun japanese() = check("ja")
    @Test fun malay() = check("ms")
    @Test fun burmese() = check("my")
    @Test fun russian() = check("ru")
    @Test fun thai() = check("th")
    @Test fun turkish() = check("tr")
    @Test fun vietnamese() = check("vi")
    @Test fun simplifiedChinese() = check("zh-CN")

    private fun check(language: String) {
        val oldLanguage = AppLanguage.get()
        try {
            AppLanguage.set(language)
            DisplaySettings.withPhoneDisplay(screen.device, 1080 to 2400, 420) {
                screen.launch(MainActivity::class.java)
                val context = screen.onMain { screen.resumed() }
                val english = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
                    setLocale(Locale.ENGLISH)
                })
                val keys = listOf(R.string.empty_title, R.string.empty_body, R.string.empty_primary,
                    R.string.empty_file, R.string.empty_guide)
                val texts = keys.map(context::getString)
                // Save the initial screen before scrolling to verify every sentence and link.
                compose.onNodeWithText(texts.first()).assertIsDisplayed()
                screen.capture("first-guide-$language-default")
                if (language != "en") keys.forEach { key ->
                    assertNotEquals("Guide must not fall back to English: $key", english.getString(key), context.getString(key))
                }
                keys.forEach { key ->
                    if (key == R.string.empty_primary) {
                        // In some languages the first step above says the same as the button.
                        compose.onNodeWithTag("empty_get_pack").assertIsDisplayed().assertIsEnabled()
                            .assertHasClickAction().assertTextEquals(context.getString(key))
                    } else compose.onNodeWithText(context.getString(key)).performScrollTo().assertIsDisplayed()
                }

            }
        } finally {
            AppLanguage.set(oldLanguage)
        }
    }
}
