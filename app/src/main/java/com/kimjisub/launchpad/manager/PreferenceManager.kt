package com.kimjisub.launchpad.manager

import android.content.Context
import android.content.Context.MODE_PRIVATE
import android.content.SharedPreferences
import androidx.core.content.edit

class PreferenceManager(
	val context: Context,
) {
	private val pref: SharedPreferences = context.getSharedPreferences(PREF_NAME, MODE_PRIVATE)

	var launchpadConnectMethod: Int
		get() {
			return pref.getInt(KEY_LAUNCHPAD_CONNECT_METHOD, 0)
		}
		set(value) {
			pref.edit {
				putInt(KEY_LAUNCHPAD_CONNECT_METHOD, value)
			}
		}

	var selectedTheme: String
		get() {
			return pref.getString(KEY_SELECTED_THEME, context.packageName)
				?: context.packageName
		}
		set(value) {
			pref.edit {
				putString(KEY_SELECTED_THEME, value)
			}
		}

	var prevStoreCount: Long
		get() {
			return pref.getLong(KEY_PREV_STORE_COUNT, 0)
		}
		set(value) {
			pref.edit {
				putLong(KEY_PREV_STORE_COUNT, value)
			}
		}

	var sortMethod: Int
		get() {
			return pref.getInt(KEY_SORT_METHOD, 4)
		}
		set(value) {
			pref.edit {
				putInt(KEY_SORT_METHOD, value)
			}
		}

	var sortOrder: Boolean
		get() {
			return pref.getBoolean(KEY_SORT_ORDER, true)
		}
		set(value) {
			pref.edit {
				putBoolean(KEY_SORT_ORDER, value)
			}
		}

	/** Classic trace log: tap order as numbers on each pad (the pre-4.1 look) instead of the line-and-dot overlay. */
	var traceLogClassic: Boolean
		get() = pref.getBoolean(KEY_TRACE_LOG_CLASSIC, true)
		set(value) {
			pref.edit {
				putBoolean(KEY_TRACE_LOG_CLASSIC, value)
			}
		}

	/** The last explicit watermark choice, shared by performance screens. */
	var watermark: Boolean
		get() = pref.getBoolean(KEY_WATERMARK, true)
		set(value) {
			pref.edit { putBoolean(KEY_WATERMARK, value) }
		}

	/** Slide Mode: dragging a finger onto a pad presses it and releases the one it left (#26). */
	var slideMode: Boolean
		get() = pref.getBoolean(KEY_SLIDE_MODE, false)
		set(value) {
			pref.edit {
				putBoolean(KEY_SLIDE_MODE, value)
			}
		}

	var downloadStoragePath: String?
		get() = pref.getString(KEY_DOWNLOAD_STORAGE_PATH, null)
		set(value) {
			pref.edit {
				if (value != null) putString(KEY_DOWNLOAD_STORAGE_PATH, value)
				else remove(KEY_DOWNLOAD_STORAGE_PATH)
			}
		}

	var backupSafUri: String?
		get() = pref.getString(KEY_BACKUP_SAF_URI, null)
		set(value) {
			pref.edit {
				if (value != null) putString(KEY_BACKUP_SAF_URI, value)
				else remove(KEY_BACKUP_SAF_URI)
			}
		}

	companion object {
		/** The settings file; device tests that put a setting back commit this same file. */
		internal const val PREF_NAME = "data"
		private const val KEY_LAUNCHPAD_CONNECT_METHOD = "LaunchpadConnectMethod"
		private const val KEY_SELECTED_THEME = "SelectedTheme"
		private const val KEY_PREV_STORE_COUNT = "PrevStoreCount"
		private const val KEY_SORT_METHOD = "SortMethod"
		private const val KEY_SORT_ORDER = "SortOrder"
		private const val KEY_DOWNLOAD_STORAGE_PATH = "download_storage_path"
		private const val KEY_BACKUP_SAF_URI = "backup_saf_uri"
		private const val KEY_TRACE_LOG_CLASSIC = "TraceLogClassic"
		private const val KEY_WATERMARK = "Watermark"
		private const val KEY_SLIDE_MODE = "SlideMode"
	}
}
