package com.kimjisub.launchpad.diagnostics

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.os.Process
import androidx.core.content.edit

/**
 * Keeps on disk how many store downloads were still running while the app was away from the screen, so
 * that the system exit report of a later launch can tell a download cut off in the background from other
 * exits. Counts every download of this process, as several run at once.
 */
class StoreDownloadRecorder(
	private val context: Context,
	private val pid: Int = Process.myPid(),
	private val now: () -> Long = System::currentTimeMillis,
) {
	private var running = 0
	private var recorded = false

	@Synchronized
	fun started() {
		running++
	}

	/** One download is over, whether it was installed, failed or was cancelled. */
	@Synchronized
	fun ended() {
		running--
		if (!recorded) return
		// A later exit was not during a download once the last one is over.
		if (running == 0) recorded = false
		preferences().edit { if (running == 0) clear(this) else putInt(RUNNING, running) }
	}

	/** The app left the screen. */
	@Synchronized
	fun left() {
		if (running == 0) return
		recorded = true
		preferences().edit {
			putInt(RUNNING, running)
			putLong(SINCE, now())
			putInt(PID, pid)
		}
	}

	@SuppressLint("NewApi", "InlinedApi") // Only the file name, a constant the compiler copies.
	private fun preferences() = context.getSharedPreferences(SystemExitReporter.PREFS, Context.MODE_PRIVATE)

	internal companion object {
		private const val RUNNING = "store_downloads_running"
		private const val SINCE = "store_downloads_since"
		private const val PID = "store_downloads_pid"

		fun clear(editor: SharedPreferences.Editor) {
			editor.remove(RUNNING)
			editor.remove(SINCE)
			editor.remove(PID)
		}

		fun read(preferences: SharedPreferences): StoreDownloads? {
			if (!preferences.contains(RUNNING)) return null
			return StoreDownloads(
				preferences.getInt(RUNNING, 0),
				preferences.getLong(SINCE, 0),
				preferences.getInt(PID, 0),
			)
		}
	}
}
