package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.tool.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Changes several files of one pack as a whole: after a stop at any moment the pack reads either all old
 * or all new. As in [com.kimjisub.launchpad.tool.AutoPlayFileReplacer], copies of the originals and the
 * new files are flushed into a folder first; renaming that folder to [JOURNAL] opens the change, and
 * renaming it again to [COMMITTED] closes it. While [JOURNAL] exists, opening the pack puts the originals
 * back ([recover]). Call off the main thread.
 *
 * [copy] and [move] are replaced only by tests that make them fail.
 */
class PackFilesTransaction(
	private val copy: (File, File) -> Unit = ::copyToDisk,
	private val move: (File, File) -> Unit = ::rename,
) {
	/** [path] inside the pack gets what [write] puts into the file it is given. */
	class Change(val path: String, val write: (File) -> Unit) {
		companion object {
			fun of(path: String, bytes: ByteArray) = Change(path) { file ->
				FileOutputStream(file).use {
					it.write(bytes)
					it.fd.sync()
				}
			}

			fun copyOf(path: String, source: File) = Change(path) { copyToDisk(source, it) }
		}
	}

	/** Replaces the files, then calls [validate]; when anything throws, the originals are back before it is rethrown. */
	fun run(root: File, changes: List<Change>, validate: () -> Unit) = synchronized(lock) {
		recover(root)
		require(changes.map { it.path }.toSet().size == changes.size)
		val work = File(root, WORK)
		val preparing = File(work, PREPARING)
		val journal = File(work, JOURNAL)
		if (!preparing.mkdirs()) throw IOException("Cannot prepare the save")
		try {
			val newFolders = changes.mapNotNull { it.path.substringBeforeLast('/', "").ifEmpty { null } }.distinct()
				.filter { !File(root, it).exists() }
			val entries = changes.mapIndexed { i, change ->
				val target = File(root, change.path)
				val existed = target.exists()
				if (existed) copy(target, File(preparing, "$OLD$i"))
				change.write(File(preparing, "$NEW$i"))
				Entry(change.path, existed)
			}
			Change.of(MANIFEST, encode(entries, newFolders).toByteArray()).write(File(preparing, MANIFEST))
			move(preparing, journal)
			for (folder in newFolders) if (!File(root, folder).mkdir()) throw IOException("Cannot create $folder")
			entries.forEachIndexed { i, entry -> move(File(journal, "$NEW$i"), File(root, entry.path)) }
			val outer = saving.get()
			saving.set(root)
			try {
				validate()
			} finally {
				saving.set(outer)
			}
			move(journal, File(work, COMMITTED))
		} catch (e: Throwable) {
			try {
				recover(root)
			} catch (recovery: Exception) {
				e.addSuppressed(recovery) // The journal stays, for the next time the pack is opened.
			}
			throw e
		}
		// The change is closed: failing to clear up must not turn it into a failure.
		runCatching { work.deleteRecursively() }
		Unit
	}

	private data class Entry(val path: String, val existed: Boolean)

	companion object {
		/** Inside the pack folder; one name to look for when a pack is opened. */
		const val WORK = ".unipad-edit"
		private const val PREPARING = "preparing"
		internal const val JOURNAL = "transaction"
		private const val COMMITTED = "committed"
		private const val MANIFEST = "manifest"
		private const val OLD = "old-"
		private const val NEW = "new-"

		private val lock = Any()

		/** The pack whose changed files this thread is reading back before closing the change. */
		private val saving = ThreadLocal<File>()

		/** Before a pack is read: puts back the originals of a change that was not closed. Safe to repeat. */
		fun recover(root: File) {
			val work = File(root, WORK)
			if (!work.exists() || saving.get() == root) return
			synchronized(lock) {
				val journal = File(work, JOURNAL)
				if (journal.exists()) rollback(root, journal)
				if (work.exists() && !work.deleteRecursively()) throw IOException("Cannot clear the previous save")
			}
		}

		/** For reading a pack: one whose originals cannot be put back (a read-only card) is still shown as it is. */
		internal fun recoverQuietly(root: File) {
			try {
				recover(root)
			} catch (e: Exception) {
				Log.err("An interrupted pack save could not be undone", e)
			}
		}

		private fun rollback(root: File, journal: File) {
			val (entries, folders) = decode(File(journal, MANIFEST).readText())
			// Renaming uses up each copy, so a stop in the middle continues here with those that are left.
			entries.forEachIndexed { i, entry ->
				val target = File(root, entry.path)
				val old = File(journal, "$OLD$i")
				if (entry.existed) {
					if (old.exists()) rename(old, target)
				} else if (!File(journal, "$NEW$i").exists() && target.exists() && !target.delete()) {
					throw IOException("Cannot remove ${entry.path}")
				}
			}
			for (folder in folders) File(root, folder).delete() // Only while empty.
			rename(journal, File(journal.parentFile, COMMITTED))
		}

		private fun encode(entries: List<Entry>, folders: List<String>): String = JsonObject(mapOf(
			"format" to JsonPrimitive(1),
			"files" to JsonArray(entries.map { JsonObject(mapOf("path" to JsonPrimitive(it.path), "existed" to JsonPrimitive(it.existed))) }),
			"folders" to JsonArray(folders.map(::JsonPrimitive)),
		)).toString()

		private fun decode(manifest: String): Pair<List<Entry>, List<String>> = try {
			val json = Json.parseToJsonElement(manifest).jsonObject
			check(json.getValue("format").jsonPrimitive.content == "1")
			val files = json.getValue("files").jsonArray.map {
				Entry(it.jsonObject.getValue("path").jsonPrimitive.content, it.jsonObject.getValue("existed").jsonPrimitive.content == "true")
			}
			val folders = json.getValue("folders").jsonArray.map { it.jsonPrimitive.content }
			// A downloaded pack can carry a forged journal; it must not reach outside the pack.
			check((files.map { it.path } + folders).all { path ->
				path.isNotEmpty() && '\\' !in path && path.split('/').none { it.isEmpty() || it == "." || it == ".." }
			})
			files to folders
		} catch (e: RuntimeException) {
			throw IOException("Invalid save journal", e)
		}

		private fun rename(from: File, to: File) {
			if (!from.renameTo(to)) throw IOException("Cannot replace ${to.name}")
		}

		private fun copyToDisk(from: File, to: File) {
			from.inputStream().use { input ->
				FileOutputStream(to).use {
					input.copyTo(it)
					it.fd.sync()
				}
			}
		}
	}
}
