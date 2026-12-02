package com.kimjisub.launchpad.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.BrandOrange
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.ui.theme.PadCyan

internal val MainRowShape = RoundedCornerShape(8.dp)
private val RowMinHeight = 56.dp

/**
 * One pack in the main list: a quiet dark row with the title and producer, and signs for a bookmark,
 * LED and AutoPlay only where the pack has them. The chosen row is lighter, has the cyan bar and,
 * at its end, the orange Play button.
 *
 * [modifier] goes on the part that chooses the row (its test tag names the row); Play is a separate
 * control that a screen reader reaches right after it.
 */
@Composable
fun MainPackRow(
	title: String,
	producer: String,
	hasLed: Boolean,
	hasAutoPlay: Boolean,
	isBookmarked: Boolean,
	isError: Boolean,
	selected: Boolean,
	onClick: () -> Unit,
	onPlayClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.heightIn(min = RowMinHeight)
			.clip(MainRowShape)
			.background(if (selected) colors.surfaceContainerHighest else Color.Transparent),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Row(
			modifier = modifier
				.weight(1f)
				.heightIn(min = RowMinHeight)
				.focusRing(MainRowShape)
				.clickable(onClick = onClick)
				// Only the chosen row says so; the others do not each say "not selected".
				.semantics(mergeDescendants = true) { if (selected) this.selected = true },
			verticalAlignment = Alignment.CenterVertically,
		) {
			// Cyan marks the chosen row; a pack that could not be read keeps a red bar, as before.
			Box(
				Modifier
					.padding(start = 4.dp)
					.width(4.dp)
					.height(32.dp)
					.background(
						when {
							selected -> PadCyan
							isError -> colors.error
							else -> Color.Transparent
						},
						RoundedCornerShape(2.dp),
					),
			)
			Spacer(Modifier.width(12.dp))
			Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
				Text(
					text = title,
					fontSize = 15.sp,
					color = colors.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
				Text(
					text = producer,
					fontSize = 12.sp,
					color = colors.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
			if (isBookmarked) RowSign(R.drawable.sym_bookmark_fill1, stringResource(R.string.cd_bookmark))
			// Only what the pack has; the place stays empty otherwise so the signs line up down the list.
			RowSign(if (hasLed) R.drawable.sym_lightbulb else null, stringResource(R.string.led))
			// The AutoPlay sign keeps a full touch-sized place, the same in every row, so a control can
			// later take this place in the chosen row without moving anything.
			Box(Modifier.padding(start = 4.dp).width(MainTouchSize), contentAlignment = Alignment.Center) {
				if (hasAutoPlay) Icon(
					painterResource(R.drawable.sym_autoplay),
					contentDescription = stringResource(R.string.autoPlay),
					modifier = Modifier.size(20.dp),
					tint = colors.onSurfaceVariant,
				)
			}
		}
		AnimatedVisibility(
			visible = selected,
			enter = expandHorizontally(tween(180)) + fadeIn(tween(180)),
			exit = shrinkHorizontally(tween(150)) + fadeOut(tween(150)),
		) {
			// The whole end of the row is the target; the drawn circle is smaller.
			Box(
				Modifier
					.width(64.dp)
					.heightIn(min = RowMinHeight)
					.focusRing(MainRowShape)
					.clickable(role = Role.Button, onClick = onPlayClick)
					.testTag("main_play"),
				contentAlignment = Alignment.Center,
			) { PlayCircle(44.dp, 28.dp) }
		}
	}
}

@Composable
private fun RowSign(@DrawableRes icon: Int?, name: String) {
	Box(Modifier.padding(start = 12.dp).size(20.dp)) {
		if (icon != null) Icon(painterResource(icon), name, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
	}
}

/** The orange Play circle: the one orange element on the main screen. */
@Composable
internal fun PlayCircle(size: Dp, iconSize: Dp) {
	Box(
		Modifier.size(size).background(BrandOrange, CircleShape),
		contentAlignment = Alignment.Center,
	) {
		Icon(
			painterResource(R.drawable.sym_play_arrow_fill1),
			contentDescription = stringResource(R.string.unipack_play),
			tint = OnBrandOrange,
			modifier = Modifier.size(iconSize),
		)
	}
}
