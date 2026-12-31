package com.kimjisub.launchpad.analytics

import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The outcome of one pack import attempt (a picked file or a store download). The importer, the
 * downloader and the screen that started them may all learn the ending; only the first report is
 * sent, so a success followed by a cancelled scope, or a cancel followed by a failure, is not
 * counted twice.
 */
class PackImportReport internal constructor(
	private val source: PackImportSource,
	private val log: (String, Map<String, String>) -> Unit,
) {
	private val reported = AtomicBoolean(false)

	/** The pack is installed in the workspace and its files were read. */
	fun succeeded() = report(UsageResult.SUCCESS)

	/**
	 * A store pack is installed: which [edition], how long receiving took in total (waits and an edition
	 * given up included) and, for a decoded edition, how long decoding took. Only the times' buckets are sent.
	 */
	fun succeeded(edition: PackEdition, receiveNanos: Long, decodeNanos: Long?) = report(
		UsageResult.SUCCESS,
		details = buildMap {
			put(UsageParam.EDITION, edition.value)
			put(UsageParam.RECEIVE_BUCKET, DurationBucket.label(receiveNanos))
			decodeNanos?.let { put(UsageParam.DECODE_BUCKET, DurationBucket.label(it)) }
		},
	)

	fun cancelled() = report(UsageResult.CANCELLED)

	fun failed(errorType: UsageErrorType) = report(UsageResult.FAILURE, errorType)

	/** A cancelled coroutine is a cancellation, not a failure. */
	fun failed(error: Throwable, stage: FailureStage = FailureStage.FILE) {
		if (error is CancellationException) cancelled() else failed(UsageErrorType.classify(error, stage))
	}

	private fun report(result: UsageResult, errorType: UsageErrorType? = null, details: Map<String, String> = emptyMap()) {
		if (!reported.compareAndSet(false, true)) return
		val parameters = mutableMapOf(
			UsageParam.RESULT to result.value,
			UsageParam.IMPORT_SOURCE to source.value,
		)
		errorType?.let { parameters[UsageParam.ERROR_TYPE] = it.value }
		parameters += details
		log(UsageEvent.PACK_IMPORT, parameters)
	}
}
