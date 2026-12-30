package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.unipack.AutoPlayLine
import com.kimjisub.launchpad.unipack.AutoPlayTimeline
import com.kimjisub.launchpad.unipack.PackGrid

/*
 * Changing single steps of the auto play. Everything else keeps its time in the song: a new press or
 * release splits the wait it falls in. What a step does to the chain, and so to the steps after it, is
 * put right afterwards by [withChains].
 */

/** The wait a new step gets where there is none to share. */
const val NEW_STEP_MS = 200L

private typealias Lines = List<PackTextLine>

private fun AutoPlayDocument.with(lines: Lines) = AutoPlayDocument(text.with(lines), grid)
private fun AutoPlayDocument.command(line: PackTextLine) = AutoPlayLine.read(line.text, grid)
private fun AutoPlayDocument.press(line: PackTextLine) = command(line) as? AutoPlayLine.Press
private fun AutoPlayDocument.insert(lines: Lines, index: Int, vararg texts: String) = insertLines(lines, index, texts.toList(), text.newline)

/** The size of the grid is known here, so a line outside it was never a step. */
private fun AutoPlayDocument.placeOf(id: Int): Int? = text.lines.indexOfFirst { it.id == id }.takeIf { it >= 0 && press(text.lines[it]) != null }

private fun PackTextLine.token(index: Int, value: Any) = withText(withToken(text, index, value.toString()))
private fun Lines.replaced(index: Int, line: PackTextLine): Lines = mapIndexed { i, old -> if (i == index) line else old }

/**
 * Puts every press in [chains] (by step id) on its chain where a change before it moved it to another, with
 * as few chain lines as that takes: one right before a press is corrected, otherwise one is added.
 */
fun AutoPlayDocument.withChains(chains: Map<Int, Int>, wormholeOf: (PadPlace, Int) -> Int): AutoPlayDocument {
	val timeline = AutoPlayTimeline(ArrayList(), grid) { c, x, y, turn -> wormholeOf(PadPlace(c, x, y), turn) }
	val lines = text.lines
	val result = ArrayList<PackTextLine>(lines.size + 2)
	for ((i, line) in lines.withIndex()) {
		var kept = line
		var command = command(line)
		if (command is AutoPlayLine.Chain) {
			val next = lines.getOrNull(i + 1)?.takeIf { press(it) != null }?.let { chains[it.id] }
			if (next != null && next != command.chain) {
				kept = line.token(1, next + 1)
				command = AutoPlayLine.Chain(next)
			}
		} else if (command is AutoPlayLine.Press) {
			val wanted = chains[line.id]
			if (wanted != null && wanted != timeline.chain) {
				result.add(PackTextLine.new("c ${wanted + 1}", text.newline))
				timeline.add(AutoPlayLine.Chain(wanted))
			}
		}
		timeline.add(command)
		result.add(kept)
	}
	return if (result.size == lines.size && result.indices.all { result[it] === lines[it] }) this else with(result)
}

/**
 * Adds a press of [pad] after or before the step [near], halfway to the step on that side, or as the only
 * one where there are none. The chain is for [withChains] to set. Returns the new step's id too.
 */
fun AutoPlayDocument.withStep(near: Int?, after: Boolean, pad: PadPlace): Pair<AutoPlayDocument, Int> {
	val text = "t ${pad.x + 1} ${pad.y + 1}"
	val lines = this.text.lines
	val presses = lines.indices.filter { press(lines[it]) != null }
	val at = near?.let(::placeOf)
	val changed = when {
		at == null -> insert(lines, lines.size, text)
		after && at == presses.last() -> {
			val trailing = waits(lines.subList(at, lines.size))
			if (trailing > 0) insert(lines, lines.size, text) else insert(lines, lines.size, "d $NEW_STEP_MS", text)
		}
		!after && at == presses.first() -> {
			val lead = waits(lines.subList(0, at))
			if (lead > 0) insertAt(lines, 0, at, lead / 2, text) else insert(lines, at, text, "d $NEW_STEP_MS")
		}
		else -> {
			val from = if (after) at else presses[presses.indexOf(at) - 1]
			val to = presses[presses.indexOf(from) + 1]
			val gap = waits(lines.subList(from, to))
			if (gap > 0) insertAt(lines, from + 1, to, gap / 2, text) else insert(lines, if (after) at + 1 else at, text)
		}
	}
	val old = lines.mapTo(HashSet()) { it.id }
	return with(changed).let { document -> document to changed.first { it.id !in old && document.press(it) != null }.id }
}

private fun AutoPlayDocument.waits(lines: Lines): Long = lines.sumOf { (command(it) as? AutoPlayLine.Wait)?.ms?.toLong() ?: 0L }

/** Puts [new] [ms] of waiting after line [from], at the latest before line [limit]; the wait it falls in is split. */
private fun AutoPlayDocument.insertAt(lines: Lines, from: Int, limit: Int, ms: Long, new: String): Lines {
	var left = ms
	for (i in from until limit) {
		if (left <= 0) return insert(lines, i, new)
		val wait = (command(lines[i]) as? AutoPlayLine.Wait)?.ms ?: continue
		if (wait <= 0) continue
		if (wait < left) {
			left -= wait
			continue
		}
		if (wait.toLong() == left) return insert(lines, i + 1, new)
		return insert(lines.replaced(i, lines[i].token(1, left)), i + 1, new, "d ${wait - left}")
	}
	return if (left > 0 && limit == lines.size) insert(lines, limit, "d $left", new) else insert(lines, limit, new)
}

/** The line that lets the pad of the press at [at] go; null when the pad is pressed again first, or never let go. */
private fun AutoPlayDocument.releaseOf(lines: Lines, at: Int): Int? {
	val press = press(lines[at])!!
	if (press.release) return null
	for (i in at + 1 until lines.size) {
		val next = command(lines[i])
		if (next is AutoPlayLine.Press && next.x == press.x && next.y == press.y) return null
		if (next is AutoPlayLine.Release && next.x == press.x && next.y == press.y) return i
	}
	return null
}

/** Without the release at [at]; the wait it had split is one again. */
private fun AutoPlayDocument.withoutRelease(lines: Lines, at: Int): Lines {
	val before = (lines.getOrNull(at - 1)?.let(::command) as? AutoPlayLine.Wait)?.ms ?: 0
	val after = (lines.getOrNull(at + 1)?.let(::command) as? AutoPlayLine.Wait)?.ms ?: 0
	if (before <= 0 || after <= 0 || before.toLong() + after > Int.MAX_VALUE) return lines.filterIndexed { i, _ -> i != at }
	return lines.replaced(at - 1, lines[at - 1].token(1, before + after)).filterIndexed { i, _ -> i != at && i != at + 1 }
}

/** Lets the pad of the press at [at] go after [ms], or right before its next press. */
private fun AutoPlayDocument.withRelease(lines: Lines, at: Int, ms: Long): Lines {
	val press = press(lines[at])!!
	val limit = (at + 1 until lines.size).firstOrNull { i ->
		val next = command(lines[i])
		(next is AutoPlayLine.Press && next.x == press.x && next.y == press.y) || (next is AutoPlayLine.Release && next.x == press.x && next.y == press.y)
	} ?: lines.size
	return insertAt(lines, at + 1, limit, ms, "f ${press.x + 1} ${press.y + 1}")
}

/** Holds the step's pad for [ms], or only touches it when null. The other steps keep their times. */
fun AutoPlayDocument.withHold(id: Int, ms: Long?): AutoPlayDocument {
	val at = placeOf(id) ?: return this
	val released = releaseOf(text.lines, at)?.let { withoutRelease(text.lines, it) } ?: text.lines
	val long = text.lines[at].text.trimStart('\uFEFF', ' ', '\t').let { it.startsWith("on") || it.startsWith("touch") }
	val option = if (ms == null) (if (long) "touch" else "t") else if (long) "on" else "o"
	val changed = released.replaced(at, released[at].token(0, option))
	return with(if (ms == null) changed else withRelease(changed, at, ms))
}

/** Gives the step another pad; how long it is held stays. The chain is for [withChains] to set. */
fun AutoPlayDocument.withPad(id: Int, pad: PadPlace): AutoPlayDocument {
	val at = placeOf(id) ?: return this
	val press = press(text.lines[at])!!
	if (press.x == pad.x && press.y == pad.y) return this
	val (released, held) = lettingGo(text.lines, at)
	// As when a step is removed: the release stays for an earlier press that already held the pad.
	val lines = if (heldBefore(at, press)) text.lines else released
	val changed = lines.replaced(at, lines[at].token(1, pad.x + 1).token(2, pad.y + 1))
	return with(if (held == null) changed else withRelease(changed, at, held))
}

/** The lines without the release of the press at [at], and how long that press was held. */
private fun AutoPlayDocument.lettingGo(lines: Lines, at: Int): Pair<Lines, Long?> {
	val release = releaseOf(lines, at) ?: return lines to null
	return withoutRelease(lines, release) to waits(lines.subList(at, release)).coerceAtLeast(0)
}

/** Exchanges the step with the one after it. The times stay where they are; each press keeps how long it is held. */
fun AutoPlayDocument.withNextFirst(id: Int): AutoPlayDocument {
	val first = placeOf(id) ?: return this
	val second = (first + 1 until text.lines.size).firstOrNull { press(text.lines[it]) != null } ?: return this
	val secondId = text.lines[second].id
	fun Lines.at(id: Int) = indexOfFirst { it.id == id }
	val (withoutFirst, firstHeld) = lettingGo(text.lines, first)
	val (lines, secondHeld) = lettingGo(withoutFirst, withoutFirst.at(secondId))
	val a = lines.at(id)
	val b = lines.at(secondId)
	var changed = lines.replaced(a, PackTextLine(secondId, lines[b].text, lines[a].end)).replaced(b, PackTextLine(id, lines[a].text, lines[b].end))
	// The later press first: its release must not stop the search for the earlier one's place.
	if (firstHeld != null) changed = withRelease(changed, changed.at(id), firstHeld)
	if (secondHeld != null) changed = withRelease(changed, changed.at(secondId), secondHeld)
	return with(changed)
}

/** From the step [before] on, the song is on [chain], until its next chain move. */
fun AutoPlayDocument.withChainMove(before: Int, chain: Int): AutoPlayDocument {
	val at = placeOf(before) ?: return this
	text.lines.getOrNull(at - 1)?.takeIf { command(it) is AutoPlayLine.Chain }?.let { return withChain(it.id, chain) }
	return with(insert(text.lines, at, "c ${chain + 1}"))
}

/** Changes the chain a chain line moves to. */
fun AutoPlayDocument.withChain(id: Int, chain: Int): AutoPlayDocument =
	with(text.lines.map { if (it.id == id && command(it) is AutoPlayLine.Chain) it.token(1, chain + 1) else it })

fun AutoPlayDocument.withoutChain(id: Int): AutoPlayDocument =
	with(text.lines.filter { it.id != id || command(it) !is AutoPlayLine.Chain })

/** An auto play without a line, to add the first step to. */
fun emptyAutoPlay(grid: PackGrid): AutoPlayDocument = AutoPlayDocument.of("", grid)

/** A draft whose auto play was changed, and how many of the steps not meant to change play another sound for it. */
class StepChange(val draft: PackDraft, val otherSounds: Int)

/**
 * Changes steps of the auto play and keeps every other one on its chain. [change] also returns the chains it
 * gives to steps itself, by step id. The number of a pad's presses before a step, which decides the sound it
 * plays, can still differ; [StepChange.otherSounds] counts those that play another one.
 */
fun DraftReading.changeSteps(change: (AutoPlayDocument) -> Pair<AutoPlayDocument, Map<Int, Int>>): StepChange {
	val document = draft.autoPlay ?: emptyAutoPlay(draft.grid)
	val steps = autoPlay?.steps.orEmpty()
	val (edited, moved) = change(document)
	val changed = edited.withChains(steps.associate { it.id to it.pad.chain } + moved, ::wormholeOf)
	val next = draft.copy(autoPlay = changed)
	val after = DraftReading(next).let { reading -> reading.autoPlay!!.steps.associate { it.id to reading.soundAt(it.pad, it.turn)?.mapped?.id } }
	return StepChange(next, steps.count { it.id !in moved && it.id in after && after[it.id] != soundAt(it.pad, it.turn)?.mapped?.id })
}
