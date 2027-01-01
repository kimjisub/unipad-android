package com.kimjisub.launchpad.diagnostics

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.ApplicationStartInfo
import android.content.Context
import android.content.SharedPreferences
import com.google.firebase.crashlytics.CustomKeysAndValues
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.kimjisub.launchpad.tool.FirebaseServices
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

// All framework calls are mocked; these JVM tests do not run on an Android OS.
@SuppressLint("NewApi")
class SystemExitReporterTest {
	private val context = mockk<Context>()
	private val manager = mockk<ActivityManager>()
	private val preferences = mockk<SharedPreferences>()
	private val editor = mockk<SharedPreferences.Editor>()
	private val crashlytics = mockk<FirebaseCrashlytics>(relaxed = true)
	private var checkpoint: Long? = null
	private var pendingCheckpoint = 0L
	private var history = emptyList<ApplicationExitInfo>()
	private var starts = emptyList<ApplicationStartInfo>()
	private var backgroundScreen: String? = null
	private var backgroundProcessStartedAt = 0L
	private var backgroundBinders = -1
	private val foreground = mutableMapOf<String, Any>()
	private val pendingRemovals = mutableListOf<String>()

	@Before fun setUp() {
		mockkStatic(ActivityManager::class)
		mockkObject(FirebaseServices)
		every { ActivityManager.isLowMemoryKillReportSupported() } returns true
		every { FirebaseServices.crashlytics() } returns crashlytics
		every { context.packageName } returns "com.example.app"
		every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns preferences
		every { context.getSystemService(ActivityManager::class.java) } returns manager
		every { manager.getHistoricalProcessExitReasons("com.example.app", 0, 0) } answers { history }
		every { manager.getHistoricalProcessStartReasons(0) } answers { starts }
		every { preferences.contains("last_processed_timestamp") } answers { checkpoint != null }
		every { preferences.getLong("last_processed_timestamp", 0) } answers { checkpoint ?: 0 }
		every { preferences.getString("background_screen", null) } answers { backgroundScreen }
		every { preferences.getString("process_starts", null) } returns null
		every { preferences.getBoolean("background_pack_open", false) } returns true
		every { preferences.getLong("background_since", 0) } returns 12
		every { preferences.getInt("background_pid", 0) } returns EXIT_PID
		every { preferences.getLong("background_process_started_at", 0) } answers { backgroundProcessStartedAt }
		every { preferences.getInt("background_local_binders", -1) } answers { backgroundBinders }
		every { preferences.contains(match { it != "last_processed_timestamp" }) } answers { firstArg<String>() in foreground }
		every { preferences.getString("foreground_screen", null) } answers { foreground["foreground_screen"] as String? }
		every { preferences.getBoolean("foreground_pack_open", false) } answers { foreground["foreground_pack_open"] as Boolean? ?: false }
		for (key in listOf("foreground_since", "process_started_at", "transfer_since", "store_downloads_since")) {
			every { preferences.getLong(key, 0) } answers { foreground[key] as Long? ?: 0L }
		}
		for (key in listOf("foreground_pid", "process_started_pid", "transfer_done", "transfer_total", "transfer_pid",
			"store_downloads_running", "store_downloads_pid")) {
			every { preferences.getInt(key, 0) } answers { foreground[key] as Int? ?: 0 }
		}
		every { preferences.edit() } returns editor
		every { editor.putLong("last_processed_timestamp", any()) } answers {
			pendingCheckpoint = secondArg()
			editor
		}
		every { editor.remove(any()) } answers { pendingRemovals += firstArg<String>(); editor }
		every { editor.commit() } answers {
			checkpoint = pendingCheckpoint
			pendingRemovals.forEach(foreground::remove)
			pendingRemovals.clear()
			true
		}
	}

	@After fun tearDown() {
		unmockkStatic(ActivityManager::class)
		unmockkObject(FirebaseServices)
	}

	@Test fun firstCollectionPersistsBaselineWithoutReportingOldExits() {
		history = listOf(exit(3, 20))
		val before = System.currentTimeMillis()
		SystemExitReporter.collect(context)
		assertTrue(checkpoint!! >= before)
		verify(exactly = 0) { crashlytics.recordException(any<Throwable>(), any<CustomKeysAndValues>()) }
	}

	@Test fun exitsSkippedWhileRecordingWasOffAreNeverReported() {
		checkpoint = 10
		history = listOf(exit(3, 11), exit(4, 12))
		SystemExitReporter.skipUnreported(context)
		SystemExitReporter.collect(context)
		verify(exactly = 0) { crashlytics.recordException(any<Throwable>(), any<CustomKeysAndValues>()) }
	}

	@Test fun reopeningDoesNotReportTheSameSystemExitTwice() {
		checkpoint = 10
		history = listOf(exit(3, 11), exit(4, 12))
		SystemExitReporter.collect(context)
		SystemExitReporter.collect(context)
		assertEquals(12L, checkpoint)
		verify(exactly = 1) { crashlytics.recordException(any<Throwable>(), any<CustomKeysAndValues>()) }
		verify(exactly = 0) { history[0].traceInputStream }
	}

	@Test fun eachCauseUsesADistinctExceptionTypeAndAtMostFiveAreRecorded() {
		checkpoint = 10
		history = listOf(exit(3, 11), exit(7, 12), exit(9, 13), exit(14, 14),
			exit(13, 15, "MemoryLimiter:AnonSwap"), exit(3, 16))
		val exceptionTypes = mutableListOf<String>()
		every { crashlytics.recordException(any<Throwable>(), any<CustomKeysAndValues>()) } answers {
			exceptionTypes += firstArg<Throwable>().javaClass.simpleName
		}
		SystemExitReporter.collect(context)
		assertEquals(5, exceptionTypes.size)
		assertEquals(5, exceptionTypes.toSet().size)
		assertEquals(16L, checkpoint)
	}

	@Test fun anrIsReportedInItsOwnGroupWithTheSystemReason() {
		checkpoint = 10
		backgroundScreen = "PlayActivity"
		val reason = "bg anr: Broadcast of Intent { act=com.google.android.c2dm.intent.RECEIVE " +
			"dat=content://x/" + "y".repeat(2000) + " }"
		history = listOf(exit(6, 20, reason, importance = 400), exit(3, 21))
		val errors = mutableListOf<Throwable>()
		val keys = mutableListOf<CustomKeysAndValues>()
		every { crashlytics.recordException(capture(errors), capture(keys)) } returns Unit
		SystemExitReporter.collect(context)
		assertEquals(listOf("LowMemoryExit", "AnrReasonExit"), errors.map { it.javaClass.simpleName })
		val values = keys[1].values()
		assertEquals("6", values["exit_reason"])
		assertEquals("bg anr: Broadcast of Intent { act=com.google.android.c2dm.intent.RECEIVE <redacted> }",
			values["exit_description"])
		assertEquals("400", values["exit_importance"])
		assertEquals("PlayActivity", values["exit_last_screen"])
		assertEquals("8", values["exit_background_ms"])
		assertEquals(21L, checkpoint)
		verify(exactly = 0) { history[0].traceInputStream }
	}

	@Test fun nativeCrashIsReportedFirstInItsOwnGroupWithTheCrashingThreadFrames() {
		checkpoint = 10
		val tombstone = protoMessage {
			varint(6, 30)
			bytes(10, protoMessage { varint(1, 11); string(2, "SIGSEGV"); varint(3, 2); string(4, "SEGV_ACCERR") })
			string(14, "secret abort message")
			bytes(16, protoMessage {
				varint(1, 30)
				bytes(2, protoMessage {
					bytes(4, protoMessage {
						varint(1, 0x2b4f10); string(4, "android::uirenderer::RenderNode::prepareTreeImpl")
						varint(5, 120); string(6, "/system/lib64/libhwui.so"); string(8, "9f3c2a1b7d5e4c60")
					})
				})
			})
		}
		val native = exit(5, 20)
		every { native.traceInputStream } returns ByteArrayInputStream(tombstone)
		history = listOf(exit(3, 21), native)
		val errors = mutableListOf<Throwable>()
		val keys = mutableListOf<CustomKeysAndValues>()
		every { crashlytics.recordException(capture(errors), capture(keys)) } returns Unit
		SystemExitReporter.collect(context, sdkInt = 31)
		assertEquals(listOf("NativeCrashExit", "LowMemoryExit"), errors.map { it.javaClass.simpleName })
		val values = keys[0].values()
		assertEquals("5", values["exit_reason"])
		assertEquals("frames", values["native_trace"])
		assertEquals("SIGSEGV(11) SEGV_ACCERR(2)", values["native_signal"])
		assertEquals("#00 libhwui.so 0x2b4f10 (android::uirenderer::RenderNode::prepareTreeImpl+120)", values["native_frames"])
		assertEquals("libhwui.so:9f3c2a1b7d5e4c60", values["native_build_ids"])
		assertFalse(values.values.any { it.contains("secret") })
		assertFalse("native_trace" in keys[1].values())
		assertEquals(21L, checkpoint)
	}

	@Test fun nativeCrashOnAndroid11IsReportedWithoutReadingARecord() {
		checkpoint = 10
		history = listOf(exit(5, 20))
		val keys = slot<CustomKeysAndValues>()
		every { crashlytics.recordException(any<Throwable>(), capture(keys)) } returns Unit
		SystemExitReporter.collect(context, sdkInt = 30)
		assertEquals("none", keys.captured.values()["native_trace"])
		assertEquals("", keys.captured.values()["native_frames"])
		verify(exactly = 0) { history[0].traceInputStream }
	}

	@Test fun unreadableNativeCrashRecordStillReportsTheExit() {
		checkpoint = 10
		val failing = exit(5, 20)
		every { failing.traceInputStream } throws IOException("gone")
		val broken = exit(5, 21)
		every { broken.traceInputStream } returns ByteArrayInputStream(byteArrayOf(0x0b))
		val missing = exit(5, 22)
		every { missing.traceInputStream } returns null
		history = listOf(failing, broken, missing)
		val keys = mutableListOf<CustomKeysAndValues>()
		every { crashlytics.recordException(any<Throwable>(), capture(keys)) } returns Unit
		SystemExitReporter.collect(context, sdkInt = 35)
		assertEquals(listOf("none", "unreadable", "unreadable"), keys.map { it.values()["native_trace"] })
		assertEquals(22L, checkpoint)
	}

	@Test fun backgroundExitCarriesTheScreenTheAppLeft() {
		checkpoint = 10
		backgroundScreen = "PlayActivity"
		history = listOf(exit(14, 20, importance = 400))
		val keys = slot<CustomKeysAndValues>()
		every { crashlytics.recordException(any<Throwable>(), capture(keys)) } returns Unit
		SystemExitReporter.collect(context)
		val values = keys.captured.values()
		assertEquals("PlayActivity", values["exit_last_screen"])
		assertEquals("true", values["exit_pack_open"])
		assertEquals("8", values["exit_background_ms"])
	}

	@Test fun freezerExitCarriesTheProcessAgeAndBinderObjectsWhenTheAppLeft() {
		backgroundScreen = "MainActivity"
		backgroundProcessStartedAt = 5
		backgroundBinders = 900
		val values = reportedKeys(400, reason = 14)
		assertEquals("7", values["exit_background_process_ms"])
		assertEquals("900", values["exit_background_binders"])
	}

	@Test fun backgroundExitWithoutAUsableProcessStartOrBinderObjectsCarriesNeither() {
		backgroundScreen = "MainActivity"
		for (startedAt in listOf(0L, 13L)) {
			backgroundProcessStartedAt = startedAt
			val values = reportedKeys(400, reason = 14)
			assertEquals("8", values["exit_background_ms"])
			assertFalse("exit_background_process_ms" in values)
			assertFalse("exit_background_binders" in values)
		}
	}

	@Test fun perceptibleLowMemoryExitIsReportedWithTheScreenTheAppLeft() {
		checkpoint = 10
		backgroundScreen = "PlayActivity"
		history = listOf(exit(3, 20, importance = 230))
		val error = slot<Throwable>()
		val keys = slot<CustomKeysAndValues>()
		every { crashlytics.recordException(capture(error), capture(keys)) } returns Unit
		SystemExitReporter.collect(context)
		assertEquals("LowMemoryExit", error.captured.javaClass.simpleName)
		val values = keys.captured.values()
		assertEquals("PlayActivity", values["exit_last_screen"])
		assertEquals("true", values["exit_pack_open"])
		assertEquals("8", values["exit_background_ms"])
	}

	@Test fun exitInFrontCarriesNoLeftScreen() {
		checkpoint = 10
		backgroundScreen = "PlayActivity"
		history = listOf(exit(14, 20))
		val keys = slot<CustomKeysAndValues>()
		every { crashlytics.recordException(any<Throwable>(), capture(keys)) } returns Unit
		SystemExitReporter.collect(context)
		assertFalse("exit_last_screen" in keys.captured.values())
	}

	@Test fun anExitAfterLeavingATransferCarriesHowFarItHadGot() {
		checkpoint = 10
		backgroundScreen = "TransferActivity"
		history = listOf(exit(9, 20, "excessive cpu 190070 during 300135 dur=233808 limit=25", importance = 400))
		val keys = slot<CustomKeysAndValues>()
		every { crashlytics.recordException(any<Throwable>(), capture(keys)) } returns Unit

		SystemExitReporter.collect(context)
		assertFalse("exit_transfer_done" in keys.captured.values())

		foreground.putAll(mapOf("transfer_done" to 3, "transfer_total" to 10, "transfer_since" to 12L, "transfer_pid" to EXIT_PID))
		checkpoint = 10
		SystemExitReporter.collect(context)
		val values = keys.captured.values()
		assertEquals("TransferActivity", values["exit_last_screen"])
		assertEquals("3", values["exit_transfer_done"])
		assertEquals("10", values["exit_transfer_total"])
	}

	@Test fun aTransferRecordIsDroppedOnceAnotherProcessHasReportedItsExit() {
		val record = mapOf("transfer_done" to 3, "transfer_total" to 10, "transfer_since" to 12L, "transfer_pid" to EXIT_PID)
		checkpoint = 10
		history = listOf(exit(9, 20, "excessive cpu 190070 during 300135 dur=233808 limit=25", importance = 400))
		foreground.putAll(record)

		// The process that left the transfer still runs: its record stays.
		SystemExitReporter.collect(context, pid = EXIT_PID)
		assertEquals(record, foreground.filterKeys { it.startsWith("transfer_") })

		// A later process reports the exit, then drops the record so a reused pid cannot match it.
		val keys = slot<CustomKeysAndValues>()
		every { crashlytics.recordException(any<Throwable>(), capture(keys)) } returns Unit
		checkpoint = 10
		SystemExitReporter.collect(context, pid = EXIT_PID + 1)
		assertEquals("3", keys.captured.values()["exit_transfer_done"])
		assertEquals(emptyMap<String, Any>(), foreground.filterKeys { it.startsWith("transfer_") })

		checkpoint = 10
		SystemExitReporter.collect(context, pid = EXIT_PID + 1)
		assertFalse("exit_transfer_done" in keys.captured.values())
	}

	@Test fun anExitDuringStoreDownloadsCarriesTheirCountUntilAnotherProcessReportedIt() {
		val record = mapOf("store_downloads_running" to 2, "store_downloads_since" to 12L, "store_downloads_pid" to EXIT_PID)
		history = listOf(exit(9, 20, "excessive cpu 79100 during 300000 dur=779000 limit=10", importance = 400))
		val keys = slot<CustomKeysAndValues>()
		every { crashlytics.recordException(any<Throwable>(), capture(keys)) } returns Unit
		fun collect(pid: Int): Map<String, String> {
			checkpoint = 10
			SystemExitReporter.collect(context, pid = pid)
			return keys.captured.values()
		}
		assertFalse("exit_store_downloads" in collect(EXIT_PID + 1))

		foreground.putAll(record)
		// The process that left the downloads still runs: its record stays.
		collect(EXIT_PID)
		assertEquals(record, foreground.filterKeys { it.startsWith("store_downloads_") })

		assertEquals("2", collect(EXIT_PID + 1)["exit_store_downloads"])
		assertEquals(emptyMap<String, Any>(), foreground.filterKeys { it.startsWith("store_downloads_") })
		assertFalse("exit_store_downloads" in collect(EXIT_PID + 1))
	}

	private fun savedForeground() {
		foreground.putAll(mapOf("foreground_screen" to "MainActivity", "foreground_pack_open" to false,
			"foreground_since" to 14L, "foreground_pid" to EXIT_PID,
			"process_started_at" to 11L, "process_started_pid" to EXIT_PID))
	}

	private fun reportedKeys(importance: Int = 100, reason: Int = 3): Map<String, String> {
		checkpoint = 10
		history = listOf(exit(reason, 20, importance = importance))
		val keys = slot<CustomKeysAndValues>()
		every { crashlytics.recordException(any<Throwable>(), capture(keys)) } returns Unit
		SystemExitReporter.collect(context)
		return keys.captured.values()
	}

	@Test fun foregroundLowMemoryExitCarriesItsOwnScreenAndElapsedTimes() {
		savedForeground()
		backgroundScreen = "PlayActivity"
		for (importance in listOf(100, 200)) {
			val values = reportedKeys(importance)
			assertEquals("MainActivity", values["exit_foreground_screen"])
			assertEquals("false", values["exit_foreground_pack_open"])
			assertEquals("6", values["exit_foreground_ms"])
			assertEquals("9", values["exit_process_ms"])
			assertFalse("exit_last_screen" in values)
			assertFalse("exit_background_ms" in values)
		}
	}

	@Test fun foregroundContextNeverGuessesMissingMismatchedOrFutureRecords() {
		val invalid = mapOf<String, Any>("foreground_pid" to 8, "process_started_pid" to 8,
			"foreground_since" to 21L, "process_started_at" to 21L)
		for ((key, value) in invalid) {
			savedForeground()
			foreground[key] = value
			assertNoForegroundKeys(reportedKeys())
		}
		savedForeground()
		for (key in foreground.keys.toList()) {
			savedForeground()
			foreground.remove(key)
			assertNoForegroundKeys(reportedKeys())
		}
		foreground.clear()
		assertNoForegroundKeys(reportedKeys())
	}

	@Test fun backgroundExitKeepsItsExistingKeysEvenWithAStoredForegroundScreen() {
		savedForeground()
		backgroundScreen = "PlayActivity"
		val values = reportedKeys(230)
		assertEquals("PlayActivity", values["exit_last_screen"])
		assertEquals("true", values["exit_pack_open"])
		assertEquals("8", values["exit_background_ms"])
		assertNoForegroundKeys(values)
	}

	private fun assertNoForegroundKeys(values: Map<String, String>) {
		assertFalse(values.keys.any { it.startsWith("exit_foreground_") || it == "exit_process_ms" })
	}

	@Test fun exitOnAndroid15CarriesHowTheSystemStartedItsProcess() {
		// The system leaves a new process's pid out of its start record; only an activity opened in a
		// process already running carries the pid, and that record says nothing of how the process started.
		starts = listOf(
			start(reason = 6, component = 1, state = 1, pid = EXIT_PID, forkedAtMs = null),
			start(reason = 6, component = 1, state = 2, forkedAtMs = 850),
			start(),
		)
		val values = reportedOn(36)
		assertEquals("job", values["exit_start_reason"])
		assertEquals("service", values["exit_start_component"])
		assertEquals("started", values["exit_start_state"])
		assertEquals("5", values["exit_start_age_ms"])

		// Android 15 has no start component to read, so the report leaves it out.
		starts = listOf(start())
		val android15 = reportedOn(35)
		verify(exactly = 0) { starts[0].startComponent }
		assertEquals("job", android15["exit_start_reason"])
		assertEquals("started", android15["exit_start_state"])
		assertFalse("exit_start_component" in android15)

		// The record's clock is not named by the system: a fork within the start on the other clock counts.
		starts = listOf(start(reason = 6, component = 1, state = 2, forkedAtMs = 5_250))
		val launched = reportedOn(37)
		assertEquals("launcher", launched["exit_start_reason"])
		assertEquals("activity", launched["exit_start_component"])
		assertEquals("first_frame_drawn", launched["exit_start_state"])
	}

	@Test fun exitStartIsLeftOutWithoutExactlyOneStartOfTheExitedProcess() {
		val cases = listOf(
			emptyList(),
			listOf(start(forkedAtMs = 899)),
			listOf(start(forkedAtMs = 1_301)),
			listOf(start(forkedAtMs = null)),
			listOf(start(processName = "com.example.app:other")),
			listOf(start(reason = 6), start(reason = 5, forkedAtMs = 5_100)),
		)
		for (case in cases) {
			starts = case
			assertNoStartKeys(reportedOn(35))
		}
		starts = listOf(start())
		// Without the exited process's own mark nothing tells which record is its start.
		assertNoStartKeys(reportedOn(35, marks = mark(pid = EXIT_PID + 2)))
		assertNoStartKeys(reportedOn(35, marks = null))
		// A mark of a process that started after the exit is not the exited process's.
		assertNoStartKeys(reportedOn(35, marks = mark(startedAt = 25)))
		// The pid is now the reporting process's own; its mark is not the exited process's.
		assertNoStartKeys(reportedOn(35, pid = EXIT_PID, marks = mark(pid = EXIT_PID)))
		// Unreadable marks leave the keys out rather than stopping the report.
		assertNoStartKeys(reportedOn(35, marks = "7,15,x;;1,2"))
	}

	@Test fun aReusedPidsOlderMarkIsNotTheExitedProcesssStart() {
		starts = listOf(start())
		checkpoint = 10
		// The process with this pid that exited at 500 left the mark; the one that exited at 1000 left none.
		history = listOf(exit(9, 1_000, "excessive binder traffic during cached", importance = 400), exit(10, 500))
		every { preferences.getString("process_starts", null) } returns mark(startedAt = 300)
		val keys = slot<CustomKeysAndValues>()
		every { crashlytics.recordException(any<Throwable>(), capture(keys)) } returns Unit
		SystemExitReporter.collect(context, sdkInt = 35, pid = EXIT_PID + 1, bootCount = { BOOT })
		assertNoStartKeys(keys.captured.values())

		every { preferences.getString("process_starts", null) } returns mark(startedAt = 450)
		checkpoint = 10
		SystemExitReporter.collect(context, sdkInt = 35, pid = EXIT_PID + 1, bootCount = { BOOT })
		assertEquals("job", keys.captured.values()["exit_start_reason"])
		assertEquals("550", keys.captured.values()["exit_start_age_ms"])
	}

	@Test fun aMarkFromAnotherBootIsNotTheExitedProcesssStart() {
		starts = listOf(start())
		// The clock since boot reads 0 here, so this boot began as the report runs: the exit at 20 came before it.
		assertEquals("job", reportedOn(35, marks = mark(boot = BOOT - 1))["exit_start_reason"])
		// After a reboot a new process can be given the pid of an earlier boot's process, and die before saving
		// its own mark; that mark is not its start.
		assertNoStartKeys(reportedOn(35, marks = mark(boot = BOOT - 1), exitAt = Long.MAX_VALUE / 2))
		assertNoStartKeys(reportedOn(35, marks = mark(boot = BOOT - 2)))
		// Without a boot count no mark can be placed in a boot.
		assertNoStartKeys(reportedOn(35, bootCount = -1))
		assertNoStartKeys(reportedOn(35, marks = mark(boot = -1)))
	}

	@Test fun exitStartIsNotReadBeforeAndroid15WithoutMarksOrWhenTheHistoryFails() {
		starts = listOf(start())
		assertNoStartKeys(reportedOn(34))
		assertNoStartKeys(reportedOn(35, marks = null))
		verify(exactly = 0) { manager.getHistoricalProcessStartReasons(any()) }

		every { manager.getHistoricalProcessStartReasons(any()) } throws SecurityException()
		assertNoStartKeys(reportedOn(35))
		assertEquals(20L, checkpoint)
	}

	@Test fun unknownStartValuesAreNamedByTheirNumber() {
		starts = listOf(start(reason = 40, component = 9, state = -1))
		val values = reportedOn(36)
		assertEquals("unknown_40", values["exit_start_reason"])
		assertEquals("unknown_9", values["exit_start_component"])
		assertEquals("unknown_-1", values["exit_start_state"])
	}

	@Test fun unavailableHistoryLeavesCheckpointForTheNextLaunch() {
		checkpoint = 10
		every { manager.getHistoricalProcessExitReasons(any(), any(), any()) } throws SecurityException()
		assertThrows(SecurityException::class.java) { SystemExitReporter.collect(context) }
		assertEquals(10L, checkpoint)
		verify(exactly = 0) { editor.commit() }
	}

	@Suppress("UNCHECKED_CAST")
	private fun CustomKeysAndValues.values() = CustomKeysAndValues::class.java
		.getDeclaredField("keysAndValues").apply { isAccessible = true }.get(this) as Map<String, String>

	private fun exit(reason: Int, timestamp: Long, description: String? = null, importance: Int = 100): ApplicationExitInfo {
		val info = mockk<ApplicationExitInfo>()
		every { info.reason } returns reason
		every { info.status } returns 0
		every { info.description } returns description
		every { info.importance } returns importance
		every { info.timestamp } returns timestamp
		every { info.pss } returns 4096
		every { info.rss } returns 8192
		every { info.pid } returns EXIT_PID
		every { info.processName } returns PROCESS
		return info
	}

	/** A start record as the system keeps it: a new process's record has no pid, only when it was forked. */
	private fun start(reason: Int = 5, component: Int = 4, state: Int = 0, processName: String = PROCESS,
		forkedAtMs: Long? = 1_100, pid: Int = 0): ApplicationStartInfo {
		val info = mockk<ApplicationStartInfo>()
		every { info.pid } returns pid
		every { info.processName } returns processName
		every { info.reason } returns reason
		every { info.startComponent } returns component
		every { info.startupState } returns state
		every { info.startupTimestamps } returns buildMap {
			put(ApplicationStartInfo.START_TIMESTAMP_LAUNCH, 800_000_000L)
			forkedAtMs?.let { put(ApplicationStartInfo.START_TIMESTAMP_FORK, it * 1_000_000 + 999_999) }
		}
		return info
	}

	/**
	 * The exited process's saved start: its pid, when it started on the exit records' clock, and its start
	 * from request to running on the uptime clock (1000 to 1200) and the elapsed clock (5000 to 5200).
	 */
	private fun mark(pid: Int = EXIT_PID, startedAt: Long = 15, boot: Int = BOOT) = "${EXIT_PID + 1},16,$BOOT,1500,1600,5500,5600;" +
		"$pid,$startedAt,$boot,1000,1200,5000,5200"

	private fun reportedOn(
		sdkInt: Int, pid: Int = EXIT_PID + 1, marks: String? = mark(), bootCount: Int = BOOT, exitAt: Long = 20,
	): Map<String, String> {
		checkpoint = 10
		history = listOf(exit(9, exitAt, "excessive binder traffic during cached", importance = 400))
		every { preferences.getString("process_starts", null) } returns marks
		val keys = slot<CustomKeysAndValues>()
		every { crashlytics.recordException(any<Throwable>(), capture(keys)) } returns Unit
		SystemExitReporter.collect(context, sdkInt = sdkInt, pid = pid, bootCount = { bootCount })
		return keys.captured.values()
	}

	private fun assertNoStartKeys(values: Map<String, String>) {
		assertEquals("9", values["exit_reason"])
		assertFalse(values.keys.any { it.startsWith("exit_start_") })
	}

	private companion object {
		const val EXIT_PID = 7
		const val BOOT = 42
		const val PROCESS = "com.example.app"
	}
}
