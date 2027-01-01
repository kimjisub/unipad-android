package com.kimjisub.launchpad.recording

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.perf.FirebasePerformance
import com.kimjisub.launchpad.BuildConfig
import com.kimjisub.launchpad.diagnostics.SystemExitReporter
import com.kimjisub.launchpad.tool.FirebaseServices
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.await
import org.json.JSONObject
import java.io.File

/**
 * The Firebase SDKs behind [RecordingSwitch], checked against the versions in `app/build.gradle`.
 *
 * Each SDK starts from the manifest, which switches it off, and keeps the value set here across
 * launches, where it wins over the manifest. So a later launch records from the SDK's own start.
 * While off, none of them creates an installation ID by itself.
 */
class FirebaseRecordingServices(private val context: Context) : RecordingServices {

	override fun turnOn() = setCollection(true)

	override fun turnOff() = setCollection(false)

	private fun setCollection(on: Boolean) {
		if (!FirebaseServices.isStarted()) return
		// The value set here outlives an update to another debug build, so a build without crash reports sets false.
		guarded { FirebaseCrashlytics.getInstance().isCrashlyticsCollectionEnabled = on && BuildConfig.CRASH_REPORTS }
		// A debug build deactivates these two in its manifest, which no call here can undo.
		guarded { FirebaseAnalytics.getInstance(context).setAnalyticsCollectionEnabled(on) }
		guarded { FirebasePerformance.getInstance().isPerformanceCollectionEnabled = on }
		guarded { FirebaseMessaging.getInstance().isAutoInitEnabled = on }
	}

	override suspend fun deleteCrashReports() {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) SystemExitReporter.skipUnreported(context)
		requireFirebase()
		val crashlytics = FirebaseCrashlytics.getInstance()
		// Answers once Crashlytics holds the reports back for a decision. From then on the first decision stands:
		// after this call returns, turning collection on no longer sends them. Reports written by a process that
		// had collection on are not offered until the next launch, which comes through here again.
		if (crashlytics.checkForUnsentReports().await()) crashlytics.deleteUnsentReports()
	}

	/**
	 * Performance, session and crash records wait in one queue the SDKs share, the first two for 30 seconds,
	 * and go out whether or not recording is still on. The queue has no call to empty it, so this deletes from
	 * its database, which the SDK reads anew for each upload. It needs no started Firebase.
	 */
	override suspend fun deleteQueuedRecords() {
		val file = context.getDatabasePath(QUEUE_DATABASE)
		if (!file.exists()) return
		SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use {
			// The large payloads and the metadata are in tables of their own, deleted along with their event.
			it.setForeignKeyConstraintsEnabled(true)
			it.delete("events", null, null)
		}
	}

	override suspend fun deleteUsageId() {
		requireFirebase()
		FirebaseAnalytics.getInstance(context).resetAnalyticsData()
	}

	override suspend fun deletePushToken() {
		requireFirebase()
		// Completes at once without a token. Registration by token is deprecated, as in the settings' token copy.
		@Suppress("DEPRECATION")
		FirebaseMessaging.getInstance().deleteToken().await()
	}

	override suspend fun deleteInstallId() {
		requireFirebase()
		// Without an ID the SDK's deletion would still write a new file.
		if (!hasInstallId(context)) return
		FirebaseInstallations.getInstance().delete().await()
		// The server has forgotten the ID, but the SDK leaves it and its tokens in the file, marked as unused.
		// Only that mark stays: without it, the SDK could take up the instance ID of an old version again.
		for (file in installIdFiles(context)) {
			file.writeText(JSONObject().put("Status", JSONObject(file.readText()).getInt("Status")).toString())
		}
	}

	/** In a launch without Firebase, what earlier launches left is still on the device. */
	private fun requireFirebase() = check(FirebaseServices.isStarted()) { "Firebase did not start" }

	private inline fun guarded(block: () -> Unit) {
		try {
			block()
		} catch (e: Exception) {
			// One service that cannot start must not stop the app or the others.
			Log.err("A recording service could not be switched", e)
		}
	}

	companion object {
		/** Private to the transport SDK; `RecordingQueueDeviceTest` checks it against the SDK itself. */
		const val QUEUE_DATABASE = "com.google.android.datatransport.events"

		/** Whether the Installations SDK keeps an ID on this device. */
		fun hasInstallId(context: Context): Boolean = installIdFiles(context).any { JSONObject(it.readText()).has("Fid") }

		private fun installIdFiles(context: Context): List<File> = listOf(context.noBackupFilesDir, context.filesDir)
			.flatMap { it.listFiles { file: File -> file.name.startsWith("PersistedInstallation.") }.orEmpty().toList() }
	}
}
