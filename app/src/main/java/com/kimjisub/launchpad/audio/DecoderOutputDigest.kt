package com.kimjisub.launchpad.audio

import java.nio.ShortBuffer

/**
 * Sample count and checksum of the output one decode handed back, so two decodes of the same file
 * can be compared without keeping a second copy of its PCM.
 */
internal class DecoderOutputDigest {
	/** Component name of the decoder that produced the output. */
	var decoder = ""

	/** The name the decoder was created under, which may be an alias of [decoder]. */
	var reportedName = ""

	/** [decoder], followed by the name it was created under when that differs, for logs. */
	val label get() = if (reportedName.isEmpty() || reportedName == decoder) decoder else "$decoder ($reportedName)"

	/** True when the input format can share one input between packets (MP3). */
	var packable = false

	/** True once a packed decode ended with the length its frames promise. */
	var lengthAsPromised = false

	/** True once any input held more than one packet. */
	var packed = false

	var samples = 0L
		private set

	var checksum = FNV_OFFSET
		private set

	private val chunk by lazy(LazyThreadSafetyMode.NONE) { ShortArray(CHUNK_SAMPLES) }

	/** Adds the remaining samples of [source] without moving its position. */
	fun add(source: ShortBuffer) {
		val view = source.duplicate()
		while (view.hasRemaining()) {
			val count = minOf(view.remaining(), CHUNK_SAMPLES)
			view.get(chunk, 0, count)
			var hash = checksum
			for (i in 0 until count) hash = (hash xor (chunk[i].toLong() and 0xffff)) * FNV_PRIME
			checksum = hash
			samples += count
		}
	}

	fun matches(other: DecoderOutputDigest) = decoder == other.decoder && samples == other.samples && checksum == other.checksum

	private companion object {
		const val CHUNK_SAMPLES = 4_096
		const val FNV_OFFSET = -0x340d631b7bdddcdbL
		const val FNV_PRIME = 0x100000001b3L
	}
}
