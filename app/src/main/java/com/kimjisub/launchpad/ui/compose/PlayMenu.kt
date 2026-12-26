package com.kimjisub.launchpad.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.tool.PlayMenuLayout
import com.kimjisub.launchpad.ui.theme.PlayPalette
import com.kimjisub.launchpad.ui.theme.Red

object PlayModeSelectorTags {
	const val SELECTOR = "play_mode_selector"
}

/**
 * A line of the menu's list. A play mode has [selected] set; a line that opens something has null. A
 * mode that cannot be chosen now carries [unavailableReason]: it is dimmed, says why, and does nothing
 * when pressed.
 */
class PlayMenuRow(
	val label: String,
	@param:DrawableRes val icon: Int,
	val tag: String,
	val selected: Boolean? = null,
	val enabled: Boolean = true,
	val unavailableReason: String? = null,
	val onClick: () -> Unit,
)

/** A round button of the menu: a switch, or a plain button where [checked] is null. */
class PlayMenuSwitch(
	val label: String,
	@param:DrawableRes val icon: Int,
	val tag: String,
	val checked: Boolean? = null,
	val locked: Boolean = false,
	val onLongClick: (() -> Unit)? = null,
	val onLongClickLabel: String? = null,
	val onClick: () -> Unit,
)

/** What is wrong, above the modes: a line that opens its list, or a state with the one thing that helps ([action]). */
class PlayMenuProblem(
	val label: String,
	val tag: String,
	val action: String? = null,
	val actionTag: String? = null,
	val onClick: () -> Unit,
)

class PlayMenuContent(
	val title: String,
	val producer: String,
	val size: String,
	val problems: List<PlayMenuProblem>,
	val rows: List<PlayMenuRow>,
	val switches: List<PlayMenuSwitch>,
	val onTraceOptions: (() -> Unit)?,
	/** Room for the trace options button is kept while the pack has the trace switch, so turning it on moves nothing. */
	val keepsTraceButton: Boolean,
	val onClose: () -> Unit,
	val onQuit: () -> Unit,
)

private val BAR = 48.dp
private val MARGIN = 8.dp
private val GAP = 4.dp
private val ROW_START = 14.dp
private val ROW_ICON = 22.dp
private val ROW_ICON_GAP = 12.dp
private val ROW_END = 8.dp
private val ROW_MIN_WIDTH = 132.dp
private val ROW_TEXT_PADDING = 6.dp
private val TITLE_MIN_WIDTH = 96.dp
private val CIRCLE = 44.dp
private val CIRCLE_ICON = 22.dp
private val CIRCLE_LABEL_GAP = 2.dp
private val CELL_MIN_WIDTH = 52.dp
private val CELL_LABEL_PADDING = 2.dp
/** The "!" of a problem and the space after it. */
private val PROBLEM_MARK = 18.dp
/** A problem's action beside its state, in a wide list. */
private val ACTION_WIDTH = 112.dp
/** The widest a page of the menu that covers the window gets. */
private val PAGE_WIDTH = 480.dp
private const val ROW_LINES = 2
private const val CELL_LINES = 3
private const val SCAN_STEPS = 12
/** Wider than any window, and within what [Constraints] can hold beside an unlimited height. */
private const val ONE_LINE_WIDTH = 30_000
// As dim as the play button while it cannot start.
private const val UNAVAILABLE_ALPHA = 0.4f

private val TitleStyle = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
private val SubtitleStyle = TextStyle(fontSize = 10.sp, lineHeight = 13.sp)
private val RowStyle = TextStyle(fontSize = 13.sp, lineHeight = 17.sp)
private val CellStyle = TextStyle(fontSize = 10.sp, lineHeight = 12.sp, textAlign = TextAlign.Center)

/** Scripts written without spaces may break between any two letters; the others only at a space or hyphen. */
private val SCRIPTS_WITHOUT_SPACES = setOf<Character.UnicodeBlock?>(
	Character.UnicodeBlock.HIRAGANA, Character.UnicodeBlock.KATAKANA, Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS,
	Character.UnicodeBlock.THAI, Character.UnicodeBlock.MYANMAR,
)

private fun breaksAnywhere(c: Char): Boolean = Character.UnicodeBlock.of(c) in SCRIPTS_WITHOUT_SPACES

private fun TextMeasurer.linesAt(text: String, style: TextStyle, width: Int): Int? {
	val layout = measure(text, style, constraints = Constraints(maxWidth = width))
	val whole = (0 until layout.lineCount - 1).all { line ->
		val end = layout.getLineEnd(line)
		val before = text[end - 1]
		val after = text[end]
		before.isWhitespace() || after.isWhitespace() || before == '-' || breaksAnywhere(before) || breaksAnywhere(after)
	}
	return layout.lineCount.takeIf { whole }
}

/**
 * The widths at which [text] takes one line, then two and so on up to [maxLines], each breaking only
 * between words. A label is drawn at the first of them that fits its place: given the whole place, a
 * line could end inside a Korean word. Where no narrower width breaks well, the wider one is repeated.
 */
internal fun TextMeasurer.labelWidths(text: String, style: TextStyle, maxLines: Int): List<Int> {
	fun widthOf(part: String) = measure(part, style, softWrap = false).size.width + 1
	val single = widthOf(text)
	val narrower = if (text.any(::breaksAnywhere)) (1 until SCAN_STEPS).map { single * it / SCAN_STEPS }
	else {
		// A line is as wide as the words on it, so only the widths of runs of words matter.
		val words = text.split(' ')
		words.indices.flatMap { from -> (from + 1..words.size).map { to -> words.subList(from, to).joinToString(" ") } }
			.distinct().filter { it != text }.map(::widthOf)
	}
	val lines = narrower.filter { it in 1 until single }.distinct().sorted().mapNotNull { width -> linesAt(text, style, width)?.let { width to it } }
	return (1..maxLines).map { most -> if (most == 1) single else lines.firstOrNull { it.second <= most }?.first ?: single }
}

private fun TextMeasurer.heightAt(text: String, style: TextStyle, width: Int): Int =
	measure(text, style, constraints = Constraints(maxWidth = width.coerceAtLeast(1))).size.height

/** Measures the label no wider than the first of [widths] that fits its place. */
private fun Modifier.labelWidth(widths: List<Int>): Modifier = layout { measurable, constraints ->
	val width = widths.firstOrNull { it <= constraints.maxWidth } ?: constraints.maxWidth
	val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = width))
	layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

internal fun playMenuNeeds(content: PlayMenuContent, measurer: TextMeasurer, density: Density): PlayMenuLayout.Needs = with(density) {
	val bar = maxOf(
		BAR.roundToPx(),
		measurer.heightAt(content.title, TitleStyle, ONE_LINE_WIDTH).let { title ->
			title + measurer.heightAt(content.size, SubtitleStyle, ONE_LINE_WIDTH)
		} + 2.dp.roundToPx(),
	)
	val besideLabel = (ROW_START + ROW_ICON + ROW_ICON_GAP + ROW_END).roundToPx()
	val labels = content.rows.map { it.label }
	val rowWidth = maxOf(
		ROW_MIN_WIDTH.roundToPx(),
		(labels.maxOfOrNull { measurer.labelWidths(it, RowStyle, ROW_LINES).last() } ?: 0) + besideLabel,
	)
	val rowHeight = maxOf(
		BAR.roundToPx(),
		(labels.maxOfOrNull { measurer.heightAt(it, RowStyle, rowWidth - besideLabel) } ?: 0) + 2 * ROW_TEXT_PADDING.roundToPx(),
	)
	val besideText = ROW_START.roundToPx() + ROW_END.roundToPx() + PROBLEM_MARK.roundToPx()
	val problems = listOf(1, 2).map { columns ->
		val textWidth = columns * rowWidth - besideText
		content.problems.sumOf {
			val padding = 2 * ROW_TEXT_PADDING.roundToPx()
			when {
				it.action == null -> maxOf(BAR.roundToPx(), measurer.heightAt(it.label, RowStyle, textWidth) + padding)
				// The action goes under the state in a narrow list and beside it in a wide one.
				columns == 1 -> measurer.heightAt(it.label, RowStyle, textWidth) + ROW_TEXT_PADDING.roundToPx() + BAR.roundToPx()
				else -> maxOf(
					BAR.roundToPx(),
					measurer.heightAt(it.label, RowStyle, textWidth - ACTION_WIDTH.roundToPx()) + padding,
				)
			}
		}
	}
	val names = content.switches.map { it.label to measurer.labelWidths(it.label, CellStyle, CELL_LINES) }
	val cells = (0 until CELL_LINES).map { lines ->
		val label = names.maxOfOrNull { (_, widths) -> widths[lines] } ?: 0
		val width = maxOf(CELL_MIN_WIDTH.roundToPx(), label + 2 * CELL_LABEL_PADDING.roundToPx())
		val inside = width - 2 * CELL_LABEL_PADDING.roundToPx()
		val text = names.maxOfOrNull { (name, widths) -> measurer.heightAt(name, CellStyle, widths.first { it <= inside }) } ?: 0
		PlayMenuLayout.Cell(width, CIRCLE.roundToPx() + CIRCLE_LABEL_GAP.roundToPx() + text + CELL_LABEL_PADDING.roundToPx())
	}.distinct()
	PlayMenuLayout.Needs(
		bar = bar,
		titleWidth = TITLE_MIN_WIDTH.roundToPx(),
		buttons = if (content.keepsTraceButton) 2 else 1,
		problems = problems,
		rows = content.rows.size,
		rowWidth = rowWidth,
		rowHeight = rowHeight,
		switches = content.switches.size,
		cells = cells,
		margin = MARGIN.roundToPx(),
		gap = GAP.roundToPx(),
		maxListWidth = maxOf(rowWidth, 240.dp.roundToPx()),
		maxCellWidth = maxOf(cells.first().width, 76.dp.roundToPx()),
		comfortableHeight = 400.dp.roundToPx(),
		maxSwitchGap = 10.dp.roundToPx(),
	)
}

@Composable
internal fun rememberPlayMenuNeeds(content: PlayMenuContent): PlayMenuLayout.Needs {
	val measurer = rememberTextMeasurer()
	val density = LocalDensity.current
	val texts = listOf(content.title, content.size) + content.problems.flatMap { listOf(it.label, it.action) } + content.rows.map { it.label } +
		content.switches.map { it.label }
	return remember(texts, content.keepsTraceButton, density, measurer) { playMenuNeeds(content, measurer, density) }
}

/**
 * The open play menu, drawn over the whole play screen: [menu] says where its parts go. Between them
 * nothing is drawn and nothing takes a touch, so the pads stay in view and a press there reaches the
 * screen's own "press outside" layer.
 *
 * @param obstacle a notice lying over the window's bottom; the parts under it end above it
 * @param listPage replaces the list (its bars too) while a small page of the menu is open
 * @param page covers the whole window while a page that needs room is open
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PlayMenu(
	menu: PlayMenuLayout.Menu,
	needs: PlayMenuLayout.Needs,
	content: PlayMenuContent,
	colors: PlayPalette.MenuColors,
	open: Boolean,
	scroll: ScrollState,
	insets: IntRect,
	obstacle: IntRect?,
	listPage: (@Composable ColumnScope.() -> Unit)?,
	page: (@Composable ColumnScope.() -> Unit)?,
) {
	val density = LocalDensity.current
	fun IntRect.clear(): IntRect =
		if (obstacle != null && obstacle.overlaps(this)) copy(bottom = (obstacle.top - needs.gap).coerceIn(top, bottom)) else this
	Box(Modifier.fillMaxSize()) {
		Boards(menu, needs, colors, open, whole = page != null)
		// Inside the margins, so what waits in the window's corner for screen readers stays clear of the menu.
		val pad = with(density) {
			Modifier.absolutePadding(
				(insets.left + needs.margin).toDp(), (insets.top + needs.margin).toDp(),
				(insets.right + needs.margin).toDp(), (insets.bottom + needs.margin).toDp(),
			)
		}
		val origin = IntOffset(insets.left + needs.margin, insets.top + needs.margin)
		Box(pad.fillMaxSize().testTag("play_options").semantics { testTagsAsResourceId = true }) {
			if (page != null) {
				val height = obstacle?.let { with(density) { (it.top - needs.gap - origin.y).coerceAtLeast(0).toDp() } } ?: Dp.Infinity
				Column(
					Modifier.align(Alignment.TopCenter).width(PAGE_WIDTH).heightIn(max = height).fillMaxHeight(),
					content = page,
				)
				return@Box
			}
			fun part(rect: IntRect, index: Float) = with(density) {
				Modifier
					.align(AbsoluteAlignment.TopLeft)
					.absoluteOffset { rect.topLeft - origin }
					.size(rect.width.toDp(), rect.height.toDp())
					.semantics { isTraversalGroup = true; traversalIndex = index }
			}
			val list = menu.list.clear()
			val switches = menu.switches.clear()
			Column(part(list, 0f)) {
				if (listPage != null) listPage()
				else {
					Row(Modifier.fillMaxWidth().height(with(density) { needs.bar.toDp() }), verticalAlignment = Alignment.CenterVertically) {
						Title(content, colors, Modifier.weight(1f))
						if (menu.form.stacked) Buttons(content, colors)
					}
					Column(Modifier.weight(1f).fillMaxWidth().resizeVerticalScroll(scroll)) {
						content.problems.forEach { Problem(it, colors, wide = menu.rowColumns > 1) }
						Rows(content.rows, menu.rowColumns, needs, colors)
					}
					if (!menu.form.stacked) QuitRow(content.onQuit, needs, colors)
				}
			}
			Column(part(switches, 1f), horizontalAlignment = Alignment.CenterHorizontally) {
				if (!menu.form.stacked) {
					val side = PlayMenuLayout.buttonsHeight(needs, switches.width) == needs.bar
					if (side) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { Buttons(content, colors) }
					else Column(Modifier.height(with(density) { (needs.buttons * needs.bar).toDp() })) { Buttons(content, colors, closeFirst = true) }
				}
				Column(Modifier.weight(1f).fillMaxWidth().resizeVerticalScroll()) {
					content.switches.chunked(menu.switchColumns).forEach { line ->
						Row(Modifier.fillMaxWidth()) {
							line.forEach { Switch(it, colors, Modifier.weight(1f)) }
							repeat(menu.switchColumns - line.size) { Spacer(Modifier.weight(1f)) }
						}
						Spacer(Modifier.height(with(density) { menu.switchGap.toDp() }))
					}
				}
				if (menu.form.stacked) QuitRow(content.onQuit, needs, colors)
			}
		}
	}
}

/** The menu's background: the sides of the window up to the pads, or all of it where the pads are covered. */
@Composable
private fun Boards(menu: PlayMenuLayout.Menu, needs: PlayMenuLayout.Needs, colors: PlayPalette.MenuColors, open: Boolean, whole: Boolean) {
	val board = Modifier
		.background(if (colors.board.alpha < 1f) PlayPalette.optionScrim else Color.Transparent)
		.background(colors.board)
		// A press on the menu's own background neither closes it nor reaches a pad.
		.then(if (open) Modifier.pointerInput(Unit) {} else Modifier)
	val stage = menu.stage
	if (stage == null || whole) {
		Box(Modifier.fillMaxSize().then(board))
		return
	}
	Box(Modifier.fillMaxSize().layoutAt { width, height ->
		if (menu.form.stacked) IntRect(0, 0, width, stage.top - needs.gap) else IntRect(0, 0, stage.left - needs.gap, height)
	}.then(board))
	Box(Modifier.fillMaxSize().layoutAt { width, height ->
		if (menu.form.stacked) IntRect(0, stage.bottom + needs.gap, width, height) else IntRect(stage.right + needs.gap, 0, width, height)
	}.then(board))
}

/** Gives the element the part of its place that [bounds] picks from the place's width and height. */
private fun Modifier.layoutAt(bounds: (Int, Int) -> IntRect): Modifier = layout { measurable, constraints ->
	val rect = bounds(constraints.maxWidth, constraints.maxHeight)
	val placeable = measurable.measure(Constraints.fixed(rect.width.coerceAtLeast(0), rect.height.coerceAtLeast(0)))
	layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(rect.topLeft) }
}

/** The pack's name on one line with its maker under it; a press shows the pad grid and chain count there instead. */
@Composable
private fun Title(content: PlayMenuContent, colors: PlayPalette.MenuColors, modifier: Modifier) {
	var sizeShown by remember { mutableStateOf(false) }
	Column(
		modifier
			.fillMaxHeight()
			.focusRing()
			.clickable(role = Role.Button) { sizeShown = !sizeShown }
			.testTag("menu_pack_title")
			.padding(horizontal = 8.dp),
		verticalArrangement = Arrangement.Center,
	) {
		Text(content.title, color = colors.text, style = TitleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
		val under = if (sizeShown || content.producer.isEmpty()) content.size else content.producer
		Text(under, color = colors.muted, style = SubtitleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

@Composable
private fun Buttons(content: PlayMenuContent, colors: PlayPalette.MenuColors, closeFirst: Boolean = false) {
	val trace: @Composable () -> Unit = {
		content.onTraceOptions?.let {
			BarButton(R.drawable.sym_tune, stringResource(R.string.trace_display_style), colors.muted, "menu_trace_options", it)
		}
	}
	if (!closeFirst) trace()
	BarButton(R.drawable.sym_close, stringResource(R.string.close), colors.text, "menu_close", content.onClose)
	if (closeFirst) trace()
}

@Composable
private fun BarButton(@DrawableRes icon: Int, description: String, tint: Color, tag: String, onClick: () -> Unit) {
	PressOverlayIconButton(onClick = onClick, modifier = Modifier.focusRing(CircleShape).size(BAR).testTag(tag)) {
		Icon(painterResource(icon), description, tint = tint, modifier = Modifier.size(24.dp))
	}
}

/**
 * The play modes, and the lines after them. Screen readers hear them as one group of buttons with the
 * chosen mode selected. They are buttons, not radio buttons, because pressing the chosen mode again
 * turns it off, and Android screen readers are given no press action on a selected radio button.
 */
@Composable
private fun Rows(rows: List<PlayMenuRow>, columns: Int, needs: PlayMenuLayout.Needs, colors: PlayPalette.MenuColors) {
	val height = with(LocalDensity.current) { needs.rowHeight.toDp() }
	Column(Modifier.fillMaxWidth().testTag(PlayModeSelectorTags.SELECTOR).selectableGroup()) {
		rows.chunked(columns).forEach { line ->
			Row(Modifier.fillMaxWidth()) {
				line.forEach { row ->
					val chosen = row.selected == true
					val press = if (row.selected == null) Modifier.clickable(row.enabled, role = Role.Button, onClick = row.onClick)
					else Modifier.selectable(chosen, enabled = row.enabled, role = Role.Button, onClick = row.onClick)
					ListRow(
						row.label, row.icon, height,
						color = if (chosen) colors.onFill else colors.muted,
						iconColor = if (chosen) colors.accent else colors.muted,
						modifier = Modifier
							.weight(1f)
							.background(if (chosen) colors.fill else Color.Transparent, RoundedCornerShape(7.dp))
							.focusRing(RoundedCornerShape(7.dp))
							.then(press)
							.testTag(row.tag)
							.semantics { row.unavailableReason?.let { stateDescription = it } },
						bar = colors.accent.takeIf { chosen },
						dim = !row.enabled,
					)
				}
				repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
			}
		}
	}
}

@Composable
private fun QuitRow(onQuit: () -> Unit, needs: PlayMenuLayout.Needs, colors: PlayPalette.MenuColors) = ListRow(
	stringResource(R.string.quit), R.drawable.sym_logout, with(LocalDensity.current) { needs.bar.toDp() }, colors.muted, colors.muted,
	Modifier.fillMaxWidth().focusRing(RoundedCornerShape(7.dp)).clickable(role = Role.Button, onClick = onQuit).testTag("menu_quit"),
)

@Composable
private fun ListRow(
	label: String,
	@DrawableRes icon: Int,
	height: Dp,
	color: Color,
	iconColor: Color,
	modifier: Modifier,
	bar: Color? = null,
	dim: Boolean = false,
) {
	val measurer = rememberTextMeasurer()
	val density = LocalDensity.current
	val widths = remember(label, density, measurer) { measurer.labelWidths(label, RowStyle, ROW_LINES) }
	Box(modifier.height(height), contentAlignment = Alignment.CenterStart) {
		if (bar != null) Box(Modifier.padding(start = 3.dp).size(4.dp, 26.dp).background(bar, RoundedCornerShape(2.dp)))
		Row(
			Modifier.fillMaxWidth().padding(start = ROW_START, end = ROW_END).alpha(if (dim) UNAVAILABLE_ALPHA else 1f),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(ROW_ICON_GAP),
		) {
			Icon(painterResource(icon), null, tint = iconColor, modifier = Modifier.size(ROW_ICON))
			Text(label, color = color, style = RowStyle, modifier = Modifier.labelWidth(widths))
		}
	}
}

@Composable
private fun Problem(problem: PlayMenuProblem, colors: PlayPalette.MenuColors, wide: Boolean) {
	val opens = problem.action == null
	val action: @Composable (Modifier) -> Unit = { modifier ->
		if (problem.action != null) PressOverlayTextButton(
			onClick = problem.onClick,
			modifier = modifier.height(BAR).focusRing().testTag(problem.actionTag.orEmpty()),
		) { Text(problem.action, color = colors.accentText, style = RowStyle, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis) }
	}
	Column(
		Modifier
			.fillMaxWidth()
			.then(if (opens) Modifier.heightIn(min = BAR).focusRing().clickable(role = Role.Button, onClick = problem.onClick) else Modifier)
			.testTag(problem.tag)
			.padding(start = ROW_START, end = ROW_END),
		verticalArrangement = Arrangement.Center,
	) {
		Row(
			if (opens) Modifier.padding(vertical = ROW_TEXT_PADDING) else if (wide) Modifier.heightIn(min = BAR) else Modifier.padding(top = ROW_TEXT_PADDING),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text("!", color = Red, style = RowStyle.copy(fontWeight = FontWeight.Bold), modifier = Modifier.width(PROBLEM_MARK).clearAndSetSemantics {})
			Text(problem.label, color = colors.text, style = RowStyle, modifier = Modifier.weight(1f))
			if (wide) action(Modifier.width(ACTION_WIDTH))
		}
		if (!wide) action(Modifier)
	}
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Switch(switch: PlayMenuSwitch, colors: PlayPalette.MenuColors, modifier: Modifier) {
	val measurer = rememberTextMeasurer()
	val density = LocalDensity.current
	val widths = remember(switch.label, density, measurer) { measurer.labelWidths(switch.label, CellStyle, CELL_LINES) }
	val on = switch.checked == true
	Column(
		modifier
			.alpha(if (switch.locked) UNAVAILABLE_ALPHA else 1f)
			.focusRing()
			.combinedClickable(
				enabled = !switch.locked,
				role = if (switch.checked == null) Role.Button else Role.Switch,
				onLongClick = switch.onLongClick,
				onLongClickLabel = switch.onLongClickLabel,
				onClick = switch.onClick,
			)
			.testTag(switch.tag)
			.semantics { switch.checked?.let { toggleableState = ToggleableState(it) } },
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		Box(
			Modifier.size(CIRCLE).background(if (on) colors.on else colors.fill, CircleShape),
			contentAlignment = Alignment.Center,
		) {
			Icon(painterResource(switch.icon), null, tint = if (on) colors.onIcon else colors.onFillMuted, modifier = Modifier.size(CIRCLE_ICON))
		}
		Text(
			switch.label, color = if (on) colors.text else colors.muted, style = CellStyle,
			modifier = Modifier
				.padding(start = CELL_LABEL_PADDING, end = CELL_LABEL_PADDING, top = CIRCLE_LABEL_GAP, bottom = CELL_LABEL_PADDING)
				.labelWidth(widths),
		)
	}
}
