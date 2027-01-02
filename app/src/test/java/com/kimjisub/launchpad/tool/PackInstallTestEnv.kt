package com.kimjisub.launchpad.tool

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import com.kimjisub.launchpad.analytics.PackImportReport
import com.kimjisub.launchpad.analytics.PackImportSource
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.api.file.FileApi
import com.kimjisub.launchpad.diagnostics.StoreDownloadRecorder
import com.kimjisub.launchpad.unipack.UniPack
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.CoroutineContext

/**
 * Runs [UniPackDownloader] and [UniPackImporter] on the JVM against a temporary workspace.
 * Android framework calls are mocked, and each download URL answers only when its [Gate] is
 * opened, so a test decides exactly how two requests for the same name overlap.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PackInstallTestEnv {
	val root: File = Files.createTempDirectory("pack_install_test").toFile()
	val workspace = File(root, "workspace").apply { mkdirs() }
	val cache = File(root, "cache").apply { mkdirs() }

	// Several threads, so a callback that blocks on another request does not stall that request.
	private val mainExecutor = Executors.newFixedThreadPool(4) { Thread(it, "pack-test-main") }

	/** Names of the threads that resolved the target workspace, one per request. */
	val fileNameResolvedOn: MutableList<String> = Collections.synchronizedList(mutableListOf())
	val workspaceResolvedOn: MutableList<String> = Collections.synchronizedList(mutableListOf())
	private val resolveWorkspace: () -> File = {
		workspaceResolvedOn += Thread.currentThread().name
		workspace
	}
	private val openStreams = mutableListOf<Closeable>()
	private val gates = ConcurrentHashMap<String, Gate>()
	val notifications = ConcurrentHashMap<Int, android.app.Notification>()
	/** Every notify() in order: the id and what that notification showed. */
	val notifyLog: MutableList<Pair<Int, Shown>> = Collections.synchronizedList(mutableListOf())
	private val shown = ConcurrentHashMap<android.app.Notification, Shown>()
	private val building = ConcurrentHashMap<Any, Shown>()
	private val context: Context = mockk(relaxed = true)
	private val resolver: ContentResolver = mockk(relaxed = true)

	fun setUp() {
		Dispatchers.setMain(mainExecutor.asCoroutineDispatcher())
		every { context.getString(any()) } answers { text(firstArg()) }

		val manager = mockk<android.app.NotificationManager>(relaxed = true)
		every { manager.notify(any<Int>(), any<android.app.Notification>()) } answers {
			val notification = secondArg<android.app.Notification>()
			notifications[firstArg()] = notification
			notifyLog += firstArg<Int>() to shown.getValue(notification)
		}
		every { manager.cancel(any<Int>()) } answers { notifications.remove(firstArg()) }
		every { context.getSystemService(Context.NOTIFICATION_SERVICE) } returns manager
		every { context.contentResolver } returns resolver
		every { context.cacheDir } returns cache
		mockkStatic(PendingIntent::class)
		every { PendingIntent.getActivity(any(), any(), any(), any()) } returns mockk()
		mockkConstructor(NotificationCompat.Builder::class)
		every { anyConstructed<NotificationCompat.Builder>().setContentText(any()) } answers {
			building.compute(self) { _, it -> (it ?: Shown()).copy(text = firstArg<CharSequence?>()?.toString()) }
			callOriginal()
		}
		every { anyConstructed<NotificationCompat.Builder>().setOngoing(any()) } answers {
			building.compute(self) { _, it -> (it ?: Shown()).copy(ongoing = firstArg()) }
			callOriginal()
		}
		every { anyConstructed<NotificationCompat.Builder>().setProgress(any(), any(), any()) } answers {
			building.compute(self) { _, it -> (it ?: Shown()).copy(progressMax = firstArg()) }
			callOriginal()
		}
		every { anyConstructed<NotificationCompat.Builder>().build() } answers {
			mockk<android.app.Notification>().also { shown[it] = building[self] ?: Shown() }
		}

		mockkStatic(Uri::class)
		every { Uri.fromFile(any()) } answers {
			val path = firstArg<File>().path
			mockk<Uri> { every { this@mockk.path } returns path }
		}
		every { resolver.openFileDescriptor(any(), or("w", or("wa", "wt"))) } answers {
			val path = firstArg<Uri>().path!!
			// As on Android 10 and later: "w" alone keeps what the file already holds.
			val (stream, fd) = when (secondArg<String>()) {
				"w" -> RandomAccessFile(path, "rw").let { it to it.fd }
				else -> FileOutputStream(path, secondArg<String>() == "wa").let { it to it.fd }
			}
			synchronized(openStreams) { openStreams += stream }
			mockk<ParcelFileDescriptor>(relaxed = true) { every { fileDescriptor } returns fd }
		}

		mockkObject(FileApi)
		every { FileApi.service } returns object : FileApi.FileService {
			override fun download(url: String, range: String?, ifRange: String?, source: FileApi.Source): Call<ResponseBody> = GatedCall(gate(url))
		}
		mockkStatic(DocumentFile::class)
	}

	fun tearDown() {
		unmockkAll()
		Dispatchers.resetMain()
		mainExecutor.shutdownNow()
		synchronized(openStreams) { openStreams.forEach { runCatching { it.close() } } }
		root.deleteRecursively()
	}

	/** The [nth] piece of work sent to the main thread from now on starts late, and what was sent after it overtakes it. */
	fun startLateOnMain(nth: Int) {
		val sent = AtomicInteger()
		Dispatchers.setMain(object : CoroutineDispatcher() {
			override fun dispatch(context: CoroutineContext, block: Runnable) {
				val late = sent.incrementAndGet() == nth
				mainExecutor.execute {
					if (late) Thread.sleep(LATE_MS)
					block.run()
				}
			}
		})
	}

	fun shown(notification: android.app.Notification): Shown = shown.getValue(notification)

	/** What the notifications still shown display, in no particular order. */
	fun shownNow(): List<Shown> = notifications.values.map(shown::getValue)

	/** The device refuses to open the download's target file, as with a revoked storage permission. */
	fun cannotOpenFilesForWriting() {
		every { resolver.openFileDescriptor(any(), match<String> { 'w' in it }) } returns null
	}

	fun gate(url: String): Gate = gates.getOrPut(url) { Gate(url) }

	fun download(
		url: String,
		listener: UniPackDownloader.Listener,
		name: String = PACK_NAME,
		usage: PackImportReport = unrecorded(),
		waitBeforeRetry: suspend (Long) -> Unit = {},
		resolveUrl: suspend (String) -> String = { it },
		smallerEdition: (String) -> String? = { null },
		expandEdition: (File, () -> Boolean, (Int, Int) -> Unit) -> Unit = { _, _, _ -> },
		onPlaced: (File) -> Unit = {},
		// Still by default, so a busy machine does not change the reported duration bucket.
		nanoTime: () -> Long = { 0L },
		downloads: StoreDownloadRecorder? = null,
		appVisible: StateFlow<Boolean> = MutableStateFlow(true),
		backgroundTransfer: BackgroundTransfer? = null,
	): CoroutineScope {
		val scope = CoroutineScope(SupervisorJob())
		UniPackDownloader(
			context = context,
			title = name,
			url = url,
			workspace = resolveWorkspace,
			folderName = name,
			listener = listener,
			usage = usage,
			scope = scope,
			waitBeforeRetry = waitBeforeRetry,
			resolveUrl = resolveUrl,
			smallerEdition = smallerEdition,
			expandEdition = expandEdition,
			onPlaced = onPlaced,
			nanoTime = nanoTime,
			downloads = downloads,
			appVisible = appVisible,
			backgroundTransfer = backgroundTransfer,
		)
		return scope
	}

	fun import(
		zip: ByteArray,
		listener: UniPackImporter.OnEventListener,
		fileName: String = "$PACK_NAME.zip",
		usage: PackImportReport = unrecorded(),
		openInput: () -> InputStream? = { ByteArrayInputStream(zip) },
	): CoroutineScope {
		val uri = mockk<Uri>()
		every { resolver.openInputStream(uri) } answers { openInput() }
		// A picked source is read-only through every resolver write API, even on a relaxed mock.
		every { resolver.openOutputStream(uri) } throws SecurityException("read-only source provider")
		every { resolver.openOutputStream(uri, any()) } throws SecurityException("read-only source provider")
		every { resolver.openFileDescriptor(uri, match { it != "r" }) } throws SecurityException("read-only source provider")
		every { resolver.openFileDescriptor(uri, match { it != "r" }, any()) } throws SecurityException("read-only source provider")
		every { resolver.openAssetFileDescriptor(uri, match { it != "r" }) } throws SecurityException("read-only source provider")
		every { resolver.openAssetFileDescriptor(uri, match { it != "r" }, any()) } throws SecurityException("read-only source provider")
		every { DocumentFile.fromSingleUri(context, uri) } returns mockk { every { name } answers { fileNameResolvedOn += Thread.currentThread().name; fileName } }
		val scope = CoroutineScope(SupervisorJob())
		UniPackImporter(
			context = context,
			uri = uri,
			workspace = resolveWorkspace,
			onEventListener = listener,
			usage = usage,
			scope = scope,
		)
		return scope
	}

	/** Waits until every request started on [scope] has finished, cleanup included. */
	fun finish(scope: CoroutineScope) = runBlocking {
		withTimeout(TIMEOUT_MS) { scope.coroutineContext.job.children.toList().joinAll() }
	}

	fun workspaceContents(): List<String> = workspace.list().orEmpty().sorted()

	fun cacheContents(): List<String> = cache.list().orEmpty().sorted()

	/** The server side of one download URL: `execute()` blocks until [open] or [fail], and a retry gets the same answer. */
	class Gate(private val url: String) {
		private val entered = CountDownLatch(1)
		private val response = CompletableFuture<() -> Response<ResponseBody>>()
		val cancelled = CountDownLatch(1)
		private var cancelRead: (() -> Unit)? = null

		fun cancel() {
			cancelled.countDown()
			response.completeExceptionally(IOException("request cancelled"))
			cancelRead?.invoke()
		}

		/** Supplies one chunk, then blocks until the test or cancellation breaks the read. */
		fun openBlockedBody(received: ByteArray, cancelBreaksRead: Boolean): Pair<CountDownLatch, CountDownLatch> {
			val reading = CountDownLatch(1)
			val fail = CountDownLatch(1)
			if (cancelBreaksRead) cancelRead = { fail.countDown() }
			val source = object : Source {
				private var sent = false
				override fun read(sink: Buffer, byteCount: Long): Long {
					if (!sent) {
						sent = true
						sink.write(received)
						return received.size.toLong()
					}
					reading.countDown()
					check(fail.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) { "read was not stopped" }
					throw IOException("connection broke after cancellation")
				}
				override fun timeout() = Timeout.NONE
				override fun close() {}
			}
			response.complete { success(source.buffer().asResponseBody(null, received.size + PROMISED_MORE_BYTES)) }
			return reading to fail
		}

		fun open(body: ByteArray) {
			response.complete { success(body.toResponseBody()) }
		}

		/** The body is [length] bytes read from [source] as the download asks for them. */
		fun openFrom(source: Source, length: Long) {
			response.complete { success(source.buffer().asResponseBody(null, length)) }
		}

		private fun success(body: ResponseBody): Response<ResponseBody> {
			val raw = okhttp3.Response.Builder().request(Request.Builder().url(url).build())
				.protocol(Protocol.HTTP_1_1).code(200).message("OK").build()
			return Response.success(body, raw)
		}

		/** The response starts with [received], then the connection drops with [error] while the body is read. */
		fun openThenBreak(received: ByteArray, error: IOException) {
			fun cutOff() = object : Source {
				private var sent = false

				override fun read(sink: Buffer, byteCount: Long): Long {
					if (sent) throw error
					sent = true
					sink.write(received)
					return received.size.toLong()
				}

				override fun timeout() = Timeout.NONE
				override fun close() {}
			}
			response.complete { success(cutOff().buffer().asResponseBody(null, received.size + PROMISED_MORE_BYTES)) }
		}

		fun fail() = failWithStatus(500)

		fun failWithStatus(status: Int) {
			response.complete { Response.error(status, "down".toResponseBody()) }
		}

		/** The connection breaks before any response, as with no network. */
		fun failWithException(error: IOException) {
			response.completeExceptionally(error)
		}

		/** Returns once the request is waiting for its response. */
		fun awaitRequest() {
			check(entered.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) { "request never reached the server" }
		}

		fun execute(): Response<ResponseBody> {
			entered.countDown()
			try {
				return response.get(TIMEOUT_MS, TimeUnit.MILLISECONDS)()
			} catch (e: ExecutionException) {
				throw e.cause ?: e
			}
		}
	}

	private class GatedCall(private val gate: Gate) : Call<ResponseBody> {
		override fun execute(): Response<ResponseBody> = gate.execute()
		override fun enqueue(callback: Callback<ResponseBody>) = throw UnsupportedOperationException()
		override fun isExecuted() = false
		override fun cancel() = gate.cancel()
		override fun isCanceled() = gate.cancelled.count == 0L
		override fun clone(): Call<ResponseBody> = this
		override fun request(): Request = Request.Builder().url("https://test.invalid/").build()
		override fun timeout(): Timeout = Timeout.NONE
	}

	/** Records the outcome of one download or import. */
	open class Recorder : UniPackDownloader.Listener, UniPackImporter.OnEventListener {
		@Volatile var installedFolder: File? = null
		@Volatile var error: Throwable? = null

		override fun onInstallStart() {}
		override fun onGetFileSize(fileSize: Long, contentLength: Long, preKnownFileSize: Long) {}
		override fun onDownloadProgress(percent: Int, downloadedSize: Long, fileSize: Long) {}
		override fun onDownloadProgressPercent(percent: Int, downloadedSize: Long, fileSize: Long) {}
		override fun onImportStart(zip: File) {}
		override fun onImportStart() {}

		override fun onInstallComplete(folder: File, unipack: UniPack) {
			installedFolder = folder
		}

		override fun onImportComplete(folder: File, unipack: UniPack, byteSize: Long) {
			installedFolder = folder
		}

		override fun onException(throwable: Throwable) {
			error = throwable
		}
	}

	/** The system's side of a download's permission to use the network in the background: the test gives and takes it. */
	class FakeBackgroundTransfer(running: Boolean = false) : BackgroundTransfer {
		override val running = MutableStateFlow(running)
		/** What the download did, and the text of the notification it handed over. */
		val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())
		@Volatile var notificationId = 0
		@Volatile lateinit var notification: () -> android.app.Notification

		override fun begin(notificationId: Int, notification: () -> android.app.Notification) {
			calls += "begin"
			this.notificationId = notificationId
			this.notification = notification
		}

		override fun end() {
			calls += "end"
		}

		fun awaitCalls(count: Int) {
			val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
			while (calls.size < count && System.nanoTime() < deadline) Thread.sleep(10)
		}
	}

	/** What a posted notification displayed, recorded from the builder calls that made it. */
	data class Shown(val text: String? = null, val ongoing: Boolean = false, val progressMax: Int = 0)

	companion object {
		/** The text [Context.getString] returns for [id] in these tests. */
		fun text(@StringRes id: Int) = "resource:$id"

		const val PACK_NAME = "pack"
		private const val TIMEOUT_MS = 10_000L
		private const val LATE_MS = 300L
		private const val PROMISED_MORE_BYTES = 1_000L

		/** For tests that do not look at usage events. */
		fun unrecorded(): PackImportReport = UsageAnalytics { _, _ -> }.packImport(PackImportSource.FILE)

		/** A minimal valid pack whose every file differs by [title]. */
		fun packFiles(title: String): Map<String, ByteArray> = mapOf(
			"info" to "title=$title\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=1\n".toByteArray(),
			"keySound" to "1 1 1 a.wav\n".toByteArray(),
			"sounds/a.wav" to title.repeat(512).toByteArray(),
		)

		/**
		 * [topFolder] wraps the pack in one folder and [directoryEntries] lists every folder as an
		 * entry ahead of the files; both together is how Finder zips a pack. [files] overrides the
		 * contents, and [stored] keeps entries uncompressed for tests that need several writes.
		 */
		fun packZip(
			title: String,
			topFolder: String? = null,
			directoryEntries: Boolean = false,
			files: Map<String, ByteArray> = packFiles(title),
			stored: Boolean = false,
		): ByteArray {
			val entries = files.mapKeys { (name, _) -> topFolder?.let { "$it/$name" } ?: name }
			val folders = if (directoryEntries) {
				entries.keys.flatMap { path -> path.split('/').dropLast(1).runningReduce { parent, child -> "$parent/$child" } }.distinct()
			} else {
				emptyList()
			}
			val bytes = ByteArrayOutputStream()
			ZipOutputStream(bytes).use { zip ->
				folders.forEach { zip.putNextEntry(ZipEntry("$it/")); zip.closeEntry() }
				entries.forEach { (path, data) ->
					zip.putNextEntry(ZipEntry(path).apply {
						if (stored) {
							method = ZipEntry.STORED
							size = data.size.toLong()
							crc = CRC32().apply { update(data) }.value
						}
					})
					zip.write(data)
					zip.closeEntry()
				}
			}
			return bytes.toByteArray()
		}

		fun writePack(folder: File, title: String) {
			packFiles(title).forEach { (name, data) ->
				File(folder, name).apply { parentFile?.mkdirs() }.writeBytes(data)
			}
		}

		/** Relative file hashes; optionally includes directories to check hidden and empty folders. */
		fun contentHashes(folder: File, includeDirectories: Boolean = false): Map<String, String> =
			folder.walkTopDown().filter { it != folder && (it.isFile || includeDirectories && it.isDirectory) }.associate {
				it.relativeTo(folder).invariantSeparatorsPath to if (it.isDirectory) "directory" else sha256(it.readBytes())
			}

		fun expectedHashes(title: String): Map<String, String> = packFiles(title).mapValues { sha256(it.value) }

		internal fun sha256(data: ByteArray): String =
			MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
	}
}
