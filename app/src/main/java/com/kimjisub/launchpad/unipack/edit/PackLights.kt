package com.kimjisub.launchpad.unipack.edit

import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** When and how long a file was as it was listed, to notice that something else wrote it since. */
internal data class FileStamp(val modified: Long, val length: Long) {
	companion object {
		fun of(file: File) = FileStamp(file.lastModified(), file.length())
	}
}

/**
 * What a keyLED file held when the pack was opened. Only its place is known until [read]: a pack can
 * have hundreds of files. Before a save moves or replaces the file, [keep] takes its bytes along, so an
 * undo past the save still has them.
 */
class LightSource internal constructor(internal val file: File, private val stamp: FileStamp) {
	@Volatile private var kept: ByteArray? = null

	/** Off the main thread. Throws when the file is no longer the one that was listed. */
	internal fun bytes(): ByteArray = kept ?: file.readBytes().also {
		if (FileStamp.of(file) != stamp) throw PackSaveException(PackSaveException.Reason.CHANGED_OUTSIDE)
	}

	internal fun keep() {
		kept = bytes()
	}
}

/** One light of a pad. [loop] is how often it plays, 0 for as long as the pad is held. [document] is null until it is changed. */
class PackLight internal constructor(val id: Int, val loop: Int, val source: LightSource?, val document: LedDocument?) {

	/** Off the main thread while the light was not changed yet. */
	fun read(): LedDocument = document ?: LedDocument.read(source!!.bytes())

	internal fun bytes(): ByteArray = document?.bytes() ?: source!!.bytes()

	internal fun with(loop: Int = this.loop, document: LedDocument? = this.document) = PackLight(id, loop, source, document)

	/** Another light that does the same. */
	fun copy(): PackLight = PackLight(ids.incrementAndGet(), loop, source, document)

	/** Whether both write the same file; needs no file, as a changed document knows what it was read as. */
	internal fun sameContent(other: PackLight): Boolean {
		if (document === other.document && source === other.source) return true
		if (source === other.source) return (document ?: other.document!!.original).sameContent(other.document ?: document!!.original)
		return document != null && other.document != null && document.sameContent(other.document)
	}

	companion object {
		private val ids = AtomicInteger()
		fun new(document: LedDocument, loop: Int = 1) = PackLight(ids.incrementAndGet(), loop, null, document)
		internal fun stored(source: LightSource, loop: Int) = PackLight(ids.incrementAndGet(), loop, source, null)
	}
}

/** The lights of each pad in the order presses play them. */
class PackLights internal constructor(internal val byPad: Map<PadPlace, List<PackLight>> = emptyMap()) {
	fun of(pad: PadPlace): List<PackLight> = byPad[pad].orEmpty()

	/** The pad of every light, those outside the pack's size included. */
	val pads: List<PadPlace> get() = byPad.flatMap { (pad, lights) -> lights.map { pad } }

	fun find(id: Int): PackLight? = byPad.values.firstNotNullOfOrNull { lights -> lights.firstOrNull { it.id == id } }

	/** Puts [light] before the pad's [index]th light, or last. */
	fun add(pad: PadPlace, light: PackLight, index: Int = of(pad).size) = with(pad, of(pad).toMutableList().apply { add(index, light) })

	fun remove(pad: PadPlace, id: Int) = with(pad, of(pad).filter { it.id != id })

	/** Moves the pad's [from]th light to be its [to]th. */
	fun move(pad: PadPlace, from: Int, to: Int): PackLights {
		val lights = of(pad)
		if (from !in lights.indices || to !in lights.indices || from == to) return this
		return with(pad, lights.toMutableList().apply { add(to, removeAt(from)) })
	}

	fun change(pad: PadPlace, id: Int, edit: (PackLight) -> PackLight) = with(pad, of(pad).map { if (it.id == id) edit(it) else it })

	private fun with(pad: PadPlace, lights: List<PackLight>) = PackLights(if (lights.isEmpty()) byPad - pad else byPad + (pad to lights))
}
