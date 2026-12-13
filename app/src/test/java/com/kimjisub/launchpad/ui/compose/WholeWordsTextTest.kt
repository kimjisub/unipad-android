package com.kimjisub.launchpad.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Test

class WholeWordsTextTest {

	/** Lines of [width] characters that divide words anywhere, as Android does for Korean before phrase breaks. */
	private fun anywhere(width: Int): (String) -> List<Int> = { text ->
		val ends = mutableListOf<Int>()
		var start = 0
		while (start < text.length) {
			val newline = text.indexOf('\n', start)
			var end = minOf(start + width, text.length)
			if (newline in start until end) end = newline + 1
			// A space at the end of a line hangs past it.
			else while (end < text.length && text[end] == ' ') end++
			ends += end
			start = end
		}
		ends
	}

	@Test fun aDividedKoreanWordMovesToTheNextLine() {
		assertEquals("휴대폰\n단자에\n맞는", keepHangulWordsWhole("휴대폰 단자에 맞는", anywhere(5)))
	}

	@Test fun wordsTheLinesKeepWholeAreLeftAlone() {
		assertEquals("불이 안 켜지면", keepHangulWordsWhole("불이 안 켜지면", anywhere(20)))
		assertEquals("휴대폰 단자에", keepHangulWordsWhole("휴대폰 단자에", anywhere(3)))
	}

	@Test fun aKoreanEndingStaysWithItsLatinWordAndBracket() {
		assertEquals("폰이\nOTG(외부", keepHangulWordsWhole("폰이 OTG(외부", anywhere(7)))
		assertEquals("쓸\n연결)를", keepHangulWordsWhole("쓸 연결)를", anywhere(5)))
	}

	@Test fun writtenLineBreaksStay() {
		assertEquals("케이블\n다른\n케이블로", keepHangulWordsWhole("케이블\n다른 케이블로", anywhere(5)))
	}

	@Test fun aWordWiderThanTheLineStartsItsOwnLineAndIsDividedThere() {
		assertEquals("내\n런치패드프로에서", keepHangulWordsWhole("내 런치패드프로에서", anywhere(4)))
		assertEquals("런치패드프로에서", keepHangulWordsWhole("런치패드프로에서", anywhere(4)))
	}

	@Test fun wordsWithoutHangulKeepTheSystemsLines() {
		assertEquals("Pro long-name", keepHangulWordsWhole("Pro long-name", anywhere(9)))
		assertEquals("円 日本語文字", keepHangulWordsWhole("円 日本語文字", anywhere(4)))
	}

	@Test fun emptyAndBlankTextsAreLeftAlone() {
		assertEquals("", keepHangulWordsWhole("", anywhere(4)))
		assertEquals("   ", keepHangulWordsWhole("   ", anywhere(1)))
	}
}
