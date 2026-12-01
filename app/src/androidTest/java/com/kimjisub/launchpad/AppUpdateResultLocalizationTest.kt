package com.kimjisub.launchpad

import android.content.res.Configuration
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.manager.PreferenceAppUpdateStore
import com.kimjisub.launchpad.manager.UpdateStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ErrorCollector
import java.io.IOException
import java.util.Locale

/** Real update result dialogs and their actions, with an offline source that never installs. */
class AppUpdateResultLocalizationTest : BaseUITest() {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val errors = ErrorCollector()

    @Test fun spanishResults() = checkResults("es")
    @Test fun indonesianResults() = checkResults("in")
    @Test fun portugueseResults() = checkResults("pt-BR")
    @Test fun germanResults() = checkResults("de")
    @Test fun filipinoResults() = checkResults("fil")
    @Test fun frenchResults() = checkResults("fr")
    @Test fun hindiResults() = checkResults("hi")
    @Test fun italianResults() = checkResults("it")
    @Test fun japaneseResults() = checkResults("ja")
    @Test fun malayResults() = checkResults("ms")
    @Test fun burmeseResults() = checkResults("my")
    @Test fun russianResults() = checkResults("ru")
    @Test fun thaiResults() = checkResults("th")
    @Test fun turkishResults() = checkResults("tr")
    @Test fun vietnameseResults() = checkResults("vi")
    @Test fun simplifiedChineseResults() = checkResults("zh-CN")

    private fun checkResults(language: String) {
        val oldLanguage = AppLanguage.get()
        val oldScale = device.executeShellCommand("settings get system font_scale").trim()
        try {
            device.executeShellCommand("settings put system font_scale 1.0")
            AppLanguage.set(language)
            DisplaySettings.withPhoneDisplay(device, 1080 to 2400, 420) {
                val source = ControlledSource()
                PreferenceAppUpdateStore(context).apply {
                    lastAutoCheckAt = null
                    declinedAt = null
                    installPostponedAt = null
                    downloadRequested = false
                }
                MainActivity.appUpdateSourceForTest = { source }
                launchToMainScreen()
                openNotice()
                assertTrue(waitForText(R.string.update_none))
                compose.waitForIdle()
                takeScreenshot("update_results_${language}_none")
                checkDialogText(R.string.update_none, R.string.update_close)
                closeDialog()

                source.error = IOException("offline")
                openNotice()
                assertTrue(waitForText(R.string.update_check_failed))
                compose.waitForIdle()
                takeScreenshot("update_results_${language}_check_failed")
                checkDialogText(R.string.update_check_failed, R.string.update_check_again, R.string.update_close)
                source.error = null
                device.findObject(By.res("app_update_dialog_confirm")).click()
                assertTrue("retry did not show the successful empty result", waitForText(R.string.update_none))
                closeDialog()

                source.emit(UpdateStatus.Failed)
                assertTrue(waitForText(R.string.update_failed))
                openNotice()
                assertTrue(waitForText(R.string.update_retry))
                compose.waitForIdle()
                takeScreenshot("update_results_${language}_failed_card")
                checkDialogText(R.string.update_failed, R.string.update_retry, R.string.update_check_in_store,
                    R.string.update_later, R.string.update_close)
                closeDialog()
            }
        } finally {
            MainActivity.appUpdateSourceForTest = null
            device.executeShellCommand(if (oldScale == "null") "settings delete system font_scale" else "settings put system font_scale $oldScale")
            AppLanguage.set(oldLanguage)
            awaitScreenSettled()
        }
    }

    /**
     * Restoring the display, font scale and language reaches the open screen a moment later and lays it out
     * again on the main thread. The test must not end inside that layout: the Compose test environment then
     * performs its last frame from the test thread, which fails when it finds the main thread measuring.
     */
    private fun awaitScreenSettled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = SystemClock.uptimeMillis() + 5000L
        var settledChecks = 0
        while (settledChecks < 2 && SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            var settled = false
            instrumentation.runOnMainSync {
                val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()
                val shown = activity?.resources?.configuration
                val wanted = context.applicationContext.resources.configuration
                settled = activity == null || (shown != null && shown.locales == wanted.locales &&
                    shown.fontScale == wanted.fontScale && shown.densityDpi == wanted.densityDpi &&
                    !activity.window.decorView.isLayoutRequested)
            }
            settledChecks = if (settled) settledChecks + 1 else 0
            if (settledChecks < 2) SystemClock.sleep(100)
        }
    }

    private fun waitForText(resource: Int): Boolean {
        // UI Automator waits alone do not advance Compose's test clock after a tap.
        compose.waitUntil(timeoutMillis = 10000L) { device.hasObject(By.text(str(resource))) }
        return device.hasObject(By.text(str(resource)))
    }

    private fun openNotice() {
        compose.waitUntil(timeoutMillis = 10000L) {
            device.findObject(By.res("app_update_notice"))?.isEnabled == true
        }
        device.findObject(By.res("app_update_notice")).click()
    }

    private fun closeDialog() {
        device.findObject(By.res("app_update_dialog_dismiss")).click()
        compose.waitUntil(timeoutMillis = 5000L) { !device.hasObject(By.res("app_update_dialog")) }
        assertTrue("closing the result did not return to the pack list", waitForMainScreen())
    }

    private fun checkDialogText(vararg resources: Int) {
        val english = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) })
        resources.forEach { resource ->
            errors.checkSucceeds {
                val translated = str(resource)
                assertFalse("result still uses English: $translated", translated == english.getString(resource))
                val text = compose.onNode(hasText(translated) and hasAnyAncestor(hasTestTag("app_update_dialog")), useUnmergedTree = true)
                text.assertIsDisplayed()
                val layouts = mutableListOf<TextLayoutResult>()
                text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                val bounds = text.fetchSemanticsNode().boundsInRoot
                println("Result '$translated': lines=${layout.lineCount}, size=${layout.size}, " +
                    "paragraph=${layout.multiParagraph.width}x${layout.multiParagraph.height}, overflow=${layout.hasVisualOverflow}, bounds=$bounds")
                assertFalse("result exceeds its lines: $translated", layout.multiParagraph.didExceedMaxLines)
                for (line in 0 until layout.lineCount) {
                    println("Result line $line: left=${layout.getLineLeft(line)}, right=${layout.getLineRight(line)}, bottom=${layout.getLineBottom(line)}")
                    assertFalse("result is ellipsized: $translated", layout.isLineEllipsized(line))
                    // Layout sizes are integer pixels; drawn line coordinates retain fractions.
                    assertTrue("result clipped on the left", layout.getLineLeft(line) >= -1)
                    assertTrue("result clipped on the right", layout.getLineRight(line) <= layout.size.width + 1)
                    assertTrue("result clipped vertically", layout.getLineBottom(line) <= layout.size.height + 1)
                    assertTrue("visible result clipped horizontally", bounds.width >= layout.getLineRight(line) - layout.getLineLeft(line) - 1)
                }
                assertTrue("visible result clipped vertically", bounds.height >= layout.getLineBottom(layout.lineCount - 1) - 1)
            }
        }
    }
}
