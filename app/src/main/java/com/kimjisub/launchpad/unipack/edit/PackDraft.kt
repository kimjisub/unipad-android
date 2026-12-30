package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.struct.Sound
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Everything the editor may change, as one value. Nothing of it reaches the pack folder until it is
 * saved; added sounds are kept outside the pack meanwhile.
 */
data class PackDraft(
	val info: InfoDocument,
	val keySound: KeySoundDocument,
	val autoPlay: AutoPlayDocument?,
	val sounds: PackSounds,
	val fit: AutoPlayFit? = null,
	val lights: PackLights = PackLights(),
) {
	/** The pack's size, which every part of the draft is read by; [withGrid] changes it in all of them. Lights keep every pad's files. */
	val grid: PackGrid get() = info.grid

	/** The lines that play each sound, those of pads outside the grid included. */
	val uses: Map<PackSound, List<MappedSound>> by lazy {
		val found = HashMap<String, PackSound?>()
		val uses = LinkedHashMap<PackSound, MutableList<MappedSound>>()
		for (line in keySound.lines) found.getOrPut(line.name) { sounds.find(line.name) }?.let { uses.getOrPut(it, ::ArrayList).add(line) }
		uses
	}
}

/** A sound of a pad as it will play: [turn] counts only the sounds whose file exists, as presses do. */
class DraftSound(val mapped: MappedSound, val sound: PackSound?, val turn: Int) {
	val file: File? get() = sound?.file
}

/** What a draft means: the sounds of each pad and the auto play they make. Made again for each draft. */
class DraftReading(internal val draft: PackDraft) {
	// Read from the screen and from the playback's thread.
	private val pads = ConcurrentHashMap<PadPlace, List<DraftSound>>()

	fun soundsOf(pad: PadPlace): List<DraftSound> = pads.getOrPut(pad) {
		var turn = 0
		draft.keySound.soundsOf(pad).map { mapped ->
			val sound = draft.sounds.find(mapped.name)
			DraftSound(mapped, sound, if (sound == null) -1 else turn++)
		}
	}

	/** The sound the pad's [turn]th press plays. */
	fun soundAt(pad: PadPlace, turn: Int): DraftSound? {
		val playable = soundsOf(pad).filter { it.file != null }
		return if (playable.isEmpty()) null else playable[turn % playable.size]
	}

	val autoPlay: AutoPlayReading? by lazy {
		draft.autoPlay?.read(::wormholeOf)
	}

	/** The chain the pad's [turn]th press moves to, or [Sound.NO_WORMHOLE]. */
	fun wormholeOf(pad: PadPlace, turn: Int): Int = soundAt(pad, turn)?.mapped?.wormhole ?: Sound.NO_WORMHOLE
}
