package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.Green
import com.kimjisub.launchpad.ui.theme.Red
import com.kimjisub.launchpad.ui.theme.SkyBlue

object MainPackRowStyle {
	val Title = Color(0xFF161E2B)
	val Producer = Color(0xFF566073)
	val PlayBackground = Color(0xFFFF8F00)
	val PlayContent = Color(0xFF211500)
	val Shape = RoundedCornerShape(6.dp)
	val MinHeight = 64.dp
	val StripeWidth = 7.dp
	val SelectedBorder = 2.dp
}

/**
 * One pack in the main list: the title gets the row's width, the pack's features sit as chips at the end,
 * and the selected row opens an orange play button at its start in place of the colour stripe.
 *
 * @param titleMaxLines 1 on a wide screen; small screens and large text let long titles take two lines
 * @param playWidth width of the play button of a selected row
 * @param featureColumnWidth the list's one chip column width ([rememberPackFeatureColumnWidth])
 * @param selectModifier applied to the part that selects the pack (everything but the play button)
 */
@Composable
fun MainPackRow(
	title: String,
	producer: String,
	hasLed: Boolean,
	hasAutoPlay: Boolean,
	isError: Boolean,
	isBookmarked: Boolean,
	isSelected: Boolean,
	featureColumnWidth: Dp,
	onClick: () -> Unit,
	onPlayClick: () -> Unit,
	modifier: Modifier = Modifier,
	titleMaxLines: Int = 1,
	playWidth: Dp = 78.dp,
	selectModifier: Modifier = Modifier,
	playModifier: Modifier = Modifier,
) {
	Row(
		modifier = modifier
			// A screen reader says the pack, then its play button, whatever their positions while the row changes.
			.semantics { isTraversalGroup = true }
			.fillMaxWidth()
			.heightIn(min = MainPackRowStyle.MinHeight)
			.height(IntrinsicSize.Min)
			.clip(MainPackRowStyle.Shape)
			.background(Color.White)
			.then(
				if (isSelected) Modifier.border(MainPackRowStyle.SelectedBorder, MainPackRowStyle.PlayBackground, MainPackRowStyle.Shape)
				else Modifier
			),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (isSelected) PlayButton(title, playWidth, onPlayClick, playModifier)
		else Box(
			Modifier
				.width(MainPackRowStyle.StripeWidth)
				.fillMaxHeight()
				.background(if (isError) Red else SkyBlue),
		)
		// The rest of the row is one target: selecting it never starts playing.
		Row(
			modifier = selectModifier
				.weight(1f)
				.fillMaxHeight()
				.focusRing(MainPackRowStyle.Shape)
				// Only the chosen row says so: "not selected" on every other row would be read for each pack.
				.semantics { if (isSelected) selected = true }
				.clickable(onClick = onClick),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Column(
				modifier = Modifier
					.weight(1f)
					.padding(horizontal = 14.dp, vertical = 10.dp),
				verticalArrangement = Arrangement.spacedBy(4.dp),
			) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					if (isBookmarked) {
						Icon(
							painter = painterResource(R.drawable.ic_bookmark_on),
							contentDescription = stringResource(R.string.cd_bookmark),
							modifier = Modifier.padding(end = 4.dp).size(16.dp),
							tint = Green,
						)
					}
					Text(
						text = title,
						fontSize = 17.sp,
						lineHeight = 23.sp,
						fontWeight = FontWeight.Bold,
						color = MainPackRowStyle.Title,
						maxLines = titleMaxLines,
						overflow = TextOverflow.Ellipsis,
					)
				}
				Text(
					text = producer,
					fontSize = 12.sp,
					lineHeight = 17.sp,
					color = MainPackRowStyle.Producer,
					maxLines = titleMaxLines,
					overflow = TextOverflow.Ellipsis,
				)
			}
			PackFeatureChips(hasLed, hasAutoPlay, featureColumnWidth)
		}
	}
}

@Composable
private fun PlayButton(title: String, width: Dp, onClick: () -> Unit, modifier: Modifier) {
	val label = stringResource(R.string.unipack_play)
	val description = stringResource(R.string.main_play_pack, title)
	Column(
		modifier = modifier
			.width(width)
			.fillMaxHeight()
			.background(MainPackRowStyle.PlayBackground)
			.focusRing(MainPackRowStyle.Shape)
			.clickable(role = Role.Button, onClick = onClick)
			.clearAndSetSemantics {
				contentDescription = description
				traversalIndex = 1f
			}
			.padding(4.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.Center,
	) {
		Icon(
			imageVector = Icons.Filled.PlayArrow,
			contentDescription = null,
			tint = MainPackRowStyle.PlayContent,
			modifier = Modifier.size(24.dp),
		)
		Text(
			text = label,
			color = MainPackRowStyle.PlayContent,
			fontSize = 14.sp,
			fontWeight = FontWeight.Bold,
			textAlign = TextAlign.Center,
		)
	}
}
