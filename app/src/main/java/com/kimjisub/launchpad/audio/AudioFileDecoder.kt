package com.kimjisub.launchpad.audio

import android.media.MediaCodec
import android.media.MediaFormat
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.VisibleForTesting
import com.kimjisub.launchpad.audio.OboeAudioEngine.DecodeInterruptedException
import com.kimjisub.launchpad.audio.OboeAudioEngine.DecodedAudio
import com.kimjisub.launchpad.tool.Log
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * Decodes one audio file to 16-bit PCM with a platform decoder.
 *
 * The media service sometimes breaks a decoder it has just handed out (an UNKNOWN_ERROR that
 * releases it before `configure`) or loses a buffer between the app and the decoder in the middle
 * of a file. Both surface as [IllegalStateException] (including [MediaCodec.CodecException]) from a
 * decoder call, and the same file decodes on a fresh decoder. Only those failures start the file
 * over, up to [MAX_ATTEMPTS] in all; a file the extractor cannot read, a track without a type, a
 * decode that stalls after its last packet or one with no frames fails at once, as before.
 *
 * MP3 frames can reach the decoder several to an input ([PacketFeed]), but only on the decoders in
 * [PACKING_DECODERS], whose handling of shared inputs was measured; every other decoder keeps one frame
 * per input. The first MP3 such a decoder handles in this process is decoded one frame per input as
 * before and kept; it is then decoded again packed, keeping only a digest of the output, and the
 * decoder gets packed input from then on only if both outputs are the same and exactly as long as the
 * frames promise. One damaged frame can cost a decoder every frame sharing its input, so a file with a
 * frame the open decoder would skip ([MpegFrameCheck]) is decoded one frame per input from its start,
 * and so is a file whose packed output has another length. A decoder that fails while given packed
 * input, or never ends it, goes back to one frame per input, and that file gets all its attempts unpacked.
 * Any other error of a packed decode only makes that file start over unpacked.
 *
 * A 16-bit PCM WAVE file never reaches a decoder: [readPcm16Wave] reads its samples, which are exactly
 * what the decoder would copy through, without the decoder's setup and release on every file.
 *
 * Its only state is that verdict per decoder, safe to share, so one instance serves every loading thread.
 */
internal class AudioFileDecoder(
	private val openSource: (File) -> AudioPacketSource? = ::openAudioPacketSource,
	private val createCodec: (String) -> MediaCodec = MediaCodec::createDecoderByType,
	private val pause: (Long) -> Unit = Thread::sleep,
	private val sdkInt: Int = android.os.Build.VERSION.SDK_INT,
	// A 16-bit PCM WAVE file is read as it is ([readPcm16Wave]); false sends it to the decoder too.
	private val readsWaveDirectly: Boolean = true,
) {

	/**
	 * Returns the decoded file, or null when it cannot be decoded. [interrupted] is polled between
	 * decoder steps and before each new attempt; once it answers true the decoder is released and
	 * [DecodeInterruptedException] is thrown. [onAllocation] sees the PCM buffer growth of the
	 * attempt that produced the result only, so an abandoned attempt is never counted twice.
	 */
	fun decode(file: File, interrupted: () -> Boolean, onAllocation: ((Int, Int) -> Unit)? = null): DecodedAudio? {
		if (readsWaveDirectly) readPcm16Wave(file, interrupted, onAllocation)?.let { return it }
		var attempt = 1
		var mayPack = true
		while (true) {
			val allocations = onAllocation?.let { mutableListOf<Pair<Int, Int>>() }
			val output = DecoderOutputDigest()
			try {
				val decoded = decodeOnce(file, interrupted, allocations?.let { list -> { old: Int, new: Int -> list += old to new } }, output) {
					mayPack && packedInput[it] == true
				}
				if (decoded != null && output.packable && !output.packed && !packedInput.containsKey(output.decoder)) {
					verifyPackedInput(file, interrupted, output)
				}
				allocations?.forEach { (old, new) -> onAllocation.invoke(old, new) }
				if (decoded != null && attempt > 1) Log.err("decode recovered: ${file.name} on attempt $attempt of $MAX_ATTEMPTS")
				return decoded
			} catch (_: PackedLengthMismatch) {
				// Not an attempt: the decoder works, this file needs one frame per input.
				Log.err("packed input gave another length than its frames promise, decoding one frame per input: ${file.name}")
				if (interrupted()) throw DecodeInterruptedException()
				mayPack = false
			} catch (_: PacketFeed.SuspectFrame) {
				Log.err("a frame the decoder may skip, decoding one frame per input: ${file.name}")
				if (interrupted()) throw DecodeInterruptedException()
				mayPack = false
			} catch (e: DecoderFailure) {
				if (output.packed) {
					packedInput[output.decoder] = false
					Log.err("decoder ${output.label} failed on packed input, giving it one frame per input from now on: ${file.name}: ${e.cause}")
				}
				if (interrupted()) throw DecodeInterruptedException()
				if (output.packed) {
					// Not an attempt: the file keeps all of them for one frame per input, as without packing.
					mayPack = false
					pause(RETRY_PAUSE_MS)
					continue
				}
				if (attempt == MAX_ATTEMPTS) {
					Log.err("decode failed: ${file.name} (decoder ${e.stage.label} failed on attempt $attempt of $MAX_ATTEMPTS)", e.cause)
					return null
				}
				Log.err("decoder ${e.stage.label} failed on attempt $attempt of $MAX_ATTEMPTS, retrying: ${file.name}: ${e.cause}")
				pause(RETRY_PAUSE_MS * attempt)
				attempt++
			} catch (e: DecodeInterruptedException) {
				throw e
			} catch (e: Exception) {
				Log.err("decode failed: ${file.name}", e)
				if (!output.packed) return null
				// Perhaps the file's fault, so the decoder keeps its verdict; one frame per input decides.
				if (interrupted()) throw DecodeInterruptedException()
				mayPack = false
			}
		}
	}

	/**
	 * Decodes [file] once more with packed input, keeping no PCM, and records whether its output
	 * matches [unpacked]. A file with no input to pack, or with a suspect frame, decides nothing; a
	 * failure means no.
	 */
	private fun verifyPackedInput(file: File, interrupted: () -> Boolean, unpacked: DecoderOutputDigest) {
		val packed = DecoderOutputDigest()
		val same = try {
			decodeOnce(file, interrupted, null, packed, keepPcm = false) { true }
			packed.matches(unpacked) && packed.lengthAsPromised
		} catch (e: DecodeInterruptedException) {
			throw e
		} catch (_: PacketFeed.SuspectFrame) {
			// Such a file is never packed, so it shows nothing about the decoder.
			return
		} catch (_: Exception) {
			false
		}
		if (!packed.packed || packed.decoder != unpacked.decoder) return
		val decidedHere = packedInput.putIfAbsent(unpacked.decoder, same) == null
		if (decidedHere && !same) Log.err("decoder ${unpacked.label} decodes packed input differently, giving it one frame per input: ${file.name}")
	}

	/** Per decoder name: whether it decodes packed MP3 input the same as one frame per input. */
	private val packedInput = ConcurrentHashMap<String, Boolean>()

	/** The verdicts so far, for device tests that must know packed input was used. */
	@VisibleForTesting
	internal val packedInputVerdicts: Map<String, Boolean> get() = packedInput.toMap()

	/**
	 * One decode of [file]. MP3 input is packed when [packs] answers true for the decoder;
	 * [output] receives the decoder name and, while that decoder has no verdict, every output
	 * sample. Without [keepPcm] nothing is stored and the result is null.
	 */
	private fun decodeOnce(
		file: File,
		interrupted: () -> Boolean,
		onAllocation: ((Int, Int) -> Unit)?,
		output: DecoderOutputDigest,
		keepPcm: Boolean = true,
		packs: (String) -> Boolean,
	): DecodedAudio? {
		// Opening the file is already a call into the media service.
		if (interrupted()) throw DecodeInterruptedException()
		val decodeInspection = AudioFileInspector.inspectForDecode(file)
		if (interrupted()) throw DecodeInterruptedException()
		val opened = openSource(file)
		if (opened == null) {
			Log.err("decode failed: no audio track in ${file.name}")
			return null
		}
		return opened.use { source ->
			val format = source.format
			val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
			val codecConfig = format.getByteBuffer("csd-0")?.duplicate()
			var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
			var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
			var channelMask = if (format.containsKey(MediaFormat.KEY_CHANNEL_MASK)) format.getInteger(MediaFormat.KEY_CHANNEL_MASK) else 0
			// Ask for 16-bit PCM explicitly; FLAC/WAV tracks can otherwise decode to float, which
			// asShortBuffer() would read as noise.
			format.setInteger(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)

			if (interrupted()) throw DecodeInterruptedException()
			val codec = during(DecoderStage.SETUP) { createCodec(mime) }
			var decodeFailure: Throwable? = null
			try {
				val decoderName = during(DecoderStage.SETUP) {
					codec.configure(format, null, null, 0)
					codec.start()
					codec.name
				}
				val mpeg = mime == MediaFormat.MIMETYPE_AUDIO_MPEG
				val component = if (mpeg) during(DecoderStage.SETUP) { componentName(codec, sdkInt) } else decoderName
				output.decoder = component
				output.reportedName = decoderName
				output.packable = mpeg && packsOn(component)
				// Only a decoder still to be checked has its output compared; every other decode skips the cost.
				val compared = output.takeIf { it.packable && !packedInput.containsKey(component) }
				val packets = PacketFeed(source, packs = output.packable && packs(component))

				// Single growing array instead of chunk list
				var pcmBuffer: PcmBuffer? = null
				var decodedSamples = 0L
				val bufferInfo = MediaCodec.BufferInfo()
				var inputDone = false
				var outputDone = false
				// Some OEM decoders answer TRY_AGAIN_LATER forever on a truncated file; without a
				// budget the loading dialog never closes.
				var idleRounds = 0

				while (!outputDone) {
					if (interrupted()) throw DecodeInterruptedException()
					if (!inputDone) {
						// A packed input can decode to many outputs; waiting here for a free input would then
						// add a full timeout per output, so only the output waits.
						val inputIndex = during(DecoderStage.IO) { codec.dequeueInputBuffer(if (packets.packs) 0 else TIMEOUT_US) }
						if (inputIndex >= 0) {
							idleRounds = 0
							val inputBuffer = during(DecoderStage.IO) { codec.getInputBuffer(inputIndex) }!!
							// Reading stays outside the decoder calls: an extractor state error belongs to the file read, not the decoder.
							val bytesRead = packets.fill(inputBuffer)
							if (packets.packedInputs > 0) output.packed = true
							if (bytesRead < 0) {
								during(DecoderStage.IO) {
									codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
								}
								inputDone = true
							} else {
								during(DecoderStage.IO) { codec.queueInputBuffer(inputIndex, 0, bytesRead, packets.timeUs, 0) }
								packets.queued()
							}
						}
					}

					val outputIndex = during(DecoderStage.IO) { codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US) }
					if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
						// HE-AAC (SBR) decodes at twice the container rate; keep the real output layout.
						val out = during(DecoderStage.IO) { codec.outputFormat }
						if (out.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
						if (out.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
						channelMask = if (out.containsKey(MediaFormat.KEY_CHANNEL_MASK)) out.getInteger(MediaFormat.KEY_CHANNEL_MASK) else 0
					} else if (outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
						// Packed input is this class's own risk, so a decoder that stops taking and giving buffers
						// in the middle of it is given up too.
						if ((inputDone || output.packed) && ++idleRounds > MAX_IDLE_ROUNDS) {
							Log.err("decode stalled ${if (inputDone) "after EOS" else "before its last packet"}: ${file.name}")
							// One frame per input may still end: only that stall says the file cannot be decoded.
							if (output.packed) throw DecoderFailure(DecoderStage.IO, IllegalStateException("no output for packed input"))
							return null
						}
					}
					if (outputIndex >= 0) {
						idleRounds = 0
						if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
							outputDone = true
						}

						val outputBuffer = during(DecoderStage.IO) { codec.getOutputBuffer(outputIndex) }
						if (outputBuffer != null && bufferInfo.size > 0) {
							outputBuffer.order(ByteOrder.nativeOrder())
							outputBuffer.position(bufferInfo.offset)
							outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
							val shortBuf = outputBuffer.asShortBuffer()
							compared?.add(shortBuf)
							decodedSamples += shortBuf.remaining()
							if (keepPcm) {
								// Wait for real PCM and the decoder's output layout before allocating.
								val buffer = pcmBuffer ?: PcmBuffer(
									initialPcmCapacity(sampleRate, channels, decodeInspection.inspection, decodeInspection.fullPacketFrames), onAllocation,
								).also { pcmBuffer = it }
								buffer.append(shortBuf)
							}
						}

						during(DecoderStage.IO) { codec.releaseOutputBuffer(outputIndex, false) }
					}
				}

				during(DecoderStage.IO) { codec.stop() }

				if (output.packed) {
					val trimmed = listOf(ENCODER_DELAY, ENCODER_PADDING).sumOf { if (format.containsKey(it)) format.getInteger(it) else 0 }
					// Leading frames went in one per input as unpacked; whether the decoder drops them or plays silence is its own.
					output.lengthAsPromised = listOf(0L, packets.leadingFrames).any { leading ->
						decodedSamples == (packets.promisedFrames + leading - trimmed).coerceAtLeast(0) * channels
					}
					if (keepPcm && !output.lengthAsPromised) throw PackedLengthMismatch()
				}

				val buffer = pcmBuffer ?: return null
				val totalSamples = buffer.sampleCount
				val pcm = buffer.pcm ?: return null

				// Native loading copies only numFrames * channels samples; no extra PCM copy is needed.
				val numFrames = oggOpusEndFrames(totalSamples / channels, sampleRate, decodeInspection.inspection) { padding ->
					Log.err("Ogg Opus end padding exceeds one packet: ${file.name}, $padding frames")
				}
				if (numFrames <= 0) return null
				val speakers = if (decoderEmitsVorbisOrder(mime, decoderName, channels)) {
					vorbisOrderToChannelMask(pcm, channels, totalSamples)
				} else if (decoderEmitsLegacyQuadAacOrder(mime, decoderName, channels, android.os.Build.VERSION.SDK_INT, codecConfig)) {
					legacyQuadAacOrderToChannelMask(pcm, totalSamples)
				} else decoderChannelMask(channels, channelMask)
				DecodedAudio(stereoPcm(pcm, channels, speakers, totalSamples), numFrames, minOf(channels, 2), sampleRate)
			} catch (e: Throwable) {
				decodeFailure = e
				throw e
			} finally {
				// Released on every path, before any retry asks for a new one; a codec leaked per
				// failed file exhausted the device's codec instances and made every later sound fail.
				try {
					codec.release()
				} catch (e: Exception) {
					// Cleanup must not replace the decoder error that triggers a retry, or a
					// caller's cancellation. Keep it attached to the original failure instead.
					val original = decodeFailure ?: throw e
					original.addSuppressed(e)
				}
			}
		}
	}

	/** The packed output is not as long as the frames given; the file starts over with one frame per input. */
	private class PackedLengthMismatch : Exception()

	private enum class DecoderStage(val label: String) { SETUP("setup"), IO("input/output") }

	/** A decoder call failed on the decoder's side; the file itself was not shown to be at fault. */
	private class DecoderFailure(val stage: DecoderStage, override val cause: IllegalStateException) : Exception(cause)

	private inline fun <T> during(stage: DecoderStage, call: () -> T): T = try {
		call()
	} catch (e: IllegalStateException) {
		throw DecoderFailure(stage, e)
	}

	companion object {
		const val MAX_ATTEMPTS = 3

		/**
		 * Wait before the second attempt; the third waits twice as long. The service tears the
		 * failed decoder and its buffer pool down asynchronously, and asking again at once can land
		 * on the same pool. A few hundred milliseconds at most per affected file keeps pack opening
		 * time unchanged for everyone else.
		 */
		const val RETRY_PAUSE_MS = 100L

		private const val TIMEOUT_US = 5_000L

		/** Decoders whose output from packed MP3 input was compared with one frame per input on devices. */
		private val PACKING_DECODERS = setOf(
			"c2.android.mp3.decoder",
			"OMX.google.mp3.decoder",
			"c2.sec.mp3.decoder",
			"OMX.SEC.mp3.dec",
			// Samsung, Android 16: listed under this name, which getCanonicalName() also returns.
			"c2.sec.mp3.decoder.mpeg",
		)

		/** Whether MP3 input may be packed for the decoder component named [component]. */
		internal fun packsOn(component: String) = component in PACKING_DECODERS

		/**
		 * The name of the decoder component behind [codec]. From Android 10 a decoder can be created
		 * under an alias (`OMX.google.mp3.decoder` for `c2.android.mp3.decoder`), and [PACKING_DECODERS]
		 * names the components that were measured, not their aliases.
		 */
		internal fun componentName(codec: MediaCodec, sdkInt: Int): String =
			if (namesComponents(sdkInt)) codec.canonicalName else codec.name

		@ChecksSdkIntAtLeast(api = android.os.Build.VERSION_CODES.Q)
		private fun namesComponents(sdkInt: Int) = sdkInt >= android.os.Build.VERSION_CODES.Q

		// MediaFormat names these keys only from API 30; the extractor sets them on every version.
		private const val ENCODER_DELAY = "encoder-delay"
		private const val ENCODER_PADDING = "encoder-padding"
		private const val MAX_IDLE_ROUNDS = 2_000 // 2000 x 5 ms = 10 s of nothing after EOS
	}
}
