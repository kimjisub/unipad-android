package com.kimjisub.launchpad

import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.SemanticsNodeInteraction
import android.app.Instrumentation
import android.content.Intent
import android.content.ActivityNotFoundException
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import android.view.ViewGroup
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.activity.MidiSelectActivity
import com.kimjisub.launchpad.activity.MidiSelectScreen
import com.kimjisub.launchpad.midi.MidiConnectionStatus
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.kimjisub.launchpad.midi.MidiConnection
import com.kimjisub.launchpad.midi.driver.LaunchpadMiniMK3
import com.kimjisub.launchpad.midi.driver.LaunchpadS
import com.kimjisub.launchpad.midi.driver.LaunchpadPROCFW
import com.kimjisub.launchpad.midi.driver.MasterKeyboard
import com.kimjisub.launchpad.midi.driver.DriverRef
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import com.kimjisub.launchpad.activity.cappedFontScale
import kotlin.math.abs

/** Connection state, model selection, text scaling and browser navigation. */
class MidiSelectScreenTest {
    private val compose = createAndroidComposeRule<MidiSelectActivity>()
    // A landscape Activity and UiAutomation can overwrite the user's rotation preference.
    // Enter before either the Activity or locale change, and restore after both have closed.
    private val rotation = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                val fields = listOf("accelerometer_rotation", "user_rotation")
                fun snapshot() = fields.associateWith { name ->
                    device.executeShellCommand("settings get system $name").trim().also {
                        check(it == "null" || it.toIntOrNull() != null) { "Cannot save $name: $it" }
                    }
                }
                val original = snapshot()
                var failure: Throwable? = null
                try {
                    base.evaluate()
                } catch (t: Throwable) {
                    failure = t
                    throw t
                } finally {
                    // Try both writes even if one fails, and keep the screen test's original error.
                    val cleanupFailures = original.mapNotNull { (name, value) ->
                        runCatching {
                            device.executeShellCommand(
                                if (value == "null") "settings delete system $name"
                                else "settings put system $name $value",
                            )
                        }.exceptionOrNull()
                    }.toMutableList()
                    runCatching {
                        val restored = snapshot()
                        check(restored == original) { "Rotation settings were not restored: $original -> $restored" }
                    }.exceptionOrNull()?.let { cleanupFailures.add(it) }
                    cleanupFailures.firstOrNull()?.let { cleanupFailure ->
                        cleanupFailures.drop(1).forEach(cleanupFailure::addSuppressed)
                        failure?.addSuppressed(cleanupFailure) ?: throw cleanupFailure
                    }
                }
            }
        }
    }
    // Choose the locale before launching the Activity. Changing it mid-test can leave
    // Espresso waiting forever for the old Activity's locale/configuration callback.
    private val language = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                val korean = description.methodName.startsWith("korean")
                ActivityReadiness.wakeForTest(UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()))
                val original = AppLanguage.get()
                AppLanguage.set(if (korean) "ko-KR" else "en")
                try { base.evaluate() } finally { AppLanguage.set(original) }
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(Timeout.seconds(180))
        .around(rotation).around(language).around(compose)
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private fun str(id: Int) = compose.activity.getString(id)
    private fun button(id: Int) = compose.onNode(hasText(str(id)) and hasClickAction())

    /**
     * A device card, scrolled into view. The device grid is lazy: on a short window a card below the
     * fold is not composed until the grid scrolls to it.
     */
    private fun deviceCard(id: Int): SemanticsNodeInteraction {
        val card = hasText(str(id)) and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(card)
        return compose.onNode(card)
    }
    private fun capture(name: String) {
        compose.waitForIdle()
        assertTrue(TestCaptures.screenshot(device, "midi/midi-$name.png"))
    }

    @Test fun modelsRemainVisibleAfterReconnectAndRecreation() {
        button(R.string.midi_status_reconnect).performClick()
        compose.waitUntil(5000) { compose.onAllNodes(hasText(str(R.string.midi_status_reconnect))).fetchSemanticsNodes().isNotEmpty() }
        deviceCard(R.string.midi_lp_s).assertIsDisplayed()
        compose.onNodeWithText("Not connecting?").assertDoesNotExist()
        compose.activityRule.scenario.recreate()
        button(R.string.midi_status_reconnect).assertIsDisplayed()
        deviceCard(R.string.midi_lp_s).assertIsDisplayed()
        button(android.R.string.ok).assertIsDisplayed()
    }

    @Test fun decodedPadUpdatesStatusAndReconnectPreservesTheVirtualPad() {
        val pad = LaunchpadS()
        val output = object : DriverRef.OnSendSignalListener {
            override fun onSend(cmd: Byte, sig: Byte, note: Byte, velocity: Byte) = Unit
            override fun onSendRaw(messages: List<ByteArray>, cableNumber: Int) = Unit
        }
        var transport: AutoCloseable? = null
        compose.runOnIdle {
            val activity = compose.activity
            MidiConnection.initConnection(Intent(), requireNotNull(activity.getSystemService(UsbManager::class.java)), activity)
            transport = MidiConnection.attachTransport("Virtual Mini", pad, output)
        }
        try {
            awaitStatus(R.string.midi_status_connected, "Virtual Mini")
            compose.runOnIdle { pad.getSignal(15, 0xf8, 0, 0) }
            awaitStatus(R.string.midi_status_connected, "Virtual Mini")
            compose.runOnIdle { pad.getSignal(9, 0x90, 0, 127) }
            awaitStatus(R.string.midi_status_input, "Virtual Mini")
            capture("input-en")
            compose.waitUntil(5000) { !MidiConnection.connectionStatus().padActive }
            awaitStatus(R.string.midi_status_input, "Virtual Mini")
            compose.runOnIdle { MidiConnection.reconnect(compose.activity) }
            assertSame(pad, MidiConnection.driver)
            awaitStatus(R.string.midi_status_input, "Virtual Mini")
            // Virtual transports keep their layout when the USB model list is used.
            deviceCard(R.string.midi_lp_pro_cfw).performClick()
            assertSame(pad, MidiConnection.driver)
            assertTrue(!MidiConnection.connectionStatus().manuallyChosen)
            compose.runOnIdle { transport!!.close() }
            transport = null
            awaitStatus(R.string.midi_status_disconnected)
            button(R.string.midi_status_reconnect).assertIsDisplayed()
            compose.runOnIdle { transport = MidiConnection.attachTransport("Virtual Mini", pad, output) }
            awaitStatus(R.string.midi_status_connected, "Virtual Mini")
        } finally { compose.runOnIdle { transport?.close() } }
    }

    private fun awaitStatus(id: Int, name: String? = null) {
        val spoken = if (name == null) str(id) else "${str(id)}, $name"
        compose.waitUntil(5000) {
            compose.onAllNodes(hasContentDescription(spoken)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun koreanUnknownModelPointsToTheListAndDetectedFirmwareHasNoExtraLine() {
        val output = object : DriverRef.OnSendSignalListener {
            override fun onSend(cmd: Byte, sig: Byte, note: Byte, velocity: Byte) = Unit
            override fun onSendRaw(messages: List<ByteArray>, cableNumber: Int) = Unit
        }
        var transport: AutoCloseable? = null
        try {
            compose.runOnIdle { transport = MidiConnection.attachTransport("USB Piano 42", MasterKeyboard(), output) }
            awaitStatus(R.string.midi_status_unknown, "USB Piano 42")
            button(R.string.midi_status_choose_model).performClick()
            compose.onNode(hasContentDescription(str(R.string.midi_lp_s)) and hasClickAction()).assertIsFocused()
            capture("unknown-device-ko")
            compose.runOnIdle {
                transport!!.close()
                transport = MidiConnection.attachTransport("Launchpad Open", LaunchpadPROCFW(), output)
            }
            awaitStatus(R.string.midi_status_connected, "Launchpad Open")
            compose.onNodeWithText("Custom firmware: Launchpad Open").assertDoesNotExist()
            button(R.string.midi_status_choose_model).assertDoesNotExist()
            capture("detected-firmware-ko")
        } finally { compose.runOnIdle { transport?.close() } }
    }

    @Test fun browserReturnKeepsModelsAndStatusVisible() {
        val page = "https://unipad.io/docs/guide?no_analytics=1#launchpad"
        val appPackage = compose.activity.packageName
        val browsers = device.executeShellCommand("cmd package query-activities --brief -a android.intent.action.VIEW -d $page")
            .lines().map { it.trim().substringBefore('/') }
            .filter { it.contains('.') && !it.contains(' ') }.distinct()
        assertTrue("The phone must have a browser", browsers.isNotEmpty())
        fun resumed(packages: List<String>) = device.executeShellCommand("dumpsys activity activities")
            .lineSequence().filter { it.contains("topResumedActivity=") || it.contains("mResumedActivity:") }
            .any { line -> packages.any { line.contains(" $it/") } }
        fun awaitResumed(packages: List<String>): Boolean {
            val end = System.nanoTime() + 20_000_000_000L
            while (System.nanoTime() < end) {
                if (resumed(packages)) return true
                Thread.sleep(100)
            }
            return false
        }
        try {
            browsers.forEach { device.executeShellCommand("am force-stop $it") }
            compose.onNodeWithContentDescription(str(R.string.midi_status_web_guide)).assertIsDisplayed()
            // A device click avoids waiting for Compose frames in the background activity.
            requireNotNull(device.findObject(By.desc(str(R.string.midi_status_web_guide)))).click()
            assertTrue("The guide did not open in a browser", awaitResumed(browsers))
            repeat(4) {
                if (!resumed(listOf(appPackage))) {
                    device.pressBack()
                    device.wait(Until.hasObject(By.pkg(appPackage)), 2000)
                }
            }
            assertTrue("Back did not return to UniPad", awaitResumed(listOf(appPackage)))
            compose.onNodeWithContentDescription(str(R.string.midi_status_web_guide)).assertIsDisplayed()
            deviceCard(R.string.midi_lp_s).assertIsDisplayed()
            capture("browser-return-en")
        } finally {
            browsers.forEach { device.executeShellCommand("am force-stop $it") }
        }
    }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.O)
    @Test fun webGuideOpensTheApprovedAddressAndFailedLaunchKeepsModelsVisible() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var attempted = false
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action == Intent.ACTION_VIEW && intent.dataString == "https://unipad.io/docs/guide?no_analytics=1#launchpad") {
                    attempted = true
                    throw ActivityNotFoundException("No browser for this test")
                }
                return null
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            compose.onNodeWithContentDescription(str(R.string.midi_status_web_guide)).performClick()
            assertTrue("The approved guide address was not opened", attempted)
            deviceCard(R.string.midi_lp_s).assertIsDisplayed()
            button(android.R.string.ok).assertIsDisplayed()
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.onNodeWithContentDescription(str(R.string.midi_status_web_guide)).assertIsDisplayed()
        } finally { instrumentation.removeMonitor(monitor) }
    }

    @Test fun koreanSmallWindowAndLargeTextKeepActionsReachable() {
        val originalScale = device.executeShellCommand("settings get system font_scale").trim()
        try {
            device.executeShellCommand("settings put system font_scale 2.0")
            compose.waitUntil(10000) { abs(compose.activity.resources.configuration.fontScale - cappedFontScale(2f)) < 0.01f }
            compose.activityRule.scenario.onActivity { activity ->
                val density = activity.resources.displayMetrics.density
                activity.window.setLayout((640 * density).toInt(), (360 * density).toInt())
            }
            button(R.string.midi_status_reconnect).assertIsDisplayed()
            compose.onNodeWithContentDescription(str(R.string.midi_status_web_guide)).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            deviceCard(R.string.midi_lp_s).assertIsDisplayed()
            button(android.R.string.ok).assertIsDisplayed()
            capture("small-large-selection-ko")
        } finally {
            device.executeShellCommand(if (originalScale == "null") "settings delete system font_scale" else "settings put system font_scale $originalScale")
            compose.activityRule.scenario.onActivity { it.window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
        }
    }

    @Test fun confirmationStaysVisibleWithoutHelp() {
        button(android.R.string.ok).assertIsDisplayed().assertHeightIsAtLeast(40.dp)
        compose.onNodeWithText("Connection and light help").assertDoesNotExist()
        compose.onNodeWithText("연결·불빛 도움말").assertDoesNotExist()
        capture("selection-buttons")
        val activity = compose.activity
        button(android.R.string.ok).performClick()
        compose.waitForIdle()
        assertTrue(activity.isFinishing)
    }

    @Test fun selectedModelSurvivesRecreationAndBackground() {
        val original = MidiConnection.driver
        try {
            deviceCard(R.string.midi_lp_mini_mk3).performClick()
            val chosen = MidiConnection.driver
            assertTrue(chosen is LaunchpadMiniMK3)
            compose.activityRule.scenario.recreate()
            assertSame(chosen, MidiConnection.driver)
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            assertSame(chosen, MidiConnection.driver)
            deviceCard(R.string.midi_lp_mini_mk3).performClick()
            assertSame("reselecting must keep the driver", chosen, MidiConnection.driver)
            capture("selection-restored")
        } finally { compose.runOnIdle { MidiConnection.driver = original } }
    }

    @Test fun koreanSettingsAreReadable() {
        for (label in listOf("두 장치 사용", "둘째 장치 좌우 반전", "좌우 바꾸기")) {
            repeat(6) {
                val node = device.findObject(By.text(label))
                if (node == null || node.visibleBounds.isEmpty) {
                    device.findObjects(By.scrollable(true)).minBy { it.visibleBounds.left }
                        .scroll(Direction.DOWN, 0.6f)
                }
            }
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        button(android.R.string.ok).assertIsDisplayed().assertHeightIsAtLeast(40.dp)
        capture("selection-korean-settings")
    }

    @Test fun unknownDeviceChosenByHandIsShownAsTheChoice() = checkUnknownDeviceChosenByHand("en")

    @Test fun koreanUnknownDeviceChosenByHandIsShownAsTheChoice() = checkUnknownDeviceChosenByHand("ko")

    /**
     * A virtual connection keeps its own layout, so
     * this draws the real screen with the statuses a USB connection reports at each step
     * (MidiConnectionLifecycleTest drives those through the USB path).
     */
    private fun checkUnknownDeviceChosenByHand(language: String) {
        val unknown = MidiConnectionStatus(7, "USB Piano 42", MidiConnectionStatus.Phase.WAITING, modelUnknown = true)
        val keyboard = 9
        val status = mutableStateOf(unknown)
        val selected = mutableIntStateOf(keyboard)
        fun host() = compose.runOnUiThread {
            compose.activity.setContent {
                UniPadTheme {
                    MidiSelectScreen(
                        status = status.value, virtualDeviceName = null, onAllow = {}, onBrowse = {}, selectedIndex = selected.intValue,
                        dualPadModeEnabled = false, reflectedModeEnabled = false, reflectedSwapSides = false,
                        connectedSessions = emptyList(), selectedSessionId = null, onSessionTargetSelect = {},
                        onDeviceSelect = { index ->
                            selected.intValue = index
                            status.value = status.value.copy(manuallyChosen = true, modelUnknown = index == keyboard)
                        },
                        onDualPadModeChange = {}, onReflectedModeChange = {}, onReflectedSwapSidesChange = {}, onClose = {},
                    )
                }
            }
        }
        fun assertKeyboardState() {
            compose.onNodeWithContentDescription("${str(R.string.midi_status_unknown)}, USB Piano 42").assertIsDisplayed()
        }
        host()
        assertKeyboardState()
        capture("unknown-$language")

        deviceCard(R.string.midi_lp_mini_mk3).performClick()
        fun assertChosenState() {
            compose.onNodeWithContentDescription("${str(R.string.midi_status_connected)}, USB Piano 42").assertIsDisplayed()
            button(R.string.midi_status_choose_model).assertDoesNotExist()
        }
        assertChosenState()
        capture("unknown-chosen-$language")

        // Opening the screen again reads the same connection.
        compose.activityRule.scenario.recreate()
        host()
        assertChosenState()
        capture("unknown-chosen-reopened-$language")

        // Picking the keyboard again returns to it for this connection.
        deviceCard(R.string.midi_master_keyboard).performClick()
        assertKeyboardState()

        // Plugging it in again starts from detection.
        compose.runOnIdle { status.value = unknown }
        assertKeyboardState()
        capture("unknown-replugged-$language")
    }
}
