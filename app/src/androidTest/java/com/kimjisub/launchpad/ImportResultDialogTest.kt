package com.kimjisub.launchpad

import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kimjisub.launchpad.activity.ThemeActivity
import com.kimjisub.launchpad.tool.ImportFailure
import com.kimjisub.launchpad.ui.compose.ImportProgressDialog
import com.kimjisub.launchpad.ui.compose.ImportResult
import com.kimjisub.launchpad.ui.compose.ImportResultDialog
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A failed import shows one line for its cause and offers another pick; importing shows only a bar. */
@RunWith(AndroidJUnit4::class)
class ImportResultDialogTest {
	@get:Rule val compose = createEmptyComposeRule()

	private val context = InstrumentationRegistry.getInstrumentation().targetContext
	private fun str(id: Int) = context.getString(id)

	private val hasText = SemanticsMatcher("has text") { SemanticsProperties.Text in it.config }

	private fun show(content: @Composable () -> Unit, check: () -> Unit) {
		val scenario = ActivityScenario.launch(ThemeActivity::class.java)
		try {
			scenario.onActivity { it.setContent { UniPadTheme { content() } } }
			compose.waitForIdle()
			check()
		} finally {
			scenario.close()
		}
	}

	@Test
	fun progressShowsOnlyItsTitle() = show({ ImportProgressDialog() }) {
		compose.onNodeWithText(str(R.string.importing)).assertExists()
		compose.onAllNodes(hasText, useUnmergedTree = true).assertCountEquals(1)
	}

	@Test
	fun eachFailureShowsItsOneLineAndTheSameActions() {
		val causes = mapOf(
			ImportFailure.NOT_ZIP to R.string.import_not_zip,
			ImportFailure.NOT_UNIPACK to R.string.import_not_unipack,
			ImportFailure.CANNOT_OPEN to R.string.import_cannot_open,
			ImportFailure.MULTIPLE_PACKS to R.string.import_multiple_packs,
			ImportFailure.OTHER to null,
		)
		for ((failure, cause) in causes) {
			val dismissed = mutableStateOf(0)
			val picked = mutableStateOf(0)
			val opened = mutableStateOf(0)
			show({
				ImportResultDialog(
					result = ImportResult.Error(failure),
					onDismiss = { dismissed.value++ },
					onPlayNow = {},
					onPickAnother = { picked.value++ },
					onOpenPackStructure = { opened.value++ },
				)
			}) {
				compose.onNodeWithText(str(R.string.importFailed)).assertExists()
				for (line in causes.values.filterNotNull()) {
					compose.onAllNodesWithText(str(line)).assertCountEquals(if (line == cause) 1 else 0)
				}
				val link = compose.onAllNodesWithText(str(R.string.import_pack_structure))
				if (failure == ImportFailure.NOT_UNIPACK) {
					link[0].performClick()
					assertEquals(1, opened.value)
				} else {
					link.assertCountEquals(0)
				}
				// Status, cause, link and the two buttons are all the text there is.
				val texts = 1 + (if (cause != null) 1 else 0) + (if (failure == ImportFailure.NOT_UNIPACK) 1 else 0) + 2
				compose.onAllNodes(hasText, useUnmergedTree = true).assertCountEquals(texts)

				compose.onNodeWithText(str(R.string.import_pick_another)).performClick()
				assertEquals("$failure", 1, picked.value)
				compose.onNodeWithText(str(R.string.close)).performClick()
				assertEquals("$failure", 1, dismissed.value)
			}
		}
	}
}
