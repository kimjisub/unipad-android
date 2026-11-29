package com.kimjisub.launchpad.manager

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.text.Normalizer

/** Original child names travel with their directory, including when a pack is unwrapped or moved. */
internal object PackFileNames {
	const val MANIFEST = ".unipad-filenames.json"
	const val ALIAS_PREFIX = ".unipad-entry-"
	private val ALIAS_EXTENSION = Regex("[A-Za-z0-9]{1,16}")
	data class Entry(val name: String, val file: File)

	/** Where each sibling is stored, in the order given, and the mapping their folder needs, if any. */
	class Allocation(val stored: List<String>, val manifest: Map<String, String>?)

	fun folded(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFC).uppercase().lowercase()

	fun validName(name: String): Boolean = name.isNotEmpty() && name != "." && name != ".." &&
		name.none { it == '/' || it == '\\' || it == '\u0000' }

	/** The original name of each child [dir] maps by its stored name; empty without a valid mapping. */
	fun names(dir: File): Map<String, String> {
		val manifest = File(dir, MANIFEST)
		return try {
			if (!manifest.isFile || manifest.canonicalFile.parentFile != dir.canonicalFile) return emptyMap()
			val document = Json.parseToJsonElement(manifest.readText()).jsonObject
			if (document["format"]?.jsonPrimitive?.content != "unipad-filenames-1") return emptyMap()
			val names = document.getValue("names").jsonObject.mapValues { it.value.jsonPrimitive.content }
			// The sidecar describes direct children only. It can never redirect a reader outside
			// this directory, even when a downloaded archive contains a forged or broken sidecar.
			if (names.any { !validName(it.key) || !validName(it.value) || folded(it.key) == folded(MANIFEST) } ||
				names.keys.map(::folded).toSet().size != names.size ||
				names.values.toSet().size != names.size) emptyMap() else names
		} catch (_: Exception) { emptyMap() }
	}

	fun encode(names: Map<String, String>): String = JsonObject(mapOf(
		"format" to JsonPrimitive("unipad-filenames-1"),
		"names" to JsonObject(names.mapValues { JsonPrimitive(it.value) }),
	)).toString()

	fun write(dir: File, names: Map<String, String>) {
		File(dir, MANIFEST).writeText(encode(names))
	}

	/**
	 * Stores siblings under their original [names] unless shared storage would merge two of them; then
	 * every later spelling gets a portable alias and the folder a mapping back to the originals. Without
	 * a collision every name is kept and no mapping is written, so such a folder looks exactly as it did
	 * before.
	 */
	fun allocate(names: List<String>): Allocation = place(names, emptyList(), emptyMap())

	/**
	 * Stores [names] moved into [dir], which holds [listed], as [allocate] does. A moved name replaces
	 * the child with the same original name, or else the child stored under that very name (never an
	 * alias), in that child's stored file. Every child not replaced keeps its file and its entry in
	 * the mapping [dir] already has. When the result maps names, any other moved name that only
	 * differs from a kept child in case or composition gets an alias; without a mapping it keeps its
	 * own spelling, so storage that tells case apart keeps a differently cased child beside it and
	 * storage that ignores case replaces it.
	 */
	fun allocateInto(dir: File, listed: Array<out File>, names: List<String>): Allocation {
		val mapping = names(dir)
		val files = listed.map { it.name }.filter { folded(it) != folded(MANIFEST) }
		val present = files.map(::folded).toSet()
		// An entry whose file is gone still holds its original name, so a moved name can replace it.
		val existing = files.map { stored ->
			Placed(stored, mapping[stored] ?: mapping.entries.firstOrNull { folded(it.key) == folded(stored) }?.value ?: stored)
		} + mapping.filterKeys { folded(it) !in present }.map { Placed(it.key, it.value) }
		return place(names, existing, mapping)
	}

	private data class Placed(val stored: String, val original: String)

	private fun place(names: List<String>, existing: List<Placed>, mapping: Map<String, String>): Allocation {
		val collisionKeys = names.groupingBy(::folded).eachCount().filterValues { it > 1 }.keys
		val mapped = collisionKeys.isNotEmpty() || mapping.isNotEmpty()
		val manifestName = folded(MANIFEST)
		val reserved = (names + existing.map { it.stored } + mapping.keys).map(::folded).toMutableSet()
		if (mapped) reserved += manifestName
		val open = existing.toMutableList()
		fun take(match: (Placed) -> Boolean) = open.firstOrNull(match)?.also { open.remove(it) }
		// Original names claim their children before stored names do, so a file stored under a moved
		// name cannot be taken from the moved file that has its original name.
		val byOriginal = names.map { name -> take { it.original == name } }
		val replacing = names.mapIndexed { index, name ->
			byOriginal[index] ?: take { it.stored == name && !it.stored.startsWith(ALIAS_PREFIX) }
		}
		// A mapping is read by folded stored name, so in a mapped folder no new name may fold onto a
		// child that stays.
		val allocated = (replacing.filterNotNull() + if (mapped) open else emptyList())
			.map { folded(it.stored) }.toMutableSet()
		var nextAlias = 0
		val stored = names.mapIndexed { index, name ->
			replacing[index]?.stored ?: run {
				val key = folded(name)
				if (!allocated.add(key) || mapped && key == manifestName) {
					val extension = name.substringAfterLast('.', "").takeIf { ALIAS_EXTENSION.matches(it) }
						?.let { ".$it" }.orEmpty()
					var alias: String
					do { alias = "$ALIAS_PREFIX${++nextAlias}$extension" } while (!reserved.add(folded(alias)))
					alias
				} else name
			}
		}
		if (!mapped) return Allocation(stored, null)
		val replaced = replacing.mapNotNull { it?.stored?.let(::folded) }.toSet()
		val manifest = LinkedHashMap(mapping.filterKeys { folded(it) !in replaced })
		names.zip(stored).forEach { (name, storedName) ->
			if (folded(name) in collisionKeys || storedName != name) manifest[storedName] = name
		}
		return Allocation(stored, manifest)
	}

	fun children(dir: File, listed: Array<out File> = dir.listFiles().orEmpty()): List<Entry> {
		val names = names(dir)
		val children = listed
		if (names.isEmpty()) return children.map { Entry(it.name, it) }
		// Storage that tells case apart can hold a child spelled exactly as a stored name beside one
		// that only folds to it; the exact one is the mapped child.
		val byExactName = children.associateBy { it.name }
		val byStoredName = children.filter { it.name !in names }.associateBy { folded(it.name) }
		val restored = names.mapNotNull { (stored, original) ->
			(byExactName[stored] ?: byStoredName[folded(stored)])?.let { Entry(original, it) }
		}
		val mapped = restored.map { it.file }.toSet()
		// Preserve archive order for keyLED names with equal normalized sort keys, even when
		// another filesystem lists the physical aliases in a different order after a move.
		return restored + children.filter { it !in mapped && folded(it.name) != folded(MANIFEST) }
			.map { Entry(it.name, it) }
	}

	fun originalName(file: File): String {
		val parent = file.parentFile ?: return file.name
		val names = names(parent)
		return names[file.name] ?: names.entries.firstOrNull { folded(it.key) == folded(file.name) }?.value ?: file.name
	}

	fun files(dir: File): Sequence<Entry> = sequence {
		val pending = ArrayDeque<Entry>()
		val visited = mutableSetOf<File>()
		children(dir).asReversed().forEach { pending.addLast(it) }
		while (pending.isNotEmpty()) {
			val entry = pending.removeLast()
			if (entry.file.isDirectory) {
				if (!visited.add(entry.file.canonicalFile)) continue
				children(entry.file).asReversed().forEach {
					pending.addLast(Entry("${entry.name}/${it.name}", it.file))
				}
			} else yield(entry)
		}
	}

	fun clear(dir: File) {
		val manifest = File(dir, MANIFEST)
		if (names(dir).isNotEmpty() && !manifest.delete()) throw IOException("Could not delete $manifest")
	}
}
