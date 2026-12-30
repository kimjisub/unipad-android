@file:Suppress("EmptyMethod") // private set on mutableStateOf generates empty setter bytecode

package com.kimjisub.launchpad.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.edit.AutoPlayDocument
import com.kimjisub.launchpad.unipack.edit.OutsideGrid
import com.kimjisub.launchpad.unipack.edit.PackDraft
import com.kimjisub.launchpad.unipack.edit.PackSound
import com.kimjisub.launchpad.unipack.edit.PadPlace
import com.kimjisub.launchpad.unipack.edit.changeSteps
import com.kimjisub.launchpad.unipack.edit.contains
import com.kimjisub.launchpad.unipack.edit.outside
import com.kimjisub.launchpad.unipack.edit.replaceSound
import com.kimjisub.launchpad.unipack.edit.unusedSounds
import com.kimjisub.launchpad.unipack.edit.withChain
import com.kimjisub.launchpad.unipack.edit.withChainMove
import com.kimjisub.launchpad.unipack.edit.withGrid
import com.kimjisub.launchpad.unipack.edit.withHold
import com.kimjisub.launchpad.unipack.edit.withNextFirst
import com.kimjisub.launchpad.unipack.edit.withPad
import com.kimjisub.launchpad.unipack.edit.withSound
import com.kimjisub.launchpad.unipack.edit.withStep
import com.kimjisub.launchpad.unipack.edit.withoutChain
import com.kimjisub.launchpad.unipack.edit.withoutSounds
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.SoundSource

/** What the next pad, or chain button for [CopyChain], will be used for. */
sealed interface Placing {
	data class CopyPad(val from: PadPlace) : Placing
	data class MovePad(val from: PadPlace) : Placing
	data class CopyChain(val from: Int) : Placing
	data object StepBefore : Placing
	data object StepAfter : Placing
	data object StepPad : Placing
}

/** A change that waits for the person's yes, with the numbers to decide by. */
sealed interface EditConfirm {
	data class Shrink(val grid: PackGrid, val outside: OutsideGrid) : EditConfirm
	data class RemoveSound(val sound: PackSound, val pads: Int) : EditConfirm
	data class RemoveUnused(val count: Int) : EditConfirm
	data object ClearAutoPlay : EditConfirm

	/** [count] steps nobody meant to change would play another of their pad's sounds. */
	class OtherSounds(val count: Int, internal val write: () -> Unit) : EditConfirm
}

/** The pack editor's changes of the pack's size, its sound files, whole pads and single auto play steps. */
class PackStructureEdits internal constructor(private val vm: PackEditViewModel) {
	var placing by mutableStateOf<Placing?>(null)
		private set
	var confirm by mutableStateOf<EditConfirm?>(null)
		private set

	private var chosenPath by mutableStateOf<String?>(null)
	private var replacing: PackSound? = null

	/** The sound of the pack's list that its buttons are for. */
	val packSound: PackSound? get() = vm.packSounds.firstOrNull { it.path == chosenPath }

	/** Starts waiting for a pad, or stops when it already waits for the same. */
	fun toggle(next: Placing) {
		if (vm.busy) return
		vm.stopPlaying()
		placing = if (placing == next) null else next
	}

	/** Returns whether something was waiting. */
	fun stopPlacing(): Boolean = (placing != null).also { placing = null }

	fun dismiss() {
		confirm = null
	}

	fun confirmed() {
		val asked = confirm ?: return
		confirm = null
		when (asked) {
			is EditConfirm.Shrink -> apply("grid") { it.withGrid(asked.grid) }
			is EditConfirm.RemoveSound -> apply { it.withoutSounds(listOf(asked.sound)) }
			is EditConfirm.RemoveUnused -> apply { it.withoutSounds(it.unusedSounds) }
			EditConfirm.ClearAutoPlay -> apply { it.copy(autoPlay = null, fit = null) }
			is EditConfirm.OtherSounds -> asked.write()
		}
	}

	private fun apply(merge: Any? = null, change: (PackDraft) -> PackDraft) = vm.edit(merge, change)

	/** A pad was pressed: true when that was what [placing] waited for. */
	internal fun padPressed(pad: PadPlace): Boolean {
		when (val now = placing) {
			null, is Placing.CopyChain -> return false
			is Placing.CopyPad, is Placing.MovePad -> {
				placing = null
				val move = now is Placing.MovePad
				val from = if (now is Placing.CopyPad) now.from else (now as Placing.MovePad).from
				if (from != pad) apply { it.copy(keySound = it.keySound.copyPad(from, pad, move)) }
			}
			Placing.StepBefore, Placing.StepAfter -> addStep(pad, after = now == Placing.StepAfter)
			Placing.StepPad -> {
				placing = null
				vm.stepId?.let { id -> changeSteps(id) { it.withPad(id, pad) to mapOf(id to pad.chain) } }
			}
		}
		return true
	}

	/** A chain button was pressed; it is shown afterwards either way. */
	internal fun chainPressed(chain: Int) {
		val now = placing as? Placing.CopyChain ?: return
		placing = null
		if (now.from != chain) apply { it.copy(keySound = it.keySound.copyChain(now.from, chain)) }
	}

	// The pack

	/** Asks first when something would be left out. */
	fun setGrid(grid: PackGrid) {
		val reading = vm.reading ?: return
		if (vm.busy || grid.chains !in 1..PackGrid.MAX_CHAINS || grid.rows !in 1..PackGrid.MAX_SIDE || grid.columns !in 1..PackGrid.MAX_SIDE) return
		val outside = reading.outside(grid, vm.lightPads)
		if (outside.nothing) apply("grid") { it.withGrid(grid) } else confirm = EditConfirm.Shrink(grid, outside)
	}

	fun setSquare(square: Boolean) = apply { it.copy(info = it.info.withSquareButton(square)) }

	// Sounds

	fun clearPad() = apply { it.copy(keySound = it.keySound.clear(vm.pad)) }

	fun choosePackSound(sound: PackSound?) {
		chosenPath = sound?.path
	}

	/** Gives the chosen sound of the pad to [sound] of the pack: repeat and chain stay. */
	fun usePackSound(sound: PackSound) {
		val id = vm.soundId ?: return
		apply { draft ->
			val named = draft.sounds.named(sound)
			draft.withSound(sound, named).let { it.copy(keySound = it.keySound.withName(setOf(id), named.name)) }.also { chosenPath = named.path }
		}
	}

	/** Whether [base] can be the name of [sound], without its extension. */
	fun nameFree(sound: PackSound, base: String): Boolean = vm.draft?.sounds?.renamed(sound, base) != null

	fun renameSound(sound: PackSound, base: String) = apply { draft ->
		val renamed = draft.sounds.renamed(sound, base) ?: return@apply draft
		chosenPath = renamed.path
		draft.withSound(sound, renamed)
	}

	fun askToRemoveSound(sound: PackSound) {
		if (!vm.busy) confirm = EditConfirm.RemoveSound(sound, padsOf(sound))
	}

	/** How many pads play [sound], those outside the grid included. */
	fun padsOf(sound: PackSound): Int = vm.draft?.uses?.get(sound).orEmpty().distinctBy { it.pad }.size

	val unusedSounds: Int get() = vm.draft?.unusedSounds?.size ?: 0

	fun askToRemoveUnused() {
		if (!vm.busy && unusedSounds > 0) confirm = EditConfirm.RemoveUnused(unusedSounds)
	}

	/** The system picker is opened for another file in the place of [sound]. */
	fun replacementPickerOpened() {
		replacing = packSound
	}

	fun replaceSound(source: SoundSource?) {
		val sound = replacing ?: return
		replacing = null
		if (source == null) return
		vm.stage(listOf(source)) { staged ->
			val (display, file) = staged.single()
			// Renamed or removed while its file was being read.
			if (vm.draft?.sounds?.all?.contains(sound) == true) apply { draft ->
				draft.replaceSound(sound, file, display).also { next -> chosenPath = next.sounds.all.first { it.file == file }.path }
			}
		}
	}

	// Auto play

	private fun addStep(pad: PadPlace, after: Boolean) {
		var added = 0
		changeSteps(select = { added }) { document ->
			val (next, id) = document.withStep(vm.stepId.takeIf { vm.steps.isNotEmpty() }, after, pad)
			added = id
			next to mapOf(id to pad.chain)
		}
		// One after another in the order they are pressed, also from before a step.
		if (confirm == null) placing = Placing.StepAfter
	}

	private fun changeSteps(select: Int, change: (AutoPlayDocument) -> Pair<AutoPlayDocument, Map<Int, Int>>) = changeSteps({ select }, change)

	/** Changes steps and leaves the others as they are, or asks where the format cannot. */
	private fun changeSteps(select: () -> Int?, change: (AutoPlayDocument) -> Pair<AutoPlayDocument, Map<Int, Int>>) {
		if (vm.busy) return
		val changed = vm.reading?.changeSteps(change) ?: return
		val write = {
			apply { changed.draft.copy(fit = null) }
			select()?.let { vm.stepId = it }
			Unit
		}
		if (changed.otherSounds == 0) write() else confirm = EditConfirm.OtherSounds(changed.otherSounds, write)
	}

	internal fun setGap(id: Int, ms: Long) {
		apply("gap $id") { draft -> vm.reading?.changeSteps { it.withGaps(mapOf(id to ms)) to emptyMap() }?.draft ?: draft }
	}

	fun setLead(ms: Long) = apply { it.copy(autoPlay = it.autoPlay?.withGaps(emptyMap(), lead = ms), fit = null) }

	internal fun removeStep(id: Int) = changeSteps({ null }) { it.removeStep(id) to emptyMap() }

	/** Null lets the pad go at once. */
	fun setHold(id: Int, ms: Long?) = apply { it.copy(autoPlay = it.autoPlay?.withHold(id, ms), fit = null) }

	fun moveStep(id: Int, later: Boolean) {
		val steps = vm.steps
		val at = steps.indexOfFirst { it.id == id }
		val first = steps.getOrNull(if (later) at else at - 1) ?: return
		if (at >= 0 && (at + 1 < steps.size || !later)) changeSteps(id) { it.withNextFirst(first.id) to emptyMap() }
	}

	fun addChainMove(before: Int, chain: Int) = apply { it.copy(autoPlay = it.autoPlay?.withChainMove(before, chain), fit = null) }

	fun setChainMove(id: Int, chain: Int) = apply { it.copy(autoPlay = it.autoPlay?.withChain(id, chain), fit = null) }

	fun removeChainMove(id: Int) = apply { it.copy(autoPlay = it.autoPlay?.withoutChain(id), fit = null) }

	fun askToClear() {
		if (!vm.busy && vm.draft?.autoPlay != null) confirm = EditConfirm.ClearAutoPlay
	}
}
