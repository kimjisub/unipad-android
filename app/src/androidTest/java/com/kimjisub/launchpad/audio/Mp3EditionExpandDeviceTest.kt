package com.kimjisub.launchpad.audio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kimjisub.launchpad.unipack.Mp3EditionExpander
import com.kimjisub.launchpad.unipack.UniPackFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

/**
 * A store pack received in its MP3 edition is stored as the original WAV pack: with the device's
 * own decoder, the MP3 of `assets/converted-mp3` becomes a 16-bit PCM WAVE file with the WAV's
 * rate, channels and 26,460 frames (within one frame), starting where the WAV starts, which the
 * pack reader then opens by reading it directly instead of decoding.
 */
@RunWith(AndroidJUnit4::class)
class Mp3EditionExpandDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun editionSoundIsStoredAsTheOriginalWaveAndThePackOpens() {
        val work = File(instrumentation.targetContext.cacheDir, "mp3-edition").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val original = File(work, "original.wav").also { copyAsset("pair.wav", it) }
            val pack = File(work, "pack").apply { mkdirs() }
            File(pack, "info").writeText("title=Edition\nproducerName=Test\nbuttonX=8\nbuttonY=8\nchain=1\n")
            File(pack, "keySound").writeText("1 1 1 pair.mp3\n1 1 2 pair.mp3 0\n")
            copyAsset("pair.mp3", File(pack, "sounds/pair.mp3").apply { parentFile!!.mkdirs() })

            assertEquals(1, Mp3EditionExpander().expand(pack, { false }))

            assertEquals("1 1 1 pair.wav\n1 1 2 pair.wav 0\n", File(pack, "keySound").readText())
            assertFalse(File(pack, "sounds/pair.mp3").exists())
            val stored = File(pack, "sounds/pair.wav")
            val layout = RandomAccessFile(stored, "r").use(::pcm16WaveLayout)
            assertNotNull("not a WAVE file the pack reader reads directly", layout)
            val wav = readPcm16Wave(original, { false })!!
            val decoded = readPcm16Wave(stored, { false })!!
            assertEquals("sample rate", wav.sampleRate, decoded.sampleRate)
            assertEquals("channels", wav.channels, decoded.channels)
            assertTrue("stored ${decoded.numFrames} frames, WAV ${wav.numFrames}", abs(decoded.numFrames - wav.numFrames) <= 1)
            assertEquals("start against the WAV, in frames", 0, lag(wav, decoded))

            val opened = UniPackFolder(pack).load().loadDetail()
            assertFalse(opened.errorDetail, opened.criticalError)
            assertEquals(2, opened.soundCount)
        } finally {
            work.deleteRecursively()
        }
    }

    private fun copyAsset(name: String, to: File) =
        instrumentation.context.assets.open("converted-mp3/$name").use { input -> to.outputStream().use(input::copyTo) }

    /** Offset of [other] against [reference], within ±[MAX_LAG] frames, by cross-correlating the channel mean. */
    private fun lag(reference: OboeAudioEngine.DecodedAudio, other: OboeAudioEngine.DecodedAudio): Int {
        fun mean(audio: OboeAudioEngine.DecodedAudio, frame: Int) =
            (0 until audio.channels).sumOf { audio.pcm[frame * audio.channels + it].toDouble() }
        val span = minOf(reference.numFrames, other.numFrames, reference.sampleRate) - 2 * MAX_LAG
        return (-MAX_LAG..MAX_LAG).maxBy { shift ->
            (MAX_LAG until MAX_LAG + span).sumOf { mean(reference, it) * mean(other, it + shift) }
        }
    }

    private companion object {
        const val MAX_LAG = 64
    }
}
