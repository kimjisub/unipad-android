package com.kimjisub.launchpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The pack delete, delete failure and storage access dialogs say what they do in their title and
 * buttons in every language the app ships, and the sentences they replaced are gone from all of them.
 */
class ConfirmDialogStringsTest {

	private val resDir = File("src/main/res")

	private fun strings(folder: String): Map<String, String> {
		val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
			.parse(File(resDir, "$folder/strings.xml")).getElementsByTagName("string")
		return (0 until nodes.length).associate { i ->
			val node = nodes.item(i)
			node.attributes.getNamedItem("name").nodeValue to node.textContent
		}
	}

	private val folders = listOf("values") + resDir.listFiles { f -> f.name.startsWith("values-") && File(f, "strings.xml").exists() }!!
		.map { it.name }.sorted()

	@Test
	fun everyLanguageHasTheDialogTitlesAndButtons() {
		assertEquals(folders.toString(), 18, folders.size)
		val problems = folders.flatMap { folder ->
			val local = strings(folder)
			NEW.mapNotNull { key -> if (local[key].isNullOrBlank()) "$folder: $key missing" else null } +
				listOfNotNull(local["deletePackTitle"]?.takeUnless { "%1\$s" in it }?.let { "$folder: deletePackTitle does not name the pack: $it" })
		}
		assertTrue(problems.joinToString("\n"), problems.isEmpty())
	}

	@Test
	fun theReplacedSentencesAreGoneFromEveryLanguage() {
		val problems = folders.flatMap { folder ->
			val local = strings(folder)
			REMOVED.filter { it in local }.map { "$folder: $it still there" }
		}
		assertTrue(problems.joinToString("\n"), problems.isEmpty())
	}

	private companion object {
		val NEW = listOf(
			"deletePackTitle", "delete", "cancel",
			"deleteFailed", "update_retry", "update_close",
			"doYouWantToRestartApp", "restart",
			"storagePermissionTitle", "openSettings", "update_later",
		)
		val REMOVED = listOf("doYouWantToDeleteUniPack", "requireRestart", "permissionRequire", "permissionDenied")
	}
}
