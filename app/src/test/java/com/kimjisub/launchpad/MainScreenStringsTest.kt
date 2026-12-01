package com.kimjisub.launchpad

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The main screen's heading, side panel and pack actions are read in every language the app ships. */
class MainScreenStringsTest {

	private val resDir = File("src/main/res")

	private fun document(folder: String) =
		DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(resDir, "$folder/strings.xml"))

	private fun strings(folder: String): Map<String, String> {
		val nodes = document(folder).getElementsByTagName("string")
		return (0 until nodes.length).associate { i ->
			val node = nodes.item(i)
			node.attributes.getNamedItem("name").nodeValue to node.textContent
		}
	}

	private fun plurals(folder: String): Map<String, Map<String, String>> {
		val nodes = document(folder).getElementsByTagName("plurals")
		return (0 until nodes.length).associate { i ->
			val node = nodes.item(i) as Element
			val items = node.getElementsByTagName("item")
			node.getAttribute("name") to (0 until items.length).associate { j ->
				val item = items.item(j) as Element
				item.getAttribute("quantity") to item.textContent
			}
		}
	}

	private fun placeholders(text: String) = PLACEHOLDER.findAll(text).map { it.value }.sorted().toList()

	private fun folders() = listOf("values") + resDir.listFiles { f -> f.name.startsWith("values-") && File(f, "strings.xml").exists() }!!
		.map { it.name }.sorted()

	@Test
	fun everyLanguageHasTheMainScreenWordsWithTheSamePlaceholders() {
		val english = strings("values")
		val problems = folders().flatMap { folder ->
			val local = strings(folder)
			STRINGS.mapNotNull { key ->
				val text = local[key]
				when {
					text.isNullOrBlank() -> "$folder: $key missing"
					placeholders(text) != placeholders(english.getValue(key)) ->
						"$folder: $key has ${placeholders(text)}, English has ${placeholders(english.getValue(key))}"
					else -> null
				}
			}
		}
		assertTrue(problems.joinToString("\n"), problems.isEmpty())
	}

	@Test
	fun everyLanguageCountsPacksAndPlays() {
		val problems = folders().flatMap { folder ->
			val local = plurals(folder)
			PLURALS.mapNotNull { key ->
				val forms = local[key]
				when {
					forms == null -> "$folder: $key missing"
					"other" !in forms -> "$folder: $key has no 'other' form"
					forms.values.any { "%d" !in it } -> "$folder: $key has a form without its number"
					else -> null
				}
			}
		}
		assertTrue(problems.joinToString("\n"), problems.isEmpty())
	}

	private companion object {
		val PLACEHOLDER = Regex("%\\d+\\$[sd]")
		val STRINGS = listOf(
			"main_heading", "main_hint_pick", "main_hint_selected", "main_play_pack", "main_sort", "main_import",
			"main_library_eyebrow", "main_library_info", "main_library", "main_selected_eyebrow", "main_pack_manage",
			"main_pack_info", "main_close",
		)
		val PLURALS = listOf("main_library_packs", "main_library_plays")
	}
}
