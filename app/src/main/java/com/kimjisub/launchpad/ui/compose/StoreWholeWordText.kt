package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/** Text that wraps between words only: where its longest word is wider than the room, it is drawn just small enough to fit. */
@Composable
internal fun StoreWholeWordText(
	text: String,
	color: Color,
	fontSize: TextUnit,
	modifier: Modifier = Modifier,
	lineHeight: TextUnit = TextUnit.Unspecified,
	letterSpacing: TextUnit = TextUnit.Unspecified,
	fontWeight: FontWeight? = null,
	textAlign: TextAlign? = null,
) {
	val style = LocalTextStyle.current.merge(
		color = color,
		fontSize = fontSize,
		lineHeight = lineHeight,
		letterSpacing = letterSpacing,
		fontWeight = fontWeight,
		textAlign = textAlign ?: TextAlign.Unspecified,
	)
	val measurer = rememberTextMeasurer()
	// These languages normally wrap within unspaced text; keep their existing line-breaking rules.
	val preserveWords = LocalConfiguration.current.locales[0].language !in setOf("ja", "zh", "th", "my")
	BoxWithConstraints {
		// Text is not drawn smaller in exact proportion to its size, so it is measured again a step down until it fits.
		val fitted = remember(text, style, constraints.maxWidth, LocalDensity.current, preserveWords) {
			var candidate = style
			fun splitsWord(): Boolean {
				if (!preserveWords) return measurer.measure(text, candidate).multiParagraph.minIntrinsicWidth > constraints.maxWidth
				val layout = measurer.measure(text, candidate, constraints = Constraints(maxWidth = constraints.maxWidth))
				return (0 until layout.lineCount - 1).any { line ->
					val end = layout.getLineEnd(line)
					end > 0 && !text[end - 1].isWhitespace() && text[end - 1] != '-'
				}
			}
			// Intrinsic width allows a break after a hyphen that Android 16's real layout may refuse.
			while (candidate.fontSize > MIN_WHOLE_WORD_SIZE && splitsWord()) {
				candidate = candidate.copy(fontSize = candidate.fontSize * WHOLE_WORD_STEP)
			}
			candidate
		}
		Text(text = text, style = fitted, modifier = modifier)
	}
}

private val MIN_WHOLE_WORD_SIZE = 9.sp
private const val WHOLE_WORD_STEP = 0.95f
