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
	 * every later spelling gets a portable alias and the folder a mapping back to the originals. Names
	 * already [taken] in the folder are never given as aliases. Without a collision every name is kept
	 * and no mapping is written, so such a folder looks exactly as it did before.
	 */
	fun allocate(names: List<String>, taken: Collection<String> = emptyList()): Allocation {
		val collisionKeys = names.groupingBy(::folded).eachCount().filterValues { it > 1 }.keys
		val collisions = collisionKeys.isNotEmpty()
		val manifestName = folded(MANIFEST)
		val reserved = (names + taken).map(::folded).toMutableSet()
		if (collisions) reserved += manifestName
		val allocated = mutableSetOf<String>()
		val manifest = linkedMapOf<String, String>()
		var nextAlias = 0
		val stored = names.map { name ->
			val key = folded(name)
			val storedName = if (!allocated.add(key) || collisions && key == manifestName) {
				val extension = name.substringAfterLast('.', "").takeIf { ALIAS_EXTENSION.matches(it) }
					?.let { ".$it" }.orEmpty()
				var alias: String
				do { alias = "$ALIAS_PREFIX${++nextAlias}$extension" } while (!reserved.add(folded(alias)))
				alias
			} else name
			if (key in collisionKeys || storedName != name) manifest[storedName] = name
			storedName
		}
		return Allocation(stored, manifest.takeIf { collisions })
	}

	/**
	 * Stores [names] moved into [dir], which holds [listed], as [allocate] does, and keeps the
	 * mapping [dir] already has. Only an entry the moved names replace leaves it: one stored under
	 * the same name, or one with the same original name.
	 */
	fun allocateInto(dir: File, listed: Array<out File>, names: List<String>): Allocation {
		val allocation = allocate(names, listed.map { it.name })
		val added = allocation.manifest ?: return allocation
		val addedKeys = added.keys.map(::folded).toSet()
		val kept = names(dir).filter { (stored, original) -> folded(stored) !in addedKeys && original !in added.values }
		return Allocation(allocation.stored, kept + added)
	}

	fun children(dir: File, listed: Array<out File> = dir.listFiles().orEmpty()): List<Entry> {
		val names = names(dir)
		val children = listed
		if (names.isEmpty()) return children.map { Entry(it.name, it) }
		val byStoredName = children.associateBy { folded(it.name) }
		val restored = names.mapNotNull { (stored, original) ->
			byStoredName[folded(stored)]?.let { Entry(original, it) }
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
