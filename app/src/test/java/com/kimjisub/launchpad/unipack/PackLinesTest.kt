package com.kimjisub.launchpad.unipack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Lines are read without a regex, and must mean what the patterns they replaced said. */
class PackLinesTest {
	private val integer = Regex("[+-]?[0-9]+")

	@Test
	fun everyCharacter_separatesTokensAsThePatternDoes() {
		val different = (Char.MIN_VALUE..Char.MAX_VALUE).filter { isTokenGap(it) != TOKEN_SPLIT.matches(it.toString()) }
		assertTrue(different.joinToString { "U+%04X".format(it.code) }, different.isEmpty())
	}

	@Test
	fun tokens_areThoseOfThePattern() {
		val written = listOf("", " ", "o", "o 1 1 ff0000", " o 1", "o 1 ", "\t o  1\u00A0\u30001 \t", "\uFEFFo 1", "o\u200B1", "\uD83D\uDE00 1")
		val random = Random(1)
		val alphabet = "ofdc1239+-*la \t\u000B\u0085\u00A0\u2003\u2028\u3000\uFEFF\u200B\uAC00\uD83D\uDE00"
		val made = List(20_000) { String(CharArray(random.nextInt(14)) { alphabet[random.nextInt(alphabet.length)] }) }
		for (line in written + made) assertEquals(line.map { it.code }.toString(), line.split(TOKEN_SPLIT), line.splitTokens())
	}

	@Test
	fun numbers_areThoseOfThePattern() {
		val written = listOf(
			"", "+", "-", "0", "-0", "+7", "007", "--1", "+-1", "1-", "1.0", "1e3", "0x1", " 1", "1 ", "\u0661", "\uFF11",
			"2147483647", "2147483648", "-2147483648", "-2147483649", "99999999999999999999",
		)
		for (token in written) {
			assertEquals(token, if (integer.matches(token)) token.toIntOrNull() else null, packIntOrNull(token))
		}
		assertThrows(NumberFormatException::class.java) { packInt("\u0661") }
	}
}
