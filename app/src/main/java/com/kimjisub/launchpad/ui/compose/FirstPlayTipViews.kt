package com.kimjisub.launchpad.ui.compose

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.Background1
import com.kimjisub.launchpad.ui.theme.Blue
import com.kimjisub.launchpad.ui.theme.DarkSurface
import com.kimjisub.launchpad.ui.theme.PlayPalette
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.ceil

/*
 * The play screen's first-pad tip (text left of the pads, an outline around one ready pad) and the
 * "No sound?" help it opens, which the play menu's "Playing help" row also opens.
 */

/** Which of the tip's two forms fits the space left of the pads, or none. */
enum class FirstPlayTipForm {
	/** Steps, title, "No sound?" and close. */
	FULL,

	/** A short title and close only; the help stays in the play menu. */
	SHORT,

	/** Nothing fits; the play menu's "Playing help" remains. */
	NONE;

	/** The space a form takes: [minWidth] keeps every word whole, [height] is at the given width. */
	data class Need(val minWidth: Int, val height: Int) {
		fun fits(maxWidth: Int, maxHeight: Int) = minWidth <= maxWidth && height <= maxHeight
	}

	companion object {
		fun choose(full: Need, short: Need, maxWidth: Int, maxHeight: Int): FirstPlayTipForm = when {
			full.fits(maxWidth, maxHeight) -> FULL
			short.fits(maxWidth, maxHeight) -> SHORT
			else -> NONE
		}
	}
}

/** Words stay whole when a line breaks, Korean included (Android 13 and later; earlier ones break as before). */
private val tipLineBreak = LineBreak.Paragraph.copy(wordBreak = LineBreak.WordBreak.Phrase)

private val tipShadow = Shadow(PlayPalette.firstPlayTextShadow, Offset.Zero, blurRadius = 6f)

private val titleStyle = TextStyle(
	color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 1.3.em,
	lineBreak = tipLineBreak, shadow = tipShadow,
)
private val shortTitleStyle = titleStyle.copy(fontSize = 16.sp)
private val linkStyle = TextStyle(fontSize = 14.sp, lineHeight = 1.45.em, lineBreak = tipLineBreak, shadow = tipShadow)
private val stepStyle = TextStyle(color = Color.White, fontSize = 12.sp, lineBreak = tipLineBreak, shadow = tipShadow)

private val TIP_MIN_TOUCH = 48.dp
private val LINK_SIDE_PADDING = 12.dp
private val LINK_ICON_GAP = 8.dp
private const val LINK_ICON_SCALE = 1.25f
private val STEP_DOT = 18.dp
private val STEP_GAP = 6.dp
private val STEP_LABEL_START = 2.dp
private val STEP_NUMBER = 11.dp
private val TITLE_GAP = 14.dp
private val LINKS_GAP = 8.dp
private val SHORT_LINK_GAP = 4.dp

/** Tablets draw the tip a quarter larger, as the empty pack list does. */
private const val TABLET_SCALE = 1.25f
private const val TABLET_MIN_WIDTH_DP = 600

/**
 * The tip's text in the space it is measured in, vertically wrapping its content. [outlined] picks
 * the wording for an outlined pad; without one the tip says to tap any pad. [onForm] hears which
 * form fits, so the outline can go when no words are left to explain it.
 */
@Composable
fun FirstPlayTipText(
	outlined: Boolean,
	onHelp: () -> Unit,
	onClose: () -> Unit,
	modifier: Modifier = Modifier,
	onForm: (FirstPlayTipForm) -> Unit = {},
) {
	val base = LocalDensity.current
	val scale = if (LocalConfiguration.current.smallestScreenWidthDp >= TABLET_MIN_WIDTH_DP) TABLET_SCALE else 1f
	CompositionLocalProvider(LocalDensity provides Density(base.density * scale, base.fontScale)) {
		BoxWithConstraints(modifier) {
			val title = stringResource(if (outlined) R.string.first_play_coach_title_ring else R.string.first_play_coach_title_any)
			val shortTitle = stringResource(R.string.first_play_coach_title_short)
			val help = stringResource(R.string.first_play_coach_help)
			val close = stringResource(R.string.first_play_coach_close)
			val measurer = rememberTextMeasurer()
			val density = LocalDensity.current
			val width = constraints.maxWidth
			val steps = stringResource(R.string.first_play_step_tap)
			val locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT
			val form = remember(width, constraints.maxHeight, density, locale, title, shortTitle, help, close, steps) {
				with(density) {
					fun textHeight(text: String, style: TextStyle, available: Int) =
						measurer.measure(text, style, constraints = Constraints(maxWidth = available.coerceAtLeast(0))).size.height
					fun widestPiece(text: String, style: TextStyle) = unbreakablePieces(text, locale)
						.maxOfOrNull { measurer.measure(it.trimEnd(), style, softWrap = false).size.width } ?: 0
					// A link's row is its text with the icon, the gap and the touch padding on both sides.
					val linkChrome = (LINK_SIDE_PADDING * 2 + linkIconSize() + LINK_ICON_GAP).roundToPx()
					fun linkHeight(text: String) = maxOf(TIP_MIN_TOUCH.roundToPx(), textHeight(text, linkStyle, width - linkChrome))
					fun linkMinWidth(text: String) = linkChrome + widestPiece(text, linkStyle)
					val stepDots = (STEP_DOT * 3 + STEP_GAP * 3 + STEP_LABEL_START).roundToPx()
					val full = FirstPlayTipForm.Need(
						minWidth = maxOf(
							stepDots + widestPiece(steps, stepStyle),
							widestPiece(title, titleStyle),
							linkMinWidth(help),
							linkMinWidth(close),
						),
						height = maxOf(STEP_DOT.roundToPx(), textHeight(steps, stepStyle, width - stepDots)) +
							TITLE_GAP.roundToPx() + textHeight(title, titleStyle, width) +
							LINKS_GAP.roundToPx() + linkHeight(help) + linkHeight(close),
					)
					val short = FirstPlayTipForm.Need(
						minWidth = maxOf(widestPiece(shortTitle, shortTitleStyle), linkMinWidth(close)),
						height = textHeight(shortTitle, shortTitleStyle, width) + SHORT_LINK_GAP.roundToPx() + linkHeight(close),
					)
					FirstPlayTipForm.choose(full, short, width, constraints.maxHeight)
				}
			}
			SideEffect { onForm(form) }
			when (form) {
				FirstPlayTipForm.FULL -> Column {
					FirstPlaySteps()
					Spacer(Modifier.height(TITLE_GAP))
					Text(title, style = titleStyle, modifier = Modifier.semantics { heading() })
					Spacer(Modifier.height(LINKS_GAP))
					TipLink(help, Icons.AutoMirrored.Outlined.HelpOutline, PlayPalette.firstPlayGuide, Role.Button, onHelp)
					TipLink(close, Icons.Outlined.Close, PlayPalette.firstPlayMuted, Role.Button, onClose)
				}
				FirstPlayTipForm.SHORT -> Column {
					Text(shortTitle, style = shortTitleStyle, modifier = Modifier.semantics { heading() })
					Spacer(Modifier.height(SHORT_LINK_GAP))
					TipLink(close, Icons.Outlined.Close, PlayPalette.firstPlayMuted, Role.Button, onClose)
				}
				FirstPlayTipForm.NONE -> Unit
			}
		}
	}
}

private fun linkIconSize(): Dp = (14 * LINK_ICON_SCALE).dp

/**
 * The pieces of [text] a line may not break inside, by [locale]'s own line-break rules: words in
 * languages written with spaces or a word dictionary (English, Thai), single characters in Japanese
 * and Chinese. Korean words stay whole, as the tip breaks Korean only at spaces.
 */
internal fun unbreakablePieces(text: String, locale: Locale): List<String> {
	val breaks = BreakIterator.getLineInstance(locale).apply { setText(text) }
	val pieces = mutableListOf<String>()
	var start = 0
	var end = breaks.next()
	while (end != BreakIterator.DONE) {
		if (end == text.length || !(isHangul(text.codePointBefore(end)) && isHangul(text.codePointAt(end)))) {
			pieces += text.substring(start, end)
			start = end
		}
		end = breaks.next()
	}
	return pieces.filter { it.isNotBlank() }
}

private fun isHangul(codePoint: Int) = Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HANGUL

/** A text button whose icon lines up with the text above it; the touch area reaches 48dp and past the left edge. */
@Composable
internal fun TipLink(label: String, icon: ImageVector, color: Color, role: Role, onClick: () -> Unit) {
	Row(
		modifier = Modifier
			.offset(x = -LINK_SIDE_PADDING)
			.heightIn(min = TIP_MIN_TOUCH)
			.focusRing()
			.clickable(role = role, onClick = onClick)
			.padding(horizontal = LINK_SIDE_PADDING),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(LINK_ICON_GAP),
	) {
		Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(linkIconSize()))
		Text(label, style = linkStyle.copy(color = color))
	}
}

/** The three steps, compact: the first two done, the third (tap a pad) current and named. */
@Composable
private fun FirstPlaySteps() {
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(STEP_GAP)) {
		repeat(2) {
			Box(
				Modifier.size(STEP_DOT).border(1.5.dp, PlayPalette.firstPlayStep, CircleShape),
				contentAlignment = Alignment.Center,
			) {
				Icon(Icons.Filled.Check, contentDescription = null, tint = PlayPalette.firstPlayStep, modifier = Modifier.size(11.dp))
			}
		}
		Box(Modifier.size(STEP_DOT).background(PlayPalette.firstPlayStep, CircleShape), contentAlignment = Alignment.Center) {
			// The number is a mark inside a fixed dot, like the checks beside it, so it does not grow with the text size.
			val number = with(LocalDensity.current) { STEP_NUMBER.toSp() }
			Text("3", color = Background1, fontSize = number, lineHeight = number, fontWeight = FontWeight.Bold)
		}
		Text(stringResource(R.string.first_play_step_tap), style = stepStyle, modifier = Modifier.padding(start = STEP_LABEL_START))
	}
}

/**
 * The outline around the tip's pad, measured to the pad's cell grown by [firstPlayTipOutlineOutset]
 * on each side. It lies just outside the cell, in the gap between pads, so the pad's own light and
 * press feedback stay uncovered; it draws nothing else and takes no touches.
 */
@Composable
fun FirstPlayTipOutline(modifier: Modifier = Modifier) {
	Canvas(modifier) {
		val stroke = minOf(3.dp.toPx(), size.minDimension * OUTLINE_GAP_SHARE / (1 + 2 * OUTLINE_GAP_SHARE))
		val cell = size.minDimension - 2 * stroke
		drawRoundRect(
			color = PlayPalette.firstPlayGuide,
			topLeft = Offset(stroke / 2, stroke / 2),
			size = Size(size.width - stroke, size.height - stroke),
			cornerRadius = CornerRadius(minOf(8.dp.toPx(), cell * OUTLINE_RADIUS_SHARE) + stroke / 2),
			style = Stroke(stroke),
		)
	}
}

/** How far outside a [cellSizePx] cell [FirstPlayTipOutline] reaches: its stroke, in pixels. */
fun firstPlayTipOutlineOutset(cellSizePx: Int, density: Density): Int =
	ceil(minOf(with(density) { 3.dp.toPx() }, cellSizePx * OUTLINE_GAP_SHARE)).toInt().coerceAtLeast(1)

private const val OUTLINE_GAP_SHARE = 0.06f
private const val OUTLINE_RADIUS_SHARE = 0.18f

/**
 * "No sound?": media volume, earphones or Bluetooth, pads without a sound. Its own window, so a
 * tap on the dimmed outside or the system back only closes it and never reaches a pad behind.
 * With large text the title and the button stay put and the sentences scroll between them.
 */
@Composable
fun SoundHelpDialog(onDismiss: () -> Unit) {
	// Read from the play screen's window before the dialog opens its own.
	val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { DpSize(it.width.toDp(), it.height.toDp()) } }
	AppDialog(
		onDismissRequest = onDismiss,
		properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
	) {
		Column(
			modifier = Modifier
				.width(min(440.dp, window.width - 64.dp))
				.heightIn(max = window.height - 32.dp)
				.background(DarkSurface, RoundedCornerShape(12.dp)),
		) {
			Text(
				text = stringResource(R.string.first_play_help_title),
				color = Color.White,
				fontSize = 20.sp,
				fontWeight = FontWeight.Bold,
				lineHeight = 1.3.em,
				style = TextStyle(lineBreak = tipLineBreak),
				modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 10.dp).semantics { heading() },
			)
			Column(
				modifier = Modifier
					.weight(1f, fill = false)
					.verticalScroll(rememberScrollState())
					.padding(horizontal = 24.dp),
			) {
				HelpRow(Icons.AutoMirrored.Outlined.VolumeUp, R.string.first_play_help_volume)
				HelpRow(Icons.Outlined.Headphones, R.string.first_play_help_output)
				HelpRow(Icons.Outlined.GridView, R.string.first_play_help_silent_pads)
			}
			Box(
				modifier = Modifier
					.padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 16.dp)
					.fillMaxWidth()
					.heightIn(min = TIP_MIN_TOUCH)
					.focusRing()
					.background(Blue, RoundedCornerShape(8.dp))
					.clickable(role = Role.Button, onClick = onDismiss)
					.padding(horizontal = 20.dp, vertical = 8.dp),
				contentAlignment = Alignment.Center,
			) {
				Text(
					text = stringResource(R.string.first_play_help_back),
					color = Color.White,
					fontSize = 16.sp,
					fontWeight = FontWeight.Bold,
					textAlign = TextAlign.Center,
					style = TextStyle(lineBreak = tipLineBreak),
				)
			}
		}
	}
}

@Composable
private fun HelpRow(icon: ImageVector, @StringRes text: Int) {
	Row(
		modifier = Modifier.padding(vertical = 10.dp),
		horizontalArrangement = Arrangement.spacedBy(14.dp),
	) {
		Icon(icon, contentDescription = null, tint = PlayPalette.firstPlayGuide, modifier = Modifier.padding(top = 1.dp).size(22.dp))
		Text(
			text = stringResource(text),
			color = Color.White,
			fontSize = 14.sp,
			lineHeight = 1.45.em,
			style = TextStyle(lineBreak = tipLineBreak),
		)
	}
}
