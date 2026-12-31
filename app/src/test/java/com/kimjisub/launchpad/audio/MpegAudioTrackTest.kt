package com.kimjisub.launchpad.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Frame positions and gapless values are FFmpeg's (`ffprobe -show_entries packet=pos,size:packet_side_data`;
 * FFmpeg reports the LAME delay and padding with the decoder's own 529-frame delay moved from one to
 * the other), so the walk is checked against another reader than the one under test.
 */
class MpegAudioTrackTest {
	@get:Rule val temporary = TemporaryFolder()

	private fun bytes(name: String): ByteArray = javaClass.getResourceAsStream("/mpeg-fallback/$name")!!.use { it.readBytes() }

	private fun track(content: ByteArray): MpegAudioTrack {
		val file = temporary.newFile()
		file.writeBytes(content)
		return AudioData(file).use(::mpegAudioTrack)
	}

	private fun track(name: String) = track(bytes(name))

	/** The 13 frames of the 0.3 s 128 kbps stereo tone, starting at [first]. */
	private fun stereoToneOffsets(first: Long) = LongArray(13) { if (it == 0) first else first + 417 + 418L * (it - 1) }

	@Test fun plainFramesAreEveryFrameFromTheStart() {
		val track = track("plain.mp3")
		assertEquals("audio/mpeg", track.mime)
		assertEquals(44_100, track.sampleRate)
		assertEquals(2, track.channels)
		assertEquals(128_000, track.bitRate)
		assertNull(track.encoderDelay)
		assertNull(track.encoderPadding)
		assertArrayEquals(stereoToneOffsets(0), track.offsets)
		assertArrayEquals(IntArray(13) { if (it == 0) 417 else 418 }, track.sizes)
		assertArrayEquals(IntArray(13) { 1152 }, track.samples)
	}

	@Test fun leadingId3TagIsSkipped() {
		assertArrayEquals(stereoToneOffsets(36), track("id3-plain.mp3").offsets)
	}

	@Test fun infoFrameIsSkippedAndItsLameDelayAndPaddingKept() {
		val track = track("info.mp3")
		assertEquals(576, track.encoderDelay)
		assertEquals(1170, track.encoderPadding)
		assertArrayEquals(stereoToneOffsets(417), track.offsets)
	}

	@Test fun mpeg2MonoInfoFrameOfAnotherBitRateIsSkipped() {
		val track = track("info-22050-mono.mp3")
		assertEquals("audio/mpeg", track.mime)
		assertEquals(22_050, track.sampleRate)
		assertEquals(1, track.channels)
		assertEquals(32_000, track.bitRate)
		assertEquals(576, track.encoderDelay)
		assertEquals(873, track.encoderPadding)
		assertEquals(14, track.offsets.size)
		assertEquals(182L, track.offsets.first())
		assertEquals(1540L, track.offsets.last())
		assertEquals(1645L, track.offsets.last() + track.sizes.last())
		assertArrayEquals(IntArray(14) { 576 }, track.samples)
	}

	/** The platform's MIDI extractor claims this file, so on Android 16 and 17 it reaches the app's own reader. */
	@Test fun bytesThatLookLikeARingtoneHeaderChangeNothing() {
		val original = track("info.mp3")
		val misread = track("info-colon.mp3")
		assertArrayEquals(original.offsets, misread.offsets)
		assertArrayEquals(original.sizes, misread.sizes)
		assertEquals(original.encoderDelay, misread.encoderDelay)
		assertEquals(original.encoderPadding, misread.encoderPadding)
	}

	@Test fun lostSyncIsFoundAgainAtTheNextFrame() {
		val plain = bytes("plain.mp3")
		val junkAt = 417 + 418 * 3
		val track = track(plain.copyOfRange(0, junkAt) + ByteArray(5) { 0x55 } + plain.copyOfRange(junkAt, plain.size))
		val expected = stereoToneOffsets(0).map { if (it >= junkAt) it + 5 else it }.toLongArray()
		assertArrayEquals(expected, track.offsets)
	}

	@Test fun aFrameTheFileEndsInsideIsDropped() {
		val plain = bytes("plain.mp3")
		val track = track(plain.copyOf(plain.size - 1))
		assertArrayEquals(stereoToneOffsets(0).copyOf(12), track.offsets)
	}

	/** The platform extractor takes a frame as the first only when three more frame headers of its stream follow. */
	@Test fun withoutThreeFollowingHeadersThereIsNoTrack() {
		val plain = bytes("plain.mp3")
		val fourthHeader = 417 + 418 * 2
		// The fourth frame is cut short, so it is dropped, but its header still confirms the first.
		assertEquals(3, track(plain.copyOf(fourthHeader + 4)).offsets.size)
		val invalid = runCatching { track(plain.copyOf(fourthHeader + 3)) }.exceptionOrNull()
		assertEquals(InvalidAudio::class.java, invalid?.javaClass)
	}

	@Test fun nonMpegDataIsNoTrack() {
		val file: File = temporary.newFile()
		file.writeBytes(ByteArray(4096) { (it * 31).toByte() })
		assertEquals(InvalidAudio::class.java, runCatching { AudioData(file).use(::mpegAudioTrack) }.exceptionOrNull()?.javaClass)
	}
}
