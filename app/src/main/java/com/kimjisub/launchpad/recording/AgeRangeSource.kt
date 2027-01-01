package com.kimjisub.launchpad.recording

/** An age range as a store or the system reports it. Never store, log or send one, or anything derived from it. */
class AgeRange(private val lower: Int?, private val upper: Int?) {
	/** Null when the range says nothing. A range that may reach below 13 counts as under 13. */
	val isUnder13: Boolean?
		get() = if (lower == null && upper == null) null else lower == null || lower < 13

	// The default of a data class would print the ages into a log.
	override fun toString() = "AgeRange"
}

/** Where the age range comes from. Either call may throw or never answer; [RecordingSwitch] handles both. */
interface AgeRangeSource {
	/** Whether the law where this person is obliges the app to ask. Nobody else may be asked. */
	suspend fun isRequired(): Boolean

	/** Called only after [isRequired] said yes. Null when no range was given: refused, or not verified. */
	suspend fun request(): AgeRange?
}

/** Nobody has to be asked. */
object NoAgeRangeRequired : AgeRangeSource {
	override suspend fun isRequired() = false
	override suspend fun request(): AgeRange? = null
}
