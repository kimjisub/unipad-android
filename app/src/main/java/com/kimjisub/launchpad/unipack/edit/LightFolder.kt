package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.manager.PackFileNames
import com.kimjisub.launchpad.unipack.LedFileName
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.inKeyLedOrder
import java.io.File
import java.text.Normalizer

/**
 * The pack's keyLED folder as it was opened: which file holds which light. Only names are read. Files
 * for pads the pack lacks are listed too, and other files are left alone.
 */
internal class LightFolder private constructor(
	private val root: File,
	private val folder: File?,
	val original: PackLights,
	private val files: Map<Int, Stored>,
) {
	/** Where a light is: [name] is its original name, which [file] is stored under unless storage could not hold it. */
	class Stored(val pad: PadPlace, val loop: Int, val name: String, val file: File, val stamp: FileStamp)

	/** The files a draft changes, and how to see that they were changed. */
	inner class Plan internal constructor(private val lights: PackLights, private val names: Map<PadPlace, List<Target>>) {
		private val target = folder ?: File(root, FOLDER)

		internal fun changes(): List<PackFilesTransaction.Change> {
			val written = names.values.flatten().filter { it.bytes != null }
				.map { PackFilesTransaction.Change.of("${target.name}/${it.stored}", it.bytes!!) }
			val kept = names.values.flatten().mapTo(HashSet()) { it.stored }
			val removed = files.values.filter { it.pad in names && it.file.name !in kept }
				.map { PackFilesTransaction.Change.delete("${target.name}/${it.file.name}") }
			return removed + written
		}

		/** Reads the changed pads' files again and compares them with the draft. */
		fun verify() {
			val found = list(target).groupBy { it.pad }
			for ((pad, wanted) in names) {
				val saved = found[pad].orEmpty()
				check(saved.map { it.name to it.loop } == wanted.map { it.name to it.light.loop }) { "The saved lights of $pad differ" }
				for ((file, light) in saved.zip(wanted)) {
					check(light.bytes == null || light.bytes.contentEquals(file.file.readBytes())) { "The saved light ${light.name} differs" }
				}
			}
		}

		/** The folder once the changes are made, keeping the draft's own lights so that its history goes on. */
		fun saved(): LightFolder {
			val now = files.filterValues { it.pad !in names } + names.flatMap { (pad, targets) ->
				targets.map { File(target, it.stored).let { file -> it.light.id to Stored(pad, it.light.loop, it.name, file, FileStamp.of(file)) } }
			}
			return LightFolder(root, target, lights, now)
		}
	}

	/** [bytes] is null for a file that stays as it is. */
	internal class Target(val light: PackLight, val name: String, val stored: String, val bytes: ByteArray?)

	private fun listing(pad: PadPlace, lights: PackLights) = lights.of(pad).map { it.id to it.loop }

	private fun changedPads(lights: PackLights): List<PadPlace> = (lights.byPad.keys + original.byPad.keys).filter { pad ->
		lights.of(pad) !== original.of(pad) &&
			(listing(pad, lights) != listing(pad, original) || !lights.of(pad).zip(original.of(pad)).all { (a, b) -> a.sameContent(b) })
	}

	fun changed(lights: PackLights): Boolean = lights !== original && changedPads(lights).isNotEmpty()

	/** What saving [lights] does; null when they are as the pack has them. Reads the files involved. */
	fun plan(lights: PackLights): Plan? {
		val pads = changedPads(lights).ifEmpty { return null }.toSet()
		val present = if (folder == null) emptyList() else list(folder)
		val before = files.values.filter { it.pad in pads }
		fun changedOutside(): Nothing = throw PackSaveException(PackSaveException.Reason.CHANGED_OUTSIDE)
		if (folder == null && PackFileNames.children(root).any { it.file.isDirectory && it.name.lowercase() == FOLDER.lowercase() }) changedOutside()
		if (present.filter { it.pad in pads }.associate { it.file to it.stamp } != before.associate { it.file to it.stamp }) changedOutside()

		val mapping = folder?.let(PackFileNames::names).orEmpty()
		val taken = (folder?.list().orEmpty().toList() + mapping.keys + mapping.values + PackFileNames.MANIFEST).mapTo(HashSet(), PackFileNames::folded)
		val names = pads.associateWith { pad ->
			val had = files.filterValues { it.pad == pad }
			val order = original.of(pad).mapNotNull { files[it.id] }
			val wanted = lights.of(pad)
			// A name may be used again for another light, but only just as it is spelled and stored.
			val reusable = order.filter { it.name == it.file.name }.mapTo(HashSet()) { it.name }
			val kept = wanted.map { light -> had[light.id]?.takeIf { it.loop == light.loop } }
			val chosen = LightNames(pad, reusable, taken).choose(wanted.map { it.loop }, kept.map { it?.name }, order.map { it.name to it.loop })
			wanted.mapIndexed { i, light ->
				val old = kept[i]?.takeIf { it.name == chosen[i] }
				val same = old != null && original.find(light.id)?.sameContent(light) == true
				Target(light, chosen[i], old?.file?.name ?: chosen[i], if (same) null else light.bytes())
			}
		}
		// The files that go or change are still needed by an undo.
		val unchanged = names.values.flatten().filter { it.bytes == null }.mapTo(HashSet()) { it.stored }
		for (pad in pads) for (light in original.of(pad)) {
			val stored = files[light.id] ?: continue
			if (stored.file.name !in unchanged && light.source?.file == stored.file) light.source.keep()
		}
		return Plan(lights, names)
	}

	companion object {
		private const val FOLDER = "keyLED"

		/** Files a light can be read from, in the order of [inKeyLedOrder]. */
		private fun list(folder: File): List<Stored> = inKeyLedOrder(PackFileNames.children(folder)).mapNotNull { (name, file) ->
			val read = LedFileName.read(name, EVERY_PLACE) as? LedFileName.Light ?: return@mapNotNull null
			if (read.problem != null || !file.isFile) return@mapNotNull null
			Stored(PadPlace(read.chain, read.x, read.y), read.loop, name, file, FileStamp.of(file))
		}

		// Which pads there are is the info file's matter, and it can change while these files stay.
		private val EVERY_PLACE = PackGrid(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)

		fun open(root: File, folder: File?): LightFolder {
			val files = LinkedHashMap<Int, Stored>()
			val byPad = LinkedHashMap<PadPlace, MutableList<PackLight>>()
			for (stored in folder?.let(::list).orEmpty()) {
				val light = PackLight.stored(LightSource(stored.file, stored.stamp), stored.loop)
				files[light.id] = stored
				byPad.getOrPut(stored.pad, ::ArrayList).add(light)
			}
			return LightFolder(root, folder, PackLights(byPad), files)
		}
	}
}

/**
 * Names for a pad's lights. The readers play files by the order of their names, and the repeats come
 * before anything free in a name, so an order the repeats do not have by themselves needs help: zeros in
 * front of the pad's numbers mean nothing to a reader and sort first.
 *
 * [reusable] names belong to this pad already; no other one may look like something in [taken].
 */
internal class LightNames(private val pad: PadPlace, private val reusable: Set<String>, private val taken: Set<String>) {
	/**
	 * A name for each of [loops] in turn. [kept] are the names the lights have now, null for one without,
	 * and [before] is what the pad's files are called, in order. As few change as possible.
	 */
	fun choose(loops: List<Int>, kept: List<String?>, before: List<Pair<String, Int>>): List<String> =
		filled(loops, kept, before.map { it.first })
			?: before.map { it.first }.takeIf { before.map { (_, loop) -> loop } == loops && rising(it) && it.all(reusable::contains) }
			?: generateSequence(0) { it + 1 }.map { fresh(loops, "u".repeat(it)) }.first { names -> names.all(::free) }

	private fun key(name: String) = Normalizer.normalize(name, Normalizer.Form.NFC).lowercase()

	private fun rising(names: List<String>) = names.zipWithNext().all { (a, b) -> key(a) < key(b) }

	private fun free(name: String) = name in reusable || PackFileNames.folded(name) !in taken

	/** The lights with a name keep it, and the others get one in between; null where that does not work. */
	private fun filled(loops: List<Int>, kept: List<String?>, before: List<String>): List<String>? {
		val places = kept.filterNotNull().map(before::indexOf)
		if (places.zipWithNext().any { (a, b) -> a >= b }) return null
		val names = kept.toMutableList()
		for (i in names.indices) {
			if (names[i] != null) continue
			val low = names.getOrNull(i - 1)
			val high = names.drop(i).firstOrNull { it != null }
			names[i] = candidates(loops[i], low).firstOrNull { name ->
				name !in before && free(name) && (low == null || key(low) < key(name)) && (high == null || key(name) < key(high))
			} ?: return null
		}
		return names.map { it!! }
	}

	private fun candidates(loop: Int, low: String?): Sequence<String> = sequence {
		val plain = "${pad.chain + 1} ${pad.x + 1} ${pad.y + 1} $loop"
		yield(plain)
		for (c in SIGNS) yield("$plain $c")
		if (low != null && low.startsWith("$plain ") && low.length < MAX_LENGTH) {
			for (c in SIGNS) yield(low.dropLast(1) + c)
			for (c in SIGNS) yield(low + c)
		}
	}

	private fun fresh(loops: List<Int>, mark: String): List<String> {
		// Lights whose repeats already rise share their zeros, and equal repeats are told apart by letters.
		val falls = loops.zipWithNext().map { (a, b) -> a.toString() > b.toString() }
		var zeros = falls.count { it }
		check(zeros < MAX_ZEROS * MAX_ZEROS * MAX_ZEROS) { "Too many lights on one pad" }
		var start = 0
		return loops.mapIndexed { i, loop ->
			if (i > 0) {
				if (falls[i - 1]) zeros--
				if (loops[i - 1] != loop) start = i
			}
			val run = loops.drop(start).takeWhile { it == loop }.size
			val letters = if (run == 1 && mark.isEmpty()) "" else " " + mark + letters(i - start, run)
			val (a, b, c) = listOf(zeros / (MAX_ZEROS * MAX_ZEROS), zeros / MAX_ZEROS % MAX_ZEROS, zeros % MAX_ZEROS).map("0"::repeat)
			"$a${pad.chain + 1} $b${pad.x + 1} $c${pad.y + 1} $loop$letters"
		}
	}

	/** The [index]th of [count] words of the same length, in order. */
	private fun letters(index: Int, count: Int): String {
		var length = 1
		var words = LETTERS.count()
		while (words < count) {
			words *= LETTERS.count()
			length++
		}
		var rest = index
		return CharArray(length) { 'a' }.also { word ->
			for (i in length - 1 downTo 0) {
				word[i] = 'a' + rest % LETTERS.count()
				rest /= LETTERS.count()
			}
		}.concatToString()
	}

	private companion object {
		val LETTERS = 'a'..'z'

		/** Letters first; numbers sort before them, so one fits in front of a file that has the first letter. */
		val SIGNS = LETTERS + ('0'..'9')
		const val MAX_ZEROS = 10
		const val MAX_LENGTH = 60
	}
}
