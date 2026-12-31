package com.kimjisub.launchpad.folders

import com.kimjisub.launchpad.tool.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * The one place that keeps folders and which pack is in which, in a small file of the app's own. Packs
 * are never moved, marked or rewritten for it.
 *
 * It is a file and not part of UniPad.db: opening a newer database with an older app version empties
 * it, and with it bookmarks and play counts, so a new table there would put those at risk.
 *
 * Every change reads the file, checks that what the person saw is still so, and replaces the file once,
 * whole. A change that cannot be written changes nothing. A file that cannot be read is never taken for
 * an empty one and never written over. All calls touch files: not for the main thread.
 */
class PackFolderStore(
	/** Where the record is kept. Asked for with the first read: finding the app's folder touches the disk. */
	record: () -> File,
	private val identity: PackIdentity,
	private val newId: () -> String = { UUID.randomUUID().toString() },
) {
	sealed interface State {
		data object Loading : State
		data class Ready(val organization: Organization) : State
		data object Unreadable : State
	}

	sealed interface Outcome<out T> {
		data class Done<T>(val value: T) : Outcome<T>
		/** Another folder, or one of the built-in lists, has the name. */
		data object NameTaken : Outcome<Nothing>
		/** A pack or folder is no longer as it was seen; nothing was changed. */
		data object Changed : Outcome<Nothing>
		data object WriteFailed : Outcome<Nothing>
		data object Unreadable : Outcome<Nothing>
	}

	/** Takes back one move or folder deletion, for the packs nothing has touched since. */
	class Undo internal constructor(
		internal val folder: PackFolder?,
		internal val packs: List<PackInstall>,
		internal val revision: Long,
	)

	/** [count] packs moved; [undo] is null when none had to be. */
	class Moved(val count: Int, val undo: Undo?)

	/** [restored] packs are back where they were and [kept] stay where they were put since. */
	class Undone(val folder: PackFolder?, val restored: Int, val kept: Int)

	private val file by lazy(record)
	private val json = Json { encodeDefaults = true }
	private val lock = Any()
	private val published = MutableStateFlow<State>(State.Loading)
	val state: StateFlow<State> = published.asStateFlow()

	// What this run knows about packs and the file does not yet; every change takes it along until one is written.
	private val unsavedPaths = LinkedHashSet<String>()
	private val installedHere = HashSet<String>()
	private val relocatedHere = HashMap<String, String>()
	private val unsavedIds = HashMap<Pair<String, PackEvidence?>, String>()

	// Installs seen in this run: on storage that gives no evidence they stay the same until the app ends.
	private val seenHere = HashSet<String>()

	/**
	 * Registers the packs at [paths] that are not known yet, unfiled. One that had a folder but can no
	 * longer be shown to be the same install is unfiled too, and marked [PackInstall.lostFolder].
	 */
	fun sync(paths: Collection<String>) {
		synchronized(lock) {
			unsavedPaths += paths
			val saved = readOrNull() ?: return
			val now = enrol(saved)
			if (now == saved) forgetUnsaved() else save(now)
			published.value = State.Ready(now)
		}
	}

	/** The app has just put a new pack at [folder]. Never fails: the pack stays whether or not this is recorded. */
	fun installed(folder: File) {
		synchronized(lock) {
			installedHere += folder.path
			relocatedHere -= folder.path
			sync(listOf(folder.path))
		}
	}

	/** The app has deleted the pack at [folder]; a pack put there later does not get its folder. */
	fun removed(folder: File) {
		synchronized(lock) {
			if (folder.exists()) return
			installedHere -= folder.path
			relocatedHere -= folder.path
			val now = enrol(readOrNull() ?: return)
			if (now.installAt(folder.path) == null) return
			val without = now.copy(revision = now.revision + 1, installs = now.installs.filter { it.path != folder.path })
			if (save(without)) published.value = State.Ready(without)
		}
	}

	/** The install at [folder] if it is still the one recorded, to be handed to [relocated] once moved. */
	fun installToMove(folder: File): PackInstall? {
		synchronized(lock) {
			val now = enrol(readOrNull() ?: return null)
			return now.installAt(folder.path)?.takeIf(::isStill)
		}
	}

	/** The app has moved the pack [install] to [folder]: it keeps its folder. Null: nothing says it is the same pack. */
	fun relocated(install: PackInstall?, folder: File) {
		synchronized(lock) {
			if (install == null) return installed(folder)
			installedHere -= folder.path
			relocatedHere[folder.path] = install.id
			sync(listOf(folder.path))
		}
	}

	fun create(name: String): Outcome<PackFolder> = change { now ->
		val stored = acceptedName(name, now.folders) ?: return@change Outcome.NameTaken to null
		val folder = PackFolder(newId(), stored)
		Outcome.Done(folder) to now.copy(folders = now.folders + folder)
	}

	fun rename(seen: PackFolder, name: String): Outcome<PackFolder> = change { now ->
		if (now.folder(seen.id) != seen) return@change Outcome.Changed to null
		val stored = acceptedName(name, now.folders - seen) ?: return@change Outcome.NameTaken to null
		val renamed = seen.copy(name = stored)
		if (renamed == seen) return@change Outcome.Done(seen) to null
		Outcome.Done(renamed) to now.copy(folders = now.folders.map { if (it.id == seen.id) renamed else it })
	}

	/** Puts [seen] in the folder [folderId], or takes them out of theirs when it is null: all of them or none. */
	fun move(seen: Collection<PackInstall>, folderId: String?): Outcome<Moved> = change { now ->
		if (folderId != null && now.folder(folderId) == null) return@change Outcome.Changed to null
		if (seen.any { pack -> asSeen(pack, now)?.let(::isStill) != true }) return@change Outcome.Changed to null
		val chosen = seen.mapTo(HashSet()) { it.id }
		// As recorded now, for the undo: the question about a lost folder may be answered since [seen].
		val moving = now.installs.filter { it.id in chosen && it.folderId != folderId }
		if (moving.isEmpty()) return@change Outcome.Done(Moved(0, null)) to null
		val revision = now.revision + 1
		val ids = moving.mapTo(HashSet()) { it.id }
		Outcome.Done(Moved(moving.size, Undo(null, moving, revision))) to now.copy(
			installs = now.installs.map { if (it.id in ids) it.copy(folderId = folderId, moved = revision, lostFolder = false) else it },
		)
	}

	/** The person has seen that [seen] lost their folders. A write that fails only means being asked again. */
	fun answered(seen: Collection<PackInstall>): Outcome<Unit> = change { now ->
		val ids = seen.mapTo(HashSet()) { it.id }
		val installs = now.installs.map { if (it.lostFolder && it.id in ids) it.copy(lostFolder = false) else it }
		Outcome.Done(Unit) to now.copy(installs = installs).takeIf { installs != now.installs }
	}

	/** Deletes the folder [seen], which held [members]; the packs stay, unfiled. */
	fun delete(seen: PackFolder, members: Collection<PackInstall>): Outcome<Undo> = change { now ->
		if (now.folder(seen.id) != seen) return@change Outcome.Changed to null
		val inside = now.members(seen.id)
		if (inside.size != members.size || members.any { asSeen(it, now) == null }) return@change Outcome.Changed to null
		val revision = now.revision + 1
		Outcome.Done(Undo(seen, inside, revision)) to now.copy(
			folders = now.folders - seen,
			installs = now.installs.map { if (it.folderId == seen.id) it.copy(folderId = null, moved = revision) else it },
		)
	}

	/**
	 * Takes [undo] back. A pack moved, replaced or deleted since is left as it is now. A deleted folder
	 * comes back with its own id, under another name if a new folder has taken its name.
	 */
	fun undo(undo: Undo): Outcome<Undone> = change { now ->
		if (undo.folder != null && now.folder(undo.folder.id) != null) return@change Outcome.Changed to null
		val folder = undo.folder?.let { it.copy(name = FolderNames.free(it.name, now.folders.map(PackFolder::name))) }
		val folders = now.folders + listOfNotNull(folder)
		val back = HashMap<String, PackInstall>()
		var restored = 0
		var kept = 0
		for (before in undo.packs) {
			val current = now.install(before.id) ?: continue
			// A pack on a card that is out of the phone goes back too, but is not counted.
			val here = File(current.path).exists()
			if (here && !isStill(current)) continue
			if (current.moved == undo.revision && (before.folderId == null || folders.any { it.id == before.folderId })) {
				back[current.id] = before
				if (here) restored++
			} else if (here) kept++
		}
		val undone = Undone(folder, restored, kept)
		if (folder == null && back.isEmpty()) return@change Outcome.Done(undone) to null
		val revision = now.revision + 1
		Outcome.Done(undone) to now.copy(
			folders = folders,
			installs = now.installs.map { pack ->
				back[pack.id]?.let { pack.copy(folderId = it.folderId, moved = revision, lostFolder = it.lostFolder) } ?: pack
			},
		)
	}

	/** The name as it is stored, or null when it is taken. The name field offers no other unusable name. */
	private fun acceptedName(input: String, others: List<PackFolder>): String? = when (val checked = FolderNames.check(input)) {
		is FolderNames.Checked.Valid -> checked.name.takeIf { name -> others.none { FolderNames.same(it.name, name) } }
		is FolderNames.Checked.Invalid -> {
			require(checked.problem == FolderNames.Problem.RESERVED) { "Not a folder name: ${checked.problem}" }
			null
		}
	}

	private fun asSeen(seen: PackInstall, now: Organization): PackInstall? =
		now.install(seen.id)?.takeIf { it.path == seen.path && it.folderId == seen.folderId && it.moved == seen.moved }

	/** Whether the pack now at [install]'s path is that install. */
	private fun isStill(install: PackInstall): Boolean {
		val pack = File(install.path)
		return pack.isDirectory && isSame(install, identity.of(pack))
	}

	private fun isSame(install: PackInstall, evidence: PackEvidence?): Boolean =
		if (install.evidence == null || evidence == null) install.evidence == evidence && install.id in seenHere
		else install.evidence.sameInstallAs(evidence)

	/** Reads, decides with [step], and writes the organization it returns, if any, as one new revision. */
	private fun <T> change(step: (Organization) -> Pair<Outcome<T>, Organization?>): Outcome<T> {
		synchronized(lock) {
			val now = enrol(readOrNull() ?: return Outcome.Unreadable)
			val (outcome, next) = step(now)
			if (next == null) {
				published.value = State.Ready(now)
				return outcome
			}
			val committed = next.copy(revision = now.revision + 1)
			if (!save(committed)) return Outcome.WriteFailed
			published.value = State.Ready(committed)
			return outcome
		}
	}

	/** [saved] with the packs at [unsavedPaths] as they are on the storage now. */
	private fun enrol(saved: Organization): Organization {
		val updated = LinkedHashMap<String, PackInstall>()
		saved.installs.associateByTo(updated) { it.path }
		for (path in unsavedPaths) {
			val pack = File(path)
			if (!pack.isDirectory) continue
			val evidence = identity.of(pack)
			val known = updated[path]
			val mover = relocatedHere[path]?.let(saved::install)
			val install = when {
				mover != null -> {
					if (updated[mover.path]?.id == mover.id) updated -= mover.path
					mover.copy(path = path, evidence = evidence)
				}
				known != null && path !in installedHere && isSame(known, evidence) -> known.copy(evidence = evidence)
				else -> {
					val lost = path !in installedHere && known != null && (known.folderId != null || known.lostFolder)
					PackInstall(unsavedIds.getOrPut(path to evidence, newId), path, lostFolder = lost, evidence = evidence)
				}
			}
			seenHere += install.id
			updated[path] = install
		}
		val installs = updated.values.toList()
		return if (installs == saved.installs) saved else saved.copy(revision = saved.revision + 1, installs = installs)
	}

	/** The record, or null after saying that it cannot be read. */
	private fun readOrNull(): Organization? = try {
		read()
	} catch (e: IOException) {
		unreadable(e)
	} catch (e: SecurityException) {
		unreadable(e)
	} catch (e: IllegalArgumentException) {
		// Not the record's shape, SerializationException included.
		unreadable(e)
	}

	private fun unreadable(cause: Exception): Organization? {
		Log.err("PackFolderStore: the folder record cannot be read", cause)
		published.value = State.Unreadable
		return null
	}

	private fun read(): Organization {
		if (!file.exists()) {
			// Only a folder that can be listed proves there is no record yet.
			val folder = file.absoluteFile.parentFile
			if (folder != null && folder.exists() && folder.list()?.contains(file.name) != false) throw IOException("The folder record is out of reach")
			return Organization()
		}
		val organization = json.decodeFromString(Organization.serializer(), file.readText())
		if (!organization.isSound()) throw IOException("The folder record does not fit this version")
		return organization
	}

	/** Replaces the file in one step: a full disk or a kill leaves the one there was. */
	private fun save(organization: Organization): Boolean {
		val next = File(file.path + ".new")
		try {
			file.absoluteFile.parentFile?.mkdirs()
			FileOutputStream(next).use { output ->
				output.write(json.encodeToString(Organization.serializer(), organization).toByteArray())
				output.fd.sync()
			}
			if (!next.renameTo(file)) throw IOException("Could not put the folder record in place")
		} catch (e: IOException) {
			return notSaved(next, e)
		} catch (e: SecurityException) {
			return notSaved(next, e)
		}
		forgetUnsaved()
		return true
	}

	private fun notSaved(next: File, cause: Exception): Boolean {
		Log.err("PackFolderStore: the folder record cannot be written", cause)
		next.delete()
		return false
	}

	private fun forgetUnsaved() {
		unsavedPaths.clear()
		installedHere.clear()
		relocatedHere.clear()
		unsavedIds.clear()
	}
}
