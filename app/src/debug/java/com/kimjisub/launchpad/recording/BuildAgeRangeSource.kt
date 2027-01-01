package com.kimjisub.launchpad.recording

import android.util.Log
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * Debug builds only: what a release build asks, unless a tester put an answer in first with
 * `adb shell setprop log.tag.UniPadAge.<answer> DEBUG` and a restart of the app. An empty value,
 * or a restart of the device, takes the answer away.
 */
fun ageRangeSourceForThisBuild(): AgeRangeSource =
	TestAgeRange.entries.firstOrNull { Log.isLoggable(it.logTag, Log.DEBUG) } ?: NoAgeRangeRequired

internal enum class TestAgeRange(answer: String, private val reply: suspend () -> AgeRange?) : AgeRangeSource {
	UNDER_13("under13", { AgeRange(0, 12) }),
	FROM_13("13plus", { AgeRange(13, 15) }),
	REFUSED("refused", { null }),
	ERROR("error", { throw IOException("test answer") }),
	LATE_UNDER_13("late-under13", { AgeRange(0, 12) }),
	SILENT("silent", { null });

	/** At most 23 characters, the limit of `Log.isLoggable` before API 26. */
	val logTag = "UniPadAge.$answer"

	override suspend fun isRequired(): Boolean {
		if (this == SILENT) awaitCancellation()
		if (this == LATE_UNDER_13) delay(RecordingSwitch.FIRST_WAIT_MS * 2)
		return true
	}

	override suspend fun request(): AgeRange? = reply()
}
