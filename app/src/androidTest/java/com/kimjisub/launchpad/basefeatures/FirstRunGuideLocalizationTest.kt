package com.kimjisub.launchpad.basefeatures

import android.content.res.Configuration
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.manager.FirstPlayGuide
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.Locale

/** The guide over the real empty library: its sentence, the offered pack and the two other ways to get packs, in every language. */
class FirstRunGuideLocalizationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var screen: FeatureScreen
    private val guidePrefs by lazy { screen.context.getSharedPreferences("first_play_guide", 0) }
    private lateinit var savedGuide: Map<String, *>

    @Before fun setUp() {
        screen = FeatureScreen()
        screen.assertDedicatedWorkspace()
        screen.cleanPacks()
        savedGuide = guidePrefs.all.toMap()
        guidePrefs.edit().clear().putString("install", FirstPlayGuide.INSTALL_NEW).putBoolean("ended", false).commit()
    }

    @After fun tearDown() {
        screen.close()
        guidePrefs.edit().clear().apply {
            savedGuide.forEach { (key, value) -> if (value is String) putString(key, value) else if (value is Boolean) putBoolean(key, value) }
        }.commit()
    }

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
                val keys = listOf(R.string.first_play_store_get, R.string.guide_download_new, R.string.guide_import_external)
                screen.node(By.text(context.getString(keys.first())).hasAncestor(By.res("guide_bubble")))
                SystemClock.sleep(400) // The scrim fades in.
                compose.waitForIdle() // Under the Compose rule the ring follows a late layout only now.
                screen.capture("first-guide-$language-default")
                if (language != "en") keys.forEach { key ->
                    assertNotEquals("Guide must not fall back to English: $key", english.getString(key), context.getString(key))
                }
                compose.onNodeWithTag("main_starter_pack").assertIsDisplayed()
                keys.drop(1).forEach { key -> compose.onNodeWithText(context.getString(key)).performScrollTo().assertIsDisplayed() }
            }
        } finally {
            AppLanguage.set(oldLanguage)
        }
    }
}
