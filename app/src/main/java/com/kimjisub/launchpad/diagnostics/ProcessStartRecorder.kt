package com.kimjisub.launchpad.diagnostics

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.annotation.WorkerThread
import androidx.core.content.edit

/**
 * Saves when each process started, so a later launch can tell which of the system's start records belongs to
 * an exited process (see [ProcessStartMark]). Every process saves its own, including one started without a
 * screen, which is the start an exit report without a saved screen needs.
 */
internal object ProcessStartRecorder {
	private const val KEY = "process_starts"
	private const val TAG = "ProcessStartRecorder"

	/**
	 * Exits are reported only once a screen opens, while a process started without one (a push, a scheduled
	 * upload) saves its mark too; the marks must outlast the starts between two launches that open a screen.
	 * One launch reports at most 15 exits (five of each kind), so this keeps twice that and the current process.
	 */
	const val KEPT = 32

	@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
	@WorkerThread
	fun save(context: Context) {
		try {
			val preferences = context.getSharedPreferences(SystemExitReporter.PREFS, Context.MODE_PRIVATE)
			val marks = add(read(preferences), current(bootCount(context)))
			preferences.edit(commit = true) { putString(KEY, encode(marks)) }
		} catch (e: Exception) {
			// Diagnostics must not prevent launch when storage is unavailable.
			Log.w(TAG, "Could not save process start", e)
		}
	}

	fun read(preferences: SharedPreferences): List<ProcessStartMark> = decode(preferences.getString(KEY, null))

	/** The newest [KEPT] marks, newest first; a reused pid's older mark is replaced. */
	fun add(marks: List<ProcessStartMark>, mark: ProcessStartMark): List<ProcessStartMark> =
		(listOf(mark) + marks.filter { it.pid != mark.pid }).take(KEPT)

	fun encode(marks: List<ProcessStartMark>): String = marks.joinToString(";") {
		listOf(it.pid, it.startedAt, it.boot, it.uptimeMs.first, it.uptimeMs.last, it.elapsedMs.first, it.elapsedMs.last)
			.joinToString(",")
	}

	/** Unreadable entries are dropped, so a damaged value only costs the start values it held. */
	fun decode(value: String?): List<ProcessStartMark> = value.orEmpty().split(';').mapNotNull { entry ->
		val fields = entry.split(',')
		if (fields.size != 7) return@mapNotNull null
		val pid = fields[0].toIntOrNull() ?: return@mapNotNull null
		val boot = fields[2].toIntOrNull() ?: return@mapNotNull null
		val times = fields.map { it.toLongOrNull() ?: return@mapNotNull null }
		ProcessStartMark(pid, times[1], boot, times[3]..times[4], times[5]..times[6])
	}

	/** The device's boot count, -1 when it cannot be read. */
	fun bootCount(context: Context): Int = try {
		Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
	} catch (e: Exception) {
		Log.w(TAG, "Boot count unavailable", e)
		-1
	}

	@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
	private fun current(boot: Int) = ProcessStartMark(
		Process.myPid(),
		processStartedAt(),
		boot,
		Process.getStartRequestedUptimeMillis()..Process.getStartUptimeMillis(),
		Process.getStartRequestedElapsedRealtime()..Process.getStartElapsedRealtime(),
	)
}
