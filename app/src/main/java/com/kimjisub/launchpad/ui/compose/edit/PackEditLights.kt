package com.kimjisub.launchpad.ui.compose.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.midi.driver.DriverRef
import com.kimjisub.launchpad.ui.compose.AppAlertDialog
import com.kimjisub.launchpad.ui.compose.MainMenuRow
import com.kimjisub.launchpad.ui.compose.focusRing
import com.kimjisub.launchpad.ui.theme.PadCyan
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.edit.LedCell
import com.kimjisub.launchpad.unipack.edit.LedColor
import com.kimjisub.launchpad.unipack.edit.LedPicture
import com.kimjisub.launchpad.unipack.edit.LedReading
import com.kimjisub.launchpad.unipack.edit.PackLight
import com.kimjisub.launchpad.unipack.edit.PadPlace
import com.kimjisub.launchpad.viewmodel.PackEditLights
import com.kimjisub.launchpad.viewmodel.PackEditViewModel
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

// The grid

/** The pads to choose one from: those with lights stand out. While a light of the list plays it shows here. */
@Composable
internal fun LightPads(vm: PackEditViewModel, cell: Float, modifier: Modifier) {
	val grid = vm.grid
	val playing = vm.lights.playingId != null
	Box(modifier.semantics { isTraversalGroup = true }.testTag("edit_grid")) {
		for (x in 0 until grid.rows) for (y in 0 until grid.columns) {
			val pad = PadPlace(vm.chain, x, y)
			val count = vm.lights.count(pad)
			val chosen = pad == vm.pad
			val name = stringResource(R.string.pack_edit_pad, x + 1, y + 1)
			val said = if (count == 0) stringResource(R.string.pack_edit_no_light) else pluralStringResource(R.plurals.pack_edit_light_count, count, count)
			val shape = padShape(cell)
			Box(
				Modifier
					.offset((cell * y).dp, (cell * x).dp)
					.size(cell.dp)
					.padding((cell * 0.06f).dp)
					.focusRing(shape)
					.clickable(role = Role.Button) { vm.padDown(x, y) }
					.testTag("edit_pad_${x + 1}_${y + 1}")
					.clearAndSetSemantics {
						contentDescription = "$name, $said"
						role = Role.Button
						selected = chosen
						onClick { vm.padDown(x, y); true }
					}
					.drawBehind {
						val radius = CornerRadius(padCorner(cell).toPx())
						if (playing) drawLight(vm.lights.picture?.get(LedCell(x, y)), radius)
						else if (count > 0) drawRoundRect(PadWithSound, cornerRadius = radius)
						else drawRoundRect(
							PadEmptyLine, cornerRadius = radius,
							style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))),
						)
						if (chosen) drawChosen(radius)
					},
				contentAlignment = Alignment.Center,
			) {
				if (count > 0 && !playing && cell >= LabelMinCell) {
					Icon(painterResource(R.drawable.sym_lightbulb), null, Modifier.size((cell * 0.42f).coerceAtMost(28f).dp), tint = if (chosen) Color.White else PadLabel)
					if (count > 1) PadText("×$count", (cell * 0.19f).coerceIn(8f, 12f).dp, Color.White, bold = true, modifier = Modifier.align(Alignment.TopEnd).padding(end = 2.dp))
				}
			}
		}
	}
}

private fun padCorner(cell: Float): Dp = (cell * 0.08f).coerceIn(1f, 6f).dp
private fun padShape(cell: Float): Shape = RoundedCornerShape(padCorner(cell))

private fun DrawScope.drawLight(color: LedColor?, radius: CornerRadius) {
	drawRoundRect(PadPlain, cornerRadius = radius)
	if (color != null) drawRoundRect(Color(color.argb), cornerRadius = radius)
}

/** Around the pad, in the gap between pads. */
private fun DrawScope.drawChosen(radius: CornerRadius) {
	val out = 1.5.dp.toPx()
	drawRoundRect(
		PadCyan,
		topLeft = Offset(-out, -out),
		size = Size(size.width + 2 * out, size.height + 2 * out),
		cornerRadius = CornerRadius(radius.x + out),
		style = Stroke(2.5.dp.toPx()),
	)
}

/** The open light's frame on the pads, the round buttons and the logo, painted by pressing and dragging. */
@Composable
internal fun LightCanvas(vm: PackEditViewModel, area: EditRect, modifier: Modifier) {
	val grid = vm.grid
	val lights = vm.lights
	val layout = remember(area, grid) { LightCanvasLayout.of(area.copy(x = 0f, y = 0f), grid.rows, grid.columns) }
	val density = LocalDensity.current
	Box(
		modifier
			.semantics { isTraversalGroup = true }
			.testTag("edit_canvas")
			.pointerInput(layout, lights) {
				val dp = density.density
				awaitEachGesture {
					val down = awaitFirstDown()
					var at = down.position
					val stroke = layout.cellAt(at.x / dp, at.y / dp, grid)?.let(lights::paint) ?: return@awaitEachGesture
					down.consume()
					while (true) {
						val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
						if (!change.pressed) break
						change.consume()
						// A fast finger leaves whole pads between two events.
						val to = change.position
						val steps = maxOf(1, ceil(hypot(to.x - at.x, to.y - at.y) / (layout.cell * dp / 2)).toInt())
						for (step in 1..steps) {
							val point = at + (to - at) * (step / steps.toFloat())
							layout.cellAt(point.x / dp, point.y / dp, grid)?.let(stroke::over)
						}
						at = to
					}
				}
			},
	) {
		for (x in 0 until grid.rows) for (y in 0 until grid.columns) CanvasCell(
			lights, LedCell(x, y), stringResource(R.string.pack_edit_pad, x + 1, y + 1), "edit_pad_${x + 1}_${y + 1}",
			EditRect(layout.grid.x + layout.cell * y, layout.grid.y + layout.cell * x, layout.cell, layout.cell),
			padCorner(layout.cell), own = x == vm.pad.x && y == vm.pad.y,
		)
		for (number in 0 until DriverRef.ROUND_BUTTON_COUNT) {
			val slot = layout.round(number)
			val side = minOf(slot.width, slot.height)
			val rect = EditRect(slot.x + (slot.width - side) / 2, slot.y + (slot.height - side) / 2, side, side)
			CanvasCell(lights, LedCell.round(number), stringResource(R.string.pack_edit_round_button, number + 1), "edit_round_${number + 1}", rect, (side / 2).dp)
		}
		val logo = layout.logo
		CanvasCell(lights, LedCell.LOGO, stringResource(R.string.pack_edit_logo), "edit_logo", logo, (logo.width * 0.2f).dp, gap = 0.24f)
	}
}

/** Which light the point is on; the gaps belong to the nearest one. */
internal fun LightCanvasLayout.cellAt(x: Float, y: Float, pack: PackGrid): LedCell? {
	fun EditRect.has() = x >= this.x && x < right && y >= this.y && y < bottom
	if (grid.has()) return LedCell(
		floor((y - grid.y) / cell).toInt().coerceIn(0, pack.rows - 1),
		floor((x - grid.x) / cell).toInt().coerceIn(0, pack.columns - 1),
	)
	if (logo.has()) return LedCell.LOGO
	return (0 until DriverRef.ROUND_BUTTON_COUNT).firstOrNull { round(it).has() }?.let(LedCell::round)
}

@Composable
private fun CanvasCell(lights: PackEditLights, cell: LedCell, name: String, tag: String, rect: EditRect, corner: Dp, gap: Float = 0.06f, own: Boolean = false) {
	// Only the lights that change are drawn again while a light plays.
	val color by remember(lights, cell) { derivedStateOf { lights.picture?.get(cell) } }
	val said = color?.let { colorName(it) } ?: stringResource(R.string.pack_edit_unlit)
	Box(
		Modifier
			.place(rect)
			.padding((rect.width * gap).dp)
			.focusRing(RoundedCornerShape(corner))
			.onKeyEvent { event ->
				if (event.key != Key.Enter && event.key != Key.Spacebar && event.key != Key.DirectionCenter && event.key != Key.NumPadEnter) return@onKeyEvent false
				if (event.type == KeyEventType.KeyUp) lights.paint(cell)
				true
			}
			.focusable()
			.testTag(tag)
			.clearAndSetSemantics {
				contentDescription = "$name, $said"
				role = Role.Button
				onClick { lights.paint(cell); true }
			}
			.drawBehind {
				val radius = CornerRadius(corner.toPx())
				drawLight(color, radius)
				if (own) drawChosen(radius)
			},
	)
}

@Composable
private fun colorName(color: LedColor): String =
	if (color.isPalette) stringResource(R.string.pack_edit_color, color.velocity) else hexText(color)

private fun hexText(color: LedColor) = "#" + (color.argb and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')

/** A small picture of what is lit, the round buttons around it. */
@Composable
private fun SmallPicture(picture: LedPicture?, grid: PackGrid, modifier: Modifier) {
	val lit = remember(picture) { picture?.lit().orEmpty() }
	val layout = remember(grid) { LightCanvasLayout.of(EditRect(0f, 0f, 100f, 100f), grid.rows, grid.columns) }
	Box(modifier.clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.background).drawBehind {
		val scale = size.minDimension / 100f
		fun draw(color: Color, rect: EditRect, round: Boolean) {
			val topLeft = Offset(rect.x * scale, rect.y * scale)
			val area = Size(rect.width * scale, rect.height * scale)
			if (round) drawCircle(color, minOf(area.width, area.height) * 0.45f, topLeft + Offset(area.width / 2, area.height / 2))
			else drawRect(color, topLeft, area)
		}
		draw(PadPlain, layout.grid, round = false)
		for ((cell, color) in lit) when {
			cell.isLogo -> draw(Color(color.argb), layout.logo, round = true)
			cell.round != null -> draw(Color(color.argb), layout.round(cell.y), round = true)
			else -> draw(Color(color.argb), EditRect(layout.grid.x + layout.cell * cell.y, layout.grid.y + layout.cell * cell.x, layout.cell, layout.cell), round = false)
		}
	})
}

// The pad's lights

@Composable
internal fun LightTitle(vm: PackEditViewModel, narrow: Boolean) {
	val lights = vm.lights
	val pad = stringResource(R.string.pack_edit_pad, vm.pad.x + 1, vm.pad.y + 1)
	if (lights.openId == null) return PanelTitle(pad, stringResource(R.string.cd_chain, vm.pad.chain + 1), narrow)
	Row(verticalAlignment = Alignment.CenterVertically) {
		EditIconButton(R.drawable.sym_arrow_back, stringResource(R.string.pack_edit_light_list), "edit_light_back", tint = MaterialTheme.colorScheme.onSurface, onClick = lights::close)
		val count = lights.list.size
		PanelTitle(pad, if (count > 1) "${lights.list.indexOfFirst { it.id == lights.openId } + 1}/$count" else null, narrow)
	}
}

/** The chosen pad's lights in the order presses play them, or the open one's frames and colours. */
@Composable
internal fun LightPanel(vm: PackEditViewModel, narrow: Boolean, short: Boolean, modifier: Modifier) {
	val lights = vm.lights
	if (lights.openId != null) return OpenLight(vm, short, modifier)
	val list = lights.list
	Column(modifier.verticalScroll(rememberScrollState()).testTag("edit_lights")) {
		ReorderColumn(list, { it.id }, lights::move) { index, light, handle -> LightRow(vm, light, index, list.size, narrow, handle) }
		Row {
			DashedRow(R.drawable.sym_add, stringResource(R.string.pack_edit_add_light), "edit_add_light", Modifier.weight(1f), enabled = !vm.busy, onClick = lights::add)
			if (lights.copied != null) EditIconButton(
				R.drawable.sym_content_paste, stringResource(R.string.pack_edit_paste), "edit_light_paste",
				enabled = !vm.busy, tint = MaterialTheme.colorScheme.onSurface, onClick = lights::paste,
			)
		}
	}
}

@Composable
private fun LightRow(vm: PackEditViewModel, light: PackLight, index: Int, count: Int, narrow: Boolean, handle: @Composable () -> Unit) {
	val lights = vm.lights
	val colors = MaterialTheme.colorScheme
	val chosen = light.id == lights.chosenId
	val document = lights.document(light)
	val reading = remember(document, vm.grid) { document?.let { LedReading(it, vm.grid) } }
	val name = stringResource(R.string.pack_edit_light, index + 1)
	val length = document?.let { secondsText(it.lengthMs) }
	val repeats = if (light.loop == 0) stringResource(R.string.pack_edit_repeat_held) else stringResource(R.string.pack_edit_repeat_times, light.loop)
	val problem = if (lights.isUnreadable(light)) stringResource(R.string.import_cannot_open) else null
	val ready = document != null && !vm.busy
	val moves = moveActions(index, count, lights::move)
	var repeatOpen by remember { mutableStateOf(false) }
	Column(Modifier.fillMaxWidth().background(colors.surfaceContainerHighest, RowShape).chosenBar(chosen && count > 1)) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			if (count > 1) handle() else Spacer(Modifier.width(6.dp))
			Row(
				Modifier
					.weight(1f)
					.heightIn(min = EditTouch)
					.focusRing(RowShape)
					.clip(RowShape)
					// The chosen row's own press opens it; the others are chosen first.
					.clickable(role = Role.Button) { if (chosen && ready) lights.open(light.id) else lights.choose(light.id) }
					.semantics(mergeDescendants = true) {
						contentDescription = listOfNotNull(name, length, repeats, problem).joinToString()
						selected = chosen
						customActions = moves
					}
					.testTag("edit_light_$index"),
				verticalAlignment = Alignment.CenterVertically,
			) {
				val quiet = Modifier.clearAndSetSemantics {}
				SmallPicture(reading?.fullest, vm.grid, quiet.size(34.dp))
				Column(quiet.weight(1f).padding(start = 8.dp)) {
					Text(problem ?: length.orEmpty(), fontSize = 14.sp, lineHeight = 18.sp, color = if (problem == null) colors.onSurface else colors.error)
					if (light.loop != 1) Text(repeats, fontSize = 12.sp, lineHeight = 15.sp, color = colors.onSurfaceVariant)
				}
			}
			if (lights.playingId == light.id) EditIconButton(R.drawable.sym_pause, stringResource(R.string.pack_edit_stop), "edit_light_stop", tint = colors.onSurface, onClick = lights::stop)
			else EditIconButton(R.drawable.sym_play_arrow, "${stringResource(R.string.pack_edit_play_light)}, $name", "edit_light_play_$index", enabled = ready, tint = colors.onSurface) { lights.play(light.id) }
		}
		if (chosen) Row(Modifier.fillMaxWidth(), horizontalArrangement = if (narrow) Arrangement.SpaceBetween else Arrangement.End) {
			val white = colors.onSurface
			EditIconButton(R.drawable.sym_edit, stringResource(R.string.pack_edit_edit_light), "edit_light_open", enabled = ready, tint = white) { lights.open(light.id) }
			EditIconButton(R.drawable.sym_repeat, "${stringResource(R.string.pack_edit_repeat)}, $repeats", "edit_light_repeat", enabled = !vm.busy, tint = white) { repeatOpen = true }
			EditIconButton(R.drawable.sym_library_add, stringResource(R.string.pack_edit_duplicate_light), "edit_light_duplicate", enabled = !vm.busy, tint = white) { lights.duplicate(light.id) }
			EditIconButton(R.drawable.sym_content_copy, stringResource(R.string.pack_edit_copy_light), "edit_light_copy", tint = if (lights.copied?.id == light.id) PadCyan else white) { lights.copy(light.id) }
			EditIconButton(R.drawable.sym_delete, stringResource(R.string.pack_edit_remove_light), "edit_light_remove", enabled = !vm.busy, tint = white) { lights.remove(light.id) }
		}
	}
	if (repeatOpen) NumberDialog(
		title = stringResource(R.string.pack_edit_repeat),
		initial = light.loop.toLong(),
		range = 1L..MaxRepeats,
		onDismiss = { repeatOpen = false },
		other = stringResource(R.string.pack_edit_repeat_held) to { lights.setLoop(light.id, 0) },
	) { lights.setLoop(light.id, it.toInt()) }
}

// The open light

/** Frames on top, then what can be done with the shown one, then the colours. [short]: all of it scrolls together. */
@Composable
private fun OpenLight(vm: PackEditViewModel, short: Boolean, modifier: Modifier) {
	if (short) Column(modifier.verticalScroll(rememberScrollState())) {
		Frames(vm)
		FrameTools(vm)
		Palette(vm.lights, room = null)
	} else Column(modifier) {
		Frames(vm)
		FrameTools(vm)
		BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp, bottom = 6.dp)) { Palette(vm.lights, room = maxHeight) }
	}
}

@Composable
private fun Frames(vm: PackEditViewModel) {
	val lights = vm.lights
	val reading = lights.reading
	val frames = reading?.document?.frames.orEmpty()
	val list = rememberLazyListState()
	LaunchedEffect(lights.frame, frames.size) {
		if (frames.isEmpty()) return@LaunchedEffect
		val info = list.layoutInfo
		val shown = info.visibleItemsInfo.firstOrNull { it.index == lights.frame }
		if (shown == null || shown.offset < 0 || shown.offset + shown.size > info.viewportEndOffset) list.scrollToItem(maxOf(0, lights.frame - 1))
	}
	LazyRow(Modifier.fillMaxWidth().selectableGroup().testTag("edit_frames"), state = list) {
		itemsIndexed(frames, key = { _, frame -> frame.id }) { index, frame ->
			val colors = MaterialTheme.colorScheme
			val chosen = index == lights.frame
			val ms = frame.lengthMs
			val chain = frame.chain?.let { it + 1 }
			val said = listOfNotNull(
				stringResource(R.string.pack_edit_frame, index + 1),
				ms?.let { stringResource(R.string.pack_edit_ms, it.toString()) },
				chain?.let { "${stringResource(R.string.pack_edit_light_chain)} $it" },
			).joinToString()
			Column(
				Modifier
					.focusRing(RowShape)
					.clip(RowShape)
					.background(if (chosen) colors.surfaceVariant else Color.Transparent)
					.clickable(role = Role.Button) { lights.chooseFrame(index) }
					.testTag("edit_frame_${index + 1}")
					.clearAndSetSemantics {
						contentDescription = said
						role = Role.Button
						selected = chosen
						onClick { lights.chooseFrame(index); true }
					}
					.widthIn(min = 44.dp)
					.padding(3.dp),
				horizontalAlignment = Alignment.CenterHorizontally,
			) {
				Box {
					SmallPicture(reading?.pictures?.getOrNull(index), vm.grid, Modifier.size(38.dp))
					if (chain != null) Text(
						"→$chain", fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = colors.background,
						modifier = Modifier.align(Alignment.TopEnd).background(Color.White, RoundedCornerShape(3.dp)).padding(horizontal = 2.dp),
					)
				}
				Text(ms?.toString() ?: "–", fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, color = if (chosen) colors.onSurface else colors.onSurfaceVariant)
			}
		}
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FrameTools(vm: PackEditViewModel) {
	val lights = vm.lights
	val frames = lights.reading?.document?.frames.orEmpty()
	val frame = frames.getOrNull(lights.frame)
	val enabled = frame != null && !vm.busy
	val white = MaterialTheme.colorScheme.onSurface
	val ms = frame?.lengthMs
	var lengthOpen by remember { mutableStateOf(false) }
	var colorOpen by remember { mutableStateOf(false) }
	val time: @Composable (Modifier) -> Unit = { lengthModifier ->
		if (lights.playingId != null) EditIconButton(R.drawable.sym_pause, stringResource(R.string.pack_edit_stop), "edit_light_stop", tint = white, onClick = lights::stop)
		else EditIconButton(R.drawable.sym_play_arrow, stringResource(R.string.pack_edit_play_light), "edit_light_play", enabled = enabled, tint = white) { lights.openId?.let(lights::play) }
		EditIconButton(R.drawable.sym_remove, stringResource(R.string.pack_edit_shorter), "edit_frame_shorter", Modifier.width(SlimButton), enabled = enabled && (ms ?: 0) > 0, iconSize = 18.dp) {
			lights.setLength((ms ?: 0) - LengthStepMs)
		}
		val length = stringResource(R.string.pack_edit_frame_length)
		val lengthText = stringResource(R.string.pack_edit_ms, ms?.toString() ?: "–")
		Box(
			lengthModifier
				.widthIn(min = 52.dp)
				.height(EditTouch)
				.focusRing(RowShape)
				.clip(RowShape)
				.clickable(enabled = enabled, role = Role.Button) { lengthOpen = true }
				.semantics { contentDescription = "$length, $lengthText" }
				.testTag("edit_frame_length"),
			contentAlignment = Alignment.Center,
		) { Text(lengthText, fontSize = 13.sp, color = white, maxLines = 1, softWrap = false, modifier = Modifier.clearAndSetSemantics {}) }
		EditIconButton(R.drawable.sym_add, stringResource(R.string.pack_edit_longer), "edit_frame_longer", Modifier.width(SlimButton), enabled = enabled, iconSize = 18.dp) {
			lights.setLength((ms ?: 0) + LengthStepMs)
		}
		if (vm.grid.chains > 1 || frame?.chain != null) FrameChain(vm, frame?.chain, enabled)
	}
	val more: @Composable () -> Unit = {
		EditIconButton(R.drawable.sym_add_box, stringResource(R.string.pack_edit_add_frame), "edit_frame_add", enabled = enabled, tint = white, onClick = lights::addFrame)
		EditIconButton(R.drawable.sym_library_add, stringResource(R.string.pack_edit_duplicate_frame), "edit_frame_duplicate", enabled = enabled, tint = white, onClick = lights::duplicateFrame)
		EditIconButton(R.drawable.sym_delete, stringResource(R.string.pack_edit_remove_frame), "edit_frame_remove", enabled = enabled && frames.size > 1, tint = white, onClick = lights::removeFrame)
		EditIconButton(R.drawable.sym_ink_eraser, stringResource(R.string.pack_edit_eraser), "edit_eraser", tint = if (lights.brush == null) PadCyan else white) { lights.chooseBrush(null) }
		BrushButton(lights.brush) { colorOpen = true }
	}
	BoxWithConstraints(Modifier.fillMaxWidth()) {
		val whole = maxWidth >= ToolsHalf
		// Beside each other, or each half in a row of its own; a panel narrower than that breaks where it must.
		FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
			if (whole) Row { time(Modifier.weight(1f, fill = false)) } else time(Modifier)
			if (whole) Row { more() } else more()
		}
	}
	if (lengthOpen) NumberDialog(
		title = "${stringResource(R.string.pack_edit_frame_length)} (ms)",
		initial = (ms ?: 0).toLong(),
		range = 0L..PackEditLights.MAX_LENGTH_MS,
		onDismiss = { lengthOpen = false },
	) { lights.setLength(it.toInt()) }
	if (colorOpen) ColorDialog(lights.brush, onDismiss = { colorOpen = false }, onChoose = lights::chooseBrush)
}

private val SlimButton = 36.dp
private val ToolsHalf = 204.dp
private const val LengthStepMs = 10

/** The chain the light moves to in this frame, in place of the icon while there is one. */
@Composable
private fun FrameChain(vm: PackEditViewModel, chain: Long?, enabled: Boolean) {
	var open by remember { mutableStateOf(false) }
	val stay = stringResource(R.string.pack_edit_stay)
	val name = "${stringResource(R.string.pack_edit_light_chain)}, ${chain?.let { it + 1 } ?: stay}"
	Box {
		EditIconButton(R.drawable.sym_arrow_forward, name, "edit_frame_chain", enabled = enabled, tint = MaterialTheme.colorScheme.onSurface) { open = true }
		if (chain != null) Text(
			(chain + 1).toString(), fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.background,
			modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color.White, CircleShape).padding(horizontal = 4.dp).clearAndSetSemantics {},
		)
		EditMenu(open, { open = false }) {
			for (choice in listOf(null) + (0 until vm.grid.chains)) MainMenuRow(
				icon = if (choice?.toLong() == chain) R.drawable.sym_check else null,
				text = if (choice == null) stay else stringResource(R.string.cd_chain, choice + 1),
				chosen = choice?.toLong() == chain,
			) {
				open = false
				vm.lights.setChain(choice)
			}
		}
	}
}

/** The colour in hand; a press lets any other be typed. */
@Composable
private fun BrushButton(brush: LedColor?, onClick: () -> Unit) {
	val name = "${stringResource(R.string.pack_edit_color_code)}, ${if (brush == null) stringResource(R.string.pack_edit_eraser) else colorName(brush)}"
	Box(
		Modifier
			.size(EditTouch)
			.focusRing(CircleShape)
			.clip(CircleShape)
			.clickable(role = Role.Button, onClick = onClick)
			.semantics { contentDescription = name }
			.testTag("edit_color_code"),
		contentAlignment = Alignment.Center,
	) {
		Box(
			Modifier.size(28.dp).background(PadPlain, RoundedCornerShape(6.dp)).background(brush?.let { Color(it.argb) } ?: Color.Transparent, RoundedCornerShape(6.dp))
				.border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant, RoundedCornerShape(6.dp)),
			contentAlignment = Alignment.Center,
		) {
			val dark = brush != null && Color(brush.argb).let { it.alpha > 0.5f && it.red * 0.3f + it.green * 0.59f + it.blue * 0.11f > 0.5f }
			Text("#", fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = if (dark) MaterialTheme.colorScheme.background else Color.White, modifier = Modifier.clearAndSetSemantics {})
		}
	}
}

@Composable
private fun ColorDialog(brush: LedColor?, onDismiss: () -> Unit, onChoose: (LedColor?) -> Unit) {
	val written = brush?.let(::hexText)?.drop(1).orEmpty()
	var text by remember { mutableStateOf(TextFieldValue(written, TextRange(0, written.length))) }
	val color = text.text.takeIf { it.length == HexDigits }?.toIntOrNull(16)?.let { LedColor.of(it) }
	val focus = remember { FocusRequester() }
	val white = MaterialTheme.colorScheme.onSurface
	val choose = {
		if (color != null) {
			onDismiss()
			onChoose(color)
		}
	}
	AppAlertDialog(
		onDismissRequest = onDismiss,
		text = {
			LaunchedEffect(Unit) { focus.requestFocus() }
			Row(verticalAlignment = Alignment.Bottom) {
				EditField(
					value = text,
					onValueChange = { new ->
						val clean = new.text.removePrefix("#").uppercase()
						if (clean.length <= HexDigits && clean.all { it in '0'..'9' || it in 'A'..'F' }) text = if (clean == new.text) new else TextFieldValue(clean, TextRange(clean.length))
					},
					label = stringResource(R.string.pack_edit_color_code),
					tag = "edit_hex",
					keyboardType = KeyboardType.Ascii,
					onDone = choose,
					modifier = Modifier.weight(1f).focusRequester(focus),
				)
				Box(Modifier.padding(start = 8.dp).size(EditTouch).background(color?.let { Color(it.argb) } ?: PadPlain, RowShape))
			}
		},
		confirmButton = {
			TextButton(onClick = choose, enabled = color != null, modifier = Modifier.testTag("edit_hex_apply")) {
				Text(stringResource(R.string.apply), color = if (color != null) white else MaterialTheme.colorScheme.onSurfaceVariant)
			}
		},
		dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = white) } },
		containerColor = MaterialTheme.colorScheme.surface,
	)
}

private const val HexDigits = 6

/** The Launchpad's own 128 colours; number 0 is dark and turns lights off. They fill [room] where that leaves them large enough. */
@Composable
private fun Palette(lights: PackEditLights, room: Dp?) = BoxWithConstraints(Modifier.fillMaxWidth()) {
	val columns = paletteColumns(maxWidth.value, room?.value)
	val rows = paletteRows(columns)
	val height = if (room == null) PaletteRow else (room / rows).coerceIn(PaletteRow, maxOf(PaletteRow, minOf(maxWidth / columns, EditTouch)))
	val line = MaterialTheme.colorScheme.onSurfaceVariant
	Column((if (room == null) Modifier else Modifier.height(room).verticalScroll(rememberScrollState())).selectableGroup().testTag("edit_palette")) {
		for (row in 0 until rows) Row(Modifier.height(height)) {
			for (column in 0 until columns) {
				val color = LedColor.PALETTE.getOrNull(row * columns + column)
				if (color == null) Spacer(Modifier.weight(1f)) else {
					val brush = color.takeIf { it.velocity != 0 }
					val chosen = lights.brush == brush
					val name = if (brush == null) stringResource(R.string.pack_edit_eraser) else colorName(color)
					Box(
						Modifier
							.weight(1f)
							.fillMaxHeight()
							.focusRing(SwatchShape)
							.clickable(role = Role.RadioButton) { lights.chooseBrush(brush) }
							.testTag("edit_color_${color.velocity}")
							.clearAndSetSemantics {
								contentDescription = name
								role = Role.RadioButton
								selected = chosen
								onClick { lights.chooseBrush(brush); true }
							}
							.padding(1.dp)
							.background(PadPlain, SwatchShape)
							.background(Color(color.argb), SwatchShape)
							.then(if (chosen) Modifier.border(1.dp, Color.Black, SwatchShape).padding(1.dp).border(2.dp, Color.White, SwatchShape) else Modifier)
							.drawBehind {
								if (brush == null) drawLine(line, Offset(size.width * 0.3f, size.height * 0.75f), Offset(size.width * 0.7f, size.height * 0.25f), 1.5.dp.toPx())
							},
					)
				}
			}
		}
	}
}

private val PaletteRow = 20.dp
private val SwatchShape = RoundedCornerShape(3.dp)

/** A dashed place for something new. */
@Composable
private fun DashedRow(icon: Int, name: String, tag: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier
			.heightIn(min = EditTouch)
			.focusRing(RowShape)
			.clip(RowShape)
			.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
			.testTag(tag)
			.drawBehind {
				val inset = 1.dp.toPx()
				drawRoundRect(
					colors.surfaceVariant, Offset(inset / 2, inset / 2), Size(size.width - inset, size.height - inset), CornerRadius(8.dp.toPx()),
					Stroke(inset, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))),
				)
			}
			.padding(horizontal = 12.dp),
		horizontalArrangement = Arrangement.Center,
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(painterResource(icon), null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
		Text(name, fontSize = 14.sp, lineHeight = 18.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
	}
}
