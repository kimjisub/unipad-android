package com.kimjisub.launchpad.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Checks that an MP3 converted from a WAV with the encoder delay and padding written in its
 * Xing/LAME header plays the WAV's exact frames: the app's decoder must remove that delay and
 * padding, or every looped sound gains a gap and every pad sound starts late.
 *
 * `assets/converted-mp3/pair.wav` is 0.6 s of stereo 44.1 kHz tone and noise starting at 20 ms
 * (26,460 frames, not a whole number of MP3 frames); `pair.mp3` is the same file converted with
 * `ffmpeg -map_metadata -1 -c:a libmp3lame -b:a 192k -ar 44100 -ac 2 -write_xing 1`, whose header
 * gives 24 × 1152 − 576 − 612 = 26,460 frames.
 *
 * To compare whole packs on a device, push their sound files to [INPUT] first. Each file there is
 * decoded by the same path and its PCM written to the app's external cache folder
 * `converted-mp3-out` as `<name>.pcm` (16-bit interleaved, native byte order) with one
 * `decoded.jsonl` row per file; the host pulls that folder and compares originals and conversions
 * from those buffers. With [INPUT] absent only the fixture pair runs.
 */
@RunWith(AndroidJUnit4::class)
class ConvertedMp3DecodeDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun convertedMp3KeepsTheWavFramesAndStart() {
        val work = File(instrumentation.targetContext.cacheDir, "converted-mp3").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val wav = decodeAsset(work, "pair.wav")
            val mp3 = decodeAsset(work, "pair.mp3")
            assertEquals("sample rate", wav.sampleRate, mp3.sampleRate)
            assertEquals("channels", wav.channels, mp3.channels)
            assertTrue("MP3 has ${mp3.numFrames} frames, WAV ${wav.numFrames}", abs(mp3.numFrames - wav.numFrames) <= 1)
            assertEquals("MP3 start against the WAV, in frames", 0, lag(wav, mp3))
            exportListedSounds(work)
        } finally {
            work.deleteRecursively()
        }
    }

    /**
     * The first MP3 a decoder handles is decoded one frame per input and then checked with frames
     * sharing inputs; once the device's decoder passed, later files are packed. Both must give the
     * WAV's exact frames, and the packed result must be the unpacked one sample for sample.
     */
    @Test
    fun packedInputGivesTheSameFramesAsOneFramePerInput() {
        // Only the decoders measured with packed input get it; on any other there is nothing to compare.
        val (decoderName, component) = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_MPEG).run {
            try {
                name to AudioFileDecoder.componentName(this, Build.VERSION.SDK_INT)
            } finally {
                release()
            }
        }
        assumeTrue(
            "$component (created as $decoderName) is not a decoder measured with packed input",
            AudioFileDecoder.packsOn(component),
        )
        val work = File(instrumentation.targetContext.cacheDir, "converted-mp3-packed").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val decoder = AudioFileDecoder()
            val wav = decodeAsset(work, "pair.wav")
            val mp3 = File(work, "pair.mp3")
            instrumentation.context.assets.open("$FIXTURES/pair.mp3").use { input -> mp3.outputStream().use(input::copyTo) }
            val unpacked = decoder.decode(mp3, { false }) ?: throw AssertionError("unpacked MP3 did not decode")
            assertEquals("verdict after the first MP3", 1, decoder.packedInputVerdicts.size)
            assertTrue("this device's MP3 decoder was refused packed input: ${decoder.packedInputVerdicts}", decoder.packedInputVerdicts.values.single())
            val packed = decoder.decode(mp3, { false }) ?: throw AssertionError("packed MP3 did not decode")
            assertEquals("frames", unpacked.numFrames, packed.numFrames)
            assertTrue("packed PCM differs", unpacked.pcm.copyOf(unpacked.numFrames * unpacked.channels).contentEquals(packed.pcm.copyOf(packed.numFrames * packed.channels)))
            assertTrue("MP3 has ${packed.numFrames} frames, WAV ${wav.numFrames}", abs(packed.numFrames - wav.numFrames) <= 1)
            assertEquals("MP3 start against the WAV, in frames", 0, lag(wav, packed))
        } finally {
            work.deleteRecursively()
        }
    }

    private fun decodeAsset(work: File, name: String): OboeAudioEngine.DecodedAudio {
        val file = File(work, name)
        instrumentation.context.assets.open("$FIXTURES/$name").use { input -> file.outputStream().use(input::copyTo) }
        return OboeAudioEngine.decodeOnly(file) ?: throw AssertionError("$name did not decode")
    }

    /** Offset of [other] against [reference], within ±[MAX_LAG] frames, by cross-correlating the channel mean. */
    private fun lag(reference: OboeAudioEngine.DecodedAudio, other: OboeAudioEngine.DecodedAudio): Int {
        fun mean(audio: OboeAudioEngine.DecodedAudio, frame: Int) =
            (0 until audio.channels).sumOf { audio.pcm[frame * audio.channels + it].toDouble() }
        val span = minOf(reference.numFrames, other.numFrames, reference.sampleRate) - 2 * MAX_LAG
        return (-MAX_LAG..MAX_LAG).maxBy { shift ->
            (MAX_LAG until MAX_LAG + span).sumOf { mean(reference, it) * mean(other, it + shift) }
        }
    }

    /**
     * The app cannot read the shell's folder, so files come in through the shell's `cat`; the
     * results stay in the app's external cache, which `adb pull` can read, until the next run.
     */
    private fun exportListedSounds(work: File) {
        // `-p` marks folders; the instrumentation shell splits arguments at spaces without quoting.
        val entries = run("ls -p $INPUT").lines().filter { it.isNotBlank() }
        if (entries.isEmpty()) return
        val results = File(checkNotNull(instrumentation.targetContext.externalCacheDir), "converted-mp3-out").apply {
            deleteRecursively()
            mkdirs()
        }
        val rows = File(results, "decoded.jsonl")
        for (entry in entries) {
            val name = entry.removeSuffix("/")
            val row = JSONObject().put("name", name).put("api", Build.VERSION.SDK_INT)
            when {
                entry.endsWith("/") -> row.put("skipped", "folder")
                name.any(Char::isWhitespace) -> row.put("skipped", "name contains whitespace, which the shell copy cannot pass")
                else -> exportOne(work, results, name, row)
            }
            rows.appendText(row.toString() + "\n")
        }
        assertEquals("Rows written", entries.size, rows.readLines().size)
    }

    private fun exportOne(work: File, results: File, name: String, row: JSONObject) {
        val input = File(work, name)
        try {
            shell("cat $INPUT/$name").use { stream -> input.outputStream().use(stream::copyTo) }
            row.put("bytes", input.length())
            // Nothing copied is the copy's failure, not the decoder's.
            if (input.length() == 0L) {
                row.put("copy_failed", true)
                return
            }
            val started = System.nanoTime()
            val decoded = runCatching { OboeAudioEngine.decodeOnly(input) }
            row.put("decodeMs", (System.nanoTime() - started) / 1_000_000.0)
            decoded.onSuccess { audio ->
                if (audio == null) {
                    row.put("decoded", false)
                } else {
                    row.put("decoded", true).put("sampleRate", audio.sampleRate).put("channels", audio.channels)
                        .put("frames", audio.numFrames)
                    // A long sound must not end the run: write in chunks and keep a failure on this row.
                    runCatching { writePcm(File(results, "$name.pcm"), audio.pcm, audio.numFrames * audio.channels) }
                        .onFailure { row.put("pcm_error", it.toString()) }
                }
            }.onFailure { row.put("decoded", false).put("error", it.toString()) }
            if (row.optBoolean("decoded").not()) row.put("track", describeTrack(input))
        } finally {
            input.delete()
        }
    }

    private fun writePcm(file: File, pcm: ShortArray, samples: Int) {
        val chunk = ByteBuffer.allocate(PCM_CHUNK_SAMPLES * 2).order(ByteOrder.nativeOrder())
        file.outputStream().channel.use { channel ->
            var offset = 0
            while (offset < samples) {
                val count = minOf(PCM_CHUNK_SAMPLES, samples - offset)
                chunk.clear()
                chunk.asShortBuffer().put(pcm, offset, count)
                chunk.limit(count * 2)
                while (chunk.hasRemaining()) channel.write(chunk)
                offset += count
            }
        }
    }

    /** What the platform extractor reports for a file the decoder refused, to tell the file's fault from the decoder's. */
    private fun describeTrack(file: File): String = runCatching {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            if (extractor.trackCount == 0) return@runCatching "no track"
            extractor.selectTrack(0)
            var packets = 0
            var bytes = 0L
            while (extractor.sampleTime >= 0) {
                packets++
                bytes += extractor.sampleSize
                extractor.advance()
            }
            "${extractor.getTrackFormat(0)}; packets=$packets; packetBytes=$bytes"
        } finally {
            extractor.release()
        }
    }.getOrElse { "extractor failed: $it" }

    private fun shell(command: String): InputStream =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))

    /** The command's output; reading it to the end waits for the command to finish. The command runs without a shell. */
    private fun run(command: String): String = shell(command).use { String(it.readBytes()) }

    private companion object {
        const val FIXTURES = "converted-mp3"
        const val INPUT = "/data/local/tmp/unipad_converted_mp3/in"
        const val MAX_LAG = 64
        const val PCM_CHUNK_SAMPLES = 65_536
    }
}
