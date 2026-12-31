package com.kimjisub.launchpad

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.MutableState
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.activity.ComputerPadActivity
import com.kimjisub.launchpad.activity.ComputerPadController
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.TransferActivity
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.midi.MidiTransportGate
import com.kimjisub.launchpad.midi.PeripheralDevice
import com.kimjisub.launchpad.midi.PeripheralMidiAccess
import com.kimjisub.launchpad.midi.UsbPeripheralConnection
import com.kimjisub.launchpad.tool.ImportFailure
import com.kimjisub.launchpad.ui.compose.ImportResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import androidx.lifecycle.MutableLiveData
import com.kimjisub.launchpad.adapter.UniPackItem
import com.kimjisub.launchpad.unipack.UniPack
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Real activities and real configuration changes; the document and USB endpoints are controlled. */
@RunWith(AndroidJUnit4::class)
class FontScaleWorkStateTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val uri = Uri.parse("content://com.kimjisub.launchpad.dev.test.fontimport/pack")
    private lateinit var originalScale: String
    private val cleanup = mutableListOf<File>()

    @Before fun before() {
        ActivityReadiness.wakeForTest(device)
        originalScale = device.executeShellCommand("settings get system font_scale").trim()
        scale(1f)
    }
    @After fun after() {
        context.contentResolver.call(uri, "release", null, null)
        device.executeShellCommand(if (originalScale == "null") "settings delete system font_scale"
            else "settings put system font_scale $originalScale")
        cleanup.forEach { it.deleteRecursively() }
    }

    @Test fun slowDocumentNameDoesNotCancelImportOnReturn() = importAcrossCap("name", "success")
    @Test fun successKeepsPlayActionUntilDismissed() = importAcrossCap("input", "success")
    @Test fun warningRemainsUntilDismissed() = importAcrossCap("input", "warning")
    @Test fun importErrorRemainsUntilDismissed() = importAcrossCap("input", "error")

    private fun importAcrossCap(hold: String, outcome: String) {
        val title = "Font cap $outcome"
        val files = linkedMapOf(
            "info" to "title=$title\nproducerName=Device Test\nbuttonX=8\nbuttonY=8\nchain=1\n".toByteArray(),
            "keySound" to "1 1 1 silence.wav\n".toByteArray(),
            "sounds/silence.wav" to TestUniPack.silentWav(),
        )
        if (outcome == "warning") files["info"] = files.getValue("info").toString(Charsets.UTF_8)
            .replace("producerName=Device Test\n", "").toByteArray()
        val archive = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip -> files.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            } }
        }.toByteArray()
        context.contentResolver.call(uri, "prepare", hold, Bundle().apply {
            putByteArray("archive", if (outcome == "error") "invalid zip".toByteArray() else archive)
        })
        val workspace = WorkspaceManager(context).downloadWorkspace.file
        val existing = workspace.listFiles().orEmpty().toSet()
        var activityWork: Job? = null
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val original = screen(scenario)
                scenario.onActivity {
                    activityWork = it.lifecycleScope.coroutineContext[Job]
                    MainActivity::class.java.getDeclaredMethod("importUniPack", Uri::class.java).apply { isAccessible = true }.invoke(it, uri)
                }
                await("Provider never reached $hold") { context.contentResolver.call(uri, "status", null, null)!!.getBoolean("waiting") }
                capture("import_${hold}_${outcome}_before")
                // A picker can return after Settings changed the size, before the IO name lookup ends.
                scale(2f)
                SystemClock.sleep(1000)
                capture("import_${hold}_${outcome}_held")
                assertSame("Import screen was recreated during $hold lookup", original, screen(scenario))
                context.contentResolver.call(uri, "release", null, null)
                await("Import never reported $outcome") { onMain { state<ImportResult?>(original, "importResult").value != null } }
                val result = onMain { state<ImportResult?>(original, "importResult").value }
                when (outcome) {
                    "success" -> {
                        assertTrue("Expected success, got $result", result is ImportResult.Success)
                        val success = result as ImportResult.Success
                        assertEquals(title, success.unipack.title)
                        assertTrue(File(success.folder, "sounds/silence.wav").isFile)
                        awaitText(context.getString(R.string.importPlayNow), "import_${hold}_${outcome}")
                    }
                    "warning" -> {
                        assertTrue("Expected warning, got $result", result is ImportResult.Warning)
                        assertFalse("Parser diagnostics must not enter the import screen", (result as ImportResult.Warning).message.contains("info :"))
                        awaitText(context.getString(R.string.warning), "import_${hold}_${outcome}")
                    }
                    "error" -> {
                        assertTrue("Expected error, got $result", result is ImportResult.Error)
                        assertEquals(ImportFailure.NOT_ZIP, (result as ImportResult.Error).failure)
                        awaitText(context.getString(R.string.importFailed), "import_${hold}_${outcome}")
                        awaitText(context.getString(R.string.import_not_zip), "import_${hold}_${outcome}")
                    }
                }
                SystemClock.sleep(1000)
                assertSame("Result was replaced by font scale recreation", original, screen(scenario))
                assertEquals(result, onMain { state<ImportResult?>(original, "importResult").value })
                capture("import_${hold}_${outcome}_result")
                val close = if (outcome == "error") R.string.close else android.R.string.ok
                compose.onNodeWithText(context.getString(close)).performClick()
                await("Cap did not apply after closing result") { screen(scenario) !== original }
                val recreated = screen(scenario)
                assertEquals(1.3f, onMain { recreated.resources.configuration.fontScale }, 0.01f)
            }
        } finally {
            context.contentResolver.call(uri, "release", null, null)
            // Closing the screen cancels its scope, but a provider call or synchronous file copy
            // can still finish on IO. Drain it before inspecting folders or starting another case.
            runBlocking { withTimeout(30_000L) { activityWork?.join() } }
            cleanup += workspace.listFiles().orEmpty().filter { it !in existing && it.name.startsWith("font-scale-import") }
        }
    }

    @Test fun deleteFailureRemainsUntilDismissed() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pack = object : UniPack() {
            override val id = "font-delete-failure"
            override fun lastModified() = 0L
            override fun loadInfo() = this
            override fun loadDetail() = this
            override fun checkFile() = Unit
            override fun getPathString() = File(context.cacheDir, id).path
            override fun getByteSize() = 0L
            override fun delete(): Boolean {
                started.countDown()
                check(release.await(30, TimeUnit.SECONDS)) { "Deletion fixture was not released" }
                return false
            }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val original = screen(scenario)
                onMain { state<UniPackItem?>(original, "deleteTargetItem").value = UniPackItem(pack, MutableLiveData()) }
                compose.onNodeWithText(context.getString(R.string.delete)).performClick()
                assertTrue("Deletion did not start", started.await(5, TimeUnit.SECONDS))
                scale(2f)
                assertSame("Running delete was recreated", original, screen(scenario))
                release.countDown()
                awaitText(context.getString(R.string.deleteFailed), "delete_failure")
                SystemClock.sleep(1000)
                capture("delete_failure_result")
                assertSame("Delete failure was replaced", original, screen(scenario))
                compose.onNodeWithText(context.getString(R.string.update_close)).performClick()
                await("Cap did not apply after closing delete failure") { screen(scenario) !== original }
            }
        } finally { release.countDown() }
    }

    @Test fun disconnectAppliesPendingCap() = computerLinkEnds(false)
    @Test fun failedConnectionAppliesPendingCap() = computerLinkEnds(true)

    private fun computerLinkEnds(fail: Boolean) {
        val endpoint = PeripheralDevice(19, "Test computer", listOf(PeripheralDevice.Port(0, "Presses")), emptyList())
        val complete = AtomicReference<((PeripheralMidiAccess.Device?) -> Unit)?>(null)
        val access = object : PeripheralMidiAccess {
            override fun devices() = listOf(endpoint)
            override fun watch(changed: () -> Unit, removed: (Int) -> Unit) = AutoCloseable { }
            override fun open(id: Int, completed: (PeripheralMidiAccess.Device?) -> Unit) { complete.set(completed) }
        }
        val oldFactory = ComputerPadActivity.connectionFactory
        val oldSupported = ComputerPadActivity.midiSupported
        val connections = mutableListOf<UsbPeripheralConnection>()
        ComputerPadActivity.connectionFactory = {
            UsbPeripheralConnection(access, MidiTransportGate()).also { connections += it }
        }
        ComputerPadActivity.midiSupported = { true }
        try {
            ActivityScenario.launch(ComputerPadActivity::class.java).use { scenario ->
                val original = screen(scenario)
                val connection = onMain { field(original, "connection") as UsbPeripheralConnection }
                val controller = onMain { field(original, "controller") as ComputerPadController }
                onMain { controller.receiveLights = false; controller.connect(listOf(endpoint)) { it.name } }
                await("Connection did not start") { complete.get() != null }
                if (!fail) {
                    complete.get()!!.invoke(object : PeripheralMidiAccess.Device {
                        override fun input(number: Int) = object : PeripheralMidiAccess.Sender {
                            override fun send(bytes: ByteArray) = Unit
                            override fun close() = Unit
                        }
                        override fun output(number: Int, receive: (ByteArray, Int, Int) -> Unit): AutoCloseable? = null
                        override fun close() = Unit
                    })
                    await("Connection did not open") { connection.state.value is UsbPeripheralConnection.State.Open }
                }
                capture("computer_${fail}_before")
                scale(2f)
                SystemClock.sleep(1000)
                assertSame("Active connection/attempt was recreated", original, screen(scenario))
                if (fail) complete.get()!!.invoke(null) else onMain { controller.disconnect() }
                await("Link did not end") { connection.state.value is UsbPeripheralConnection.State.Idle || connection.state.value is UsbPeripheralConnection.State.Failed }
                await("Ended link still blocks pending cap") { screen(scenario) !== original }
                capture("computer_${fail}_after")
                val recreated = screen(scenario)
                assertEquals(1.3f, onMain { recreated.resources.configuration.fontScale }, 0.01f)
            }
        } finally {
            ComputerPadActivity.connectionFactory = oldFactory
            ComputerPadActivity.midiSupported = oldSupported
            connections.forEach { it.close() }
        }
    }

    @Test fun transferPreparationKeepsChoicesAndMovesOnlySelectedPack() {
        val root = File(context.cacheDir, "font-transfer-source").apply { mkdirs() }
        val destination = File(context.filesDir, "UniPack")
        val marker = File(destination, "font-cap-marker").apply { mkdirs() }
        cleanup += listOf(root, marker)
        val names = listOf("font_cap_selected", "font_cap_excluded")
        names.forEach { name -> File(root, name).apply { mkdirs(); File(this, "info").writeText("title=$name") } }
        cleanup += names.map { File(destination, it) }
        val intent = Intent(context, TransferActivity::class.java)
            .putExtra(TransferActivity.EXTRA_SOURCE_TYPE, "workspace")
            .putExtra(TransferActivity.EXTRA_SOURCE_PATH, root.path)
        ActivityScenario.launch<TransferActivity>(intent).use { scenario ->
            val original = screen(scenario)
            awaitPack(names[1])
            compose.onNodeWithText(names[1]).performScrollTo().performClick()
            compose.onNodeWithText(context.getString(R.string.workspace_internal_storage)).performScrollTo().performClick()
            compose.onNodeWithText(context.getString(R.string.transfer_mode_move)).performScrollTo().performClick()
            val choices = onMain { transferState(original) }
            capture("transfer_preparation_before")
            for (size in listOf(2f, 1f, 2f)) {
                awayAndBack(scenario, size)
                SystemClock.sleep(1000)
                assertSame("Transfer preparation recreated at $size", original, screen(scenario))
                assertEquals("Transfer choices reset at $size", choices, onMain { transferState(original) })
            }
            capture("transfer_preparation_after")
            compose.onNodeWithText(context.getString(R.string.transfer_start)).performClick()
            awaitText(context.getString(R.string.transfer_done), "transfer_selected_move")
            assertTrue(File(destination, "${names[0]}/info").isFile)
            assertFalse("Move copied instead of moving", File(root, names[0]).exists())
            assertTrue("Unselected pack moved", File(root, "${names[1]}/info").isFile)
            assertFalse(File(destination, names[1]).exists())
            capture("transfer_selected_move_result")
        }
    }

    @Test fun transferPreparationKeepsZipFormatAndMoveOption() {
        val root = File(context.cacheDir, "font-transfer-format-source").apply { mkdirs() }
        cleanup += root
        val names = listOf("font_format_selected", "font_format_excluded")
        names.forEach { name -> File(root, name).apply { mkdirs(); File(this, "info").writeText("title=$name") } }
        // The backup destination can be prepared before folder permission is granted; no external
        // folder is created or changed by this check.
        val intent = Intent(context, TransferActivity::class.java)
            .putExtra(TransferActivity.EXTRA_SOURCE_TYPE, "workspace")
            .putExtra(TransferActivity.EXTRA_SOURCE_PATH, root.path)
            .putExtra(TransferActivity.EXTRA_TARGET_TYPE, "backup")
        ActivityScenario.launch<TransferActivity>(intent).use { scenario ->
            val original = screen(scenario)
            awaitPack(names[1])
            compose.onNodeWithText(names[1]).performScrollTo().performClick()
            compose.onNodeWithText(context.getString(R.string.transfer_mode_move)).performScrollTo().performClick()
            compose.onNodeWithText(context.getString(R.string.transfer_format_zip)).performScrollTo().performClick()
            val choices = onMain { transferState(original) }
            assertEquals("ZIP", field(choices, "format").toString())
            assertEquals("MOVE", field(choices, "mode").toString())
            assertEquals("backup", field(choices, "selectedTargetId"))
            capture("transfer_zip_before")
            for (size in listOf(2f, 1f, 2f)) {
                awayAndBack(scenario, size)
                SystemClock.sleep(1000)
                assertSame("ZIP preparation recreated at $size", original, screen(scenario))
                assertEquals(choices, onMain { transferState(original) })
            }
            capture("transfer_zip_after")
        }
    }

    /**
     * Waits in the screen's own semantics tree, dialogs included. When the text never appears the
     * screen is saved first, so a failure shows what was in front instead.
     */
    private fun awaitText(text: String, captureName: String) {
        try {
            compose.waitUntil(timeoutMillis = WAIT) {
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: ComposeTimeoutException) {
            TestCaptures.screenshot(device, "font-work-state/${captureName}_missing.png")
            throw AssertionError("\"$text\" did not appear within $WAIT ms", e)
        }
    }

    private fun awaitPack(name: String) {
        compose.waitUntil(timeoutMillis = WAIT) {
            compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun scale(value: Float) {
        device.executeShellCommand("settings put system font_scale $value")
        await("System font scale did not reach app") { kotlin.math.abs(context.resources.configuration.fontScale - value) < 0.001f }
        instrumentation.waitForIdleSync()
    }
    /**
     * Leaves through Home, changes the setting and brings the same screen back, as a user returning
     * from Settings does. ActivityScenario's own CREATED step covers the screen with the test APK's
     * empty activity, which the font change relaunches; the scenario's request to close it can then
     * be lost and the screen stays stopped.
     */
    private fun <T : Activity> awayAndBack(scenario: ActivityScenario<T>, size: Float) {
        val activity = screen(scenario)
        device.pressHome()
        await("Screen did not stop") { stage(activity) == Stage.STOPPED }
        scale(size)
        context.startActivity(
            Intent(context, activity.javaClass)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        )
        await("Screen did not come back") { stage(screen(scenario)) == Stage.RESUMED }
    }
    private fun stage(activity: Activity): Stage =
        onMain { ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(activity) }
    private fun <T : Activity> screen(scenario: ActivityScenario<T>): T {
        var activity: T? = null
        scenario.onActivity { activity = it }
        return requireNotNull(activity)
    }
    /** The transfer screen's step and choices, held by its session. */
    private fun transferState(activity: Any): Any = state<Any>(field(activity, "session")!!, "state").value
    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    @Suppress("UNCHECKED_CAST")
    private fun <T> state(target: Any, name: String) = field(target, "$name\$delegate") as MutableState<T>
    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }
    private fun await(message: String, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + WAIT
        while (!check() && SystemClock.uptimeMillis() < end) SystemClock.sleep(50)
        assertTrue(message, check())
    }
    private fun capture(name: String) {
        compose.waitForIdle()
        assertTrue("Screenshot was not saved", TestCaptures.screenshot(device, "font-work-state/$name.png"))
    }
    private companion object { const val WAIT = 15_000L }
}
