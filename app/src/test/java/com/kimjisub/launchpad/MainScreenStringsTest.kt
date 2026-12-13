package com.kimjisub.launchpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The main screen's names for its icons are in every language the app ships, and say "LED" as it is written. */
class MainScreenStringsTest {

	private val resDir = File("src/main/res")

	private fun strings(folder: String): Map<String, String> {
		val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
			.parse(File(resDir, "$folder/strings.xml")).getElementsByTagName("string")
		return (0 until nodes.length).associate { i ->
			val node = nodes.item(i)
			node.attributes.getNamedItem("name").nodeValue to node.textContent
		}
	}

	private fun folders() = listOf("values") + resDir.listFiles { f -> f.name.startsWith("values-") && File(f, "strings.xml").exists() }!!
		.map { it.name }.sorted()

	@Test
	fun theAppShipsEighteenLanguages() {
		assertEquals(folders().toString(), 18, folders().size)
	}

	@Test
	fun everyLanguageNamesTheMainScreenIcons() {
		val problems = folders().flatMap { folder ->
			val local = strings(folder)
			STRINGS.mapNotNull { key -> if (local[key].isNullOrBlank()) "$folder: $key missing" else null }
		}
		assertTrue(problems.joinToString("\n"), problems.isEmpty())
	}

	@Test
	fun ledIsWrittenInCapitals() {
		val problems = folders().flatMap { folder ->
			val local = strings(folder)
			listOf("led", "MPP_ledEvents").mapNotNull { key ->
				local[key]?.takeIf { Regex("\\bLed\\b").containsMatchIn(it) }?.let { "$folder: $key is '$it'" }
			}
		}
		assertTrue(problems.joinToString("\n"), problems.isEmpty())
	}

	private companion object {
		/** What the rail, the rows and the information panel say for their icons and facts. */
		val STRINGS = listOf(
			"cd_more", "cd_delete", "cd_bookmark", "cd_youtube", "cd_website", "cd_logo",
			"transfer_search", "sort_order", "sort_ascending", "sort_descending", "store", "import_unipack", "setting",
			"led", "autoPlay", "unipack_play", "preview_name", "preview_playing", "preview_stopped",
			"MTP_count", "MTP_size", "MPT_playCount",
			"MPP_padSize", "MPP_chain", "MPP_soundFiles", "MPP_ledEvents", "MPP_playCount", "MPP_lastPlayed",
			"MPP_fileSize", "MPP_downloadedDate",
		)
	}
}
