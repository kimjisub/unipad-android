package com.kimjisub.launchpad.manager

import com.kimjisub.launchpad.unipack.UniPackFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Legacy ZIP writers prefix every entry with a separator, including the wrapping pack folder. */
class PackArchivePathTest {
	@get:Rule
	val tmp = TemporaryFolder()

	private fun archive(entries: Map<String, String?>): File = tmp.newFile().apply {
		ZipOutputStream(outputStream()).use { zip ->
			for ((name, text) in entries) {
				zip.putNextEntry(ZipEntry(name))
				text?.let { zip.write(it.toByteArray()) }
				zip.closeEntry()
			}
		}
	}

	private fun checkPack(prefix: String, separator: String = "/", folder: String = "Pack") {
		val entries = linkedMapOf(
			"$folder/" to null,
			"$folder/info" to "title=Legacy\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=1\n",
			"$folder/keySound" to "1 1 1 sound.wav\n",
			"$folder/sounds/" to null,
			"$folder/sounds/sound.wav" to "sound",
		)
		val dir = tmp.newFolder()
		PackArchive.extract(archive(entries.mapKeys { prefix + it.key.replace("/", separator) }), dir)
		FileManager.removeDoubleFolder(dir.path)
		val pack = UniPackFolder(dir).load().loadDetail()
		assertNull(pack.errorDetail)
		assertEquals("Legacy", pack.title)
		assertEquals(1, pack.soundCount)
		assertEquals("sound", pack.soundGet(0, 0, 0)!!.file.readText())
		assertEquals(setOf("info", "keySound", "sounds"), dir.list()!!.toSet())
	}

	@Test fun leadingSlashesImportAsRelativePackPaths() = checkPack("/")
	@Test fun repeatedLeadingSlashesImportAsRelativePackPaths() = checkPack("///")
	@Test fun leadingBackslashesImportAsRelativePackPaths() = checkPack("\\", "\\")
	@Test fun aColonIsAnOrdinaryAndroidFileName() = checkPack("", folder = "a:b")

	@Test
	fun unwrappingDropsMacMetadataEvenWhenItsStoredNameIsAnAlias() {
		val dir = tmp.newFolder()
		PackArchive.extract(archive(linkedMapOf(
			"__macosx/readme" to "unused",
			"__MACOSX/._info" to "metadata",
			"Pack/info" to "title=Pack",
			"Pack/keySound" to "",
		)), dir)
		FileManager.removeDoubleFolder(dir.path)
		assertEquals(setOf("info", "keySound"), dir.list()!!.toSet())
	}

	@Test
	fun leadingSeparatorsDoNotPermitTraversalOutsideTheDestination() {
		for (path in listOf("/../escaped", "\\..\\escaped", "///Pack/../../escaped")) {
			val parent = tmp.newFolder()
			assertThrows(Exception::class.java) {
				PackArchive.extract(archive(mapOf(path to "outside")), File(parent, "staged"))
			}
			assertFalse(File(parent, "escaped").exists())
		}
	}
}
