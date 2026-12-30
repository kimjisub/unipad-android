package com.kimjisub.launchpad

import androidx.activity.compose.setContent
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.toArgb
import com.kimjisub.launchpad.ui.theme.Orange
import com.kimjisub.launchpad.ui.theme.Green
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.activity.MidiStatusPanel
import com.kimjisub.launchpad.activity.MidiSelectActivity
import com.kimjisub.launchpad.activity.MidiSelectScreen
import com.kimjisub.launchpad.activity.cappedFontScale
import com.kimjisub.launchpad.midi.MidiConnectionStatus
import com.kimjisub.launchpad.midi.MidiConnectionStatus.Phase
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.Timeout
import org.junit.runner.Description
import org.junit.runners.model.Statement
import kotlin.math.abs

/** Rendered status fixtures verify layout, not USB permission or hardware detection. */
class MidiConnectionGuidanceTest {
    private val compose = createAndroidComposeRule<MidiSelectActivity>()
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val language = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                ActivityReadiness.wakeForTest(UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()))
                val previous = AppLanguage.get()
                AppLanguage.set(if (description.methodName.startsWith("korean")) "ko-KR" else "en")
                try { base.evaluate() } finally { AppLanguage.set(previous) }
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(Timeout.seconds(180)).around(language).around(compose)

    @Test fun englishConnectionGuidance() = checkGuidance("en", 1f)
    @Test fun koreanConnectionGuidance() = checkGuidance("ko", 1f)
    @Test fun englishLargeTextConnectionGuidance() = checkGuidance("en", 2f)
    @Test fun koreanLargeTextConnectionGuidance() = checkGuidance("ko", 2f)

    @Test fun reconnectProgressKeepsItsAccessibleName() {
        compose.runOnUiThread {
            compose.activity.setContent {
                UniPadTheme {
                    MidiStatusPanel(MidiConnectionStatus(), {}, {}, {}, {}, reconnecting = true)
                }
            }
        }
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.midi_status_reconnect)).assertExists()
    }

    private fun checkGuidance(language: String, scale: Float) {
        val original = device.executeShellCommand("settings get system font_scale").trim()
        try {
            device.executeShellCommand("settings put system font_scale $scale")
            compose.waitUntil(10000) { abs(compose.activity.resources.configuration.fontScale - cappedFontScale(scale)) < 0.01f }
            compose.runOnUiThread { compose.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            compose.waitForIdle()
            assertTrue(TestCaptures.screenshot(device, "guidance/selection-$language-${scale.toInt()}.png"))
            val fixtures = listOf(
                Triple("none", MidiConnectionStatus(), R.string.midi_status_none),
                Triple("permission", MidiConnectionStatus(7, "Launchpad X", Phase.PERMISSION), R.string.midi_status_permission),
                Triple("connected", MidiConnectionStatus(7, "Launchpad X", Phase.WAITING), R.string.midi_status_connected),
                Triple("waiting-long", MidiConnectionStatus(7, "Launchpad X", Phase.WAITING_LONG), R.string.midi_status_connected),
                Triple("unknown", MidiConnectionStatus(7, "USB Piano 42", Phase.WAITING, modelUnknown = true), R.string.midi_status_unknown),
                Triple("unknown-input", MidiConnectionStatus(7, "USB Piano 42", Phase.INPUT, modelUnknown = true, padActive = true), R.string.midi_status_unknown),
                Triple("unknown-input-idle", MidiConnectionStatus(7, "USB Piano 42", Phase.INPUT, modelUnknown = true), R.string.midi_status_unknown),
                Triple("input", MidiConnectionStatus(7, "Launchpad X", Phase.INPUT, padActive = true), R.string.midi_status_input),
                Triple("input-idle", MidiConnectionStatus(7, "Launchpad X", Phase.INPUT), R.string.midi_status_input),
                Triple("disconnected", MidiConnectionStatus(7, "Launchpad X", Phase.DISCONNECTED), R.string.midi_status_disconnected),
            )
            val clippedTitles = mutableListOf<String>()
            for ((name, status, titleId) in fixtures) {
                var reconnects = 0
                var allows = 0
                compose.runOnUiThread {
                    compose.activity.setContent {
                        UniPadTheme {
                            MidiSelectScreen(
                                status = status, onAllow = { allows++ }, onReconnect = { reconnects++ }, onBrowse = {}, selectedIndex = if (status.phase == Phase.NONE) 0 else 4,
                                dualPadModeEnabled = false, reflectedModeEnabled = false, reflectedSwapSides = false,
                                connectedSessions = emptyList(), selectedSessionId = null, onSessionTargetSelect = {}, onDeviceSelect = {},
                                onDualPadModeChange = {}, onReflectedModeChange = {}, onReflectedSwapSidesChange = {}, onClose = {},
                            )
                        }
                    }
                }
                compose.waitForIdle()
                assertTrue(TestCaptures.screenshot(device, "guidance/$language-${scale.toInt()}-$name.png"))
                val title = compose.activity.getString(titleId)
                val spoken = if (status.phase == Phase.NONE || status.phase == Phase.DISCONNECTED) title else "$title, ${status.deviceName}"
                compose.onNodeWithContentDescription(spoken).assertIsDisplayed()
                compose.onNodeWithContentDescription(compose.activity.getString(R.string.midi_status_web_guide))
                    .assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                // The help icon must not outweigh the status: both icons are drawn the same size,
                // and the help button's touch area stays inside the status panel.
                val statusIcon = compose.onNodeWithTag("midiStatusIcon", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                val helpIcon = compose.onNodeWithTag("midiStatusHelpIcon", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                assertEquals("Help icon width", statusIcon.width, helpIcon.width, 1f)
                assertEquals("Help icon height", statusIcon.height, helpIcon.height, 1f)
                val panel = compose.onNodeWithTag("midiStatusPanel").fetchSemanticsNode().boundsInRoot
                val helpButton = compose.onNodeWithContentDescription(compose.activity.getString(R.string.midi_status_web_guide))
                    .fetchSemanticsNode().boundsInRoot
                assertTrue("Help button $helpButton outside panel $panel", helpButton.right <= panel.right + 1 && helpButton.left >= panel.left)
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNodeWithTag("midiStatusTitle", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                val bounds = compose.onNodeWithTag("midiStatusTitle", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                val report = "$language/$scale/$name title=$title size=${layout.size} bounds=$bounds " +
                    "paragraph=${layout.multiParagraph.width}x${layout.multiParagraph.height} " +
                    "constraints=${layout.layoutInput.constraints} density=${layout.layoutInput.density} " +
                    "widthOverflow=${layout.didOverflowWidth} heightOverflow=${layout.didOverflowHeight} " +
                    "ellipsized=${layout.isLineEllipsized(0)} visibleEnd=${layout.getLineEnd(0, visibleEnd = true)} length=${title.length}"
                println(report)
                assertTrue(TestCaptures.save(device, "guidance/$language-${scale.toInt()}-$name-layout.txt") { it.writeText(report); true })
                assertEquals("Status title must use one line", 1, layouts.single().lineCount)
                // A paragraph can keep the available width even when Text wraps its own width to
                // the glyphs. Check the rendered line rather than that larger paragraph box.
                if (layout.isLineEllipsized(0) || layout.getLineEnd(0, visibleEnd = true) != title.length ||
                    layout.getLineRight(0) > layout.size.width + 1 || layout.getLineBottom(0) > layout.size.height + 1) {
                    clippedTitles.add(report)
                }
                val expectedAction = when (name) {
                    "none", "disconnected" -> R.string.midi_status_reconnect
                    "permission" -> R.string.midi_status_allow
                    "unknown", "unknown-input", "unknown-input-idle" -> R.string.midi_status_choose_model
                    else -> null
                }
                for (action in listOf(R.string.midi_status_reconnect, R.string.midi_status_allow, R.string.midi_status_choose_model)) {
                    val node = compose.onNode(hasText(compose.activity.getString(action)) and hasClickAction())
                    if (action == expectedAction) node.assertIsDisplayed().assertHeightIsAtLeast(48.dp) else node.assertDoesNotExist()
                }
                if (expectedAction != null) {
                    // The action is a small button beside the status, not a slab as wide as the OK button.
                    val drawn = compose.onNodeWithTag("midiStatusAction", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                    assertTrue("Action $drawn is too wide for panel $panel", drawn.width <= panel.width * (if (scale > 1f) 0.8f else 0.6f))
                    assertTrue("Action $drawn outside panel $panel", drawn.right <= panel.right && drawn.bottom <= panel.bottom)
                }
                if (name.startsWith("unknown-input")) {
                    val pixels = compose.onNodeWithTag("midiStatusBadge", useUnmergedTree = true)
                        .assertIsDisplayed().captureToImage().toPixelMap()
                    val orangePixels = (0 until pixels.width).sumOf { x ->
                        (0 until pixels.height).count { y -> pixels[x, y].toArgb() == Orange.toArgb() }
                    }
                    assertTrue("Unknown model must keep its orange warning badge", orangePixels > 0)
                    val panel = compose.onNodeWithTag("midiStatusPanel").captureToImage().toPixelMap()
                    val greenPixels = (0 until panel.width).sumOf { x ->
                        (0 until panel.height).count { y -> panel[x, y].toArgb() == Green.toArgb() }
                    }
                    assertEquals("Only an active press turns the icon green", status.padActive, greenPixels > 0)
                    val colors = "orangeBadgePixels=$orangePixels greenPanelPixels=$greenPixels"
                    assertTrue(TestCaptures.save(device, "guidance/$language-${scale.toInt()}-$name-colors.txt") { it.writeText(colors); true })
                }
                compose.onNodeWithText("Not connecting?").assertDoesNotExist()
                compose.onNodeWithText("연결이 안 되나요?").assertDoesNotExist()
                compose.onNodeWithText(compose.activity.getString(android.R.string.ok)).assertIsDisplayed()
                assertEquals(0, reconnects)
                assertEquals(0, allows)
            }
            assertTrue("Status titles clipped:\n${clippedTitles.joinToString("\n")}", clippedTitles.isEmpty())
        } finally {
            device.executeShellCommand(if (original == "null") "settings delete system font_scale" else "settings put system font_scale $original")
        }
    }
}
