package com.kimjisub.launchpad.manager

import com.kimjisub.launchpad.analytics.UsageErrorType
import com.kimjisub.launchpad.unipack.UniPackFolder
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.CRC32
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class PackArchiveTest {

	@get:Rule
	val tmp = TemporaryFolder()

	private val cp949 = Charset.forName("MS949")

	private val packFiles = linkedMapOf(
		"info" to "title=Pack\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=1\n",
		"keySound" to "1 1 1 소리.wav\n",
		"sounds/" to null,
		"sounds/소리.wav" to "sound",
	)

	/** A zip whose entry names are written in [charset]; java.util.zip sets the UTF-8 flag only for UTF-8. */
	private fun zip(charset: Charset, entries: Map<String, String?>, utf8Flag: Boolean = true): File {
		val bytes = ByteArrayOutputStream().also { out ->
			ZipOutputStream(out, charset).use { zip ->
				for ((name, text) in entries) {
					zip.putNextEntry(ZipEntry(name))
					text?.let { zip.write(it.toByteArray()) }
					zip.closeEntry()
				}
			}
		}.toByteArray()
		if (!utf8Flag) clearUtf8Flag(bytes)
		return tmp.newFile().apply { writeBytes(bytes) }
	}

	/** Clears general purpose bit 11 in every local and central header, as tools that never set it write. */
	private fun clearUtf8Flag(bytes: ByteArray) {
		for (i in 0 until bytes.size - 4) {
			if (bytes[i] != 'P'.code.toByte() || bytes[i + 1] != 'K'.code.toByte()) continue
			val flagOffset = when {
				bytes[i + 2] == 3.toByte() && bytes[i + 3] == 4.toByte() -> i + 7
				bytes[i + 2] == 1.toByte() && bytes[i + 3] == 2.toByte() -> i + 9
				else -> continue
			}
			bytes[flagOffset] = (bytes[flagOffset].toInt() and 0x08.inv()).toByte()
		}
	}

	private fun extracted(archive: File): File = tmp.newFolder().also { PackArchive.extract(archive, it) }

	private fun assertKoreanSoundFound(dir: File) {
		assertEquals("sound", File(dir, "sounds/소리.wav").readText())
		val pack = UniPackFolder(dir).load().loadDetail()
		assertNull(pack.errorDetail)
		assertEquals(1, pack.soundCount)
	}

	private fun unicodePathArchive(
		path: String, validChecksum: Boolean = true, version: Byte = 1, utf8Flag: Boolean = false,
	): File = unicodePathArchive(path.toByteArray(Charsets.UTF_8), validChecksum, version, utf8Flag)

	private fun unicodePathArchive(
		name: ByteArray, validChecksum: Boolean = true, version: Byte = 1, utf8Flag: Boolean = false,
	): File {
		val original = "sounds/legacy.wav"
		val extra = unicodePathField(original, name, validChecksum, version)
		val bytes = ByteArrayOutputStream().also { out ->
			ZipOutputStream(out, if (utf8Flag) Charsets.UTF_8 else Charsets.ISO_8859_1).use { zip ->
				zip.putNextEntry(ZipEntry(original).apply { this.extra = extra })
				zip.write("sound".toByteArray())
				zip.closeEntry()
			}
		}.toByteArray()
		return tmp.newFile().apply { writeBytes(bytes) }
	}

	/** An Info-ZIP Unicode path extra field giving the entry stored as [original] the name [path]. */
	private fun unicodePathField(original: String, path: ByteArray, validChecksum: Boolean = true, version: Byte = 1): ByteArray {
		val checksum = CRC32().apply { update(original.toByteArray()) }.value
		return ByteBuffer.allocate(9 + path.size).order(ByteOrder.LITTLE_ENDIAN)
			.putShort(0x7075.toShort()).putShort((5 + path.size).toShort()).put(version)
			.putInt((if (validChecksum) checksum else checksum + 1).toInt()).put(path).array()
	}

	/**
	 * Two entries, holding "AAA" and "BBB", both stored under the name [SHARED_NAME] and told apart
	 * only by [unicodePaths]. java.util.zip refuses a repeated name, so they are renamed once written.
	 */
	private fun sharedNameArchive(unicodePaths: List<String>?, utf8Flag: Boolean): File {
		val written = listOf("sounds/A.wav", "sounds/B.wav")
		val bytes = ByteArrayOutputStream().also { out ->
			ZipOutputStream(out, if (utf8Flag) Charsets.UTF_8 else Charsets.ISO_8859_1).use { zip ->
				written.forEachIndexed { index, name ->
					zip.putNextEntry(ZipEntry(name).apply {
						unicodePaths?.let { extra = unicodePathField(SHARED_NAME, it[index].toByteArray()) }
					})
					zip.write(listOf("AAA", "BBB")[index].toByteArray())
					zip.closeEntry()
				}
			}
		}.toByteArray()
		for (name in written) replaceAll(bytes, name, SHARED_NAME)
		return tmp.newFile().apply { writeBytes(bytes) }
	}

	/** Overwrites every [from] in [bytes] with [to], which has the same length; returns how many there were. */
	private fun replaceAll(bytes: ByteArray, from: String, to: String): Int {
		val text = String(bytes, Charsets.ISO_8859_1)
		val found = Regex.fromLiteral(from).findAll(text).map { it.range.first }.toList()
		for (at in found) to.toByteArray(Charsets.ISO_8859_1).copyInto(bytes, at)
		return found.size
	}

	/** A zip of an uncompressed `first.wav` and then `second.wav`, holding [second]. */
	private fun storedArchive(second: String): ByteArray = ByteArrayOutputStream().also { out ->
		ZipOutputStream(out).use { zip ->
			for ((name, text) in listOf("first.wav" to "first", "second.wav" to second)) {
				zip.putNextEntry(ZipEntry(name).apply {
					method = ZipEntry.STORED
					size = text.length.toLong()
					crc = CRC32().apply { update(text.toByteArray()) }.value
				})
				zip.write(text.toByteArray())
				zip.closeEntry()
			}
		}
	}.toByteArray()

	/** Extracting [bytes] fails as an unreadable archive and leaves only the file before the bad entry. */
	private fun assertCorrupt(bytes: ByteArray): ZipException {
		val dir = tmp.newFolder()
		val archive = tmp.newFile().apply { writeBytes(bytes) }
		val error = assertThrows(ZipException::class.java) { PackArchive.extract(archive, dir) }
		assertEquals(UsageErrorType.CORRUPT_ARCHIVE, UsageErrorType.classify(error))
		assertEquals(listOf("first.wav"), dir.list()!!.toList())
		return error
	}

	@Test fun siblingPacksAtDifferentDepthsHaveAnExplicitReason() {
		for (entries in listOf(
			mapOf("One/info" to "title=One", "Two/info" to "title=Two"),
			mapOf("Wrapper/One/info" to "title=One", "Wrapper/Two/Deep/INFO" to "title=Two"),
		)) {
			assertThrows(PackArchive.MultiplePacksException::class.java) { extracted(zip(Charsets.UTF_8, entries)) }
		}
	}

	@Test fun rootPackTakesPrecedenceOverItsNestedCopy() {
		val entries = packFiles + mapOf("Wrapper/Two/INFO" to "title=Backup")
		val dir = extracted(zip(Charsets.UTF_8, entries))
		FileManager.removeDoubleFolder(dir.path)
		assertKoreanSoundFound(dir)
		assertEquals("title=Backup", File(dir, "Wrapper/Two/INFO").readText())
	}

	@Test fun wrappedPackTakesPrecedenceOverItsNestedCopy() {
		val entries = packFiles.mapKeys { (name, _) -> "Wrapper/$name" } +
			mapOf("Wrapper/Backup/INFO" to "title=Backup")
		val dir = extracted(zip(Charsets.UTF_8, entries))
		FileManager.removeDoubleFolder(dir.path)
		assertKoreanSoundFound(dir)
		assertEquals("title=Backup", File(dir, "Backup/INFO").readText())
	}

	@Test fun packTakesPrecedenceOverStrayMetadataInItsSoundFolder() {
		val dir = extracted(zip(Charsets.UTF_8, packFiles + mapOf("sounds/unused/info" to "title=Unused")))
		FileManager.removeDoubleFolder(dir.path)
		assertKoreanSoundFound(dir)
	}

	@Test
	fun collidingSoundNames_keepBothBytesAfterUnwrapMoveDeleteAndReimport() {
		val pairs = listOf("end.wav" to "END.wav", "café.wav" to "cafe\u0301.wav",
			"가.wav" to "\u1100\u1161.wav", "fx/a.wav" to "FX/a.wav")
		for ((first, second) in pairs) {
			val archive = zip(Charsets.UTF_8, linkedMapOf(
				"Pack/info" to packFiles.getValue("info"),
				"Pack/keySound" to "1 1 1 $first\n1 1 2 $second\n",
				"Pack/sounds/$first" to "first", "Pack/sounds/$second" to "second"))
			repeat(2) {
				val dir = extracted(archive)
				FileManager.removeDoubleFolder(dir.path)
				val moved = File(tmp.newFolder(), "moved")
				FileManager.moveDirectory(dir, moved)
				val pack = UniPackFolder(moved).load().loadDetail()
				assertNull(pack.errorDetail)
				assertEquals("first", pack.soundTable!![0][0][0]!!.first().file.readText())
				assertEquals("second", pack.soundTable!![0][0][1]!!.first().file.readText())
				assertEquals("wav", pack.soundTable!![0][0][1]!!.first().file.extension)
				assertEquals(first.substringAfterLast('/'), pack.soundTable!![0][0][0]!!.first().originalName)
				assertEquals(second.substringAfterLast('/'), pack.soundTable!![0][0][1]!!.first().originalName)
				assertEquals(true, pack.delete())
				assertFalse(moved.exists())
			}
		}
	}

	@Test
	fun caseFallback_usesOriginalFullNamesNotAllocatedStorageNames() {
		val dir = extracted(zip(Charsets.UTF_8, linkedMapOf(
			"info" to packFiles.getValue("info"), "keySound" to "1 1 1 End.wav\n",
			"sounds/end.wav" to "lower", "sounds/END.wav" to "upper")))
		val pack = UniPackFolder(dir).load().loadDetail()
		assertNull(pack.errorDetail)
		assertEquals("upper", pack.soundTable!![0][0][0]!!.first().file.readText())
		assertEquals("END.wav", pack.soundTable!![0][0][0]!!.first().originalName)
	}

	@Test
	fun collidingKeyLedNames_keepBothAnimationsAndTheirOriginalQueueOrder() {
		val dir = extracted(zip(Charsets.UTF_8, linkedMapOf(
			"info" to packFiles.getValue("info"), "keySound" to "",
			"keyLED/1 1 1 1 café" to "on 1 1 auto 5\n", "keyLED/1 1 1 1 cafe\u0301" to "on 1 1 auto 6\n")))
		val pack = UniPackFolder(dir).load().loadDetail()
		assertNull(pack.errorDetail)
		assertEquals(listOf(5, 6), pack.ledAnimationTable!![0][0][0]!!.map {
			(it.ledEvents.first() as com.kimjisub.launchpad.unipack.struct.LedAnimation.LedEvent.On).velocity
		})
	}

	@Test
	fun collidingAutoPlayNames_preserveBothFilesAndPreferTheExactConventionalName() {
		val dir = extracted(zip(Charsets.UTF_8, linkedMapOf(
			"info" to packFiles.getValue("info"), "keySound" to "",
			"autoPlay" to "delay 10\n", "AUTOPLAY" to "delay 20\n")))
		val pack = UniPackFolder(dir).load().loadDetail()
		assertEquals("delay 10\n", (pack as UniPackFolder).autoPlayFile!!.readText())
		assertEquals(true, dir.walkTopDown().filter { it.isFile }.any { it.readText() == "delay 20\n" })
	}

	@Test
	fun ordinaryPack_hasExactlyItsOriginalLayoutIncludingEmptyFolders() {
		val entries = packFiles + linkedMapOf("empty/" to null, "sounds/.unipad-entry-1" to "ordinary")
		val dir = extracted(zip(Charsets.UTF_8, entries))
		assertEquals(entries.keys.map { it.trimEnd('/') }.sorted(), dir.walkTopDown().drop(1)
			.map { it.relativeTo(dir).invariantSeparatorsPath }.toList().sorted())
	}

	@Test
	fun generatedNames_neverOverwriteAnOriginalWithTheSameName() {
		val dir = extracted(zip(Charsets.UTF_8, linkedMapOf(
			"info" to packFiles.getValue("info"),
			"keySound" to "1 1 1 end.wav\n1 1 2 END.wav\n1 1 3 .unipad-entry-1\n",
			"sounds/end.wav" to "lower", "sounds/END.wav" to "upper",
			"sounds/.unipad-entry-1" to "original", "sounds/.unipad-filenames.json" to "user file")))
		val pack = UniPackFolder(dir).load().loadDetail()
		assertNull(pack.errorDetail)
		assertEquals(listOf("lower", "upper", "original"), (0..2).map {
			pack.soundTable!![0][0][it]!!.first().file.readText()
		})
		assertEquals(true, dir.walkTopDown().any { it.isFile && it.readText() == "user file" })
	}

	@Test
	fun aBackupArchiveOfAnInstalledPack_keepsTheOriginalNames() {
		val first = extracted(zip(Charsets.UTF_8, linkedMapOf(
			"info" to packFiles.getValue("info"), "keySound" to "1 1 1 end.wav\n1 1 2 END.wav\n",
			"sounds/end.wav" to "lower", "sounds/END.wav" to "upper")))
		val backup = first.walkTopDown().filter { it.isFile }.associate {
			it.relativeTo(first).invariantSeparatorsPath to it.readText()
		}
		val pack = UniPackFolder(extracted(zip(Charsets.UTF_8, backup))).load().loadDetail()
		assertNull(pack.errorDetail)
		assertEquals("lower", pack.soundTable!![0][0][0]!!.first().file.readText())
		assertEquals("upper", pack.soundTable!![0][0][1]!!.first().file.readText())
	}

	/** An installed pack with a folder, an empty folder, an empty file and a Korean name. */
	private fun installedPack(): File = tmp.newFolder("Pack").also { pack ->
		File(pack, "info").writeText(packFiles.getValue("info")!!)
		File(pack, "keySound").writeText(packFiles.getValue("keySound")!!)
		File(pack, "sounds").mkdir()
		File(pack, "sounds/소리.wav").writeText("sound")
		File(pack, "empty").mkdir()
		File(pack, "autoPlay").writeText("")
	}

	private fun headers(archive: File) = ZipFile(archive).use { zip ->
		zip.fileHeaders.map {
			listOf(it.fileName, it.isDirectory, it.uncompressedSize, it.compressionMethod, it.crc, it.lastModifiedTime)
		}.sortedBy { it[0] as String }
	}

	@Test
	fun aBackupArchive_holdsTheSameEntriesZip4jAddFolderWrote() {
		val pack = installedPack()
		val before = File(tmp.root, "addFolder.zip").also { archive -> ZipFile(archive).use { it.addFolder(pack) } }
		val now = File(tmp.root, "create.zip").also { PackArchive.create(pack, it) }

		assertEquals(headers(before), headers(now))
	}

	@Test
	fun creatingAndExtractingAnArchive_runsTheHookOnceBeforeEachFile() {
		val pack = installedPack()
		val archive = File(tmp.root, "backup.zip")
		var written = 0
		PackArchive.create(pack, archive) { written++ }
		val restored = tmp.newFolder("restored")
		var extracted = 0
		PackArchive.extract(archive, restored) { extracted++ }

		assertEquals(4, written)
		assertEquals(4, extracted)
		fun files(dir: File) = dir.walkTopDown().drop(1).associate {
			it.relativeTo(dir).invariantSeparatorsPath to (if (it.isFile) it.readText() else null)
		}
		assertEquals(files(pack), files(File(restored, "Pack")))
	}

	/**
	 * A backup ZIP is also opened by tools that read it front to back (Java's ZipInputStream,
	 * Info-ZIP unzip), which trust each entry's local header instead of the closing directory.
	 */
	@Test
	fun aBackupArchive_readsFrontToBack() {
		val pack = installedPack()
		val archive = File(tmp.root, "backup.zip").also { PackArchive.create(pack, it) }

		val read = linkedMapOf<String, String?>()
		ZipInputStream(archive.inputStream()).use { zip ->
			while (true) {
				val entry = zip.nextEntry ?: break
				read[entry.name] = if (entry.isDirectory) null else zip.readBytes().decodeToString()
			}
		}
		val expected = pack.walkTopDown().associate {
			val name = "Pack/" + it.relativeTo(pack).invariantSeparatorsPath
			(if (it.isDirectory) name.trimEnd('/') + "/" else name) to (if (it.isFile) it.readText() else null)
		}
		assertEquals(expected, read.toMap())
	}

	@Test
	fun collidingPackDirectories_areNotMistakenForOneWrappedPack() {
		val archive = zip(Charsets.UTF_8, linkedMapOf(
			"Pack/info" to packFiles.getValue("info"), "Pack/keySound" to "",
			"pack/info" to packFiles.getValue("info"), "pack/keySound" to ""))
		// Two packs whose folder names differ only in case are still two packs.
		assertThrows(PackArchive.MultiplePacksException::class.java) { extracted(archive) }
	}

	@Test
	fun caseDistinctSoundsDirectories_areBothSearchedByTheirOriginalPaths() {
		val dir = extracted(zip(Charsets.UTF_8, linkedMapOf(
			"info" to packFiles.getValue("info"), "keySound" to "1 1 1 end.wav\n1 1 2 END.wav\n",
			"sounds/end.wav" to "lower", "SOUNDS/END.wav" to "upper")))
		val pack = UniPackFolder(dir).load().loadDetail()
		assertNull(pack.errorDetail)
		assertEquals("lower", pack.soundTable!![0][0][0]!!.first().file.readText())
		assertEquals("upper", pack.soundTable!![0][0][1]!!.first().file.readText())
	}

	@Test
	fun unicodePathExtraField_preservesTheWrittenName() {
		val dir = extracted(unicodePathArchive("sounds/caf\u00e9.wav"))
		assertEquals("sound", File(dir, "sounds/caf\u00e9.wav").readText())
		assertFalse(File(dir, "sounds/legacy.wav").exists())
	}

	@Test
	fun unicodePathExtraField_namesTheSoundOfAnEntryWithTheUtf8Flag() {
		val archive = unicodePathArchive("sounds/caf\u00e9.wav", utf8Flag = true)
		assertEquals(true, ZipFile(archive).use { it.fileHeaders.single().isFileNameUTF8Encoded })
		val dir = extracted(archive)
		assertFalse(File(dir, "sounds/legacy.wav").exists())
		File(dir, "info").writeText(packFiles.getValue("info")!!)
		File(dir, "keySound").writeText("1 1 1 caf\u00e9.wav\n")
		val pack = UniPackFolder(dir).load().loadDetail()
		assertNull(pack.errorDetail)
		assertEquals("sound", pack.soundTable!![0][0][0]!!.first().file.readText())
	}

	@Test
	fun invalidUnicodePathChecksum_usesTheOriginalName() {
		for (utf8Flag in listOf(false, true)) {
			val archive = unicodePathArchive("sounds/other.wav", validChecksum = false, utf8Flag = utf8Flag)
			assertEquals("sound", File(extracted(archive), "sounds/legacy.wav").readText())
		}
	}

	@Test
	fun unicodePathThatIsNotUtf8_usesTheOriginalName() {
		val name = "sounds/caf\u00e9.wav".toByteArray(Charsets.ISO_8859_1)
		for (utf8Flag in listOf(false, true)) {
			val archive = unicodePathArchive(name, utf8Flag = utf8Flag)
			assertEquals("sound", File(extracted(archive), "sounds/legacy.wav").readText())
		}
	}

	@Test
	fun unicodePathThatNamesNoFile_usesTheOriginalName() {
		for (name in listOf("", "/", "./", "sounds/a\u0000.wav")) for (utf8Flag in listOf(false, true)) {
			val archive = unicodePathArchive(name, utf8Flag = utf8Flag)
			assertEquals("sound", File(extracted(archive), "sounds/legacy.wav").readText())
		}
	}

	@Test
	fun unknownUnicodePathVersion_usesTheOriginalName() {
		assertEquals("sound", File(extracted(unicodePathArchive("sounds/other.wav", version = 2)), "sounds/legacy.wav").readText())
	}

	@Test
	fun unicodePathOutsideTheFolder_isRefused() {
		for (utf8Flag in listOf(false, true)) {
			assertThrows(Exception::class.java) { extracted(unicodePathArchive("../escaped", utf8Flag = utf8Flag)) }
		}
	}

	@Test
	fun entriesStoredUnderOneName_eachKeepTheirOwnSound() {
		for (utf8Flag in listOf(false, true)) {
			val archive = sharedNameArchive(listOf("sounds/first.wav", "sounds/second.wav"), utf8Flag)
			assertEquals(listOf(SHARED_NAME, SHARED_NAME), ZipFile(archive).use { zip -> zip.fileHeaders.map { it.fileName } })
			val dir = extracted(archive)
			File(dir, "info").writeText(packFiles.getValue("info")!!)
			File(dir, "keySound").writeText("1 1 1 first.wav\n1 1 2 second.wav\n")
			val pack = UniPackFolder(dir).load().loadDetail()
			assertNull(pack.errorDetail)
			assertEquals("first=AAA second=BBB", (0..1).joinToString(" ") {
				val file = pack.soundTable!![0][0][it]!!.first().file
				"${file.nameWithoutExtension}=${file.readText()}"
			})
		}
	}

	/** Nothing tells such entries apart, so one file is left: the last, as unzip tools that overwrite leave. */
	@Test
	fun entriesWithNothingButOneName_leaveTheLast() {
		val dir = extracted(sharedNameArchive(unicodePaths = null, utf8Flag = true))
		assertEquals(mapOf("x.wav" to "BBB"), File(dir, "sounds").listFiles()!!.associate { it.name to it.readText() })
	}

	@Test
	fun extractedFiles_keepTheirModificationTime() {
		// ZIP keeps local time in steps of two seconds.
		val time = LocalDateTime.of(2015, 3, 4, 5, 6, 8).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
		val archive = tmp.newFile()
		ZipOutputStream(archive.outputStream()).use { zip ->
			zip.putNextEntry(ZipEntry("info").apply { this.time = time })
			zip.write("title=Pack".toByteArray())
			zip.closeEntry()
		}
		assertEquals(time, File(extracted(archive), "info").lastModified())
	}

	@Test
	fun anEntryWhoseDataDoesNotMatchItsChecksum_isRefusedAndLeavesNoFile() {
		val bytes = storedArchive("original")
		assertEquals(1, replaceAll(bytes, "original", "0riginal"))
		assertEquals(ZipException.Type.CHECKSUM_MISMATCH, assertCorrupt(bytes).type)
	}

	@Test
	fun anEntryWhoseCompressedDataIsDamaged_isRefusedAndLeavesNoFile() {
		val bytes = zip(Charsets.UTF_8, linkedMapOf("first.wav" to "first", "second.wav" to "second".repeat(100))).readBytes()
		val body = String(bytes, Charsets.ISO_8859_1).indexOf("second.wav") + "second.wav".length
		bytes[body] = 0xFF.toByte() // A deflate block of the reserved type.
		assertCorrupt(bytes)
	}

	/** The closing directory points at an entry of another name, so whose data it is cannot be known. */
	@Test
	fun anEntryWhoseTwoHeadersDisagreeOnItsName_isRefused() {
		val bytes = storedArchive("second")
		val local = String(bytes, Charsets.ISO_8859_1).indexOf("second.wav")
		"SECOND.wav".toByteArray().copyInto(bytes, local)
		assertCorrupt(bytes)
	}

	@Test
	fun cp949NamesWithoutTheUtf8Flag_areReadAsCp949() {
		assertKoreanSoundFound(extracted(zip(cp949, packFiles)))
	}

	@Test
	fun utf8NamesWithTheUtf8Flag_areReadAsUtf8() {
		assertKoreanSoundFound(extracted(zip(Charsets.UTF_8, packFiles)))
	}

	@Test
	fun utf8NamesWithoutTheUtf8Flag_areReadAsUtf8() {
		assertKoreanSoundFound(extracted(zip(Charsets.UTF_8, packFiles, utf8Flag = false)))
	}

	@Test
	fun asciiNamesAndFolders_extractAsBefore() {
		val dir = extracted(zip(Charsets.UTF_8, mapOf("./" to null, "Pack/" to null, "Pack/info" to "title=Pack", "Pack/empty/" to null)))

		assertEquals("title=Pack", File(dir, "Pack/info").readText())
		assertEquals(true, File(dir, "Pack/empty").isDirectory)
	}

	@Test
	fun anEntryOutsideTheFolder_isRefused() {
		val parent = tmp.newFolder()
		val destination = File(parent, "staged").apply { mkdirs() }

		assertThrows(Exception::class.java) {
			PackArchive.extract(zip(Charsets.UTF_8, mapOf("../escaped" to "x")), destination)
		}
		assertFalse(File(parent, "escaped").exists())
	}

	@Test
	fun aFolderEntryOutsideTheFolder_isRefused() {
		val parent = tmp.newFolder()
		val destination = File(parent, "staged").apply { mkdirs() }

		assertThrows(Exception::class.java) {
			PackArchive.extract(zip(Charsets.UTF_8, mapOf("../escaped/" to null)), destination)
		}
		assertFalse(File(parent, "escaped").exists())
	}

	private companion object {
		const val SHARED_NAME = "sounds/x.wav"
	}
}
