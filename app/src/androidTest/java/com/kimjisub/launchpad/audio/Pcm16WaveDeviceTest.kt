package com.kimjisub.launchpad.audio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * A 16-bit PCM WAVE file read directly must give exactly what this device's own decoder gives for it:
 * every sample rate read directly, mono and stereo, and the chunk layouts packs ship (extra chunks
 * before and after the data, a RIFF size that does not match the file).
 */
@RunWith(AndroidJUnit4::class)
class Pcm16WaveDeviceTest {
	@get:Rule
	val dir = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

	private val platform = AudioFileDecoder(readsWaveDirectly = false)

	@Test
	fun directReadingMatchesThePlatformDecoder() {
		val random = Random(7199)
		var compared = 0
		for (rate in listOf(8_000, 11_025, 16_000, 22_050, 24_000, 32_000, 44_100, 48_000, 88_200, 96_000))
			for (channels in 1..2)
				for (layout in Layout.entries) {
					// About 0.2 s of noise, an odd frame count, and the full sample range at both ends.
					val pcm = ShortArray((rate / 5 + 1) * channels) { random.nextInt(-32_768, 32_768).toShort() }
					pcm[0] = Short.MIN_VALUE
					pcm[pcm.size - 1] = Short.MAX_VALUE
					val file = File(dir.root, "$rate-$channels-$layout.wav").apply { writeBytes(layout.wave(pcm, channels, rate)) }
					assertSame("$rate Hz, $channels ch, $layout", file)
					compared++
				}
		assertEquals(80, compared)
	}

	private fun assertSame(name: String, file: File) {
		val direct = readPcm16Wave(file, { false }) ?: throw AssertionError("$name: not read directly")
		val decoded = platform.decode(file, { false }) ?: throw AssertionError("$name: the platform decoder failed")
		assertEquals(name, decoded.sampleRate, direct.sampleRate)
		assertEquals(name, decoded.channels, direct.channels)
		assertEquals(name, decoded.numFrames, direct.numFrames)
		val samples = decoded.numFrames * decoded.channels
		val first = (0 until samples).firstOrNull { decoded.pcm[it] != direct.pcm[it] }
		assertEquals("$name: first differing sample", null, first)
		assertEquals(name, samples, direct.pcm.size)
	}

	private enum class Layout {
		PLAIN, CHUNKS_AROUND_DATA, RIFF_SIZE_LARGER, RIFF_SIZE_SMALLER_THAN_TRAILING_CHUNKS;

		fun wave(pcm: ShortArray, channels: Int, rate: Int): ByteArray {
			val data = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(pcm) }.array()
			val body = ByteArrayOutputStream().apply {
				write("WAVE".toByteArray())
				if (this@Layout == CHUNKS_AROUND_DATA) write(chunk("LIST", "INFOISFT\u0006\u0000\u0000\u0000Tool\u0000\u0000".toByteArray()))
				write(chunk("fmt ", ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putShort(1).putShort(channels.toShort())
					.putInt(rate).putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16).array()))
				if (this@Layout == CHUNKS_AROUND_DATA) write(chunk("JUNK", ByteArray(28)))
				write(chunk("data", data))
				if (this@Layout != PLAIN) write(chunk("id3 ", ByteArray(64) { it.toByte() }))
			}.toByteArray()
			val riffSize = when (this) {
				RIFF_SIZE_LARGER -> body.size + 4096
				RIFF_SIZE_SMALLER_THAN_TRAILING_CHUNKS -> body.size - 72
				else -> body.size
			}
			return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(riffSize).array() + body
		}

		private fun chunk(id: String, payload: ByteArray) =
			ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN).put(id.toByteArray()).putInt(payload.size).put(payload).array()
	}
}
