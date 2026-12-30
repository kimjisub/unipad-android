package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.manager.PackFileNames
import com.kimjisub.launchpad.unipack.SoundFileIndex
import com.kimjisub.launchpad.unipack.TOKEN_SPLIT
import java.io.File
import java.text.Normalizer

/**
 * The bytes of one sound, whatever it is called. [file] is where they are now: in the pack as it was
 * opened, or in a copy outside it. A save that takes the pack's file away first moves this to a copy, so
 * an undo past the save still has the sound.
 */
class SoundContent(file: File) {
	@Volatile
	var file: File = file
		internal set
}

/**
 * One sound of the draft: [name] is its path under `sounds`, as keySound writes it, and [path] its file's
 * place in the pack folder. An [added] one is not in the pack yet, and gets there only if a pad uses it.
 */
data class PackSound(val name: String, val path: String, val content: SoundContent, val added: Boolean = false) {
	val file: File get() = content.file

	/** What the file is called, without its folder. */
	val fileName: String get() = name.substringAfterLast('/')
}

/** The sounds a draft has, by the names keySound can use. */
class PackSounds internal constructor(
	val all: List<PackSound>,
	/** The pack's folder for sounds, which new ones go into. */
	private val folder: String,
	/** Places in the pack that something other than a sound of [all] has, folded. */
	private val taken: Set<String>,
) {
	private val byPath = all.associateBy { it.path }
	private val index by lazy { SoundFileIndex.of(all.map { it.name to File(it.path) }) }

	/** The sounds keySound's names lead to, sorted by name. */
	val files: List<PackSound> by lazy { index.names().filter { (name, file) -> index.find(name) == file }.map { (_, file) -> byPath.getValue(file.path) } }

	/** The sound keySound's [name] plays. */
	fun find(name: String): PackSound? = index.find(name)?.let { byPath[it.path] }

	fun plus(names: Map<String, File>): PackSounds =
		if (names.isEmpty()) this else PackSounds(all + names.map { (name, file) -> PackSound(name, "$folder/$name", SoundContent(file), added = true) }, folder, taken)

	internal fun minus(sounds: Collection<PackSound>): PackSounds = PackSounds(all - sounds.toSet(), folder, taken)

	internal fun with(old: PackSound, new: PackSound): PackSounds = PackSounds(all.map { if (it == old) new else it }, folder, taken)

	/**
	 * A name for a sound added from [display]: one token for keySound's format, allowed on every
	 * storage, and used by no other sound of the pack or in [used].
	 */
	fun newName(display: String, used: Set<String> = emptySet()): String {
		val (base, extension) = split(clean(display.substringAfterLast('/').substringAfterLast('\\')))
		val occupied = used.mapTo(HashSet(), PackFileNames::folded)
		return candidates(base, extension).first { free(it, "$folder/$it", null) && PackFileNames.folded(it) !in occupied }
	}

	/** What [renamed] offers for changing: the file's name without its extension. */
	fun baseName(sound: PackSound): String = split(sound.fileName).first

	/**
	 * [sound] called [base] with the extension it has, or null when that is no name or another sound's. It
	 * stays in its folder, unless keySound could not name that one.
	 */
	fun renamed(sound: PackSound, base: String): PackSound? {
		val clean = clean(base.replace(Regex("[/\\\\]"), "_")).shortened()
		if (clean.isEmpty()) return null
		val file = clean + clean(split(sound.fileName).second, start = false)
		return placed(sound, file).takeIf { free(it.name, it.path, sound) }
	}

	/** [sound] with the bytes of [file], called [display] where it came from. Another kind of file changes the extension. */
	fun replaced(sound: PackSound, file: File, display: String): PackSound {
		val content = SoundContent(file)
		val (base, old) = split(sound.fileName)
		val new = split(clean(display.substringAfterLast('/'))).second
		if (new.isEmpty() || new.equals(old, ignoreCase = true)) return sound.copy(content = content)
		return candidates(clean(base), new).map { placed(sound, it) }.first { free(it.name, it.path, sound) }.copy(content = content)
	}

	/** [sound] as keySound can name it: itself, or with what its name cannot have replaced. */
	fun named(sound: PackSound): PackSound {
		if (nameable(sound.name)) return sound
		val (base, extension) = split(clean(sound.fileName))
		return candidates(base, extension).map { placed(sound, it) }.first { free(it.name, it.path, sound) }
	}

	private fun placed(sound: PackSound, file: String): PackSound {
		val parent = sound.name.substringBeforeLast('/', "")
		return if (parent.isEmpty() || !nameable(parent)) sound.copy(name = file, path = "$folder/$file")
		else sound.copy(name = "$parent/$file", path = "${sound.path.substringBeforeLast('/')}/$file")
	}

	private fun free(name: String, path: String, except: PackSound?): Boolean {
		val foldedName = PackFileNames.folded(name)
		val foldedPath = PackFileNames.folded(path)
		return foldedPath !in taken && all.none { it != except && (PackFileNames.folded(it.name) == foldedName || PackFileNames.folded(it.path) == foldedPath) }
	}

	private fun candidates(base: String, extension: String): Sequence<String> = base.shortened().ifEmpty { "sound" }.let { short ->
		generateSequence(1) { it + 1 }.map { if (it == 1) short + extension else "${short}_$it$extension" }
	}

	private fun split(name: String): Pair<String, String> {
		val dot = name.lastIndexOf('.').takeIf { it > 0 && name.length - it <= MAX_EXTENSION } ?: name.length
		return name.substring(0, dot) to name.substring(dot)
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

		/** [text] with what a file name in keySound cannot have replaced or left out. */
		private fun clean(text: String, start: Boolean = true): String = Normalizer.normalize(text, Normalizer.Form.NFC)
			.replace(TOKEN_SPLIT, "_")
			.map { c -> if (c.isWhitespace() || c.isISOControl() || c in "\\/:*?\"<>|") '_' else c }
			.filter { c -> c.category != CharCategory.FORMAT && c.category != CharCategory.UNASSIGNED }
			.joinToString("")
			.let { if (start) it.trimStart('.') else it }

		/** The sounds in [folders] of the pack in [root]. [known] has the contents of files that a draft already holds, by path. */
		internal fun read(root: File, folders: List<File>, known: Map<String, SoundContent> = emptyMap()): PackSounds {
			fun File.place() = relativeTo(root).path
			val sounds = folders.sortedBy { PackFileNames.originalName(it) }.flatMap { folder ->
				PackFileNames.files(folder).filter { it.file.isFile }.map { (name, file) ->
					PackSound(name, file.place(), known[file.place()] ?: SoundContent(file))
				}
			}
			// Folders have names too, and so do the entries of a folder's own list of original names.
			val parents = folders + sounds.mapNotNull { File(root, it.path).parentFile }
			val taken = parents.distinct().flatMap { parent ->
				parent.listFiles().orEmpty().filter { it.isDirectory }.map { it.place() } +
					(PackFileNames.names(parent).flatMap { listOf(it.key, it.value) } + PackFileNames.MANIFEST).map { "${parent.place()}/$it" }
			}
			return PackSounds(sounds, folders.firstOrNull()?.name ?: "sounds", taken.mapTo(HashSet(), PackFileNames::folded))
		}
	}
}
