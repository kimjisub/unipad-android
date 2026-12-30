package com.kimjisub.launchpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The pack editor's words are in every language the app ships, with the same numbers in them. */
class PackEditStringsTest {
	private val resDir = File("src/main/res")
	private val folders = resDir.listFiles { f -> File(f, "strings.xml").exists() }!!.map { it.name }.sorted()

	private fun texts(folder: String, tag: String): Map<String, String> {
		val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
			.parse(File(resDir, "$folder/pack_edit_strings.xml")).getElementsByTagName(tag)
		return (0 until nodes.length).map(nodes::item)
			.filter { it.attributes.getNamedItem("translatable")?.nodeValue != "false" }
			.associate { it.attributes.getNamedItem("name").nodeValue to it.textContent }
	}

	private fun numbers(text: String) = Regex("%[0-9]\\$[ds]").findAll(text).map { it.value }.toSet()

	@Test
	fun everyLanguageHasEveryWordWithItsNumbers() {
		assertEquals(18, folders.size)
		for (tag in listOf("string", "plurals")) {
			val english = texts("values", tag)
			for (folder in folders) {
				val local = texts(folder, tag)
				assertEquals(folder, english.keys, local.keys)
				for ((name, text) in local) {
					assertTrue("$folder: $name is empty", text.isNotBlank())
					assertEquals("$folder: $name", numbers(english.getValue(name)), numbers(text))
				}
			}
		}
	}

	@Test
	fun noLanguageWasLeftInEnglish() {
		val english = texts("values", "string")
		for (folder in folders - "values") {
			val same = texts(folder, "string").filter { (name, text) -> text == english[name] && text.any(Char::isLetter) && name !in SAME_WORDS }
			assertTrue("$folder: ${same.keys}", same.isEmpty())
		}
	}

	private companion object {
		/** Names of parts and units that some languages share with English. */
		val SAME_WORDS = setOf("pack_edit_pad", "pack_edit_seconds", "pack_edit_tab_sound", "pack_edit_repeat_times", "pack_edit_open", "pack_edit_logo")
	}
}
