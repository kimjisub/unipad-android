package com.kimjisub.launchpad.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.ApplicationStartInfo
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import com.google.firebase.crashlytics.CustomKeysAndValues
import com.kimjisub.launchpad.BuildConfig
import com.kimjisub.launchpad.tool.FirebaseServices

@RequiresApi(Build.VERSION_CODES.R)
internal object SystemExitReporter {
	const val PREFS = "system_exit_diagnostics"
	private const val CHECKPOINT = "last_processed_timestamp"
	private const val TAG = "SystemExitReporter"

	/** Must run on an IO dispatcher: the system history, native crash records and checkpoint use disk. */
	fun collect(
		context: Context, sdkInt: Int = Build.VERSION.SDK_INT, pid: Int = Process.myPid(),
		bootCount: () -> Int = { ProcessStartRecorder.bootCount(context) },
	) {
		// Without Firebase, or with recording off, the checkpoint stays put; [skipUnreported] moves it while off.
		val crashlytics = FirebaseServices.crashlytics() ?: return
		val now = System.currentTimeMillis()
		val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		val lastProcessed = if (preferences.contains(CHECKPOINT))
			preferences.getLong(CHECKPOINT, 0) else null
		val manager = context.getSystemService(ActivityManager::class.java) ?: return
		val lmkSupported = ActivityManager.isLowMemoryKillReportSupported()
		val records = manager.getHistoricalProcessExitReasons(context.packageName, 0, 0)
		val history = records.map {
			SystemExit(it.reason, it.status, it.description, it.importance, it.timestamp, it.pss, it.rss, it.pid, it.processName)
		}
		val batch = SystemExitPolicy.select(history, lastProcessed, now, lmkSupported)
		val background = BackgroundScreenRecorder.read(preferences)
		val foreground = ForegroundScreenRecorder.read(preferences)
		val transfer = TransferProgressRecorder.read(preferences)
		val downloads = StoreDownloadRecorder.read(preferences)
		val marks = ProcessStartRecorder.read(preferences)
		val starts = if (batch.reports.isNotEmpty() && marks.isNotEmpty() && hasStartHistory(sdkInt))
			processStarts(manager, sdkInt) else emptyList()
		val currentBoot = if (starts.isNotEmpty()) Boot(bootCount(), now - SystemClock.elapsedRealtime()) else Boot(-1, now)
		for (exit in batch.reports) {
			val nativeTrace = if (exit.reason == SystemExitPolicy.CRASH_NATIVE)
				nativeTrace(records[history.indexOfFirst { it === exit }], sdkInt) else null
			val start = SystemExitPolicy.startOf(exit, history, marks, starts, pid, currentBoot)
			val keys = keysFor(exit, lmkSupported, SystemExitPolicy.backgroundScreenAt(exit, background),
				SystemExitPolicy.foregroundScreenAt(exit, foreground), SystemExitPolicy.transferAt(exit, transfer),
				SystemExitPolicy.storeDownloadsAt(exit, downloads), nativeTrace, start)
			crashlytics.recordException(exceptionFor(exit), keys)
			Log.d(TAG, "Recorded system exit reason=${exit.reason} timestamp=${exit.timestamp}" +
				(nativeTrace?.let { " native=$it" } ?: "") +
				(start?.let { " start=${SystemExitPolicy.startReason(it.start.reason)}/${SystemExitPolicy.startState(it.start.state)}" } ?: ""))
		}
		preferences.edit(commit = true) {
			putLong(CHECKPOINT, batch.checkpoint)
			// An earlier process's transfer or download record has now described its exit, and a later process
			// may be given the same pid; neither is running before this process starts one.
			if (transfer != null && transfer.pid != pid) TransferProgressRecorder.clear(this)
			if (downloads != null && downloads.pid != pid) StoreDownloadRecorder.clear(this)
		}
	}

	/** Leaves every exit up to now out of later reports, without reading them. Must run on an IO dispatcher. */
	fun skipUnreported(context: Context) =
		context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) { putLong(CHECKPOINT, System.currentTimeMillis()) }

	@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.VANILLA_ICE_CREAM)
	private fun hasStartHistory(sdkInt: Int) = sdkInt >= Build.VERSION_CODES.VANILLA_ICE_CREAM

	@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.BAKLAVA)
	private fun hasStartComponent(sdkInt: Int) = sdkInt >= Build.VERSION_CODES.BAKLAVA

	/**
	 * How the system started this app's recent processes, so an exit without a saved screen shows whether its
	 * process was opened by the user or started without a screen (a job, a broadcast). Reading it must never
	 * stop the report.
	 */
	@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
	private fun processStarts(manager: ActivityManager, sdkInt: Int): List<ProcessStart> = try {
		manager.getHistoricalProcessStartReasons(0).map {
			ProcessStart(it.processName, it.startupTimestamps[ApplicationStartInfo.START_TIMESTAMP_FORK], it.reason,
				it.startupState, if (hasStartComponent(sdkInt)) it.startComponent else null)
		}
	} catch (e: Exception) {
		Log.w(TAG, "Process start history unavailable", e)
		emptyList()
	}

	/** Android 12 and later attach the native crash's tombstone; reading it must never stop the report. */
	private fun nativeTrace(record: ApplicationExitInfo, sdkInt: Int): NativeCrashTrace {
		if (sdkInt < Build.VERSION_CODES.S) return NativeCrashTrace(NativeCrashTrace.NONE)
		return try {
			record.traceInputStream.use { TombstoneReader.summarize(it) }
		} catch (e: Exception) {
			NativeCrashTrace(NativeCrashTrace.UNREADABLE)
		}
	}

	private fun keysFor(
		exit: SystemExit,
		lmkSupported: Boolean,
		background: BackgroundScreen?,
		foreground: ForegroundScreen?,
		transfer: TransferProgress?,
		downloads: StoreDownloads?,
		nativeTrace: NativeCrashTrace?,
		start: ExitStart?,
	) = CustomKeysAndValues.Builder()
		.putInt("exit_reason", exit.reason)
		.putString("exit_description", SystemExitPolicy.description(exit))
		.putInt("exit_status", exit.status)
		.putInt("exit_importance", exit.importance)
		.putLong("exit_pss_kb", exit.pssKb)
		.putLong("exit_rss_kb", exit.rssKb)
		.putLong("exit_timestamp", exit.timestamp)
		.putBoolean("lmk_report_supported", lmkSupported)
		.apply {
			// Explicit server checks from debug builds must stay out of production crash counts.
			if (BuildConfig.DEBUG) putBoolean("harness_test", true)
			background?.let {
				putString("exit_last_screen", it.screen)
				putBoolean("exit_pack_open", it.packOpen)
				putLong("exit_background_ms", exit.timestamp - it.since)
				// A clock set back since the process started leaves no usable age.
				it.processStartedAt?.takeIf { started -> started <= it.since }?.let { started -> putLong("exit_background_process_ms", it.since - started) }
				it.localBinders?.let { count -> putInt("exit_background_binders", count) }
			}
			foreground?.let {
				putString("exit_foreground_screen", it.screen)
				putBoolean("exit_foreground_pack_open", it.packOpen)
				putLong("exit_foreground_ms", exit.timestamp - it.since)
				putLong("exit_process_ms", exit.timestamp - it.processStartedAt)
			}
			transfer?.let {
				putInt("exit_transfer_done", it.done)
				putInt("exit_transfer_total", it.total)
			}
			downloads?.let { putInt("exit_store_downloads", it.running) }
			start?.let {
				putString("exit_start_reason", SystemExitPolicy.startReason(it.start.reason))
				putString("exit_start_state", SystemExitPolicy.startState(it.start.state))
				it.start.component?.let { component -> putString("exit_start_component", SystemExitPolicy.startComponent(component)) }
				putLong("exit_start_age_ms", exit.timestamp - it.startedAt)
			}
			nativeTrace?.let {
				putString("native_trace", it.status)
				putString("native_signal", it.signal)
				putString("native_frames", it.frames)
				putString("native_build_ids", it.buildIds)
			}
		}
		.build()

	// Keep names and prevent R8 class merging so system exit causes stay in separate groups.
	private fun exceptionFor(exit: SystemExit): Exception = when (exit.reason) {
		SystemExitPolicy.LOW_MEMORY -> LowMemoryExit()
		SystemExitPolicy.ANR -> AnrReasonExit()
		SystemExitPolicy.CRASH_NATIVE -> NativeCrashExit()
		SystemExitPolicy.SIGNALED -> KillSignalExit()
		SystemExitPolicy.OTHER -> MemoryLimiterExit()
		SystemExitPolicy.INITIALIZATION_FAILURE -> InitializationFailureExit()
		SystemExitPolicy.EXCESSIVE_RESOURCE_USAGE -> ExcessiveResourceExit()
		SystemExitPolicy.FREEZER -> FreezerExit()
		else -> error("Unselected system exit reason")
	}

	@Keep
	private class LowMemoryExit : Exception("System terminated a perceptible process under memory pressure")
	/**
	 * Crashlytics already reports the same ANR with its threads; count ANRs there. This group only carries
	 * the system's reason in `exit_description` (Android 14 and later; Android 12 keeps only "bg anr" or
	 * "user request after error"), which that report lacks.
	 */
	@Keep
	private class AnrReasonExit : Exception("Reason the system gave for an ANR (count ANRs from Crashlytics ANR reports, not this)")
	/**
	 * Crashlytics already reports the same crash with its own native report; count native crashes there. This
	 * group only carries the crashing thread's frames as the system named them on the device (`native_frames`),
	 * which that report lacks when it cannot name a system library's functions.
	 */
	@Keep
	private class NativeCrashExit : Exception(
		"Where the system saw a native crash (count native crashes from Crashlytics native reports, not this)"
	)
	@Keep
	private class KillSignalExit : Exception("System sent SIGKILL on a device without low-memory reporting")
	@Keep
	private class MemoryLimiterExit : Exception("System terminated a process at its memory limit")
	@Keep
	private class InitializationFailureExit : Exception("System terminated a process during initialization")
	@Keep
	private class ExcessiveResourceExit : Exception("System terminated a process for excessive resource usage")
	@Keep
	private class FreezerExit : Exception("System terminated a frozen process")
}
