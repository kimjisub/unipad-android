package com.kimjisub.launchpad.unipack.challenge

import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Identifies a section by what it plays, so a listed section is offered only for the content that
 * was checked. [layout] covers the pack's grid, the presses and waits, and each press's sound file
 * name, size and lights; it reads no sound file. [sounds] covers the bytes of those sound files.
 */
data class SectionFingerprint(val layout: String, val sounds: String) {
	companion object {
		/** Raise when the rules of [SectionInspector] or what a fingerprint covers changes. */
		private const val RULES = 1

		fun layout(pack: UniPack, section: Section): String {
			val text = StringBuilder()
			text.append("rules ").append(RULES).append('\n')
			text.append("grid ${pack.buttonX} ${pack.buttonY} ${pack.chain} ${pack.squareButton}\n")
			text.append("section ${section.chain} ${section.start} ${section.end}\n")
			val elements = pack.autoPlayTable?.elements.orEmpty()
			for (index in section.start..minOf(section.end, elements.lastIndex)) {
				when (val element = elements[index]) {
					is AutoPlay.Element.On -> {
						text.append("on ${element.x} ${element.y} ${element.currChain} ${element.num}\n")
						pack.soundGet(element.currChain, element.x, element.y, element.num)?.let {
							text.append("sound ${it.originalName} ${it.file.length()} ${it.loop} ${it.wormhole}\n")
						}
						pack.lightOf(element.currChain, element.x, element.y, element.num)?.let { appendLight(text, it) }
					}
					is AutoPlay.Element.Off -> text.append("off ${element.x} ${element.y}\n")
					is AutoPlay.Element.Delay -> text.append("delay ${element.delay}\n")
					is AutoPlay.Element.Chain -> text.append("chain ${element.c}\n")
				}
			}
			return hex(MessageDigest.getInstance("SHA-256").digest(text.toString().toByteArray()))
		}

		/** Reads every sound file of [section]; throws [IOException] when one cannot be read. */
		@Throws(IOException::class)
		fun sounds(pack: UniPack, section: Section): String {
			val digest = MessageDigest.getInstance("SHA-256")
			for (file in soundFiles(pack, section)) {
				digest.update(hash(file))
			}
			return hex(digest.digest())
		}

		/** The section's sound files in the order first pressed, each once. */
		fun soundFiles(pack: UniPack, section: Section): List<File> = section.targets
			.mapNotNull { pack.soundGet(section.chain, it.x, it.y, it.num)?.file }
			.distinctBy { it.absolutePath }

		private fun hash(file: File): ByteArray {
			val digest = MessageDigest.getInstance("SHA-256")
			file.inputStream().use { input ->
				val buffer = ByteArray(64 * 1024)
				while (true) {
					val read = input.read(buffer)
					if (read < 0) break
					digest.update(buffer, 0, read)
				}
			}
			return digest.digest()
		}

		private fun appendLight(text: StringBuilder, light: LedAnimation) {
			text.append("light ${light.loop}")
			for (event in light.ledEvents) when (event) {
				is LedAnimation.LedEvent.On -> text.append(" o${event.x},${event.y},${event.color},${event.velocity}")
				is LedAnimation.LedEvent.Off -> text.append(" f${event.x},${event.y}")
				is LedAnimation.LedEvent.Delay -> text.append(" d${event.delay}")
				is LedAnimation.LedEvent.Chain -> text.append(" c${event.chain}")
			}
			text.append('\n')
		}

		private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
	}
}
