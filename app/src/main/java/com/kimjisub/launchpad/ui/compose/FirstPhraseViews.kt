package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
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
import androidx.compose.ui.text.style.TextAlign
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
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Icon(painterResource(R.drawable.sym_check), null, tint = PlayPalette.firstPlayStep, modifier = Modifier.size(24.dp))
				WholeWordsText(title, textModifier = Modifier.semantics { heading() }, style = phraseText)
			}
			PhraseAction(R.string.first_play_phrase_keep, BrandOrange, OnBrandOrange, "phrase_keep", onClose, fill)
			PhraseAction(R.string.first_play_phrase_more, DarkSurfaceHighest, Color.White, "phrase_more", onFindSongs, fill)
		} else {
			PhraseDots(phrase.played, phrase.total)
			WholeWordsText(title, textModifier = Modifier.semantics { heading() }, style = phraseText)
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
		Modifier.widthIn(max = 116.dp).testTag("phrase_dots").clearAndSetSemantics {
			testTagsAsResourceId = true
			progressBarRangeInfo = ProgressBarRangeInfo(played.toFloat(), 0f..total.toFloat(), (total - 1).coerceAtLeast(0))
		},
		horizontalArrangement = Arrangement.spacedBy(6.dp),
		verticalArrangement = Arrangement.spacedBy(6.dp),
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
			.padding(horizontal = 10.dp, vertical = 6.dp),
		contentAlignment = Alignment.Center,
	) {
		// Shrinks before it breaks a word: the space beside the pads is narrow on a small phone.
		BasicText(
			stringResource(label),
			style = TextStyle(color = text, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineBreak = phraseLineBreak),
			maxLines = 2,
			autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 14.sp, stepSize = 0.5.sp),
		)
	}
}
