package com.kimjisub.launchpad

import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.kimjisub.launchpad.activity.MainActivity
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The library's "restore missing packs" opens the settings' storage with the backup card lit, once:
 * opening the storage again, from another category or from another tab, shows it unlit.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.R)
class BackupHighlightTest : BaseUITest() {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var main: ActivityScenario<MainActivity>? = null

    @After
    fun close() {
        main?.close()
    }

    @Test
    fun theBackupHighlightAnswersOneRequest() {
        main = ActivityScenario.launch(Intent(context, MainActivity::class.java))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) handlePermissionDialogs()
        ActivityReadiness.awaitMainLibraryRead(MAIN_WAIT)
        compose.waitUntil(MAIN_WAIT) { exists(hasTestTag("main_tab_library")) }

        val restore = compose.onNode(hasText(str(R.string.guide_restore_packs)) and hasClickAction())
        restore.performScrollTo()
        restore.performClick()
        compose.waitUntil(10000) { exists(hasTestTag("main_tab_settings") and isSelected()) }
        compose.waitUntil(10000) { exists(hasTestTag(LIT)) }
        takeScreenshot("backup_highlight_requested")

        // Another category and back to the storage.
        category(R.string.settings_device)
        compose.waitUntil(5000) { !exists(hasText(str(R.string.backup_section))) }
        category(R.string.settings_storage)
        compose.waitUntil(5000) { exists(hasText(str(R.string.backup_section))) }
        takeScreenshot("backup_highlight_storage_again")
        assertFalse("The backup card lit again on opening the storage again", exists(hasTestTag(LIT)))

        // Another tab and back to the settings, then the storage.
        tab("library")
        tab("settings")
        category(R.string.settings_storage)
        compose.waitUntil(5000) { exists(hasText(str(R.string.backup_section))) }
        takeScreenshot("backup_highlight_settings_again")
        assertFalse("The backup card lit again on opening the settings tab again", exists(hasTestTag(LIT)))
    }

    private fun category(title: Int) {
        compose.onNode(hasText(str(title)) and hasClickAction()).performClick()
    }

    private fun tab(name: String) {
        compose.onNode(hasTestTag("main_tab_$name")).performClick()
        compose.waitUntil(10000) { exists(hasTestTag("main_tab_$name") and isSelected()) }
    }

    private fun exists(matcher: SemanticsMatcher): Boolean =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private companion object {
        const val LIT = "settings_backup_highlighted"
        const val MAIN_WAIT = 30_000L
    }
}
