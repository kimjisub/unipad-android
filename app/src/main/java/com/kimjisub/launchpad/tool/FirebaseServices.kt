package com.kimjisub.launchpad.tool

import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.messaging.FirebaseMessaging
import com.kimjisub.launchpad.recording.RecordingGate

/**
 * The app's only way into Crashlytics, push messaging and the Realtime Database.
 *
 * Firebase starts itself from a content provider that Android runs before `Application.onCreate`.
 * When a launch skips content providers, every Firebase SDK throws on first use, and a call made
 * while starting or on a screen change stops the app before its first screen. Through here, such a
 * launch only goes without crash context and store data.
 *
 * Crashlytics and messaging are also closed while [RecordingGate] is: some of their calls create an
 * installation ID even with collection switched off. The database keeps none and stays open.
 */
object FirebaseServices {
	/** Null unless recording is on. Use [recordCrash] for what may also be recorded a moment later. */
	fun crashlytics(): FirebaseCrashlytics? = if (RecordingGate.process.isOn && isStarted()) FirebaseCrashlytics.getInstance() else null

	/** Runs [write] now, once recording is switched on, or never; see [RecordingGate.record]. */
	fun recordCrash(key: String? = null, write: (FirebaseCrashlytics) -> Unit) = RecordingGate.process.record(key) { crashlytics()?.let(write) }

	/** Null unless recording is on: asking for the push token creates both the token and an installation ID. */
	fun messaging(): FirebaseMessaging? = if (RecordingGate.process.isOn && isStarted()) FirebaseMessaging.getInstance() else null

	fun database(): FirebaseDatabase? = if (isStarted()) FirebaseDatabase.getInstance() else null

	// FirebaseApp offers no check without a Context, and throws this only when the default app is missing.
	internal fun isStarted(): Boolean = try {
		FirebaseApp.getInstance()
		true
	} catch (_: IllegalStateException) {
		false
	}
}
