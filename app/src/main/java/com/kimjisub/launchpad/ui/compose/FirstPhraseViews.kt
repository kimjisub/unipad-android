package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.BrandOrange
import com.kimjisub.launchpad.ui.theme.DarkSurfaceHighest
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.ui.theme.PlayPalette
import com.kimjisub.launchpad.viewmodel.FirstPhrase

private val phraseText = TextStyle(
	color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, lineHeight = 1.3.em,
	shadow = Shadow(PlayPalette.firstPlayTextShadow, Offset.Zero, blurRadius = 6f),
)

/**
 * The first phrase beside the pads: how far it is and one line while it is played, two ways on when
 * it is over. The pads show the rest. [wide] lays it out in a row, for the strip above the pads.
 */
@Composable
fun FirstPhrasePanel(phrase: FirstPhrase, wide: Boolean, onClose: () -> Unit, onFindSongs: () -> Unit, modifier: Modifier = Modifier) {
	val done = phrase.stage == FirstPhrase.Stage.DONE
	val title = stringResource(if (done) R.string.first_play_phrase_done else R.string.first_play_phrase_hint)
	val content: @Composable (Modifier) -> Unit = { fill ->
		if (done) {
			Icon(painterResource(R.drawable.sym_check), null, tint = PlayPalette.firstPlayStep, modifier = Modifier.size(28.dp))
			FittedText(title, phraseText, maxLines = 2, heading = true)
			PhraseAction(R.string.first_play_phrase_keep, BrandOrange, OnBrandOrange, "phrase_keep", onClose, fill)
			PhraseAction(R.string.first_play_phrase_more, DarkSurfaceHighest, Color.White, "phrase_more", onFindSongs, fill)
		} else {
			PhraseDots(phrase.played, phrase.total)
			FittedText(title, phraseText, maxLines = 4, heading = true)
		}
		Box(
			Modifier.size(48.dp).focusRing(CircleShape).clickable(role = Role.Button, onClick = onClose).testTag("phrase_close"),
			contentAlignment = if (wide) Alignment.Center else Alignment.CenterStart,
		) {
			Icon(Icons.Outlined.Close, stringResource(R.string.first_play_coach_close), tint = PlayPalette.firstPlayMuted, modifier = Modifier.size(20.dp))
		}
	}
	val tagged = modifier.testTag("first_phrase").semantics {
		testTagsAsResourceId = true
		// A screen reader says it when the panel appears and when it changes.
		paneTitle = title
	}
	if (wide) Row(tagged, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { content(Modifier.weight(1f, fill = false)) }
	else Column(tagged.widthIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content(Modifier.fillMaxWidth()) }
}

@Composable
private fun PhraseDots(played: Int, total: Int) {
	FlowRow(
		Modifier.testTag("phrase_dots").clearAndSetSemantics {
			testTagsAsResourceId = true
			progressBarRangeInfo = ProgressBarRangeInfo(played.toFloat(), 0f..total.toFloat(), (total - 1).coerceAtLeast(0))
		},
		horizontalArrangement = Arrangement.spacedBy(6.dp),
		verticalArrangement = Arrangement.spacedBy(6.dp),
		maxItemsInEachRow = 6,
	) {
		repeat(total) { index ->
			Box(Modifier.size(8.dp).background(if (index < played) PlayPalette.firstPlayStep else Color.White.copy(alpha = 0.3f), CircleShape))
		}
	}
}

@Composable
private fun PhraseAction(label: Int, fill: Color, text: Color, tag: String, onClick: () -> Unit, modifier: Modifier) {
	Box(
		modifier
			.heightIn(min = 48.dp)
			.focusRing()
			.background(fill, RoundedCornerShape(8.dp))
			.clickable(role = Role.Button, onClick = onClick)
			.testTag(tag)
			.padding(horizontal = 6.dp, vertical = 6.dp),
		contentAlignment = Alignment.Center,
	) {
		FittedText(
			stringResource(label),
			TextStyle(color = text, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
			maxLines = 2,
		)
	}
}

/** [text] in [style], smaller only where a word would otherwise be cut in two or [maxLines] would not hold it. */
@Composable
private fun FittedText(text: String, style: TextStyle, maxLines: Int, heading: Boolean = false) {
	BoxWithConstraints(contentAlignment = Alignment.Center) {
		val locale = LocalConfiguration.current.locales[0]
		val measurer = rememberTextMeasurer()
		val size = remember(text, style, locale, measurer, constraints.maxWidth) {
			val words = unbreakablePieces(text, locale)
			generateSequence(style.fontSize.value) { it - 0.5f }.takeWhile { it > SMALLEST_TEXT }.firstOrNull { sp ->
				val sized = style.copy(fontSize = sp.sp)
				words.all { measurer.measure(it.trimEnd(), sized, softWrap = false).size.width <= constraints.maxWidth } &&
					measurer.measure(text, sized, constraints = Constraints(maxWidth = constraints.maxWidth)).lineCount <= maxLines
			} ?: SMALLEST_TEXT
		}
		WholeWordsText(text, textModifier = if (heading) Modifier.semantics { heading() } else Modifier, style = style.copy(fontSize = size.sp))
	}
}

private const val SMALLEST_TEXT = 8f
