package com.kimjisub.launchpad.folders

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

/** Folder names against folder-cases.json, the expected values every UniPad app checks. */
class FolderNamesTest {

	private val cases = Json.parseToJsonElement(resource("folder-cases.json")).jsonObject
	private val locale = Locale.getDefault()

	private fun resource(name: String) = javaClass.getResource("/pack-folders/$name")!!.readText()

	private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

	// Turkish changes letter case in its own way; names must not follow the phone's language.
	@Before
	fun turkishPhone() = Locale.setDefault(Locale.forLanguageTag("tr"))

	@After
	fun restoreLocale() = Locale.setDefault(locale)

	@Test
	fun namesAreAcceptedStoredAndCountedAsTheSharedCasesSay() {
		val names = cases.getValue("names").jsonArray.map { it.jsonObject }
		assertTrue(names.size >= 20)
		names.forEach { case ->
			val checked = FolderNames.check(case.text("input"))
			val label = case.text("name")
			if (case.getValue("valid").jsonPrimitive.boolean) {
				assertEquals(label, FolderNames.Checked.Valid(case.text("stored")), checked)
				assertEquals(label, case.getValue("graphemes").jsonPrimitive.int, Graphemes.count(case.text("stored")))
			} else {
				assertEquals(label, case.text("reason"), (checked as FolderNames.Checked.Invalid).problem.name.lowercase(Locale.ROOT))
			}
		}
	}

	@Test
	fun sameNamesAreToldAsTheSharedCasesSay() {
		cases.getValue("sameName").jsonArray.map { it.jsonObject }.forEach { case ->
			val a = case.text("a")
			val b = case.text("b")
			assertEquals("$a / $b", case.getValue("same").jsonPrimitive.boolean, FolderNames.same(a, b))
		}
	}

	@Test
	fun aRestoredFolderTakesTheNameTheSharedCasesSay() {
		cases.getValue("undoName").jsonArray.map { it.jsonObject }.forEach { case ->
			val taken = case.getValue("taken").jsonArray.map { it.jsonPrimitive.content }
			val restored = FolderNames.free(case.text("original"), taken)
			assertEquals(case.text("restored"), restored)
			assertTrue(Graphemes.count(restored) <= FolderNames.MAX_LENGTH)
		}
	}

	@Test
	fun aSuffixOfTwoDigitsStillFits() {
		val original = "가".repeat(40)
		val taken = listOf(original) + (2..9).map { "가".repeat(36) + " ($it)" }
		assertEquals("가".repeat(35) + " (10)", FolderNames.free(original, taken))
	}

	@Test
	fun charactersAreCountedAsUnicode15_1Says() {
		val lines = resource("grapheme-break-15.1.txt").lines().filter { it.isNotBlank() && !it.startsWith("#") }
		assertEquals(1187, lines.size)
		lines.forEach { line ->
			val text = StringBuilder()
			val expected = mutableListOf<Int>()
			line.split(' ').forEach { token ->
				when (token) {
					"÷" -> expected += text.length
					"×" -> Unit
					else -> text.appendCodePoint(token.toInt(16))
				}
			}
			assertEquals(line, expected.drop(1), Graphemes.ends(text.toString()))
		}
	}

	@Test
	fun theFieldKeepsFortyCharactersAndNoControlCharacters() {
		val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
		assertEquals(family.repeat(40), FolderNames.typed(family.repeat(41)))
		assertEquals("a b c", FolderNames.typed("a\nb\tc"))
		assertEquals("  " + "a".repeat(40) + " ", FolderNames.typed("  " + "a".repeat(40) + " "))
	}
}
