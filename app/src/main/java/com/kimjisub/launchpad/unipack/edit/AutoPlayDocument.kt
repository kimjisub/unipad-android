package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.unipack.AutoPlayLine
import com.kimjisub.launchpad.unipack.AutoPlayTimeline
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.struct.AutoPlay

/**
 * One press of the auto play. [pad] has the chain the press lands on, a sound's own chain move included,
 * and [turn] says which of the pad's sounds it plays. [gapMs] is the wait until the next press, null for
 * the last one. [element] is the press's place in [AutoPlayReading.elements].
 */
data class AutoPlayStep(val id: Int, val pad: PadPlace, val turn: Int, val gapMs: Long?, val element: Int)

/** What the auto play means with a given sound table. */
class AutoPlayReading(val elements: List<AutoPlay.Element>, val steps: List<AutoPlayStep>)

/**
 * The pack's autoPlay file. Editing a step touches only its own lines: releases, chain lines and lines
 * that are not read keep their place, and a chain moved by a sound is never written down.
 */
class AutoPlayDocument private constructor(internal val text: PackText, private val grid: PackGrid, private val read: Map<Int, AutoPlayLine>) {

	internal constructor(text: PackText, grid: PackGrid) : this(text, grid, text.lines.associate { it.id to AutoPlayLine.read(it.text, grid) })

	/** Reads the steps; [wormholeOf] answers the chain move of the sound a press plays. */
	fun read(wormholeOf: (PadPlace, Int) -> Int): AutoPlayReading {
		val elements = ArrayList<AutoPlay.Element>()
		val timeline = AutoPlayTimeline(elements, grid) { c, x, y, turn -> wormholeOf(PadPlace(c, x, y), turn) }
		val presses = ArrayList<Pair<Int, Int>>() // line id to element index
		val waits = ArrayList<Long>()
		for (line in text.lines) {
			val command = read.getValue(line.id)
			if (command is AutoPlayLine.Press) {
				presses.add(line.id to elements.size)
				waits.add(0)
			} else if (command is AutoPlayLine.Wait && waits.isNotEmpty()) waits[waits.lastIndex] += command.ms
			timeline.add(command)
		}
		timeline.finish()
		return AutoPlayReading(elements, presses.mapIndexed { i, (id, element) ->
			val on = elements[element] as AutoPlay.Element.On
			AutoPlayStep(id, PadPlace(on.currChain, on.x, on.y), on.num, waits[i].takeIf { i < presses.lastIndex }, element)
		})
	}

	/**
	 * Gives the steps in [gaps] (by id) new waits until their next press, and the first press a new wait
	 * before it with [lead]. The difference goes to the last wait of the stretch, and to the ones before
	 * it when that is not enough, so a release or chain line in it keeps its time after the press.
	 */
	fun withGaps(gaps: Map<Int, Long>, lead: Long? = null): AutoPlayDocument {
		val result = ArrayList<PackTextLine>(text.lines.size)
		val stretch = ArrayList<PackTextLine>()
		val changed = ArrayList<PackTextLine>()
		var target = lead
		for (line in text.lines) {
			if (read.getValue(line.id) !is AutoPlayLine.Press) {
				stretch.add(line)
				continue
			}
			target?.let { retime(stretch, it, changed) }
			result.addAll(stretch)
			stretch.clear()
			result.add(line)
			target = gaps[line.id]
		}
		result.addAll(stretch)
		return AutoPlayDocument(text.with(result), grid, read + changed.associate { it.id to AutoPlayLine.read(it.text, grid) })
	}

	private fun retime(stretch: MutableList<PackTextLine>, target: Long, changed: MutableList<PackTextLine>) {
		val waits = stretch.indices.filter { read[stretch[it].id] is AutoPlayLine.Wait }
		fun ms(index: Int) = (read.getValue(stretch[index].id) as AutoPlayLine.Wait).ms.toLong()
		var left = target - waits.sumOf(::ms)
		if (left == 0L) return
		if (waits.isEmpty()) {
			stretch.add(PackTextLine.new("d $left", text.newline).also(changed::add))
			return
		}
		for (index in waits.asReversed()) {
			val now = ms(index)
			// A wait gives up at most its own length; the first one asked takes all that is added.
			val next = if (left >= 0) now + left else now + maxOf(left, -maxOf(now, 0))
			if (next != now) stretch[index] = stretch[index].let { it.withText(withToken(it.text, 1, next.toString())) }.also(changed::add)
			left -= next - now
			if (left == 0L) return
		}
	}

	/**
	 * Removes a press. The waits stay, so everything else keeps its time in the song. The release that
	 * answers the press goes with it, unless the pad was already held by an earlier press.
	 */
	fun removeStep(id: Int): AutoPlayDocument {
		val at = text.lines.indexOfFirst { it.id == id }
		val press = read[id] as? AutoPlayLine.Press ?: return this
		val removed = mutableSetOf(id)
		if (!press.release && !heldBefore(at, press)) {
			for (line in text.lines.subList(at + 1, text.lines.size)) {
				val next = read.getValue(line.id)
				if (next is AutoPlayLine.Press && next.x == press.x && next.y == press.y) break
				if (next is AutoPlayLine.Release && next.x == press.x && next.y == press.y) {
					removed += line.id
					break
				}
			}
		}
		return AutoPlayDocument(text.with(text.lines.filter { it.id !in removed }), grid, read - removed)
	}

	private fun heldBefore(at: Int, press: AutoPlayLine.Press): Boolean {
		for (line in text.lines.subList(0, at).asReversed()) {
			val command = read.getValue(line.id)
			if (command is AutoPlayLine.Release && command.x == press.x && command.y == press.y) return false
			if (command is AutoPlayLine.Press && command.x == press.x && command.y == press.y) return !command.release
		}
		return false
	}

	companion object {
		internal fun of(content: String, grid: PackGrid) = AutoPlayDocument(PackText.of(content), grid)
	}
}
