package com.kimjisub.launchpad.basefeatures

import com.kimjisub.launchpad.ActivityReadiness

import android.os.Build
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Modifier
import com.kimjisub.launchpad.ui.compose.barsAndCutout
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.manager.FirstPlayGuide
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The empty library is a first action, with Settings as the only path to recovery. */
class EmptyLibraryTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val screen = FeatureScreen()
    private val guide = screen.context.getSharedPreferences("first_play_guide", 0)
    private val savedGuide = guide.all.toMap()

    @Before fun emptyNewInstall() {
        // A real phone can sleep while its test waits for the build turn.
        ActivityReadiness.wakeForTest(screen.device)
        screen.assertDedicatedWorkspace()
        screen.cleanPacks()
        MainActivity.appUpdateSourceForTest = { com.kimjisub.launchpad.ControlledSource() }
        assertTrue(guide.edit().clear().putString("install", FirstPlayGuide.INSTALL_NEW).putBoolean("ended", false).commit())
    }

    @After fun restore() {
        screen.close()
        MainActivity.appUpdateSourceForTest = null
        guide.edit().clear().apply {
            savedGuide.forEach { (key, value) -> when (value) {
                is String -> putString(key, value)
                is Boolean -> putBoolean(key, value)
            } }
        }.commit()
    }

    @Test fun emptyLibraryHasOnePrimaryActionAndNoRailOrRecovery() {
        screen.launch(MainActivity::class.java)
        compose.onNodeWithTag("empty_library").assertIsDisplayed()
        compose.onNodeWithTag("main_tab_library").assertDoesNotExist()
        compose.onNodeWithTag("main_left_panel").assertDoesNotExist()
        compose.onNodeWithTag("empty_steps").assertIsDisplayed()
        compose.onNodeWithTag("empty_get_pack").assertIsDisplayed()
        compose.onNodeWithText(screen.text(R.string.set_restore_title)).assertDoesNotExist()
        val bounds = compose.onNodeWithTag("empty_get_pack").fetchSemanticsNode().boundsInRoot
        val density = screen.onMain { screen.resumed().resources.displayMetrics.density }
        assertTrue("Primary action is shorter than 48dp", bounds.height / density >= 48)
        screen.capture("empty-library-first-action")
    }

    @Test fun populatedLibraryKeepsItsRailPositionDuringTheFirstRead() {
        screen.install()
        val hold = java.util.concurrent.CountDownLatch(1)
        MainActivity.firstReadHoldForTest = hold
        try {
            screen.launch(MainActivity::class.java)
            compose.onNodeWithTag("main_tab_library").assertIsDisplayed()
            compose.onNodeWithTag("main_tab_settings").assertIsDisplayed()
            val before = compose.onNodeWithTag("main_tab_library").fetchSemanticsNode().boundsInRoot
            screen.capture("populated-library-read-pending")
            hold.countDown()
            MainActivity.firstReadHoldForTest = null
            com.kimjisub.launchpad.ActivityReadiness.awaitMainLibraryRead(10000)
            compose.onNodeWithTag("empty_library").assertDoesNotExist()
            val after = compose.onNodeWithTag("main_tab_library").fetchSemanticsNode().boundsInRoot
            assertEquals("The rail moved when the first read finished", before, after)
            screen.capture("populated-library-read-complete")
        } finally {
            hold.countDown()
            MainActivity.firstReadHoldForTest = null
        }
    }

    @Test fun screenReaderFollowsHeaderStepsCopyAndActions() {
        screen.launch(MainActivity::class.java)
        val expected = listOf(R.string.cd_logo, R.string.update_check, R.string.setting,
            R.string.first_play_step_get, R.string.empty_title, R.string.empty_body,
            R.string.empty_primary, R.string.empty_file, R.string.empty_guide).map(screen::text)
        screen.await("The empty screen reading order differs from $expected") {
            val names = com.kimjisub.launchpad.ScreenReaderOrder.read().map { it.name }
            var cursor = 0
            expected.all { name ->
                val next = names.drop(cursor).indexOfFirst { it == name }
                if (next < 0) false else { cursor += next + 1; true }
            }
        }
    }

    @Test fun endingTheGuideOnlyRemovesTheStepsOnReturn() {
        screen.launch(MainActivity::class.java)
        compose.onNodeWithTag("empty_steps").assertIsDisplayed()
        guide.edit().putBoolean("ended", true).commit()
        compose.onNodeWithTag("empty_settings").performClick()
        compose.onNodeWithTag("main_tab_settings").assertIsSelected()
        screen.device.pressBack()
        screen.node(By.res("empty_get_pack"))
        compose.onNodeWithTag("empty_get_pack").assertIsDisplayed()
        compose.onNodeWithTag("empty_steps").assertDoesNotExist()
        screen.capture("empty-library-guide-ended")
    }

    @Test fun settingsRecoveryShowsAnExplanationAndCancelKeepsTheFolderDisconnected() {
        if (Build.VERSION.SDK_INT < 30) {
            screen.launch(MainActivity::class.java)
            compose.onNodeWithTag("empty_settings").performClick()
            compose.onNode(hasText(screen.text(R.string.settings_storage)) and hasClickAction()).performClick()
            compose.onNodeWithText(screen.text(R.string.set_restore_title)).assertDoesNotExist()
            compose.onNodeWithText(screen.text(R.string.backup_grant_access)).assertDoesNotExist()
            screen.capture("empty-library-legacy-storage")
            return
        }
        val prefs = com.kimjisub.launchpad.manager.PreferenceManager(screen.context)
        val oldUri = prefs.backupSafUri
        prefs.backupSafUri = null
        try {
            val scenario = screen.launch(MainActivity::class.java)
            compose.onNodeWithTag("empty_settings").performClick()
            compose.onNode(hasText(screen.text(R.string.settings_storage)) and hasClickAction()).performClick()
            compose.onNode(hasText(screen.text(R.string.set_restore_title)) and hasClickAction()).performScrollTo().performClick()
            compose.onNodeWithText(screen.text(R.string.restore_continue)).assertIsDisplayed()
            screen.capture("empty-library-recovery-explanation")
            scenario.recreate()
            screen.awaitActivity(MainActivity::class.java)
            compose.onNodeWithText(screen.text(R.string.restore_continue)).assertIsDisplayed()
            compose.onNode(hasText(screen.text(R.string.set_restore_title)) and hasAnyAncestor(isDialog())).assertIsDisplayed()
            screen.capture("empty-library-recovery-explanation-recreated")
            compose.onNodeWithText(screen.text(R.string.cancel)).performClick()
            assertEquals(null, prefs.backupSafUri)
            compose.onNodeWithText(screen.text(R.string.restore_continue)).assertDoesNotExist()
            compose.onNode(hasText(screen.text(R.string.set_restore_title)) and hasClickAction()).performClick()
            // Address the dialog action itself, without coordinates from its entrance animation.
            compose.onNodeWithText(screen.text(R.string.restore_continue)).performSemanticsAction(SemanticsActions.OnClick)
            screen.node(By.pkg(java.util.regex.Pattern.compile(".*documentsui")))
            screen.dismissDocumentPicker()
            screen.node(By.text(screen.text(R.string.set_restore_title)))
            assertEquals(null, prefs.backupSafUri)
            screen.device.pressBack()
            screen.node(By.res("empty_get_pack"))
            compose.onNodeWithTag("empty_get_pack").assertIsDisplayed()
        } finally { prefs.backupSafUri = oldUri }
    }

    @Test fun offlineNoticeKeepsTheSameActionsReachable() {
        screen.launch(MainActivity::class.java)
        screen.onMain {
            (screen.resumed() as MainActivity).setContent {
                com.kimjisub.launchpad.ui.theme.UniPadTheme {
                    com.kimjisub.launchpad.ui.compose.EmptyLibraryScreen(
                        showSteps = true, offline = true,
                        onGetPack = {}, onOpenFile = {}, onGuide = {}, onSettings = {},
                        updateNotice = null, onCheckUpdate = null, checkingUpdate = false,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Horizontal)),
                    )
                }
            }
        }
        compose.onNodeWithText(screen.text(R.string.offline_notice)).assertIsDisplayed()
        compose.onNodeWithTag("empty_get_pack").assertIsDisplayed()
        compose.onNodeWithText(screen.text(R.string.empty_file)).assertIsDisplayed()
        screen.capture("empty-library-offline")
    }

    @Test fun phoneKoreanAndEnglishAtDefaultAndLargeText() = layouts(1080 to 2400, 420, "phone")
    @Test fun shortPhoneKoreanAndEnglishAtDefaultAndLargeText() = layouts(720 to 1280, 320, "short")

    @Test fun tabletKoreanAndEnglish() = layouts(1600 to 2560, 320, "tablet")

    private fun layouts(size: Pair<Int, Int>, density: Int, name: String) {
        val oldLanguage = AppLanguage.get()
        val oldScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        try {
            for (language in listOf("ko", "en")) for (scale in if (name == "tablet") listOf("1.0") else listOf("1.0", "2.0")) {
                AppLanguage.set(language)
                screen.device.executeShellCommand("settings put system font_scale $scale")
                DisplaySettings.withPhoneDisplay(screen.device, size, density) {
                    screen.launch(MainActivity::class.java)
                    compose.onNodeWithTag("empty_get_pack").assertIsDisplayed()
                    compose.onNodeWithText(screen.text(R.string.empty_title)).assertIsDisplayed()
                    if (scale == "2.0") compose.onNodeWithTag("empty_pads").assertDoesNotExist()
                    screen.capture("empty-library-$name-$language-$scale-start")
                    compose.onNodeWithText(screen.text(R.string.empty_guide)).performScrollTo().assertIsDisplayed()
                    compose.onNodeWithTag("empty_get_pack").assertIsDisplayed()
                    screen.capture("empty-library-$name-$language-$scale-end")
                    screen.close()
                }
            }
        } finally {
            screen.device.executeShellCommand("settings put system font_scale $oldScale")
            AppLanguage.set(oldLanguage)
        }
    }
}
