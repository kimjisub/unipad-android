package com.kimjisub.launchpad.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.BrandOrange
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.ui.theme.PadCyan
import com.kimjisub.launchpad.unipack.runner.PackPreviewController

internal val MainRowShape = RoundedCornerShape(8.dp)
private val RowMinHeight = 56.dp

/**
 * One pack in the main list: a quiet dark row with the title and producer, and signs for a bookmark,
 * LED and AutoPlay only where the pack has them. The chosen row is lighter and has the cyan bar; the
 * pack is opened from the information panel's Play button, so the title keeps the row's whole width.
 *
 * A [problem] takes the producer's place, on as many lines as it needs. [trailing] takes the AutoPlay
 * sign's place. A row without [onClick] is only read.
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
	onClick: (() -> Unit)?,
	modifier: Modifier = Modifier,
	preview: PackPreviewController.State? = null,
	onPreviewClick: () -> Unit = {},
	status: RowStatus? = null,
	problem: String? = null,
	trailing: (@Composable () -> Unit)? = null,
) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier = modifier
			.fillMaxWidth()
			.heightIn(min = RowMinHeight)
			.clip(MainRowShape)
			.background(if (selected) colors.surfaceContainerHighest else Color.Transparent)
			.then(if (onClick != null) Modifier.focusRing(MainRowShape).clickable(onClick = onClick) else Modifier)
			// Keeps the preview circle as far from the row's right edge as from its top and bottom.
			.padding(end = 4.dp)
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
		Spacer(Modifier.width(8.dp))
		Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
			Text(
				text = title,
				fontSize = 15.sp,
				// Own line heights: the theme's 24sp would make the row taller than 56dp, fitting fewer rows.
				lineHeight = 20.sp,
				color = colors.onSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(
					text = problem ?: producer,
					fontSize = 12.sp,
					lineHeight = 16.sp,
					color = if (problem != null) colors.error else colors.onSurfaceVariant,
					maxLines = if (problem != null) Int.MAX_VALUE else 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f, fill = false),
				)
				if (status != null) {
					Spacer(Modifier.width(8.dp))
					if (status.icon != null) Icon(
						painterResource(status.icon),
						contentDescription = null,
						tint = status.color ?: colors.onSurfaceVariant,
						modifier = Modifier.size(14.dp),
					)
					Text(
						text = status.text,
						fontSize = 12.sp,
						lineHeight = 16.sp,
						color = status.color ?: colors.onSurfaceVariant,
						maxLines = 1,
					)
				}
			}
			if (status?.progress != null) {
				val fraction = status.progress.fraction
				val bar = Modifier.padding(top = 4.dp).fillMaxWidth().height(2.dp)
				if (fraction == null) LinearProgressIndicator(bar, color = PadCyan, trackColor = colors.surfaceVariant)
				else LinearProgressIndicator({ fraction }, bar, color = PadCyan, trackColor = colors.surfaceVariant, drawStopIndicator = {})
			}
		}
		if (isBookmarked) RowSign(R.drawable.sym_bookmark_fill1, stringResource(R.string.cd_bookmark))
		// Only what the pack has; the place stays empty otherwise so the signs line up down the list.
		RowSign(if (hasLed) R.drawable.sym_lightbulb else null, stringResource(R.string.led))
		// The AutoPlay sign keeps a full touch-sized place, the same in every row, so a control can
		// later take this place in the chosen row without moving anything.
		val previewShown = selected && hasAutoPlay && preview != null
		val autoPlayName = stringResource(R.string.autoPlay)
		Box(
			Modifier
				.padding(start = 4.dp)
				.width(MainTouchSize)
				// The row still says it has auto play when the preview control stands in for the sign, so a
				// screen reader hears the same row before and after it is chosen.
				.then(if (previewShown) Modifier.semantics { contentDescription = autoPlayName } else Modifier),
			contentAlignment = Alignment.Center,
		) {
			when {
				trailing != null -> trailing()
				// The chosen row's preview control takes the sign's place; a pack found to have nothing to
				// hear in its auto play shows neither.
				previewShown ->
					if (preview != PackPreviewController.State.HIDDEN) PreviewButton(preview == PackPreviewController.State.PLAYING, onPreviewClick)
				hasAutoPlay -> Icon(
					painterResource(R.drawable.sym_autoplay),
					contentDescription = autoPlayName,
					modifier = Modifier.size(20.dp),
					tint = colors.onSurfaceVariant,
				)
			}
		}
	}
}

/** A word on the row's second line about the pack's state, such as "Downloaded" or "42%". */
class RowStatus(
	val text: String,
	@param:DrawableRes val icon: Int? = null,
	val color: Color? = null,
	/** Shows a thin bar under the row while something runs; its fraction is null while unknown. */
	val progress: Progress? = null,
) {
	class Progress(val fraction: Float?)
}

/**
 * Listening shows a waveform, stopped shows the auto play sign: the shape tells the state, not only
 * the colour. Screen readers hear the name with its state; a long press shows the name, as the rail
 * and panel buttons do. The touch area stays 48dp while the visible circle is 40dp, so the circle
 * keeps clear of the chosen row's edges.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviewButton(playing: Boolean, onClick: () -> Unit) {
	val name = stringResource(R.string.preview_name)
	val state = stringResource(if (playing) R.string.preview_playing else R.string.preview_stopped)
	val colors = MaterialTheme.colorScheme
	NamedOnLongPress(name, TooltipAnchorPosition.Above) { showName ->
		Box(
			Modifier
				.size(MainTouchSize)
				.focusRing(CircleShape)
				.combinedClickable(
					interactionSource = remember { MutableInteractionSource() },
					indication = ripple(bounded = false, radius = PreviewCircleSize / 2, color = colors.onSurface),
					role = Role.Button,
					onLongClick = showName,
					onClick = onClick,
				)
				.semantics {
					contentDescription = name
					stateDescription = state
				}
				.testTag("main_preview_button"),
			contentAlignment = Alignment.Center,
		) {
			RowCircle(painterResource(if (playing) R.drawable.sym_graphic_eq else R.drawable.sym_autoplay), name = null)
		}
	}
}

private val PreviewCircleSize = 40.dp

/** The round sign of what a press does, at the row's end; [name] is null where the button around it is named. */
@Composable
internal fun RowCircle(icon: Painter, name: String?) {
	val colors = MaterialTheme.colorScheme
	Box(
		Modifier.size(PreviewCircleSize).background(colors.onSurface.copy(alpha = 0.12f), CircleShape),
		contentAlignment = Alignment.Center,
	) {
		Icon(icon, name, Modifier.size(24.dp), tint = colors.onSurface)
	}
}

/**
 * Tab on the chosen row moves to Play, so a keyboard reaches it in one step however long the list
 * is. Shift+Tab and every other key keep their usual way.
 */
internal fun tabToPlay(event: KeyEvent, play: FocusRequester): Boolean {
	if (event.key != Key.Tab || event.isShiftPressed || event.type != KeyEventType.KeyDown) return false
	// The panel may not show Play yet in the moment the row is chosen; then Tab goes on as usual.
	return runCatching { play.requestFocus() }.getOrDefault(false)
}

@Composable
private fun RowSign(@DrawableRes icon: Int?, name: String) {
	Box(Modifier.padding(start = 4.dp).size(20.dp)) {
		if (icon != null) Icon(painterResource(icon), name, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
	}
}

/** The orange Play circle: the one orange element on the main screen. */
@Composable
internal fun PlayCircle(size: Dp, iconSize: Dp) = OrangeCircle(R.drawable.sym_play_arrow_fill1, size, iconSize)

/** The panel's main action as an orange circle with [icon]: Play, or Download in the store. */
@Composable
internal fun OrangeCircle(@DrawableRes icon: Int, size: Dp, iconSize: Dp) {
	Box(
		Modifier.size(size).background(BrandOrange, CircleShape),
		contentAlignment = Alignment.Center,
	) {
		Icon(
			painterResource(icon),
			// Named by the button that holds it.
			contentDescription = null,
			tint = OnBrandOrange,
			modifier = Modifier.size(iconSize),
		)
	}
}
