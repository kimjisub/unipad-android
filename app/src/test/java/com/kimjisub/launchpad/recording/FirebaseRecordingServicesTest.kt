package com.kimjisub.launchpad.recording

import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

class FirebaseRecordingServicesTest {
	private val services = FirebaseRecordingServices(mockk(relaxed = true))

	/**
	 * A unit test process is a launch in which Firebase never started. Crash reports held on the device
	 * are still there after it, and calling them deleted would let the next launch send them.
	 */
	@Test
	fun withoutFirebaseNoDeletionCountsAsDone() = runTest {
		val deletions = mapOf<String, suspend () -> Unit>(
			"crash reports" to services::deleteCrashReports,
			"usage ID" to services::deleteUsageId,
			"push token" to services::deletePushToken,
			"install ID" to services::deleteInstallId,
		)
		for ((name, delete) in deletions) assertTrue(name, runCatching { delete() }.isFailure)
	}
}
