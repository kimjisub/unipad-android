package com.kimjisub.launchpad.audio

import android.media.MediaExtractor
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * MP3 files the platform hands to an extractor for another format still decode, and the app's own
 * reading of the MPEG frames gives exactly what the platform's MP3 extractor gives.
 *
 * The fixtures are the 0.3 s generated tones of `mpeg-fallback/README.md`. `info-colon.mp3` is `info.mp3`
 * with a `:` and a `=` in the zeroed side information of its Info frame, which no decoder reads: a
 * MIDI extractor (seen on a Galaxy S22+ with Android 16 and on Google's Android 17 emulator) claims it and
 * reports no track, so there the first test decodes it through the app's reader, and elsewhere through the
 * platform's.
 */
@RunWith(AndroidJUnit4::class)
class MpegFallbackDecodeDeviceTest {
	private val instrumentation = InstrumentationRegistry.getInstrumentation()

	@get:Rule
	val dir = TemporaryFolder(instrumentation.targetContext.cacheDir)

	@Test
	fun mp3ThatLooksLikeARingtoneDecodesLikeTheSameFileWithoutThoseBytes() {
		val original = OboeAudioEngine.decodeOnly(fixture("info.mp3")) ?: throw AssertionError("info.mp3 did not decode")
		val misreadFile = fixture("info-colon.mp3")
		Log.i(TAG, "info-colon.mp3: the platform extractor sees ${tracks(misreadFile)} on API ${Build.VERSION.SDK_INT}")
		val misread = OboeAudioEngine.decodeOnly(misreadFile) ?: throw AssertionError("info-colon.mp3 did not decode")
		assertTrue("info.mp3 has ${original.numFrames} frames, the tone 13,230", abs(original.numFrames - TONE_FRAMES) <= 1)
		assertSame("info-colon.mp3", original, misread)
	}

	@Test
	fun mpegFramesDecodeAsThroughThePlatformExtractor() {
		val platform = AudioFileDecoder()
		val frames = AudioFileDecoder(openSource = { MpegPacketSource.open(it) })
		for (name in listOf("plain.mp3", "id3-plain.mp3", "info.mp3", "info-22050-mono.mp3")) {
			val file = fixture(name)
			val expected = platform.decode(file, { false }) ?: throw AssertionError("$name did not decode through the platform extractor")
			val actual = frames.decode(file, { false }) ?: throw AssertionError("$name did not decode from its MPEG frames")
			Log.i(TAG, "$name rate=${actual.sampleRate} channels=${actual.channels} frames=${actual.numFrames}")
			assertSame(name, expected, actual)
		}
	}

	private fun assertSame(name: String, expected: OboeAudioEngine.DecodedAudio, actual: OboeAudioEngine.DecodedAudio) {
		assertEquals("$name sample rate", expected.sampleRate, actual.sampleRate)
		assertEquals("$name channels", expected.channels, actual.channels)
		assertEquals("$name frames", expected.numFrames, actual.numFrames)
		val samples = expected.numFrames * expected.channels
		assertTrue("$name PCM differs", expected.pcm.copyOf(samples).contentEquals(actual.pcm.copyOf(samples)))
	}

	private fun fixture(name: String): File = File(dir.root, name).also { file ->
		instrumentation.context.assets.open("mpeg-fallback/$name").use { input -> file.outputStream().use(input::copyTo) }
	}

	private fun tracks(file: File): String = runCatching {
		val extractor = MediaExtractor()
		try {
			extractor.setDataSource(file.path)
			"${extractor.trackCount} track(s)" + (0 until extractor.trackCount).joinToString("") { "; ${extractor.getTrackFormat(it)}" }
		} finally {
			extractor.release()
		}
	}.getOrElse { "an error: $it" }

	private companion object {
		const val TAG = "MpegFallbackDecode"
		const val TONE_FRAMES = 13_230
	}
}
