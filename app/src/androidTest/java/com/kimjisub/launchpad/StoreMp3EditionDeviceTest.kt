package com.kimjisub.launchpad

import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.activity.FBStoreActivity
import com.kimjisub.launchpad.api.file.FileApi
import com.kimjisub.launchpad.audio.readPcm16Wave
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.accounting.DownloadAccounting
import com.kimjisub.launchpad.network.accounting.DownloadAccountingApi
import com.kimjisub.launchpad.network.accounting.DownloadReceipt
import com.kimjisub.launchpad.network.accounting.FilePendingDownloadStore
import com.kimjisub.launchpad.network.accounting.StoreDownloadAccounting
import com.kimjisub.launchpad.network.fb.StoreVO
import com.kimjisub.launchpad.unipack.UniPackFolder
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import org.koin.core.module.Module
import org.koin.dsl.module
import retrofit2.Call
import retrofit2.Retrofit
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A store pack with a smaller MP3 edition, downloaded from the real store screen with the device's
 * storage, HTTP client and MP3 decoder. Only the catalogue, the count's server and the file server
 * are local: requests for the store's own address go to a server on the device.
 */
@RunWith(AndroidJUnit4::class)
class StoreMp3EditionDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val id = "store-edition-${UUID.randomUUID()}"
    private val workspace = File(context.getExternalFilesDir(null), "UniPack").apply { mkdirs() }
    private val accountingFile = File(context.noBackupFilesDir, "$id.json")
    private val counted = CopyOnWriteArrayList<String>()
    private val prefs = PreferenceManager(context)
    private val oldCount = prefs.prevStoreCount
    private val oldPath = prefs.downloadStoragePath
    private val client = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private lateinit var server: EditionServer
    private lateinit var accounting: StoreDownloadAccounting
    private lateinit var override: Module
    private var screen: ActivityScenario<FBStoreActivity>? = null
    /** What the pack's row said about the download, in order, without repeats. */
    private val shown = mutableListOf<String>()

    @Before
    fun setUp() {
        ActivityReadiness.wakeForTest(device)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            // The first download asks for notification permission; answering it is not what these tests check.
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        prefs.downloadStoragePath = workspace.path
        server = EditionServer(original = zip(wav = true, sounds = SOUNDS))
        accounting = StoreDownloadAccounting(DownloadAccounting(object : DownloadAccountingApi {
            override suspend fun issue(code: String) =
                DownloadReceipt(UUID.randomUUID().toString(), System.currentTimeMillis() + DownloadAccounting.RETENTION_MS)

            override suspend fun complete(code: String, receipt: String): String {
                counted += receipt
                return "counted"
            }
        }, FilePendingDownloadStore(accountingFile)))
        val service = Retrofit.Builder().baseUrl(server.url).client(client).build().create(FileApi.FileService::class.java)
        // Inside a Koin definition `id` would name the Koin scope.
        val code = id
        override = module {
            single<StoreDownloadAccounting> { accounting }
            single<FileApi.FileService> {
                object : FileApi.FileService {
                    override fun download(url: String, range: String?, ifRange: String?, source: FileApi.Source): Call<ResponseBody> {
                        assertTrue(url, url.startsWith(STORE_ORIGIN))
                        return service.download(server.url + url.removePrefix(STORE_ORIGIN), range, ifRange, source)
                    }
                }
            }
            single<StoreCatalog> {
                object : StoreCatalog {
                    override fun attach(listener: StoreCatalog.Listener) {
                        listener.onAdded(StoreVO(code = code, title = TITLE, producerName = "Device test", URL = "${STORE_ORIGIN}store/$code.zip"), code)
                        listener.onCount(1)
                    }

                    override fun detach() = Unit
                }
            }
        }
        loadKoinModules(override)
    }

    @After
    fun tearDown() {
        screen?.close()
        server.close()
        accounting.close()
        accountingFile.delete()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        unloadKoinModules(override)
        prefs.restore(PreferenceManager::prevStoreCount, oldCount)
        prefs.restore(PreferenceManager::downloadStoragePath, oldPath)
        installed().forEach { check(it.deleteRecursively()) }
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.activeNotifications
            .filter { it.notification.extras.getString(android.app.Notification.EXTRA_TITLE) == TITLE }
            .forEach { notifications.cancel(it.tag, it.id) }
    }

    @Test
    fun aDroppedEditionIsContinuedDecodedAndCountedOnce() {
        server.edition = zip(wav = false, sounds = SOUNDS)
        server.cuts = 2
        download()

        await("not installed") { installed().size == 1 }
        val editionRequests = server.requests.filter { it.path.startsWith("/variants/") }
        assertEquals("the original was asked for: ${server.requests}", server.requests.toList(), editionRequests)
        assertEquals(3, editionRequests.size)
        assertNull(editionRequests.first().range)
        val starts = editionRequests.drop(1).map { it.range!!.removePrefix("bytes=").removeSuffix("-").toInt() }
        assertTrue("$starts", 0 < starts[0] && starts[0] < starts[1])

        val pack = installed().single()
        val sounds = File(pack, "sounds").list()!!.sorted()
        assertEquals((1..SOUNDS).map { "s$it.wav" }.sorted(), sounds)
        assertNotNull(readPcm16Wave(File(pack, "sounds/s1.wav"), { false }))
        assertEquals(SOUNDS, UniPackFolder(pack).load().loadDetail().soundCount)
        val percents = decodingPercents()
        assertTrue("decoding progress in the row: $shown", percents.size >= 2)
        assertEquals("decoding progress went back: $shown", percents.sorted(), percents)
        assertCountedOnce()
    }

    @Test
    fun aPackWithoutAnEditionIsReceivedFromItsOriginalAddress() {
        download()

        assertOriginalInstalled()
    }

    @Test
    fun anEditionThatCannotBeDecodedIsReplacedByTheOriginal() {
        server.edition = zip(wav = false, sounds = SOUNDS, broken = SOUNDS / 2)
        download()

        assertOriginalInstalled()
    }

    @Test
    fun leavingTheStoreWhileDecodingInstallsNothingAndNeverAsksForTheOriginal() {
        server.edition = zip(wav = false, sounds = 600)
        download()
        await("decoding did not start") { decodingPercents().isNotEmpty() }

        screen!!.close()
        screen = null

        await("something was left: ${workspace.list()?.toList()}") {
            workspace.listFiles().orEmpty().none { it.name.startsWith(".unipad-staging") && !it.name.contains("leftover") }
        }
        assertEquals(emptyList<File>(), installed())
        assertEquals(listOf("/variants/mp3-192k/$id.zip"), server.requests.map { it.path })
        assertTrue(counted.isEmpty())
    }

    private fun assertOriginalInstalled() {
        await("not installed") { installed().size == 1 }
        assertEquals(listOf("/variants/mp3-192k/$id.zip", "/store/$id.zip"), server.requests.map { it.path })
        val pack = installed().single()
        val expected = files(wav = true, sounds = SOUNDS, broken = 0)
        val stored = pack.walkTopDown().filter { it.isFile }.associate { it.relativeTo(pack).invariantSeparatorsPath to it.readBytes() }
        assertEquals(expected.keys, stored.keys)
        expected.forEach { (name, bytes) -> assertTrue(name, bytes.contentEquals(stored[name])) }
        assertCountedOnce()
    }

    private fun assertCountedOnce() {
        await("the finished install was not counted", timeoutMs = 75_000) { counted.size == 1 }
        SystemClock.sleep(500)
        assertEquals(1, counted.size)
    }

    private fun installed(): List<File> = workspace.listFiles().orEmpty().filter { it.name.startsWith(id) }

    /** Presses Download in the store; the row is read into [shown] while the test waits. */
    private fun download() {
        screen = ActivityScenario.launch(Intent(context, FBStoreActivity::class.java))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("store_pack_$id").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithTag("store_pack_$id").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("store_detail").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNode(hasContentDescription(context.getString(R.string.download)) and hasAnyAncestor(hasTestTag("store_detail"))).performClick()
    }

    /** Notes the row's text after its title and producer; nothing once the screen is closed. */
    private fun readRow() {
        if (screen == null) return
        val status = compose.onAllNodesWithTag("store_pack_$id").fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
            ?.config?.getOrNull(SemanticsProperties.Text)?.drop(2)?.joinToString("") { it.text } ?: return
        if (shown.lastOrNull() != status) shown += status
    }

    private fun decodingPercents() = Regex("^${Regex.escape(context.getString(R.string.importing))} (\\d+)%$").let { decoding ->
        shown.mapNotNull { decoding.find(it)?.groupValues?.get(1)?.toInt() }
    }

    private fun await(message: String, timeoutMs: Long = 60_000, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition() && SystemClock.elapsedRealtime() < until) { readRow(); SystemClock.sleep(20) }
        assertTrue("$message; requests ${server.requests}", condition())
    }

    private fun asset(name: String) = instrumentation.context.assets.open("converted-mp3/$name").use { it.readBytes() }

    /** The same pack with WAVE sounds or with MP3 sounds; sound number [broken] is not an MP3 at all. */
    private fun files(wav: Boolean, sounds: Int, broken: Int): Map<String, ByteArray> {
        val extension = if (wav) "wav" else "mp3"
        val sound = asset("pair.$extension")
        return mapOf(
            "info" to "title=$TITLE\nproducerName=Device test\nbuttonX=8\nbuttonY=8\nchain=1\n".toByteArray(),
            "keySound" to (1..sounds).joinToString("") { "1 ${(it - 1) / 8 % 8 + 1} ${(it - 1) % 8 + 1} s$it.$extension\n" }.toByteArray(),
        ) + (1..sounds).associate { "sounds/s$it.$extension" to if (it == broken) ByteArray(4_000) { 7 } else sound }
    }

    private fun zip(wav: Boolean, sounds: Int, broken: Int = 0): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            files(wav, sounds, broken).forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private data class Request(val path: String, val range: String?)

    /** Answers like the store's file server; closes the first [cuts] answers for the edition halfway. */
    private class EditionServer(private val original: ByteArray) {
        @Volatile var edition: ByteArray? = null
        @Volatile var cuts = 0
        val requests = CopyOnWriteArrayList<Request>()
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}/"
        private val workers = Executors.newCachedThreadPool()
        private val connections = CopyOnWriteArrayList<Socket>()

        init {
            workers.submit {
                while (!socket.isClosed) {
                    val connection = try { socket.accept() } catch (_: java.io.IOException) { break }
                    connections += connection
                    workers.submit { connection.use(::answer) }
                }
            }
        }

        private fun answer(peer: Socket) {
            peer.soTimeout = 10_000
            val reader = peer.getInputStream().bufferedReader()
            val path = reader.readLine()?.split(' ')?.getOrNull(1) ?: return
            val range = generateSequence { reader.readLine()?.takeIf(String::isNotEmpty) }.toList()
                .firstOrNull { it.startsWith("Range:", ignoreCase = true) }?.substringAfter(':')?.trim()
            val forEdition = path.startsWith("/variants/")
            requests += Request(path, range)
            val body = if (forEdition) edition else original
            val output = peer.getOutputStream()
            if (body == null) {
                output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
            val start = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            val status = if (range == null) "200 OK" else "206 Partial Content\r\nContent-Range: bytes $start-${body.size - 1}/${body.size}"
            output.write("HTTP/1.1 $status\r\nContent-Length: ${body.size - start}\r\nAccept-Ranges: bytes\r\nETag: \"1\"\r\nConnection: close\r\n\r\n".toByteArray())
            val cut = forEdition && cuts > 0
            if (cut) cuts--
            output.write(body, start, if (cut) (body.size - start) / 2 else body.size - start)
            output.flush()
        }

        fun close() {
            socket.close()
            connections.forEach { runCatching { it.close() } }
            workers.shutdown()
            check(workers.awaitTermination(15, TimeUnit.SECONDS))
        }
    }

    private companion object {
        const val STORE_ORIGIN = "https://unipack.unipad.io/"
        const val TITLE = "Edition fixture"
        const val SOUNDS = 40
    }
}
