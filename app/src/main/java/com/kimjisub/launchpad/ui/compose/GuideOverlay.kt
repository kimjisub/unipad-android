package com.kimjisub.launchpad.ui.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.Background1
import com.kimjisub.launchpad.ui.theme.PlayPalette
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.ceil

/*
 * The first-play guide over the app's own screen: a scrim with the thing to press left clear and
 * ringed, and a bubble beside it with one sentence and a close button. The scrim takes no touches, so
 * what is under it works as it always does.
 */

/** Where the element marked with [guideTarget] is shown, in the window; null while it is not. */
@Stable
class GuideTarget {
	internal var owner: Any? = null
	internal var size = IntSize.Zero
	internal val requester = BringIntoViewRequester()
	var bounds by mutableStateOf<IntRect?>(null)
		internal set
}

/** Tells [target] where this element is, for a [GuideOverlay] that fills the same window. */
fun Modifier.guideTarget(target: GuideTarget): Modifier =
	this.bringIntoViewRequester(target.requester) then GuideTargetElement(target)

/**
 * Scrolls [targets] into sight for [step], and again after the window's size changed. True once they are
 * where they stay, so the guide does not follow a moving list; [ready] holds it back while a panel opens.
 */
@Composable
fun guideTargetsInSight(step: Any?, targets: List<GuideTarget>, ready: Boolean = true): Boolean {
	val window = LocalWindowInfo.current.containerSize
	val room = with(LocalDensity.current) { GUIDE_SCROLL_ROOM.toPx() }
	var shown by remember { mutableStateOf<Any?>(null) }
	LaunchedEffect(step, window, ready) {
		if (step == null || !ready) {
			shown = null
			return@LaunchedEffect
		}
		try {
			for (target in targets.asReversed()) {
				target.requester.bringIntoView(Rect(-room, -room, target.size.width + room, target.size.height + room))
			}
		} finally {
			// A finger on the list ends the scrolling; the step is shown where the list then is.
			shown = step
		}
	}
	return shown != null && shown == step
}

private data class GuideTargetElement(val target: GuideTarget) : ModifierNodeElement<GuideTargetNode>() {
	override fun create() = GuideTargetNode(target)

	override fun update(node: GuideTargetNode) {
		if (node.target === target) return
		node.release()
		node.target = target
	}

	override fun InspectorInfo.inspectableProperties() {
		name = "guideTarget"
	}
}

private class GuideTargetNode(var target: GuideTarget) : Modifier.Node(), GlobalPositionAwareModifierNode {
	override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
		target.owner = this
		target.size = coordinates.size
		target.bounds = coordinates.boundsInRoot().roundToIntRect().takeIf { it.width > 0 && it.height > 0 }
	}

	override fun onDetach() = release()

	// While one panel fades into the next both carry the mark; the one that leaves must not clear the other's place.
	fun release() {
		if (target.owner !== this) return
		target.owner = null
		target.bounds = null
	}
}

/** The smallest rectangle around this one and [other]. */
internal fun IntRect.union(other: IntRect) = IntRect(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))

/** The cell at [row], [column] of a grid that fills this rectangle. */
internal fun IntRect.gridCell(row: Int, column: Int, rows: Int, columns: Int) = IntRect(
	left + width * column / columns, top + height * row / rows,
	left + width * (column + 1) / columns, top + height * (row + 1) / rows,
)

/**
 * What the guide points at now. Without [text] only the rings are drawn, over the undimmed screen.
 * [round] rings a circular button; [keepClear] is what the bubble avoids covering when it has a choice.
 * The bubble stands beside [beside], the first target unless something wider around it is to stay clear.
 * With [next] there is nothing to press but the bubble's own button.
 */
data class GuideStep(
	val targets: List<IntRect>,
	val text: String?,
	val round: Boolean = false,
	val keepClear: IntRect? = null,
	val beside: IntRect? = targets.firstOrNull(),
	val next: GuideNext? = null,
)

/** The second row of a bubble that only explains: how far the explanations are, and the button to the next. */
data class GuideNext(val progress: String, val label: String)

/**
 * Draws [step] over the whole window it fills. It steps aside while the window is not the one in use, so
 * it never shows behind a permission question or a dialog. With [comingUp] the screen stays dimmed while the
 * next step scrolls into sight, so it does not flash up in between. [onShown] hears that the sentence is on screen.
 */
@Composable
fun GuideOverlay(
	step: GuideStep?, onClose: () -> Unit, modifier: Modifier = Modifier, comingUp: Boolean = false, onNext: () -> Unit = {}, onShown: () -> Unit = {},
) = GuideScale {
	val inUse = LocalWindowInfo.current.isWindowFocused
	val shown = step?.takeIf { inUse && it.targets.isNotEmpty() }
	// The scrim fades out around the place it had; the bubble leaves at once.
	var dimmed by remember { mutableStateOf<GuideStep?>(null) }
	SideEffect { if (shown?.text != null) dimmed = shown }
	val between = comingUp && inUse && shown == null
	val dim by animateFloatAsState(if (shown?.text != null || between) 1f else 0f, tween(GUIDE_FADE_MS), label = "guide")
	BoxWithConstraints(modifier.fillMaxSize()) {
		val density = LocalDensity.current
		val window = IntSize(constraints.maxWidth, constraints.maxHeight)
		val beside = shown?.let { it.beside ?: it.targets.first() }
		val bubble = if (shown?.text != null) guideBubble(shown.text, shown.next, beside!!, shown.keepClear, window) else null
		if (bubble != null) SideEffect(onShown)
		Canvas(Modifier.fillMaxSize()) {
			val scrim = shown?.takeIf { it.text != null } ?: dimmed
			if (dim > 0f && scrim != null) {
				val around = Path().apply {
					fillType = PathFillType.EvenOdd
					addRect(Rect(0f, 0f, size.width, size.height))
					if (!between) scrim.targets.forEach { addRoundRect(guideRing(it, scrim.round, window, density)) }
				}
				drawPath(around, PlayPalette.guideScrim, alpha = dim)
			}
			shown?.targets?.forEach { target ->
				val ring = Path().apply { addRoundRect(guideRing(target, shown.round, window, density)) }
				drawPath(ring, PlayPalette.firstPlayGuide, style = Stroke(GUIDE_RING.toPx()))
			}
			bubble?.place?.let { place ->
				place.side?.let { drawPath(guideTail(place.bounds, beside!!, it, density), PlayPalette.firstPlayGuide) }
			}
		}
		if (bubble != null) GuideBubble(shown!!.text!!, shown.next, bubble, onClose, onNext)
	}
}

@Composable
private fun GuideBubble(sentence: String, next: GuideNext?, bubble: GuideBubbleContent, onClose: () -> Unit, onNext: () -> Unit) {
	val density = LocalDensity.current
	Column(
		Modifier
			.absoluteOffset { bubble.place.bounds.topLeft }
			.requiredSize(with(density) { bubble.place.bounds.width.toDp() }, with(density) { bubble.place.bounds.height.toDp() })
			.testTag("guide_bubble")
			.semantics {
				testTagsAsResourceId = true
				// A screen reader says it when the bubble appears or moves on, and meets it before the screen under it.
				paneTitle = sentence
				isTraversalGroup = true
				traversalIndex = -1f
			}
			.background(PlayPalette.firstPlayGuide, RoundedCornerShape(BUBBLE_CORNER))
			.takeTouches(),
	) {
		Row(Modifier.weight(1f).fillMaxWidth().padding(start = BUBBLE_START), verticalAlignment = Alignment.CenterVertically) {
			// Drawn from the layout it was measured with, so its lines break where the bubble was sized for.
			Box(
				Modifier
					.size(with(density) { bubble.textWidth.toDp() }, with(density) { bubble.text.size.height.toDp() })
					.semantics { text = AnnotatedString(sentence) }
					.drawBehind { drawText(bubble.text) },
			)
			Spacer(Modifier.weight(1f))
			Box(
				Modifier.requiredSize(BUBBLE_CLOSE).focusRing(CircleShape).clickable(role = Role.Button, onClick = onClose).testTag("guide_close"),
				contentAlignment = Alignment.Center,
			) {
				Icon(Icons.Outlined.Close, stringResource(R.string.first_play_coach_close), Modifier.size(20.dp), tint = Background1)
			}
		}
		if (next != null) Row(
			Modifier.fillMaxWidth().height(BUBBLE_CLOSE).padding(start = BUBBLE_START, end = NEXT_END),
			horizontalArrangement = Arrangement.SpaceBetween,
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(next.progress, Modifier.testTag("guide_progress"), style = nextProgress, maxLines = 1, softWrap = false)
			Box(
				Modifier.height(BUBBLE_CLOSE).focusRing(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onNext).testTag("guide_next"),
				contentAlignment = Alignment.Center,
			) {
				Text(
					next.label,
					Modifier.background(Background1, RoundedCornerShape(8.dp)).padding(horizontal = NEXT_PADDING, vertical = 7.dp),
					style = nextLabel, maxLines = 1, softWrap = false,
				)
			}
		}
	}
}

/** Tablets draw the guide a quarter larger. */
@Composable
internal fun GuideScale(content: @Composable () -> Unit) {
	val base = LocalDensity.current
	val scale = if (LocalConfiguration.current.smallestScreenWidthDp >= TABLET_MIN_WIDTH_DP) TABLET_SCALE else 1f
	CompositionLocalProvider(LocalDensity provides Density(base.density * scale, base.fontScale), content = content)
}

/** Keeps a touch on a guide card from reaching the pads or rows under it. */
internal fun Modifier.takeTouches() = pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } }

/** The side of the target a bubble stands on. */
internal enum class GuideSide { RIGHT, LEFT, BELOW, ABOVE }

/** A null [side] is a bubble that had to lie over the target, so it has no tail. */
internal data class GuidePlace(val bounds: IntRect, val side: GuideSide?)

/**
 * Where a bubble goes beside [target] inside [area]: the side it fits on whole, and of those the one that
 * covers least of [keepClear], a side so narrow that the bubble grows over twice as high coming last. [sizeIn] gives its size when at most that wide, or null when a word would not
 * fit. Beside the target it moves down past [keepClear] when its tail, [tailReach] below its top at least,
 * still points at the target. Null when no side holds it.
 */
internal fun placeGuideBubble(
	area: IntRect, target: IntRect, keepClear: IntRect?, gap: Int, maxWidth: Int, tailReach: Int, sizeIn: (Int) -> IntSize?,
): GuidePlace? {
	val highest = (sizeIn(minOf(area.width, maxWidth)) ?: return null).height * 2
	return GuideSide.entries.mapNotNull { side ->
		val room = when (side) {
			GuideSide.RIGHT -> area.right - target.right - gap
			GuideSide.LEFT -> target.left - gap - area.left
			else -> area.width
		}
		val size = sizeIn(minOf(room, maxWidth)) ?: return@mapNotNull null
		val at = when (side) {
			GuideSide.RIGHT -> IntOffset(target.right + gap, target.center.y - size.height / 2)
			GuideSide.LEFT -> IntOffset(target.left - gap - size.width, target.center.y - size.height / 2)
			GuideSide.BELOW -> IntOffset(target.center.x - size.width / 2, target.bottom + gap)
			GuideSide.ABOVE -> IntOffset(target.center.x - size.width / 2, target.top - gap - size.height)
		}
		val centred = IntRect(clampInto(area, at, size), size)
		val lowered = keepClear?.takeIf { (side == GuideSide.RIGHT || side == GuideSide.LEFT) && centred.overlaps(it) }
			?.let { IntRect(IntOffset(centred.left, it.bottom + 1), size) }
			?.takeIf { it.top + tailReach <= target.bottom && it.isInside(area) }
		val bounds = lowered ?: centred
		GuidePlace(bounds, side).takeIf { bounds.isInside(area) && !bounds.overlaps(target.inflate(gap - 1)) }
	}.minWithOrNull(compareBy({ it.bounds.sharedArea(keepClear) }, { it.bounds.height > highest }))
}

private fun clampInto(area: IntRect, at: IntOffset, size: IntSize) = IntOffset(
	at.x.coerceAtMost(area.right - size.width).coerceAtLeast(area.left),
	at.y.coerceAtMost(area.bottom - size.height).coerceAtLeast(area.top),
)

private fun IntRect.isInside(area: IntRect) = left >= area.left && top >= area.top && right <= area.right && bottom <= area.bottom

private fun IntRect.sharedArea(other: IntRect?): Long =
	if (other == null || !overlaps(other)) 0L else intersect(other).let { it.width.toLong() * it.height }

private class GuideBubbleContent(val text: TextLayoutResult, val textWidth: Int, val place: GuidePlace)

/** The bubble for [sentence], smaller only where it would otherwise fit on no side, and over the target only when nothing else holds it. */
@Composable
private fun guideBubble(sentence: String, next: GuideNext?, target: IntRect, keepClear: IntRect?, window: IntSize): GuideBubbleContent {
	val density = LocalDensity.current
	val direction = LocalLayoutDirection.current
	val insets = WindowInsets.safeDrawing
	val locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT
	val measurer = rememberTextMeasurer()
	val margin = with(density) { BUBBLE_MARGIN.roundToPx() }
	val area = IntRect(
		insets.getLeft(density, direction) + margin, insets.getTop(density) + margin,
		window.width - insets.getRight(density, direction) - margin, window.height - insets.getBottom(density) - margin,
	)
	return remember(sentence, next, target, keepClear, area, density, locale, measurer) {
		val gap = with(density) { BUBBLE_GAP.roundToPx() }
		val maxWidth = with(density) { BUBBLE_MAX_WIDTH.roundToPx() }
		val tailReach = with(density) { (BUBBLE_CORNER + GUIDE_TAIL_HALF).roundToPx() }
		val around = with(density) { (BUBBLE_START + BUBBLE_CLOSE).roundToPx() }
		val minHeight = with(density) { BUBBLE_CLOSE.roundToPx() }
		val padding = with(density) { BUBBLE_VERTICAL.roundToPx() * 2 }
		fun words(scale: Float, width: Int) = measureSentence(measurer, sentence, locale, scale, width - around)
		val measured = mutableMapOf<IntSize, TextLayoutResult>()
		fun lineWidth(text: String, style: TextStyle) = measurer.measure(text, style, softWrap = false, maxLines = 1).size.width
		val nextWidth = if (next == null) 0 else with(density) {
			lineWidth(next.progress, nextProgress) + lineWidth(next.label, nextLabel) + (BUBBLE_START * 2 + NEXT_PADDING * 2 + NEXT_END).roundToPx()
		}
		val nextHeight = if (next == null) 0 else minHeight
		fun sizeOf(text: TextLayoutResult) = IntSize(
			maxOf(text.usedWidth() + around, nextWidth), maxOf(minHeight, text.size.height + padding) + nextHeight,
		).also { measured[it] = text }
		for (scale in BUBBLE_TEXT_SCALES) {
			val place = placeGuideBubble(area, target, keepClear, gap, maxWidth, tailReach) { width ->
				words(scale, width)?.let(::sizeOf)?.takeIf { it.width <= width }
			} ?: continue
			val text = measured.getValue(place.bounds.size)
			return@remember GuideBubbleContent(text, text.usedWidth(), place)
		}
		val text = words(BUBBLE_TEXT_SCALES.last(), minOf(maxWidth, area.width))
			?: measurer.measure(sentence, bubbleText, constraints = Constraints(maxWidth = (area.width - around).coerceAtLeast(1)))
		val size = sizeOf(text)
		GuideBubbleContent(text, text.usedWidth(), GuidePlace(IntRect(clampInto(area, IntOffset(target.left, area.bottom), size), size), null))
	}
}

/** [sentence] in lines at most [width] wide with whole words, or null when a word is wider than that. */
private fun measureSentence(measurer: TextMeasurer, sentence: String, locale: Locale, scale: Float, width: Int): TextLayoutResult? {
	if (width <= 0) return null
	val style = bubbleText.copy(fontSize = bubbleText.fontSize * scale)
	if (unbreakablePieces(sentence, locale).any { measurer.measure(it.trimEnd(), style, softWrap = false).size.width > width }) return null
	fun lines(text: String) = measurer.measure(text, style, constraints = Constraints(maxWidth = width))
	return lines(keepHangulWordsWhole(sentence) { text -> lines(text).let { layout -> List(layout.lineCount) { layout.getLineEnd(it) } } })
}

/**
 * The pieces of [text] a line may not break inside, by [locale]'s own line-break rules: words in
 * languages written with spaces or a word dictionary (English, Thai), single characters in Japanese
 * and Chinese. Korean words stay whole, as the bubble breaks Korean only at spaces.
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

/** The longest line's width: a wrapped text reports the whole width it was offered. */
private fun TextLayoutResult.usedWidth(): Int = ceil((0 until lineCount).maxOf { getLineRight(it) }).toInt()

/** The ring's centre line: just outside [target], or along the window's edge where the target reaches it. */
private fun guideRing(target: IntRect, round: Boolean, window: IntSize, density: Density): RoundRect = with(density) {
	val half = GUIDE_RING.toPx() / 2
	val outset = (if (round) GUIDE_ROUND_OUTSET.toPx() else 0f) + half
	val rect = Rect(
		(target.left - outset).coerceAtLeast(half), (target.top - outset).coerceAtLeast(half),
		(target.right + outset).coerceAtMost(window.width - half), (target.bottom + outset).coerceAtMost(window.height - half),
	)
	val shortest = minOf(rect.width, rect.height)
	RoundRect(rect, CornerRadius(if (round) shortest / 2 else minOf(8.dp.toPx(), shortest * GUIDE_CORNER_SHARE)))
}

private fun guideTail(bubble: IntRect, target: IntRect, side: GuideSide, density: Density): Path = with(density) {
	val half = GUIDE_TAIL_HALF.toPx()
	val length = (BUBBLE_GAP - GUIDE_RING - 1.dp).toPx()
	val corner = BUBBLE_CORNER.toPx() + half
	fun along(centre: Int, from: Int, to: Int) = centre.toFloat().coerceAtMost(to - corner).coerceAtLeast(from + corner)
	// One pixel into the bubble, so no seam shows between the two.
	Path().apply {
		if (side == GuideSide.RIGHT || side == GuideSide.LEFT) {
			val y = along(target.center.y, bubble.top, bubble.bottom)
			val (base, tip) = if (side == GuideSide.RIGHT) bubble.left + 1f to bubble.left - length else bubble.right - 1f to bubble.right + length
			moveTo(base, y - half); lineTo(tip, y); lineTo(base, y + half)
		} else {
			val x = along(target.center.x, bubble.left, bubble.right)
			val (base, tip) = if (side == GuideSide.BELOW) bubble.top + 1f to bubble.top - length else bubble.bottom - 1f to bubble.bottom + length
			moveTo(x - half, base); lineTo(x, tip); lineTo(x + half, base)
		}
		close()
	}
}

private val bubbleText = TextStyle(
	color = Background1, fontSize = 16.sp, fontWeight = FontWeight.Bold, lineHeight = 1.3.em, lineBreak = phraseLineBreak,
)
private val nextProgress = TextStyle(color = Background1, fontSize = 13.sp)
private val nextLabel = TextStyle(color = PlayPalette.firstPlayGuide, fontSize = 14.sp, fontWeight = FontWeight.Bold)
private val BUBBLE_TEXT_SCALES = listOf(1f, 0.85f, 0.7f, 0.55f)
private val BUBBLE_MAX_WIDTH = 320.dp
private val BUBBLE_MARGIN = 8.dp
private val BUBBLE_GAP = 14.dp
private val BUBBLE_START = 16.dp
private val BUBBLE_VERTICAL = 10.dp
private val BUBBLE_CORNER = 12.dp
private val BUBBLE_CLOSE: Dp = 48.dp
private val NEXT_PADDING = 14.dp
private val NEXT_END = 10.dp
/** Kept in sight around a target, for its ring. */
private val GUIDE_SCROLL_ROOM = 12.dp
private val GUIDE_RING = 3.dp
private val GUIDE_TAIL_HALF = 8.dp
private val GUIDE_ROUND_OUTSET = 4.dp
private const val GUIDE_CORNER_SHARE = 0.18f
internal const val GUIDE_FADE_MS = 180
private const val TABLET_SCALE = 1.25f
private const val TABLET_MIN_WIDTH_DP = 600
