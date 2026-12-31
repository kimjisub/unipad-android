package com.kimjisub.launchpad.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The guide's bubble takes a place only where the widest piece of its words a line may not break inside fits.
 * Each language's own line-break rules decide those pieces, so a language written without spaces
 * is not measured as one unbreakable sentence.
 */
class GuideLineBreakTest {

	private fun strings(folder: String): Map<String, String> {
		val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$folder/strings.xml"))
		val nodes = doc.getElementsByTagName("string")
		return (0 until nodes.length).associate { i ->
			nodes.item(i).attributes.getNamedItem("name").nodeValue to nodes.item(i).textContent
		}
	}

	private fun tipStrings(folder: String) = strings(folder).filterKeys { it in TIP_KEYS }.values.also {
		assertEquals(folder, TIP_KEYS.size, it.size)
	}

	@Test fun japaneseAndChineseMayBreakBetweenCharacters() {
		for ((folder, locale) in listOf("values-ja" to Locale.JAPANESE, "values-zh-rCN" to Locale.SIMPLIFIED_CHINESE)) {
			for (text in tipStrings(folder)) {
				val pieces = unbreakablePieces(text, locale)
				assertEquals("$folder: pieces put together give the text back", text, pieces.joinToString(""))
				assertTrue("$folder: \"$text\" kept a piece of more than 3 characters: $pieces", pieces.all { it.trimEnd().length <= 3 })
			}
		}
	}

	@Test fun koreanWordsStayWhole() {
		for (text in tipStrings("values-ko")) {
			assertEquals(text, text.split(' '), unbreakablePieces(text, Locale.KOREAN).map { it.trimEnd() })
		}
	}

	@Test fun englishBreaksAtSpaces() {
		for (text in tipStrings("values")) {
			assertEquals(text, text.split(' '), unbreakablePieces(text, Locale.ENGLISH).map { it.trimEnd() })
		}
	}

	@Test fun thaiBreaksBetweenWordsWithoutSpaces() {
		val title = strings("values-th").getValue("first_play_coach_title_ring")
		assertTrue("\"$title\" is not one unbreakable piece", unbreakablePieces(title, Locale.forLanguageTag("th")).size > 1)
	}

	private companion object {
		val TIP_KEYS = setOf(
			"first_play_coach_title_ring",
			"first_play_coach_title_any",
			"first_play_phrase_hint",
			"first_play_store_open",
			"first_play_store_title",
			"first_play_store_get",
			"first_play_store_play",
			"first_play_tour_press",
			"first_play_tour_trace",
			"first_play_tour_library",
		)
	}
}
