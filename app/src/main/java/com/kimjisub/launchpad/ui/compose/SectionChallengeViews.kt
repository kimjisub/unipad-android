package com.kimjisub.launchpad.ui.compose

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.Background1
import com.kimjisub.launchpad.ui.theme.Background2
import com.kimjisub.launchpad.ui.theme.Blue
import com.kimjisub.launchpad.ui.theme.DarkSurface
import com.kimjisub.launchpad.ui.theme.DarkSurfaceHighest
import com.kimjisub.launchpad.ui.theme.Gray1
import com.kimjisub.launchpad.ui.theme.Green
import com.kimjisub.launchpad.ui.theme.PlayPalette
import com.kimjisub.launchpad.viewmodel.SectionChallenge
import com.kimjisub.launchpad.viewmodel.SectionChallenge.Phase
import kotlin.math.min

/*
 * "Section challenge" on the play screen: a panel beside the pads (above them in a tall window, a
 * card over them while nothing can be pressed in a small one) and the marks on the pads.
 */

/** How the panel is laid out in the free space around the pads. */
enum class ChallengeForm {
	/** A column beside the pads with every sentence. */
	SIDE,

	/** A narrow column beside the pads: short words while playing, a card over the pads otherwise. */
	NARROW,

	/** A row above the pads. */
	TOP,

	/** Hardly any room: the count and a pause icon while playing, a card otherwise. */
	MINIMAL;

	companion object {
		/** [left] and [top] are the free space beside and above the pads. */
		fun choose(leftWidth: Dp, topHeight: Dp): ChallengeForm = when {
			leftWidth >= 200.dp -> SIDE
			topHeight >= 220.dp -> TOP
			leftWidth >= 108.dp -> NARROW
			else -> MINIMAL
		}
	}
}

private val wholeWords = LineBreak.Paragraph.copy(wordBreak = LineBreak.WordBreak.Phrase)
private val titleStyle = TextStyle(color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, lineHeight = 1.25.em, lineBreak = wholeWords)
private val countStyle = titleStyle
private val bodyStyle = TextStyle(color = Color.White, fontSize = 14.sp, lineHeight = 1.4.em, lineBreak = wholeWords)
private val mutedStyle = bodyStyle.copy(color = Gray1)
// White on the app's blue is readable only at this size and weight.
private val primaryStyle = TextStyle(color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineBreak = wholeWords)
private val secondaryStyle = TextStyle(color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center, lineBreak = wholeWords)

private val SCRIM_REACH = 200.dp
private val BUTTON_HEIGHT = 48.dp
private val BUTTON_GAP = 8.dp
private val PANEL_SHAPE = RoundedCornerShape(12.dp)
private val BUTTON_SHAPE = RoundedCornerShape(8.dp)

private class Action(@param:StringRes val label: Int, val enabled: Boolean = true, @param:StringRes val shortLabel: Int? = null, val run: () -> Unit)

/** What a phase says and offers, in reading order; the first action is the main one. */
private class Page(val title: String, val details: List<Pair<String, TextStyle>>, val actions: List<Action>, val marks: Boolean = false, val done: Boolean = false, val count: Boolean = false)

@Composable
private fun page(challenge: SectionChallenge, packTitle: String): Page? {
	val back = Action(R.string.challenge_back_to_free_play, shortLabel = R.string.challenge_back_short, run = challenge::leave)
	@Composable fun body(@StringRes text: Int, vararg args: Any) = stringResource(text, *args) to bodyStyle
	return when (challenge.phase) {
		Phase.OFF, Phase.RUNNING -> null
		Phase.SELECT -> Page(
			stringResource(R.string.challenge_select_title),
			listOf(
				stringResource(
					R.string.challenge_select_detail, packTitle,
					stringResource(R.string.challenge_section_name, challenge.offered?.listing?.number ?: 1),
				) to mutedStyle,
				body(R.string.challenge_select_text),
			),
			listOf(Action(R.string.challenge_prepare, run = challenge::prepare), back),
		)
		Phase.PREPARING -> Page(
			stringResource(R.string.challenge_preparing_title),
			listOf(stringResource(if (challenge.again) R.string.challenge_preparing_again_text else R.string.challenge_preparing_text) to mutedStyle),
			if (challenge.again) listOf(back) else listOf(Action(R.string.challenge_start, enabled = false) {}, back),
		)
		Phase.READY -> if (challenge.again) Page(
			stringResource(R.string.challenge_ready_again_title),
			listOf(body(R.string.challenge_ready_again_text)),
			listOf(Action(R.string.challenge_start_from_beginning, run = challenge::start), back),
		) else Page(
			stringResource(R.string.challenge_ready_title),
			listOf(body(R.string.challenge_ready_text)),
			listOf(Action(R.string.challenge_start, run = challenge::start), back),
			marks = true,
		)
		Phase.PAUSED -> Page(
			stringResource(R.string.challenge_paused_title),
			listOf(body(R.string.challenge_paused_text)),
			listOf(Action(R.string.challenge_continue, run = challenge::resume), Action(R.string.challenge_start_over, run = challenge::startOver), back),
			count = true,
		)
		Phase.LEAVE_FOR_CHAIN -> Page(
			stringResource(R.string.challenge_chain_title),
			listOf(body(R.string.challenge_chain_text)),
			listOf(Action(R.string.challenge_keep_playing, run = challenge::keepPlaying), back),
		)
		Phase.LOST -> Page(
			stringResource(R.string.challenge_lost_title),
			listOf(body(R.string.challenge_lost_text)),
			listOf(Action(R.string.challenge_prepare_again, run = challenge::prepare), back),
			count = true,
		)
		Phase.SOUND_UNCONFIRMED -> Page(
			stringResource(R.string.challenge_unconfirmed_title),
			listOf(body(R.string.challenge_unconfirmed_text)),
			listOf(Action(R.string.challenge_prepare_again, run = challenge::prepare), back),
		)
		Phase.FAILED -> Page(
			stringResource(R.string.challenge_failed_title),
			listOf(body(R.string.challenge_failed_text)),
			listOf(Action(R.string.challenge_failed_retry, run = challenge::prepare), back),
		)
		Phase.DAMAGED -> Page(
			stringResource(R.string.challenge_damaged_title),
			listOf(body(R.string.challenge_damaged_text)),
			listOf(Action(R.string.challenge_failed_retry, run = challenge::prepare), back),
		)
		Phase.NO_SECTION -> Page(stringResource(R.string.challenge_none_title), listOf(body(R.string.challenge_none_text)), listOf(back))
		Phase.COMPLETED -> Page(
			stringResource(R.string.challenge_completed_title),
			listOf(pluralStringResource(R.plurals.challenge_completed_text, challenge.total, challenge.total) to bodyStyle),
			listOf(Action(R.string.challenge_try_again, run = challenge::tryAgain), back),
			done = true, count = true,
		)
		Phase.RETRY -> Page(
			stringResource(R.string.challenge_retry_title),
			listOf(body(R.string.challenge_retry_text)),
			listOf(Action(R.string.challenge_prepare, run = challenge::prepare), back),
		)
		Phase.PACK_GONE -> Page(
			stringResource(R.string.challenge_gone_title),
			listOf(body(R.string.challenge_gone_text)),
			listOf(Action(R.string.challenge_go_to_list, run = challenge::goToPackList)),
		)
	}
}

/**
 * Everything the challenge draws, over the play area. [pads] is the pad grid with [rows] by
 * [columns] pads and [free] the free column beside it or row above it, for [form]. It takes no
 * touches on the pads while a target can be pressed.
 */
@Composable
fun SectionChallengeOverlay(
	challenge: SectionChallenge,
	packTitle: String,
	rows: Int,
	columns: Int,
	pads: IntRect,
	free: IntRect,
	form: ChallengeForm,
	modifier: Modifier = Modifier,
) {
	if (!challenge.active || pads.isEmpty) return
	Box(modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
		val running = challenge.phase == Phase.RUNNING
		val page = page(challenge, packTitle)
		val card = !running && (form == ChallengeForm.NARROW || form == ChallengeForm.MINIMAL)
		if (challenge.showsTargets) TargetMarks(challenge, rows, columns, pads)
		// Paused pads look and are out of play.
		if (challenge.phase == Phase.PAUSED && !card) Box(Modifier.place(pads).background(Color.Black.copy(alpha = 0.5f)))
		when {
			card && page != null -> Box(
				// The play area keeps clear of the screen's edges and bars; the scrim does not.
				Modifier.fillMaxSize().drawBehind {
					val reach = SCRIM_REACH.toPx()
					drawRect(PlayPalette.optionScrim, Offset(-reach, -reach), Size(size.width + 2 * reach, size.height + 2 * reach))
				}.clickable(enabled = false) {},
				contentAlignment = Alignment.Center,
			) { Card(challenge, page) }
			running -> RunningPanel(challenge, form, Modifier.place(free))
			page != null -> PagePanel(challenge, page, form, Modifier.place(free))
		}
	}
	// The end of the target's frame: only a press after this counts for it.
	if (challenge.phase == Phase.RUNNING) {
		val completed = challenge.completed
		LaunchedEffect(completed) {
			withFrameNanos { }
			challenge.targetShown(completed)
		}
	}
}

@Composable
private fun Modifier.place(bounds: IntRect): Modifier {
	val density = LocalDensity.current
	return offset { IntOffset(bounds.left, bounds.top) }.size(with(density) { bounds.width.toDp() }, with(density) { bounds.height.toDp() })
}

@Composable
private fun PagePanel(challenge: SectionChallenge, page: Page, form: ChallengeForm, modifier: Modifier) {
	Column(modifier.background(DarkSurface, PANEL_SHAPE).padding(16.dp).semantics { isTraversalGroup = true }) {
		Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) { PageText(challenge, page) }
		Spacer(Modifier.height(BUTTON_GAP))
		if (form == ChallengeForm.TOP) Actions(page, Modifier.widthIn(max = 400.dp)) else Actions(page, Modifier.fillMaxWidth())
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Card(challenge: SectionChallenge, page: Page) {
	Column(
		Modifier.padding(16.dp).widthIn(max = 560.dp).background(DarkSurface, PANEL_SHAPE).padding(20.dp).semantics { isTraversalGroup = true },
	) {
		// The main action ends the row, so it is drawn last. Tab follows the drawing, so the card sets its
		// own keyboard order: the title, then the actions main first, and round again, as the card covers
		// the screen. A reader follows the traversal indexes.
		val titleFocus = remember { FocusRequester() }
		val actionFocus = remember(page.actions.size) { List(page.actions.size) { FocusRequester() } }
		val order = listOf(titleFocus) + page.actions.indices.filter { page.actions[it].enabled }.map { actionFocus[it] }
		fun inOrder(focus: FocusRequester): FocusProperties.() -> Unit {
			val at = order.indexOf(focus)
			if (at < 0) return {}
			return {
				next = order[(at + 1) % order.size]
				previous = order[(at + order.size - 1) % order.size]
			}
		}
		Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
			PageText(challenge, page, titleFocus, inOrder(titleFocus))
		}
		Spacer(Modifier.height(16.dp))
		FlowRow(
			Modifier.fillMaxWidth(),
			horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP, Alignment.End),
			verticalArrangement = Arrangement.spacedBy(BUTTON_GAP),
		) {
			page.actions.indices.reversed().forEach { index ->
				val focus = actionFocus[index]
				ActionButton(
					page.actions[index], main = index == 0, third = index == 2, short = true,
					modifier = Modifier.focusRequester(focus).focusProperties(inOrder(focus)).semantics { traversalIndex = index.toFloat() },
				)
			}
		}
	}
}

@Composable
private fun PageText(challenge: SectionChallenge, page: Page, titleFocus: FocusRequester = remember { FocusRequester() }, titleOrder: FocusProperties.() -> Unit = {}) {
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		if (page.done) Box(Modifier.size(34.dp).background(Green, CircleShape), contentAlignment = Alignment.Center) {
			Icon(Icons.Filled.Check, contentDescription = null, tint = Background1, modifier = Modifier.size(20.dp))
		}
		Text(page.title, style = titleStyle, modifier = Modifier.testTag("challenge_title").focusRequester(titleFocus).focusProperties(titleOrder).focusable().semantics { heading() })
	}
	for ((text, style) in page.details) {
		Spacer(Modifier.height(8.dp))
		Text(text, style = style)
	}
	if (page.marks) {
		Spacer(Modifier.height(10.dp))
		Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.clearAndSetSemantics { }) {
			MarkSample("1", dashed = false)
			MarkSample("2", dashed = true)
		}
	}
	if (page.count) {
		Spacer(Modifier.height(14.dp))
		Text(stringResource(R.string.challenge_progress, challenge.completed, challenge.total), style = countStyle)
		Spacer(Modifier.height(8.dp))
		ProgressBar(challenge)
	}
	// A new page takes the keyboard's focus with its title, as it takes the screen.
	LaunchedEffect(challenge.phase) { runCatching { titleFocus.requestFocus() } }
}

@Composable
private fun Actions(page: Page, modifier: Modifier) {
	Column(modifier, verticalArrangement = Arrangement.spacedBy(BUTTON_GAP)) {
		page.actions.forEachIndexed { index, action ->
			ActionButton(action, main = index == 0 && action.enabled && !isBack(action), third = index == 2, modifier = Modifier.fillMaxWidth())
		}
	}
}

private fun isBack(action: Action) = action.label == R.string.challenge_back_to_free_play

@Composable
private fun ActionButton(action: Action, main: Boolean, third: Boolean, modifier: Modifier = Modifier, short: Boolean = false) {
	val name = stringResource(action.label)
	val large = LocalDensity.current.fontScale >= LARGE_TEXT
	val shown = if (short && large && action.shortLabel != null) stringResource(action.shortLabel) else name
	val primary = main && action.enabled && !isBack(action)
	val fill = when {
		!action.enabled -> DISABLED_FILL
		primary -> Blue
		third -> Color.Transparent
		else -> Background2
	}
	val style = when {
		!action.enabled -> primaryStyle.copy(color = DISABLED_TEXT)
		primary -> primaryStyle
		third -> secondaryStyle.copy(textDecoration = TextDecoration.Underline)
		else -> secondaryStyle
	}
	Box(
		modifier
			.heightIn(min = BUTTON_HEIGHT)
			.focusRing(BUTTON_SHAPE)
			.background(fill, BUTTON_SHAPE)
			.clickable(enabled = action.enabled, role = Role.Button, onClick = action.run)
			.semantics {
				if (shown != name) contentDescription = name
				if (!action.enabled) disabled()
			}
			.padding(horizontal = 14.dp, vertical = 8.dp),
		contentAlignment = Alignment.Center,
	) { Text(shown, style = style, modifier = if (shown != name) Modifier.clearAndSetSemantics { } else Modifier) }
}

@Composable
private fun RunningPanel(challenge: SectionChallenge, form: ChallengeForm, modifier: Modifier) {
	Column(
		modifier.background(DarkSurface, PANEL_SHAPE).padding(if (form == ChallengeForm.SIDE || form == ChallengeForm.TOP) 16.dp else 8.dp).semantics { isTraversalGroup = true },
	) {
		Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
			val long = form == ChallengeForm.SIDE || form == ChallengeForm.TOP
			Text(
				stringResource(if (long) R.string.challenge_progress else R.string.challenge_progress_short, challenge.completed, challenge.total),
				style = if (long) countStyle else countStyle.copy(fontSize = 15.sp),
				modifier = Modifier.testTag("challenge_count"),
			)
			Spacer(Modifier.height(8.dp))
			ProgressBar(challenge)
			if (form != ChallengeForm.MINIMAL) {
				Spacer(Modifier.height(14.dp))
				if (long) {
					Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
						Text(stringResource(R.string.challenge_current_target), style = bodyStyle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f, fill = false))
						MarkSample("1", dashed = false)
					}
					Spacer(Modifier.height(6.dp))
					Text(stringResource(R.string.challenge_press_text), style = mutedStyle)
				} else {
					@OptIn(ExperimentalLayoutApi::class)
					FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
						Text(stringResource(R.string.challenge_target_short_before), style = bodyStyle)
						MarkSample("1", dashed = false)
						Text(stringResource(R.string.challenge_target_short_after), style = bodyStyle)
					}
				}
			}
		}
		Spacer(Modifier.height(BUTTON_GAP))
		val name = stringResource(R.string.challenge_pause)
		Row(
			Modifier
				.then(if (form == ChallengeForm.TOP) Modifier.widthIn(min = 240.dp) else Modifier.fillMaxWidth())
				.heightIn(min = BUTTON_HEIGHT)
				.focusRing(BUTTON_SHAPE)
				.background(Background2, BUTTON_SHAPE)
				.clickable(role = Role.Button, onClick = challenge::pause)
				.semantics { contentDescription = name }
				.padding(horizontal = 4.dp, vertical = 8.dp),
			horizontalArrangement = Arrangement.Center,
			verticalAlignment = Alignment.CenterVertically,
		) {
			Icon(Icons.Filled.Pause, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
			if (form != ChallengeForm.MINIMAL) Text(
				stringResource(if (form == ChallengeForm.NARROW) R.string.challenge_pause_short else R.string.challenge_pause),
				style = secondaryStyle,
				modifier = Modifier.padding(start = 6.dp).clearAndSetSemantics { },
			)
		}
	}
}

@Composable
private fun ProgressBar(challenge: SectionChallenge) {
	val fraction = if (challenge.total > 0) challenge.completed.toFloat() / challenge.total else 0f
	Canvas(Modifier.fillMaxWidth().height(5.dp).clearAndSetSemantics { }) {
		val radius = CornerRadius(size.height / 2)
		drawRoundRect(Background2, cornerRadius = radius)
		if (fraction > 0f) drawRoundRect(PlayPalette.accent, size = Size(size.width * fraction, size.height), cornerRadius = radius)
	}
}

@Composable
private fun MarkSample(number: String, dashed: Boolean) {
	// A mark like the one on the pads: it does not grow with the text size.
	Box(Modifier.size(26.dp).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
		Mark(number, dashed, 26.dp)
	}
}

@Composable
private fun Mark(number: String, dashed: Boolean, cell: Dp) {
	val color = if (dashed) Gray1 else Color.White
	Box(Modifier.size(cell), contentAlignment = Alignment.Center) {
		Canvas(Modifier.fillMaxSize()) {
			val line = min(3.dp.toPx(), size.minDimension * 0.1f)
			val casing = line * 2
			val effect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(size.minDimension * 0.14f, size.minDimension * 0.09f)) else null
			fun outline(width: Float, tint: Color, dash: PathEffect?) = drawRoundRect(
				tint,
				topLeft = Offset(casing / 2, casing / 2),
				size = Size(size.width - casing, size.height - casing),
				cornerRadius = CornerRadius(size.minDimension * 0.14f),
				style = Stroke(width, pathEffect = dash),
			)
			// A dark casing keeps the mark readable on a lit pad and on a light theme.
			outline(casing, Background1, null)
			outline(line, color, effect)
		}
		val size = with(LocalDensity.current) { (cell * 0.36f).toSp() }
		Box(Modifier.size(cell * 0.56f).background(DarkSurfaceHighest, RoundedCornerShape(cell * 0.12f)), contentAlignment = Alignment.Center) {
			Text(number, color = color, fontSize = size, lineHeight = size, fontWeight = FontWeight.Bold)
		}
	}
}

/** The current and next target on the pads. Touches go through to the pads; keys, switches and readers press the current one here. */
@Composable
private fun TargetMarks(challenge: SectionChallenge, rows: Int, columns: Int, pads: IntRect) {
	val cellWidth = pads.width / columns.coerceAtLeast(1)
	val cellHeight = pads.height / rows.coerceAtLeast(1)
	val cell = with(LocalDensity.current) { min(cellWidth, cellHeight).toDp() }
	fun at(x: Int, y: Int) = IntOffset(
		pads.left + y * cellWidth + (cellWidth - min(cellWidth, cellHeight)) / 2,
		pads.top + x * cellHeight + (cellHeight - min(cellWidth, cellHeight)) / 2,
	)
	challenge.next?.let { next ->
		Box(Modifier.offset { at(next.x, next.y) }.size(cell).testTag("challenge_next").clearAndSetSemantics { }) { Mark("2", dashed = true, cell) }
	}
	val current = challenge.current ?: return
	val running = challenge.phase == Phase.RUNNING
	val description = stringResource(R.string.challenge_target_description, current.x + 1, current.y + 1, challenge.completed, challenge.total)
	val focus = remember { FocusRequester() }
	if (running) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
	DisposableEffect(Unit) { onDispose { challenge.release(SectionChallenge.KEY_INPUT) } }
	Box(
		Modifier
			.offset { at(current.x, current.y) }
			.size(cell)
			.testTag("challenge_target")
			.focusRing()
			.focusRequester(focus)
			.onKeyEvent { event ->
				if (event.key != Key.Enter && event.key != Key.NumPadEnter && event.key != Key.Spacebar && event.key != Key.DirectionCenter) return@onKeyEvent false
				when (event.type) {
					// A key held down repeats its press; only the first one is the person's.
					KeyEventType.KeyDown -> if (event.nativeKeyEvent.repeatCount == 0) challenge.press(current.x, current.y, SectionChallenge.KEY_INPUT)
					KeyEventType.KeyUp -> challenge.release(SectionChallenge.KEY_INPUT)
				}
				true
			}
			.focusable(enabled = running)
			.clearAndSetSemantics {
				contentDescription = description
				role = Role.Button
				if (running) onClick {
					challenge.press(current.x, current.y, SectionChallenge.SWITCH_INPUT)
					challenge.release(SectionChallenge.SWITCH_INPUT)
					true
				} else disabled()
			},
	) { Mark("1", dashed = false, cell) }
}

private val DISABLED_FILL = Color(0xFF2A3446)
private val DISABLED_TEXT = Color(0xFF7F8BA0)
private const val LARGE_TEXT = 1.3f
