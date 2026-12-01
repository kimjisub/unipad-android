package com.kimjisub.launchpad

import android.os.SystemClock
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
 * The order TalkBack steps through the Korean selection screen, before and after the help opens:
 * status, help entry, the help (title, close, every question, web guide), then the selected model.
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

    @Test fun statusHelpQuestionsAndModelFollowTheReadingOrder() {
        val status = Expected("status") {
            it.name.contains(str(R.string.midi_status_none)) || it.name.contains(str(R.string.midi_status_disconnected))
        }
        val models = listOf(R.string.midi_lp_s, R.string.midi_lp_mk2, R.string.midi_lp_pro,
            R.string.midi_lp_pro_cfw, R.string.midi_lp_x, R.string.midi_lp_mini_mk3,
            R.string.midi_lp_mk3, R.string.midi_midi_fighter, R.string.midi_matrix,
            R.string.midi_master_keyboard, R.string.midi_lp_core_fw).map(::str)
        val model = Expected("selected model") { it.name in models }
        val confirm = Expected("\"${str(android.R.string.ok)}\" (action)") { it.name == str(android.R.string.ok) && it.actionable }
        val entry = saying(R.string.midi_help_title, actionable = true)
        val log = StringBuilder("TalkBack 켠 상태의 화면 읽기 순서 기록 (한국어)\n")
        try {
            log.append("\n[도움말 닫힘]\n").append(awaitOrder("closed", listOf(status, entry, model, confirm)).joinToString("\n"))

            compose.onNode(hasText(str(R.string.midi_help_title)) and hasClickAction()).performClick()
            compose.waitForIdle()
            // Items scrolled out of the help are not on screen, so read the top and then the end of it.
            val top = listOf(R.string.midi_help_title, R.string.midi_help_close, R.string.midi_help_find,
                R.string.midi_help_find_body, R.string.midi_help_press, R.string.midi_help_lights).map { saying(it) }
            log.append("\n\n[도움말 열림, 맨 위]\n")
                .append(awaitOrder("open top", listOf(status, entry) + top + listOf(model, confirm)).joinToString("\n"))
            compose.onNodeWithText(str(R.string.midi_help_wrong)).performScrollTo()
            compose.waitForIdle()
            val middle = listOf(R.string.midi_help_lights, R.string.midi_help_wrong).map { saying(it) }
            log.append("\n\n[도움말 열림, 가운데]\n")
                .append(awaitOrder("open middle", listOf(status, entry) + middle + listOf(model, confirm)).joinToString("\n"))
            compose.onNodeWithText(str(R.string.midi_help_web_link)).performScrollTo()
            compose.waitForIdle()
            val end = listOf(R.string.midi_help_chain, R.string.midi_help_firmware, R.string.midi_help_crash,
                R.string.midi_help_web_link).map { saying(it) }
            log.append("\n\n[도움말 열림, 맨 아래]\n")
                .append(awaitOrder("open end", listOf(status, entry) + end + listOf(model, confirm)).joinToString("\n"))
        } finally {
            assertTrue(TestCaptures.save(device, "midi/screen-reader-order-ko.txt") { it.writeText(log.toString()); it.length() > 0 })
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

