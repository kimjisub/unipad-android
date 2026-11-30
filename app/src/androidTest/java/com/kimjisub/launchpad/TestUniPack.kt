package com.kimjisub.launchpad

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A small UniPack written straight into the app's default workspace so UI tests always have a
 * pack to select, play and delete, whatever the emulator already holds.
 *
 * 8x8 square buttons (stretched with `squareButton = false`), two chains, LED and autoPlay present
 * (so every play option is shown), and every sound is silence so a run never plays audio through
 * the host speaker. [install] can give it another pad grid and chain count.
 */
object TestUniPack {
    const val FOLDER_NAME = "zz_ui_test_pack"
    const val TITLE = "UI Test Pack"
    const val PRODUCER = "UniPad UI Test"
    const val CHAINS = 2

    fun folder(context: Context): File =
        File(File(context.getExternalFilesDir(null), "UniPack"), FOLDER_NAME)

    fun exists(context: Context): Boolean = File(folder(context), "info").isFile

    /** [rows] is the pack's `buttonX`, [columns] its `buttonY`; [chains] must be 2 or more for its autoPlay. */
    fun install(
        context: Context,
        squareButton: Boolean = true,
        rows: Int = 8,
        columns: Int = 8,
        chains: Int = CHAINS,
        title: String = TITLE,
        producer: String = PRODUCER,
    ): File {
        val root = folder(context)
        clear(root)
        File(root, "sounds").mkdirs()
        File(root, "keyLED").mkdirs()

        File(root, "info").writeText(
            "title=$title\nproducerName=$producer\nbuttonX=$rows\nbuttonY=$columns\nchain=$chains\nsquareButton=$squareButton\n"
        )
        File(root, "sounds/silence.wav").writeBytes(silentWav())

        val keySound = StringBuilder()
        for (c in 1..chains) for (x in 1..rows) for (y in 1..columns) {
            keySound.append("$c $x $y silence.wav\n")
        }
        File(root, "keySound").writeText(keySound.toString())

        File(root, "keyLED/1 1 1 1").writeText("o 1 1 a 5\nd 100\nf 1 1\n")

        File(root, "autoPlay").writeText(autoPlayScript(rows, columns))
        return root
    }

    /**
     * Gives every pad its own copy of the silent sound, and chain 1's pad 1 1 [firstPadSounds] copies
     * that its repeated presses cycle through. Auto mapping reads each sound file's length once, so
     * a test that must see mapping in progress needs its presses to use different files.
     */
    fun giveEachPressItsOwnSound(context: Context, firstPadSounds: Int = 1) {
        val root = folder(context)
        val silence = File(root, "sounds/silence.wav")
        val lines = File(root, "keySound").readLines().filter { it.isNotBlank() }.flatMap { line ->
            val pad = line.substringBeforeLast(' ')
            val copies = if (pad == "1 1 1") firstPadSounds else 1
            (0 until copies).map { i ->
                val name = "silence_${pad.replace(' ', '_')}_$i.wav"
                silence.copyTo(File(root, "sounds/$name"), overwrite = true)
                "$pad $name"
            }
        }
        File(root, "keySound").writeText(lines.joinToString("\n", postfix = "\n"))
    }

    fun remove(context: Context) {
        clear(folder(context))
    }

    /**
     * A deletion failure run stopped before its cleanup leaves an [UnreachableFolder] in the pack,
     * which a delete by path cannot remove; take it apart first.
     */
    private fun clear(root: File) {
        UnreachableFolder(File(root, "sounds")).remove()
        root.deleteRecursively()
    }

    /** About 60 s of presses across chains 1 and 2, long enough for transport checks. */
    private fun autoPlayScript(rows: Int, columns: Int): String = buildString {
        for (step in 0 until AUTO_PLAY_STEPS) {
            if (step == AUTO_PLAY_STEPS / 2) append("c 2\n")
            val x = step % rows + 1
            val y = step / rows % columns + 1
            append("o $x $y\nd $AUTO_PLAY_DELAY_MS\nf $x $y\nd $AUTO_PLAY_DELAY_MS\n")
        }
    }

    private const val AUTO_PLAY_STEPS = 100
    private const val AUTO_PLAY_DELAY_MS = 300

    /** Length of the pack's AutoPlay: every step presses and releases a pad. */
    const val AUTO_PLAY_MS = AUTO_PLAY_STEPS * AUTO_PLAY_DELAY_MS * 2L

    /** 8 kHz mono 16-bit silence. */
    fun silentWav(durationMs: Int = 100): ByteArray {
        val sampleRate = 8000
        val dataSize = sampleRate * durationMs / 1000 * 2
        return ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + dataSize); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(sampleRate); putInt(sampleRate * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(dataSize)
        }.array()
    }
}
