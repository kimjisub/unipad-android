package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.manager.PackFileNames
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.SoundFileIndex
import com.kimjisub.launchpad.unipack.TOKEN_SPLIT
import com.kimjisub.launchpad.unipack.struct.Sound
import java.io.File
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Everything the editor may change, as one value. Nothing of it reaches the pack folder until it is
 * saved; [newSounds] maps the names of added sounds to the copies kept outside the pack meanwhile.
 */
data class PackDraft(
	val info: InfoDocument,
	val keySound: KeySoundDocument,
	val autoPlay: AutoPlayDocument?,
	val newSounds: Map<String, File> = emptyMap(),
	val fit: AutoPlayFit? = null,
	val lights: PackLights = PackLights(),
)

/** A pack's sound files by the names keySound can use, read once when the pack is opened. */
class PackSounds internal constructor(private val index: SoundFileIndex, folders: List<File>) {
	/** Every sound in the pack by its name under `sounds`, sorted. */
	val files: List<Pair<String, File>> = index.names().filter { (name, file) -> index.find(name) == file }

	// Added sounds go to the folder's top level, where both what a file is called and what it is stored as are taken.
	private val taken = (files.map { it.first } + folders.flatMap { it.list().orEmpty().toList() }).mapTo(HashSet(), PackFileNames::folded)

	/** The file keySound's [name] plays with [draft]. */
	fun find(name: String, draft: PackDraft): File? = index.find(name) ?: draft.newSounds[name]

	/**
	 * A name for a sound added from [display]: one token for keySound's format, allowed on every
	 * storage, and used by no other sound of the pack or in [used].
	 */
	fun newName(display: String, used: Set<String>): String {
		val clean = Normalizer.normalize(display.substringAfterLast('/').substringAfterLast('\\'), Normalizer.Form.NFC)
			.replace(TOKEN_SPLIT, "_")
			.map { c -> if (c.isWhitespace() || c.isISOControl() || c in "\\/:*?\"<>|") '_' else c }
			.filter { c -> c.category != CharCategory.FORMAT && c.category != CharCategory.UNASSIGNED }
			.joinToString("")
			.trimStart('.')
		val dot = clean.lastIndexOf('.').takeIf { it > 0 && clean.length - it <= MAX_EXTENSION }
		val extension = dot?.let(clean::substring).orEmpty()
		val base = (dot?.let { clean.substring(0, it) } ?: clean).shortened().ifEmpty { "sound" }
		val occupied = used.mapTo(HashSet(), PackFileNames::folded)
		return generateSequence(1) { it + 1 }
			.map { if (it == 1) base + extension else "${base}_$it$extension" }
			.first { name -> PackFileNames.folded(name).let { it !in taken && it !in occupied } }
	}

	/** Cut between characters to what file systems allow (255 bytes), leaving room for a number and extension. */
	private fun String.shortened(): String {
		var bytes = 0
		var end = 0
		while (end < length) {
			val next = end + Character.charCount(codePointAt(end))
			bytes += substring(end, next).toByteArray().size
			if (bytes > MAX_NAME_BYTES) break
			end = next
		}
		return substring(0, end)
	}

	companion object {
		private const val MAX_EXTENSION = 10
		private const val MAX_NAME_BYTES = 180

		/** Whether keySound can name the file: its fields are separated by spaces. */
		fun nameable(name: String): Boolean = !TOKEN_SPLIT.containsMatchIn(name) && name == name.trim('\uFEFF')
	}
}

/** A sound of a pad as it will play: [turn] counts only the sounds whose file exists, as presses do. */
class DraftSound(val mapped: MappedSound, val file: File?, val turn: Int)

/** What a draft means: the sounds of each pad and the auto play they make. Made again for each draft. */
class DraftReading(private val draft: PackDraft, private val sounds: PackSounds, val grid: PackGrid) {
	// Read from the screen and from the playback's thread.
	private val pads = ConcurrentHashMap<PadPlace, List<DraftSound>>()

	fun soundsOf(pad: PadPlace): List<DraftSound> = pads.getOrPut(pad) {
		var turn = 0
		draft.keySound.soundsOf(pad).map { mapped ->
			val file = sounds.find(mapped.name, draft)
			DraftSound(mapped, file, if (file == null) -1 else turn++)
		}
	}

	/** The sound the pad's [turn]th press plays. */
	fun soundAt(pad: PadPlace, turn: Int): DraftSound? {
		val playable = soundsOf(pad).filter { it.file != null }
		return if (playable.isEmpty()) null else playable[turn % playable.size]
	}

	val autoPlay: AutoPlayReading? by lazy {
		draft.autoPlay?.read { pad, turn -> soundAt(pad, turn)?.mapped?.wormhole ?: Sound.NO_WORMHOLE }
	}
}
