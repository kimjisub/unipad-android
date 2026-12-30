package com.kimjisub.launchpad.basefeatures

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.ActivityReadiness
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ScreenReader
import com.kimjisub.launchpad.ScreenReaderOrder
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceFirstPlayGuideStore
import com.kimjisub.launchpad.ui.compose.StarterPackRow
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import com.kimjisub.launchpad.viewmodel.FirstPlayPack
import com.kimjisub.launchpad.viewmodel.PlayNow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** A library without packs is the usual main screen, whose list offers one pack; a new player is pointed at it. */
class EmptyLibraryTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val screen = FeatureScreen()
    private val guidePrefs = screen.context.getSharedPreferences("first_play_guide", 0)
    private val savedGuide = guidePrefs.all.toMap()
    private val guide = FirstPlayGuide(PreferenceFirstPlayGuideStore(screen.context))

    private val starter = By.res("main_starter_pack")
    private val bubble = By.res("guide_bubble")

    @Before fun emptyNewInstall() {
        // A real phone can sleep while its test waits for the build turn.
        ActivityReadiness.wakeForTest(screen.device)
        screen.assertDedicatedWorkspace()
        screen.cleanPacks()
        MainActivity.appUpdateSourceForTest = { com.kimjisub.launchpad.ControlledSource() }
        newInstall()
    }

    private fun newInstall() =
        assertTrue(guidePrefs.edit().clear().putString("install", FirstPlayGuide.INSTALL_NEW).putBoolean("ended", false).commit())

    @After fun restore() {
        screen.close()
        MainActivity.appUpdateSourceForTest = null
        guidePrefs.edit().clear().apply {
            savedGuide.forEach { (key, value) -> when (value) {
                is String -> putString(key, value)
                is Boolean -> putBoolean(key, value)
            } }
        }.commit()
    }

    /** Under the Compose rule the screen moves on only while the test waits for Compose. */
    private fun awaitGuideGone() = screen.await("the guide stayed") {
        compose.waitForIdle()
        !screen.has(bubble)
    }

    /** The rail, the list and the information panel are there, and the offered pack counts nowhere. */
    private fun assertUsualMainScreen() {
        for (tab in listOf("library", "store", "settings")) compose.onNodeWithTag("main_tab_$tab").assertIsDisplayed()
        compose.onNodeWithTag("main_info_panel").assertIsDisplayed()
        compose.onNodeWithTag("main_starter_pack").assertIsDisplayed()
        compose.onNode(hasText(FirstPlayPack.title) and hasText("${FirstPlayPack.megabytes} ${screen.text(R.string.mb)}")).assertIsDisplayed()
        compose.onNodeWithTag("main_get_packs").assertIsDisplayed()
        compose.onNodeWithTag("main_open_file").assertIsDisplayed()
        compose.onNode(hasContentDescription(screen.text(R.string.MTP_count)) and hasText("0")).assertExists()
        compose.onNodeWithTag("main_pack_${FirstPlayPack.code}").assertDoesNotExist()
        // Nothing to search or sort.
        compose.onNode(hasContentDescription(screen.text(R.string.transfer_search))).assertDoesNotExist()
    }

    @Test fun aNewPlayerIsPointedAtTheOfferedPackOnTheUsualMainScreen() {
        screen.launch(MainActivity::class.java)
        screen.node(By.text(screen.text(R.string.first_play_store_get)).hasAncestor(bubble))
        assertUsualMainScreen()
        assertGuideWhole("start")
        screen.capture("empty-library-new-player")
    }

    @Test fun anExistingUserWithoutPacksSeesOnlyTheOfferedPack() {
        assertTrue(guidePrefs.edit().clear().putString("install", FirstPlayGuide.INSTALL_EXISTING).putBoolean("ended", true).commit())
        screen.launch(MainActivity::class.java)
        screen.node(starter)
        assertFalse("an existing user got the guide", screen.within(1500) { screen.has(bubble) })
        assertUsualMainScreen()
        screen.capture("empty-library-existing-user")
    }

    @Test fun theCloseButtonAndBackEachEndTheGuideAndStayInTheLibrary() {
        for (close in listOf<() -> Unit>({ screen.click(By.res("guide_close")) }, { screen.device.pressBack() })) {
            newInstall()
            screen.launch(MainActivity::class.java)
            screen.node(bubble)
            close()
            awaitGuideGone()
            assertFalse("the guide still runs", guide.running)
            assertTrue("the library was left", screen.resumed() is MainActivity)
            assertUsualMainScreen()
            screen.close()
            screen.launch(MainActivity::class.java)
            screen.node(starter)
            assertFalse("the guide came back", screen.within(1500) { screen.has(bubble) })
            screen.close()
        }
    }

    /** Real touches through the dimmed screen: the rail's tabs and file button, and the two actions under the list. */
    @Test fun everythingUnderTheDimmedScreenStillWorks() {
        screen.launch(MainActivity::class.java)
        screen.node(bubble)
        screen.click(By.res("main_tab_settings"))
        screen.node(By.res("main_settings"))
        awaitGuideGone()
        screen.device.pressBack()
        screen.node(bubble)
        screen.click(By.res("main_tab_store"))
        screen.node(By.res("main_store"))
        screen.click(By.res("main_tab_library"))
        screen.node(bubble)
        for (open in listOf(By.desc(screen.text(R.string.import_unipack)), By.res("main_open_file"))) {
            screen.click(open)
            screen.node(PICKER)
            screen.dismissDocumentPicker()
            screen.awaitActivity(MainActivity::class.java)
            screen.node(bubble)
        }
        screen.click(By.res("main_get_packs"))
        screen.node(By.res("main_store"))
        assertTrue("using the screen ended the guide", guide.running)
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
            compose.onNodeWithTag("main_starter_pack").assertDoesNotExist()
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

    // Compose links its items in reading order only while a screen reader runs.
    @Test fun aScreenReaderMeetsTheGuideThenTheUsualScreen() = ScreenReader.with(screen.device) {
        screen.launch(MainActivity::class.java)
        screen.node(bubble)
        val row = "${FirstPlayPack.title}, ${FirstPlayPack.megabytes} ${screen.text(R.string.mb)}, ${screen.text(R.string.led)}, ${screen.text(R.string.download)}"
        val expected = listOf(R.string.first_play_store_get, R.string.first_play_coach_close, R.string.main_tab_library, R.string.store,
            R.string.import_unipack, R.string.setting).map(screen::text) + row +
            listOf(R.string.guide_download_new, R.string.guide_import_external, R.string.cd_logo, R.string.update_check).map(screen::text)
        var names = emptyList<String>()
        screen.await({ "The reading order $names differs from $expected" }) {
            names = ScreenReaderOrder.read(automation = ScreenReader.automation()).map { it.name }
            var cursor = 0
            expected.all { name ->
                val next = names.drop(cursor).indexOfFirst { it == name }
                if (next < 0) false else { cursor += next + 1; true }
            }
        }
        assertEquals("The guide is not read first", expected.take(2), names.take(2))
        screen.close()
    }

    @Test fun settingsRecoveryShowsAnExplanationAndCancelKeepsTheFolderDisconnected() {
        if (Build.VERSION.SDK_INT < 30) {
            screen.launch(MainActivity::class.java)
            compose.onNodeWithTag("main_tab_settings").performClick()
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
            compose.onNodeWithTag("main_tab_settings").performClick()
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
            compose.onNodeWithTag("main_starter_pack").assertIsDisplayed()
        } finally { prefs.backupSafUri = oldUri }
    }

    /** Receiving, a failure and being offline all show in the row itself, each with its way on. */
    @Test fun theRowShowsItsProgressAndProblemsInPlace() {
        var state by mutableStateOf<PlayNow.State>(PlayNow.State.Idle)
        var offline by mutableStateOf(false)
        val asked = mutableListOf<String>()
        screen.launch(MainActivity::class.java)
        screen.onMain {
            (screen.resumed() as MainActivity).setContent {
                UniPadTheme {
                    Column(Modifier.safeDrawingPadding().width(320.dp)) {
                        StarterPackRow(state, offline, onReceive = { asked += "receive" }, onCancel = { asked += "cancel" })
                    }
                }
            }
        }
        val row = compose.onNodeWithTag("main_starter_pack")
        fun says(id: Int) = compose.onNode(hasTestTag("main_starter_pack") and hasContentDescription(screen.text(id))).assertIsDisplayed()
        fun reason(id: Int) = compose.onNode(hasTestTag("main_starter_pack") and hasText(screen.text(id))).assertIsDisplayed()
        val offered = row.fetchSemanticsNode().boundsInRoot
        says(R.string.download)
        row.performClick()

        screen.onMain { state = PlayNow.State.Receiving(null) }
        reason(R.string.empty_preparing)
        screen.onMain { state = PlayNow.State.Receiving(0.42f) }
        compose.onNode(hasTestTag("main_starter_pack") and hasText("42%")).assertIsDisplayed()
        assertEquals("The row moved while receiving", offered.topLeft, row.fetchSemanticsNode().boundsInRoot.topLeft)
        assertFalse("The row can be pressed again while receiving", row.fetchSemanticsNode().config.contains(SemanticsActions.OnClick))
        screen.capture("empty-library-row-receiving")
        val cancel = compose.onNodeWithTag("main_starter_cancel")
        val density = screen.onMain { screen.resumed().resources.displayMetrics.density }
        assertTrue("Cancel is smaller than 48dp", cancel.fetchSemanticsNode().boundsInRoot.let { minOf(it.width, it.height) } >= 48 * density - 1)
        cancel.performClick()

        screen.onMain { state = PlayNow.State.Failed }
        reason(R.string.empty_failed)
        says(R.string.update_retry)
        screen.capture("empty-library-row-failed")
        row.performClick()

        screen.onMain { offline = true }
        reason(R.string.offline_notice)
        compose.onNodeWithText(screen.text(R.string.empty_failed)).assertDoesNotExist()
        says(R.string.update_retry)
        screen.capture("empty-library-row-offline")
        row.performClick()
        assertEquals(listOf("receive", "cancel", "receive", "receive"), asked)
    }

    @Test fun theGuideAt914x411() = layouts("914x411", 1080 to 2400, 420)
    @Test fun theGuideAt640x360() = layouts("640x360", 720 to 1280, 320)
    @Test fun theGuideAt1280x800() = layouts("1280x800", 1600 to 2560, 320)

    /** Upright, as on a foldable's cover screen, where the panel goes under the list. */
    @Test fun theGuideInAnUprightWindow() = layouts("411x914", 1080 to 2400, 420, upright = true)

    private fun layouts(name: String, size: Pair<Int, Int>, density: Int, upright: Boolean = false) {
        val oldLanguage = AppLanguage.get()
        val oldScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        try {
            for (language in listOf("ko", "de")) for (scale in listOf("1.0", "2.0")) {
                newInstall()
                AppLanguage.set(language)
                screen.device.executeShellCommand("settings put system font_scale $scale")
                DisplaySettings.withPhoneDisplay(screen.device, size, density) {
                    screen.launch(MainActivity::class.java)
                    if (upright) {
                        screen.onMain { screen.resumed().requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
                        screen.await("the window did not turn upright") {
                            screen.onMain { screen.resumed().resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
                        }
                    }
                    screen.node(bubble)
                    assertGuideWhole("$name-$language-$scale")
                    screen.click(By.res("guide_close"))
                    awaitGuideGone()
                    SystemClock.sleep(400)
                    screen.capture("empty-library-$name-$language-$scale-closed")
                    screen.close()
                }
            }
        } finally {
            screen.device.executeShellCommand(if (oldScale == "null") "settings delete system font_scale" else "settings put system font_scale $oldScale")
            AppLanguage.set(oldLanguage)
        }
    }

    /** The bubble is whole, with a 48 dp close button, and covers neither the row, the other actions nor the rail. */
    private fun assertGuideWhole(case: String) {
        repeat(3) {
            SystemClock.sleep(200) // The scrim fades in and a turned window settles.
            compose.waitForIdle()
        }
        screen.capture("empty-library-$case")
        val density = screen.onMain { screen.resumed().resources.displayMetrics.density }
        val window = screen.onMain { screen.bounds(screen.resumed().window.decorView) }
        val area = screen.node(bubble).visibleBounds
        val close = screen.node(By.res("guide_close")).visibleBounds
        assertTrue("$case: the bubble $area leaves the window $window", window.contains(area))
        assertTrue("$case: the close button is cut to $close in $area", minOf(close.width(), close.height()) >= 48 * density - 1 && area.contains(close))
        val always = listOf(starter, By.res("main_tab_store"), By.res("main_tab_settings"), By.desc(screen.text(R.string.import_unipack)))
        // In a window both narrow and short the two actions are further down the list; the rail still has both.
        val inSight = listOf(By.res("main_get_packs"), By.res("main_open_file")).filter(screen::has)
        for (other in always + inSight) {
            val bounds = screen.node(other).visibleBounds
            assertFalse("$case: the bubble $area covers $other $bounds", Rect.intersects(area, bounds))
        }
    }

    private companion object {
        val PICKER = By.pkg(java.util.regex.Pattern.compile(".*documentsui"))
    }
}
