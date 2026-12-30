package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.unipack.PackGrid
import java.io.File

/** Gives the pack another size. Lines outside it stay in their files, so the old size brings them back. */
fun PackDraft.withGrid(grid: PackGrid): PackDraft =
	if (grid == this.grid) this else copy(info = info.withGrid(grid), keySound = keySound.withGrid(grid), autoPlay = autoPlay?.withGrid(grid), fit = null)

/** What a smaller size leaves out: sounds on pads, presses of the auto play, and lights. */
data class OutsideGrid(val sounds: Int, val presses: Int, val lights: Int) {
	val nothing: Boolean get() = sounds + presses + lights == 0
}

/** What the pack plays now and would not with [grid]. [lights] are the pads that have lights. */
fun DraftReading.outside(grid: PackGrid, lights: List<PadPlace>): OutsideGrid = OutsideGrid(
	sounds = draft.keySound.all.count { it.pad !in grid },
	presses = autoPlay?.steps.orEmpty().count { it.pad !in grid },
	lights = lights.count { it in draft.grid && it !in grid },
)

/** Puts [new] in the place of [old]; every line that plays the sound follows its name. */
internal fun PackDraft.withSound(old: PackSound, new: PackSound): PackDraft {
	if (old == new) return this
	val lines = if (old.name == new.name) emptySet() else uses[old].orEmpty().mapTo(HashSet()) { it.id }
	return copy(keySound = keySound.withName(lines, new.name), sounds = sounds.with(old, new))
}

/** Gives [sound] the bytes of [file]; its pads stay. */
fun PackDraft.replaceSound(sound: PackSound, file: File, display: String): PackDraft = withSound(sound, sounds.replaced(sound, file, display))

/** Removes the sounds, and the lines that play them. */
fun PackDraft.withoutSounds(removed: Collection<PackSound>): PackDraft =
	copy(keySound = keySound.remove(removed.flatMapTo(HashSet()) { sound -> uses[sound].orEmpty().map { it.id } }), sounds = sounds.minus(removed))

/** The sounds that are in the pack after a save, by their place in it. */
internal fun PackDraft.storedSounds(): Map<String, PackSound> = sounds.all.filter { !it.added || it in uses }.associateBy { it.path }

/** The sounds the pack has that no pad plays. */
val PackDraft.unusedSounds: List<PackSound> get() = sounds.all.filter { !it.added && it !in uses }
