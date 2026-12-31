package com.kimjisub.launchpad.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.BrandOrange
import com.kimjisub.launchpad.ui.theme.DarkSurface
import com.kimjisub.launchpad.ui.theme.DarkSurfaceHighest
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.ui.theme.PlayPalette
import com.kimjisub.launchpad.viewmodel.FirstPhrase

private val phraseTitle = TextStyle(
	color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 1.3.em, textAlign = TextAlign.Center,
)

/**
 * How far the first phrase is, over the play screen while it is played, with its close button. [wide]
 * lays it out in a row, for the strip above the pads; otherwise it is as narrow as the button.
 */
@Composable
fun FirstPhraseProgress(phrase: FirstPhrase, wide: Boolean, onClose: () -> Unit) {
	val shape = Modifier
		.testTag("first_phrase").semantics { testTagsAsResourceId = true }
		.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(24.dp))
	val content: @Composable () -> Unit = {
		PhraseDots(phrase.played, phrase.total, perRow = if (wide) phrase.total else 3)
		if (phrase.playing) Box(
			Modifier.size(48.dp).focusRing(CircleShape).clickable(role = Role.Button, onClick = onClose).testTag("phrase_close"),
			contentAlignment = Alignment.Center,
		) {
			Icon(Icons.Outlined.Close, stringResource(R.string.first_play_coach_close), tint = PlayPalette.firstPlayMuted, modifier = Modifier.size(20.dp))
		}
	}
	if (wide) Row(shape.heightIn(min = 48.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) { content() }
	else Column(shape.widthIn(min = 48.dp).padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) { content() }
}

/**
 * The end of the phrase, a card over the dimmed play screen: on to practice mode, or straight to playing or
 * the store. The pads around it can still be played.
 */
@Composable
fun FirstPhraseDone(onPractice: () -> Unit, onKeep: () -> Unit, onFindSongs: () -> Unit) = GuideScale {
	val dim = remember { Animatable(0f) }
	LaunchedEffect(Unit) { dim.animateTo(1f, tween(GUIDE_FADE_MS)) }
	Box(
		Modifier.fillMaxSize().drawBehind { drawRect(PlayPalette.guideScrim, alpha = dim.value) }.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
		contentAlignment = Alignment.Center,
	) {
		val title = stringResource(R.string.first_play_phrase_done)
		Column(
			Modifier
				.widthIn(max = 360.dp)
				.graphicsLayer { alpha = dim.value }
				.testTag("phrase_done")
				.semantics {
					testTagsAsResourceId = true
					// A screen reader says it when the card appears, and meets it before the screen under it.
					paneTitle = title
					isTraversalGroup = true
					traversalIndex = -1f
				}
				.background(DarkSurface, RoundedCornerShape(16.dp))
				.takeTouches()
				.verticalScroll(rememberScrollState())
				.padding(20.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.spacedBy(16.dp),
		) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Icon(painterResource(R.drawable.sym_check), null, tint = PlayPalette.firstPlayStep, modifier = Modifier.size(28.dp))
				WholeWordsText(title, textModifier = Modifier.semantics { heading() }, style = phraseTitle)
			}
			Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
				PhraseAction(R.string.first_play_phrase_practice, BrandOrange, OnBrandOrange, "phrase_practice", onPractice, Modifier.fillMaxWidth())
				Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					val half = Modifier.weight(1f).fillMaxHeight()
					PhraseAction(R.string.first_play_phrase_keep, DarkSurfaceHighest, Color.White, "phrase_keep", onKeep, half)
					PhraseAction(R.string.first_play_phrase_more, DarkSurfaceHighest, Color.White, "phrase_more", onFindSongs, half)
				}
			}
		}
	}
}

@Composable
private fun PhraseDots(played: Int, total: Int, perRow: Int) {
	FlowRow(
		Modifier.testTag("phrase_dots").clearAndSetSemantics {
			testTagsAsResourceId = true
			progressBarRangeInfo = ProgressBarRangeInfo(played.toFloat(), 0f..total.toFloat(), (total - 1).coerceAtLeast(0))
		},
		horizontalArrangement = Arrangement.spacedBy(5.dp),
		verticalArrangement = Arrangement.spacedBy(5.dp),
		maxItemsInEachRow = perRow,
	) {
		repeat(total) { index ->
			Box(Modifier.size(7.dp).background(if (index < played) PlayPalette.firstPlayGuide else Color.White.copy(alpha = 0.3f), CircleShape))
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
		Text(
			stringResource(label),
			style = TextStyle(color = text, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineBreak = phraseLineBreak),
		)
	}
}
