package com.kimjisub.launchpad.ui.compose.edit

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.compose.MainMenuRow
import com.kimjisub.launchpad.ui.compose.focusRing
import com.kimjisub.launchpad.ui.theme.Background1
import com.kimjisub.launchpad.ui.theme.PadCyan
import com.kimjisub.launchpad.ui.theme.Red
import com.kimjisub.launchpad.unipack.edit.AutoPlayStep
import com.kimjisub.launchpad.unipack.edit.ChainMove
import com.kimjisub.launchpad.unipack.edit.DraftSound
import com.kimjisub.launchpad.unipack.edit.InfoDocument
import com.kimjisub.launchpad.unipack.edit.InfoField
import com.kimjisub.launchpad.unipack.edit.PackSound
import com.kimjisub.launchpad.unipack.edit.PadPlace
import com.kimjisub.launchpad.unipack.struct.Sound
import com.kimjisub.launchpad.viewmodel.PackEditViewModel
import com.kimjisub.launchpad.viewmodel.Placing
import java.util.Locale
import kotlin.math.roundToInt

/** The title with [under] after it on the same line, or below it in a narrow panel. */
@Composable
internal fun PanelTitle(title: String, under: String?, narrow: Boolean) {
	val name: @Composable () -> Unit = {
		Text(
			title,
			fontSize = 15.sp,
			lineHeight = 19.sp,
			fontWeight = FontWeight.Medium,
			color = MaterialTheme.colorScheme.onSurface,
			modifier = Modifier.semantics { heading() }.testTag("edit_title"),
		)
	}
	val more: @Composable (Modifier) -> Unit = {
		if (under != null) Text(under, fontSize = 12.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = it)
	}
	if (narrow) Column {
		name()
		more(Modifier)
	} else Row(verticalAlignment = Alignment.CenterVertically) {
		name()
		more(Modifier.weight(1f).padding(start = 8.dp))
	}
}

/** The cyan bar of the one chosen row, as on the main screen's list. */
internal fun Modifier.chosenBar(chosen: Boolean): Modifier = if (!chosen) this else drawBehind {
	val width = 3.dp.toPx()
	drawRoundRect(
		PadCyan,
		topLeft = androidx.compose.ui.geometry.Offset(0f, size.height * 0.2f),
		size = androidx.compose.ui.geometry.Size(width, size.height * 0.6f),
		cornerRadius = CornerRadius(width / 2),
	)
}

// Sounds

@Composable
internal fun SoundTitle(vm: PackEditViewModel, narrow: Boolean) = PanelTitle(
	placingTitle(vm.structure.placing) ?: stringResource(R.string.pack_edit_pad, vm.pad.x + 1, vm.pad.y + 1),
	when (val placing = vm.structure.placing) {
		is Placing.CopyChain -> null
		is Placing.CopyPad -> stringResource(R.string.cd_chain, placing.from.chain + 1)
		is Placing.MovePad -> stringResource(R.string.cd_chain, placing.from.chain + 1)
		else -> stringResource(if (vm.sounds(vm.pad).size > 1) R.string.pack_edit_pad_in_turn else R.string.cd_chain, vm.pad.chain + 1)
	},
	narrow,
)

/** The chosen pad's sounds in the order presses play them, and what the chosen one does. */
@Composable
internal fun SoundPanel(vm: PackEditViewModel, narrow: Boolean, onPickSounds: () -> Unit, onPickReplacement: () -> Unit, modifier: Modifier) {
	val pad = vm.pad
	val sounds = vm.sounds(pad)
	val chosen = sounds.firstOrNull { it.mapped.id == vm.soundId }
	var repeatOpen by remember { mutableStateOf(false) }
	// The room left under the pad's own sounds shows the pack's, ready to hear and add.
	val listed = vm.packSounds.isNotEmpty()
	LazyVerticalGrid(GridCells.Adaptive(if (narrow) 92.dp else 118.dp), modifier.testTag("edit_sounds"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
		item(key = "pad", span = { GridItemSpan(maxLineSpan) }) {
			Column {
				SoundList(vm, pad, sounds, narrow)
				AddSoundRow(stringResource(if (listed) R.string.pack_edit_from_device else R.string.pack_edit_add_sound), onPickSounds)
				if (chosen != null) {
					ValueRow(R.drawable.sym_repeat, stringResource(R.string.pack_edit_repeat), repeatText(chosen.mapped.loop), "edit_repeat") { repeatOpen = true }
					if (vm.grid.chains > 1) ThenChainRow(vm, chosen)
				}
				PadTools(vm)
			}
		}
		if (listed) {
			stickyHeader(key = "pack") { PackSoundsHeader(vm, narrow, onPickReplacement) }
			items(vm.packSounds, key = { it.path }) { PackSoundCell(vm, it, narrow) }
		}
	}
	if (repeatOpen && chosen != null) NumberDialog(
		title = stringResource(R.string.pack_edit_repeat),
		initial = chosen.mapped.loop + 1,
		range = 1L..MaxRepeats,
		onDismiss = { repeatOpen = false },
		other = stringResource(R.string.pack_edit_repeat_held) to { vm.setLoop(chosen.mapped.id, -1) },
	) { vm.setLoop(chosen.mapped.id, it - 1) }
}

internal const val MaxRepeats = 999L

/** A press lets the sound be heard and chooses it; the plus gives it to the chosen pad. One no pad plays has the empty pads' line. */
@Composable
private fun PackSoundCell(vm: PackEditViewModel, sound: PackSound, narrow: Boolean) {
	val colors = MaterialTheme.colorScheme
	val label = soundLabel(sound.name)
	val chosen = vm.structure.packSound == sound
	val used = vm.draft?.uses?.containsKey(sound) == true
	val listen = stringResource(R.string.pack_edit_listen, label) + if (used) "" else ", ${stringResource(R.string.pack_edit_unused)}"
	val press = {
		vm.structure.choosePackSound(sound)
		vm.listen(sound.file)
	}
	Row(verticalAlignment = Alignment.CenterVertically) {
		Row(
			Modifier
				.weight(1f)
				.heightIn(min = LineHeight)
				.focusRing(RowShape)
				.clip(RowShape)
				.then(if (used) Modifier else Modifier.padding(vertical = 2.dp).dashedLine(PadEmptyLine))
				.background(if (chosen) colors.surfaceContainerHighest else Color.Transparent)
				.chosenBar(chosen)
				.clickable(role = Role.Button) { press() }
				.testTag("edit_pack_listen")
				.clearAndSetSemantics {
					contentDescription = listen
					role = Role.Button
					selected = chosen
					onClick { press(); true }
				}

				.padding(start = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			// Two narrow columns leave room for the name only without it.
			if (!narrow) Icon(painterResource(R.drawable.sym_play_arrow), null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
			Text(label, fontSize = 13.sp, color = if (used) colors.onSurface else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp))
		}
		EditIconButton(R.drawable.sym_add, "${stringResource(R.string.pack_edit_add_sound)}, $label", "edit_pack_add", enabled = !vm.busy, iconSize = 18.dp, height = LineHeight) {
			vm.addPackSound(sound)
		}
	}
}

/** A stored loop of -1 repeats while the pad is held; any other negative one plays once. */
@Composable
private fun repeatText(loop: Long): String =
	if (loop == -1L) stringResource(R.string.pack_edit_repeat_held)
	else stringResource(R.string.pack_edit_repeat_times, maxOf(0, loop).coerceAtMost(Int.MAX_VALUE - 1L).toInt() + 1)

/**
 * The rows change places by dragging a row's handle, by its screen reader actions, or with the arrow
 * keys while the handle has the keyboard's focus.
 */
@Composable
private fun SoundList(vm: PackEditViewModel, pad: PadPlace, sounds: List<DraftSound>, narrow: Boolean) {
	var dragged by remember(pad) { mutableStateOf<Int?>(null) }
	var offset by remember(pad) { mutableFloatStateOf(0f) }
	var rowHeight by remember { mutableIntStateOf(1) }
	val gap = with(LocalDensity.current) { RowGap.toPx() }
	val step = rowHeight + gap
	val rows by rememberUpdatedState(sounds)

	/** Where the dragged row was and would land now. Read again at the drop, which can come before the next frame. */
	fun places(): Pair<Int, Int>? {
		val from = rows.indexOfFirst { it.mapped.id == dragged }
		return if (from < 0) null else from to (from + (offset / (rowHeight + gap)).roundToInt()).coerceIn(rows.indices)
	}
	val (from, to) = places() ?: (-1 to -1)
	Column {
		sounds.forEachIndexed { index, sound ->
			key(sound.mapped.id) {
				// Rows between where the dragged one was and where it would land step aside for it.
				val aside = when {
					from < 0 || index == from -> 0f
					index in (from + 1)..to -> -step
					index in to until from -> step
					else -> 0f
				}
				SoundRow(
					vm, sound, index, sounds.size, narrow,
					onHandle = {
						detectVerticalDragGestures(
							onDragStart = { dragged = sound.mapped.id; offset = 0f },
							onDragEnd = {
								val places = places()
								dragged = null
								offset = 0f
								if (places != null && places.first != places.second) vm.moveSound(places.first, places.second)
							},
							onDragCancel = { dragged = null; offset = 0f },
						) { change, amount ->
							change.consume()
							offset += amount
						}
					},
					modifier = Modifier
						.zIndex(if (index == from) 1f else 0f)
						.graphicsLayer { translationY = if (index == from) offset else aside }
						.onSizeChanged { rowHeight = it.height },
				)
			}
			Spacer(Modifier.height(RowGap))
		}
	}
}

internal val RowGap = 3.dp

@Composable
private fun SoundRow(vm: PackEditViewModel, sound: DraftSound, index: Int, count: Int, narrow: Boolean, onHandle: suspend PointerInputScope.() -> Unit, modifier: Modifier) {
	val colors = MaterialTheme.colorScheme
	val name = soundLabel(sound.mapped.name)
	val chosen = sound.mapped.id == vm.soundId
	val file = sound.file
	val problem = when {
		file == null -> stringResource(R.string.pack_issue_missing_sound)
		file in vm.unplayable -> stringResource(R.string.audio_load_reason_unreadable)
		else -> null
	}
	val seconds = file?.let { vm.durations[it] }?.let { secondsText(it) }
	val up = stringResource(R.string.pack_edit_move_up)
	val down = stringResource(R.string.pack_edit_move_down)
	Row(
		modifier
			.fillMaxWidth()
			.height(IntrinsicSize.Min)
			.background(colors.surfaceContainerHighest, RowShape)
			.chosenBar(chosen && count > 1),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (count > 1) Box(
			Modifier
				.pointerInput(Unit, onHandle)
				.width(if (narrow) 32.dp else 36.dp)
				.heightIn(min = EditTouch)
				.fillMaxHeight()
				.focusRing(RowShape)
				.onKeyEvent { event ->
					val target = when (event.key) {
						Key.DirectionUp -> index - 1
						Key.DirectionDown -> index + 1
						else -> return@onKeyEvent false
					}
					if (target !in 0 until count) return@onKeyEvent false
					if (event.type == KeyEventType.KeyDown) vm.moveSound(index, target)
					true
				}
				.focusable()
				.testTag("edit_sound_handle_$index")
				// The row itself offers the moves to a screen reader.
				.clearAndSetSemantics {},
			contentAlignment = Alignment.Center,
		) { Icon(painterResource(R.drawable.sym_drag_indicator), null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
		Column(
			Modifier
				.weight(1f)
				.heightIn(min = EditTouch)
				.fillMaxHeight()
				.focusRing(RowShape)
				.clip(RowShape)
				.clickable(role = Role.Button) { vm.chooseSound(sound.mapped.id) }
				.semantics {
					selected = chosen
					customActions = buildList {
						if (index > 0) add(CustomAccessibilityAction(up) { vm.moveSound(index, index - 1); true })
						if (index < count - 1) add(CustomAccessibilityAction(down) { vm.moveSound(index, index + 1); true })
					}
				}
				.testTag("edit_sound_$index")
				.padding(start = if (count > 1) 2.dp else 10.dp, top = 3.dp, bottom = 3.dp),
			verticalArrangement = Arrangement.Center,
		) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(name, fontSize = 14.sp, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
				if (seconds != null && !narrow && problem == null) Text(seconds, fontSize = 12.sp, color = colors.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
			}
			val under = problem ?: seconds.takeIf { narrow }
			if (under != null) Text(under, fontSize = 12.sp, lineHeight = 15.sp, color = if (problem != null) colors.error else colors.onSurfaceVariant)
		}
		EditIconButton(R.drawable.sym_play_arrow, stringResource(R.string.pack_edit_listen, name), "edit_listen_$index", enabled = problem == null, tint = colors.onSurface) {
			vm.chooseSound(sound.mapped.id)
			vm.listen(sound)
		}
		if (chosen) EditIconButton(R.drawable.sym_delete, stringResource(R.string.pack_edit_remove_sound), "edit_remove_sound", enabled = !vm.busy) {
			vm.removeSound(sound.mapped.id)
		}
	}
}

@Composable
internal fun secondsText(ms: Long): String {
	val locale: Locale = LocalConfiguration.current.locales[0]
	return stringResource(R.string.pack_edit_seconds, String.format(locale, "%.2f", ms / 1000.0))
}

@Composable
private fun AddSoundRow(name: String, onPickSounds: () -> Unit) {
	val colors = MaterialTheme.colorScheme
	Row(
		Modifier
			.fillMaxWidth()
			.heightIn(min = EditTouch)
			.focusRing(RowShape)
			.clip(RowShape)
			.clickable(role = Role.Button, onClick = onPickSounds)
			.testTag("edit_add_sound")
			.dashedLine(colors.surfaceVariant)
			.padding(horizontal = 12.dp),
		horizontalArrangement = Arrangement.Center,
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(painterResource(R.drawable.sym_add), null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
		Spacer(Modifier.width(8.dp))
		Text(name, fontSize = 14.sp, color = colors.onSurfaceVariant)
	}
}

private fun Modifier.dashedLine(color: Color): Modifier = drawBehind {
	val inset = 1.dp.toPx()
	drawRoundRect(
		color,
		topLeft = androidx.compose.ui.geometry.Offset(inset / 2, inset / 2),
		size = androidx.compose.ui.geometry.Size(size.width - inset, size.height - inset),
		cornerRadius = CornerRadius(8.dp.toPx()),
		style = Stroke(inset, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))),
	)
}

@Composable
internal fun EditMenu(open: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = DropdownMenu(
	expanded = open,
	onDismissRequest = onDismiss,
	shape = RoundedCornerShape(12.dp),
	containerColor = MaterialTheme.colorScheme.surfaceVariant,
	shadowElevation = 0.dp,
	tonalElevation = 0.dp,
	content = content,
)

@Composable
private fun ThenChainRow(vm: PackEditViewModel, sound: DraftSound) {
	var open by remember { mutableStateOf(false) }
	val stay = stringResource(R.string.pack_edit_stay)
	val now = sound.mapped.wormhole
	Box {
		ValueRow(
			R.drawable.sym_arrow_forward, stringResource(R.string.pack_edit_then_chain),
			if (now == Sound.NO_WORMHOLE) stay else (now + 1).toString(), "edit_then_chain",
		) { open = true }
		EditMenu(open, { open = false }) {
			for (chain in listOf(Sound.NO_WORMHOLE) + (0 until vm.grid.chains)) {
				MainMenuRow(
					icon = if (chain == now) R.drawable.sym_check else null,
					text = if (chain == Sound.NO_WORMHOLE) stay else stringResource(R.string.cd_chain, chain + 1),
					chosen = chain == now,
				) {
					open = false
					vm.setWormhole(sound.mapped.id, chain)
				}
			}
		}
	}
}

// Auto play

@Composable
internal fun AutoPlayTitle(vm: PackEditViewModel, narrow: Boolean) {
	val presses = if (vm.recording) vm.recordedPresses else vm.steps.size
	PanelTitle(
		stringResource(R.string.autoPlay),
		if (presses == 0 && !vm.recording) stringResource(R.string.pack_edit_no_auto_play) else pluralStringResource(R.plurals.pack_edit_press_count, presses, presses),
		narrow,
	)
}

/**
 * The presses one by one, with the wait until the next; and under them, in one row, playing them and
 * the ways to make them anew. [roomy] puts the buttons for the chosen step's wait in its own line;
 * [width] is the panel's inside its padding.
 */
@Composable
internal fun AutoPlayPanel(vm: PackEditViewModel, short: Boolean, narrow: Boolean, roomy: Boolean, width: Float, modifier: Modifier) {
	val rows = vm.autoPlayRows
	val numbers = remember(vm.steps) { vm.steps.withIndex().associate { (i, step) -> step.id to i } }
	val list = rememberLazyListState()
	var gapOf by remember { mutableStateOf<AutoPlayStep?>(null) }
	if (vm.recording) {
		Column(modifier.verticalScroll(rememberScrollState())) {
			ToolButton(stringResource(R.string.pack_edit_stop_record), "edit_stop_record", on = true, Modifier.fillMaxWidth(), onClick = vm::stopRecording) {
				Box(Modifier.size(16.dp).background(Red, RoundedCornerShape(3.dp)))
			}
		}
		return
	}
	// Fixed parts above the steps in the list, which the chosen step's place has to skip.
	val before = if (short) 2 else 1
	val at = rows.indexOfFirst { it.id == vm.stepId }
	LaunchedEffect(at, vm.playing, short) {
		if (at < 0) return@LaunchedEffect
		val target = at + before
		withFrameNanos {} // The chosen row grows by its buttons first.
		if (list.layoutInfo.visibleItemsInfo.none { it.index == target }) {
			// The first step keeps what stands above it in view, others the step before them.
			list.scrollToItem(if (at == 0) 0 else target - 1)
			withFrameNanos {}
		}
		val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target } ?: return@LaunchedEffect
		val under = row.offset + row.size - list.layoutInfo.viewportEndOffset
		if (row.offset < 0) list.scrollBy(row.offset.toFloat())
		else if (under > 0) list.scrollBy(minOf(under, row.offset).toFloat())
	}
	Column(modifier) {
		if (rows.isEmpty()) {
			AutoPlayTools(vm, narrow, Modifier.padding(vertical = 4.dp))
			return@Column
		}
		LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth().testTag("edit_steps")) {
			if (short) {
				item(key = "tools") { AutoPlayTools(vm, narrow, Modifier.padding(bottom = 4.dp)) }
			}
			item(key = "lead") { LeadRow(vm) }
			items(rows, key = { it.id }) { row ->
				when (row) {
					is AutoPlayStep -> StepRow(vm, numbers.getValue(row.id), row, narrow, roomy, width) { gapOf = row }
					is ChainMove -> ChainMoveRow(vm, row)
				}
			}
		}
		if (!short) AutoPlayTools(vm, narrow, Modifier.padding(vertical = 4.dp))
	}
	gapOf?.let { step ->
		NumberDialog(
			title = "${stringResource(R.string.pack_edit_gap)} (ms)",
			initial = step.gapMs ?: 0,
			range = 0L..PackEditViewModel.MAX_GAP_MS,
			onDismiss = { gapOf = null },
		) { vm.setGap(step.id, it) }
	}
}

@Composable
private fun AutoPlayTools(vm: PackEditViewModel, narrow: Boolean, modifier: Modifier = Modifier) {
	val colors = MaterialTheme.colorScheme
	val on = vm.draft?.fit != null
	val fitting = vm.fitting
	val fit: @Composable (Modifier, Boolean) -> Unit = if (vm.steps.isEmpty()) { addModifier, inRow ->
		// Without a step to add to, this is where making them by hand starts.
		val adding = vm.structure.placing == Placing.StepAfter
		ToolButton(stringResource(R.string.pack_edit_add_step), "edit_add_step", adding, addModifier, enabled = !vm.busy, inRow = inRow, iconOnly = narrow, onClick = { vm.structure.toggle(Placing.StepAfter) }) {
			Icon(painterResource(R.drawable.sym_touch_app), null, Modifier.size(20.dp), tint = if (adding) Background1 else colors.onSurface)
		}
	} else { fitModifier, inRow ->
		ToolButton(stringResource(R.string.autoMapping), "edit_fit", on, fitModifier, inRow = inRow, iconOnly = narrow, onClick = vm::toggleFit) {
			if (fitting != null) CircularProgressIndicator({ fitting }, Modifier.size(20.dp), color = PadCyan, strokeWidth = 3.dp, trackColor = colors.surfaceVariant)
			else Icon(painterResource(R.drawable.sym_wand_stars), null, Modifier.size(20.dp), tint = if (on) Background1 else colors.onSurface)
		}
	}
	val record: @Composable (Modifier, Boolean) -> Unit = { recordModifier, inRow ->
		ToolButton(stringResource(R.string.pack_edit_record), "edit_record", on = false, recordModifier, enabled = !vm.busy, inRow = inRow, iconOnly = narrow, onClick = vm::askToRecord) {
			Box(Modifier.padding(2.dp).size(16.dp).background(Red, CircleShape))
		}
	}
	// Without room for the words beside the icons, the icons alone keep to one row and leave the height to the steps.
	Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
		AutoPlayActions(vm)
		if (!narrow) Spacer(Modifier.width(4.dp))
		fit(Modifier.weight(1f).fillMaxHeight(), true)
		Spacer(Modifier.width(4.dp))
		record(Modifier.weight(1f).fillMaxHeight(), true)
	}
}

/** An icon over its word, beside it [inRow], or with the word only spoken where [iconOnly]; white while what it does is on. */
@Composable
private fun ToolButton(
	name: String, tag: String, on: Boolean, modifier: Modifier, enabled: Boolean = true, inRow: Boolean = false, iconOnly: Boolean = false, onClick: () -> Unit, icon: @Composable () -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	val surface = modifier
		.focusRing(RowShape)
		.clip(RowShape)
		.background(if (on) colors.onSurface else colors.surfaceContainerHighest)
		.alpha(if (enabled) 1f else DisabledAlpha)
		.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
		.semantics {
			selected = on
			if (iconOnly) contentDescription = name
		}
		.testTag(tag)
	val text: @Composable (Modifier) -> Unit = {
		Text(name, fontSize = 12.sp, lineHeight = 15.sp, color = if (on) Background1 else colors.onSurface, textAlign = if (inRow) TextAlign.Start else TextAlign.Center, modifier = it)
	}
	if (iconOnly) Box(surface.heightIn(min = EditTouch), contentAlignment = Alignment.Center) { icon() }
	else if (inRow) Row(surface.heightIn(min = EditTouch).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
		icon()
		text(Modifier.padding(start = 6.dp))
	} else Column(
		surface.heightIn(min = 60.dp).padding(horizontal = 4.dp, vertical = 6.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.Center,
	) {
		icon()
		text(Modifier.padding(top = 3.dp))
	}
}

@Composable
private fun StepRow(vm: PackEditViewModel, index: Int, step: AutoPlayStep, narrow: Boolean, roomy: Boolean, width: Float, onGap: () -> Unit) {
	val colors = MaterialTheme.colorScheme
	val chosen = step.id == vm.stepId
	val old = vm.oldGap(step)
	val gap = step.gapMs
	// The wait before a fit stands in the line too, so its buttons go under it.
	val inLine = roomy && old == null
	val spoken = buildString {
		append(stringResource(R.string.pack_edit_step, index + 1, step.pad.x + 1, step.pad.y + 1))
		append(", ").append(stringResource(R.string.cd_chain, step.pad.chain + 1))
		if (step.held) append(", ").append(stringResource(R.string.pack_edit_step_hold))
		step.holdMs?.let { append(" ").append(stringResource(R.string.pack_edit_ms, it.toString())) }
		if (gap != null) append(", ").append(
			if (old == null) stringResource(R.string.pack_edit_ms, gap.toString())
			else stringResource(R.string.pack_edit_gap_was, gap.toInt(), old.toInt()),
		)
	}
	Column(
		Modifier
			.fillMaxWidth()
			.background(if (chosen) colors.surfaceContainerHighest else Color.Transparent, RowShape)
			.chosenBar(chosen),
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
		Row(
			Modifier
				.weight(1f)
				.heightIn(min = LineHeight)
				.focusRing(RowShape)
				.clip(RowShape)
				// The chosen row's own press opens its wait; the others are chosen first.
				.clickable(role = Role.Button) { if (chosen && gap != null && !vm.busy) onGap() else vm.chooseStep(step.id) }
				.semantics(mergeDescendants = true) {
					contentDescription = spoken
					selected = chosen
				}
				.testTag("edit_step_${index + 1}")
				.padding(horizontal = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			val quiet = Modifier.clearAndSetSemantics {}
			Text((index + 1).toString(), fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = quiet.widthIn(min = 26.dp).padding(end = 6.dp))
			Text(
				if (narrow) "${step.pad.x + 1}-${step.pad.y + 1}" else stringResource(R.string.pack_edit_pad, step.pad.x + 1, step.pad.y + 1),
				fontSize = 13.sp, color = colors.onSurface, maxLines = 1, softWrap = false, modifier = quiet.weight(1f),
			)
			if (step.held) Row(quiet.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
				Icon(painterResource(R.drawable.sym_timer), null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
				if (!narrow && step.holdMs != null) Text(step.holdMs.toString(), fontSize = 13.sp, color = colors.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(start = 2.dp))
			}
			val oldText: @Composable () -> Unit = {
				if (old != null) Text(old.toString(), fontSize = 13.sp, lineHeight = 16.sp, color = colors.onSurfaceVariant, textDecoration = TextDecoration.LineThrough, modifier = quiet.padding(end = if (narrow) 0.dp else 7.dp))
			}
			val gapText: @Composable () -> Unit = {
				if (gap != null) Text(stringResource(R.string.pack_edit_ms, gap.toString()), fontSize = 13.sp, lineHeight = 16.sp, color = colors.onSurface, modifier = quiet)
			}
			// Both waits side by side would push the pad out of a narrow row.
			if (narrow) Column(horizontalAlignment = Alignment.End) {
				oldText()
				gapText()
			} else {
				oldText()
				gapText()
			}
		}
			if (chosen && !vm.playing && inLine && gap != null) {
				StepButton(R.drawable.sym_remove, R.string.pack_edit_shorter, "edit_shorter", !vm.busy && gap > 0) { vm.setGap(step.id, gap - GapStepMs) }
				StepButton(R.drawable.sym_add, R.string.pack_edit_longer, "edit_longer", !vm.busy) { vm.setGap(step.id, gap + GapStepMs) }
			}
		}
		if (chosen && !vm.playing) StepTools(vm, index, step, withGap = !inLine, width)
	}
}

@Composable
private fun StepButton(@DrawableRes icon: Int, name: Int, tag: String, enabled: Boolean, onClick: () -> Unit) =
	EditIconButton(icon, stringResource(name), tag, enabled = enabled, iconSize = 18.dp, height = LineHeight, onClick = onClick)

@Composable
internal fun RowScope.AutoPlayActions(vm: PackEditViewModel) {
	val white = MaterialTheme.colorScheme.onSurface
	if (vm.playing) EditIconButton(R.drawable.sym_pause, stringResource(R.string.pack_edit_stop), "edit_stop", tint = white, onClick = vm::stopPlaying)
	else EditIconButton(R.drawable.sym_play_arrow, stringResource(R.string.pack_edit_play_from), "edit_play", enabled = vm.steps.isNotEmpty() && !vm.busy, tint = white, onClick = vm::playFromStep)
	if (vm.hasPreviousAutoPlay) {
		EditIconButton(R.drawable.sym_history, stringResource(R.string.autoPlayRestore), "edit_restore", enabled = !vm.busy, tint = white, onClick = vm::restorePreviousAutoPlay)
	}
}

// Pack info

@Composable
internal fun InfoPanel(vm: PackEditViewModel, narrow: Boolean, modifier: Modifier) {
	Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
		InfoFieldRow(vm, narrow, InfoField.TITLE, stringResource(R.string.title))
		InfoFieldRow(vm, narrow, InfoField.PRODUCER, stringResource(R.string.producerName))
		InfoFieldRow(vm, narrow, InfoField.WEBSITE, stringResource(R.string.website))
		PackSizeRows(vm, narrow)
	}
}

@Composable
private fun InfoFieldRow(vm: PackEditViewModel, narrow: Boolean, field: InfoField, label: String) {
	val value = vm.draft?.info?.get(field).orEmpty()
	// What is being typed may end in a space the file will not keep; an undo shows through as soon as the values differ.
	var typed by remember { mutableStateOf(TextFieldValue(value)) }
	val shown = if (InfoDocument.clean(typed.text) == value) typed else TextFieldValue(value, TextRange(value.length))
	EditField(
		value = shown,
		onValueChange = {
			val changed = it.text != shown.text
			typed = it
			if (changed) vm.setInfo(field, it.text)
		},
		label = label,
		beside = !narrow,
		tag = "edit_info_${field.name.lowercase()}",
		error = if (vm.infoAccepted(field)) null
		else stringResource(if (field == InfoField.WEBSITE) R.string.pack_edit_website_bad else R.string.pack_issue_missing_value),
		keyboardType = if (field == InfoField.WEBSITE) KeyboardType.Uri else KeyboardType.Text,
		imeAction = if (field == InfoField.WEBSITE) ImeAction.Done else ImeAction.Next,
	)
}
