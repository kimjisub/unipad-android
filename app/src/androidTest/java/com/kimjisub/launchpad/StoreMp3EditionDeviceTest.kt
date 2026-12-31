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
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.activity.FBStoreActivity
import com.kimjisub.launchpad.activity.StoreItemState
import com.kimjisub.launchpad.api.file.FileApi
import com.kimjisub.launchpad.audio.readPcm16Wave
import com.kimjisub.launchpad.folders.PackFolderStore
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.accounting.DownloadAccounting
import com.kimjisub.launchpad.network.accounting.DownloadAccountingApi
import com.kimjisub.launchpad.network.accounting.DownloadReceipt
import com.kimjisub.launchpad.network.accounting.FilePendingDownloadStore
import com.kimjisub.launchpad.network.accounting.StoreDownloadAccounting
import com.kimjisub.launchpad.network.fb.StoreVO
import com.kimjisub.launchpad.tool.SafMigrationHelper
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.viewmodel.StoreViewModel
import kotlinx.coroutines.runBlocking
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
import org.koin.core.context.GlobalContext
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
import kotlin.concurrent.thread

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
    /** The app's own storage, listed as a workspace while it holds a pack. */
    private val internalWorkspace = File(context.filesDir, "UniPack")
    private val folders: PackFolderStore by lazy { GlobalContext.get().get() }
    private val folderName = "Edition ${id.takeLast(8)}"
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
    private var watcher: Thread? = null
    private val importing = context.getString(R.string.importing)
    /** What the pack's row said while it downloaded, in order, without repeats. */
    private val statuses = CopyOnWriteArrayList<String>()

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
        watcher?.run { interrupt(); join() }
        screen?.close()
        server.close()
        accounting.close()
        accountingFile.delete()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        unloadKoinModules(override)
        prefs.restore(PreferenceManager::prevStoreCount, oldCount)
        prefs.restore(PreferenceManager::downloadStoragePath, oldPath)
        (installed() + File(internalWorkspace, id)).forEach { check(it.deleteRecursively()); folders.removed(it) }
        organization().let { now -> now.folders.firstOrNull { it.name == folderName }?.let { folders.delete(it, now.members(it.id)) } }
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.activeNotifications
            .filter { it.notification.extras.getString(android.app.Notification.EXTRA_TITLE) == TITLE }
            .forEach { notifications.cancel(it.tag, it.id) }
    }

    @Test
    fun aDroppedEditionIsContinuedDecodedAndCountedOnce() {
        // Enough sounds for the row on the screen to be read while a fast phone decodes them.
        val soundCount = 400
        server.edition = zip(wav = false, sounds = soundCount)
        server.cuts = 2
        // Longer than the first three waits together; the waits are the app's own.
        server.outageMs = 10_000
        download()

        await("the row did not show decoding: $statuses") { rowSays(importing) }
        await("not installed") { installed().size == 1 }
        val editionRequests = server.requests.filter { it.path.startsWith("/variants/") }
        assertEquals("the original was asked for: ${server.requests}", server.requests.toList(), editionRequests)
        assertEquals(3, editionRequests.size)
        assertNull(editionRequests.first().range)
        val starts = editionRequests.drop(1).map { it.range!!.removePrefix("bytes=").removeSuffix("-").toInt() }
        assertTrue("$starts", 0 < starts[0] && starts[0] < starts[1])

        val pack = installed().single()
        val sounds = File(pack, "sounds").list()!!.sorted()
        assertEquals((1..soundCount).map { "s$it.wav" }.sorted(), sounds)
        assertNotNull(readPcm16Wave(File(pack, "sounds/s1.wav"), { false }))
        assertEquals(soundCount, UniPackFolder(pack).load().loadDetail().soundCount)
        val percents = decodingPercents()
        assertTrue("decoding progress in the row: $statuses", percents.size >= 2)
        assertEquals("decoding progress went back: $statuses", percents.sorted(), percents)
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
        assertTrue("the folder record names the pack", organization().installs.none { id in it.path })
    }

    @Test
    fun anEditionStartsUnfiledAndStaysDownloadedWhereverItIsMoved() {
        server.edition = zip(wav = false, sounds = SOUNDS)
        download()
        val downloaded = context.getString(R.string.downloaded)
        await("the row did not say it is downloaded") { rowSays(downloaded) }
        val pack = installed().single()
        val install = organization().installAt(pack.path)!!
        assertNull(install.folderId)
        assertFalse(install.lostFolder)

        val folder = (folders.create(folderName) as PackFolderStore.Outcome.Done).value
        assertEquals(1, (folders.move(listOf(install), folder.id) as PackFolderStore.Outcome.Done).value.count)
        reopenStore()
        await("the filed pack is not shown as downloaded") { rowSays(downloaded) }
        assertEquals(folder.id, organization().installAt(pack.path)!!.folderId)

        val moved = runBlocking {
            SafMigrationHelper(context, packFolders = folders).transferFileToFile(listOf(pack), internalWorkspace, deleteSource = true) { _, _, _ -> }
        }
        assertEquals("${moved.errors}", 1, moved.transferred)
        reopenStore()
        await("the pack on the other storage is not shown as downloaded") { rowSays(downloaded) }
        assertEquals(folder.id, organization().installAt(File(internalWorkspace, id).path)!!.folderId)
        assertEquals(listOf("/variants/mp3-192k/$id.zip"), server.requests.map { it.path })
        assertCountedOnce()
    }

    private fun organization() = folders.run {
        sync(emptyList())
        (state.value as PackFolderStore.State.Ready).organization
    }

    private fun reopenStore() {
        screen!!.close()
        openStore()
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

    private fun openStore(): ActivityScenario<FBStoreActivity> {
        val activity = ActivityScenario.launch<FBStoreActivity>(Intent(context, FBStoreActivity::class.java)).also { screen = it }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("store_pack_$id").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        return activity
    }

    /** Presses Download in the store and notes in [statuses] each text the pack's row is given while it downloads. */
    private fun download() {
        val activity = openStore()
        compose.onNodeWithTag("store_pack_$id").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("store_detail").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        lateinit var item: StoreItemState
        activity.onActivity { item = ViewModelProvider(it)[StoreViewModel::class.java].storeItems.single() }
        // Reading the screen waits until it is still, which a fast phone's decoding may outrun, so the
        // values come from the text the row draws; [rowSays] checks the row itself.
        watcher = thread {
            while (!Thread.currentThread().isInterrupted) {
                val text = item.progressText(importing)
                if (item.downloading && statuses.lastOrNull() != text) statuses += text
                try { Thread.sleep(5) } catch (_: InterruptedException) { return@thread }
            }
        }
        compose.onNode(hasContentDescription(context.getString(R.string.download)) and hasAnyAncestor(hasTestTag("store_detail"))).performClick()
    }

    /** Whether the pack's row on the screen shows [text] after its title and producer. */
    private fun rowSays(text: String): Boolean =
        compose.onAllNodesWithTag("store_pack_$id").fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
            ?.config?.getOrNull(SemanticsProperties.Text)?.drop(2).orEmpty().any { it.text.startsWith(text) }

    private fun decodingPercents() = Regex("^${Regex.escape(importing)} (\\d+)%$").let { decoding ->
        statuses.mapNotNull { decoding.find(it)?.groupValues?.get(1)?.toInt() }
    }

    private fun await(message: String, timeoutMs: Long = 60_000, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(20)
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

    /**
     * Answers like the store's file server; closes the first [cuts] answers for the edition halfway and
     * drops every connection during the [outageMs] after each.
     */
    private class EditionServer(private val original: ByteArray) {
        @Volatile var edition: ByteArray? = null
        @Volatile var cuts = 0
        @Volatile var outageMs = 0L
        @Volatile private var downUntil = 0L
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
            if (SystemClock.elapsedRealtime() < downUntil) return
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
            if (cut) {
                cuts--
                downUntil = SystemClock.elapsedRealtime() + outageMs
            }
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
