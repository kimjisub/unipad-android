package com.kimjisub.launchpad.audio

import com.kimjisub.launchpad.audio.MpegFrameCheck.Kind.DECODABLE
import com.kimjisub.launchpad.audio.MpegFrameCheck.Kind.LEADING
import com.kimjisub.launchpad.audio.MpegFrameCheck.Kind.SUSPECT
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

/** Each case is one condition under which pvmp3_framedecoder skips a frame or fails the file. */
class MpegFrameCheckTest {
	private val check = MpegFrameCheck()

	@Test
	fun framesWithoutEarlierDataAreDecodable() {
		assertEquals(List(3) { DECODABLE }, List(3) { add(frame(V1_STEREO)) })
		assertEquals(3 * 1_152L, check.promisedSamples)
		assertEquals(0L, check.leadingSamples)
	}

	@Test
	fun framesPointingBeforeTheFirstFrameLead() {
		// Each 96-byte frame adds 96 - 4 - 32 = 60 bytes of main data.
		assertEquals(LEADING, add(frame(V1_STEREO, mainDataBegin = 10)))
		assertEquals(LEADING, add(frame(V1_STEREO, mainDataBegin = 65)))
		assertEquals(DECODABLE, add(frame(V1_STEREO, mainDataBegin = 120)))
		assertEquals(1_152L, check.promisedSamples)
		assertEquals(2 * 1_152L, check.leadingSamples)
	}

	@Test
	fun missingMainDataAfterADecodableFrameIsSuspect() {
		// The first frame's main data runs 4 x 120 bits = 60 bytes, all it brought: nothing is left before the second frame.
		assertEquals(DECODABLE, add(frame(V1_STEREO, part23 = 120)))
		assertEquals(SUSPECT, add(frame(V1_STEREO, mainDataBegin = 1)))
		assertEquals(1_152L, check.promisedSamples)
	}

	@Test
	fun mainDataEndsWhereTheLastFrameStoppedReading() {
		// 4 x 100 bits = 50 bytes read: 10 of the first frame's 60 bytes are left for the next one.
		assertEquals(listOf(DECODABLE, DECODABLE), kinds(frame(V1_STEREO, part23 = 100), frame(V1_STEREO, mainDataBegin = 10)))
		assertEquals(listOf(DECODABLE, SUSPECT), kinds(frame(V1_STEREO, part23 = 100), frame(V1_STEREO, mainDataBegin = 11)))
	}

	@Test
	fun checksumMonoAndMpeg2MoveTheSideInformation() {
		assertEquals("no earlier data", LEADING, add(frame(V1_STEREO_CRC, mainDataBegin = 1)))
		assertEquals("96 - 4 - 2 - 32 = 58 bytes are available", LEADING, add(frame(V2_MONO, mainDataBegin = 59)))
		assertEquals("58 + 96 - 4 - 9 = 141 bytes are available", DECODABLE, add(frame(V2_MONO, mainDataBegin = 141)))
		assertEquals(576L, check.promisedSamples)
		assertEquals(1_152L + 576L, check.leadingSamples)
	}

	@Test
	fun aSwitchedWindowOfBlockTypeZeroIsASideInformationError() {
		for (granule in 0 until 4) {
			assertEquals("MPEG-1 granule/channel $granule", listOf(SUSPECT), kinds(frame(V1_STEREO, switched = granule, blockType = 0)))
		}
		assertEquals("MPEG-2", listOf(SUSPECT), kinds(frame(V2_MONO, switched = 0, blockType = 0)))
		assertEquals("a short block is fine", DECODABLE, add(frame(V1_STEREO, switched = 3, blockType = 2)))
	}

	@Test
	fun aFrameOfAnotherSizeThanItsHeaderAnnouncesIsSuspect() {
		assertEquals("cut short", listOf(SUSPECT), kinds(frame(V1_STEREO).copyOf(95)))
		assertEquals("followed by other bytes", listOf(SUSPECT), kinds(frame(V1_STEREO).copyOf(97)))
		assertEquals("too short for its header", listOf(SUSPECT), kinds(V1_STEREO.copyOf(3)))
		assertEquals("the smallest frame still holds its side information", listOf(DECODABLE), kinds(frame(V2_SMALLEST)))
	}

	@Test
	fun headersTheDecoderRefusesAreSuspect() {
		for (header in listOf(NO_SYNC, RESERVED_VERSION, LAYER_II, FREE_BITRATE, BAD_BITRATE, RESERVED_RATE)) {
			assertEquals(header.joinToString { "%02x".format(it) }, listOf(SUSPECT), kinds(header.copyOf(96)))
		}
	}

	private fun add(bytes: ByteArray) = check.add(ByteBuffer.wrap(bytes), bytes.size)

	private fun kinds(vararg frames: ByteArray) = MpegFrameCheck().let { fresh -> frames.map { fresh.add(ByteBuffer.wrap(it), it.size) } }

	/**
	 * A frame of the size its header announces with the side information filled in: [part23] bits of
	 * main data per granule and channel, and granule/channel [switched] (in side information order)
	 * using window switching with [blockType].
	 */
	private fun frame(header: ByteArray, mainDataBegin: Int = 0, part23: Int = 0, switched: Int = -1, blockType: Int = 0): ByteArray {
		val mpeg1 = header[1].toInt() and 0x18 == 0x18
		val mono = header[3].toInt() and 0xc0 == 0xc0
		val crc = header[1].toInt() and 1 == 0
		val size = when (header.contentToString()) {
			V2_SMALLEST.contentToString() -> 24
			else -> 96
		}
		val bits = BitWriter(header.copyOf(size), if (crc) 6 else 4)
		val channels = if (mono) 1 else 2
		if (mpeg1) {
			bits.write(mainDataBegin, 9)
			bits.write(0, if (mono) 5 else 3)
			bits.write(0, 4 * channels)
		} else {
			bits.write(mainDataBegin, 8)
			bits.write(0, channels)
		}
		repeat((if (mpeg1) 2 else 1) * channels) { index ->
			bits.write(part23, 12)
			bits.write(0, if (mpeg1) 9 + 8 + 4 else 9 + 8 + 9)
			if (index == switched) {
				bits.write(1, 1)
				bits.write(blockType, 2)
				bits.write(0, 20)
			} else {
				bits.write(0, 1 + 22)
			}
			bits.write(0, if (mpeg1) 3 else 2)
		}
		return bits.bytes
	}

	private class BitWriter(val bytes: ByteArray, byteOffset: Int) {
		private var position = byteOffset * 8

		fun write(value: Int, count: Int) {
			for (bit in count - 1 downTo 0) {
				if (value ushr bit and 1 == 1) bytes[position / 8] = (bytes[position / 8].toInt() or (0x80 ushr position % 8)).toByte()
				position++
			}
		}
	}

	private companion object {
		fun header(vararg bytes: Int) = ByteArray(4) { bytes[it].toByte() }

		/** MPEG-1 layer III, 32 kbps, 48 kHz: 96 bytes. */
		val V1_STEREO = header(0xff, 0xfb, 0x14, 0x00)
		val V1_STEREO_CRC = header(0xff, 0xfa, 0x14, 0x00)

		/** MPEG-2 layer III, 32 kbps, 24 kHz, mono: 96 bytes. */
		val V2_MONO = header(0xff, 0xf3, 0x44, 0xc0)

		/** MPEG-2 layer III, 8 kbps, 24 kHz, mono: 24 bytes. */
		val V2_SMALLEST = header(0xff, 0xf3, 0x14, 0xc0)
		val NO_SYNC = header(0xff, 0x7b, 0x14, 0x00)
		val RESERVED_VERSION = header(0xff, 0xeb, 0x14, 0x00)
		val LAYER_II = header(0xff, 0xfd, 0x14, 0x00)
		val FREE_BITRATE = header(0xff, 0xfb, 0x04, 0x00)
		val BAD_BITRATE = header(0xff, 0xfb, 0xf4, 0x00)
		val RESERVED_RATE = header(0xff, 0xfb, 0x1c, 0x00)
	}
}
