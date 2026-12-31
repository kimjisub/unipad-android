package com.kimjisub.launchpad.tool

import com.kimjisub.launchpad.analytics.PackImportSource
import com.kimjisub.launchpad.analytics.RecordingUsageSink
import com.kimjisub.launchpad.analytics.UsageEvent
import com.kimjisub.launchpad.analytics.UsageParam
import com.kimjisub.launchpad.api.BaseApiService
import com.kimjisub.launchpad.api.file.FileApi
import com.kimjisub.launchpad.network.accounting.FirebaseNetworkRule
import com.kimjisub.launchpad.network.accounting.StoreDownloadSource
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.contentHashes
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packFiles
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packZip
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.sha256
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.tool.PackInstallTestEnv.FakeBackgroundTransfer
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Recorder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.ResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.Call
import java.io.File
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.util.Collections
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLHandshakeException
import kotlin.concurrent.thread

/** A connection that breaks while a pack is downloaded, over real HTTP. */
class PackDownloadRetryTest {
	@get:Rule val firebaseNetwork = FirebaseNetworkRule()
	private val env = PackInstallTestEnv()
	private val sink = RecordingUsageSink()
	private val server = MockWebServer()
	private val waits: MutableList<Long> = Collections.synchronizedList(mutableListOf())

	private val files = packFiles("Interrupted") + ("extra.bin" to ByteArray(256 * 1024).also { Random(1).nextBytes(it) })
	private val zip = packZip("Interrupted", files = files, stored = true)

	@Before
	fun setUp() {
		env.setUp()
		server.start()
		every { FileApi.service } returns BaseApiService.createRetrofitService(server.url("/").toString(), FileApi.FileService::class.java)
	}

	@After
	fun tearDown() {
		server.close()
		env.tearDown()
	}

	/** Answers the requests in order; one more than expected gets a 500. */
	private fun serve(vararg responses: (RecordedRequest) -> MockResponse) {
		val left = ArrayDeque(responses.toList())
		server.dispatcher = object : Dispatcher() {
			override fun dispatch(request: RecordedRequest): MockResponse = synchronized(left) {
				left.removeFirstOrNull()?.invoke(request) ?: MockResponse(code = 500)
			}
		}
	}

	private fun response(code: Int, body: ByteArray, vararg headers: Pair<String, String>, cut: Boolean = false): MockResponse =
		MockResponse.Builder().code(code).body(Buffer().write(body))
			.apply {
				headers.forEach { (name, value) -> addHeader(name, value) }
				if (cut) onResponseBody(SocketEffect.ShutdownConnection)
			}
			.build()

	/** The whole pack, cut off halfway. */
	private fun cutWhole(vararg headers: Pair<String, String>): (RecordedRequest) -> MockResponse = { response(200, zip, *headers, cut = true) }
	private fun whole(vararg headers: Pair<String, String>): (RecordedRequest) -> MockResponse = { response(200, zip, *headers) }

	/** The rest the request asked for. */
	private fun rest(vararg headers: Pair<String, String>, cut: Boolean = false): (RecordedRequest) -> MockResponse = { request ->
		val start = requireNotNull(request.rangeStart())
		response(206, zip.copyOfRange(start, zip.size), "Content-Range" to "bytes $start-${zip.size - 1}/${zip.size}", *headers, cut = cut)
	}

	/** A server without a working connection: every request is dropped before an answer. */
	private val dropped: (RecordedRequest) -> MockResponse = {
		MockResponse.Builder().onResponseStart(SocketEffect.ShutdownConnection).build()
	}

	private fun RecordedRequest.rangeStart(): Int? =
		headers["Range"]?.let { Regex("""bytes=(\d+)-""").matchEntire(it)!!.groupValues[1].toInt() }

	private fun requests(): List<RecordedRequest> = generateSequence { server.takeRequest(0, TimeUnit.SECONDS) }.toList()

	private fun download(listener: Recorder = Recorder(), path: String = "/pack.zip"): Recorder {
		env.finish(env.download(server.url(path).toString(), listener, usage = sink.analytics.packImport(PackImportSource.STORE),
			waitBeforeRetry = { waits += it }))
		return listener
	}

	private fun assertInstalled(result: Recorder) {
		assertNull("${result.error}", result.error)
		assertEquals(files.mapValues { sha256(it.value) }, contentHashes(requireNotNull(result.installedFolder)))
		assertEquals(listOf(PackInstallTestEnv.PACK_NAME), env.workspaceContents())
		assertEquals(listOf(event("success")), sink.events)
	}

	private fun assertFailedOnce(result: Recorder, error: String) {
		assertNotNull(result.error)
		assertNull(result.installedFolder)
		assertEquals(emptyList<String>(), env.workspaceContents())
		assertEquals(listOf(event("failure", error)), sink.events)
	}

	private fun event(result: String, error: String? = null) = sink.pack(
		UsageEvent.PACK_IMPORT,
		*listOfNotNull(
			UsageParam.RESULT to result,
			UsageParam.IMPORT_SOURCE to "store",
			error?.let { UsageParam.ERROR_TYPE to it },
			(UsageParam.EDITION to "original").takeIf { result == "success" },
			(UsageParam.RECEIVE_BUCKET to "lt_1s").takeIf { result == "success" },
		).toTypedArray(),
	)

	@Test
	fun resolvedStoreDownloadResumesAndAnnouncesCompletionOnce() = resolvedStoreDownload(resumable = true)

	@Test
	fun resolvedStoreDownloadRestartsAndAnnouncesCompletionOnce() = resolvedStoreDownload(resumable = false)

	private fun resolvedStoreDownload(resumable: Boolean) {
		val headers = if (resumable) arrayOf(RANGES, ETAG) else emptyArray()
		serve(cutWhole(*headers), if (resumable) rest(ETAG) else whole())
		val resolved = mutableListOf<String>()
		var completions = 0
		val listener = object : Recorder() {
			override fun onInstallComplete(folder: File, unipack: UniPack) {
				assertTrue(folder.isDirectory)
				completions++
				super.onInstallComplete(folder, unipack)
			}
		}
		env.finish(env.download(server.url("/legacy").toString(), listener,
			usage = sink.analytics.packImport(PackImportSource.STORE),
			waitBeforeRetry = { assertEquals(0, completions); waits += it },
			resolveUrl = { resolved += it; server.url("/pack.zip").toString() }))

		assertInstalled(listener)
		assertEquals(listOf(server.url("/legacy").toString()), resolved)
		assertEquals(1, completions)
		val requests = requests()
		assertEquals(listOf("/pack.zip", "/pack.zip"), requests.map { it.url.encodedPath })
		assertNull(requests.first().headers["Range"])
		assertEquals(resumable, requests.last().rangeStart() != null)
		assertEquals(listOf(1_000L), waits)
	}

	@Test
	fun interruptedDownloadContinuesWhereItStopped() {
		serve(cutWhole(RANGES, ETAG), rest(ETAG))

		assertInstalled(download())

		val (first, second) = requests()
		assertEquals("identity", first.headers["Accept-Encoding"])
		assertNull(first.headers["Range"])
		assertNull(first.headers["If-Range"])
		assertTrue("${second.headers}", requireNotNull(second.rangeStart()) in 1..<zip.size)
		assertEquals(ETAG.second, second.headers["If-Range"])
		assertEquals("identity", second.headers["Accept-Encoding"])
		assertEquals(listOf(1_000L), waits)
	}

	@Test
	fun eachFurtherInterruptionContinuesFromTheNewPosition() {
		serve(cutWhole(RANGES, MODIFIED), rest(MODIFIED, cut = true), rest(cut = true), rest(MODIFIED))

		assertInstalled(download())

		val requests = requests()
		val starts = requests.drop(1).map { requireNotNull(it.rangeStart()) }
		assertEquals(starts.sorted().distinct(), starts)
		assertEquals(listOf(MODIFIED.second), requests.drop(1).map { it.headers["If-Range"] }.distinct())
		assertEquals(listOf(1_000L, 2_000L, 4_000L), waits)
	}

	@Test
	fun withoutResumeSupportTheDownloadStartsOver() {
		val unsupported = listOf<Array<Pair<String, String>>>(
			emptyArray(),
			arrayOf(RANGES),
			arrayOf(ETAG),
			arrayOf("Accept-Ranges" to "none", ETAG),
			arrayOf(RANGES, "ETag" to "W/\"1\""),
			arrayOf(RANGES, "ETag" to "unquoted"),
			arrayOf(RANGES, ETAG, "Content-Encoding" to "br"),
		)
		for (headers in unsupported) {
			serve(cutWhole(*headers), whole(*headers))

			val result = download()

			assertNull("${headers.toList()} ${result.error}", result.error)
			val folder = requireNotNull(result.installedFolder)
			assertEquals(files.mapValues { sha256(it.value) }, contentHashes(folder))
			assertEquals("${headers.toList()}", listOf(null, null), requests().map { it.headers["Range"] })
			folder.deleteRecursively()
		}
	}

	@Test
	fun aChangedFileIsDownloadedFromTheStart() {
		serve(cutWhole(RANGES, ETAG), whole(RANGES, "ETag" to "\"new\""))

		assertInstalled(download())

		assertEquals(2, requests().size)
	}

	@Test
	fun aSmallerFileReplacesWhatWasReceived() {
		val small = packZip("Interrupted", files = files - "extra.bin", stored = true)
		assertTrue(small.size < zip.size / 2)
		serve(cutWhole(RANGES, ETAG), { response(200, small, RANGES, "ETag" to "\"new\"") })

		val result = download()

		assertNull("${result.error}", result.error)
		assertEquals(files.filterKeys { it != "extra.bin" }.mapValues { sha256(it.value) }, contentHashes(requireNotNull(result.installedFolder)))
	}

	@Test
	fun aRestartedDownloadContinuesFromItsOwnPosition() {
		// Cut earlier than the first answer, so the file must not keep the longer first part.
		val cutEarlier: (RecordedRequest) -> MockResponse = {
			response(200, zip, RANGES, "ETag" to "\"new\"").newBuilder()
				.body(Buffer().write(zip, 0, zip.size / 4)).setHeader("Content-Length", zip.size)
				.onResponseEnd(SocketEffect.ShutdownConnection).build()
		}
		serve(cutWhole(RANGES, ETAG), cutEarlier, rest("ETag" to "\"new\""))

		assertInstalled(download())

		val (first, second, third) = requests()
		assertNull(first.headers["Range"])
		assertTrue("${second.headers}", requireNotNull(second.rangeStart()) > zip.size / 4)
		assertEquals("bytes=${zip.size / 4}-", third.headers["Range"])
		assertEquals("\"new\"", third.headers["If-Range"])
	}

	@Test
	fun aPartLongerThanTheRestIsNotInstalled() {
		val tooLong: (RecordedRequest) -> MockResponse = { request ->
			rest(ETAG)(request).newBuilder()
				.chunkedBody(Buffer().write(zip, requireNotNull(request.rangeStart()), zip.size - requireNotNull(request.rangeStart())).write(ByteArray(5_000)), 4096)
				.build()
		}
		serve(cutWhole(RANGES, ETAG), tooLong, whole(RANGES, ETAG))

		assertInstalled(download())

		assertEquals(listOf(false, true, false), requests().map { it.headers["Range"] != null })
	}

	@Test
	fun aPartThatDoesNotFitIsRefusedAndTheDownloadStartsOver() {
		val size = zip.size
		val bad = listOf<(Int) -> MockResponse>(
			{ start -> response(206, zip.copyOfRange(start, size), "Content-Range" to "bytes ${start - 1}-${size - 1}/$size") },
			{ start -> response(206, zip.copyOfRange(start, size), "Content-Range" to "bytes $start-${size - 2}/$size") },
			{ start -> response(206, zip.copyOfRange(start, size), "Content-Range" to "bytes $start-$size/${size + 1}") },
			{ start -> response(206, zip.copyOfRange(start, size), "Content-Range" to "bytes $start-${size - 1}/*") },
			{ start -> response(206, zip.copyOfRange(start, size - 1), "Content-Range" to "bytes $start-${size - 1}/$size") },
			{ start -> response(206, zip.copyOfRange(start, size), "Content-Range" to "bytes $start-${size - 1}/$size", "ETag" to "\"new\"") },
			{ start -> response(206, zip.copyOfRange(start, size), "Content-Range" to "bytes $start-${size - 1}/$size", "Content-Encoding" to "br") },
			{ start -> response(206, zip.copyOfRange(start, size)) },
			{ _ -> response(416, ByteArray(0), "Content-Range" to "bytes */$size") },
		)
		bad.forEachIndexed { index, part ->
			waits.clear()
			serve(cutWhole(RANGES, ETAG), { part(requireNotNull(it.rangeStart())) }, whole(RANGES, ETAG))

			val result = download()

			assertNull("case $index: ${result.error}", result.error)
			val folder = requireNotNull(result.installedFolder)
			assertEquals("case $index", files.mapValues { sha256(it.value) }, contentHashes(folder))
			assertEquals("case $index", listOf(false, true, false), requests().map { it.headers["Range"] != null })
			assertEquals("starting over is not another retry", listOf(1_000L), waits)
			folder.deleteRecursively()
		}
	}

	@Test
	fun aPartNobodyAskedForIsAFailure() {
		serve({ response(206, zip, "Content-Range" to "bytes 0-${zip.size - 1}/${zip.size}") })

		assertFailedOnce(download(), "server")

		assertEquals(1, requests().size)
	}

	@Test
	fun progressContinuesWithoutGoingBack() {
		serve(cutWhole(RANGES, ETAG), rest(ETAG))
		val sizes = Collections.synchronizedList(mutableListOf<Long>())
		val listener = object : Recorder() {
			override fun onGetFileSize(fileSize: Long, contentLength: Long, preKnownFileSize: Long) {
				sizes += fileSize
			}
		}

		assertInstalled(download(listener))

		// The screen shows 0% on this callback, so a resumed download must not repeat it.
		assertEquals(listOf(zip.size.toLong()), sizes)
	}

	@Test
	fun noAnswerAtAllIsRetriedThreeTimesAndReportedOnce() {
		serve(dropped, dropped, dropped, dropped)

		assertFailedOnce(download(), "network")

		assertEquals(4, requests().size)
		assertEquals(listOf(1_000L, 2_000L, 4_000L), waits)
		assertEquals(1, env.notifications.size)
	}

	@Test
	fun theReceivedPartSurvivesARetryThatGetsNoAnswer() {
		serve(cutWhole(RANGES, ETAG), dropped, rest(ETAG))

		assertInstalled(download())

		val ranges = requests().map { it.headers["Range"] }
		assertEquals(ranges[1], ranges[2])
		assertNotNull(ranges[1])
	}

	@Test
	fun aServerAnswerIsNotRetried() {
		for ((status, error) in listOf(404 to "not_found", 403 to "server", 500 to "server", 503 to "server")) {
			val events = RecordingUsageSink()
			val result = Recorder()
			serve({ response(status, "no".toByteArray()) })
			env.finish(env.download(server.url("/pack.zip").toString(), result, usage = events.analytics.packImport(PackImportSource.STORE),
				waitBeforeRetry = { waits += it }))

			assertEquals(status, (result.error as UniPackDownloader.HttpStatusException).status)
			assertEquals(listOf(event("failure", error)), events.events)
			assertEquals(1, requests().size)
		}
		assertEquals(emptyList<Long>(), waits)
	}

	@Test
	fun aServerAnswerAfterAnInterruptionEndsTheDownload() {
		serve(cutWhole(RANGES, ETAG), { response(404, "gone".toByteArray()) })

		assertFailedOnce(download(), "not_found")

		assertEquals(2, requests().size)
	}

	@Test
	fun aFileThatCannotBeWrittenIsNotRetried() {
		env.cannotOpenFilesForWriting()
		serve(whole())

		assertFailedOnce(download(), "file_access")

		assertEquals(emptyList<Long>(), waits)
	}

	@Test
	fun aBrokenArchiveIsNotRetried() {
		serve({ response(200, "<html>Download page</html>".toByteArray(), RANGES, ETAG) })

		assertFailedOnce(download(), "corrupt_archive")

		assertEquals(emptyList<Long>(), waits)
	}

	/** Starts a store download that the system lets into the background only as [transfer] says. */
	private fun downloadInBackground(
		visible: MutableStateFlow<Boolean>,
		transfer: FakeBackgroundTransfer,
		result: Recorder,
		resolveUrl: suspend (String) -> String = { it },
		onWait: () -> Unit = {},
	) = env.download(server.url("/pack.zip").toString(), result, usage = sink.analytics.packImport(PackImportSource.STORE),
		waitBeforeRetry = { waits += it; onWait() }, resolveUrl = resolveUrl, appVisible = visible, backgroundTransfer = transfer)

	private fun awaitRequest(): RecordedRequest = requireNotNull(server.takeRequest(10, TimeUnit.SECONDS)) { "no request" }

	private fun assertNoRequestFor(millis: Long) = assertNull(server.takeRequest(millis, TimeUnit.MILLISECONDS))

	@Test
	fun aDownloadCutOffInTheBackgroundWaitsForTheAppAndContinues() {
		val visible = MutableStateFlow(false)
		serve(cutWhole(RANGES, ETAG), rest(ETAG))
		val result = Recorder()
		val transfer = FakeBackgroundTransfer()
		val scope = downloadInBackground(visible, transfer, result)

		awaitRequest()
		assertNoRequestFor(500)
		assertNull(result.error)
		visible.value = true
		env.finish(scope)

		assertInstalled(result)
		assertEquals("not asked for again on the return", listOf("begin", "begin", "end"), transfer.calls)
		assertNotNull(awaitRequest().rangeStart())
		assertEquals("retries spent on what the system did", emptyList<Long>(), waits)
	}

	@Test
	fun aDownloadContinuesInTheBackgroundOnceItsJobRunsAgain() {
		val transfer = FakeBackgroundTransfer(running = true)
		// The connection breaks before the system says that it stopped the job.
		serve({ request -> cutWhole(RANGES, ETAG)(request).also { thread { Thread.sleep(500); transfer.running.value = false } } }, rest(ETAG))
		val result = Recorder()
		val scope = downloadInBackground(MutableStateFlow(false), transfer, result)

		awaitRequest()
		assertNoRequestFor(3_000)
		transfer.running.value = true
		env.finish(scope)

		assertInstalled(result)
		assertEquals(emptyList<Long>(), waits)
	}

	@Test
	fun retriesSpentBeforeTheSystemSaidItCutTheAppOffAreGivenBack() {
		val transfer = FakeBackgroundTransfer(running = true)
		serve(cutWhole(RANGES, ETAG), dropped, dropped, rest(ETAG, cut = true), rest(ETAG))
		val result = Recorder()
		val scope = downloadInBackground(MutableStateFlow(false), transfer, result, onWait = { if (waits.size == 2) transfer.running.value = false })

		repeat(3) { awaitRequest() }
		assertNoRequestFor(500)
		transfer.running.value = true
		env.finish(scope)

		assertInstalled(result)
		assertEquals(listOf(1_000L, 2_000L, 1_000L), waits)
	}

	@Test
	fun aCutOffWithNoRetryLeftIsNotAFailure() {
		val visible = MutableStateFlow(true)
		serve(cutWhole(RANGES, ETAG), rest(ETAG, cut = true), rest(ETAG, cut = true),
			{ request -> visible.value = false; rest(ETAG, cut = true)(request) }, rest(ETAG))
		val result = Recorder()
		val scope = downloadInBackground(visible, FakeBackgroundTransfer(), result)

		repeat(4) { awaitRequest() }
		assertNoRequestFor(500)
		assertNull(result.error)
		visible.value = true
		env.finish(scope)

		assertInstalled(result)
		assertEquals(listOf(1_000L, 2_000L, 4_000L), waits)
	}

	@Test
	fun anAddressThatCouldNotBeResolvedWhileCutOffIsResolvedAgain() {
		val visible = MutableStateFlow(false)
		serve(whole())
		val asked = CountDownLatch(1)
		val tries = AtomicInteger()
		val result = Recorder()
		val scope = downloadInBackground(visible, FakeBackgroundTransfer(), result, resolveUrl = {
			asked.countDown()
			if (tries.incrementAndGet() == 1) throw UnknownHostException("cut off")
			it
		})

		assertTrue(asked.await(10, TimeUnit.SECONDS))
		assertNoRequestFor(300)
		visible.value = true
		env.finish(scope)

		assertInstalled(result)
		assertEquals(2, tries.get())
	}

	@Test
	fun aServerAnswerWithoutAnAddressIsAFailureAlsoInTheBackground() {
		for ((status, error) in listOf(404 to "not_found", 500 to "server", 302 to "server")) {
			val events = RecordingUsageSink()
			val result = Recorder()
			serve({ response(status, ByteArray(0)) })
			env.finish(env.download(server.url("/downloadUniPackLegacy?code=pack").toString(), result,
				usage = events.analytics.packImport(PackImportSource.STORE), resolveUrl = StoreDownloadSource(legacyHost = server.hostName)::resolve,
				appVisible = MutableStateFlow(false), backgroundTransfer = FakeBackgroundTransfer()))

			assertEquals(status, (result.error as UniPackDownloader.HttpStatusException).status)
			assertEquals(listOf(event("failure", error)), events.events)
		}
	}

	@Test
	fun aReturnWhileTheAddressIsResolvedAsksForTheJobAgain() {
		val visible = MutableStateFlow(false)
		serve(whole())
		val asked = CountDownLatch(1)
		val answer = CompletableDeferred<Unit>()
		val transfer = FakeBackgroundTransfer()
		val result = Recorder()
		val scope = downloadInBackground(visible, transfer, result, resolveUrl = { asked.countDown(); answer.await(); it })

		assertTrue(asked.await(10, TimeUnit.SECONDS))
		assertEquals(listOf("begin"), transfer.calls)
		visible.value = true
		transfer.awaitCalls(2)
		// Left again before the file is asked for.
		visible.value = false
		transfer.running.value = true
		answer.complete(Unit)
		env.finish(scope)

		assertInstalled(result)
		assertEquals(listOf("begin", "begin", "end"), transfer.calls)
	}

	@Test
	fun aReturnWhileTheJobRunsDoesNotAskForItAgain() {
		val visible = MutableStateFlow(false)
		serve(whole())
		val transfer = FakeBackgroundTransfer(running = true)
		val result = Recorder()
		env.finish(downloadInBackground(visible, transfer, result, resolveUrl = { visible.value = true; it }))

		assertInstalled(result)
		assertEquals(listOf("begin", "end"), transfer.calls)
	}

	@Test
	fun anAddressThatCannotBeResolvedOnScreenIsAFailure() {
		val transfer = FakeBackgroundTransfer()
		val result = Recorder()
		env.finish(downloadInBackground(MutableStateFlow(true), transfer, result, resolveUrl = { throw UnknownHostException("offline") }))

		assertTrue("${result.error}", result.error is UnknownHostException)
		assertEquals(listOf("begin", "end"), transfer.calls)
	}

	@Test
	fun cancellingADownloadThatIsCutOffEndsIt() {
		val transfer = FakeBackgroundTransfer()
		serve(cutWhole(RANGES, ETAG), rest(ETAG))
		val result = Recorder()
		val scope = downloadInBackground(MutableStateFlow(false), transfer, result)
		awaitRequest()
		assertNoRequestFor(300)

		scope.cancel()
		env.finish(scope)

		assertNull(result.error)
		assertEquals(emptyList<String>(), env.workspaceContents())
		assertEquals(listOf(event("cancelled")), sink.events)
		assertEquals(listOf("begin", "end"), transfer.calls)
	}

	@Test
	fun aDownloadInTheBackgroundWithoutSuchALimitFailsAsBefore() {
		serve(dropped, dropped, dropped, dropped)
		val result = Recorder()
		env.finish(env.download(server.url("/pack.zip").toString(), result, usage = sink.analytics.packImport(PackImportSource.STORE),
			waitBeforeRetry = { waits += it }, appVisible = MutableStateFlow(false)))

		assertFailedOnce(result, "network")
		assertEquals(listOf(1_000L, 2_000L, 4_000L), waits)
	}

	@Test
	fun theSystemShowsTheDownloadsOwnProgressNotification() {
		val transfer = FakeBackgroundTransfer()
		serve(whole())
		val result = Recorder()
		env.finish(downloadInBackground(MutableStateFlow(true), transfer, result))

		assertInstalled(result)
		assertEquals(listOf("begin", "end"), transfer.calls)
		val updates = env.notifyLog.filter { (id, _) -> id == transfer.notificationId }
		assertTrue("$updates", updates.isNotEmpty() && updates.all { (_, shown) -> shown.ongoing })
		assertEquals("the latest update", updates.last().second, env.shown(transfer.notification()))
	}

	@Test
	fun cancellingDuringTheWaitStopsWithoutAFailureOrAnotherRequest() {
		serve(cutWhole(RANGES, ETAG), rest(ETAG))
		val waiting = CountDownLatch(1)
		val result = Recorder()
		val scope = env.download(server.url("/pack.zip").toString(), result, usage = sink.analytics.packImport(PackImportSource.STORE),
			waitBeforeRetry = { waiting.countDown(); awaitCancellation() })
		assertTrue(waiting.await(10, TimeUnit.SECONDS))

		scope.cancel()
		env.finish(scope)

		assertNull(result.error)
		assertNull(result.installedFolder)
		assertEquals(1, requests().size)
		assertEquals(emptyList<String>(), env.workspaceContents())
		assertEquals(listOf(event("cancelled")), sink.events)
	}

	@Test
	fun cancellingAResumedDownloadStopsIt() {
		val resumed = CountDownLatch(1)
		serve(cutWhole(RANGES, ETAG), { request ->
			resumed.countDown()
			rest(ETAG)(request).newBuilder().headersDelay(30, TimeUnit.SECONDS).build()
		})
		val result = Recorder()
		val scope = env.download(server.url("/pack.zip").toString(), result, usage = sink.analytics.packImport(PackImportSource.STORE))
		assertTrue(resumed.await(10, TimeUnit.SECONDS))

		scope.cancel()
		env.finish(scope)

		assertNull(result.error)
		assertEquals(emptyList<String>(), env.workspaceContents())
		assertEquals(listOf(event("cancelled")), sink.events)
	}

	/** The old download address counts a download on every request, so it must be asked only once. */
	@Test
	fun aRedirectIsFollowedOnceAndRetriesGoToItsTarget() {
		serve(
			{ response(302, ByteArray(0), "Location" to "/stored.zip") },
			cutWhole(RANGES, ETAG), dropped, rest(ETAG),
		)

		assertInstalled(download(path = "/count?code=pack"))

		assertEquals(
			listOf("/count?code=pack", "/stored.zip", "/stored.zip", "/stored.zip"),
			requests().map { it.target },
		)
	}

	@Test
	fun aRedirectWhoseTargetDoesNotAnswerIsStillFollowedOnce() {
		server.dispatcher = object : Dispatcher() {
			override fun dispatch(request: RecordedRequest): MockResponse =
				if (request.target == "/stored.zip") dropped(request) else response(302, ByteArray(0), "Location" to "/stored.zip")
		}

		assertFailedOnce(download(path = "/count?code=pack"), "network")

		val targets = requests().map { it.target }
		assertEquals("$targets", 1, targets.count { it == "/count?code=pack" })
		assertEquals(listOf(1_000L, 2_000L, 4_000L), waits)
	}

	@Test
	fun anInstalledPackWithTheSameNameIsLeftAlone() {
		val installed = File(env.workspace, PackInstallTestEnv.PACK_NAME)
		PackInstallTestEnv.writePack(installed, "Installed")
		val before = contentHashes(installed)
		serve(cutWhole(RANGES, ETAG), rest(ETAG))

		val result = download()

		assertNull("${result.error}", result.error)
		assertEquals(before, contentHashes(installed))
		assertEquals(listOf("pack", "pack (2)"), env.workspaceContents())
	}

	@Test
	fun anUntrustedCertificateIsNotRetried() {
		val handshake = SSLHandshakeException("untrusted").apply { initCause(CertificateException("self-signed")) }
		every { FileApi.service } returns object : FileApi.FileService {
			override fun download(url: String, range: String?, ifRange: String?, source: FileApi.Source) =
				mockk<Call<ResponseBody>>(relaxed = true) { every { execute() } throws handshake }
		}

		val result = download()

		assertTrue("${result.error}", result.error is SSLHandshakeException)
		assertEquals(emptyList<Long>(), waits)
		assertEquals(listOf(event("failure", "network")), sink.events)
	}

	private companion object {
		val RANGES = "Accept-Ranges" to "bytes"
		val ETAG = "ETag" to "\"6acd78fc-7b7813\""
		val MODIFIED = "Last-Modified" to "Tue, 13 Oct 2026 00:19:08 GMT"
	}
}
