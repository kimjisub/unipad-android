package com.kimjisub.launchpad.audio

/**
 * The MPEG audio frames of a file as Android's own MP3 extractor finds them (AOSP frameworks/av
 * `media/module/extractors/mp3/MP3Extractor.cpp`, with `XINGSeeker.cpp` and `VBRISeeker.cpp`), so a
 * file the platform hands to another extractor decodes exactly as it would have through that one.
 *
 * A platform may pick another extractor for an MP3 file: the MIDI extractor (seen on a Galaxy S22+ with
 * Android 16 and on Google's Android 17 emulator) claims files with a `:` and, two bytes on, a `=` within
 * about their first 32 bytes, as a ringtone header starts, which a layer III frame's side information
 * can hold by chance, and then reports no track.
 *
 * Followed from the extractor: ID3v2 tags are skipped only at the start of the file; a frame counts as
 * the first only with three following frames of the same stream; a Xing, Info or VBRI frame is skipped
 * and a Xing or Info frame's LAME delay and padding are kept; lost sync is found again the same way, and
 * a frame the file ends inside is dropped. Not followed: the iTunes gapless comment in an ID3 tag.
 */
internal class MpegAudioTrack(
	/** `audio/mpeg` for layer III, `audio/mpeg-L1` or `audio/mpeg-L2` otherwise, as the extractor names them. */
	val mime: String,
	val sampleRate: Int,
	val channels: Int,
	/** The first frame's bit rate in bits per second. */
	val bitRate: Int,
	/** From a LAME tag; both null when there is none or both are 0, as the extractor leaves them unset. */
	val encoderDelay: Int?,
	val encoderPadding: Int?,
	val offsets: LongArray,
	val sizes: IntArray,
	/** Samples per channel of each frame. */
	val samples: IntArray,
)

/** Throws [InvalidAudio] where the platform extractor would find no track. */
internal fun mpegAudioTrack(d: AudioData): MpegAudioTrack {
	var postId3 = 0L
	val start = mpegResync(d, 0, 0, onPostId3 = { postId3 = it }) ?: throw InvalidAudio()
	var first = start
	val xing = xingGapless(d, start)
	if (xing != null || isVbri(d, postId3)) {
		// "The real first frame to decode is after the XING/VBRI frame, so skip there."
		first = mpegResync(d, start + mpegHeader(d, start)!!.bytes, 0) ?: throw InvalidAudio()
	}
	val fixed = d.uint(first, 4)
	val firstFrame = mpegHeader(d, first)!!
	val offsets = ArrayList<Long>()
	val sizes = ArrayList<Int>()
	val samples = ArrayList<Int>()
	var at = first
	while (true) {
		if (d.size - at < 4) break
		val frame = mpegHeader(d, at)?.takeIf { d.uint(at, 4) and SYNC_MASK == fixed and SYNC_MASK }
		if (frame == null) {
			at = mpegResync(d, at, fixed) ?: break
			continue
		}
		if (d.size - at < frame.bytes) break
		offsets += at
		sizes += frame.bytes
		samples += frame.samples
		at += frame.bytes
	}
	val mime = when (firstFrame.layer) {
		3 -> "audio/mpeg-L1"
		2 -> "audio/mpeg-L2"
		else -> "audio/mpeg"
	}
	return MpegAudioTrack(
		mime, firstFrame.rate, firstFrame.channels, firstFrame.kbps * 1000,
		xing?.first, xing?.second, offsets.toLongArray(), sizes.toIntArray(), samples.toIntArray(),
	)
}

/** Header fields that must match between the frames of one stream: sync, version, layer and sample rate. */
private const val SYNC_MASK = 0xfffe0c00L

/** The extractor's sync search reads no further than this past where it starts. */
private const val MAX_BYTES_CHECKED = 128L * 1024

private fun mpegHeader(d: AudioData, at: Long): MpegFrame? = mpegFrame(d, at, d.size)

/**
 * The extractor's `Resync`: from [from], the first frame header (matching [match] under [SYNC_MASK]
 * unless it is 0) followed by three more of the same stream. At the start of the file the ID3v2 tags
 * there are skipped first, and [onPostId3] gets the position after them.
 */
private fun mpegResync(d: AudioData, from: Long, match: Long, onPostId3: (Long) -> Unit = {}): Long? {
	var start = from
	if (start == 0L) {
		while (true) {
			if (d.size - start < 10) return null
			if (!d.matches(start, "ID3")) break
			start += 10 + (6..9).fold(0L) { length, i -> length * 128 + (d.byte(start + i) and 0x7f) }
		}
		onPostId3(start)
	}
	var at = start
	while (at < start + MAX_BYTES_CHECKED && d.size - at >= 4) {
		val header = d.uint(at, 4)
		if ((match == 0L || header and SYNC_MASK == match and SYNC_MASK) && mpegHeader(d, at) != null && followedByThree(d, at, header)) return at
		at++
	}
	return null
}

private fun followedByThree(d: AudioData, at: Long, header: Long): Boolean {
	var next = at + mpegHeader(d, at)!!.bytes
	repeat(3) {
		if (next < 0 || d.size - next < 4) return false
		if (d.uint(next, 4) and SYNC_MASK != header and SYNC_MASK) return false
		next += (mpegHeader(d, next) ?: return false).bytes
	}
	return true
}

/**
 * `XINGSeeker::CreateFromSource`: null when the frame at [at] has no Xing or Info tag, else its
 * LAME delay and padding, both null when they are 0 or cannot be read.
 */
private fun xingGapless(d: AudioData, at: Long): Pair<Int?, Int?>? {
	val frame = mpegHeader(d, at) ?: return null
	val mpeg1 = frame.version and 1 == 1
	val stereo = frame.channels != 1
	val tag = at + 4 + if (mpeg1) { if (stereo) 32 else 17 } else { if (stereo) 17 else 9 }
	if (!d.matches(tag, "Xing") && !d.matches(tag, "Info")) return null
	// The extractor accepts the tag only when the flags and every field they announce can be read.
	if (d.size - tag < 8) return null
	val flags = d.uint(tag + 4, 4)
	var field = tag + 8
	if (flags and 1 != 0L) { if (d.size - field < 4) return null; field += 4 }
	if (flags and 2 != 0L) { if (d.size - field < 4) return null; field += 4 }
	if (flags and 4 != 0L && d.size - (field + 1) < 99) return null
	val gapless = tag + 0x8d
	if (d.size - gapless < 3) return null to null
	val delay = (d.byte(gapless) shl 4) + (d.byte(gapless + 1) shr 4)
	val padding = ((d.byte(gapless + 1) and 0xf) shl 8) + d.byte(gapless + 2)
	return if (delay == 0 && padding == 0) null to null else delay to padding
}

/**
 * `VBRISeeker::CreateFromSource`: a VBRI tag 32 bytes after the header of the frame at [at], accepted
 * when its table entries are 1 to 4 bytes each and all of them can be read.
 */
private fun isVbri(d: AudioData, at: Long): Boolean {
	if (mpegHeader(d, at) == null) return false
	val tag = at + 36
	if (d.size - tag < 26 || !d.matches(tag, "VBRI")) return false
	val entries = d.uint(tag + 18, 2)
	val entrySize = d.uint(tag + 22, 2)
	return entrySize in 1..4 && d.size - (tag + 26) >= entries * entrySize
}
