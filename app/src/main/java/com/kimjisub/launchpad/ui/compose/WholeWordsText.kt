package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Constraints

/** Lines break between phrases where the system's rules for the language can tell them apart. */
internal val phraseLineBreak = LineBreak.Paragraph.copy(wordBreak = LineBreak.WordBreak.Phrase)

/**
 * A [Text] whose Korean words are never divided between two lines. [phraseLineBreak] asks the system
 * for that, but Android 13 accepts the request without following it for Korean and earlier versions
 * do not know it, so in the Korean app the spaces before the words it would divide become line
 * breaks. Other languages are left to the system, and so is a word wider than a whole line.
 *
 * [modifier] lays the text out; [textModifier] carries its semantics.
 */
@Composable
internal fun WholeWordsText(
	text: String,
	modifier: Modifier = Modifier,
	textModifier: Modifier = Modifier,
	color: Color = Color.Unspecified,
	style: TextStyle,
) {
	val phraseStyle = style.copy(lineBreak = phraseLineBreak)
	if (LocalConfiguration.current.locales[0].language != "ko") {
		Text(text, modifier.then(textModifier), color = color, style = phraseStyle)
		return
	}
	BoxWithConstraints(modifier, propagateMinConstraints = true) {
		val measurer = rememberTextMeasurer()
		val shown = remember(text, phraseStyle, measurer, constraints.maxWidth) {
			keepHangulWordsWhole(text) { candidate ->
				val layout = measurer.measure(candidate, phraseStyle, constraints = Constraints(maxWidth = constraints.maxWidth))
				List(layout.lineCount) { layout.getLineEnd(it) }
			}
		}
		// Screen readers and searches get the sentence as written, without the added line breaks.
		Text(shown, textModifier.semantics { this.text = AnnotatedString(text) }, color = color, style = phraseStyle)
	}
}

/**
 * [text] with the spaces before the Hangul words its lines would divide turned into line breaks, so
 * every character keeps its place. [lineEnds] gives where each line of a text ends.
 */
internal fun keepHangulWordsWhole(text: String, lineEnds: (String) -> List<Int>): String {
	var shown = text
	while (true) {
		val space = spaceBeforeDividedWord(shown, lineEnds(shown)) ?: return shown
		shown = shown.replaceRange(space, space + 1, "\n")
	}
}

private fun spaceBeforeDividedWord(text: String, lineEnds: List<Int>): Int? {
	var lineStart = 0
	for (end in lineEnds) {
		if (end in 1..text.lastIndex && !text[end - 1].isWhitespace() && !text[end].isWhitespace()) {
			val wordStart = (end downTo 1).firstOrNull { text[it - 1].isWhitespace() } ?: 0
			val wordEnd = (end..text.lastIndex).firstOrNull { text[it].isWhitespace() } ?: text.length
			// A word that starts its line is wider than the line.
			if (wordStart > lineStart && text.substring(wordStart, wordEnd).any(::isHangul)) return wordStart - 1
		}
		lineStart = end
	}
	return null
}

private fun isHangul(char: Char) = Character.UnicodeScript.of(char.code) == Character.UnicodeScript.HANGUL
