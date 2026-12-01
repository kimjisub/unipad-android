package com.kimjisub.launchpad.diagnostics

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Process
import androidx.annotation.RequiresApi
import androidx.core.content.edit

/**
 * Keeps on disk how many packs a transfer had finished when the app left its screen, so that the
 * system exit report of a later launch can tell a transfer cut off in the background from other exits.
 */
@RequiresApi(Build.VERSION_CODES.R)
internal class TransferProgressRecorder(
	private val context: Context,
	private val pid: Int = Process.myPid(),
	private val now: () -> Long = System::currentTimeMillis,
) {
	fun left(done: Int, total: Int) = preferences().edit {
		putInt(DONE, done)
		putInt(TOTAL, total)
		putLong(SINCE, now())
		putInt(PID, pid)
	}

	/** The transfer ended, so a later exit was not during it. */
	fun finished() = preferences().edit { clear(this) }

	private fun preferences() = context.getSharedPreferences(SystemExitReporter.PREFS, Context.MODE_PRIVATE)

	companion object {
		private const val DONE = "transfer_done"
		private const val TOTAL = "transfer_total"
		private const val SINCE = "transfer_since"
		private const val PID = "transfer_pid"

		fun clear(editor: SharedPreferences.Editor) {
			editor.remove(DONE)
			editor.remove(TOTAL)
			editor.remove(SINCE)
			editor.remove(PID)
		}

		fun read(preferences: SharedPreferences): TransferProgress? {
			if (!preferences.contains(TOTAL)) return null
			return TransferProgress(
				preferences.getInt(DONE, 0),
				preferences.getInt(TOTAL, 0),
				preferences.getLong(SINCE, 0),
				preferences.getInt(PID, 0),
			)
		}
	}
}
