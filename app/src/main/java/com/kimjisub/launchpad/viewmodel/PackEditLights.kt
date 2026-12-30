@file:Suppress("EmptyMethod") // private set on mutableStateOf generates empty setter bytecode

package com.kimjisub.launchpad.viewmodel

import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.edit.LedCell
import com.kimjisub.launchpad.unipack.edit.LedColor
import com.kimjisub.launchpad.unipack.edit.LedDocument
import com.kimjisub.launchpad.unipack.edit.LedPicture
import com.kimjisub.launchpad.unipack.edit.LedReading
import com.kimjisub.launchpad.unipack.edit.LightSource
import com.kimjisub.launchpad.unipack.edit.PackLight
import com.kimjisub.launchpad.unipack.edit.PackLights
import com.kimjisub.launchpad.unipack.edit.PadPlace
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * The lights part of the pack editor: the chosen pad's lights, and the one that is open to be painted.
 * The draft itself stays with [PackEditViewModel], so undo, saving and leaving treat lights like the rest.
 * A light plays on the screen only.
 */
@MainThread
class PackEditLights internal constructor(
	private val host: Host,
	private val scope: CoroutineScope,
	private val io: CoroutineDispatcher,
	private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
	internal interface Host {
		val lights: PackLights?
		val grid: PackGrid
		val pad: PadPlace
		val busy: Boolean
		fun edit(merge: Any?, change: (PackLights) -> PackLights)
		fun unreadable(e: IOException)
	}

	var chosenId by mutableStateOf<Int?>(null)
		private set

	/** The light being painted; null while the pad's lights are listed. */
	var openId by mutableStateOf<Int?>(null)
		private set

	/** The frame of the open light on the grid, 0-based. */
	var frame by mutableIntStateOf(0)
		private set

	/** What the open light shows, read again with each change. */
	var reading by mutableStateOf<LedReading?>(null)
		private set

	/** The colour to paint with; null turns lights off. */
	var brush by mutableStateOf<LedColor?>(LedColor.PALETTE[FIRST_COLOR])
		private set

	/** The light to paste on any pad. */
	var copied by mutableStateOf<PackLight?>(null)
		private set
	var playingId by mutableStateOf<Int?>(null)
		private set
	private var played by mutableStateOf<LedPicture?>(null)

	/** Files of the chosen pad that were read; those that could not be are in [unreadable]. */
	private val documents = mutableStateMapOf<LightSource, LedDocument>()
	private val unreadable = mutableStateMapOf<LightSource, Unit>()
	private var loading: Job? = null
	private var playJob: Job? = null
	private var stroke = 0
	private var readGrid: PackGrid? = null

	val list: List<PackLight> get() = host.lights?.of(host.pad).orEmpty()
	val opened: PackLight? get() = list.firstOrNull { it.id == openId }
	fun count(pad: PadPlace): Int = host.lights?.of(pad)?.size ?: 0

	/** Null until the light's file was read. */
	fun document(light: PackLight): LedDocument? = light.document ?: documents[light.source]
	fun isUnreadable(light: PackLight): Boolean = light.document == null && light.source in unreadable

	/** What the grid shows now: a light that plays, or the open one's frame. */
	val picture: LedPicture? get() = played ?: reading?.pictures?.getOrNull(frame)

	// The pad's lights

	/** Another pad, chain or part of the editor is shown. */
	internal fun padChanged() {
		stop()
		close()
		chosenId = list.firstOrNull()?.id
		load()
	}

	/** The draft changed, by an edit, an undo or a save: choices on what is gone move on. */
	internal fun draftChanged() {
		stop()
		if (list.none { it.id == chosenId }) chosenId = (list.getOrNull(chosenAt) ?: list.lastOrNull())?.id
		chosenAt = list.indexOfFirst { it.id == chosenId }
		load()
		show()
	}

	private var chosenAt = 0

	fun choose(id: Int) {
		if (playingId != null && playingId != id) stop()
		chosenId = id
		chosenAt = list.indexOfFirst { it.id == id }
	}

	/** Reads the listed lights that were not read yet, and forgets those of other pads. */
	private fun load() {
		val listed = list
		// One that was changed keeps what was read, for an undo.
		documents.keys.filter { source -> listed.none { it.source === source } }.forEach(documents::remove)
		loading?.cancel()
		val missing = listed.filter { it.document == null }.mapNotNull { it.source }.filter { it !in documents && it !in unreadable }.toSet()
		if (missing.isEmpty()) return
		loading = scope.launch {
			for (light in listed.filter { it.document == null && it.source in missing }) {
				try {
					documents[light.source!!] = withContext(io) { light.read() }
				} catch (e: IOException) {
					Log.err("A light could not be read", e)
					unreadable[light.source!!] = Unit
					host.unreadable(e)
				}
				if (light.id == openId) show()
			}
		}
	}

	fun add() {
		val light = PackLight.new(LedDocument.blank())
		edit { it.add(host.pad, light) }
		openIfAdded(light)
	}

	private fun openIfAdded(light: PackLight) {
		if (list.any { it.id == light.id }) open(light.id)
	}

	/** The same light once more, right after itself. */
	fun duplicate(id: Int) {
		val at = list.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
		val light = list[at].copy()
		edit { it.add(host.pad, light, at + 1) }
		if (list.any { it.id == light.id }) choose(light.id)
	}

	fun copy(id: Int) {
		copied = list.firstOrNull { it.id == id }
	}

	fun paste() {
		val light = copied?.copy() ?: return
		edit { it.add(host.pad, light) }
		if (list.any { it.id == light.id }) choose(light.id)
	}

	fun remove(id: Int) = edit { it.remove(host.pad, id) }

	fun move(from: Int, to: Int) = edit { it.move(host.pad, from, to) }

	/** [loop] is 0 to repeat for as long as the pad is held. */
	fun setLoop(id: Int, loop: Int) = edit { it.change(host.pad, id) { light -> light.with(loop = loop) } }

	private fun edit(merge: Any? = null, change: (PackLights) -> PackLights) = host.edit(merge, change)

	// The open light

	fun open(id: Int) {
		if (list.none { it.id == id }) return
		stop()
		choose(id)
		openId = id
		frame = 0
		show()
	}

	fun close() {
		if (openId == null) return
		stop()
		openId = null
		reading = null
	}

	/** Reads the open light's draft. */
	private fun show() {
		val light = opened
		if (light == null) {
			openId = null
			reading = null
			return
		}
		val document = document(light)
		// The pack's size can change under the open light, by an undo.
		if (reading?.document !== document || readGrid != host.grid) reading = document?.let { LedReading(it, host.grid) }
		readGrid = host.grid
		frame = frame.coerceIn(0, maxOf(0, (document?.frames?.size ?: 1) - 1))
	}

	fun chooseFrame(index: Int) {
		stop()
		frame = index.coerceIn(0, maxOf(0, (reading?.document?.frames?.size ?: 1) - 1))
	}

	fun chooseBrush(color: LedColor?) {
		brush = color
	}

	private inline fun change(merge: Any? = null, alter: (LedDocument) -> LedDocument) {
		val document = reading?.document ?: return
		val id = openId ?: return
		if (host.busy) return
		val changed = alter(document)
		if (changed !== document) edit(merge) { it.change(host.pad, id) { light -> light.with(document = changed) } }
	}

	/** One press or drag over the grid, undone as one. */
	inner class Stroke internal constructor(private val color: LedColor?) {
		private val key = "stroke ${++stroke}"
		fun over(cell: LedCell) = change(key) { it.paint(frame, cell, color, repeats = opened?.loop != 1) }
	}

	/** Starts painting at [cell]; one that has the brush's colour already is turned off instead. Null while a light plays, which stops. */
	fun paint(cell: LedCell): Stroke? {
		if (playingId != null) {
			stop()
			return null
		}
		val now = picture?.get(cell)
		return Stroke(brush.takeIf { it != now }).also { it.over(cell) }
	}

	fun setLength(ms: Int) {
		val at = frame
		change("length $openId ${reading?.document?.frames?.getOrNull(at)?.id}") { it.withLength(at, ms.coerceIn(0, MAX_LENGTH_MS)) }
	}

	/** [chain] is 0-based, or null for none. */
	fun setChain(chain: Int?) = change { it.withChain(frame, chain) }

	fun addFrame() = follow { it.addFrame(frame, host.grid) }

	fun duplicateFrame() = follow { it.duplicateFrame(frame) }

	private inline fun follow(alter: (LedDocument) -> LedDocument) {
		val before = reading
		change(alter = alter)
		if (reading !== before) frame++
	}

	fun removeFrame() = change { it.removeFrame(frame) }

	// Playing

	/** Plays a light of the pad on the grid: the open one from its shown frame, another from the start. */
	fun play(id: Int) {
		stop()
		val light = list.firstOrNull { it.id == id } ?: return
		val document = document(light) ?: return
		if (host.busy) return
		choose(id)
		val isOpen = id == openId
		val reading = if (isOpen) reading!! else LedReading(document, host.grid)
		val from = if (isOpen && frame < reading.pictures.lastIndex) frame else 0
		playingId = id
		played = reading.pictures[from]
		if (isOpen) frame = from
		playJob = scope.launch {
			run(reading, light.loop, from) { index, picture ->
				played = picture
				if (isOpen) frame = index
			}
			played = null
			playingId = null
		}
	}

	/** Follows the clock, leaving out frames that are over before they could be seen. */
	private suspend fun run(reading: LedReading, loop: Int, from: Int, show: (Int, LedPicture) -> Unit) {
		val lengths = reading.document.frames.map { maxOf(0, it.lengthMs ?: 0).toLong() }
		// A pass without time would repeat without end within one moment.
		val passes = if (lengths.sum() == 0L) 1 else if (loop == 0) Int.MAX_VALUE else loop
		var due = clockMs()
		for (pass in 0 until passes) {
			val pictures = if (pass == 0) reading.pictures else reading.again
			for (index in (if (pass == 0) from else 0)..pictures.lastIndex) {
				due += lengths[index]
				val left = due - clockMs()
				if (left <= 0 && index < pictures.lastIndex) continue
				show(index, pictures[index])
				delay(if (index == pictures.lastIndex && lengths[index] == 0L && pass == passes - 1) LAST_MS else maxOf(1, left))
			}
		}
	}

	fun stop() {
		playJob?.cancel()
		playJob = null
		played = null
		playingId = null
	}

	companion object {
		const val MAX_LENGTH_MS = 600_000

		/** The red the palette has under 5. */
		private const val FIRST_COLOR = 5

		/** How long a last frame without a length stays in sight. */
		private const val LAST_MS = 400L
	}
}
