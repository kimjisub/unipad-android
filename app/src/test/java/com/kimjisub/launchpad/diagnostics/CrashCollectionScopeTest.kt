package com.kimjisub.launchpad.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Crash reports carry what they carried before: the Crashlytics release in the app must not upload
 * heap dumps. Crashlytics 21.1.0 added that upload for out-of-memory exits on Android 17+, with no
 * app-side switch other than turning crash collection off. Moving to such a release is a decision
 * about what users' devices send, not a routine library update, so this fails until it is made.
 */
class CrashCollectionScopeTest {

	@Test
	fun crashlyticsHasNoHeapDumpUpload() {
		val heapDumpUpload = listOf(
			"com.google.firebase.crashlytics.internal.network.ScottyUploader",
			"com.google.firebase.crashlytics.internal.persistence.ResumableUploadMetadataStore",
		)
		val present = heapDumpUpload.filter { name ->
			runCatching { Class.forName(name, false, javaClass.classLoader) }.isSuccess
		}
		assertEquals("Crashlytics heap dump upload classes on the app's classpath", emptyList<String>(), present)
	}
}
