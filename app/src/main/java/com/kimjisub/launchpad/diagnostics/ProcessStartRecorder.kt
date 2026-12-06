package com.kimjisub.launchpad.diagnostics

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Process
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

	/** Enough for the exits one launch reports; older processes' exits have been reported by then. */
	const val KEPT = 8

	@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
	@WorkerThread
	fun save(context: Context) {
		try {
			val preferences = context.getSharedPreferences(SystemExitReporter.PREFS, Context.MODE_PRIVATE)
			val marks = add(read(preferences), current())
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
		listOf(it.pid, it.startedAt, it.uptimeMs.first, it.uptimeMs.last, it.elapsedMs.first, it.elapsedMs.last)
			.joinToString(",")
	}

	/** Unreadable entries are dropped, so a damaged value only costs the start values it held. */
	fun decode(value: String?): List<ProcessStartMark> = value.orEmpty().split(';').mapNotNull { entry ->
		val fields = entry.split(',').map { it.toLongOrNull() ?: return@mapNotNull null }
		if (fields.size != 6) return@mapNotNull null
		ProcessStartMark(fields[0].toInt(), fields[1], fields[2]..fields[3], fields[4]..fields[5])
	}

	@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
	private fun current() = ProcessStartMark(
		Process.myPid(),
		processStartedAt(),
		Process.getStartRequestedUptimeMillis()..Process.getStartUptimeMillis(),
		Process.getStartRequestedElapsedRealtime()..Process.getStartElapsedRealtime(),
	)
}
