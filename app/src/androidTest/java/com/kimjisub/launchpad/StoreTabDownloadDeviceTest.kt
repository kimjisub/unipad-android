package com.kimjisub.launchpad

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.api.file.FileApi
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.network.FirebaseStoreCatalog
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.fb.StoreVO
import com.kimjisub.launchpad.unipack.UniPackFolder
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The store tab of the real main screen downloading from a local server while the library tab is
 * open: the download goes on, the rail shows it, and a failure seen from another tab is marked on
 * the store tab until the store is opened again. Its ring follows the bytes as they arrive. Only the catalogue and the file server are local.
 */
@RunWith(AndroidJUnit4::class)
class StoreTabDownloadDeviceTest : BaseUITest() {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val id = "store-tab-${UUID.randomUUID()}"
    private val workspace by lazy { File(context.getExternalFilesDir(null), "UniPack").apply { mkdirs() } }
    private val prefs by lazy { PreferenceManager(context) }
    private var oldCount = 0L
    private var oldPath: String? = null
    private var server: PackServer? = null
    private var client: OkHttpClient? = null
    private var override: org.koin.core.module.Module? = null
    private var main: ActivityScenario<MainActivity>? = null

    @After
    fun restore() {
        server?.release?.countDown()
        main?.close()
        server?.close()
        client?.let { it.dispatcher.executorService.shutdown(); it.connectionPool.evictAll() }
        override?.let {
            unloadKoinModules(it)
            loadKoinModules(module { factory<StoreCatalog> { FirebaseStoreCatalog() } })
            prefs.restore(PreferenceManager::prevStoreCount, oldCount)
            prefs.restore(PreferenceManager::downloadStoragePath, oldPath)
        }
        workspace.listFiles().orEmpty().filter { it.name.startsWith(id) }.forEach { it.deleteRecursively() }
    }

    /** The real picker callback imports a saved pack without leaving or reopening the store tab. */
    @Test fun fileImportMarksTheOpenStoreEntry() = importIntoOpenStore(warning = false)

    @Test fun warningImportMarksTheOpenStoreEntry() = importIntoOpenStore(warning = true)

    private fun importIntoOpenStore(warning: Boolean) {
        val uri = Uri.parse("content://com.kimjisub.launchpad.dev.test.fontimport/pack")
        // This provider's display name determines the imported folder and therefore its store code.
        val code = "font-scale-import"
        val outcome = if (warning) "warning" else "success"
        val folder = File(workspace, code)
        assertTrue("fixture folder already exists", !folder.exists())
        val files = linkedMapOf(
            "info" to ("title=$TITLE\n" + (if (warning) "" else "producerName=Device test\n") +
                "buttonX=8\nbuttonY=8\nchain=1\n").toByteArray(),
            "keySound" to "1 1 1 silence.wav\n".toByteArray(),
            "sounds/silence.wav" to TestUniPack.silentWav(),
        )
        val bytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip -> files.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry()
            } }
        }.toByteArray()
        context.contentResolver.call(uri, "prepare", "input", Bundle().apply { putByteArray("archive", bytes) })
        try {
            openStoreWith(PackServer(packZip(), failAfterRelease = false), code)
            val boundsBefore = compose.onNodeWithTag("store_pack_$code").fetchSemanticsNode().boundsInWindow
            println("file import $outcome: row before=$boundsBefore")
            capture("file-import-$outcome-before")
            main!!.onActivity { activity ->
                MainActivity::class.java.getDeclaredMethod("importUniPack", Uri::class.java)
                    .apply { isAccessible = true }.invoke(activity, uri)
            }
            await("import did not open the document", 10000) {
                context.contentResolver.call(uri, "status", null, null)!!.getBoolean("waiting")
            }
            context.contentResolver.call(uri, "release", null, null)
            compose.waitUntil(15000) { exists(hasText(str(if (warning) R.string.warning else R.string.importPlayNow))) }
            assertEquals(TITLE, UniPackFolder(folder).load().title)
            compose.onNodeWithText(str(android.R.string.ok)).performClick()
            compose.waitForIdle()
            val boundsAfter = compose.onNodeWithTag("store_pack_$code").fetchSemanticsNode().boundsInWindow
            println("file import $outcome: row after=$boundsAfter")
            assertEquals("import moved the store row", boundsBefore, boundsAfter)
            capture("file-import-$outcome-after")
            assertTrue("import changed the selected tab", exists(hasTestTag("main_tab_store") and isSelected()))
            compose.waitUntil(5000) { rowSays(str(R.string.downloaded), code) }
            capture("file-import-$outcome-downloaded")
        } finally {
            context.contentResolver.call(uri, "release", null, null)
            main?.close()
            main = null
            folder.deleteRecursively()
        }
    }

    /** Leaving the store tab mid-download keeps it going; the rail shows it and the library gets the pack. */
    @Test fun downloadGoesOnWhileTheLibraryTabIsOpen() {
        openStoreWith(PackServer(packZip(), failAfterRelease = false))
        startDownload()
        assertTrue("download never reached the server", server!!.held.await(10, TimeUnit.SECONDS))
        capture("store-downloading")

        openTab("library")
        compose.waitUntil(5000) { storeTabHasProgress() }
        capture("library-while-downloading")
        println("store tab progress while held: ${storeTabProgress()}")

        server!!.release.countDown()
        await("the download stopped when the library tab opened", 30000) { File(workspace, id).isDirectory }
        assertEquals(TITLE, UniPackFolder(File(workspace, id)).load().title)
        compose.waitUntil(10000) { exists(hasTestTag("main_pack_$id")) }
        compose.waitUntil(5000) { !storeTabHasProgress() }
        capture("library-after-download")

        openTab("store")
        val downloaded = str(R.string.downloaded)
        compose.waitUntil(5000) { rowSays(downloaded) }
        capture("store-after-download")
    }

    /** The ring on the store tab follows the bytes as they arrive while the library tab is open. */
    @Test fun storeTabRingRisesWhileTheLibraryTabIsOpen() {
        openStoreWith(PackServer(packZip(), failAfterRelease = false, trickle = true))
        startDownload()
        assertTrue("download never reached the server", server!!.held.await(10, TimeUnit.SECONDS))
        openTab("library")

        val seen = mutableListOf<Float>()
        server!!.release.countDown()
        val until = SystemClock.elapsedRealtime() + 30000
        while (!File(workspace, id).isDirectory && SystemClock.elapsedRealtime() < until) {
            storeTabProgress()?.let { if (seen.lastOrNull() != it) seen += it }
            if (seen.size == 3) capture("library-ring-rising")
            SystemClock.sleep(50)
        }
        println("store tab ring values: $seen")
        assertTrue("the download did not finish", File(workspace, id).isDirectory)
        assertTrue("the ring never moved while bytes arrived: $seen", seen.count { it > 0f && it < 1f } >= 2)
        assertEquals("the ring went backwards: $seen", seen, seen.sorted())
    }

    /**
     * A pack downloaded from the store and then deleted from the library is offered for download
     * again when the store tab opens, and downloads again, rather than staying "Downloaded".
     */
    @Test fun packDeletedFromTheLibraryCanBeDownloadedAgain() {
        openStoreWith(PackServer(packZip(), failAfterRelease = false))
        startDownload()
        assertTrue("download never reached the server", server!!.held.await(10, TimeUnit.SECONDS))
        server!!.release.countDown()
        await("the download did not finish", 30000) { File(workspace, id).isDirectory }
        val downloaded = str(R.string.downloaded)
        compose.waitUntil(10000) { rowSays(downloaded) }

        openTab("library")
        compose.waitUntil(10000) { exists(hasTestTag("main_pack_$id")) }
        // The library's delete removes the pack's folder; the store reads the library afresh.
        assertTrue("the pack folder could not be removed", File(workspace, id).deleteRecursively())

        openTab("store")
        compose.waitUntil(10000) { !rowSays(downloaded) }
        compose.waitUntil(5000) {
            exists(hasContentDescription(str(R.string.download)) and hasAnyAncestor(hasTestTag("store_detail")))
        }
        capture("store-after-library-delete")
        startDownload()
        await("the deleted pack could not be downloaded again", 30000) { File(workspace, id).isDirectory }
        compose.waitUntil(10000) { rowSays(downloaded) }
    }

    /**
     * Back from the library while the store downloads stays on the library and says why, as the
     * store's own screen did: leaving would end the screen whose scope runs the download.
     */
    @Test fun backFromTheLibraryWhileDownloadingKeepsTheDownload() {
        openStoreWith(PackServer(packZip(), failAfterRelease = false))
        startDownload()
        assertTrue("download never reached the server", server!!.held.await(10, TimeUnit.SECONDS))
        openTab("library")
        compose.waitUntil(5000) { storeTabHasProgress() }

        device.pressBack()
        val refusal = str(R.string.canNotQuitWhileDownloading)
        val said = device.wait(Until.hasObject(By.text(refusal)), 5000)
        capture("back-while-downloading")
        assertEquals("Back left the main screen mid-download", Lifecycle.State.RESUMED, main!!.state)
        assertTrue("Back did not say a download is running", said)
        assertTrue("the library tab was left", exists(hasTestTag("main_tab_library") and isSelected()))

        server!!.release.countDown()
        await("the download was dropped after Back", 30000) { File(workspace, id).isDirectory }
        // With the download done, Back from the library leaves as before.
        compose.waitUntil(10000) { !storeTabHasProgress() }
        device.pressBack()
        await("Back did not leave the main screen once the download was done", 10000) {
            main!!.state == Lifecycle.State.DESTROYED
        }
    }

    /** A download that fails while the library is shown marks the store tab, heard as "Failed", until the store opens. */
    @Test fun failureSeenFromTheLibraryMarksTheStoreTab() {
        openStoreWith(PackServer(packZip(), failAfterRelease = true))
        startDownload()
        assertTrue("download never reached the server", server!!.held.await(10, TimeUnit.SECONDS))

        openTab("library")
        server!!.release.countDown()
        val failed = str(R.string.failed)
        val markedFailed = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, failed)
        compose.waitUntil(30000) { exists(hasTestTag("main_tab_store") and markedFailed) }
        capture("library-after-failure")
        assertTrue("the failed pack was installed", !File(workspace, id).exists())

        openTab("store")
        compose.waitUntil(5000) { rowSays(failed) }
        compose.waitUntil(5000) { !exists(hasTestTag("main_tab_store") and markedFailed) }
        capture("store-after-failure")
    }

    private fun openStoreWith(packServer: PackServer, packCode: String = id) {
        server = packServer
        val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build().also { client = it }
        val service = Retrofit.Builder().baseUrl(packServer.url).client(http).build().create(FileApi.FileService::class.java)
        // Inside a Koin definition `id` would name the Koin scope.
        val code = packCode
        oldCount = prefs.prevStoreCount
        oldPath = prefs.downloadStoragePath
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
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        main = ActivityScenario.launch(Intent(context, MainActivity::class.java))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) handlePermissionDialogs()
        ActivityReadiness.awaitMainLibraryRead(MAIN_WAIT)
        compose.waitUntil(MAIN_WAIT) { exists(hasTestTag("main_tab_store")) }

        openTab("store")
        compose.waitUntil(10000) { exists(hasTestTag("store_pack_$code")) }
        compose.onNodeWithTag("store_pack_$code").performClick()
        compose.waitUntil(10000) { exists(hasTestTag("store_detail")) }
    }

    /** Presses the rail's tab [name] and waits until it is the chosen one. */
    private fun openTab(name: String) {
        compose.onNodeWithTag("main_tab_$name").performClick()
        compose.waitUntil(10000) { exists(hasTestTag("main_tab_$name") and isSelected()) }
    }

    private fun startDownload() {
        compose.onNode(hasContentDescription(str(R.string.download)) and hasAnyAncestor(hasTestTag("store_detail")))
            .performClick()
    }

    private fun exists(matcher: SemanticsMatcher): Boolean =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    /** The progress ring drawn around the store tab's icon. */
    private fun storeTabHasProgress(): Boolean =
        exists(hasAnyAncestor(hasTestTag("main_tab_store")) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))

    private fun await(message: String, timeoutMs: Long, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(50)
        assertTrue(message, condition())
    }

    private fun capture(name: String) {
        // The test clock draws the new frame only when the test waits for Compose.
        compose.waitForIdle()
        takeScreenshot("store_tab_$name")
    }

    /**
     * The row of the store pack [code] shows [text] on its second line. The text belongs to a child
     * of the tagged row, so this reads the merged tree, unlike [exists].
     */
    private fun rowSays(text: String, code: String = id): Boolean =
        compose.onAllNodes(hasTestTag("store_pack_$code") and hasText(text, substring = true))
            .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    /** The store tab ring's share, or null without a ring or while it spins (the pack is being unpacked). */
    private fun storeTabProgress(): Float? =
        compose.onAllNodes(hasAnyAncestor(hasTestTag("main_tab_store")) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
            ?.config?.get(SemanticsProperties.ProgressBarRangeInfo)
            ?.takeIf { it != ProgressBarRangeInfo.Indeterminate }?.current

    private fun packZip(): ByteArray = ByteArrayOutputStream().also { bytes ->
        val random = Random(1388)
        ZipOutputStream(bytes).use { zip ->
            fun entry(name: String, data: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
            entry("info", "title=$TITLE\nproducerName=Device test\nbuttonX=8\nbuttonY=8\nchain=1\n".toByteArray())
            entry("keySound", "1 1 1 a.wav\n".toByteArray())
            entry("sounds/a.wav", ByteArray(256 * 1024).also(random::nextBytes))
        }
    }.toByteArray()

    /**
     * Serves [body]: it sends a part, holds the rest until [release], then sends the rest, or with
     * [failAfterRelease] breaks the connection and refuses every later request, so the download fails.
     */
    private class PackServer(
        private val body: ByteArray,
        private val failAfterRelease: Boolean,
        private val trickle: Boolean = false,
    ) {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}/"
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        private val workers = Executors.newCachedThreadPool()

        init {
            workers.submit {
                while (!socket.isClosed) {
                    val connection = try { socket.accept() } catch (_: java.io.IOException) { break }
                    workers.submit {
                        connection.use { peer ->
                            peer.soTimeout = 10000
                            val reader = peer.getInputStream().bufferedReader()
                            reader.readLine()
                            generateSequence { reader.readLine()?.ifEmpty { null } }.toList()
                            val output = peer.getOutputStream()
                            if (held.count == 0L) {
                                // A later request (a continuation after the break) is refused when failing.
                                if (failAfterRelease) {
                                    output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                                    output.flush()
                                    return@use
                                }
                            }
                            output.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            val part = body.size / 4
                            output.write(body, 0, part); output.flush()
                            held.countDown()
                            check(release.await(60, TimeUnit.SECONDS))
                            if (failAfterRelease) return@use
                            if (trickle) {
                                // Eight pieces far enough apart for each to be reported on its own.
                                val piece = (body.size - part + 7) / 8
                                var at = part
                                while (at < body.size) {
                                    val length = minOf(piece, body.size - at)
                                    output.write(body, at, length); output.flush()
                                    at += length
                                    Thread.sleep(TRICKLE_PAUSE_MS)
                                }
                            } else {
                                output.write(body, part, body.size - part)
                                output.flush()
                            }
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
        const val TITLE = "Store tab fixture"
        const val MAIN_WAIT = 30_000L
        const val TRICKLE_PAUSE_MS = 400L
    }
}
