package com.kimjisub.launchpad.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.folders.FolderNames
import com.kimjisub.launchpad.ui.theme.PadCyan
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel.Destination
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel.Dialog

/** The folder dialog that is open, if any. [onDeletePack] asks about deleting the pack itself. */
@Composable
fun FolderDialogs(folders: LibraryFoldersViewModel, onDeletePack: (path: String) -> Unit) {
	when (val dialog = folders.dialog ?: return) {
		is Dialog.Name -> NameDialog(dialog, folders)
		is Dialog.FolderMenu -> MenuDialog(dialog.folder.name, folders::closeDialog) {
			MenuRow(R.drawable.sym_edit, stringResource(R.string.folders_rename), "folders_menu_rename") { folders.askRename(dialog.folder) }
			MenuLine()
			MenuRow(R.drawable.sym_delete, stringResource(R.string.folders_delete_only), "folders_menu_delete") { folders.askDelete(dialog.folder) }
		}
		is Dialog.PackMenu -> MenuDialog(dialog.title, folders::closeDialog) {
			// Without the record there is nowhere to move a pack; deleting it still works.
			if (!folders.unreadable) {
				MenuRow(R.drawable.sym_folder, stringResource(R.string.folders_move), "folders_menu_move") { folders.askMove(dialog.path, dialog.title) }
				MenuRow(R.drawable.sym_check_box, stringResource(R.string.folders_select_packs), "folders_menu_select") { folders.startPicking(dialog.path) }
				MenuLine()
			}
			MenuRow(R.drawable.sym_delete, stringResource(R.string.cd_delete), "folders_menu_delete_pack") {
				folders.closeDialog()
				onDeletePack(dialog.path)
			}
		}
		is Dialog.Move -> MoveDialog(dialog, folders)
		is Dialog.Delete -> DeleteDialog(dialog, folders)
		is Dialog.WriteFailed -> MessageDialog(
			R.string.folders_write_failed, R.string.folders_write_failed_text,
			confirm = R.string.update_retry, onConfirm = folders::retry,
			other = R.string.update_close, onOther = folders::closeDialog, onDismiss = folders::closeDialog,
		)
		Dialog.Unreadable -> MessageDialog(
			R.string.folders_read_failed, R.string.folders_read_failed_text,
			confirm = R.string.folders_show_all, onConfirm = folders::closeDialog,
			other = R.string.update_retry, onOther = folders::readAgain, onDismiss = folders::closeDialog,
		)
		is Dialog.ListChanged -> MessageDialog(
			R.string.folders_changed, R.string.folders_changed_text,
			confirm = R.string.folders_select_again, onConfirm = folders::pickAgain,
			other = R.string.update_close, onOther = folders::closeDialog, onDismiss = folders::closeDialog,
		)
	}
}

/**
 * The folder dialogs' frame: the title, [footer] and buttons stay, only what is between them scrolls. In the
 * little height a sideways phone leaves over its keyboard the space around them shrinks first, and
 * [body] is told so.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FolderDialog(
	title: String,
	onDismiss: () -> Unit,
	buttons: @Composable () -> Unit,
	footer: (@Composable () -> Unit)? = null,
	body: @Composable ColumnScope.(low: Boolean) -> Unit,
) {
	// The window covers the screen and takes the keyboard's room off itself: left to the system it keeps the
	// buttons under the keyboard. So a press beside the dialog is noticed here too.
	AppDialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
		BoxWithConstraints(
			Modifier
				.fillMaxSize()
				.pointerInput(onDismiss) { detectTapGestures { onDismiss() } }
				.safeDrawingPadding()
				.padding(horizontal = 16.dp),
			contentAlignment = Alignment.Center,
		) {
			val low = maxHeight < 280.dp
			val edge = if (low) 8.dp else 24.dp
			Column(
				Modifier
					.widthIn(max = 520.dp)
					.fillMaxWidth()
					.padding(vertical = if (low) 0.dp else 16.dp)
					.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
					.pointerInput(Unit) { detectTapGestures { } }
					// A dialog is a window of its own, outside the screen that turns this on.
					.semantics { testTagsAsResourceId = true }
					.testTag("folders_dialog"),
			) {
				Text(
					title,
					fontSize = 20.sp,
					lineHeight = 26.sp,
					fontWeight = FontWeight.Medium,
					color = MaterialTheme.colorScheme.onSurface,
					modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = edge, bottom = if (low) 4.dp else 12.dp).semantics { heading() },
				)
				val scroll = rememberScrollState()
				Column(
					Modifier
						.weight(1f, fill = false)
						.fadeWhileMoreBelow(scroll, MaterialTheme.colorScheme.surface)
						.verticalScroll(scroll)
						.padding(horizontal = 24.dp),
				) { body(low) }
				if (footer != null) Box(Modifier.padding(start = 24.dp, end = 24.dp, top = if (low) 4.dp else 8.dp)) { footer() }
				// Under a footer the buttons' own height is room enough.
				val above = if (footer != null) 0.dp else if (low) 4.dp else 16.dp
				FlowRow(
					Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = above, bottom = if (low) 4.dp else 16.dp),
					horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
				) { buttons() }
			}
		}
	}
}

@Composable
private fun MessageDialog(title: Int, text: Int, confirm: Int, onConfirm: () -> Unit, other: Int, onOther: () -> Unit, onDismiss: () -> Unit) {
	FolderDialog(stringResource(title), onDismiss, buttons = {
		FolderButton(stringResource(other), FolderButtonKind.PLAIN, "folders_dialog_other", onClick = onOther)
		FolderButton(stringResource(confirm), FolderButtonKind.PRIMARY, "folders_dialog_confirm", onClick = onConfirm)
	}) {
		Text(stringResource(text), fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface)
	}
}

@Composable
private fun NameDialog(dialog: Dialog.Name, folders: LibraryFoldersViewModel) {
	val renaming = dialog.folder != null
	val usable = !dialog.taken && FolderNames.check(dialog.text) != FolderNames.Checked.Invalid(FolderNames.Problem.EMPTY)
	FolderDialog(
		stringResource(if (renaming) R.string.folders_rename else R.string.folders_create),
		folders::closeDialog,
		buttons = {
			FolderButton(stringResource(R.string.cancel), FolderButtonKind.PLAIN, "folders_dialog_other") { folders.closeDialog() }
			FolderButton(
				stringResource(if (renaming) R.string.folders_save else R.string.folders_create_confirm),
				FolderButtonKind.PRIMARY, "folders_dialog_confirm", enabled = usable,
			) { folders.confirmName() }
		},
	) { low ->
		val colors = MaterialTheme.colorScheme
		val label = stringResource(R.string.folders_name)
		val taken = stringResource(R.string.folders_name_taken)
		val focus = remember { FocusRequester() }
		val keyboard = LocalSoftwareKeyboardController.current
		// Opens with the cursor after what is already there. The words themselves are the dialog's.
		var field by remember { mutableStateOf(TextFieldValue(dialog.text, TextRange(dialog.text.length))) }
		val problem: @Composable (Modifier) -> Unit = { modifier ->
			Text(
				taken,
				fontSize = 14.sp,
				lineHeight = 19.sp,
				color = colors.error,
				modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("folders_name_error"),
			)
		}
		// Over the keyboard there is one line for either; under the field the problem would be scrolled away.
		if (dialog.taken && low) problem(Modifier.padding(bottom = 8.dp))
		else Text(label, fontSize = 14.sp, lineHeight = 18.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
		BasicTextField(
			value = field,
			onValueChange = { typed ->
				folders.type(typed.text)
				val kept = (folders.dialog as? Dialog.Name)?.text ?: typed.text
				field = if (kept == typed.text) typed else TextFieldValue(kept, TextRange(typed.selection.end.coerceAtMost(kept.length)))
			},
			singleLine = true,
			textStyle = TextStyle(color = colors.onSurface, fontSize = 16.sp),
			cursorBrush = SolidColor(colors.onSurface),
			keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
			keyboardActions = KeyboardActions(onDone = { if (usable) folders.confirmName() }),
			modifier = Modifier
				.fillMaxWidth()
				.focusRequester(focus)
				.semantics {
					contentDescription = label
					if (dialog.taken) error(taken)
				}
				.testTag("folders_name_field"),
			decorationBox = { text ->
				Box(
					Modifier
						.border(1.dp, if (dialog.taken) colors.error else colors.onSurfaceVariant, MainRowShape)
						.background(colors.background, MainRowShape)
						.heightIn(min = MainTouchSize)
						.padding(horizontal = 16.dp, vertical = 12.dp),
					contentAlignment = Alignment.CenterStart,
				) { text() }
			},
		)
		if (dialog.taken && !low) problem(Modifier.padding(top = 8.dp))
		LaunchedEffect(Unit) {
			focus.requestFocus()
			keyboard?.show()
		}
	}
}

@Composable
private fun MoveDialog(dialog: Dialog.Move, folders: LibraryFoldersViewModel) {
	val organization = folders.organization ?: return
	val sorted = sortedFolders(organization.folders)
	// Where all the packs already are is shown, but is no place to move them to.
	val current = dialog.packs.map { it.folderId }.distinct().singleOrNull()
	val together = dialog.packs.distinctBy { it.folderId }.size == 1
	FolderDialog(stringResource(R.string.folders_move), folders::closeDialog, buttons = {
		FolderButton(stringResource(R.string.cancel), FolderButtonKind.PLAIN, "folders_dialog_other") { folders.closeDialog() }
		FolderButton(
			stringResource(R.string.folders_move_confirm), FolderButtonKind.PRIMARY, "folders_dialog_confirm", enabled = dialog.to != null,
		) { folders.confirmMove() }
	}) {
		Text(
			dialog.title ?: pluralStringResource(R.plurals.folders_selected_packs, dialog.packs.size, dialog.packs.size),
			fontSize = 14.sp,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.padding(bottom = 8.dp),
		)
		Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
			val row: @Composable (Int, String, String?) -> Unit = { icon, name, id ->
				DestinationRow(icon, name, isCurrent = together && current == id, chosen = dialog.to == Destination(id)) { folders.choose(Destination(id)) }
			}
			row(R.drawable.sym_inbox, stringResource(R.string.folders_unfiled), null)
			FolderSection { FolderIconButton(R.drawable.sym_add, stringResource(R.string.folders_create), "folders_move_create") { folders.askNewFolder() } }
			sorted.forEach { row(R.drawable.sym_folder, it.name, it.id) }
		}
	}
}

@Composable
private fun DestinationRow(@DrawableRes icon: Int, name: String, isCurrent: Boolean, chosen: Boolean, onClick: () -> Unit) {
	val colors = MaterialTheme.colorScheme
	// A place chosen before the dialog opened may be further down than a low screen shows.
	val view = remember { BringIntoViewRequester() }
	LaunchedEffect(chosen) {
		if (!chosen) return@LaunchedEffect
		// Wait for the first layout to know where the row is.
		withFrameNanos { }
		view.bringIntoView()
	}
	Row(
		Modifier
			.fillMaxWidth()
			.bringIntoViewRequester(view)
			.heightIn(min = 56.dp)
			.clip(MainRowShape)
			.background(if (chosen) colors.surfaceContainerHighest else Color.Transparent)
			.focusRing(MainRowShape)
			.selectable(chosen, enabled = !isCurrent, role = Role.RadioButton, onClick = onClick)
			.testTag("folders_destination"),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Box(Modifier.width(4.dp).height(32.dp).background(if (chosen) PadCyan else Color.Transparent, RoundedCornerShape(2.dp)))
		Spacer(Modifier.width(12.dp))
		Icon(painterResource(icon), null, Modifier.size(24.dp).alpha(if (isCurrent) 0.6f else 1f), tint = if (chosen) colors.onSurface else colors.onSurfaceVariant)
		Spacer(Modifier.width(16.dp))
		Column(Modifier.weight(1f).padding(vertical = 6.dp, horizontal = 0.dp)) {
			Text(name, fontSize = 15.sp, lineHeight = 20.sp, color = if (isCurrent) colors.onSurfaceVariant else colors.onSurface)
			if (isCurrent) Text(stringResource(R.string.folders_current), fontSize = 12.sp, lineHeight = 16.sp, color = colors.onSurfaceVariant)
		}
	}
}

@Composable
private fun DeleteDialog(dialog: Dialog.Delete, folders: LibraryFoldersViewModel) {
	val packs = pluralStringResource(R.plurals.folders_packs, dialog.count, dialog.count)
	FolderDialog(stringResource(R.string.folders_delete_only), folders::closeDialog, buttons = {
		FolderButton(stringResource(R.string.cancel), FolderButtonKind.PLAIN, "folders_dialog_other") { folders.closeDialog() }
		FolderButton(stringResource(R.string.folders_delete_only), FolderButtonKind.DANGER, "folders_dialog_confirm") { folders.confirmDelete() }
	}, footer = if (dialog.count == 0) null else {
		// What matters most is in view however long the name and large the text are.
		{ Text(stringResource(R.string.folders_packs_kept), fontSize = 14.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
	}) {
		val colors = MaterialTheme.colorScheme
		val card = Modifier.fillMaxWidth().heightIn(min = 56.dp).background(colors.surfaceContainerHighest, MainRowShape).padding(horizontal = 16.dp, vertical = 10.dp)
		Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
			Row(card, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
				Icon(painterResource(R.drawable.sym_folder), null, Modifier.size(24.dp), tint = colors.onSurface)
				Column(Modifier.weight(1f)) {
					Text(dialog.folder.name, fontSize = 15.sp, lineHeight = 20.sp, color = colors.onSurface)
					Text(packs, fontSize = 12.sp, lineHeight = 16.sp, color = colors.onSurfaceVariant)
				}
			}
			// An empty folder has nothing to say about where its packs go.
			if (dialog.count > 0) {
				Row(card.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
					Icon(painterResource(R.drawable.sym_arrow_forward), null, Modifier.size(24.dp), tint = colors.onSurface)
					Text(packs, fontSize = 15.sp, color = colors.onSurface, modifier = Modifier.weight(1f))
					Icon(painterResource(R.drawable.sym_inbox), null, Modifier.size(24.dp), tint = colors.onSurface)
					Text(stringResource(R.string.folders_unfiled), fontSize = 15.sp, color = colors.onSurface)
				}
			}
		}
	}
}

/** Asks before the pack itself is deleted, in the folder dialogs' frame so the two deletions read apart. */
@Composable
fun DeletePackDialog(title: String, onDelete: () -> Unit, onDismiss: () -> Unit) {
	FolderDialog(stringResource(R.string.cd_delete), onDismiss, buttons = {
		FolderButton(stringResource(R.string.cancel), FolderButtonKind.PLAIN, "folders_dialog_other", onClick = onDismiss)
		FolderButton(stringResource(R.string.delete), FolderButtonKind.DANGER, "folders_dialog_confirm", onClick = onDelete)
	}) {
		Text(title, fontSize = 15.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface)
		Text(
			stringResource(R.string.pack_files_deleted),
			fontSize = 14.sp,
			lineHeight = 20.sp,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.padding(top = 4.dp),
		)
	}
}

@Composable
private fun MenuDialog(title: String, onDismiss: () -> Unit, rows: @Composable ColumnScope.() -> Unit) =
	FolderDialog(title, onDismiss, buttons = {
		FolderButton(stringResource(R.string.update_close), FolderButtonKind.SECONDARY, "folders_dialog_other", onClick = onDismiss)
	}) { rows() }

@Composable
private fun MenuRow(@DrawableRes icon: Int, text: String, tag: String, onClick: () -> Unit) {
	Row(
		Modifier
			.fillMaxWidth()
			.heightIn(min = 52.dp)
			.focusRing(MainRowShape)
			.clip(MainRowShape)
			.clickable(role = Role.Button, onClick = onClick)
			.testTag(tag)
			.padding(horizontal = 12.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(16.dp),
	) {
		Icon(painterResource(icon), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
		Text(text, fontSize = 15.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface)
	}
}

@Composable
private fun MenuLine() = Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.surfaceVariant))
