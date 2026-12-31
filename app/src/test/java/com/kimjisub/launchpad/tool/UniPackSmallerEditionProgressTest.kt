package com.kimjisub.launchpad.tool

import com.kimjisub.launchpad.analytics.PackEdition
import com.kimjisub.launchpad.analytics.PackImportSource
import com.kimjisub.launchpad.analytics.RecordingUsageSink
import com.kimjisub.launchpad.analytics.UsageParam
import com.kimjisub.launchpad.api.BaseApiService
import com.kimjisub.launchpad.api.file.FileApi
import com.kimjisub.launchpad.audio.OboeAudioEngine.DecodedAudio
import com.kimjisub.launchpad.manager.PackStaging
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.contentHashes
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.expectedHashes
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packFiles
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packZip
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Recorder
import com.kimjisub.launchpad.unipack.Mp3EditionExpander
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** The smaller edition over a connection that breaks, while it is decoded, and what is reported about it. */
class UniPackSmallerEditionProgressTest {
	private val env = PackInstallTestEnv()
	private val sink = RecordingUsageSink()
	private lateinit var server: HttpServer
	private lateinit var baseUrl: String
	private val requested: MutableList<String> = Collections.synchronizedList(mutableListOf())
	private val ranges: MutableList<String?> = Collections.synchronizedList(mutableListOf())
	private val waits: MutableList<Long> = Collections.synchronizedList(mutableListOf())
	private val clock = AtomicLong()

	private val decodedSound = DecodedAudio(ShortArray(200) { it.toShort() }, 100, 2, 44_100)
	private val expandWithFakeDecoder: (File, () -> Boolean, (Int, Int) -> Unit) -> Unit = { folder, interrupted, progress ->
		Mp3EditionExpander { _, _ -> decodedSound }.expand(folder, interrupted, progress)
	}

	@Before
	fun setUp() {
		env.setUp()
		server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		baseUrl = "http://127.0.0.1:${server.address.port}/"
		every { FileApi.service } returns BaseApiService.createRetrofitService(baseUrl, FileApi.FileService::class.java)
		server.createContext("/store/pack.zip") { exchange ->
			requested += ORIGINAL
			val bytes = packZip("Original")
			exchange.sendResponseHeaders(200, bytes.size.toLong())
			exchange.responseBody.use { it.write(bytes) }
		}
		server.start()
	}

	@After
	fun tearDown() {
		if (::server.isInitialized) server.stop(0)
		env.tearDown()
	}

	private fun editionZip(sounds: Int = 1): ByteArray {
		val names = (1..sounds).map { "s$it" }
		return packZip("Edition", files = packFiles("Edition") - "sounds/a.wav" - "keySound" +
			names.associate { "sounds/$it.mp3" to byteArrayOf(1, 2, 3) } +
			("keySound" to names.joinToString("") { "1 1 1 $it.mp3\n" }.toByteArray()))
	}

	/** Serves the edition, closing the connection halfway through each of the first [cuts] answers. */
	private fun serveEdition(bytes: ByteArray = editionZip(), cuts: Int = 0) {
		val answers = AtomicInteger()
		server.createContext(EDITION_PATH) { exchange ->
			requested += EDITION
			val range = exchange.requestHeaders.getFirst("Range")
			ranges += range
			val start = range?.let(::rangeStart) ?: 0
			exchange.responseHeaders.add("Accept-Ranges", "bytes")
			exchange.responseHeaders.add("ETag", "\"edition\"")
			if (range != null) exchange.responseHeaders.add("Content-Range", "bytes $start-${bytes.size - 1}/${bytes.size}")
			val rest = bytes.size - start
			exchange.sendResponseHeaders(if (range == null) 200 else 206, rest.toLong())
			val sent = if (answers.getAndIncrement() < cuts) rest / 2 else rest
			runCatching {
				exchange.responseBody.write(bytes, start, sent)
				exchange.responseBody.flush()
			}
			runCatching { exchange.close() }
		}
	}

	/**
	 * Cuts the edition's first answer halfway, answers nothing until [outageMs] have passed and then sends the
	 * rest, or refuses it with [refusal].
	 */
	private fun serveEditionWithOutage(outageMs: Long, refusal: Int? = null) {
		val bytes = editionZip()
		val answers = AtomicInteger()
		server.createContext(EDITION_PATH) { exchange ->
			requested += EDITION
			val range = exchange.requestHeaders.getFirst("Range")
			ranges += range
			val start = range?.let(::rangeStart) ?: 0
			exchange.responseHeaders.add("Accept-Ranges", "bytes")
			exchange.responseHeaders.add("ETag", "\"edition\"")
			runCatching {
				if (answers.getAndIncrement() == 0) {
					exchange.sendResponseHeaders(200, bytes.size.toLong())
					exchange.responseBody.write(bytes, 0, bytes.size / 2)
					exchange.responseBody.flush()
				} else if (TimeUnit.NANOSECONDS.toMillis(clock.get()) >= outageMs) {
					if (refusal != null) {
						exchange.sendResponseHeaders(refusal, -1)
					} else {
						exchange.responseHeaders.add("Content-Range", "bytes $start-${bytes.size - 1}/${bytes.size}")
						exchange.sendResponseHeaders(206, (bytes.size - start).toLong())
						exchange.responseBody.write(bytes, start, bytes.size - start)
					}
				}
			}
			// Without an answer this drops the connection.
			runCatching { exchange.close() }
		}
	}

	private fun rangeStart(range: String) = range.removePrefix("bytes=").removeSuffix("-").toInt()

	private fun download(
		result: Recorder = Recorder(),
		waitBeforeRetry: suspend (Long) -> Unit = { waits += it; clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(it)) },
		expand: (File, () -> Boolean, (Int, Int) -> Unit) -> Unit = expandWithFakeDecoder,
	): CoroutineScope = env.download(
		"${baseUrl}store/pack.zip", result,
		usage = sink.analytics.packImport(PackImportSource.STORE),
		waitBeforeRetry = waitBeforeRetry,
		smallerEdition = { "${baseUrl}variants/mp3-192k/pack.zip" },
		expandEdition = expand,
		nanoTime = clock::get,
	)

	private fun installedEdition() = sink.events.single().parameters[UsageParam.EDITION]

	@Test
	fun brokenEditionTransferContinuesWhereItStoppedInsteadOfReceivingTheOriginal() {
		serveEdition(cuts = 3)
		val result = Recorder()

		env.finish(download(result))

		assertNull(result.error)
		assertEquals("1 1 1 s1.wav\n", File(result.installedFolder!!, "keySound").readText())
		assertEquals(List(4) { EDITION }, requested)
		assertNull(ranges.first())
		val starts = ranges.drop(1).map { rangeStart(it!!) }
		assertTrue("$starts", starts.first() > 0)
		assertEquals("each answer continues further on", starts.sorted().distinct(), starts)
		assertEquals("each answer brought more, so the waits start again", listOf(1_000L, 1_000L, 1_000L), waits)
		assertEquals(PackEdition.MP3.value, installedEdition())
	}

	@Test
	fun tenSecondsWithoutAConnectionContinueTheEdition() {
		serveEditionWithOutage(outageMs = 10_000)
		val result = Recorder()

		env.finish(download(result))

		assertNull("${result.error}", result.error)
		assertEquals(setOf(EDITION), requested.toSet())
		assertEquals("1 1 1 s1.wav\n", File(result.installedFolder!!, "keySound").readText())
		assertNull(ranges.first())
		assertEquals("what was received is kept", listOf("bytes=${editionZip().size / 2}-"), ranges.drop(1).distinct())
		assertEquals(listOf(1_000L, 2_000L, 4_000L, 5_000L), waits)
		assertEquals(PackEdition.MP3.value, installedEdition())
	}

	/** The original would need the same connection, and three times the data. */
	@Test
	fun aConnectionThatStaysLostFailsWithoutAskingForTheOriginal() {
		serveEditionWithOutage(outageMs = Long.MAX_VALUE)
		val result = Recorder()

		env.finish(download(result))

		assertEquals(setOf(EDITION), requested.toSet())
		assertTrue("${result.error}", result.error is IOException)
		assertNull(result.installedFolder)
		assertEquals("$waits", 60_000L, waits.sum())
		assertEquals("$waits", 5_000L, waits.max())
		assertEquals(emptyList<String>(), env.workspaceContents())
		assertEquals(
			listOf(mapOf("result" to "failure", "import_source" to "store", "error_type" to "network")),
			sink.events.map { it.parameters },
		)
	}

	@Test
	fun aRefusalAfterABrokenConnectionReplacesTheEditionWithTheOriginal() = assertOriginalAfterRefusal(403)

	@Test
	fun aServerErrorIsNotWaitedForAndReplacesTheEditionWithTheOriginal() = assertOriginalAfterRefusal(503)

	private fun assertOriginalAfterRefusal(status: Int) {
		serveEditionWithOutage(outageMs = 0, refusal = status)
		val result = Recorder()

		env.finish(download(result))

		assertNull("${result.error}", result.error)
		assertEquals(expectedHashes("Original"), contentHashes(result.installedFolder!!))
		assertEquals(listOf(EDITION, EDITION, ORIGINAL), requested)
		assertEquals("only the broken connection was waited for", listOf(1_000L), waits)
		assertEquals(listOf("pack"), env.workspaceContents())
		assertEquals(PackEdition.ORIGINAL_AFTER_MP3.value, installedEdition())
	}

	@Test
	fun missingEditionIsAnAnswerNotAFailure() {
		val result = Recorder()

		// Nothing is served at the edition's address, so the server answers 404.
		env.finish(download(result))

		assertNull(result.error)
		assertEquals(emptyList<Long>(), waits)
		assertEquals(listOf(ORIGINAL), requested)
		assertEquals(PackEdition.ORIGINAL.value, installedEdition())
	}

	@Test
	fun cancellingWhileTheEditionWaitsToRetryDoesNotStartTheOriginal() {
		serveEdition(cuts = Int.MAX_VALUE)
		val result = Recorder()
		val waiting = CountDownLatch(1)
		val scope = download(result, waitBeforeRetry = { waiting.countDown(); awaitCancellation() })
		assertTrue(waiting.await(10, TimeUnit.SECONDS))

		scope.cancel()
		env.finish(scope)

		assertNull(result.error)
		assertNull(result.installedFolder)
		assertEquals(listOf(EDITION), requested)
		assertEquals(emptyList<String>(), env.workspaceContents())
		assertEquals(listOf(mapOf("result" to "cancelled", "import_source" to "store")), sink.events.map { it.parameters })
	}

	@Test
	fun decodingShowsHowManySoundsAreDone() {
		val count = 12
		serveEdition(editionZip(count))
		val progress = Collections.synchronizedList(mutableListOf<Pair<Int, Int>>())
		val result = object : Recorder() {
			override fun onDecodeProgress(done: Int, total: Int) {
				progress += done to total
			}
		}

		env.finish(download(result))

		assertNull(result.error)
		assertEquals(count to count, progress.last())
		assertEquals("never goes back", progress.map { it.first }.sorted(), progress.map { it.first })
		assertEquals(setOf(count), progress.map { it.second }.toSet())
		val texts = env.notifyLog.map { it.second.text.orEmpty() }
		assertTrue("$texts", texts.any { it.endsWith(" $count / $count") })
	}

	@Test
	fun theOriginalShowsNoDecodingProgress() {
		val calls = AtomicInteger()
		val result = object : Recorder() {
			override fun onDecodeProgress(done: Int, total: Int) {
				calls.incrementAndGet()
			}
		}

		env.finish(download(result))

		assertNull(result.error)
		assertEquals(0, calls.get())
	}

	@Test
	fun usageSaysWhichEditionWasInstalledAndTheTimesInBucketsOnly() {
		serveEdition()
		env.finish(download { folder, interrupted, progress ->
			clock.addAndGet(12_345_678_901L)
			expandWithFakeDecoder(folder, interrupted, progress)
		})
		// The decoding of an edition that failed is not the installed pack's.
		env.finish(download { _, _, _ ->
			clock.addAndGet(12_345_678_901L)
			throw IOException("ENOSPC (No space left on device)")
		})

		val common = mapOf("result" to "success", "import_source" to "store", "receive_bucket" to "lt_1s")
		assertEquals(
			listOf(
				common + mapOf("edition" to "mp3", "decode_bucket" to "10s_30s"),
				common + mapOf("edition" to "original_after_mp3"),
			),
			sink.events.map { it.parameters },
		)
	}

	@Test
	fun receivingTimeCountsTheWaitsOfAnEditionThatFailed() {
		serveEditionWithOutage(outageMs = 7_000, refusal = 503)

		env.finish(download())

		// 1 + 2 + 4 seconds of waiting before the server refused and the original was asked for.
		assertEquals("3s_10s", sink.events.single().parameters[UsageParam.RECEIVE_BUCKET])
	}

	@Test
	fun anAppKilledWhileDecodingShowsNoPackAndTheNextStartRemovesWhatIsLeft() {
		serveEdition()
		val killed = File(env.root, "killed")
		env.finish(download { folder, interrupted, progress ->
			// What storage holds when the process dies here: part of a pack.
			val half = File(folder, "sounds/half.wav").apply { writeBytes(ByteArray(10)) }
			env.workspace.copyRecursively(killed)
			half.delete()
			expandWithFakeDecoder(folder, interrupted, progress)
		})

		assertTrue(killed.walkTopDown().any { it.name == "half.wav" })
		assertTrue("only staging is there", killed.listFiles()!!.all(PackStaging::isStagingFolder))
		PackStaging.setAsideLeftovers(killed).forEach { it.deleteRecursively() }
		assertEquals(emptyList<String>(), killed.list()!!.toList())
	}

	private companion object {
		const val EDITION = "edition"
		const val EDITION_PATH = "/variants/mp3-192k/pack.zip"
		const val ORIGINAL = "original"
	}
}
