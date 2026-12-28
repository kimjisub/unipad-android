package com.kimjisub.launchpad.tool

import com.kimjisub.launchpad.api.BaseApiService
import com.kimjisub.launchpad.api.file.FileApi
import com.kimjisub.launchpad.audio.OboeAudioEngine.DecodedAudio
import com.kimjisub.launchpad.audio.readPcm16Wave
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.contentHashes
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.expectedHashes
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packFiles
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packZip
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Recorder
import com.kimjisub.launchpad.unipack.Mp3EditionExpander
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** The smaller edition is tried first and the original received whenever it cannot become the pack. */
class UniPackSmallerEditionDownloadTest {
	private val env = PackInstallTestEnv()
	private lateinit var server: HttpServer
	private lateinit var baseUrl: String
	private val requested: MutableList<String> = Collections.synchronizedList(mutableListOf())

	private val original get() = baseUrl + "store/pack.zip"
	private val edition get() = baseUrl + "variants/mp3-192k/pack.zip"

	private val editionZip = packZip("Edition", files = packFiles("Edition") - "sounds/a.wav" - "keySound" + mapOf(
		"keySound" to "1 1 1 a.mp3\n".toByteArray(),
		"sounds/a.mp3" to byteArrayOf(1, 2, 3),
	))
	private val decodedSound = DecodedAudio(ShortArray(200) { it.toShort() }, 100, 2, 44_100)

	@Before
	fun setUp() {
		env.setUp()
		server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		baseUrl = "http://127.0.0.1:${server.address.port}/"
		every { FileApi.service } returns BaseApiService.createRetrofitService(baseUrl, FileApi.FileService::class.java)
		server.start()
	}

	@After
	fun tearDown() {
		if (::server.isInitialized) server.stop(0)
		env.tearDown()
	}

	private fun serve(path: String, status: Int, bytes: ByteArray) {
		server.createContext(path) { exchange ->
			requested += exchange.requestURI.path
			exchange.sendResponseHeaders(status, bytes.size.toLong())
			exchange.responseBody.use { it.write(bytes) }
		}
	}

	private fun download(
		result: Recorder,
		expand: (File, () -> Boolean) -> Unit = { folder, interrupted ->
			Mp3EditionExpander { _, _ -> decodedSound }.expand(folder, interrupted)
		},
	): CoroutineScope = env.download(original, result, smallerEdition = { if (it == original) edition else null }, expandEdition = expand)

	@Test
	fun editionIsReceivedAndStoredWithWaveSoundsInsteadOfTheOriginal() {
		serve("/variants/mp3-192k/pack.zip", 200, editionZip)
		serve("/store/pack.zip", 200, packZip("Original"))
		val result = Recorder()

		env.finish(download(result))

		assertNull(result.error)
		val folder = result.installedFolder!!
		assertEquals("1 1 1 a.wav\n", File(folder, "keySound").readText())
		assertFalse(File(folder, "sounds/a.mp3").exists())
		assertArrayEquals(decodedSound.pcm, readPcm16Wave(File(folder, "sounds/a.wav"), { false })!!.pcm)
		assertEquals(listOf("/variants/mp3-192k/pack.zip"), requested)
		assertEquals(listOf("pack"), env.workspaceContents())
	}

	@Test
	fun missingEditionFallsBackToTheOriginal() {
		serve("/variants/mp3-192k/pack.zip", 404, "Not found".toByteArray())
		serve("/store/pack.zip", 200, packZip("Original"))
		val result = Recorder()

		env.finish(download(result))

		assertNull(result.error)
		assertEquals(expectedHashes("Original"), contentHashes(result.installedFolder!!))
		assertEquals(listOf("/variants/mp3-192k/pack.zip", "/store/pack.zip"), requested)
		assertEquals(listOf("pack"), env.workspaceContents())
	}

	@Test
	fun brokenEditionTransferIsNotTriedAgainAndTheOriginalIsReceived() {
		server.createContext("/variants/mp3-192k/pack.zip") { exchange ->
			requested += exchange.requestURI.path
			// Announces the whole archive, sends half and closes: a broken connection.
			exchange.sendResponseHeaders(200, editionZip.size.toLong())
			runCatching { exchange.responseBody.write(editionZip, 0, editionZip.size / 2) }
			runCatching { exchange.close() }
		}
		serve("/store/pack.zip", 200, packZip("Original"))
		val result = Recorder()

		env.finish(download(result))

		assertNull(result.error)
		assertEquals(expectedHashes("Original"), contentHashes(result.installedFolder!!))
		assertEquals(listOf("/variants/mp3-192k/pack.zip", "/store/pack.zip"), requested)
	}

	@Test
	fun editionThatCannotBeDecodedLeavesNothingAndInstallsTheOriginal() {
		serve("/variants/mp3-192k/pack.zip", 200, editionZip)
		serve("/store/pack.zip", 200, packZip("Original"))
		val failures = listOf<(File, () -> Boolean) -> Unit>(
			{ folder, interrupted -> Mp3EditionExpander { _, _ -> null }.expand(folder, interrupted) },
			// A full storage while a WAVE file is written, after a part of the pack was decoded.
			{ folder, _ ->
				File(folder, "sounds/half.wav").writeBytes(ByteArray(10))
				throw IOException("ENOSPC (No space left on device)")
			},
			{ _, _ -> throw OutOfMemoryError("one long sound") },
		)

		for ((index, failure) in failures.withIndex()) {
			requested.clear()
			val result = Recorder()
			env.finish(download(result, failure))

			assertNull("$index: ${result.error}", result.error)
			val folder = result.installedFolder!!
			assertEquals("$index", expectedHashes("Original"), contentHashes(folder))
			assertEquals("$index", listOf("/variants/mp3-192k/pack.zip", "/store/pack.zip"), requested)
			folder.deleteRecursively()
			assertEquals("$index: nothing half-decoded is left", emptyList<String>(), env.workspaceContents())
		}
	}

	@Test
	fun cancellingWhileDecodingDoesNotStartTheOriginal() {
		serve("/variants/mp3-192k/pack.zip", 200, editionZip)
		serve("/store/pack.zip", 200, packZip("Original"))
		val result = Recorder()
		lateinit var scope: CoroutineScope
		val assigned = CountDownLatch(1)
		var interruptedSeen = false
		scope = download(result) { folder, interrupted ->
			assigned.await(10, TimeUnit.SECONDS)
			scope.cancel()
			interruptedSeen = interrupted()
			Mp3EditionExpander { _, _ -> decodedSound }.expand(folder, interrupted)
		}
		assigned.countDown()

		env.finish(scope)

		assertTrue(interruptedSeen)
		assertNull(result.error)
		assertNull(result.installedFolder)
		assertEquals(listOf("/variants/mp3-192k/pack.zip"), requested)
		assertEquals(emptyList<String>(), env.workspaceContents())
	}
}
