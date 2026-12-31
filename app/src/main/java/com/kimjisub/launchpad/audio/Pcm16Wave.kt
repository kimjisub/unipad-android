package com.kimjisub.launchpad.audio

import com.kimjisub.launchpad.audio.OboeAudioEngine.DecodeInterruptedException
import com.kimjisub.launchpad.audio.OboeAudioEngine.DecodedAudio
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Reads the samples of a 16-bit PCM WAVE file straight from the file. Such a file is already what the
 * platform decoder produces, which only copies its data chunk through, yet creating, configuring and
 * releasing that decoder took most of the time a pack with many short WAV files needed to prepare.
 *
 * Only a layout every Android version's extractor reads the same way is taken: plain PCM (format tag 1)
 * at 16 bits with one or two channels, the format chunk before the first data chunk, no odd-sized chunk
 * before it (the extractor does not skip a pad byte), and a data chunk of whole frames that ends inside
 * both the file and the RIFF size. Every other file returns null and goes to the platform decoder as
 * before. [interrupted] is polled between reads, as the decoder polls it between its steps.
 */
internal fun readPcm16Wave(
	file: File,
	interrupted: () -> Boolean,
	onAllocation: ((Int, Int) -> Unit)? = null,
): DecodedAudio? = try {
	RandomAccessFile(file, "r").use { input ->
		val layout = pcm16WaveLayout(input) ?: return null
		val samples = (layout.dataBytes / 2).toInt()
		onAllocation?.invoke(0, samples)
		val pcm = ShortArray(samples)
		val chunk = readBuffer.get()!!
		input.seek(layout.dataOffset)
		var read = 0
		while (read < samples) {
			if (interrupted()) throw DecodeInterruptedException()
			val bytes = minOf(READ_CHUNK, (samples - read) * 2)
			input.readFully(chunk, 0, bytes)
			ByteBuffer.wrap(chunk, 0, bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm, read, bytes / 2)
			read += bytes / 2
		}
		DecodedAudio(pcm, samples / layout.channels, layout.channels, layout.sampleRate)
	}
} catch (_: IOException) {
	// The platform decoder reports an unreadable file as it always has.
	null
}

internal class Pcm16WaveLayout(val sampleRate: Int, val channels: Int, val dataOffset: Long, val dataBytes: Long)

/** The data chunk of a WAVE file [readPcm16Wave] may read directly, or null. */
internal fun pcm16WaveLayout(input: RandomAccessFile): Pcm16WaveLayout? {
	val size = input.length()
	if (size < 12) return null
	val header = ByteArray(12)
	input.seek(0)
	input.readFully(header)
	val riff = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
	if (!header.startsWith("RIFF", 0) || !header.startsWith("WAVE", 8)) return null
	val riffEnd = 8 + (riff.getInt(4).toLong() and 0xffffffffL)
	var at = 12L
	var format: IntArray? = null // sample rate, channels
	val chunkHeader = ByteArray(24)
	repeat(MAX_CHUNKS) {
		if (at + 8 > size) return null
		input.seek(at)
		input.readFully(chunkHeader, 0, 8)
		val view = ByteBuffer.wrap(chunkHeader).order(ByteOrder.LITTLE_ENDIAN)
		val length = view.getInt(4).toLong() and 0xffffffffL
		val payload = at + 8
		when {
			chunkHeader.startsWith("fmt ", 0) -> {
				if (format != null || length < 16 || payload + 16 > size) return null
				input.readFully(chunkHeader, 8, 16)
				val tag = view.getShort(8).toInt() and 0xffff
				val channels = view.getShort(10).toInt() and 0xffff
				val rate = view.getInt(12)
				val align = view.getShort(20).toInt() and 0xffff
				val bits = view.getShort(22).toInt() and 0xffff
				if (tag != 1 || bits != 16 || channels !in 1..2 || align != channels * 2 || rate !in SAMPLE_RATES) return null
				format = intArrayOf(rate, channels)
			}
			chunkHeader.startsWith("data", 0) -> {
				val (rate, channels) = format ?: return null
				val end = payload + length
				if (length == 0L || length % (channels * 2) != 0L || end > size || end > riffEnd) return null
				if (length / 2 > Int.MAX_VALUE - 8) return null
				return Pcm16WaveLayout(rate, channels, payload, length)
			}
		}
		if (length % 2 != 0L) return null
		at = payload + length
	}
	return null
}

private fun ByteArray.startsWith(text: String, at: Int) = text.indices.all { this[at + it] == text[it].code.toByte() }

private const val READ_CHUNK = 65_536
private const val MAX_CHUNKS = 64

// One read buffer per loading thread, so a pack of a thousand files does not allocate a thousand of them.
private val readBuffer = object : ThreadLocal<ByteArray>() {
	override fun initialValue() = ByteArray(READ_CHUNK)
}

/** Rates the platform decoder was compared at on devices; any other rate keeps going through it. */
private val SAMPLE_RATES = setOf(8_000, 11_025, 16_000, 22_050, 24_000, 32_000, 44_100, 48_000, 88_200, 96_000)

/**
 * Writes [audio] as a 16-bit PCM WAVE file in the one layout [readPcm16Wave] reads directly: a 16-byte
 * format chunk followed by the data chunk. Only the first [DecodedAudio.numFrames] frames are written;
 * a decoder's buffer can be longer.
 */
internal fun writePcm16Wave(file: File, audio: DecodedAudio) {
	require(audio.channels in 1..2 && audio.sampleRate > 0 && audio.numFrames > 0)
	val samples = audio.numFrames.toLong() * audio.channels
	require(samples <= audio.pcm.size)
	val dataBytes = samples * 2
	if (dataBytes + WAVE_HEADER_BYTES - 8 > 0xffffffffL) throw IOException("Too long for a WAVE file: ${file.name}")
	val header = ByteBuffer.allocate(WAVE_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
		put("RIFF".toByteArray(Charsets.US_ASCII)).putInt((dataBytes + WAVE_HEADER_BYTES - 8).toInt())
		put("WAVE".toByteArray(Charsets.US_ASCII))
		put("fmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
		putShort(1).putShort(audio.channels.toShort()).putInt(audio.sampleRate)
		putInt(audio.sampleRate * audio.channels * 2).putShort((audio.channels * 2).toShort()).putShort(16)
		put("data".toByteArray(Charsets.US_ASCII)).putInt(dataBytes.toInt())
	}
	java.io.FileOutputStream(file).use { out ->
		out.write(header.array())
		val chunk = readBuffer.get()!!
		val view = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
		var written = 0
		val total = samples.toInt()
		while (written < total) {
			val count = minOf(READ_CHUNK / 2, total - written)
			view.clear()
			view.put(audio.pcm, written, count)
			out.write(chunk, 0, count * 2)
			written += count
		}
	}
}

private const val WAVE_HEADER_BYTES = 44
