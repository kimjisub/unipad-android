package com.kimjisub.launchpad.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Pcm16WaveTest {
	@get:Rule val dir = TemporaryFolder()

	private val stereo = ShortArray(40_000) { (it * 37 - 20_000).toShort() } // more than one read chunk

	@Test
	fun stereoSamplesAreReadAsTheyAreStored() {
		val decoded = readPcm16Wave(wave(stereo), { false })!!

		assertArrayEquals(stereo, decoded.pcm)
		assertEquals(20_000, decoded.numFrames)
		assertEquals(2, decoded.channels)
		assertEquals(44_100, decoded.sampleRate)
	}

	@Test
	fun monoAndChunksAroundTheDataKeepOnlyTheDataChunk() {
		val pcm = shortArrayOf(1, -1, Short.MAX_VALUE, Short.MIN_VALUE, 0)
		val file = wave(pcm, channels = 1, rate = 22_050,
			before = listOf(chunk("LIST", ByteArray(26))), after = listOf(chunk("LIST", ByteArray(10)), chunk("data", ByteArray(8))))

		val decoded = readPcm16Wave(file, { false })!!

		assertArrayEquals(pcm, decoded.pcm)
		assertEquals(5, decoded.numFrames)
		assertEquals(1, decoded.channels)
		assertEquals(22_050, decoded.sampleRate)
	}

	@Test
	fun aRiffSizeLargerThanTheFileStillReadsTheWholeDataChunk() {
		val file = wave(stereo, riffSize = 0x7fffffff)
		assertArrayEquals(stereo, readPcm16Wave(file, { false })!!.pcm)
	}

	@Test
	fun everyOtherLayoutIsLeftToThePlatformDecoder() {
		val cases = mapOf(
			"24-bit" to wave(stereo, bits = 24, align = 6),
			"8-bit" to wave(stereo, bits = 8, align = 2),
			"float" to wave(stereo, tag = 3, bits = 32, align = 8),
			"extensible" to wave(stereo, tag = 0xfffe),
			"three channels" to wave(ShortArray(30), channels = 3, align = 6),
			"unlisted rate" to wave(stereo, rate = 44_000),
			"data before format" to file("early.wav", bytes("RIFF", 4 + 8 + 4 + 24, "WAVE") + chunk("data", ByteArray(4)) + fmt(1, 2, 44_100, 4, 16)),
			"odd chunk before data" to wave(stereo, before = listOf(chunk("JUNK", ByteArray(3)))),
			"data past the file end" to wave(stereo).also { it.writeBytes(it.readBytes().copyOf(it.length().toInt() - 2)) },
			"partial frame" to wave(ShortArray(3)),
			"riff size short of the data" to wave(stereo, riffSize = 100),
			"empty data" to wave(ShortArray(0)),
			"no data chunk" to file("nodata.wav", bytes("RIFF", 4 + 24, "WAVE") + fmt(1, 2, 44_100, 4, 16)),
			"not RIFF" to file("mp3.wav", ByteArray(64) { 0xff.toByte() }),
			"too short" to file("short.wav", "RIFF".toByteArray()),
		)
		for ((name, file) in cases) assertNull(name, readPcm16Wave(file, { false }))
	}

	@Test
	fun anInterruptionStopsTheRead() {
		val file = wave(stereo)
		assertThrows(OboeAudioEngine.DecodeInterruptedException::class.java) { readPcm16Wave(file, { true }) }
	}

	@Test
	fun theDecoderReadsADirectWaveWithoutCreatingADecoderAndCountsOneAllocation() {
		val allocations = mutableListOf<Pair<Int, Int>>()
		val decoder = AudioFileDecoder(createCodec = { throw AssertionError("no decoder for a 16-bit PCM WAVE file") })

		val decoded = decoder.decode(wave(stereo), { false }) { old, new -> allocations += old to new }!!

		assertArrayEquals(stereo, decoded.pcm)
		assertEquals(listOf(0 to stereo.size), allocations)
	}

	@Test
	fun anyOtherWaveAndEveryWaveWithoutDirectReadingStillGoToThePlatform() {
		val opened = mutableListOf<String>()
		val open: (File) -> AudioPacketSource? = { opened += it.name; null }

		assertNull(AudioFileDecoder(openSource = open).decode(wave(stereo, bits = 24, align = 6), { false }))
		assertNull(AudioFileDecoder(openSource = open, readsWaveDirectly = false).decode(wave(stereo), { false }))

		assertEquals(listOf("w0.wav", "w1.wav"), opened)
	}

	@Test
	fun writtenWaveIsReadBackDirectlyWithTheSameSamplesAndLayout() {
		for ((channels, rate) in listOf(2 to 44_100, 1 to 48_000, 2 to 32_000)) {
			val file = File(dir.root, "written-$channels-$rate.wav")
			// A decoder buffer longer than its frames: only numFrames * channels samples belong to the sound.
			val frames = (stereo.size - 6) / channels
			writePcm16Wave(file, OboeAudioEngine.DecodedAudio(stereo, frames, channels, rate))

			val read = readPcm16Wave(file, { false })!!
			assertArrayEquals(stereo.copyOf(frames * channels), read.pcm)
			assertEquals(frames, read.numFrames)
			assertEquals(channels, read.channels)
			assertEquals(rate, read.sampleRate)
			assertEquals(44L + frames * channels * 2, file.length())
		}
	}

	private var count = 0

	private fun wave(
		pcm: ShortArray, channels: Int = 2, rate: Int = 44_100, tag: Int = 1, bits: Int = 16, align: Int = channels * 2,
		before: List<ByteArray> = emptyList(), after: List<ByteArray> = emptyList(), riffSize: Int? = null,
	): File {
		val data = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(pcm) }.array()
		val body = ByteArrayOutputStream().apply {
			write("WAVE".toByteArray())
			write(fmt(tag, channels, rate, align, bits))
			before.forEach(::write)
			write(chunk("data", data))
			after.forEach(::write)
		}.toByteArray()
		return file("w${count++}.wav", bytes("RIFF", riffSize ?: body.size) + body)
	}

	private fun fmt(tag: Int, channels: Int, rate: Int, align: Int, bits: Int) = chunk("fmt ",
		ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putShort(tag.toShort()).putShort(channels.toShort())
			.putInt(rate).putInt(rate * align).putShort(align.toShort()).putShort(bits.toShort()).array())

	private fun chunk(id: String, payload: ByteArray) =
		ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN).put(id.toByteArray()).putInt(payload.size).put(payload).array()

	private fun bytes(id: String, size: Int, tail: String = "") =
		ByteBuffer.allocate(8 + tail.length).order(ByteOrder.LITTLE_ENDIAN).put(id.toByteArray()).putInt(size).put(tail.toByteArray()).array()

	private fun file(name: String, content: ByteArray) = File(dir.root, name).apply { writeBytes(content) }
}
