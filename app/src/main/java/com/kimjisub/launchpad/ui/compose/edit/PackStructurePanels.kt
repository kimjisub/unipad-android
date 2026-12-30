package com.kimjisub.launchpad.ui.compose.edit

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.compose.AppAlertDialog
import com.kimjisub.launchpad.ui.compose.NamedOnLongPress
import com.kimjisub.launchpad.ui.compose.focusRing
import com.kimjisub.launchpad.ui.theme.Background1
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.edit.PackSound
import com.kimjisub.launchpad.unipack.isTokenGap
import com.kimjisub.launchpad.viewmodel.EditConfirm
import com.kimjisub.launchpad.viewmodel.PackEditViewModel
import com.kimjisub.launchpad.viewmodel.Placing

/** The height of a list line and of the buttons that belong to one. */
internal val LineHeight = 32.dp

/**
 * An icon that stays filled in white while what it started waits or is on. A [wide] one takes the press on
 * all the width [modifier] gives it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolIcon(
	@DrawableRes icon: Int, label: String, tag: String, modifier: Modifier = Modifier, on: Boolean? = null, enabled: Boolean = true, role: Role = Role.Button, height: Dp = LineHeight,
	wide: Boolean = modifier !== Modifier, onClick: () -> Unit,
) = Box(modifier) {
	val colors = MaterialTheme.colorScheme
	NamedOnLongPress(label, TooltipAnchorPosition.Above) { showName ->
		Box(
			(if (wide) Modifier.fillMaxWidth() else Modifier.width(EditTouch))
				.heightIn(min = height)
				.focusRing(RowShape)
				.clip(RowShape)
				.alpha(if (enabled) 1f else DisabledAlpha)
				.combinedClickable(enabled = enabled, role = role, onLongClick = showName, onClick = onClick)
				.semantics {
					contentDescription = label
					if (on != null) selected = on
				}
				.testTag(tag),
			contentAlignment = Alignment.Center,
		) {
			Box(Modifier.size(EditTouch, height).background(if (on == true) colors.onSurface else Color.Transparent, RowShape), contentAlignment = Alignment.Center) {
				Icon(painterResource(icon), null, Modifier.size(20.dp), tint = if (on == true) Background1 else colors.onSurfaceVariant)
			}
		}
	}
}

// Pack info

/** The pack's size, one line for each number, and the shape of its pads. [narrow] leaves the names to the long press. */
@Composable
internal fun PackSizeRows(vm: PackEditViewModel, narrow: Boolean) = Column {
	val grid = vm.grid
	SizeRow(vm, R.drawable.sym_table_rows, stringResource(R.string.pack_edit_rows), "edit_rows", narrow, grid.rows, PackGrid.MAX_SIDE) { grid.copy(rows = it) }
	SizeRow(vm, R.drawable.sym_view_column, stringResource(R.string.pack_edit_columns), "edit_columns", narrow, grid.columns, PackGrid.MAX_SIDE) { grid.copy(columns = it) }
	SizeRow(vm, R.drawable.sym_link, stringResource(R.string.numChain), "edit_chain_count", narrow, grid.chains, PackGrid.MAX_CHAINS) { grid.copy(chains = it) }
	Row(Modifier.fillMaxWidth().heightIn(min = SizeRowHeight), verticalAlignment = Alignment.CenterVertically) {
		val square = vm.draft?.info?.squareButton == true
		RowName(R.drawable.sym_apps, stringResource(R.string.pack_edit_pad_shape), narrow, Modifier.weight(1f))
		Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
			ToolIcon(R.drawable.sym_crop_square, stringResource(R.string.pack_edit_square), "edit_square", on = square, role = Role.RadioButton) { vm.structure.setSquare(true) }
			ToolIcon(R.drawable.sym_crop_landscape, stringResource(R.string.pack_edit_stretched), "edit_stretched", on = !square, role = Role.RadioButton) { vm.structure.setSquare(false) }
		}
	}
}

private val SizeRowHeight = 36.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RowName(@DrawableRes icon: Int, name: String, iconOnly: Boolean, modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
	val color = MaterialTheme.colorScheme.onSurfaceVariant
	if (iconOnly) NamedOnLongPress(name, TooltipAnchorPosition.Above) { showName ->
		Box(
			Modifier.size(EditTouch, SizeRowHeight).pointerInput(name) { detectTapGestures(onLongPress = { showName() }) }.semantics { contentDescription = name },
			contentAlignment = Alignment.CenterStart,
		) { Icon(painterResource(icon), null, Modifier.size(20.dp), tint = color) }
	} else {
		Icon(painterResource(icon), null, Modifier.size(20.dp), tint = color)
		Text(name, fontSize = 14.sp, color = color, modifier = Modifier.padding(horizontal = 8.dp))
	}
}

/** A number with a button to either side of it; a press on the number itself takes a typed one. */
@Composable
private fun SizeRow(vm: PackEditViewModel, @DrawableRes icon: Int, name: String, tag: String, narrow: Boolean, value: Int, most: Int, grid: (Int) -> PackGrid) {
	var typing by remember { mutableStateOf(false) }
	Row(Modifier.fillMaxWidth().heightIn(min = SizeRowHeight), verticalAlignment = Alignment.CenterVertically) {
		RowName(icon, name, narrow, Modifier.weight(1f))
		EditIconButton(R.drawable.sym_remove, stringResource(R.string.pack_edit_one_fewer, name), "${tag}_fewer", enabled = !vm.busy && value > 1, iconSize = 20.dp, height = SizeRowHeight) {
			vm.structure.setGrid(grid(value - 1))
		}
		Box(
			Modifier
				.widthIn(min = EditTouch)
				.heightIn(min = SizeRowHeight)
				.focusRing(RowShape)
				.clip(RowShape)
				.combinedClickable(enabled = !vm.busy, role = Role.Button) { typing = true }
				.semantics { contentDescription = name; stateDescription = value.toString() }
				.testTag(tag),
			contentAlignment = Alignment.Center,
		) { Text(value.toString(), fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center) }
		EditIconButton(R.drawable.sym_add, stringResource(R.string.pack_edit_one_more, name), "${tag}_more", enabled = !vm.busy && value < most, iconSize = 20.dp, height = SizeRowHeight) {
			vm.structure.setGrid(grid(value + 1))
		}
	}
	if (typing) NumberDialog(name, value.toLong(), 1L..most, onDismiss = { typing = false }) { vm.structure.setGrid(grid(it.toInt())) }
}

// Sounds

/** Where the copied pad, chain or its title goes: "Pad 1-2 →" while the target is awaited. */
@Composable
internal fun placingTitle(placing: Placing?): String? = when (placing) {
	is Placing.CopyPad -> stringResource(R.string.pack_edit_pad, placing.from.x + 1, placing.from.y + 1) + " →"
	is Placing.MovePad -> stringResource(R.string.pack_edit_pad, placing.from.x + 1, placing.from.y + 1) + " →"
	is Placing.CopyChain -> stringResource(R.string.cd_chain, placing.from + 1) + " →"
	else -> null
}

/** What can be done with the whole pad, and with the whole chain. */
@Composable
internal fun PadTools(vm: PackEditViewModel) {
	val edits = vm.structure
	val placing = edits.placing
	val filled = vm.sounds(vm.pad).isNotEmpty() && !vm.busy
	val pad = vm.pad
	Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
		ToolIcon(R.drawable.sym_content_copy, stringResource(R.string.pack_edit_copy_pad), "edit_copy_pad", Modifier.weight(1f), on = placing is Placing.CopyPad, enabled = filled || placing is Placing.CopyPad) {
			edits.toggle(placing as? Placing.CopyPad ?: Placing.CopyPad(pad))
		}
		ToolIcon(R.drawable.sym_move_item, stringResource(R.string.pack_edit_move_pad), "edit_move_pad", Modifier.weight(1f), on = placing is Placing.MovePad, enabled = filled || placing is Placing.MovePad) {
			edits.toggle(placing as? Placing.MovePad ?: Placing.MovePad(pad))
		}
		ToolIcon(R.drawable.sym_delete_sweep, stringResource(R.string.pack_edit_clear_pad), "edit_clear_pad", Modifier.weight(1f), enabled = filled, onClick = edits::clearPad)
		if (vm.grid.chains > 1) {
			ToolIcon(R.drawable.sym_copy_all, stringResource(R.string.pack_edit_copy_chain), "edit_copy_chain", Modifier.weight(1f), on = placing is Placing.CopyChain, enabled = !vm.busy) {
				edits.toggle(placing as? Placing.CopyChain ?: Placing.CopyChain(pad.chain))
			}
		}
	}
}

/** The heading of the pack's sounds. With one of them chosen it holds what can be done with that one. */
@Composable
internal fun PackSoundsHeader(vm: PackEditViewModel, narrow: Boolean, onPickReplacement: () -> Unit) {
	val colors = MaterialTheme.colorScheme
	val edits = vm.structure
	val sound = edits.packSound
	val unused = edits.unusedSounds
	var renaming by remember { mutableStateOf<PackSound?>(null) }
	Row(Modifier.fillMaxWidth().background(colors.surface).heightIn(min = LineHeight), verticalAlignment = Alignment.CenterVertically) {
		if (sound == null) {
			Text(stringResource(R.string.pack_edit_from_pack), fontSize = 12.sp, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f).semantics { heading() })
			if (unused > 0) {
				val name = pluralStringResource(R.plurals.pack_edit_delete_unused, unused, unused)
				Row(
					Modifier
						.heightIn(min = LineHeight)
						.widthIn(min = EditTouch)
						.focusRing(RowShape)
						.clip(RowShape)
						.combinedClickable(enabled = !vm.busy, role = Role.Button, onClick = edits::askToRemoveUnused)
						.semantics(mergeDescendants = true) { contentDescription = name }
						.testTag("edit_unused")
						.padding(horizontal = 8.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Icon(painterResource(R.drawable.sym_delete_sweep), null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
					Text(unused.toString(), fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
				}
			}
			return@Row
		}
		val label = soundLabel(sound.name)
		if (!narrow) {
			val pads = edits.padsOf(sound)
			val used = pluralStringResource(R.plurals.pack_edit_pad_count, pads, pads)
			Row(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "$label, $used" }, verticalAlignment = Alignment.CenterVertically) {
				Icon(painterResource(R.drawable.sym_apps), null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
				Text(pads.toString(), fontSize = 13.sp, color = colors.onSurface, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
			}
		} else Spacer(Modifier.weight(1f))
		ToolIcon(R.drawable.sym_swap_horiz, stringResource(R.string.pack_edit_use_sound, label), "edit_use_sound", enabled = vm.soundId != null && !vm.busy) { edits.usePackSound(sound) }
		ToolIcon(R.drawable.sym_file_open, stringResource(R.string.pack_edit_replace_file), "edit_replace_file", enabled = !vm.busy, onClick = onPickReplacement)
		ToolIcon(R.drawable.sym_edit, stringResource(R.string.pack_edit_rename), "edit_rename", enabled = !vm.busy) { renaming = sound }
		ToolIcon(R.drawable.sym_delete, stringResource(R.string.pack_edit_delete_sound), "edit_delete_sound", enabled = !vm.busy) { edits.askToRemoveSound(sound) }
	}
	renaming?.let { RenameDialog(vm, it) { renaming = null } }
}

/** The file's name without its extension, which stays. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun RenameDialog(vm: PackEditViewModel, sound: PackSound, onDismiss: () -> Unit) {
	val old = remember(sound) { vm.draft?.sounds?.baseName(sound).orEmpty().map { if (isTokenGap(it)) '_' else it }.joinToString("") }
	var text by remember { mutableStateOf(TextFieldValue(old, TextRange(0, old.length))) }
	val free = vm.structure.nameFree(sound, text.text)
	val focus = remember { FocusRequester() }
	val rename = {
		if (free) {
			onDismiss()
			vm.structure.renameSound(sound, text.text)
		}
	}
	AppAlertDialog(
		onDismissRequest = onDismiss,
		modifier = Modifier.semantics { testTagsAsResourceId = true },
		text = {
			LaunchedEffect(Unit) { focus.requestFocus() }
			EditField(
				value = text,
				// keySound's fields are separated by spaces, so a name has none.
				onValueChange = { new -> text = new.copy(text = new.text.map { if (isTokenGap(it) || it == '/' || it == '\\') '_' else it }.joinToString("")) },
				label = stringResource(R.string.pack_edit_name),
				tag = "edit_name",
				error = if (free) null else stringResource(if (text.text.isBlank()) R.string.pack_issue_missing_value else R.string.pack_edit_name_taken),
				onDone = rename,
				modifier = Modifier.focusRequester(focus),
			)
		},
		confirmButton = {
			TextButton(onClick = rename, enabled = free, modifier = Modifier.testTag("edit_name_apply")) {
				Text(stringResource(R.string.apply), color = if (free) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
			}
		},
		dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = MaterialTheme.colorScheme.onSurface) } },
		containerColor = MaterialTheme.colorScheme.surface,
	)
}

// Questions

@Composable
internal fun StructureQuestions(vm: PackEditViewModel) {
	val edits = vm.structure
	val asked = edits.confirm ?: return
	val cancel = stringResource(R.string.cancel)
	val delete = stringResource(R.string.delete)
	when (asked) {
		is EditConfirm.Shrink -> Ask(
			title = stringResource(R.string.pack_edit_shrink_title),
			yes = stringResource(R.string.pack_edit_shrink), yesTag = "edit_confirm", losing = false, no = cancel, onNo = edits::dismiss, onYes = edits::confirmed,
		) {
			Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
				val out = asked.outside
				if (out.sounds > 0) Counted(R.drawable.sym_music_note, pluralStringResource(R.plurals.pack_edit_sound_count, out.sounds, out.sounds))
				if (out.presses > 0) Counted(R.drawable.sym_autoplay, pluralStringResource(R.plurals.pack_edit_press_count, out.presses, out.presses))
				if (out.lights > 0) Counted(R.drawable.sym_lightbulb, pluralStringResource(R.plurals.pack_edit_light_count, out.lights, out.lights))
			}
		}
		is EditConfirm.RemoveSound -> Ask(
			title = stringResource(R.string.pack_edit_delete_sound_title, asked.sound.fileName),
			yes = delete, yesTag = "edit_confirm", losing = true, no = cancel, onNo = edits::dismiss, onYes = edits::confirmed,
			text = if (asked.pads == 0) null else { { Counted(R.drawable.sym_apps, pluralStringResource(R.plurals.pack_edit_pad_count, asked.pads, asked.pads)) } },
		)
		is EditConfirm.RemoveUnused -> Ask(
			title = pluralStringResource(R.plurals.pack_edit_delete_unused, asked.count, asked.count),
			yes = delete, yesTag = "edit_confirm", losing = true, no = cancel, onNo = edits::dismiss, onYes = edits::confirmed,
		)
		EditConfirm.ClearAutoPlay -> Ask(
			title = stringResource(R.string.pack_edit_clear_auto_play),
			yes = delete, yesTag = "edit_confirm", losing = true, no = cancel, onNo = edits::dismiss, onYes = edits::confirmed,
		) { Counted(R.drawable.sym_autoplay, pluralStringResource(R.plurals.pack_edit_press_count, vm.steps.size, vm.steps.size)) }
		is EditConfirm.OtherSounds -> Ask(
			title = pluralStringResource(R.plurals.pack_edit_other_sounds, asked.count, asked.count),
			yes = stringResource(R.string.apply), yesTag = "edit_confirm", losing = false, no = cancel, onNo = edits::dismiss, onYes = edits::confirmed,
		)
	}
}

@Composable
private fun Counted(@DrawableRes icon: Int, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
	Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
	Text(text, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
}
