package com.kimjisub.launchpad

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.activity.FBStoreActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.api.file.FileApi
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.network.FirebaseStoreCatalog
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.fb.StoreVO
import com.kimjisub.launchpad.unipack.UniPackFolder
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import org.koin.dsl.module
import retrofit2.Retrofit
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Random
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The real store screen downloading from a local server: leaving, unknown sizes, unpacking, and the
 * pack card after the download (play now, or try again and open a file) and when the list never comes.
 */
@RunWith(AndroidJUnit4::class)
class StoreDownloadProgressDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val id = "store-progress-${UUID.randomUUID()}"
    private val workspace = File(context.getExternalFilesDir(null), "UniPack").apply { mkdirs() }
    private val prefs = PreferenceManager(context)
    private val oldCount = prefs.prevStoreCount
    private val oldPath = prefs.downloadStoragePath
    private var server: PackServer? = null
    private var client: OkHttpClient? = null
    private var override: org.koin.core.module.Module? = null
    private var screen: ActivityScenario<FBStoreActivity>? = null
    private var catalogAttaches = 0
    private var catalogDetaches = 0

    @After
    fun restore() {
        server?.release?.countDown()
        finishPlayScreens()
        screen?.close()
        server?.close()
        client?.let { it.dispatcher.executorService.shutdown(); it.connectionPool.evictAll() }
        override?.let { unloadKoinModules(it) }
        loadKoinModules(module { factory<StoreCatalog> { FirebaseStoreCatalog() } })
        prefs.restore(PreferenceManager::prevStoreCount, oldCount)
        prefs.restore(PreferenceManager::downloadStoragePath, oldPath)
        workspace.listFiles().orEmpty().filter { it.name.startsWith(id) }.forEach { check(it.deleteRecursively()) }
    }

    /** The top arrow is handled like system Back: it closes the detail, then refuses to leave mid-download. */
    @Test fun topArrowWhileDownloadingKeepsTheStoreAndTheDownload() {
        openDetail(PackServer(packZip(files = 1), announceSize = true, holdAfter = HOLD_AFTER))
        startDownload()
        assertTrue("download never reached the server", server!!.held.await(10, TimeUnit.SECONDS))

        compose.onNodeWithTag("store_back").performClick()
        compose.waitUntil(5000) {
            compose.onAllNodesWithTag("store_detail").fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty()
        }
        assertEquals("the top arrow closed the store instead of the detail", Lifecycle.State.RESUMED, screen!!.state)
        compose.onNodeWithTag("store_back").performClick()
        val refusal = context.getString(R.string.canNotQuitWhileDownloading)
        val shown = device.wait(Until.hasObject(By.text(refusal)), 5000)
        capture("arrow-while-downloading")
        assertTrue("the top arrow left the store without saying a download is running", shown)
        assertEquals(Lifecycle.State.RESUMED, screen!!.state)

        server!!.release.countDown()
        await("the download was dropped after the top arrow") { File(workspace, id).isDirectory }
        assertEquals(TITLE, UniPackFolder(File(workspace, id)).load().title)
    }

    /** A server that sends no Content-Length shows the amount received and an open-ended bar, never "-1%". */
    @Test fun unknownSizeShowsTheReceivedAmountAndAnOpenEndedBar() {
        openDetail(PackServer(packZip(files = 1), announceSize = false, holdAfter = HOLD_AFTER))
        startDownload()
        assertTrue("download never reached the server", server!!.held.await(10, TimeUnit.SECONDS))

        var seen: Snapshot? = null
        val settled = runCatching {
            compose.waitUntil(5000) {
                seen = snapshot()
                seen?.size?.matches(Regex("""\d+\.\d\d MB""")) == true && seen?.bar == ProgressBarRangeInfo.Indeterminate &&
                    seen?.status == context.getString(R.string.store_download_progress_unknown)
            }
        }.isSuccess
        capture("unknown-size")
        assertTrue("unknown size showed ${seen?.status} / ${seen?.size} with bar ${seen?.bar}", settled)

        server!!.release.countDown()
        await("the download did not finish") { File(workspace, id).isDirectory }
    }

    /** Unpacking after a full download shows an open-ended bar instead of dropping back to 0%. */
    @Test fun unpackingShowsAnOpenEndedBarInsteadOfStartingOver() {
        openDetail(PackServer(packZip(files = UNPACK_FILES), announceSize = true, holdAfter = null))
        startDownload()

        val importing = context.getString(R.string.importing)
        var seen: Snapshot? = null
        compose.waitUntil(60000) {
            seen = snapshot()
            seen?.status == importing
        }
        capture("unpacking")
        assertEquals("bar while unpacking", ProgressBarRangeInfo.Indeterminate, seen?.bar)
        await("the download did not finish", 60000) { File(workspace, id).isDirectory }
    }

    /** A connection that breaks halfway is continued where it stopped, without showing a failure or less progress. */
    @Test fun interruptedDownloadContinuesAndInstalls() {
        val zip = packZip(files = 64)
        openDetail(PackServer(zip, announceSize = true, holdAfter = null, cutAfter = zip.size / 2))
        startDownload()

        val percents = mutableListOf<Int>()
        val percent = Regex(context.getString(R.string.store_download_progress, 999).split("999").joinToString("""(\d+)""") { Regex.escape(it) })
        await("the download did not continue after the interruption", 60000) {
            assertFalse("a continued download was shown as failed", detailHas(R.string.store_fail_title))
            percent.find(snapshot()?.status.orEmpty())?.let { percents += it.groupValues[1].toInt() }
            File(workspace, id).isDirectory
        }
        capture("continued")

        assertEquals(TITLE, UniPackFolder(File(workspace, id)).load().title)
        assertEquals(listOf(null, "bytes=${zip.size / 2}-"), server!!.ranges.toList())
        assertEquals("progress went back: $percents", percents.sorted(), percents)
    }

    /** A file replaced by a smaller one after the connection broke installs whole, without the rest of the old one. */
    @Test fun smallerFileAfterAnInterruptionInstalls() {
        val zip = packZip(files = 64)
        val small = packZip(files = 1)
        assertTrue(small.size < zip.size / 2)
        openDetail(PackServer(zip, announceSize = true, holdAfter = null, cutAfter = zip.size / 2, replacement = small))
        startDownload()

        await("the smaller file was not installed", 60000) {
            assertFalse("the smaller file was shown as failed", detailHas(R.string.store_fail_title))
            File(workspace, id).isDirectory
        }

        assertEquals(listOf("0.bin"), File(workspace, "$id/extra").list().orEmpty().toList())
        assertEquals(listOf(null, "bytes=${zip.size / 2}-"), server!!.ranges.toList())
    }


    /** A known size shows the percent on the bar and the amount with the reason to stay below it. */
    @Test fun knownSizeShowsThePercentOnTheBarAndTheAmountBelow() {
        openDetail(PackServer(packZip(files = 1), announceSize = true, holdAfter = HOLD_AFTER))
        startDownload()
        assertTrue("download never reached the server", server!!.held.await(10, TimeUnit.SECONDS))
        val percent = Regex(context.getString(R.string.store_download_progress, 999).split("999").joinToString("""\d+""") { Regex.escape(it) })
        var seen: Snapshot? = null
        val settled = runCatching {
            compose.waitUntil(5000) {
                seen = snapshot()
                seen?.status?.matches(percent) == true && seen?.size?.matches(Regex("""\d+\.\d\d / \d+\.\d\d MB""")) == true &&
                    seen?.bar is ProgressBarRangeInfo && seen?.bar != ProgressBarRangeInfo.Indeterminate
            }
        }.isSuccess
        detailText(R.string.store_download_stay, substring = true).assertIsDisplayed()
        capture("known-size")
        assertTrue("known size showed ${seen?.status} / ${seen?.size} with bar ${seen?.bar}", settled)
        server!!.release.countDown()
        await("the download did not finish") { File(workspace, id).isDirectory }
    }

    /** "Play now" opens the pack just downloaded and closes the Store, so Back from playing returns to the pack list. */
    @Test fun downloadedPackOpensFromPlayNow() {
        openDetail(PackServer(packZip(files = 1), announceSize = true, holdAfter = null))
        startDownload()
        compose.waitUntil(30000) { detailHas(R.string.importPlayNow) }
        detailText(R.string.store_done_label).assertIsDisplayed()
        detailText(R.string.store_done_list).assertIsDisplayed()
        capture("downloaded")
        detailText(R.string.importPlayNow).performClick()
        await("the play screen did not open") { playScreens().isNotEmpty() }
        val opened = playScreens().single().intent.getStringExtra("path")
        assertEquals(File(workspace, id).path, opened)
        await("the Store stayed open behind the play screen") { screen!!.state == Lifecycle.State.DESTROYED }
    }

    /** A failed download says so in the card and offers trying again and opening a pack file instead. */
    @Test fun failedDownloadOffersTryAgainAndOpenAFile() {
        openDetail(PackServer("not a pack".toByteArray(), announceSize = true, holdAfter = null), forResult = true)
        startDownload()
        compose.waitUntil(30000) { detailHas(R.string.store_fail_title) }
        detailText(R.string.store_fail_body).assertIsDisplayed()
        detailText(R.string.store_fail_retry).assertIsDisplayed()
        detailText(R.string.store_fail_file).assertIsDisplayed()
        capture("download-failed")
        detailText(R.string.store_fail_file).performClick()
        await("Open a file did not close the Store") { screen!!.state == Lifecycle.State.DESTROYED }
        assertEquals(FBStoreActivity.RESULT_OPEN_FILE, screen!!.result.resultCode)
    }

    /** "Try again" after a failure downloads the same pack again and can succeed. */
    @Test fun tryAgainAfterAFailureDownloadsAgain() {
        val good = packZip(files = 1)
        openDetail(PackServer(good, announceSize = true, holdAfter = null, firstBody = "not a pack".toByteArray()))
        startDownload()
        compose.waitUntil(30000) { detailHas(R.string.store_fail_retry) }
        detailText(R.string.store_fail_retry).performClick()
        compose.waitUntil(30000) { detailHas(R.string.importPlayNow) }
        assertEquals(TITLE, UniPackFolder(File(workspace, id)).load().title)
    }

    /** A list that never arrives ends in the failure view, whose "Try again" subscribes again. */
    @Test fun listThatNeverArrivesOffersTryAgainAndOpenAFile() {
        override = module {
            factory<StoreCatalog> {
                object : StoreCatalog {
                    override fun attach(listener: StoreCatalog.Listener) { catalogAttaches++ }
                    override fun detach() { catalogDetaches++ }
                }
            }
        }.also { loadKoinModules(it) }
        screen = ActivityScenario.launchActivityForResult(Intent(context, FBStoreActivity::class.java))
        compose.waitUntil(15000) {
            compose.onAllNodesWithTag("store_list_failure").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        for (text in listOf(R.string.store_listfail_title, R.string.store_listfail_body, R.string.store_listfail_retry, R.string.store_fail_file)) {
            compose.onNode(hasText(context.getString(text)) and hasAnyAncestor(hasTestTag("store_list_failure"))).assertIsDisplayed()
        }
        capture("list-failed")
        assertEquals(1, catalogAttaches)
        compose.onNode(hasText(context.getString(R.string.store_listfail_retry))).performClick()
        await("Try again did not request the list again") { catalogAttaches == 2 }
        assertEquals("retry dropped the pending list subscription", 0, catalogDetaches)
        compose.onNodeWithTag("store_list_loading").assertIsDisplayed()
        capture("list-retrying")
        compose.waitUntil(15000) {
            compose.onAllNodesWithTag("store_list_failure").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNode(hasText(context.getString(R.string.store_fail_file)) and hasAnyAncestor(hasTestTag("store_list_failure"))).performClick()
        await("Open a file did not close the Store") { screen!!.state == Lifecycle.State.DESTROYED }
        assertEquals(FBStoreActivity.RESULT_OPEN_FILE, screen!!.result.resultCode)
    }

    private fun detailText(id: Int, substring: Boolean = false) =
        compose.onNode(hasText(context.getString(id), substring = substring) and hasAnyAncestor(hasTestTag("store_detail")), useUnmergedTree = true)

    private fun detailHas(id: Int) = compose.onAllNodes(
        hasText(context.getString(id)) and hasAnyAncestor(hasTestTag("store_detail")), useUnmergedTree = true,
    ).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun playScreens(): List<PlayActivity> {
        var found = emptyList<PlayActivity>()
        instrumentation.runOnMainSync { found = playScreensOnMainThread() }
        return found
    }

    /** The lifecycle registry may only be read on the main thread. */
    private fun playScreensOnMainThread(): List<PlayActivity> =
        listOf(Stage.PRE_ON_CREATE, Stage.CREATED, Stage.STARTED, Stage.RESUMED).flatMap { stage ->
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage).filterIsInstance<PlayActivity>()
        }

    private fun finishPlayScreens() {
        instrumentation.runOnMainSync { playScreensOnMainThread().forEach { it.finish() } }
        instrumentation.waitForIdleSync()
    }

    private fun openDetail(packServer: PackServer, forResult: Boolean = false) {
        server = packServer
        val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build().also { client = it }
        val service = Retrofit.Builder().baseUrl(packServer.url).client(http).build().create(FileApi.FileService::class.java)
        // Inside a Koin definition `id` would name the Koin scope.
        val code = id
        override = module {
            single<FileApi.FileService> { service }
            factory<StoreCatalog> {
                object : StoreCatalog {
                    override fun attach(listener: StoreCatalog.Listener) {
                        listener.onAdded(StoreVO(code = code, title = TITLE, producerName = "Device test", URL = "${packServer.url}pack"), code)
                        listener.onCount(1)
                    }
                    override fun detach() {}
                }
            }
        }.also { loadKoinModules(it) }
        prefs.downloadStoragePath = workspace.path
        if (Build.VERSION.SDK_INT >= 33) {
            // The first download asks for notification permission; answering it is not what these tests check.
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        val intent = Intent(context, FBStoreActivity::class.java)
        screen = if (forResult) ActivityScenario.launchActivityForResult(intent) else ActivityScenario.launch(intent)
        compose.waitUntil(10000) {
            compose.onAllNodesWithTag("store_pack_$id").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithTag("store_pack_$id").assertIsDisplayed().performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithTag("store_detail").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
    }

    private fun startDownload() {
        compose.onNode(hasText(context.getString(R.string.download)) and hasAnyAncestor(hasTestTag("store_detail")))
            .assertIsDisplayed().performClick()
    }

    private data class Snapshot(val status: String?, val size: String?, val bar: ProgressBarRangeInfo?)

    /** Status text and bar of the open detail, read in one pass so they belong to the same frame. */
    private fun snapshot(): Snapshot? {
        val root = compose.onAllNodesWithTag("store_detail", useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull() ?: return null
        var result: Snapshot? = null
        compose.runOnUiThread {
            fun walk(node: SemanticsNode): Sequence<SemanticsNode> = sequenceOf(node) + node.children.asSequence().flatMap(::walk)
            val nodes = walk(root).toList()
            fun tagged(tag: String) = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }?.config
            result = Snapshot(
                status = tagged("store_download_status")?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text },
                size = tagged("store_download_note")?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }?.substringBefore(" · "),
                bar = tagged("store_download_progress")?.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
        }
        return result
    }

    private fun await(message: String, timeoutMs: Long = 15000, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(20)
        assertTrue(message, condition())
    }

    private fun capture(name: String) {
        val prefix = InstrumentationRegistry.getArguments().getString("capturePrefix", "fixed")
        assertTrue(TestCaptures.screenshot(device, "store-progress-captures/$prefix/$name.png"))
    }

    /** A valid pack whose extra random files make unpacking take long enough to be seen. */
    private fun packZip(files: Int): ByteArray = ByteArrayOutputStream().also { bytes ->
        val random = Random(1388)
        ZipOutputStream(bytes).use { zip ->
            fun entry(name: String, data: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
            entry("info", "title=$TITLE\nproducerName=Device test\nbuttonX=8\nbuttonY=8\nchain=1\n".toByteArray())
            entry("keySound", "1 1 1 a.wav\n".toByteArray())
            entry("sounds/a.wav", ByteArray(64 * 1024).also(random::nextBytes))
            repeat(files) { entry("extra/$it.bin", ByteArray(4096).also(random::nextBytes)) }
        }
    }.toByteArray()

    /**
     * Serves [body] once per request ([firstBody] instead to the first request, when given). With
     * [holdAfter], it sends that many bytes, waits long enough for the screen to show progress, sends
     * another chunk and then holds the rest until [release]. With [cutAfter], the connection of a
     * request for the whole file breaks after that many bytes; a request for the rest is then answered
     * with it, or with all of [replacement], a new version.
     */
    private class PackServer(
        private val body: ByteArray,
        private val announceSize: Boolean,
        private val holdAfter: Int?,
        private val firstBody: ByteArray? = null,
        private val cutAfter: Int? = null,
        private val replacement: ByteArray? = null,
    ) {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}/"
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        /** The Range header of each request, null for the whole file. */
        val ranges = CopyOnWriteArrayList<String?>()
        private val workers = Executors.newCachedThreadPool()
        private val requests = java.util.concurrent.atomic.AtomicInteger()

        init {
            workers.submit {
                while (!socket.isClosed) {
                    val connection = try { socket.accept() } catch (_: java.io.IOException) { break }
                    workers.submit {
                        connection.use { peer ->
                            peer.soTimeout = 10000
                            val reader = peer.getInputStream().bufferedReader()
                            reader.readLine()
                            val range = generateSequence { reader.readLine()?.ifEmpty { null } }.toList()
                                .firstOrNull { it.startsWith("Range: ") }?.removePrefix("Range: ")
                            ranges += range
                            val output = peer.getOutputStream()
                            if (range != null && replacement != null) {
                                output.write(("HTTP/1.1 200 OK\r\nContent-Length: ${replacement.size}\r\nAccept-Ranges: bytes\r\n" +
                                    "ETag: \"new\"\r\nConnection: close\r\n\r\n").toByteArray())
                                output.write(replacement)
                                output.flush()
                                return@use
                            }
                            if (cutAfter != null) {
                                val start = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                                val status = if (range == null) "200 OK" else
                                    "206 Partial Content\r\nContent-Range: bytes $start-${body.size - 1}/${body.size}"
                                output.write(("HTTP/1.1 $status\r\nContent-Length: ${body.size - start}\r\nAccept-Ranges: bytes\r\n" +
                                    "ETag: \"pack\"\r\nConnection: close\r\n\r\n").toByteArray())
                                output.write(body, start, if (range == null) cutAfter else body.size - start)
                                output.flush()
                                return@use
                            }
                            val payload = firstBody?.takeIf { requests.getAndIncrement() == 0 } ?: body
                            val length = if (announceSize) "Content-Length: ${payload.size}\r\n" else ""
                            output.write("HTTP/1.1 200 OK\r\n${length}Connection: close\r\n\r\n".toByteArray())
                            var sent = 0
                            if (holdAfter != null) {
                                output.write(payload, 0, holdAfter); output.flush()
                                SystemClock.sleep(200)
                                output.write(payload, holdAfter, holdAfter); output.flush()
                                sent = holdAfter * 2
                                held.countDown()
                                check(release.await(30, TimeUnit.SECONDS))
                            }
                            output.write(payload, sent, payload.size - sent)
                            output.flush()
                        }
                    }
                }
            }
        }

        fun close() {
            socket.close()
            workers.shutdownNow()
            workers.awaitTermination(15, TimeUnit.SECONDS)
        }
    }

    private companion object {
        const val TITLE = "Progress fixture"
        const val HOLD_AFTER = 8 * 1024
        const val UNPACK_FILES = 3000
    }
}
