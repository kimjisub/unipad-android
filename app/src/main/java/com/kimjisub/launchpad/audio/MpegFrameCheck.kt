package com.kimjisub.launchpad.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Sorts the MPEG audio frames of one file, in order, by whether they may share a decoder input.
 *
 * A layer III frame may keep part of its data in the frames before it (`main_data_begin` counts those
 * bytes). In a file cut from a longer one the first frames point before the cut: they are [Kind.LEADING],
 * and decoders differ in whether they drop them or play silence for them.
 *
 * A decoder that meets a frame it cannot decode may lose more than that frame when the frame shares
 * its input with others. Android's open MP3 decoder (`pvmp3_framedecoder`, AOSP frameworks/av
 * `media/codecs/mp3dec`) skips such a frame only for its two recoverable errors, a short or invalid
 * side information block and missing main data, and fails the file on every other. Any frame that
 * would meet one of those, or that this check cannot read, is [Kind.SUSPECT]: its file is decoded one
 * frame per input from the start, the same as without packing.
 */
internal class MpegFrameCheck {
	enum class Kind { DECODABLE, LEADING, SUSPECT }

	/** Samples per channel of every [Kind.DECODABLE] frame so far. */
	var promisedSamples = 0L
		private set

	/** Samples per channel of the [Kind.LEADING] frames. */
	var leadingSamples = 0L
		private set

	/** Main data bytes the frames so far brought, as the decoder appends them (`frame_start`). */
	private var mainDataBytes = 0L

	/** Bit position, in the same count, where the last decoded frame's main data ended (`mainDataStream.usedBits`). */
	private var mainDataEndBits = 0L

	private var decodableSeen = false

	/** Sorts the frame that [packet] holds in its [size] bytes; frames must be given in file order. */
	fun add(packet: ByteBuffer, size: Int): Kind {
		if (size < HEADER_BYTES) return Kind.SUSPECT
		val view = packet.duplicate().order(ByteOrder.BIG_ENDIAN)
		val header = view.getInt(0)
		val frame = MpegLayer3Frame.of(header) ?: return Kind.SUSPECT
		// The decoder reads as many bytes as the header announces; in a shared input they would be the next frame's.
		if (size != frame.bytes) return Kind.SUSPECT
		val sideInfo = SideInfo.read(view, frame) ?: return Kind.SUSPECT
		// pvmp3_framedecoder: bytes_to_discard = frame_start - main_data_begin - main_data_end.
		val mainDataEnd = (mainDataEndBits + 7) / 8
		val missingMainData = mainDataBytes - sideInfo.mainDataBegin - mainDataEnd < 0
		val kind = when {
			!missingMainData -> Kind.DECODABLE
			decodableSeen -> return Kind.SUSPECT
			else -> Kind.LEADING
		}
		mainDataEndBits = if (missingMainData) mainDataEnd * 8 else (mainDataBytes - sideInfo.mainDataBegin) * 8 + sideInfo.mainDataBits
		mainDataBytes += frame.mainDataBytes
		if (kind == Kind.DECODABLE) {
			decodableSeen = true
			promisedSamples += frame.samples
		} else {
			leadingSamples += frame.samples
		}
		return kind
	}

	/** The header fields pvmp3_decode_header and pvmp3_get_main_data_size use, for a layer III frame. */
	private class MpegLayer3Frame(val mpeg1: Boolean, val mono: Boolean, val crc: Boolean, val bytes: Int) {
		val samples get() = if (mpeg1) 1_152 else 576
		val sideInfoAt get() = HEADER_BYTES + if (crc) CRC_BYTES else 0
		val sideInfoBytes get() = if (mpeg1) { if (mono) 17 else 32 } else { if (mono) 9 else 17 }

		/** Main data the frame appends to the decoder's buffer (pvmp3_get_main_data_size), never below 0. */
		val mainDataBytes get() = maxOf(0, bytes - sideInfoAt - sideInfoBytes).toLong()

		companion object {
			private val MPEG1_KBPS = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
			private val MPEG2_KBPS = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
			private val MPEG1_RATES = intArrayOf(44_100, 48_000, 32_000)

			/** Null for anything but a layer III header the decoder accepts (no free format, no reserved values). */
			fun of(header: Int): MpegLayer3Frame? {
				if (header ushr 21 != 0x7ff) return null
				val version = header ushr 19 and 3
				if (version == 1 || header ushr 17 and 3 != LAYER_III) return null
				val bitrateIndex = header ushr 12 and 15
				val rateIndex = header ushr 10 and 3
				if (bitrateIndex == 0 || bitrateIndex == 15 || rateIndex == 3) return null
				val mpeg1 = version == MPEG_1
				val rate = MPEG1_RATES[rateIndex] / when (version) { MPEG_1 -> 1; MPEG_2 -> 2; else -> 4 }
				val kbps = (if (mpeg1) MPEG1_KBPS else MPEG2_KBPS)[bitrateIndex]
				val bytes = (if (mpeg1) 144_000 else 72_000) * kbps / rate + (header ushr 9 and 1)
				return MpegLayer3Frame(mpeg1, header ushr 6 and 3 == 3, header ushr 16 and 1 == 0, bytes)
			}
		}
	}

	/** What pvmp3_get_side_info reads, or null where it returns SIDE_INFO_ERROR. */
	private class SideInfo(val mainDataBegin: Long, val mainDataBits: Long) {
		companion object {
			fun read(view: ByteBuffer, frame: MpegLayer3Frame): SideInfo? {
				if (frame.bytes < frame.sideInfoAt + frame.sideInfoBytes) return null
				val bits = BitReader(view, frame.sideInfoAt)
				val channels = if (frame.mono) 1 else 2
				val mainDataBegin: Int
				var mainDataBits = 0L
				if (frame.mpeg1) {
					mainDataBegin = bits.read(9)
					bits.skip(if (frame.mono) 5 else 3)
					bits.skip(4 * channels)
					repeat(2 * channels) {
						mainDataBits += bits.read(12)
						bits.skip(9 + 8 + 4)
						if (!granuleBlock(bits)) return null
						bits.skip(3)
					}
				} else {
					mainDataBegin = bits.read(8)
					bits.skip(channels)
					repeat(channels) {
						mainDataBits += bits.read(12)
						bits.skip(9 + 8 + 9)
						if (!granuleBlock(bits)) return null
						bits.skip(2)
					}
				}
				return SideInfo(mainDataBegin.toLong(), mainDataBits)
			}

			/** Reads the window switching part of one granule; false for a switched window of block type 0. */
			private fun granuleBlock(bits: BitReader): Boolean {
				val windowSwitching = bits.read(1) == 1
				val rest = bits.read(22)
				return !windowSwitching || rest ushr 20 != 0
			}
		}
	}

	private class BitReader(private val bytes: ByteBuffer, byteOffset: Int) {
		private var position = byteOffset * 8L

		fun read(count: Int): Int {
			var value = 0
			repeat(count) {
				val byte = bytes.get((position ushr 3).toInt()).toInt()
				value = value shl 1 or (byte ushr (7 - (position and 7).toInt()) and 1)
				position++
			}
			return value
		}

		fun skip(count: Int) {
			position += count
		}
	}

	private companion object {
		const val HEADER_BYTES = 4
		const val CRC_BYTES = 2
		const val LAYER_III = 1
		const val MPEG_1 = 3
		const val MPEG_2 = 2
	}
}
