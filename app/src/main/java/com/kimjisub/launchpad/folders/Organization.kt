package com.kimjisub.launchpad.folders

import kotlinx.serialization.Serializable

@Serializable
data class PackFolder(val id: String, val name: String)

/**
 * One installed pack. [id] belongs to this install: a pack installed again under the same name gets
 * another one. [folderId] is null while the pack is unfiled, and [moved] is the [Organization.revision]
 * that last changed it (0: never moved). [lostFolder]: a filed pack was here before and nothing shows
 * that this is the same one; it stays set until the person has answered.
 */
@Serializable
data class PackInstall(
	val id: String,
	val path: String,
	val folderId: String? = null,
	val moved: Long = 0,
	val lostFolder: Boolean = false,
	val evidence: PackEvidence? = null,
)

/** The whole record of folders and of which pack is in which. */
@Serializable
data class Organization(
	val format: Int = FORMAT,
	/** Counts the committed changes. */
	val revision: Long = 0,
	val folders: List<PackFolder> = emptyList(),
	val installs: List<PackInstall> = emptyList(),
) {
	private val byPath: Map<String, PackInstall> by lazy { installs.associateBy { it.path } }
	private val byId: Map<String, PackInstall> by lazy { installs.associateBy { it.id } }

	fun folder(id: String?): PackFolder? = folders.firstOrNull { it.id == id }
	fun install(id: String): PackInstall? = byId[id]
	fun installAt(path: String): PackInstall? = byPath[path]
	fun members(folderId: String): List<PackInstall> = installs.filter { it.folderId == folderId }

	/** Whether the record makes sense; one that does not is reported as unreadable and left alone. */
	internal fun isSound(): Boolean = format == FORMAT && revision >= 0 &&
		folders.distinctBy { it.id }.size == folders.size &&
		folders.distinctBy { FolderNames.key(it.name) }.size == folders.size &&
		byPath.size == installs.size && byId.size == installs.size &&
		installs.all { it.folderId == null || folder(it.folderId) != null }

	companion object {
		const val FORMAT = 1
	}
}
