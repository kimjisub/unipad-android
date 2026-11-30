package com.kimjisub.launchpad.audio

import android.media.MediaCodec
import android.media.MediaFormat
import com.kimjisub.launchpad.tool.Log
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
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
		val decoder = decoder(mime = MediaFormat.MIMETYPE_AUDIO_VORBIS) { FakeDecoder(Behaviour.DECODES_EVERY_FRAME) }

		decoder.decode(file, { false })!!
		val decoded = decoder.decode(file, { false })!!

		assertArrayEquals(expectedPcm(), decoded.pcm.copyOf(PACKETS * SAMPLES_PER_PACKET))
		assertEquals(listOf(UNPACKED, UNPACKED), codecs.map { it.packetsPerInput })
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
		assertEquals(listOf("decoder c2.fake.mp3.decoder decodes packed input differently, giving it one frame per input: loop.mp3"), errors)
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
		assertEquals(listOf("decoder c2.fake.mp3.decoder decodes packed input differently, giving it one frame per input: loop.mp3"), errors)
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
		assertTrue(errors.toString(), errors[0].startsWith("decoder c2.fake.mp3.decoder failed on packed input, giving it one frame per input from now on: loop.mp3: java.lang.IllegalStateException"))
		assertTrue(errors.toString(), errors.contains("decode recovered: loop.mp3 on attempt 2 of 3"))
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
	fun aPacketLargerThanTheInputFailsTheFileAsBefore() {
		val decoder = decoder(packetBytes = INPUT_BYTES + 1) { FakeDecoder(Behaviour.DECODES_EVERY_FRAME) }

		assertNull(decoder.decode(file, { false }))

		assertEquals(1, codecs.size)
		assertTrue(codecs.single().released)
		assertTrue(errors.toString(), errors.single().startsWith("decode failed: loop.mp3"))
	}

	private fun decoder(mime: String = MediaFormat.MIMETYPE_AUDIO_MPEG, packetBytes: Int = PACKET_BYTES, damagedPacket: () -> Int = { -1 }, next: () -> FakeDecoder) =
		AudioFileDecoder(
			openSource = { FakeSource(mime, packetBytes, damagedPacket()) },
			createCodec = { next().also { codecs += it }.codec },
			pause = { pauses += it },
		)

	private fun expectedPcm() = ShortArray(PACKETS * SAMPLES_PER_PACKET) { sample(it / SAMPLES_PER_PACKET, it % SAMPLES_PER_PACKET) }

	/** Each packet starts with an MPEG-1 layer III header and empty side information, then its index and whether it is damaged. */
	private class FakeSource(mime: String, private val packetBytes: Int, private val damagedPacket: Int) : AudioPacketSource {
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
			if (packetBytes >= PACKET_BYTES) buffer.put(MP3_HEADER).put(ByteArray(SIDE_INFO_BYTES)).put(index.toByte()).put(if (index == damagedPacket) 1 else 0)
			while (buffer.position() < packetBytes) buffer.put(0)
			buffer.flip()
			return packetBytes
		}
		override val packetTimeUs: Long get() = index * 26_000L
		override fun advance() { index++ }
		override fun close() {}
	}

	private enum class Behaviour { DECODES_EVERY_FRAME, DECODES_FIRST_FRAME_ONLY, FAILS_ON_PACKED_INPUT }

	/**
	 * Answers one output per input, holding the PCM of the packets it decoded from that input.
	 * (`BufferInfo.set` is an empty stub in unit tests, so its fields are written directly.)
	 */
	private class FakeDecoder(private val behaviour: Behaviour) {
		var released = false
		val packetsPerInput = mutableListOf<Int>()
		private val input = ByteBuffer.allocate(INPUT_BYTES)
		private val pending = ArrayDeque<ByteBuffer>()
		private var endQueued = false
		private var output: ByteBuffer = ByteBuffer.allocate(0)

		val codec: MediaCodec = mockk<MediaCodec>(relaxed = true).also { codec ->
			every { codec.name } returns "c2.fake.mp3.decoder"
			every { codec.dequeueInputBuffer(any()) } returns 0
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
					packetsPerInput += packets.size
					val decoded = when {
						behaviour == Behaviour.DECODES_FIRST_FRAME_ONLY -> packets.take(1)
						damaged -> emptyList()
						else -> packets
					}
					pending += pcmFor(decoded)
				}
			}
			every { codec.dequeueOutputBuffer(any(), any()) } answers {
				val info = firstArg<MediaCodec.BufferInfo>()
				val next = pending.removeFirstOrNull()
				when {
					next != null -> {
						output = next
						info.offset = 0
						info.size = next.capacity()
						info.flags = 0
						0
					}
					endQueued -> {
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
		const val PACKET_BYTES = 40
		const val INPUT_BYTES = 4 * PACKET_BYTES
		const val SIDE_INFO_BYTES = 32
		const val PAYLOAD_AT = 4 + SIDE_INFO_BYTES
		val MP3_HEADER = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0)
		const val CHANNELS = 2
		const val FRAMES_PER_PACKET = 1_152
		const val SAMPLES_PER_PACKET = FRAMES_PER_PACKET * CHANNELS

		val UNPACKED = List(PACKETS) { 1 }
		val PACKED = listOf(4, 4, 2)

		fun sample(packet: Int, index: Int) = (packet * 1_000 + index % 997).toShort()
	}
}
