package com.kimjisub.launchpad.analytics

import com.kimjisub.launchpad.tool.UniPackDownloader
import com.kimjisub.launchpad.tool.UniPackImporter
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.zip.ZipException
import net.lingala.zip4j.exception.ZipException as Zip4jException
import javax.net.ssl.SSLHandshakeException

class UsageAnalyticsTest {

	private val sink = RecordingUsageSink()

	private fun importEvent(source: String, result: String, error: String? = null) = sink.pack(
		UsageEvent.PACK_IMPORT,
		*listOfNotNull(
			UsageParam.RESULT to result,
			UsageParam.IMPORT_SOURCE to source,
			error?.let { UsageParam.ERROR_TYPE to it },
		).toTypedArray(),
	)

	@Test
	fun successIsSentOnceWithItsSource() {
		val report = sink.analytics.packImport(PackImportSource.STORE)
		report.succeeded()
		assertEquals(listOf(importEvent("store", "success")), sink.events)
	}

	@Test
	fun onlyTheFirstOutcomeOfOneImportIsSent() {
		val report = sink.analytics.packImport(PackImportSource.STORE)
		report.succeeded()
		report.cancelled()
		report.failed(UsageErrorType.NETWORK)
		report.failed(IOException("late"))
		report.succeeded()
		assertEquals(listOf(importEvent("store", "success")), sink.events)

		val other = sink.analytics.packImport(PackImportSource.STORE)
		other.cancelled()
		other.failed(IOException("after cancel"))
		assertEquals(importEvent("store", "cancelled"), sink.events.last())
		assertEquals(2, sink.events.size)
	}

	@Test
	fun aCancelledCoroutineIsACancellationNotAFailure() {
		sink.analytics.packImport(PackImportSource.FILE).failed(CancellationException("scope closed"))
		assertEquals(listOf(importEvent("file", "cancelled")), sink.events)
	}

	@Test
	fun eachImportAttemptReportsIndependently() {
		sink.analytics.packImport(PackImportSource.FILE).succeeded()
		sink.analytics.packImport(PackImportSource.FILE).succeeded()
		assertEquals(2, sink.named(UsageEvent.PACK_IMPORT).size)
	}

	@Test
	fun failuresAreClassifiedIntoTheFixedCategories() {
		val cases = listOf(
			UniPackImporter.UniPackCriticalErrorException("info missing") to UsageErrorType.INVALID_PACK,
			UniPackDownloader.UniPackCriticalErrorException("info missing") to UsageErrorType.INVALID_PACK,
			ZipException("invalid entry size") to UsageErrorType.CORRUPT_ARCHIVE,
			Zip4jException("Zip headers not found. Probably not a zip file") to UsageErrorType.CORRUPT_ARCHIVE,
			UniPackDownloader.HttpStatusException(404, "HTTP 404") to UsageErrorType.NOT_FOUND,
			UniPackDownloader.HttpStatusException(500, "HTTP 500") to UsageErrorType.SERVER,
			UniPackDownloader.HttpStatusException(403, "Empty response body (HTTP 403)") to UsageErrorType.SERVER,
			UnknownHostException("api.unipad.io") to UsageErrorType.NETWORK,
			ConnectException("refused") to UsageErrorType.NETWORK,
			SocketTimeoutException("timeout") to UsageErrorType.NETWORK,
			SSLHandshakeException("handshake") to UsageErrorType.NETWORK,
			FileNotFoundException("/x/y (Permission denied)") to UsageErrorType.FILE_ACCESS,
			SecurityException("no permission") to UsageErrorType.FILE_ACCESS,
			IOException("Could not open /x for writing") to UsageErrorType.FILE_ACCESS,
			IOException("write failed: ENOSPC (No space left on device)") to UsageErrorType.STORAGE,
			IOException("copy failed", IOException("write failed: ENOSPC (No space left on device)")) to UsageErrorType.STORAGE,
			IllegalStateException("boom") to UsageErrorType.UNKNOWN,
		)
		for ((error, expected) in cases) {
			assertEquals("$error", expected, UsageErrorType.classify(error))
		}
	}

	@Test
	fun failureEventsCarryTheCategoryAndNeverTheErrorText() {
		sink.analytics.packImport(PackImportSource.FILE)
			.failed(IOException("/storage/emulated/0/Download/Secret Pack.zip: token=abc123"))

		val event = sink.events.single()
		assertEquals(importEvent("file", "failure", "file_access"), event)
		assertTrue(event.toString(), "Secret" !in event.toString() && "abc123" !in event.toString())
	}

	@Test
	fun everyEventParameterIsFromTheAllowedVocabulary() {
		val values = mutableSetOf<String>()
		UsageResult.entries.mapTo(values) { it.value }
		PackImportSource.entries.mapTo(values) { it.value }
		PlayTrigger.entries.mapTo(values) { it.value }
		UsageErrorType.entries.mapTo(values) { it.value }
		ScreenOrientation.entries.mapTo(values) { it.value }
		ScreenShortSide.entries.mapTo(values) { it.value }
		WindowMode.entries.mapTo(values) { it.value }
		InputSource.entries.mapTo(values) { it.value }
		PackEdition.entries.mapTo(values) { it.value }

		sink.analytics.packImport(PackImportSource.STORE).succeeded(PackEdition.MP3, receiveNanos = 2_000_000_000L, decodeNanos = 12_345_678_901L)
		assertEquals(
			mapOf("result" to "success", "import_source" to "store", "edition" to "mp3", "receive_bucket" to "1s_3s", "decode_bucket" to "10s_30s"),
			sink.events.single().parameters,
		)

		sink.analytics.packImport(PackImportSource.STORE).failed(UsageErrorType.NOT_FOUND)
		for (source in InputSource.entries) {
			val session = sink.analytics.newPlaySession()
			session.screenLayoutChanged(ScreenLayout.of(1_280, 800, true))
			session.loadStarted(); session.loadSucceeded(); session.playTriggered(PlayTrigger.PAD, source); session.ended()
		}
		assertEquals(listOf("screen", "midi"), sink.named(UsageEvent.PLAY_FIRST_INPUT).map { it.parameters[UsageParam.INPUT_SOURCE] })

		for (event in sink.events) {
			assertTrue("$event", event.parameters.keys.all { it in UsageParam.allowed })
			event.parameters.filterKeys { !it.endsWith("_bucket") }.values.forEach { assertTrue("$it in $event", it in values) }
		}
		assertEquals(
			setOf(
				"result", "import_source", "error_type", "duration_bucket", "trigger",
				"orientation", "screen_short_side", "window_mode", "input_source",
				"edition", "receive_bucket", "decode_bucket",
			),
			UsageParam.allowed,
		)
	}

	@Test
	fun aFailingSinkDoesNotBreakTheFeatureThatReports() {
		val calls = mutableListOf<String>()
		val analytics = UsageAnalytics { name, _ ->
			calls += name
			throw IllegalStateException("Firebase is not initialised")
		}

		analytics.packImport(PackImportSource.FILE).succeeded()
		val session = analytics.newPlaySession()
		session.loadStarted()
		session.loadSucceeded()
		session.playTriggered(PlayTrigger.PAD, InputSource.SCREEN)
		session.ended()

		assertEquals(listOf(UsageEvent.PACK_IMPORT, UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_FIRST_INPUT, UsageEvent.PLAY_END), calls)
	}

	@Test
	fun eventNamesMatchTheIosApp() {
		assertEquals(listOf("pack_import", "pack_load", "play_start", "play_end"),
			listOf(UsageEvent.PACK_IMPORT, UsageEvent.PACK_LOAD, UsageEvent.PLAY_START, UsageEvent.PLAY_END))
	}
}
