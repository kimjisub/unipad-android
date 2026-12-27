package com.kimjisub.launchpad.basefeatures

import com.kimjisub.launchpad.ActivityReadiness

import android.os.Build
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.kimjisub.launchpad.TestCaptures
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.text.TextLayoutResult
import com.kimjisub.launchpad.ui.theme.Gray1
import com.kimjisub.launchpad.ui.theme.Blue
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
import com.kimjisub.launchpad.viewmodel.PlayNow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
        compose.onNodeWithTag("empty_play_now").assertIsDisplayed()
        compose.onNodeWithTag("empty_store").assertIsDisplayed()
        compose.onNodeWithTag("empty_file").assertIsDisplayed()
        compose.onNodeWithText(screen.text(R.string.set_restore_title)).assertDoesNotExist()
        val bounds = compose.onNodeWithTag("empty_play_now").fetchSemanticsNode().boundsInRoot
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
            assertTrue("The library read did not finish", screen.onMain { (screen.resumed() as MainActivity).libraryRead })
            compose.onNodeWithText(FeatureScreen.TITLE).assertIsDisplayed()
            val after = compose.onNodeWithTag("main_tab_library").fetchSemanticsNode().boundsInRoot
            assertEquals("The rail moved when the first read finished", before, after)
            screen.capture("populated-library-read-complete")
        } finally {
            hold.countDown()
            MainActivity.firstReadHoldForTest = null
        }
    }

    @Test fun updateCheckIsMutedOnlyInTheEmptyLibrary() {
        screen.launch(MainActivity::class.java)
        assertUpdateTextColor("app_update_notice", Gray1)
        screen.close()
        screen.install()
        screen.launch(MainActivity::class.java)
        assertUpdateTextColor("app_update_notice", Blue)
    }

    @Test fun fallbackUpdateCheckIsMutedAndKeepsItsAction() {
        var checks = 0
        screen.launch(MainActivity::class.java)
        screen.onMain {
            (screen.resumed() as MainActivity).setContent {
                com.kimjisub.launchpad.ui.theme.UniPadTheme {
                    com.kimjisub.launchpad.ui.compose.EmptyLibraryScreen(
                        playNow = PlayNow.State.Idle, offline = false,
                        onPlayNow = {}, onCancelPlayNow = {}, onStore = {}, onOpenFile = {}, onGuide = {}, onSettings = {},
                        updateNotice = null, onCheckUpdate = { checks++ }, checkingUpdate = false,
                    )
                }
            }
        }
        assertUpdateTextColor("empty_library", Gray1)
        compose.onNode(hasText(screen.text(R.string.update_check)) and hasClickAction()).performClick()
        assertEquals(1, checks)
    }

    private fun assertUpdateTextColor(parent: String, expected: Color) {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(screen.text(R.string.update_check)) and hasAnyAncestor(hasTestTag(parent)), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals("Update text color in $parent", expected, layouts.single().layoutInput.style.color)
    }

    @Test fun screenReaderFollowsHeaderTitleAndActions() {
        screen.launch(MainActivity::class.java)
        val expected = listOf(R.string.cd_logo, R.string.update_check, R.string.empty_guide, R.string.setting,
            R.string.empty_title, R.string.empty_primary, R.string.store, R.string.empty_file).map(screen::text)
        screen.await("The empty screen reading order differs from $expected") {
            val names = com.kimjisub.launchpad.ScreenReaderOrder.read().map { it.name }
            var cursor = 0
            expected.all { name ->
                val next = names.drop(cursor).indexOfFirst { it == name }
                if (next < 0) false else { cursor += next + 1; true }
            }
        }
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
            screen.node(By.res("empty_play_now"))
            compose.onNodeWithTag("empty_play_now").assertIsDisplayed()
        } finally { prefs.backupSafUri = oldUri }
    }

    /** Every state keeps its action in the button's own place, with the store and the file still offered under it. */
    @Test fun progressAndProblemsTakeTheButtonsPlace() {
        var state by mutableStateOf<PlayNow.State>(PlayNow.State.Idle)
        var offline by mutableStateOf(false)
        val asked = mutableListOf<String>()
        screen.launch(MainActivity::class.java)
        screen.onMain {
            (screen.resumed() as MainActivity).setContent {
                com.kimjisub.launchpad.ui.theme.UniPadTheme {
                    com.kimjisub.launchpad.ui.compose.EmptyLibraryScreen(
                        playNow = state, offline = offline,
                        onPlayNow = { asked += "play" }, onCancelPlayNow = { asked += "cancel" },
                        onStore = { asked += "store" }, onOpenFile = { asked += "file" }, onGuide = {}, onSettings = {},
                        updateNotice = null, onCheckUpdate = null, checkingUpdate = false,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Horizontal)),
                    )
                }
            }
        }
        val button = compose.onNodeWithTag("empty_play_now").fetchSemanticsNode().boundsInRoot
        screen.onMain { state = PlayNow.State.Receiving(0.42f) }
        compose.onNodeWithTag("empty_play_now").assertDoesNotExist()
        compose.onNodeWithText("42%").assertIsDisplayed()
        assertEquals("The progress moved away from the button", button, compose.onNodeWithTag("empty_progress").fetchSemanticsNode().boundsInRoot)
        screen.capture("empty-library-receiving")
        compose.onNodeWithTag("empty_cancel").performClick()

        screen.onMain { state = PlayNow.State.Failed }
        compose.onNodeWithText(screen.text(R.string.empty_failed)).assertIsDisplayed()
        compose.onNodeWithText(screen.text(R.string.update_retry)).assertIsDisplayed()
        screen.capture("empty-library-failed")
        compose.onNodeWithTag("empty_play_now").performClick()

        screen.onMain { offline = true }
        compose.onNodeWithText(screen.text(R.string.offline_notice)).assertIsDisplayed()
        compose.onNodeWithText(screen.text(R.string.empty_failed)).assertDoesNotExist()
        compose.onNodeWithTag("empty_store").assertIsDisplayed().performClick()
        compose.onNodeWithTag("empty_file").assertIsDisplayed().performClick()
        screen.capture("empty-library-offline")
        assertEquals(listOf("cancel", "play", "store", "file"), asked)
    }

    @Test fun captureGuardRejectsPortraitBlackAndMisplacedFrames() {
        val primary = Rect(120, 400, 560, 504)
        val frame = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val portrait = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888)
        try {
            assertTrue("The old capture path accepts a non-empty bitmap", frame.width > 0)
            org.junit.Assert.assertFalse(emptyLibraryFrameIsVisible(frame, 1280 to 720, primary))
            Canvas(frame).apply {
                drawColor(android.graphics.Color.rgb(22, 30, 43))
                drawRect(primary, Paint().apply { color = android.graphics.Color.rgb(255, 143, 0) })
                drawRect(200f, 440f, 480f, 460f, Paint().apply { color = android.graphics.Color.BLACK })
            }
            assertTrue(emptyLibraryFrameIsVisible(frame, 1280 to 720, primary))
            Canvas(portrait).drawRect(primary, Paint().apply { color = android.graphics.Color.rgb(255, 143, 0) })
            org.junit.Assert.assertFalse(emptyLibraryFrameIsVisible(portrait, 1280 to 720, primary))
            org.junit.Assert.assertFalse(emptyLibraryFrameIsVisible(frame, 1280 to 720, Rect(700, 400, 1000, 504)))
            org.junit.Assert.assertFalse(emptyLibraryFrameIsVisible(frame, 1280 to 720, Rect()))
            org.junit.Assert.assertFalse(emptyLibraryFrameIsVisible(frame, 1280 to 720, Rect(1200, 400, 1400, 504)))
        } finally { frame.recycle(); portrait.recycle() }
    }

    private fun captureLayout(name: String, size: Pair<Int, Int>, density: Int, language: String, systemScale: String) {
        val expectedSize = maxOf(size.first, size.second) to minOf(size.first, size.second)
        val expectedScale = minOf(systemScale.toFloat(), 1.3f)
        val relative = "basefeatures-captures/$name.png"
        // A failed new attempt must not leave a previous successful-looking file at this path.
        screen.device.executeShellCommand("rm -f ${TestCaptures.DIRECTORY}/$relative")
        var previous: Bitmap? = null
        var rejected = 0
        var state = "No frame read"
        try {
            screen.await({ "No verified empty-library frame: $state; rejected=$rejected" }) {
                compose.waitForIdle()
                val configurationReady = screen.onMain {
                    val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<MainActivity>().singleOrNull() ?: return@onMain false
                    val config = activity.resources.configuration
                    state = "locale=${config.locales[0].language} orientation=${config.orientation} " +
                        "density=${config.densityDpi} appFontScale=${config.fontScale} systemFontScale=$systemScale"
                    config.locales[0].language == language && config.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                        config.densityDpi == density && kotlin.math.abs(config.fontScale - expectedScale) < .01f &&
                        activity.window.decorView.hasWindowFocus()
                }
                val systemFontScale = screen.device.executeShellCommand("settings get system font_scale").trim().toFloatOrNull()
                if (!configurationReady || systemFontScale != systemScale.toFloat() ||
                    screen.device.displayWidth != expectedSize.first || screen.device.displayHeight != expectedSize.second) return@await false
                val button = screen.device.findObject(By.res("empty_play_now")) ?: return@await false
                val primary = try {
                    val label = screen.text(R.string.empty_primary)
                    if (button.text != label && button.findObject(By.text(label)) == null) return@await false
                    button.visibleBounds
                } catch (_: androidx.test.uiautomator.StaleObjectException) { return@await false }
                TestCaptures.save(screen.device, relative) { file ->
                    if (!screen.device.takeScreenshot(file)) return@save false
                    val frame = BitmapFactory.decodeFile(file.path) ?: return@save false
                    try {
                        state += " rotation=${screen.device.displayRotation} frame=${frame.width}x${frame.height} primary=$primary"
                        if (!emptyLibraryFrameIsVisible(frame, expectedSize, primary)) {
                            if (rejected++ == 0) TestCaptures.save(screen.device, "basefeatures-captures/rejected-$name.png") {
                                file.copyTo(it, overwrite = true); true
                            }
                            previous?.recycle(); previous = null
                            return@save false
                        }
                        val action = Bitmap.createBitmap(frame, primary.left, primary.top, primary.width(), primary.height())
                        val stable = previous?.sameAs(action) == true
                        previous?.recycle(); previous = action
                        stable
                    } finally { frame.recycle() }
                }
            }
            assertTrue(TestCaptures.save(screen.device, "basefeatures-captures/$name-frame.txt") {
                it.writeText("$state rejectedFrames=$rejected stablePrimaryFrames=2\n"); true
            })
        } finally { previous?.recycle() }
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
                    compose.onNodeWithTag("empty_play_now").assertIsDisplayed()
                    compose.onNodeWithText(screen.text(R.string.empty_title)).assertIsDisplayed()
                    if (scale == "2.0") compose.onNodeWithTag("empty_pads").assertDoesNotExist()
                    captureLayout("empty-library-$name-$language-$scale-start", size, density, language, scale)
                    compose.onNodeWithTag("empty_file").performScrollTo().assertIsDisplayed()
                    compose.onNodeWithTag("empty_play_now").assertIsDisplayed()
                    captureLayout("empty-library-$name-$language-$scale-end", size, density, language, scale)
                    screen.close()
                }
            }
        } finally {
            screen.device.executeShellCommand("settings put system font_scale $oldScale")
            AppLanguage.set(oldLanguage)
        }
    }
}
