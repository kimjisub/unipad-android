package com.kimjisub.launchpad.unipack

import com.kimjisub.launchpad.manager.PackArchive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A root entry of the wrong kind never replaces a usable one spelled differently. */
class UniPackFolderRootEntryKindTest {
	@get:Rule val tmp = TemporaryFolder()

	private fun installed(entries: Map<String, String>): File {
		val archive = tmp.newFile().apply {
			outputStream().use { out ->
				ZipOutputStream(out).use { zip ->
					for ((name, text) in entries) {
						zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
					}
				}
			}
		}
		return tmp.newFolder().also { PackArchive.extract(archive, it) }
	}

	private val info = "title=Pack\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=1\n"

	@Test fun aKeyLedFileDoesNotHideAKeyledFolder() {
		val pack = UniPackFolder(installed(linkedMapOf("info" to info, "keySound" to "",
			"keyled/1 1 1 1" to "on 1 1 auto 5\n", "keyLED" to "not a folder"))).load().loadDetail()
		assertNull(pack.errorDetail)
		assertEquals(true, pack.keyLedExist)
		assertEquals(1, pack.ledAnimationTable!![0][0][0]!!.size)
	}

	@Test fun conventionalFoldersDoNotHideFilesSpelledDifferently() {
		val pack = UniPackFolder(installed(linkedMapOf(
			"INFO" to info, "info/readme" to "",
			"KEYSOUND" to "", "keySound/readme" to "",
			"AUTOPLAY" to "delay 10\n", "autoPlay/readme" to "")))
		pack.load().loadDetail()
		assertNull(pack.errorDetail)
		assertEquals("Pack", pack.title)
		assertEquals("delay 10\n", pack.autoPlayFile!!.readText())
	}
}
