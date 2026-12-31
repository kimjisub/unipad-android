package com.kimjisub.launchpad.folders

import android.system.ErrnoException
import android.system.Os
import kotlinx.serialization.Serializable
import java.io.File

/**
 * What the storage says about one installed pack: the pack folder's own file number and the time of its
 * last change, and the same of its two control files as "number:time". It is read from outside the
 * pack, which never gets a mark of its own.
 *
 * Neither the name, the size nor the contents tell a pack from another one put in its place, and copying
 * tools carry modification times over. These are change times (ctime), which only the storage sets.
 */
@Serializable
data class PackEvidence(val folder: Long, val changed: Long, val info: String? = null, val sounds: String? = null) {

	/**
	 * Whether both describe one install. The app itself rewrites a file of a pack now and then (fitting
	 * auto play), which changes the folder's time but not the control files'.
	 */
	fun sameInstallAs(other: PackEvidence): Boolean = folder == other.folder &&
		(changed == other.changed || info != null && info == other.info || sounds != null && sounds == other.sounds)
}

/** Reads [PackEvidence]; null where the storage gives none, which never proves that two installs are one. */
fun interface PackIdentity {
	fun of(pack: File): PackEvidence?
}

/** From the file system's own numbers. Some memory cards give new ones each time they are mounted. */
object StoragePackIdentity : PackIdentity {
	override fun of(pack: File): PackEvidence? {
		val folder = stat(pack) ?: return null
		return PackEvidence(
			folder.first,
			folder.second,
			info = stat(File(pack, "info"))?.let { "${it.first}:${it.second}" },
			sounds = stat(File(pack, "keySound"))?.let { "${it.first}:${it.second}" },
		)
	}

	private fun stat(file: File): Pair<Long, Long>? = try {
		Os.stat(file.path).takeIf { it.st_ino != 0L }?.let { it.st_ino to it.st_ctime }
	} catch (_: ErrnoException) {
		null
	}
}
