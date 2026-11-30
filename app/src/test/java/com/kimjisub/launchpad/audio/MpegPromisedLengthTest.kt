package com.kimjisub.launchpad.audio

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class MpegPromisedLengthTest {
	private val length = MpegPromisedLength()

	@Test
	fun framesWithoutEarlierDataCountWhole() {
		repeat(3) { add(frame(V1_STEREO, mainDataBegin = 0)) }
		assertEquals(3 * 1_152L, length.samples)
	}

	@Test
	fun framesPointingBeforeTheFirstFrameAreNotPromised() {
		// Each frame adds 100 - 4 - 32 = 64 bytes of main data.
		add(frame(V1_STEREO, mainDataBegin = 10))
		add(frame(V1_STEREO, mainDataBegin = 65))
		add(frame(V1_STEREO, mainDataBegin = 128))
		assertEquals(1_152L, length.samples)
	}

	@Test
	fun checksumMonoAndMpeg2MoveTheSideInformation() {
		add(frame(V1_STEREO_CRC, mainDataBegin = 1))
		assertEquals("no earlier data", 0L, length.samples)
		add(frame(V2_MONO, mainDataBegin = 62, mpeg2 = true))
		assertEquals("100 - 4 - 2 - 32 = 62 bytes are available", 576L, length.samples)
		add(frame(V2_MONO, mainDataBegin = 150, mpeg2 = true))
		assertEquals("62 + 100 - 4 - 9 = 149 bytes are available", 576L, length.samples)
		add(frame(V2_MONO, mainDataBegin = 236, mpeg2 = true))
		assertEquals("149 + 87 = 236 bytes are available", 2 * 576L, length.samples)
	}

	@Test
	fun otherLayersHaveNoEarlierData() {
		add(frame(V1_LAYER2, mainDataBegin = 511))
		assertEquals(1_152L, length.samples)
	}

	@Test
	fun shortOrForeignPacketsPromiseNothing() {
		add(byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte()))
		add(V1_STEREO.copyOf(20))
		add(ByteArray(100))
		assertEquals(0L, length.samples)
	}

	private fun add(bytes: ByteArray) = length.add(ByteBuffer.wrap(bytes), bytes.size)

	private fun frame(header: ByteArray, mainDataBegin: Int, mpeg2: Boolean = false): ByteArray {
		val bytes = header.copyOf(100)
		val at = if (header[1].toInt() and 1 == 0) 6 else 4
		val bits = if (mpeg2) mainDataBegin shl 8 else mainDataBegin shl 7
		bytes[at] = (bits ushr 8).toByte()
		bytes[at + 1] = bits.toByte()
		return bytes
	}

	private companion object {
		fun header(vararg bytes: Int) = ByteArray(4) { bytes[it].toByte() }
		val V1_STEREO = header(0xff, 0xfb, 0x90, 0x00)
		val V1_STEREO_CRC = header(0xff, 0xfa, 0x90, 0x00)
		val V2_MONO = header(0xff, 0xf3, 0x40, 0xc0)
		val V1_LAYER2 = header(0xff, 0xfd, 0x90, 0x00)
	}
}
