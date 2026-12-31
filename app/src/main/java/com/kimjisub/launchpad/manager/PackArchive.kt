package com.kimjisub.launchpad.manager

import com.kimjisub.launchpad.unipack.LegacyText
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.inputstream.ZipInputStream
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.util.UnzipUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.util.zip.CRC32
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/** Unpacks a pack archive (a .zip or .uni) into a folder, and packs a folder into a .zip backup. */
object PackArchive {
	class MultiplePacksException : IOException("Archive contains multiple packs")

	private const val COPY_BUFFER_SIZE = 64 * 1024

	/** The bit of an entry's last external attribute byte that zip4j takes for a symbolic link. */
	private const val SYMBOLIC_LINK_BIT = 0x20

	/**
	 * Writes [folder] into a new [archive] with the folder's name as the entries' root, as zip4j's
	 * `addFolder` does, one entry at a time so that [beforeFile] runs before each file. Throws where
	 * any folder cannot be listed, rather than leaving it out.
	 */
	fun create(folder: File, archive: File, beforeFile: () -> Unit = {}) {
		ZipOutputStream(FileOutputStream(archive)).use { zip ->
			val buffer = ByteArray(COPY_BUFFER_SIZE)
			fun add(file: File, name: String) {
				val isDirectory = file.isDirectory
				if (!isDirectory) beforeFile()
				val size = if (isDirectory) 0 else file.length()
				zip.putNextEntry(ZipParameters().apply {
					fileNameInZip = if (isDirectory) "$name/" else name
					lastModifiedFileTime = file.lastModified()
					entrySize = size
					// A stream cannot go back to fill in a compressed entry's header, so its CRC and
					// sizes follow its data; an empty entry's header is complete as written.
					isWriteExtendedLocalFileHeader = size != 0L
					if (size == 0L) compressionMethod = CompressionMethod.STORE
				})
				if (!isDirectory) file.inputStream().use { input ->
					while (true) {
						val count = input.read(buffer)
						if (count < 0) break
						zip.write(buffer, 0, count)
					}
				}
				zip.closeEntry()
				if (isDirectory) FileManager.listEntries(file).forEach { add(it, "$name/${it.name}") }
			}
			add(folder, folder.name)
		}
	}

	/**
	 * Entry names are read as UTF-8, and as CP949 when they are not valid UTF-8 ([LegacyText]).
	 * Archives zipped on Korean Windows store names in CP949 without the UTF-8 flag, which zip4j read
	 * as CP437, so a sound named in Korean was not found under the name keySound gives it.
	 *
	 * zip4j decodes every name with one charset, so names are read as ISO-8859-1, which keeps each
	 * byte as one char, and decoded names are retained alongside portable aliases when shared storage
	 * would merge two entries.
	 *
	 * A backup may hold any folder, so restoring one passes false for [singlePack].
	 */
	fun extract(archive: File, destination: File, singlePack: Boolean = true, beforeFile: () -> Unit = {}) {
		val root = destination.canonicalFile
		ZipFile(archive).use { zip ->
			zip.charset = Charsets.ISO_8859_1
			// Allocate names before touching disk, even on case-sensitive storage: the installed
			// folder must also survive a later copy to FUSE or an SD card.
			val tree = Node("")
			for (header in zip.fileHeaders) {
				val rawName = header.fileName.toByteArray(Charsets.ISO_8859_1)
				val name = unicodePath(header, rawName) ?: LegacyText.decode(rawName)
				val path = name.replace('\\', '/')
				// Legacy archives prefix even their wrapping folder with separators. Empty
				// components are relative to the extraction root; traversal is still refused.
				val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
				if (parts.isEmpty() && header.isDirectory) continue
				if (parts.isEmpty() || parts.any { !PackFileNames.validName(it) })
					throw IOException("Invalid entry path: $name")
				var node = tree
				for ((index, part) in parts.withIndex()) {
					if (node.header?.isDirectory == false) throw IOException("File used as a folder: $name")
					node = node.children.getOrPut(part) { Node(part) }
					if (index == parts.lastIndex) {
						if (node.children.isNotEmpty() && !header.isDirectory)
							throw IOException("Folder used as a file: $name")
						node.header = header
					}
				}
			}
			if (singlePack) rejectMultiplePacks(tree)
			extractChildren(archive, tree, root, beforeFile)
		}
	}

	private class Node(val name: String) {
		var header: FileHeader? = null
		val children = linkedMapOf<String, Node>()
	}

	/**
	 * Prefer the outer pack to copies inside it: a folder holding `info` is one pack and is not
	 * searched further. Only separate branches that each lead to a pack are rejected.
	 */
	private fun rejectMultiplePacks(tree: Node) {
		var packs = 0
		val pending = ArrayDeque(listOf(tree))
		while (pending.isNotEmpty()) {
			val node = pending.removeLast()
			val folders = node.children.values.filter { it.header?.isDirectory != false }
			if (node.children.values.any { it !in folders && it.name.equals("info", ignoreCase = true) }) {
				if (++packs > 1) throw MultiplePacksException()
			} else {
				folders.filterNot { it.name.startsWith(".") || it.name == "__MACOSX" }.forEach(pending::addLast)
			}
		}
	}

	private fun extractChildren(archive: File, tree: Node, root: File, beforeFile: () -> Unit) {
		val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
		val pending = ArrayDeque<Pair<Node, File>>()
		pending.addLast(tree to root)
		while (pending.isNotEmpty()) {
			val (current, folder) = pending.removeLast()
			if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create $folder")
			val children = current.children.values
			val allocation = PackFileNames.allocate(children.map { it.name })
			for ((child, stored) in children.zip(allocation.stored)) {
				val target = File(folder, stored).canonicalFile
				if (!target.startsWith(root)) throw IOException("Entry outside the destination: ${child.name}")
				val header = child.header
				if (header == null || header.isDirectory) pending.addLast(child to target)
				else {
					beforeFile()
					if (!isSymbolicLink(header)) extractFile(archive, header, target, buffer)
				}
			}
			allocation.manifest?.let { PackFileNames.write(folder, it) }
		}
	}

	private fun isSymbolicLink(header: FileHeader): Boolean {
		val attributes = header.externalFileAttributes ?: return false
		return attributes.size >= 4 && attributes[3].toInt() and SYMBOLIC_LINK_BIT != 0
	}

	/**
	 * Writes the entry [header] stands for to [target], or throws and leaves no file. zip4j's own
	 * `extractFile` looks the entry up again by name, which gives every entry sharing a stored name
	 * the first one's data, so the entry is read here from the place its header gives.
	 *
	 * Every failure is zip4j's exception, as it is there: that is how a damaged archive is told from
	 * a file that could not be opened.
	 */
	private fun extractFile(archive: File, header: FileHeader, target: File, buffer: ByteArray) {
		try {
			FileInputStream(archive).use { input ->
				input.channel.position(header.offsetLocalHeader)
				ZipInputStream(input, Charsets.ISO_8859_1).use { entry ->
					if (entry.getNextEntry(header, false)?.fileName != header.fileName)
						throw ZipException("No local header matches ${header.fileName}")
					writeFile(entry, target, buffer)
				}
			}
		} catch (e: ZipException) {
			throw e
		} catch (e: Exception) {
			throw ZipException(e)
		}
		UnzipUtil.applyFileAttributes(header, target)
	}

	/** Reads [entry] to its end, where its checksum is verified. */
	private fun writeFile(entry: ZipInputStream, target: File, buffer: ByteArray) {
		try {
			target.outputStream().use { output ->
				while (true) {
					val count = entry.read(buffer)
					if (count < 0) break
					output.write(buffer, 0, count)
				}
			}
		} catch (e: Exception) {
			target.delete()
			throw e
		}
	}

	/**
	 * A Unicode path is authoritative only when its version and original-name checksum match,
	 * whether or not the entry also carries the UTF-8 flag.
	 */
	private fun unicodePath(header: FileHeader, rawName: ByteArray): String? {
		val checksum = CRC32().apply { update(rawName) }.value
		for (extra in header.extraDataRecords.orEmpty()) {
			if (extra.header != 0x7075L) continue
			val data = extra.data ?: continue
			if (data.size < 5 || data[0] != 1.toByte()) continue
			val storedChecksum = ByteBuffer.wrap(data, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
			if (storedChecksum != checksum) continue
			try {
				val name = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data, 5, data.size - 5)).toString()
				// A field that names nothing, or no file can have, falls back too. One that points
				// outside the pack is returned, so that extraction refuses it.
				if ('\u0000' !in name && name.split('/', '\\').any { it.isNotEmpty() && it != "." }) return name
			} catch (_: CharacterCodingException) {
				// Invalid extra data falls back to the ordinary entry name.
			}
		}
		return null
	}
}
