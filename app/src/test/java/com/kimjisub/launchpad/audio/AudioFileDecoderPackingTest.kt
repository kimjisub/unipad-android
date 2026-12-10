package com.kimjisub.launchpad.audio

import android.media.MediaCodec
import android.media.MediaFormat
import com.kimjisub.launchpad.tool.Log
import io.mockk.every
import io.mockk.excludeRecords
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioFileDecoderPackingTest {
	@get:Rule val dir = TemporaryFolder()

	private lateinit var file: File
	private val errors = mutableListOf<String>()
	private val pauses = mutableListOf<Long>()
	private val codecs = mutableListOf<FakeDecoder>()

	@Before
	fun setUp() {
		file = dir.newFile("loop.mp3").apply { writeText("decoded by the fake decoder") }
		mockkObject(Log)
		every { Log.err(any()) } answers { errors += firstArg<String>() }
		every { Log.err(any(), any()) } answers { errors += firstArg<String>() }
	}

	@After
	fun tearDown() = unmockkAll()

	@Test
	fun aDecoderShownToDecodePackedMp3TheSameGetsFramesSharingAnInput() {
		val decoder = decoder { FakeDecoder(Behaviour.DECODES_EVERY_FRAME) }

		val first = decoder.decode(file, { false })!!
		val second = decoder.decode(file, { false })!!

		assertEquals(PACKETS * FRAMES_PER_PACKET, first.numFrames)
		assertArrayEquals(expectedPcm(), first.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertArrayEquals(expectedPcm(), second.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(
			"first file one frame per input, its check and the next file 10 packets in inputs of 4",
			listOf(UNPACKED, PACKED, PACKED),
			codecs.map { it.packetsPerInput },
		)
		assertTrue(codecs.all { it.released })
		assertTrue(errors.toString(), errors.isEmpty())
	}

	@Test
	fun otherFormatsKeepOnePacketPerInput() {
		val decoder = decoder(mime = MediaFormat.MIMETYPE_AUDIO_VORBIS, sdkInt = 29) { FakeDecoder(Behaviour.DECODES_EVERY_FRAME) }

		decoder.decode(file, { false })!!
		val decoded = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), decoded.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(listOf(UNPACKED, UNPACKED), codecs.map { it.packetsPerInput })
		codecs.forEach { verify(exactly = 0) { it.codec.canonicalName } }
	}

	@Test
	fun aDecoderDroppingPackedFramesKeepsOneFramePerInput() {
		val decoder = decoder { FakeDecoder(Behaviour.DECODES_FIRST_FRAME_ONLY) }

		val first = decoder.decode(file, { false })!!
		val second = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), first.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertArrayEquals(expectedPcm(), second.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(listOf(UNPACKED, PACKED, UNPACKED), codecs.map { it.packetsPerInput })
		assertTrue(codecs.all { it.released })
		assertEquals(emptyList<Long>(), pauses)
		assertEquals(listOf("decoder c2.android.mp3.decoder decodes packed input differently, giving it one frame per input: loop.mp3"), errors)
	}

	@Test
	fun aDecoderFailingOnPackedInputKeepsOneFramePerInput() {
		val decoder = decoder { FakeDecoder(Behaviour.FAILS_ON_PACKED_INPUT) }

		val first = decoder.decode(file, { false })!!
		val second = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), first.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertArrayEquals(expectedPcm(), second.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(listOf(UNPACKED, emptyList(), UNPACKED), codecs.map { it.packetsPerInput })
		assertTrue(codecs.all { it.released })
		assertEquals("the check is not an attempt: no pause", emptyList<Long>(), pauses)
		assertEquals(listOf("decoder c2.android.mp3.decoder decodes packed input differently, giving it one frame per input: loop.mp3"), errors)
	}

	@Test
	fun aLaterFailureOnPackedInputRetriesOneFramePerInput() {
		val decoder = decoder { FakeDecoder(if (codecs.size == 2) Behaviour.FAILS_ON_PACKED_INPUT else Behaviour.DECODES_EVERY_FRAME) }

		decoder.decode(file, { false })!!
		val second = decoder.decode(file, { false })!!
		val third = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), second.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertArrayEquals(expectedPcm(), third.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(listOf(UNPACKED, PACKED, emptyList(), UNPACKED, UNPACKED), codecs.map { it.packetsPerInput })
		assertTrue(codecs.all { it.released })
		assertEquals(listOf(AudioFileDecoder.RETRY_PAUSE_MS), pauses)
		assertTrue(errors.toString(), errors[0].startsWith("decoder c2.android.mp3.decoder failed on packed input, giving it one frame per input from now on: loop.mp3: java.lang.IllegalStateException"))
		assertTrue("the packed decode is not one of the attempts: $errors", errors.none { it.startsWith("decode recovered") })
	}

	@Test
	fun aDecoderThatNeverEndsAPackedFileDecodesItOneFramePerInput() {
		val decoder = decoder { FakeDecoder(if (codecs.size == 2) Behaviour.STALLS_AFTER_PACKED_INPUT else Behaviour.DECODES_EVERY_FRAME) }

		decoder.decode(file, { false })!!
		val second = decoder.decode(file, { false })!!
		val third = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), second.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertArrayEquals(expectedPcm(), third.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(listOf(UNPACKED, PACKED, PACKED, UNPACKED, UNPACKED), codecs.map { it.packetsPerInput })
		assertEquals(mapOf("c2.android.mp3.decoder" to false), decoder.packedInputVerdicts)
		assertTrue(codecs.all { it.released })
	}

	@Test
	fun aCheckThatNeverEndsDoesNotApprovePackedInput() {
		val decoder = decoder { FakeDecoder(Behaviour.STALLS_AFTER_PACKED_INPUT) }

		decoder.decode(file, { false })!!
		val second = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), second.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(listOf(UNPACKED, PACKED, UNPACKED), codecs.map { it.packetsPerInput })
		assertEquals(mapOf("c2.android.mp3.decoder" to false), decoder.packedInputVerdicts)
	}

	@Test
	fun aDecoderThatHangsInTheMiddleOfAPackedFileDecodesItOneFramePerInput() {
		val decoder = decoder { FakeDecoder(if (codecs.size == 2) Behaviour.HANGS_ON_PACKED_INPUT else Behaviour.DECODES_EVERY_FRAME) }

		decoder.decode(file, { false })!!
		val second = decoder.decode(file, givingUp())!!

		assertArrayEquals(expectedPcm(), second.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(listOf(UNPACKED, PACKED, listOf(4), UNPACKED), codecs.map { it.packetsPerInput })
		assertEquals(mapOf("c2.android.mp3.decoder" to false), decoder.packedInputVerdicts)
		assertTrue(codecs.all { it.released })
	}

	@Test
	fun aCheckThatHangsInTheMiddleEndsAndDoesNotApprovePackedInput() {
		val decoder = decoder { FakeDecoder(Behaviour.HANGS_ON_PACKED_INPUT) }

		decoder.decode(file, givingUp())!!
		val second = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), second.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(listOf(UNPACKED, listOf(4), UNPACKED), codecs.map { it.packetsPerInput })
		assertEquals(mapOf("c2.android.mp3.decoder" to false), decoder.packedInputVerdicts)
	}

	@Test
	fun anyOtherErrorOfAPackedDecodeRetriesThatFileOneFramePerInput() {
		val decoder = decoder { FakeDecoder(if (codecs.size == 2) Behaviour.REFUSES_PACKED_INPUT else Behaviour.DECODES_EVERY_FRAME) }

		decoder.decode(file, { false })!!
		val second = decoder.decode(file, { false })!!
		val third = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), second.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertArrayEquals(expectedPcm(), third.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals("the decoder was not shown at fault: the next file is packed", listOf(UNPACKED, PACKED, emptyList(), UNPACKED, PACKED), codecs.map { it.packetsPerInput })
		assertTrue(codecs.all { it.released })
	}

	@Test
	fun aFileThatNeverEndsEitherWayIsGivenUpAfterOneDecodeOfEach() {
		val decoder = decoder { FakeDecoder(if (codecs.size < 2) Behaviour.DECODES_EVERY_FRAME else Behaviour.STALLS) }

		decoder.decode(file, { false })!!

		assertNull(decoder.decode(file, { false }))
		assertEquals(listOf(UNPACKED, PACKED, PACKED, UNPACKED), codecs.map { it.packetsPerInput })
		assertTrue(codecs.all { it.released })
	}

	@Test
	fun aPackedFailureAfterFailedStartsStillLeavesOneFramePerInputToTry() {
		val behaviours = listOf(
			Behaviour.DECODES_EVERY_FRAME, Behaviour.DECODES_EVERY_FRAME,
			Behaviour.FAILS_TO_START, Behaviour.FAILS_TO_START, Behaviour.FAILS_ON_PACKED_INPUT,
		)
		val decoder = decoder { FakeDecoder(behaviours.getOrElse(codecs.size) { Behaviour.DECODES_EVERY_FRAME }) }

		decoder.decode(file, { false })!!
		val second = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), second.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(UNPACKED, codecs.last().packetsPerInput)
	}

	@Test
	fun aFileWithADamagedFrameLosesOnlyThatFrame() {
		var damaged = -1
		val decoder = decoder(damagedPacket = { damaged }) { FakeDecoder(Behaviour.DECODES_EVERY_FRAME) }

		decoder.decode(file, { false })!!
		damaged = 5
		val withDamage = decoder.decode(file, { false })!!
		damaged = -1
		val next = decoder.decode(file, { false })!!

		assertEquals("only the damaged frame is missing", (PACKETS - 1) * FRAMES_PER_PACKET, withDamage.numFrames)
		assertArrayEquals(expectedPcm(), next.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals("the damaged file starts over unpacked, the next one is packed again", listOf(UNPACKED, PACKED, PACKED, UNPACKED, PACKED), codecs.map { it.packetsPerInput })
		assertTrue(codecs.all { it.released })
		assertEquals(emptyList<Long>(), pauses)
	}

	@Test
	fun aDamagedFirstFileIsDecodedAsBeforeAndDoesNotApprovePackedInput() {
		val decoder = decoder(damagedPacket = { 5 }) { FakeDecoder(Behaviour.DECODES_EVERY_FRAME) }

		val first = decoder.decode(file, { false })!!
		val second = decoder.decode(file, { false })!!

		assertEquals((PACKETS - 1) * FRAMES_PER_PACKET, first.numFrames)
		assertEquals((PACKETS - 1) * FRAMES_PER_PACKET, second.numFrames)
		assertEquals(listOf(UNPACKED, PACKED, UNPACKED), codecs.map { it.packetsPerInput })
	}

	@Test
	fun leavingTheScreenDuringTheCheckStopsAndDecidesNothing() {
		var leaving = false
		val decoder = decoder { FakeDecoder(Behaviour.DECODES_EVERY_FRAME) }
		val interrupted = { leaving || (codecs.size == 2 && codecs[1].packetsPerInput.isNotEmpty()).also { leaving = it } }

		assertThrows(OboeAudioEngine.DecodeInterruptedException::class.java) { decoder.decode(file, interrupted) }
		leaving = false
		val decoded = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), decoded.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals("the file starts over and is checked again", listOf(UNPACKED, listOf(4), UNPACKED, PACKED), codecs.map { it.packetsPerInput })
		assertTrue(codecs.all { it.released })
	}

	@Test
	fun aDecoderThatWasNeverMeasuredKeepsOneFramePerInput() {
		val decoder = decoder { FakeDecoder(Behaviour.DECODES_EVERY_FRAME, name = "c2.vendor.mp3.decoder") }

		decoder.decode(file, { false })!!
		val decoded = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), decoded.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals("no check either", listOf(UNPACKED, UNPACKED), codecs.map { it.packetsPerInput })
		assertTrue(errors.toString(), errors.isEmpty())
	}

	@Test
	fun theListNamesDecoderComponentsNotTheAliasesTheyAreCreatedUnder() {
		val alias = decoder(sdkInt = 29) {
			FakeDecoder(Behaviour.DECODES_EVERY_FRAME, name = "c2.vendor.mp3.alias", component = "c2.sec.mp3.decoder")
		}
		alias.decode(file, { false })!!
		alias.decode(file, { false })!!
		assertEquals("an alias of a measured component is packed", listOf(UNPACKED, PACKED, PACKED), codecs.map { it.packetsPerInput })
		assertEquals(mapOf("c2.sec.mp3.decoder" to true), alias.packedInputVerdicts)

		codecs.clear()
		val listedName = decoder(sdkInt = 29) {
			FakeDecoder(Behaviour.DECODES_EVERY_FRAME, name = "c2.android.mp3.decoder", component = "c2.vendor.mp3.decoder")
		}
		listedName.decode(file, { false })!!
		val decoded = listedName.decode(file, { false })!!
		assertArrayEquals(expectedPcm(), decoded.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals("a measured name on another component is not", listOf(UNPACKED, UNPACKED), codecs.map { it.packetsPerInput })
		assertTrue(listedName.packedInputVerdicts.isEmpty())
	}

	@Test
	fun leadingFramesKeepAnInputEachWhetherTheDecoderPlaysOrDropsThem() {
		for (behaviour in listOf(Behaviour.DECODES_EVERY_FRAME, Behaviour.DROPS_LEADING_FRAMES)) {
			codecs.clear()
			val decoder = decoder(leadingPackets = 2) { FakeDecoder(behaviour) }

			decoder.decode(file, { false })!!
			val decoded = decoder.decode(file, { false })!!

			val from = if (behaviour == Behaviour.DROPS_LEADING_FRAMES) 2 else 0
			assertEquals("$behaviour", (PACKETS - from) * FRAMES_PER_PACKET, decoded.numFrames)
			assertArrayEquals("$behaviour", expectedPcm(from), decoded.pcm.copyOf((PACKETS - from) * SAMPLES_PER_PACKET))
			assertEquals("$behaviour", listOf(UNPACKED, listOf(1, 1, 4, 4), listOf(1, 1, 4, 4)), codecs.map { it.packetsPerInput })
			assertTrue(errors.toString(), errors.isEmpty())
		}
	}

	@Test
	fun aFileWithASuspectFrameIsDecodedOneFramePerInputFromItsStart() {
		var suspect = -1
		val decoder = decoder(suspectPacket = { suspect }) { FakeDecoder(Behaviour.DECODES_EVERY_FRAME) }

		decoder.decode(file, { false })!!
		suspect = 6
		val withSuspect = decoder.decode(file, { false })!!
		suspect = -1
		val next = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), withSuspect.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertArrayEquals(expectedPcm(), next.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(
			"the suspect frame is never queued packed; the file starts over unpacked, the next one is packed again",
			listOf(UNPACKED, PACKED, listOf(4), UNPACKED, PACKED),
			codecs.map { it.packetsPerInput },
		)
		assertEquals(listOf("a frame the decoder may skip, decoding one frame per input: loop.mp3"), errors)
		assertTrue(codecs.all { it.released })
	}

	@Test
	fun aSuspectFrameInTheFirstFileDecidesNothing() {
		var suspect = 6
		val decoder = decoder(suspectPacket = { suspect }) { FakeDecoder(Behaviour.DECODES_EVERY_FRAME) }

		decoder.decode(file, { false })!!
		suspect = -1
		decoder.decode(file, { false })!!
		decoder.decode(file, { false })!!

		assertEquals(
			"the first check stops at the suspect frame; the next file is checked instead",
			listOf(UNPACKED, listOf(4), UNPACKED, PACKED, PACKED),
			codecs.map { it.packetsPerInput },
		)
		assertTrue(errors.toString(), errors.isEmpty())
	}

	@Test
	fun aPacketLargerThanTheInputFailsTheFileAsBefore() {
		val decoder = decoder(packetBytes = INPUT_BYTES + 1) { FakeDecoder(Behaviour.DECODES_EVERY_FRAME) }

		assertNull(decoder.decode(file, { false }))

		assertEquals(1, codecs.size)
		assertTrue(codecs.single().released)
		assertTrue(errors.toString(), errors.single().startsWith("decode failed: loop.mp3"))
	}

	/** Leaves the decode after far more polls than any stall limit needs, so a decode that never ends fails the test. */
	private fun givingUp(): () -> Boolean {
		var polls = 0
		return { ++polls > 20_000 }
	}

	private fun decoder(
		mime: String = MediaFormat.MIMETYPE_AUDIO_MPEG,
		packetBytes: Int = PACKET_BYTES,
		damagedPacket: () -> Int = { -1 },
		leadingPackets: Int = 0,
		suspectPacket: () -> Int = { -1 },
		sdkInt: Int = 0,
		next: () -> FakeDecoder,
	) =
		AudioFileDecoder(
			openSource = { FakeSource(mime, packetBytes, damagedPacket(), leadingPackets, suspectPacket()) },
			createCodec = { next().also { codecs += it }.codec },
			pause = { pauses += it },
			sdkInt = sdkInt,
		)

	private fun expectedPcm(from: Int = 0) = ShortArray((PACKETS - from) * SAMPLES_PER_PACKET) { sample(from + it / SAMPLES_PER_PACKET, it % SAMPLES_PER_PACKET) }

	/** Each packet starts with an MPEG-1 layer III header and empty side information, then its index and whether it is damaged. */
	private class FakeSource(
		mime: String,
		private val packetBytes: Int,
		private val damagedPacket: Int,
		private val leadingPackets: Int,
		private val suspectPacket: Int,
	) : AudioPacketSource {
		private var index = 0
		override val format: MediaFormat = mockk<MediaFormat>(relaxed = true).also {
			every { it.getString(MediaFormat.KEY_MIME) } returns mime
			every { it.getInteger(MediaFormat.KEY_SAMPLE_RATE) } returns 44_100
			every { it.getInteger(MediaFormat.KEY_CHANNEL_COUNT) } returns CHANNELS
			every { it.containsKey(any()) } returns false
			every { it.getByteBuffer(any()) } returns null
		}
		override fun readPacket(buffer: ByteBuffer): Int {
			if (index >= PACKETS) return -1
			require(packetBytes <= buffer.capacity()) { "buffer too small" }
			buffer.clear()
			if (packetBytes >= PACKET_BYTES) {
				val sideInfo = ByteArray(SIDE_INFO_BYTES)
				// main_data_begin 511: before the cut while the frames so far brought less.
				if (index < leadingPackets) sideInfo[0] = 0xff.toByte().also { sideInfo[1] = 0x80.toByte() }
				// window_switching_flag of granule 0, channel 0 with block_type 0: a side information error.
				if (index == suspectPacket) sideInfo[6] = 0x04
				buffer.put(MP3_HEADER).put(sideInfo).put(index.toByte()).put(if (index == damagedPacket) 1 else 0)
			}
			while (buffer.position() < packetBytes) buffer.put(0)
			buffer.flip()
			return packetBytes
		}
		override val packetTimeUs: Long get() = index * 26_000L
		override fun advance() { index++ }
		override fun close() {}
	}

	private enum class Behaviour { DECODES_EVERY_FRAME, DROPS_LEADING_FRAMES, DECODES_FIRST_FRAME_ONLY, FAILS_ON_PACKED_INPUT, STALLS_AFTER_PACKED_INPUT, STALLS, HANGS_ON_PACKED_INPUT, REFUSES_PACKED_INPUT, FAILS_TO_START }

	/**
	 * Answers one output per input, holding the PCM of the packets it decoded from that input.
	 * (`BufferInfo.set` is an empty stub in unit tests, so its fields are written directly.)
	 */
	private class FakeDecoder(
		private val behaviour: Behaviour,
		private val name: String = "c2.android.mp3.decoder",
		private val component: String = name,
	) {
		var released = false
		val packetsPerInput = mutableListOf<Int>()
		private val input = ByteBuffer.allocate(INPUT_BYTES)
		private val pending = ArrayDeque<ByteBuffer>()
		private var endQueued = false
		private var stalls = behaviour == Behaviour.STALLS
		private var hangs = false
		private var output: ByteBuffer = ByteBuffer.allocate(0)

		val codec: MediaCodec = mockk<MediaCodec>(relaxed = true).also { codec ->
			every { codec.name } returns name
			every { codec.canonicalName } returns component
			if (behaviour == Behaviour.FAILS_TO_START) every { codec.start() } throws IllegalStateException("start")
			every { codec.dequeueInputBuffer(any()) } answers { if (hangs) MediaCodec.INFO_TRY_AGAIN_LATER else 0 }
			every { codec.getInputBuffer(any()) } answers { input.clear(); input }
			every { codec.queueInputBuffer(any(), any(), any(), any(), any()) } answers {
				val size = arg<Int>(2)
				if (arg<Int>(4) and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
					endQueued = true
				} else {
					val offsets = 0 until size step PACKET_BYTES
					val packets = offsets.map { input.get(it + PAYLOAD_AT).toInt() }
					val damaged = offsets.any { input.get(it + PAYLOAD_AT + 1).toInt() == 1 }
					if (behaviour == Behaviour.FAILS_ON_PACKED_INPUT && packets.size > 1) throw IllegalStateException("packed input")
					if (behaviour == Behaviour.REFUSES_PACKED_INPUT && packets.size > 1) throw IllegalArgumentException("packed input")
					packetsPerInput += packets.size
					if (behaviour == Behaviour.STALLS_AFTER_PACKED_INPUT && packets.size > 1) stalls = true
					if (behaviour == Behaviour.HANGS_ON_PACKED_INPUT && packets.size > 1) hangs = true
					val leading = offsets.any { input.get(it + 4).toInt() != 0 }
					val decoded = when {
						behaviour == Behaviour.DROPS_LEADING_FRAMES && leading -> emptyList()
						behaviour == Behaviour.DECODES_FIRST_FRAME_ONLY -> packets.take(1)
						damaged -> emptyList()
						else -> packets
					}
					pending += pcmFor(decoded)
				}
			}
			every { codec.dequeueOutputBuffer(any(), any()) } answers {
				val info = firstArg<MediaCodec.BufferInfo>()
				val next = if (hangs) null else pending.removeFirstOrNull()
				when {
					next != null -> {
						output = next
						info.offset = 0
						info.size = next.capacity()
						info.flags = 0
						0
					}
					endQueued && !stalls -> {
						output = ByteBuffer.allocate(0)
						info.offset = 0
						info.size = 0
						info.flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM
						0
					}
					else -> MediaCodec.INFO_TRY_AGAIN_LATER
				}
			}
			every { codec.getOutputBuffer(any()) } answers { output }
			every { codec.release() } answers { released = true }
			// A stalled decode asks thousands of times, and a recorded call keeps its arguments and stack.
			excludeRecords {
				codec.dequeueInputBuffer(any())
				codec.dequeueOutputBuffer(any(), any())
			}
		}

		private fun pcmFor(packets: List<Int>): ByteBuffer {
			val bytes = ByteBuffer.allocate(packets.size * SAMPLES_PER_PACKET * 2).order(ByteOrder.nativeOrder())
			for (packet in packets) repeat(SAMPLES_PER_PACKET) { bytes.putShort(sample(packet, it)) }
			bytes.clear()
			return bytes
		}
	}

	private companion object {
		const val PACKETS = 10
		/** An MPEG-1 layer III frame at 32 kbps and 48 kHz. */
		const val PACKET_BYTES = 96
		const val INPUT_BYTES = 4 * PACKET_BYTES
		const val SIDE_INFO_BYTES = 32
		const val PAYLOAD_AT = 4 + SIDE_INFO_BYTES
		val MP3_HEADER = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x14, 0)
		const val CHANNELS = 2
		const val FRAMES_PER_PACKET = 1_152
		const val SAMPLES_PER_PACKET = FRAMES_PER_PACKET * CHANNELS

		val UNPACKED = List(PACKETS) { 1 }
		val PACKED = listOf(4, 4, 2)

		fun sample(packet: Int, index: Int) = (packet * 1_000 + index % 997).toShort()
	}
}
