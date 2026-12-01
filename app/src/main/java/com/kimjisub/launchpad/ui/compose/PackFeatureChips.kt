package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R

/** Pack feature chips: only the features a pack has, LED above autoplay, at the end of a list row. */
object PackFeatureChipStyle {
	val Background = Color(0xFFEEF1F5)
	val Text = Color(0xFF4B5260)
	val textStyle = TextStyle(
		color = Text,
		fontSize = 11.sp,
		lineHeight = 16.sp,
		fontWeight = FontWeight.Medium,
		letterSpacing = 0.04.em,
		textAlign = TextAlign.End,
	)

	// Padding and corners are in sp-like units: they grow with the system text size, like the label.
	const val PADDING_HORIZONTAL = 6f
	const val PADDING_VERTICAL = 2f
	const val CORNER = 4f
	const val GAP = 4f

	/** Space between the title and the chips, and between the chips and the row's end. */
	val ColumnStartGap = 8.dp
	val ColumnEndGap = 14.dp

	/** A long name may take at most this share of the row before it wraps inside its chip. */
	const val MAX_ROW_SHARE = 0.4f

	/**
	 * Names whose one-line width every list allows, so a language with a short name keeps one line
	 * and one with a long name ("Automatische Wiedergabe") wraps between words instead of taking the title's room.
	 */
	val ReferenceNames = listOf("LED", "Autoplay", "자동재생", "自動再生")
}

/** The two chip names in the app language. */
@Composable
fun packFeatureNames(): Pair<String, String> =
	stringResource(R.string.led).uppercase() to stringResource(R.string.autoPlay)

/**
 * One chip column width for a whole list, so a selected row's chips stay where the other rows' are.
 * The widest name on one line, but no wider than the reference names or the longest single word,
 * and never more than [PackFeatureChipStyle.MAX_ROW_SHARE] of the row.
 */
@Composable
fun rememberPackFeatureColumnWidth(rowWidth: Dp): Dp {
	val measurer = rememberTextMeasurer()
	val density = LocalDensity.current
	val (led, autoPlay) = packFeatureNames()
	return remember(measurer, density, led, autoPlay, rowWidth) {
		fun chipWidth(text: String): Dp = with(density) {
			measurer.measure(text, PackFeatureChipStyle.textStyle, softWrap = false).size.width.toDp() +
				(PackFeatureChipStyle.PADDING_HORIZONTAL * 2 * fontScale).dp
		}
		val own = listOf(led, autoPlay)
		val natural = own.maxOf(::chipWidth)
		val words = own.flatMap { it.split(Regex("\\s+")) }.filter { it.isNotEmpty() }
		val allowed = (PackFeatureChipStyle.ReferenceNames + words).maxOf(::chipWidth)
		packFeatureColumnWidth(natural, allowed, rowWidth)
	}
}

/** The chip column's width from the measured names; kept apart from measuring so it can be tested. */
fun packFeatureColumnWidth(natural: Dp, allowed: Dp, rowWidth: Dp): Dp =
	minOf(natural, allowed, rowWidth * PackFeatureChipStyle.MAX_ROW_SHARE) + 1.dp

/**
 * The chips, in a column of [columnWidth] on every row that has any. They are not buttons and take no focus
 * of their own: their words join the row's text, so a screen reader says them after the title and producer.
 */
@Composable
fun PackFeatureChips(
	hasLed: Boolean,
	hasAutoPlay: Boolean,
	columnWidth: Dp,
	modifier: Modifier = Modifier,
) {
	if (!hasLed && !hasAutoPlay) return
	val (led, autoPlay) = packFeatureNames()
	val fontScale = LocalDensity.current.fontScale
	Column(
		modifier = modifier
			.width(columnWidth + PackFeatureChipStyle.ColumnStartGap + PackFeatureChipStyle.ColumnEndGap)
			.padding(start = PackFeatureChipStyle.ColumnStartGap, end = PackFeatureChipStyle.ColumnEndGap),
		horizontalAlignment = Alignment.End,
		verticalArrangement = Arrangement.spacedBy((PackFeatureChipStyle.GAP * fontScale).dp),
	) {
		if (hasLed) PackFeatureChip(led, fontScale)
		if (hasAutoPlay) PackFeatureChip(autoPlay, fontScale)
	}
}

@Composable
private fun PackFeatureChip(text: String, fontScale: Float) {
	Text(
		text = text,
		style = PackFeatureChipStyle.textStyle,
		modifier = Modifier
			.background(PackFeatureChipStyle.Background, RoundedCornerShape((PackFeatureChipStyle.CORNER * fontScale).dp))
			.padding(
				horizontal = (PackFeatureChipStyle.PADDING_HORIZONTAL * fontScale).dp,
				vertical = (PackFeatureChipStyle.PADDING_VERTICAL * fontScale).dp,
			),
	)
}
