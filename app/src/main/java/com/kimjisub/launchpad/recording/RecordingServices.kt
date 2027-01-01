package com.kimjisub.launchpad.recording

/** The services that record, as [RecordingSwitch] drives them. Each `delete` throws when it could not finish. */
interface RecordingServices {
	fun turnOn()

	/** Stops crash, performance and usage records and the automatic push registration, now and at the next launch. */
	fun turnOff()

	/** Crash reports and system exits that have not been sent. */
	suspend fun deleteCrashReports()

	/** Records of any kind already handed over for sending. Nothing that arrives after this returns is covered. */
	suspend fun deleteQueuedRecords()

	suspend fun deleteUsageId()

	/** A token that was requested but has not arrived is not covered. */
	suspend fun deletePushToken()

	/** Does nothing without an ID. Goes after [deletePushToken], which would create another. */
	suspend fun deleteInstallId()
}
