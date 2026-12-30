package com.kimjisub.launchpad.audio

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Compressed packets of one audio track in decoding order, and the format a decoder is configured with. */
internal interface AudioPacketSource : Closeable {
    val format: MediaFormat

    /** Copies the current packet to the start of [buffer]; returns its size, or -1 after the last packet. */
    fun readPacket(buffer: ByteBuffer): Int

    /** Presentation time of the current packet. */
    val packetTimeUs: Long

    fun advance()
}

/**
 * Opens the file's first usable audio track with the platform extractor. Older extractors may
 * report Opus in MP4 as application/octet-stream or audio/unknown, without audio metadata, and a
 * platform may give an MP3 file to an extractor for another format that finds no track in it.
 * When no usable track is found, the MP4 Opus reader validates the file and reads its sample tables,
 * and failing that the MPEG frames are read as the platform's MP3 extractor reads them.
 */
internal fun openAudioPacketSource(file: File): AudioPacketSource? {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME)
            if (mime?.startsWith("audio/") == true && mime != "audio/unknown" &&
                format.containsKey(MediaFormat.KEY_SAMPLE_RATE) && format.getInteger(MediaFormat.KEY_SAMPLE_RATE) > 0 &&
                format.containsKey(MediaFormat.KEY_CHANNEL_COUNT) && format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) > 0
            ) {
                extractor.selectTrack(i)
                return ExtractorPacketSource(extractor, format)
            }
        }
    } catch (e: Exception) {
        extractor.release()
        throw e
    }
    extractor.release()
    return Mp4OpusPacketSource.open(file) ?: MpegPacketSource.open(file)
}

private class ExtractorPacketSource(
    private val extractor: MediaExtractor,
    override val format: MediaFormat,
) : AudioPacketSource {
    override fun readPacket(buffer: ByteBuffer): Int = extractor.readSampleData(buffer, 0)
    override val packetTimeUs: Long get() = extractor.sampleTime
    override fun advance() {
        extractor.advance()
    }
    override fun close() = extractor.release()
}

internal class Mp4OpusPacketSource private constructor(
    private val file: RandomAccessFile,
    private val track: Mp4OpusTrack,
) : AudioPacketSource {
    private var index = 0
    private var framesBefore = 0L
    private val packet = ByteArray(track.sizes.maxOrNull() ?: 0)

    /** Configured as Android's own MP4 and Ogg extractors configure the Opus decoder. */
    override val format: MediaFormat = MediaFormat.createAudioFormat(
        MediaFormat.MIMETYPE_AUDIO_OPUS, OPUS_RATE, track.channels,
    ).apply {
        setByteBuffer("csd-0", ByteBuffer.wrap(track.head))
        setByteBuffer("csd-1", nanoseconds(track.preSkip * 1_000_000_000L / OPUS_RATE))
        setByteBuffer("csd-2", nanoseconds(SEEK_PRE_ROLL_NS))
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, packet.size)
    }

    override fun readPacket(buffer: ByteBuffer): Int {
        if (index >= track.sizes.size) return -1
        val size = track.sizes[index]
        check(size <= buffer.capacity()) { "Opus packet of $size bytes exceeds the decoder input buffer" }
        file.seek(track.offsets[index])
        file.readFully(packet, 0, size)
        buffer.clear()
        buffer.put(packet, 0, size)
        return size
    }

    override val packetTimeUs: Long get() = framesBefore * 1_000_000L / OPUS_RATE

    override fun advance() {
        framesBefore += track.frames[index]
        index++
    }

    override fun close() = file.close()

    companion object {
        private const val OPUS_RATE = 48_000

        /** RFC 7845 section 4.6 recommends decoding 80 ms before a seek target. */
        private const val SEEK_PRE_ROLL_NS = 80_000_000L

        private fun nanoseconds(value: Long): ByteBuffer =
            ByteBuffer.allocate(Long.SIZE_BYTES).order(ByteOrder.nativeOrder()).putLong(value).apply { flip() }

        /** Null when the file is not an MP4 whose first sound track is Opus. */
        fun open(file: File): Mp4OpusPacketSource? {
            val track = try {
                AudioData(file).use(::mp4OpusTrack)
            } catch (_: InvalidAudio) {
                return null
            }
            return Mp4OpusPacketSource(RandomAccessFile(file, "r"), track)
        }
    }
}

/** The frames of an MPEG audio file, one per packet, configured as the platform's MP3 extractor configures them. */
internal class MpegPacketSource private constructor(
    private val file: RandomAccessFile,
    private val track: MpegAudioTrack,
) : AudioPacketSource {
    private var index = 0
    private var samplesBefore = 0L
    private val packet = ByteArray(track.sizes.maxOrNull() ?: 0)

    override val format: MediaFormat = MediaFormat.createAudioFormat(track.mime, track.sampleRate, track.channels).apply {
        setInteger(MediaFormat.KEY_BIT_RATE, track.bitRate)
        track.encoderDelay?.let { setInteger(ENCODER_DELAY, it) }
        track.encoderPadding?.let { setInteger(ENCODER_PADDING, it) }
    }

    override fun readPacket(buffer: ByteBuffer): Int {
        if (index >= track.sizes.size) return -1
        val size = track.sizes[index]
        check(size <= buffer.capacity()) { "MPEG frame of $size bytes exceeds the decoder input buffer" }
        file.seek(track.offsets[index])
        file.readFully(packet, 0, size)
        buffer.clear()
        buffer.put(packet, 0, size)
        return size
    }

    override val packetTimeUs: Long get() = samplesBefore * 1_000_000L / track.sampleRate

    override fun advance() {
        samplesBefore += track.samples[index]
        index++
    }

    override fun close() = file.close()

    companion object {
        // MediaFormat names these keys only from API 30; the MP3 extractor sets them on every version.
        private const val ENCODER_DELAY = "encoder-delay"
        private const val ENCODER_PADDING = "encoder-padding"

        /** Null when the platform's MP3 extractor would find no MPEG audio in the file either. */
        fun open(file: File): MpegPacketSource? {
            val track = try {
                AudioData(file).use(::mpegAudioTrack)
            } catch (_: InvalidAudio) {
                return null
            }
            if (track.sizes.isEmpty()) return null
            return MpegPacketSource(RandomAccessFile(file, "r"), track)
        }
    }
}
