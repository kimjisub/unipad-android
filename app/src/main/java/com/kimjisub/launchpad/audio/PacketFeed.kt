package com.kimjisub.launchpad.audio

import java.nio.ByteBuffer

/**
 * Fills decoder inputs from [source]. Unpacked, each input holds one packet, read straight into it.
 * [packs] puts consecutive packets into one input while they fit: MPEG audio frames each carry their
 * own header, and one input per 26 ms frame made the decoder calls cost several times the decoding.
 * The packet that no longer fits waits in a buffer as large as one input for the next one, so
 * decoded memory does not grow.
 */
internal class PacketFeed(private val source: AudioPacketSource, val packs: Boolean) {
	/** Packets taken from [source] so far. */
	var packets = 0L
		private set

	/** Inputs that were given more than one packet. */
	var packedInputs = 0
		private set

	/** Presentation time of the first packet of the last filled input. */
	var timeUs = 0L
		private set

	private var held: ByteBuffer? = null
	private var heldTimeUs = 0L
	private var scratch: ByteBuffer? = null
	private var ended = false

	/** Fills [input] from its start and returns the byte count, or -1 once every packet was given. */
	fun fill(input: ByteBuffer): Int {
		if (!packs) {
			val size = source.readPacket(input)
			if (size < 0) return -1
			timeUs = source.packetTimeUs
			source.advance()
			packets++
			return size
		}
		input.clear()
		var count = 0
		while (true) {
			val packet = held ?: readAhead(input.capacity()) ?: break
			if (packet.remaining() > input.remaining()) {
				// Unpacked, the extractor refuses a packet larger than the input in the same way.
				require(count > 0) { "Packet of ${packet.remaining()} bytes exceeds the decoder input of ${input.capacity()}" }
				held = packet
				break
			}
			if (count == 0) timeUs = heldTimeUs
			input.put(packet)
			held = null
			count++
		}
		if (count == 0) return -1
		if (count > 1) packedInputs++
		return input.position()
	}

	private fun readAhead(capacity: Int): ByteBuffer? {
		if (ended) return null
		val buffer = scratch?.takeIf { it.capacity() >= capacity } ?: ByteBuffer.allocate(capacity).also { scratch = it }
		buffer.clear()
		val size = source.readPacket(buffer)
		if (size < 0) {
			ended = true
			return null
		}
		heldTimeUs = source.packetTimeUs
		source.advance()
		packets++
		buffer.position(0)
		buffer.limit(size)
		return buffer
	}
}
