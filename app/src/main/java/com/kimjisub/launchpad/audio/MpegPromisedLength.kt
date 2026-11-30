package com.kimjisub.launchpad.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Samples per channel a run of MPEG audio frames decodes to, from the frames' own bytes.
 *
 * A layer III frame may keep part of its data in the frames before it (`main_data_begin` counts those
 * bytes). In a file cut from a longer one the first frames point before the cut; no decoder can
 * decode them, so they are not promised.
 */
internal class MpegPromisedLength {
	/** Samples per channel of every decodable frame added so far. */
	var samples = 0L
		private set

	private var earlierMainDataBytes = 0L

	/** Adds the frame at the start of [packet], which holds [size] bytes; anything else promises nothing. */
	fun add(packet: ByteBuffer, size: Int) {
		if (size < HEADER_BYTES) return
		val view = packet.duplicate().order(ByteOrder.BIG_ENDIAN)
		val header = view.getInt(0)
		val frame = mpegFrameSamples(header)
		if (frame == 0) return
		if (header ushr 17 and 3 != LAYER_III) {
			samples += frame
			return
		}
		val version1 = header ushr 19 and 3 == MPEG_1
		val mono = header ushr 6 and 3 == 3
		val sideInfoAt = HEADER_BYTES + if (header ushr 16 and 1 == 0) CRC_BYTES else 0
		val sideInfoBytes = if (version1) { if (mono) 17 else 32 } else { if (mono) 9 else 17 }
		if (size < sideInfoAt + sideInfoBytes) return
		val mainDataBegin = (view.getShort(sideInfoAt).toInt() and 0xffff) ushr if (version1) 7 else 8
		if (mainDataBegin <= earlierMainDataBytes) samples += frame
		earlierMainDataBytes += size - sideInfoAt - sideInfoBytes
	}

	private companion object {
		const val HEADER_BYTES = 4
		const val CRC_BYTES = 2
		const val LAYER_III = 1
		const val MPEG_1 = 3
	}
}
