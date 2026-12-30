package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.unipack.KeySoundLine
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.struct.Sound

/** A pad on a chain, 0-based: [x] is the row from the top and [y] the column from the left. */
data class PadPlace(val chain: Int, val x: Int, val y: Int)

operator fun PackGrid.contains(pad: PadPlace): Boolean = pad.chain in 0 until chains && pad.x in 0 until rows && pad.y in 0 until columns

/** A sound mapped to a pad. [loop] and [wormhole] are the stored values, as in [Sound]. */
data class MappedSound(val id: Int, val pad: PadPlace, val name: String, val loop: Long, val wormhole: Int)

/**
 * The pack's keySound file. A pad plays its lines in file order, one for each press, so changing the
 * order only exchanges those lines and leaves the lines of other pads where they are. Lines that are
 * not read (comments, pads the pack lacks) always stay.
 */
class KeySoundDocument private constructor(
	internal val text: PackText,
	private val grid: PackGrid,
	/** The lines that name a sound, those of pads outside [grid] included. */
	private val sounds: Map<Int, MappedSound>,
) {

	internal constructor(text: PackText, grid: PackGrid) : this(text, grid, text.lines.mapNotNull { read(it, grid) }.associateBy { it.id })

	private val byPad: Map<PadPlace, List<MappedSound>> by lazy {
		lines.filter { it.pad in grid }.groupBy { it.pad }
	}

	/** The sounds of the pads the pack has. */
	val all: Collection<MappedSound> get() = byPad.values.flatten()

	/** Every line that names a sound, in file order; one of a pad outside the grid plays nothing but is kept. */
	val lines: List<MappedSound> by lazy { text.lines.mapNotNull { sounds[it.id] } }

	/** The pad's sounds in the order presses play them, those whose file is missing included. */
	fun soundsOf(pad: PadPlace): List<MappedSound> = byPad[pad].orEmpty()

	/** The same lines read for another pack size. */
	fun withGrid(grid: PackGrid): KeySoundDocument = if (grid == this.grid) this else KeySoundDocument(text, grid)

	/** Adds [names] as the pad's last sounds, right under its other lines. */
	fun add(pad: PadPlace, names: List<String>): KeySoundDocument {
		val last = soundsOf(pad).lastOrNull()?.id
		val index = if (last == null) text.lines.size else text.lines.indexOfFirst { it.id == last } + 1
		val added = names.map { "${pad.chain + 1} ${pad.x + 1} ${pad.y + 1} $it" }
		return KeySoundDocument(text.with(insertLines(text.lines, index, added, text.newline)), grid)
	}

	fun remove(id: Int): KeySoundDocument = remove(setOf(id))

	fun remove(ids: Set<Int>): KeySoundDocument =
		if (ids.isEmpty()) this else KeySoundDocument(text.with(text.lines.filter { it.id !in ids }), grid, sounds - ids)

	/** The lines [ids] play the sound called [name] instead. */
	fun withName(ids: Set<Int>, name: String): KeySoundDocument =
		if (ids.isEmpty()) this else KeySoundDocument(text.with(text.lines.map { if (it.id in ids) it.withText(withToken(it.text, NAME, name)) else it }), grid)

	/** Gives [to] what [from] plays instead of its own sounds; with [move], [from] is left empty. */
	fun copyPad(from: PadPlace, to: PadPlace, move: Boolean): KeySoundDocument {
		if (from == to) return this
		val cleared = clear(to)
		val moved = soundsOf(from).mapTo(HashSet()) { it.id }
		if (move) return KeySoundDocument(text.with(cleared.text.lines.map { if (it.id in moved) it.withText(onPad(it.text, to)) else it }), grid)
		return cleared.append(text.lines.filter { it.id in moved }.map { onPad(it.text, to) })
	}

	/** Gives every pad of chain [to] what the same pad of chain [from] plays. */
	fun copyChain(from: Int, to: Int): KeySoundDocument {
		if (from == to) return this
		val copies = text.lines.mapNotNull { line -> sounds[line.id]?.pad?.takeIf { it.chain == from && it in grid }?.let { onPad(line.text, it.copy(chain = to)) } }
		return remove(all.filter { it.pad.chain == to }.mapTo(HashSet()) { it.id }).append(copies)
	}

	fun clear(pad: PadPlace): KeySoundDocument = remove(soundsOf(pad).mapTo(HashSet()) { it.id })

	private fun append(lines: List<String>) =
		if (lines.isEmpty()) this else KeySoundDocument(text.with(insertLines(text.lines, text.lines.size, lines, text.newline)), grid)

	private fun onPad(line: String, pad: PadPlace) =
		withToken(withToken(withToken(line, 0, (pad.chain + 1).toString()), 1, (pad.x + 1).toString()), 2, (pad.y + 1).toString())

	/** Moves the pad's [from]th sound to be its [to]th. */
	fun move(pad: PadPlace, from: Int, to: Int): KeySoundDocument {
		val order = soundsOf(pad).map { it.id }.toMutableList()
		if (from !in order.indices || to !in order.indices || from == to) return this
		val places = order.toList()
		order.add(to, order.removeAt(from))
		val lines = text.lines.associateBy { it.id }
		val placed = places.zip(order).toMap()
		return KeySoundDocument(
			text.with(text.lines.map { line ->
				val moved = placed[line.id]?.let(lines::getValue) ?: return@map line
				PackTextLine(moved.id, moved.text, line.end)
			}),
			grid, sounds,
		)
	}

	fun withLoop(id: Int, loop: Long): KeySoundDocument = change(id) { withToken(it, LOOP, (loop + 1).toString()) }

	/** [chain] is 0-based, or [Sound.NO_WORMHOLE] to stay on the chain. */
	fun withWormhole(id: Int, chain: Int): KeySoundDocument {
		if (sounds[id]?.wormhole == chain) return this
		return change(id) { withToken(it, WORMHOLE, (chain + 1).toString(), mapOf(LOOP to "1")) }
	}

	private fun change(id: Int, edit: (String) -> String): KeySoundDocument {
		val lines = text.lines.map { if (it.id == id) it.withText(edit(it.text)) else it }
		val changed = lines.first { it.id == id }
		return KeySoundDocument(text.with(lines), grid, sounds + (id to read(changed, grid)!!))
	}

	private companion object {
		// Tokens of `chain x y sound loop wormhole`.
		const val NAME = 3
		const val LOOP = 4
		const val WORMHOLE = 5

		fun read(line: PackTextLine, grid: PackGrid): MappedSound? {
			val read = KeySoundLine.read(line.text, grid) as? KeySoundLine.Mapped ?: return null
			return MappedSound(line.id, PadPlace(read.chain, read.x, read.y), read.name, read.loop, read.wormhole)
		}
	}
}
