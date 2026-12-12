package com.kimjisub.launchpad

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import com.kimjisub.launchpad.activity.MidiSelectScreen
import com.kimjisub.launchpad.midi.MidiConnectionStatus
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.activity.MidiSelectActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.Timeout
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * The order TalkBack steps through the Korean connection screen:
 * status and web guide, the status action, the selected model and confirmation.
 *
 * Compose links the items in reading order only while a screen reader runs, so TalkBack is enabled
 * for the test ([ScreenReader]); the order is read from those links with TalkBack's rules
 * ([ScreenReaderOrder]). Its speech is not heard.
 */
class MidiSelectScreenReaderOrderTest {
    private val compose = createAndroidComposeRule<MidiSelectActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val automation get() = ScreenReader.automation()
    private fun str(id: Int) = compose.activity.getString(id)

    private val talkBackInKorean = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                ActivityReadiness.wakeForTest(device)
                val oldLanguage = AppLanguage.get()
                try {
                    // The language is set before TalkBack starts, so the screen it first reads is already Korean.
                    AppLanguage.set("ko-KR")
                    // Only items on screen are read, and a phone shorter than the emulator scrolls the selected
                    // model out of the left panel; read it at the emulator's display.
                    ScreenReader.with(device) { DisplaySettings.withPhoneDisplay(device, 1080 to 2400, 420) { base.evaluate() } }
                } finally {
                    AppLanguage.set(oldLanguage)
                }
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(Timeout.seconds(180)).around(talkBackInKorean).around(compose)

    private class Expected(val label: String, val matches: (ScreenReaderOrder.Stop) -> Boolean)

    private fun saying(id: Int, actionable: Boolean = false) =
        Expected("\"${str(id)}\"${if (actionable) " (action)" else ""}") { it.name.contains(str(id)) && (!actionable || it.actionable) }

    @Test fun statusActionGuideAndModelFollowTheReadingOrder() {
        val status = Expected("status") {
            it.name.contains(str(R.string.midi_status_none)) || it.name.contains(str(R.string.midi_status_disconnected))
        }
        val model = Expected("selected model") { it.name == str(R.string.midi_lp_s) }
        val confirm = Expected("confirmation") { it.name == str(android.R.string.ok) && it.actionable }
        val log = StringBuilder("TalkBack connection screen reading order (Korean)\n")
        try {
            log.append(awaitOrder("connection", listOf(status, saying(R.string.midi_status_web_guide, true),
                saying(R.string.midi_status_reconnect, true), model, confirm)).joinToString("\n"))
        } finally {
            assertTrue(TestCaptures.save(device, "midi/screen-reader-order-ko.txt") { it.writeText(log.toString()); it.length() > 0 })
        }
    }

    @Test fun chooseModelMovesTalkBackToTheFirstCard() {
        compose.runOnUiThread {
            compose.activity.setContent {
                UniPadTheme {
                    MidiSelectScreen(
                        status = MidiConnectionStatus(7, "USB Piano 42", MidiConnectionStatus.Phase.WAITING, modelUnknown = true),
                        onAllow = {}, onBrowse = {}, selectedIndex = 9,
                        dualPadModeEnabled = false, reflectedModeEnabled = false, reflectedSwapSides = false,
                        connectedSessions = emptyList(), selectedSessionId = null, onSessionTargetSelect = {}, onDeviceSelect = {},
                        onDualPadModeChange = {}, onReflectedModeChange = {}, onReflectedSwapSidesChange = {}, onClose = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        awaitOrder("unknown model", listOf(saying(R.string.midi_status_unknown), saying(R.string.midi_status_web_guide, true),
            saying(R.string.midi_status_choose_model, true)))
        val action = requireNotNull(actionNamed(ScreenReaderOrder.activeRoot(automation = automation), str(R.string.midi_status_choose_model))) {
            "Choose model has no accessible button"
        }
        assertTrue("TalkBack could not focus Choose model", action.isAccessibilityFocused || action.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS))
        assertTrue("TalkBack could not activate Choose model", action.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        // Platform accessibility actions do not advance Compose's test clock. Let the model
        // scroll and its frame-based focus handoff run before reading the platform focus.
        compose.waitForIdle()
        compose.onNodeWithContentDescription(str(R.string.midi_lp_s)).assertIsFocused()
        val deadline = SystemClock.uptimeMillis() + 5000L
        var name = ""
        do {
            val focused = ScreenReaderOrder.activeRoot(automation = automation).findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            name = focused?.contentDescription?.toString().orEmpty()
            if (name.contains(str(R.string.midi_lp_s))) break
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < deadline)
        val diagnostics = focusDiagnostics()
        assertTrue(TestCaptures.save(device, "midi/model-focus.txt") { it.writeText(diagnostics); it.length() > 0 })
        assertTrue("TalkBack focus did not move to the model list: $name\n$diagnostics", name.contains(str(R.string.midi_lp_s)))
    }

    private fun focusDiagnostics(): String {
        val log = StringBuilder()
        fun visitNode(node: AccessibilityNodeInfo, depth: Int) {
            node.refresh()
            log.appendLine("${" ".repeat(depth)}${node.className}: text=${node.text}, description=${node.contentDescription}, input=${node.isFocused}, accessibility=${node.isAccessibilityFocused}, visible=${node.isVisibleToUser}")
            for (index in 0 until node.childCount) node.getChild(index)?.let { visitNode(it, depth + 1) }
        }
        visitNode(ScreenReaderOrder.activeRoot(automation = automation), 0)
        compose.runOnUiThread {
            fun visitView(view: View) {
                if (view is RootForTest) {
                    log.appendLine("Compose root ${view.javaClass.name}, provider=${view.accessibilityNodeProvider}")
                    view.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).filter {
                        it.config.getOrNull(SemanticsProperties.Focused) == true ||
                            it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(str(R.string.midi_lp_s)) == true
                    }.forEach { node ->
                        val platform = view.accessibilityNodeProvider?.createAccessibilityNodeInfo(node.id)
                        log.appendLine("Semantics ${node.id} ${node.config}, platform=$platform")
                    }
                }
                if (view is ViewGroup) for (index in 0 until view.childCount) visitView(view.getChildAt(index))
            }
            visitView(compose.activity.window.decorView)
        }
        return log.toString()
    }

    private fun actionNamed(node: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        node.refresh()
        if (node.text?.toString()?.contains(label) == true || node.contentDescription?.toString()?.contains(label) == true) {
            generateSequence(node) { it.parent }.firstOrNull { candidate ->
                candidate.isClickable || candidate.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }
            }?.let { return it }
        }
        return (0 until node.childCount).firstNotNullOfOrNull { index ->
            node.getChild(index)?.let { actionNamed(it, label) }
        }
    }

    /** Reads until [expected] appears in order (other items may sit between), as the screen may still be settling. */
    private fun awaitOrder(state: String, expected: List<Expected>): List<ScreenReaderOrder.Stop> {
        val deadline = SystemClock.uptimeMillis() + 10_000L
        var stops: List<ScreenReaderOrder.Stop>
        var problem: String?
        do {
            stops = ScreenReaderOrder.read(automation = automation)
            var from = 0
            problem = expected.firstNotNullOfOrNull { want ->
                val at = (from until stops.size).firstOrNull { want.matches(stops[it]) }
                if (at == null) "${want.label} missing after item $from" else { from = at + 1; null }
            } ?: stops.firstOrNull { it.actionable && it.name.isBlank() && !it.labelOutOfView }?.let { "a control has no name: $it" }
            if (problem == null) return stops
            SystemClock.sleep(200)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("$state: $problem\n${stops.joinToString("\n")}")
    }
}

