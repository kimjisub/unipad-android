package com.kimjisub.launchpad.recording

/** The services that record, as [RecordingSwitch] drives them. Each `delete` throws when it could not finish. */
interface RecordingServices {
	fun turnOn()

	/** Stops crash, performance and usage records and the automatic push registration, now and at the next launch. */
	fun turnOff()

	/** Crash reports and system exits that have not been sent. */
	suspend fun deleteCrashReports()

	suspend fun deleteUsageId()
	suspend fun deletePushToken()
	suspend fun deleteInstallId()
}
