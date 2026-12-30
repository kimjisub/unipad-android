package com.kimjisub.launchpad.midi

/**
 * The answer to the MIDI 1.0 Universal Non-Real-Time Identity Request (F0 7E <device> 06 01 F7) as a
 * Launchpad MK2 gives it, so software that lists only the Launchpads that answer finds the computer pad,
 * whose buttons already use [Mk2Layout].
 *
 * Source: Novation, "Launchpad MK2 Programmer's Reference Manual" v1.02, "Device Inquiry" (page 10) and
 * "Other SysEx Messages" (page 16). The reply is F0 7E <device ID> 06 02 00 20 29 69 00 00 00 followed by
 * the firmware revision as four decimal digits and F7. The device ID is 00h to 0Fh as set in the
 * bootloader (IDs 1 to 16); the device answers its own ID and 7Fh, which every Launchpad MK2 answers.
 */
internal object Mk2Identity {
    /** Bootloader ID 1, whose USB identity 69h is the family code in the reply. */
    const val DEVICE_ID = 0x00
    private const val ALL_DEVICES = 0x7f
    /** The manual's own example of the four-digit form (revision 138); no real firmware number is claimed. */
    private val REVISION = byteArrayOf(0, 1, 3, 8)
    private val REPLY = byteArrayOf(0xf0.toByte(), 0x7e, DEVICE_ID.toByte(), 0x06, 0x02, 0x00, 0x20, 0x29, 0x69, 0x00, 0x00, 0x00) +
        REVISION + 0xf7.toByte()

    /** [body] is a SysEx without F0 and F7. Returns the full reply, or null when it is not a question for this device. */
    fun reply(body: ByteArray): ByteArray? {
        if (body.size != 4 || body[0] != 0x7e.toByte() || body[2] != 0x06.toByte() || body[3] != 0x01.toByte()) return null
        val target = body[1].toInt()
        return if (target == ALL_DEVICES || target == DEVICE_ID) REPLY.copyOf() else null
    }
}
